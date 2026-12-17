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
        assertTrue(result.reasons.any { it.id == "call-internet" })
        assertEquals(60, result.holdMinutes)
    }

    @Test fun knownShopWithoutCallIsClear() {
        val result = RiskEngine.assess(Payment("ravikirana@okaxis", "Ravi Kirana", 600.0), PhoneSignals(), history, now)
        assertEquals(Level.CLEAR, result.level)
    }

    @Test fun callBackResetsCooling() {
        val cooling = HoldState.Cooling(now + 30 * 60_000L)
        assertEquals(HoldState.OnCall, HoldMachine.onCall(cooling))
        assertEquals(HoldState.Releasable, HoldMachine.tick(cooling, now + 31 * 60_000L))
    }

    @Test fun hangUpStartsCooling() {
        val cooling = HoldMachine.onCallEnded(HoldState.OnCall, now, 30)
        assertTrue(cooling is HoldState.Cooling)
        assertEquals(now + 30 * 60_000L, (cooling as HoldState.Cooling).endsAt)
    }
}
