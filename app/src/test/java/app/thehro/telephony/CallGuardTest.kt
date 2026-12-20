package app.thehro.telephony

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallGuardTest {
    private val now = 1_000_000_000L

    // Live two-phone test on Honor: RINGING never reached Thehro, so an incoming scam call was logged as outgoing.
    @Test fun aCallTheScreeningServiceJustSawIsIncoming() {
        assertTrue(CallGuard.screenedIncoming(observedAt = now - 15_000, lastEndedAt = now - 3_600_000, notIncoming = false, now = now))
    }

    @Test fun anOutgoingCallRightAfterAnIncomingOneStaysOutgoing() {
        // The incoming call was screened, then ended; the user dials back a minute later.
        assertFalse(CallGuard.screenedIncoming(observedAt = now - 90_000, lastEndedAt = now - 60_000, notIncoming = false, now = now))
    }

    @Test fun aScreenedCallUsedUpByAHangUpDoesNotCountAgain() {
        // A missed call Thehro never saw ring: its hang-up stored screen_used_at = observed_at, and onPhoneState passes the later of the two.
        val observed = now - 60_000
        assertFalse(CallGuard.screenedIncoming(observedAt = observed, lastEndedAt = maxOf(0L, observed), notIncoming = false, now = now))
    }

    // Emulator e2e: Android 10+ screens outgoing calls too, so the user's own call came out as incoming.
    @Test fun aScreenedOutgoingCallIsNotIncoming() {
        assertFalse(CallGuard.screenedIncoming(observedAt = now - 5_000, lastEndedAt = now - 600_000, notIncoming = true, now = now))
    }

    @Test fun anOldScreeningOrAWhatsAppCallerDoesNotCount() {
        assertFalse(CallGuard.screenedIncoming(observedAt = now - 5 * 60_000, lastEndedAt = 0, notIncoming = false, now = now))
        assertFalse(CallGuard.screenedIncoming(observedAt = now - 15_000, lastEndedAt = 0, notIncoming = true, now = now))
    }
}
