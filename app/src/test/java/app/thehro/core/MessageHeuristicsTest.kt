package app.thehro.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageHeuristicsTest {
    @Test fun flagsUrgentOtpRequestWithSpecificReasons() {
        val result = MessageHeuristics.analyze("Your account will be blocked. Send your OTP immediately to verify.")
        assertTrue(result.score >= .8)
        assertTrue(result.findings.any { it.contains("OTP") })
        assertTrue(result.findings.any { it.contains("Urgency") })
    }

    @Test fun doesNotFlagProtectiveOtpAdviceAsCredentialRequest() {
        val result = MessageHeuristics.analyze("Never share your OTP with anyone. Your bank will not ask for your PIN.")
        assertTrue(result.findings.isEmpty())
        assertEquals(0.0, result.score, 0.0)
        // The usual bank OTP SMS wording was read as a request for the OTP.
        assertTrue(MessageHeuristics.analyze("482913 is your OTP for login. Do not share this OTP with anyone.").findings.isEmpty())
    }

    @Test fun flagsMoneyRedirectionAsPotentialSignal() {
        val result = MessageHeuristics.analyze("Transfer the money to a safe account immediately.")
        assertTrue(result.findings.any { it.contains("move money") })
        assertTrue(result.score >= .8)
    }

    // From the live two-phone test: a hurried typo hid the money request.
    @Test fun misspeltMoneyRequestsAreStillMoneyRequests() {
        for (text in listOf("First send me money", "First sedn me money", "snd me the money now", "tranfer the money today"))
            assertTrue(text, MessageHeuristics.analyze(text).findings.any { it.contains("move money") })
    }

    @Test fun flagsBlackmailButNotAFriendAskingForMoney() {
        for (text in listOf("Send me 10k or I will expose you", "5000 bhejo warna video viral kar dunga", "Pay Rs 20000 or your photos go to your family")) {
            assertTrue(text, MessageHeuristics.analyze(text).score >= AutomaticMessageMonitor.ALERT_THRESHOLD)
        }
        assertTrue(MessageHeuristics.analyze("Can you send me 10k for rent, will return Monday").score < AutomaticMessageMonitor.ALERT_THRESHOLD)
    }

    // The exact SMS from the live two-phone test: before, only "urgency" matched and the UPI ID and secrecy went unnamed.
    @Test fun payThisUpiIdAndTellNoOneIsAHighRiskRequest() {
        val result = MessageHeuristics.analyze("Sir this is from bank KYC team. Your account will be blocked today. Pay Rs 4999 urgently to refund.helpdesk@ybl to verify. Do not tell anyone.")
        assertTrue(result.findings.toString(), result.findings.any { it.contains("UPI ID") })
        assertTrue(result.findings.toString(), result.findings.any { it.startsWith("Secrecy") })
        assertTrue(result.score >= .95)
        assertEquals(listOf("refund.helpdesk@ybl"), result.vpas)
    }

    @Test fun aUpiIdOrSecrecyAloneDoesNotAlert() {
        for (text in listOf("Send 500 to ravi@okicici for the cake", "Don't tell anyone, it's a surprise party on Sunday", "Do not share this OTP with anyone"))
            assertTrue(text, MessageHeuristics.analyze(text).score < AutomaticMessageMonitor.ALERT_THRESHOLD)
    }

    @Test fun ordinaryTextDoesNotMatchTheSmallLocalRuleSet() {
        val result = MessageHeuristics.analyze("I will reach the shop at 6 pm. Please keep the receipt.")
        assertTrue(result.findings.isEmpty())
        assertEquals(0.0, result.score, 0.0)
    }

    // Most Indian scam texts are Hindi or Tamil typed in English letters.
    @Test fun hinglishAndTanglishScamsAreCaughtByTheRules() {
        for (text in listOf(
            "Aapka bank account aaj band ho jayega. Turant KYC update karo, OTP batao",
            "Main Mumbai police se bol raha hoon, aapke naam pe case hai, call mat kaatna aur kisi ko mat batana",
            "Ungal bank account block aagum, udane OTP sollunga",
            "Sir I am army officer, I will pay advance. Scan this QR to receive the payment",
            "Download this app to get your refund: refund-help.apk",
        )) assertTrue(text, MessageHeuristics.analyze(text).score >= AutomaticMessageMonitor.ALERT_THRESHOLD)
    }

    @Test fun banksWarningsAndEverydayHinglishAreNotFlagged() {
        for (text in listOf(
            "PIN kabhi share na karein, bank kabhi nahi poochta",
            "Turant ghar aa jao, khana thanda ho raha hai",
            "Bhai code bhejo jo kal class me likha tha",
            "Scan the QR at the counter to pay for your order",
        )) assertTrue(text, MessageHeuristics.analyze(text).score < AutomaticMessageMonitor.ALERT_THRESHOLD)
        assertTrue(MessageHeuristics.analyze("OTP kisi ko mat batayein").findings.none { it.startsWith("A request for an OTP") })
    }
}
