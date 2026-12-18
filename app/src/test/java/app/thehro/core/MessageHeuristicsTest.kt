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
    }

    @Test fun flagsMoneyRedirectionAsPotentialSignal() {
        val result = MessageHeuristics.analyze("Transfer the money to a safe account immediately.")
        assertTrue(result.findings.any { it.contains("move money") })
        assertTrue(result.score >= .8)
    }

    @Test fun ordinaryTextDoesNotMatchTheSmallLocalRuleSet() {
        val result = MessageHeuristics.analyze("I will reach the shop at 6 pm. Please keep the receipt.")
        assertTrue(result.findings.isEmpty())
        assertEquals(0.0, result.score, 0.0)
    }
}
