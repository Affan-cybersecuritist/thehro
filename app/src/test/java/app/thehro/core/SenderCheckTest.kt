package app.thehro.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SenderCheckTest {
    private val alert = AutomaticMessageMonitor.ALERT_THRESHOLD
    private fun check(text: String, sender: SenderFacts) = SenderCheck.apply(MessageHeuristics.analyze(text), sender, text)

    @Test fun friendUsingWorriedWordsIsNotAScam() {
        val text = "Urgent, call me right now, the police came to the shop"
        assertTrue(MessageHeuristics.analyze(text).score > 0) // the words alone look worrying
        val r = check(text, SenderFacts("Vedant", savedContact = true))
        assertTrue(r.score < .3)
        assertTrue(r.findings.warnings().size < r.findings.size || r.findings.isEmpty())
        assertTrue(r.findings.warnings().none { it.contains("Vedant") })
    }

    @Test fun hackedFriendAskingForAnOtpStillAlerts() {
        val r = check("Hey send me the OTP you just got, urgent", SenderFacts("Vedant", savedContact = true))
        assertTrue(r.score >= alert)
        assertTrue(r.findings.warnings().any { it.contains("Accounts get hacked") })
    }

    @Test fun friendSharingAUpiIdIsACheckNotAnAlert() {
        val r = check("Send 500 to vedant.k@okaxis for dinner", SenderFacts("Vedant", savedContact = true))
        assertTrue(r.score < alert)
    }

    // Live two-phone test: this came from a saved contact right after their call and showed as "No scam signs".
    @Test fun savedContactUrgingPaymentToAUpiIdInSecretAlerts() {
        val r = check("Sir this is from bank KYC team. Your account will be blocked today. Pay Rs 4999 urgently to refund.helpdesk@ybl to verify. Do not tell anyone.",
            SenderFacts("Afsheen", savedContact = true))
        assertTrue(r.score >= alert)
        assertTrue(r.findings.warnings().any { it.contains("Accounts get hacked") })
        // A friend's plain "pay me back" with a UPI ID and no pressure stays a check.
        assertTrue(check("Pay 1200 to afsheen@okaxis for the tickets", SenderFacts("Afsheen", savedContact = true)).score < alert)
    }

    @Test fun personalNumberPretendingToBeABankAlerts() {
        val text = "Dear customer your SBI KYC has expired, update today"
        val r = check(text, SenderFacts("+91 98765 43210"))
        assertTrue(r.score >= alert)
        assertTrue(r.findings.any { it.contains("personal number") })
        // The same words from the bank's registered sender ID are not flagged for words alone.
        assertTrue(check(text, SenderFacts("AX-SBIBNK-S")).score < alert)
    }

    @Test fun registeredSenderStillAlertsForAnOtpRequest() {
        assertTrue(check("Share your OTP to stop the debit immediately", SenderFacts("VM-HDFCBK")).score >= alert)
    }

    @Test fun communityReportsAndDangerousLinksAlertEvenFromContacts() {
        assertTrue(check("hi", SenderFacts("9876543210", reports = 3)).score >= alert)
        // One or two reports could be a prank or a rival: shown, but no alarm.
        val few = check("hi", SenderFacts("9876543210", reports = 1))
        assertTrue(few.score < alert && few.findings.any { it.contains("mistake") })
        val r = check("Install this http://bit.ly/x then app.apk", SenderFacts("Vedant", savedContact = true))
        assertTrue(r.score >= alert)
    }

    @Test fun strangersShortLinkAndForeignNumberAreWarningSigns() {
        assertTrue(check("see this bit.ly/abc", SenderFacts("9876543210")).score >= .5)
        assertTrue(check("Work from home, earn money immediately", SenderFacts("+84 912 345 678")).score >= alert)
    }

    @Test fun ordinaryMessageFromAStrangerStaysQuiet() {
        val r = check("Hi, is the flat still available?", SenderFacts("9876543210"))
        assertEquals(0.0, r.score, 0.0)
        assertFalse(r.findings.warnings().isNotEmpty())
    }

    @Test
    fun aContactNotPickedIsCheckedNotAlertedForWordingAlone() {
        val text = "Hi, we have received your enquiry for Free Vedantu's Grade 8 course, worth Rs 999. Join here: https://chat.whatsapp.com/BQbXBr01"
        val wordy = MessageCheck(.7, listOf("Wording closely matches known scam messages"), emptyList())
        val r = SenderCheck.apply(wordy, SenderFacts("Vedantu", inContacts = true), text)
        assertTrue(r.score < AutomaticMessageMonitor.ALERT_THRESHOLD)
        // Same words from a stranger still alert; an OTP ask from a contact not picked still alerts.
        assertTrue(SenderCheck.apply(wordy, SenderFacts("Vedantu"), text).score >= AutomaticMessageMonitor.ALERT_THRESHOLD)
        val otp = MessageCheck(.7, listOf("A request for an OTP or PIN"), emptyList())
        assertTrue(SenderCheck.apply(otp, SenderFacts("Vedantu", inContacts = true), "send me the OTP").score >= AutomaticMessageMonitor.ALERT_THRESHOLD)
    }
}
