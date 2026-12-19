package app.thehro.core

import app.thehro.data.MessageInbox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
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

    @Test
    fun aiSkipsOrdinaryChatsFromContactsButNotMoneyTalk() {
        val none = app.thehro.core.MessageCheck(0.0, emptyList())
        assertEquals(false, MessageInbox.needsAi(true, "Coming for dinner tonight?", none))
        assertEquals(true, MessageInbox.needsAi(true, "Send 5000 to this UPI urgently", none))
        assertEquals(true, MessageInbox.needsAi(true, "check this www.sbi-kyc.co/update", none))
        assertEquals(true, MessageInbox.needsAi(false, "Coming for dinner tonight?", none))
    }

    @Test
    fun whatsappRepostsOfAnOldMessageAreNotCountedAgain() {
        val old = app.thehro.data.InboxMessage(1, 0, "whatsapp", "+919843468599", "You will receive 1lakh", .75, emptyList(), null)
        val halfHour = 30 * 60_000L
        assertTrue(app.thehro.data.MessageInbox.isRepeat(listOf(old), "whatsapp", "+91 98434 68599", "You will receive 1lakh", halfHour))
        assertFalse(app.thehro.data.MessageInbox.isRepeat(listOf(old), "whatsapp", "Nani", "You will receive 1lakh", halfHour))
        assertFalse(app.thehro.data.MessageInbox.isRepeat(listOf(old), "whatsapp", "+919843468599", "You will receive 1lakh", 2 * 24 * 60 * 60_000L))
        // One SMS seen as a number by the receiver and as a contact name by the Messages app.
        assertTrue(app.thehro.data.MessageInbox.isRepeat(listOf(old.copy(source = "sms")), "sms", "Affan", "You will receive 1lakh", 60_000))
    }
}
