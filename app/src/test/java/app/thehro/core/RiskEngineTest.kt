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

    @Test fun swappedShopQrIsHeld() {
        val paid = listOf(PaymentHistory("ravikirana@okaxis", 600.0, "Ravi Kirana"))
        // A sticker with the shop's name but someone else's UPI ID, and a look-alike UPI ID: both held.
        assertEquals(Level.HOLD, RiskEngine.assess(Payment("quickpay8812@ybl", "Ravi Kirana", 600.0), PhoneSignals(), paid, now).level)
        assertEquals(Level.HOLD, RiskEngine.assess(Payment("ravikirana@okaxls", "R Kirana", 600.0), PhoneSignals(), paid, now).level)
        // The same shop again, or an unrelated new payee, is not a swap.
        assertTrue(RiskEngine.assess(Payment("ravikirana@okaxis", "Ravi Kirana", 600.0), PhoneSignals(), paid, now).reasons.none { it.id == "qr-swap" })
        assertTrue(RiskEngine.assess(Payment("meena.tailor@oksbi", "Meena Tailor", 600.0), PhoneSignals(), paid, now).reasons.none { it.id == "qr-swap" })
        // Short UPI IDs differ by a letter all the time: no swap from spelling alone.
        assertTrue(RiskEngine.assess(Payment("ravi1@ybl", "Ravi", 100.0), PhoneSignals(), listOf(PaymentHistory("ravi@ybl", 100.0)), now).reasons.none { it.id == "qr-swap" })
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
        assertTrue(result.reasons.first { it.id == "call-context" }.text.contains("call alone isn't a scam"))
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
        val call = CallSignal(CallSignal.Kind.UNKNOWN, now, savedContact = true)
        val result = RiskEngine.assess(Payment("newshop@okaxis", "New shop", 600.0), PhoneSignals(call), history, now)
        assertTrue(result.reasons.none { it.id == "call-unknown" })
    }

    @Test fun unsavedCallerAddsReasonOnlyWithOtherRisk() {
        val call = CallSignal(CallSignal.Kind.UNKNOWN, now, savedContact = false)
        val risky = RiskEngine.assess(Payment("newshop@okaxis", "New shop", 600.0), PhoneSignals(call), history, now)
        assertTrue(risky.reasons.any { it.id == "call-unknown" })
        val known = RiskEngine.assess(Payment(history.first().vpa, "Known", history.first().amount), PhoneSignals(call), history, now)
        assertTrue(known.reasons.none { it.id == "call-unknown" })
    }

    @Test fun remoteAccessAppAndInternetCallReachHoldWithNewPayee() {
        val result = RiskEngine.assess(Payment("newshop@okaxis", "New shop", 600.0), PhoneSignals(CallSignal(CallSignal.Kind.INTERNET, now), remoteApp = "AnyDesk"), history, now)
        assertEquals(Level.HOLD, result.level)
        assertTrue(result.reasons.any { it.id == "remote" })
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

    @Test fun impersonatingPayeeIsFlaggedEvenWithoutCall() {
        val result = RiskEngine.assess(Payment("rbirefund@ybl", "RBI Refund Cell", 500.0), PhoneSignals(), history, now)
        assertTrue(result.reasons.any { it.id == "impersonation" })
        assertEquals(Level.CHECK, result.level)
    }

    @Test fun messageCallAndQrConnectIntoHold() {
        val call = CallSignal(CallSignal.Kind.UNKNOWN, now - 60_000, savedContact = false)
        val signals = PhoneSignals(call, messageScore = .8, messageFindings = listOf("A request to move money or pay a fee"),
            messageAt = now - 30_000, messageVpas = setOf("safe.acct@okicici"), qrFromImage = true)
        val result = RiskEngine.assess(Payment("safe.acct@okicici", "Verification", 4000.0), signals, history, now)
        assertEquals(Level.HOLD, result.level)
        listOf("vpa-in-message", "message-during-call", "call-unknown", "qr-image").forEach { id -> assertTrue(id, result.reasons.any { it.id == id }) }
    }

    @Test fun aQrThatPromisesMoneyIsHeld() {
        val r = RiskEngine.assess(Payment("cashdesk22@ybl", "Help Desk", 1.0, "Scan to receive refund"), PhoneSignals(), history, now)
        assertEquals(Level.HOLD, r.level)
        assertTrue(r.reasons.any { it.id == "receive-trap" })
    }

    @Test fun payingTheUnknownCallersOwnUpiIdIsHeld() {
        val payment = Payment("9500464771@ybl", "Ravi", 2000.0)
        val r = RiskEngine.assess(payment, PhoneSignals(payeeIsCaller = true), history, now)
        assertEquals(Level.HOLD, r.level)
        assertTrue(r.reasons.any { it.id == "payee-is-caller" })
    }

    @Test fun manyCommunityReportsHoldANewPayeeButOneReportOnlyWarns() {
        val payment = Payment("lucky.prize@ybl", "Prize Desk", 2000.0)
        val many = RiskEngine.assess(payment, PhoneSignals(communityReports = 3), history, now)
        assertEquals(Level.HOLD, many.level)
        assertTrue(many.reasons.any { it.id == "community" && it.points == 40 })
        val one = RiskEngine.assess(payment.copy(amount = 100.0), PhoneSignals(communityReports = 1), history, now)
        assertTrue(one.level != Level.HOLD)
        assertTrue(one.reasons.any { it.id == "community" && it.points == 20 })
    }

    @Test fun callAnswersCountOnlyWhileCallIsActive() {
        val active = RiskEngine.assess(Payment(history.first().vpa, "Known", 600.0), PhoneSignals(CallSignal(CallSignal.Kind.UNKNOWN, now), callAnswers = setOf("asks-pay", "authority")), history, now)
        assertEquals(Level.HOLD, active.level)
        val noCall = RiskEngine.assess(Payment(history.first().vpa, "Known", 600.0), PhoneSignals(callAnswers = setOf("asks-pay")), history, now)
        assertEquals(Level.CLEAR, noCall.level)
    }

    @Test fun aReportedCallerHoldsEvenAKnownPayeeAndDoublesTheWait() {
        // Paying someone you have paid before, while a number other users reported is on the line.
        val reported = PhoneSignals(CallSignal(CallSignal.Kind.UNKNOWN, now - 5 * 60_000, savedContact = false, reports = 3))
        val result = RiskEngine.assess(Payment("ravikirana@okaxis", "Ravi", 600.0), reported, history, now)
        assertEquals(Level.HOLD, result.level)
        assertTrue(result.reasons.any { it.id == "call-reported" })
        assertEquals(60, result.holdMinutes)
        // The same known payment on an ordinary call is not held.
        val plain = PhoneSignals(CallSignal(CallSignal.Kind.UNKNOWN, now - 5 * 60_000, savedContact = false))
        assertEquals(Level.CLEAR, RiskEngine.assess(Payment("ravikirana@okaxis", "Ravi", 600.0), plain, history, now).level)
    }

    @Test fun aStrangerCallingAgainAndAgainAddsPressure() {
        val again = PhoneSignals(CallSignal(CallSignal.Kind.UNKNOWN, now - 60_000, savedContact = false, recentCalls = 3))
        val result = RiskEngine.assess(Payment("new.person@ybl", "New", 900.0), again, history, now)
        assertTrue(result.reasons.any { it.id == "call-repeat" })
    }

    @Test fun senderNotesAreNotShownAsWarningsOnThePayment() {
        val phone = PhoneSignals(messageScore = .5, messageFindings = listOf("A request to move money or pay a fee", SenderCheck.NOTE + "Vedant is in your contacts."))
        val text = RiskEngine.assess(Payment("new.person@ybl", "New", 900.0), phone, history, now).reasons.joinToString { it.text }
        assertTrue(text.contains("move money"))
        assertTrue(!text.contains("Vedant"))
    }

    @Test fun aMadeUpUpiHandleIsFlaggedButRealOnesAreNot() {
        val fake = RiskEngine.assess(Payment("kyc.update@rbirefund", "KYC", 500.0), PhoneSignals(), history, now)
        assertTrue(fake.reasons.any { it.id == "lookalike-handle" })
        assertTrue(RiskEngine.assess(Payment("help@paytmsupport", "Paytm", 500.0), PhoneSignals(), history, now).reasons.any { it.id == "lookalike-handle" })
        // One letter off a real handle, the swapped-sticker trick: okaxls for okaxis, oksbl for oksbi, ybi for ybl, paytmm for paytm.
        for (vpa in listOf("sharmagrocery@okaxls", "shop@oksbl", "shop@ybi", "shop@paytmm"))
            assertTrue(vpa, RiskEngine.assess(Payment(vpa, "Sharma Grocery", 250.0), PhoneSignals(), history, now).reasons.any { it.id == "lookalike-handle" })
        // Real handles, and real but uncommon bank handles Thehro doesn't list, are not flagged.
        for (vpa in listOf("shop@ybl", "ravi@okaxis", "a.b@paytm", "x@oksbi", "9876543210@upi", "member@saraswatbank", "ram@apgvb"))
            assertTrue(vpa, RiskEngine.assess(Payment(vpa, "Someone", 500.0), PhoneSignals(), history, now).reasons.none { it.id == "lookalike-handle" })
    }

    @Test fun oneOrTwoReportsOnTheCallerDoNotHoldThePayment() {
        fun on(reports: Int) = PhoneSignals(CallSignal(CallSignal.Kind.UNKNOWN, now - 60_000, savedContact = false, reports = reports))
        val few = RiskEngine.assess(Payment("new.person@ybl", "New", 900.0), on(1), history, now)
        assertTrue(few.reasons.none { it.id == "call-reported" } && few.reasons.any { it.id == "call-reported-few" })
        assertTrue(RiskEngine.assess(Payment("new.person@ybl", "New", 900.0), on(3), history, now).reasons.any { it.id == "call-reported" })
    }

    // Scammers hang up, send a UPI ID and say "pay before I call back": the call that just ended still counts.
    @Test fun callThatJustEndedStillCountsForANewPayee() {
        val recent = RecentCall(endedAt = now - 4 * 60_000L, minutes = 18, savedContact = false)
        val alone = RiskEngine.assess(Payment("newshop@okaxis", "New shop", 600.0), PhoneSignals(recentCall = recent), history, now)
        assertTrue(alone.reasons.any { it.id == "recent-call" })
        assertTrue(alone.reasons.any { it.id == "call-long" })
        assertEquals(Level.HOLD, alone.level)
        val fromCaller = RiskEngine.assess(Payment("newshop@okaxis", "New shop", 600.0), PhoneSignals(recentCall = recent.copy(minutes = 2), messageFromCaller = true, messageScore = .8,
            messageFindings = listOf("A request to move money or pay a fee")), history, now)
        assertEquals(Level.HOLD, fromCaller.level)
        assertTrue(fromCaller.reasons.any { it.id == "message-from-caller" })
    }

    @Test fun recentCallExpiresAndNeverFlagsAKnownShop() {
        val old = RecentCall(endedAt = now - (RiskEngine.RECENT_CALL_MINUTES + 1) * 60_000L, minutes = 20)
        assertTrue(RiskEngine.assess(Payment("newshop@okaxis", "New shop", 600.0), PhoneSignals(recentCall = old), history, now).reasons.none { it.id == "recent-call" })
        val recent = RecentCall(endedAt = now - 60_000L, minutes = 20)
        val known = RiskEngine.assess(Payment("ravikirana@okaxis", "Ravi Kirana", 600.0), PhoneSignals(recentCall = recent), history, now)
        assertEquals(Level.CLEAR, known.level)
    }

    @Test fun answersAboutTheCallerSurviveHangUp() {
        val recent = RecentCall(endedAt = now - 2 * 60_000L, minutes = 3)
        val result = RiskEngine.assess(Payment("newshop@okaxis", "New shop", 600.0), PhoneSignals(recentCall = recent, callAnswers = setOf("asks-pay")), history, now)
        assertTrue(result.reasons.any { it.id == "caller-asks-pay" })
        assertEquals(Level.HOLD, result.level)
    }

    @Test fun trustedAndSavedCallersWeighLessThanStrangers() {
        val pay = Payment("newshop@okaxis", "New shop", 600.0)
        val stranger = RiskEngine.assess(pay, PhoneSignals(CallSignal(CallSignal.Kind.UNKNOWN, now, savedContact = false)), history, now)
        val saved = RiskEngine.assess(pay, PhoneSignals(CallSignal(CallSignal.Kind.UNKNOWN, now, savedContact = true, trust = CallerTrust.SAVED, label = "Amma")), history, now)
        val trusted = RiskEngine.assess(pay, PhoneSignals(CallSignal(CallSignal.Kind.UNKNOWN, now, savedContact = true, trust = CallerTrust.TRUSTED, label = "Amma")), history, now)
        assertEquals(Level.HOLD, stranger.level)
        assertEquals(Level.CHECK, saved.level)
        assertEquals(Level.CHECK, trusted.level)
        assertTrue(trusted.score < saved.score && saved.score < stranger.score)
        // A trusted caller recently off the phone adds nothing.
        val afterTrusted = RiskEngine.assess(pay, PhoneSignals(recentCall = RecentCall(now - 60_000L, 5, CallerTrust.TRUSTED, true)), history, now)
        assertTrue(afterTrusted.reasons.none { it.id == "recent-call" })
    }

    @Test fun reportedNumberThatJustHungUpHoldsForAnHour() {
        val recent = RecentCall(endedAt = now - 60_000L, minutes = 1, reports = 4)
        val result = RiskEngine.assess(Payment("newshop@okaxis", "New shop", 600.0), PhoneSignals(recentCall = recent), history, now)
        assertTrue(result.reasons.any { it.id == "call-reported" })
        assertEquals(60, result.holdMinutes)
    }

    // The app tells people to call their trusted person or call the real number back: those calls must not restart the wait.
    @Test fun onlyACallBackRestartsTheWait() {
        assertTrue(HoldMachine.resetsWait(CallSignal(CallSignal.Kind.UNKNOWN, now)))
        assertTrue(HoldMachine.resetsWait(CallSignal(CallSignal.Kind.INTERNET, now)))
        assertTrue(HoldMachine.resetsWait(CallSignal(CallSignal.Kind.UNKNOWN, now, trust = CallerTrust.SAVED)))
        assertTrue(!HoldMachine.resetsWait(CallSignal(CallSignal.Kind.UNKNOWN, now, outgoing = true)))
        assertTrue(!HoldMachine.resetsWait(CallSignal(CallSignal.Kind.UNKNOWN, now, trust = CallerTrust.TRUSTED)))
        assertTrue(!HoldMachine.resetsWait(CallSignal(CallSignal.Kind.RINGING)))
        assertTrue(!HoldMachine.resetsWait(CallSignal(CallSignal.Kind.NONE)))
    }

    // Live test: after hang-up the hold screen still said "You're on a call with Afsheen".
    @Test fun heldReasonsSpeakOfTheCallInThePastAfterHangUp() {
        val phone = PhoneSignals(CallSignal(CallSignal.Kind.UNKNOWN, now - 12 * 60_000, trust = CallerTrust.TRUSTED, label = "Afsheen"))
        val live = RiskEngine.assess(Payment("refund.helpdesk@ybl", "Refund Desk", 4999.0), phone, history, now).reasons
        val after = live.map(RiskEngine::afterHangUp)
        assertTrue(live.any { it.text.startsWith("You're on a call with Afsheen") })
        assertTrue(after.none { "You're on a call" in it.text || "This call has lasted" in it.text })
        assertEquals("You were on a call with Afsheen, who you picked in Thehro. If they were the one asking for this payment, make sure it's really them.",
            after.first { it.id == "recent-call-saved" }.text)
    }
}
