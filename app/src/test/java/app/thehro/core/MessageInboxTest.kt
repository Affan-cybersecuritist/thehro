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

    @Test
    fun aMessageFromTheNumberThatJustCalledIsLinkedToTheCall() {
        val none = app.thehro.core.MessageCheck(0.0, emptyList(), emptyList())
        val stranger = app.thehro.telephony.CallGuard.RecentCaller(setOf("9843468599"), saved = false, label = "+919843468599")
        val linked = MessageInbox.linkToCall(none, "+91 98434 68599", "Pay 2000 to 9843468599@ybl for your KYC", stranger)
        assertTrue(linked.score >= .8 && linked.findings.last().contains("unknown number that just called"))
        // A saved contact (matched by name, as WhatsApp shows it) asking for money right after calling gets a softer warning.
        val friend = app.thehro.telephony.CallGuard.RecentCaller(setOf("9500464771", "AFFAN"), saved = true, label = "Affan")
        val fromFriend = MessageInbox.linkToCall(none, "Affan", "Send 5000 urgently, will return", friend)
        assertTrue(fromFriend.score >= .65 && fromFriend.score < .8)
        // Small talk from the caller, or money talk from someone else, is not linked.
        assertEquals(0.0, MessageInbox.linkToCall(none, "Affan", "Reached home", friend).score, 0.0)
        assertEquals(0.0, MessageInbox.linkToCall(none, "Nani", "Send 5000 urgently", friend).score, 0.0)
    }

    @Test
    fun aStrangerWhoCallsThenSendsAScamMessageIsJudgedAScamCall() {
        val call = app.thehro.data.CallRecord(1_000_000, "phone", "+919843468599", "9843468599", saved = false, international = false, answered = true, minutes = 3, verdict = null)
        val scamText = app.thehro.data.InboxMessage(1_300_000, 1_300_000, "whatsapp", "+91 98434 68599", "Pay 2000 for KYC", .8, emptyList(), null)
        val after = app.thehro.data.CallBook.messagesAfter(call, listOf(scamText))
        assertEquals("scam", app.thehro.data.CallBook.level(call, after, reports = 0))
        assertTrue(app.thehro.data.CallBook.signals(call, after, 0).first().startsWith("Also sent you a scam-style WhatsApp"))
        assertEquals("careful", app.thehro.data.CallBook.level(call, emptyList(), reports = 0))
        assertEquals("known", app.thehro.data.CallBook.level(call.copy(saved = true), emptyList(), reports = 0))
        assertEquals("scam", app.thehro.data.CallBook.level(call.copy(saved = true), emptyList(), reports = 2))
    }
}
