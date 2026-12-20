package app.thehro.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallStoryTest {
    private val t0 = 1_000_000L
    private fun story(trust: CallerTrust = CallerTrust.UNKNOWN, reports: Int = 0, ended: Long? = null, vararg kinds: CallStory.Kind) =
        CallStory.Story(t0, t0, ended, "9876543210", "9876543210", trust, reports, false,
            listOf(CallStory.Event(t0, CallStory.Kind.CALL)) + kinds.mapIndexed { i, k -> CallStory.Event(t0 + (i + 1) * 1000L, k, "x") })

    @Test fun unknownCallAloneIsCalm() = assertEquals(CallStory.Level.CALM, CallStory.level(CallStory.risk(story())))

    @Test fun smsFromCallerThenQrIsDanger() {
        val s = story(kinds = arrayOf(CallStory.Kind.SMS_FROM_CALLER, CallStory.Kind.QR))
        assertEquals(60, CallStory.risk(s))
        assertEquals(CallStory.Level.DANGER, CallStory.level(CallStory.risk(s)))
    }

    @Test fun twoQrsCountOnce() {
        assertEquals(CallStory.risk(story(kinds = arrayOf(CallStory.Kind.QR))), CallStory.risk(story(kinds = arrayOf(CallStory.Kind.QR, CallStory.Kind.QR))))
    }

    @Test fun savedCallerNeverReachesDangerOnLinksAlone() {
        val s = story(CallerTrust.SAVED, kinds = arrayOf(CallStory.Kind.SMS_FROM_CALLER, CallStory.Kind.QR, CallStory.Kind.UPI_APP, CallStory.Kind.PAY_LINK))
        assertTrue(CallStory.risk(s) <= 40)
        assertFalse(CallStory.level(CallStory.risk(s)) == CallStory.Level.DANGER)
    }

    @Test fun reportedCallerStartsHigh() = assertEquals(CallStory.Level.CAREFUL, CallStory.level(CallStory.risk(story(reports = 4))))

    @Test fun answersRaiseTheRisk() {
        val s = story(kinds = arrayOf(CallStory.Kind.ANSWER, CallStory.Kind.ANSWER))
        assertEquals(50, CallStory.risk(s))
    }

    @Test fun storyStaysOpenForHalfAnHourAfterHangUp() {
        val ended = story(ended = t0 + 60_000)
        assertTrue(CallStory.active(ended, t0 + 60_000 + 29 * 60_000))
        assertFalse(CallStory.active(ended, t0 + 60_000 + 31 * 60_000))
        assertTrue(CallStory.active(story(), t0 + 5 * 3_600_000))
    }

    @Test fun messageLinksOnlyFromTheCallersNumber() {
        assertTrue(CallStory.fromCaller(story(), "9876543210"))
        assertFalse(CallStory.fromCaller(story(), "9123456789"))
        assertFalse(CallStory.fromCaller(story().copy(callerKey = null), "9876543210"))
    }

    @Test fun timelineFoldsRepeats() {
        val s = story(kinds = arrayOf(CallStory.Kind.QR, CallStory.Kind.QR))
        assertEquals(2, CallStory.timeline(s).size)
    }
}
