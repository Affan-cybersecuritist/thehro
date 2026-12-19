package app.thehro.core

import app.thehro.data.MessageInbox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MessageInboxTest {
    @Test
    fun businessHeadersAndNumbersMatchOneSender() {
        assertEquals("AIRTEL", MessageInbox.senderKey("VM-AIRTEL-S"))
        assertEquals("AIRTEL", MessageInbox.senderKey("AX-AIRTEL"))
        assertEquals("AIRTEL", MessageInbox.senderKey("Airtel"))
        assertEquals("9500464771", MessageInbox.senderKey("+91 95004 64771"))
        assertEquals("9500464771", MessageInbox.phoneNumber("09500464771"))
        assertNull(MessageInbox.phoneNumber("Affan"))
    }

    @Test
    fun otpsAndAccountNumbersAreMaskedBeforeAi() {
        assertEquals("#### is your OTP. A/c XX#### debited Rs 450", MessageInbox.maskNumbers("482913 is your OTP. A/c XX1234 debited Rs 450"))
    }
}
