package app.thehro.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every call the Live activity feed shows must also reach the Calls screen. */
class CallBookTest {
    private val t = 1_000_000L

    @Test fun everyKindOfEndedCallGetsACallLogEntry() {
        val outgoing = CallBook.entryFor(t, internet = false, outgoing = true, known = false, label = null, key = null, saved = false, international = false, answered = true, minutes = 4)
        assertTrue(outgoing.outgoing)
        assertEquals("outgoing", CallBook.level(outgoing, emptyList(), 0))

        val whatsappUnnamed = CallBook.entryFor(t, internet = true, outgoing = false, known = false, label = null, key = null, saved = false, international = false, answered = true, minutes = 12)
        assertEquals("whatsapp", whatsappUnnamed.source)
        assertEquals(12, whatsappUnnamed.minutes)

        val identified = CallBook.entryFor(t, internet = false, outgoing = false, known = true, label = "9876543210", key = "9876543210", saved = false, international = false, answered = true, minutes = 20)
        assertEquals("9876543210", identified.key)
        assertEquals("careful", CallBook.level(identified, emptyList(), 0))

        val unidentifiedPhone = CallBook.entryFor(t, internet = false, outgoing = false, known = false, label = "Amma", key = "x", saved = true, international = false, answered = false, minutes = 0)
        assertEquals("Unknown caller", unidentifiedPhone.caller)
        assertEquals("", unidentifiedPhone.key)
    }

    @Test fun anOutgoingCallIsNeverFlaggedAsAStranger() {
        val outgoing = CallBook.entryFor(t, internet = false, outgoing = true, known = false, label = null, key = null, saved = false, international = false, answered = true, minutes = 40)
        val signals = CallBook.signals(outgoing, emptyList(), 0)
        assertEquals(1, signals.size)
        assertTrue(signals.first().startsWith("You made this call"))
    }
}
