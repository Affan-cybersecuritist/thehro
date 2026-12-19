package app.thehro.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactTrustTest {
    private val now = 100L * 24 * 60 * 60_000
    private val day = 24 * 60 * 60_000L

    @Test fun contactsSavedBeforeThehroAreTrusted() {
        assertTrue(ContactTrust.trusted(chosen = false, saved = true, firstSeen = 0L, trustAllContacts = true, now = now))
    }

    @Test fun aContactSavedThisWeekIsNotTrustedYet() {
        // "Save my number as SBI Officer": the classic way a scammer becomes a saved contact.
        assertFalse(ContactTrust.trusted(false, true, now - 2 * day, true, now))
        assertTrue(ContactTrust.trusted(false, true, now - 8 * day, true, now))
    }

    @Test fun chosenPeopleAreAlwaysTrustedAndStrictModeTrustsOnlyThem() {
        assertTrue(ContactTrust.trusted(chosen = true, saved = false, firstSeen = null, trustAllContacts = false, now = now))
        assertFalse(ContactTrust.trusted(chosen = false, saved = true, firstSeen = 0L, trustAllContacts = false, now = now))
    }

    @Test fun aVerifiedWhatsAppNameOutsideTheAddressBookCountsAsSaved() {
        assertTrue(ContactTrust.trusted(false, saved = true, firstSeen = null, trustAllContacts = true, now = now))
    }

    @Test fun aNewContactWithWarningSignsIsWarnedAbout() {
        val text = "Urgent, your account will be blocked, transfer the money to a safe account"
        val r = SenderCheck.apply(MessageHeuristics.analyze(text), SenderFacts("SBI Officer", newContact = true), text)
        assertTrue(r.score >= AutomaticMessageMonitor.ALERT_THRESHOLD)
        assertTrue(r.findings.any { it.contains("only this week") })
        // A new contact saying hello is not flagged.
        assertTrue(SenderCheck.apply(MessageHeuristics.analyze("Hi, it's Ravi from the gym"), SenderFacts("Ravi", newContact = true), "Hi, it's Ravi from the gym").score == 0.0)
    }
}
