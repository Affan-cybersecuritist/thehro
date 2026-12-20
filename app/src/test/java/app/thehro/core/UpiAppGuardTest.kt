package app.thehro.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpiAppGuardTest {
    private val now = 10_000_000L
    private val phonePe = "com.phonepe.app"
    private fun live(trust: CallerTrust?, reports: Int = 0) = UpiAppGuard.Situation(trust, false, 3, null, reports, callId = 42)
    private fun recent(trust: CallerTrust, reports: Int = 0) =
        UpiAppGuard.Situation(null, false, 0, RecentCall(now - 4 * 60_000, 6, trust, trust != CallerTrust.UNKNOWN, reports), reports, callId = 77)

    @Test fun phonePeDuringUnknownCallIsPaused() {
        val p = UpiAppGuard.decide(phonePe, live(CallerTrust.UNKNOWN), null, null, now)!!
        assertEquals(UpiAppGuard.Moment.LIVE, p.moment)
        assertEquals("PhonePe", p.app)
    }

    @Test fun savedOrTrustedCallerIsNotPaused() {
        assertNull(UpiAppGuard.decide(phonePe, live(CallerTrust.SAVED), null, null, now))
        assertNull(UpiAppGuard.decide(phonePe, live(CallerTrust.TRUSTED), null, null, now))
    }

    @Test fun reportedNumberIsPausedEvenIfSaved() {
        assertTrue(UpiAppGuard.decide(phonePe, live(CallerTrust.SAVED, reports = 5), null, null, now) != null)
    }

    @Test fun ownOutgoingCallIsNotPaused() {
        assertNull(UpiAppGuard.decide(phonePe, live(null), null, null, now))
        assertFalse(UpiAppGuard.watching(live(null)))
    }

    @Test fun justAfterAnUnknownCallIsPaused() {
        assertEquals(UpiAppGuard.Moment.RECENT, UpiAppGuard.decide("com.google.android.apps.nbu.paisa.user", recent(CallerTrust.UNKNOWN), null, null, now)!!.moment)
        assertNull(UpiAppGuard.decide(phonePe, recent(CallerTrust.SAVED), null, null, now))
    }

    @Test fun otherAppsAreIgnored() {
        assertNull(UpiAppGuard.decide("com.whatsapp", live(CallerTrust.UNKNOWN), null, null, now))
        assertEquals("Test", UpiAppGuard.decide("x.test", live(CallerTrust.UNKNOWN), null, null, now, mapOf("x.test" to "Test"))!!.app)
    }

    @Test fun iKnowThisCallerCoversTheWholeCall() {
        assertNull(UpiAppGuard.decide(phonePe, live(CallerTrust.UNKNOWN), dismissedCallId = 42, lastShownAt = null, now = now))
        // A new call is a new decision.
        assertTrue(UpiAppGuard.decide(phonePe, live(CallerTrust.UNKNOWN), dismissedCallId = 41, lastShownAt = null, now = now) != null)
    }

    @Test fun backingOutIsNotNaggedForAMinute() {
        assertNull(UpiAppGuard.decide(phonePe, live(CallerTrust.UNKNOWN), null, now - 30_000, now))
        assertTrue(UpiAppGuard.decide(phonePe, live(CallerTrust.UNKNOWN), null, now - 61_000, now) != null)
    }

    @Test fun netBankingAndOtherMoneyAppsAreWatchedToo() {
        for (pkg in listOf("com.Version1", "com.canarabank.mobility", "in.amazon.mShop.android.shopping"))
            assertEquals(pkg, UpiAppGuard.Moment.LIVE, UpiAppGuard.decide(pkg, live(CallerTrust.UNKNOWN), null, null, now)?.moment)
    }
}
