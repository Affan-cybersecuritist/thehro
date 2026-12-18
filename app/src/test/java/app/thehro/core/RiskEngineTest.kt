package app.thehro.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RiskEngineTest {
    private val now = 1_000_000L
    private val history = listOf(PaymentHistory("ravikirana@okaxis", 600.0))

    @Test fun digitalArrestIsHeld() {
        val phone = PhoneSignals(CallSignal(CallSignal.Kind.INTERNET, now - 52 * 60_000), messageScore = .97)
        val result = RiskEngine.assess(Payment("rbi.verify2291@okicici", "RBI Verification Cell", 48_000.0), phone, history, now)
        assertEquals(Level.HOLD, result.level)
        assertTrue(result.reasons.any { it.id == "call-context" })
        assertEquals(30, result.holdMinutes)
        val veryLarge = RiskEngine.assess(Payment("rbi.verify2291@okicici", "RBI Verification Cell", 75_000.0), phone, history, now)
        assertEquals(60, veryLarge.holdMinutes)
    }

    @Test fun knownShopWithoutCallIsClear() {
        val result = RiskEngine.assess(Payment("ravikirana@okaxis", "Ravi Kirana", 600.0), PhoneSignals(), history, now)
        assertEquals(Level.CLEAR, result.level)
    }

    @Test fun activeCallAloneDoesNotMarkKnownSmallPaymentAsRisky() {
        val call = CallSignal(CallSignal.Kind.UNKNOWN, now - 5 * 60_000L)
        val result = RiskEngine.assess(Payment("ravikirana@okaxis", "Ravi Kirana", 600.0), PhoneSignals(call), history, now)
        assertEquals(Level.CLEAR, result.level)
        assertTrue(result.reasons.none { it.id.startsWith("call-") })
    }

    @Test fun activeCallAddsContextToNewRecipientSignal() {
        val call = CallSignal(CallSignal.Kind.UNKNOWN, now - 1_000)
        val result = RiskEngine.assess(Payment("newshop@okaxis", "New shop", 600.0), PhoneSignals(call), history, now)
        assertEquals(Level.HOLD, result.level)
        assertEquals(30, result.holdMinutes)
        assertTrue(result.reasons.any { it.id == "call-context" })
        assertTrue(result.reasons.first { it.id == "call-context" }.text.contains("call alone does not indicate a scam"))
    }

    @Test fun firstTimeRecipientRequiresReviewEvenWithoutCallOrMessage() {
        val result = RiskEngine.assess(Payment("newshop@okaxis", "New shop", 600.0), PhoneSignals(), history, now)
        assertEquals(Level.CHECK, result.level)
        assertTrue(result.reasons.any { it.id == "new-payee" })
    }

    @Test fun newRecipientLargePaymentDuringCallIsHeld() {
        val call = CallSignal(CallSignal.Kind.UNKNOWN, now - 1_000)
        val result = RiskEngine.assess(Payment("newshop@okaxis", "New shop", 12_000.0), PhoneSignals(call), history, now)
        assertEquals(Level.HOLD, result.level)
        assertEquals(30, result.holdMinutes)
    }

    @Test fun activeCallPlusSharedCredentialRequestAndNewPayeeTriggersHold() {
        val call = CallSignal(CallSignal.Kind.UNKNOWN, now - 1_000)
        val phone = PhoneSignals(call, messageScore = .8, messageFindings = listOf("A request for an OTP, PIN, password, or card detail"))
        val result = RiskEngine.assess(Payment("newshop@okaxis", "New shop", 600.0), phone, history, now)
        assertEquals(Level.HOLD, result.level)
        assertTrue(result.reasons.any { it.id == "call-context" })
        assertTrue(result.reasons.any { it.id == "scam-words" })
    }

    @Test fun localMessageCallAndNewPayeeCombineIntoOnePaymentHold() {
        val message = MessageHeuristics.analyze(
            "Your bank account is blocked. Install AnyDesk and share your screen now to receive a refund."
        )
        assertTrue(message.score >= .8)
        val call = CallSignal(CallSignal.Kind.MANUAL, now - 4 * 60_000L)
        val result = RiskEngine.assess(
            Payment("demo.receiver@upi", "Sample refund desk", 4_999.0),
            PhoneSignals(call, messageScore = message.score, messageFindings = message.findings),
            emptyList(),
            now
        )
        assertEquals(Level.HOLD, result.level)
        assertTrue(result.reasons.any { it.id == "scam-words" })
        assertTrue(result.reasons.any { it.id == "call-context" })
    }

    @Test fun zeroAmountCannotContinue() {
        val result = RiskEngine.assess(Payment("newshop@okaxis", "New shop", 0.0), PhoneSignals(), history, now)
        assertEquals(Level.BLOCK, result.level)
    }

    @Test fun nonFiniteAmountCannotContinue() {
        val result = RiskEngine.assess(Payment("newshop@okaxis", "New shop", Double.NaN), PhoneSignals(), history, now)
        assertEquals(Level.BLOCK, result.level)
    }

    @Test fun contactMatchDoesNotCallSavedCallerUnknown() {
        val call = CallSignal(CallSignal.Kind.UNKNOWN, now, "Amma")
        val result = RiskEngine.assess(Payment("newshop@okaxis", "New shop", 600.0), PhoneSignals(call), history, now)
        assertTrue(result.reasons.none { it.id == "call-unknown" })
    }

    @Test fun ringingButUnansweredDoesNotCountAsAnActiveScamCall() {
        val call = CallSignal(CallSignal.Kind.RINGING)
        val result = RiskEngine.assess(Payment("newshop@okaxis", "New shop", 600.0), PhoneSignals(call), history, now)
        assertEquals(Level.CHECK, result.level)
        assertTrue(result.reasons.none { it.id.startsWith("call-") })
    }

    @Test fun callBackResetsCooling() {
        val cooling = HoldState.Cooling(now + 30 * 60_000L)
        assertEquals(HoldState.OnCall, HoldMachine.onCall(cooling))
        assertEquals(HoldState.Releasable, HoldMachine.tick(cooling, now + 31 * 60_000L))
    }

    @Test fun callBackAfterCoolingCompletedRequiresAnotherPause() {
        assertEquals(HoldState.OnCall, HoldMachine.onCall(HoldState.Releasable))
    }

    @Test fun hangUpStartsCooling() {
        val cooling = HoldMachine.onCallEnded(HoldState.OnCall, now, 30)
        assertTrue(cooling is HoldState.Cooling)
        assertEquals(now + 30 * 60_000L, (cooling as HoldState.Cooling).endsAt)
    }
}
