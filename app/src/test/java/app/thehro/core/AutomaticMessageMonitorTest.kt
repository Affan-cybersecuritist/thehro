package app.thehro.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomaticMessageMonitorTest {
    @Test fun acceptsWhatsAppAndWhatsAppBusiness() {
        assertTrue(AutomaticMessageMonitor.supports("com.whatsapp", "com.google.android.apps.messaging"))
        assertTrue(AutomaticMessageMonitor.supports("com.whatsapp.w4b", "com.google.android.apps.messaging"))
    }

    @Test fun acceptsOnlyTheSelectedDefaultSmsPackage() {
        assertTrue(AutomaticMessageMonitor.supports("com.google.android.apps.messaging", "com.google.android.apps.messaging"))
        assertFalse(AutomaticMessageMonitor.supports("com.android.mms", "com.google.android.apps.messaging"))
        assertFalse(AutomaticMessageMonitor.supports("com.google.android.apps.messaging", null))
    }

    @Test fun aLinkedMessageSignalAppliesOnlyToItsSelectedPayee() {
        assertTrue(AutomaticMessageMonitor.appliesToPayment("help@okaxis", "HELP@OKAXIS"))
        assertFalse(AutomaticMessageMonitor.appliesToPayment("help@okaxis", "other@okaxis"))
        assertFalse(AutomaticMessageMonitor.appliesToPayment(null, "help@okaxis"))
    }

    @Test fun ignoresUnrelatedNotifications() {
        assertFalse(AutomaticMessageMonitor.supports("com.bank.app", "com.google.android.apps.messaging"))
        assertFalse(AutomaticMessageMonitor.supports("com.instagram.android", "com.google.android.apps.messaging"))
    }

    @Test fun protectiveOtpAdviceDoesNotBecomeAnOtpRequest() {
        val check = MessageHeuristics.analyze("Never share your OTP with anyone. Your account may be blocked.")
        assertFalse(check.findings.any { it.startsWith("A request for an OTP") })
        assertTrue(check.score < AutomaticMessageMonitor.ALERT_THRESHOLD)
    }

    @Test fun aSingleVagueUrgencyPhraseDoesNotTriggerBackgroundAlertThreshold() {
        val check = MessageHeuristics.analyze("Please act now to review this routine update.")
        assertTrue(check.findings.isNotEmpty())
        assertTrue(check.score < AutomaticMessageMonitor.ALERT_THRESHOLD)
    }

    @Test fun localMessageRulesRecognizeHindiAndTamilPressurePatterns() {
        val hindi = MessageHeuristics.analyze("पुलिस केस दर्ज है। आपका खाता बंद होगा, अभी तुरंत अपना OTP भेजें।")
        assertTrue(hindi.findings.any { it.contains("OTP") })
        assertTrue(hindi.findings.any { it.startsWith("A claim") })
        assertTrue(hindi.score >= .8)

        val tamil = MessageHeuristics.analyze("டிஜிட்டல் கைது வழக்கு. உடனே உங்கள் OTP சொல்லி பாதுகாப்பான கணக்குக்கு பணம் அனுப்புங்கள்.")
        assertTrue(tamil.findings.any { it.contains("OTP") })
        assertTrue(tamil.findings.any { it.startsWith("A claim") })
        assertTrue(tamil.score >= .8)
    }

    @Test fun upiIdsInMessagesAreExtractedButEmailsAreNot() {
        val check = MessageHeuristics.analyze("Send the money to Safe.Acct@okicici now, mail proof to help@gmail.com")
        assertEquals(listOf("safe.acct@okicici"), check.vpas)
        val real = MessageHeuristics.analyze("Your account will be blocked today. This is RBI officer. Send me the money to safe.acct@okicici immediately to verify.")
        assertTrue(real.findings.any { it.startsWith("A request to move money") })
        assertTrue(real.score >= .95)
    }
}
