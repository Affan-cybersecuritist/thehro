package app.thehro.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScamScriptsTest {
    @Test fun namesTheScriptFromWhatTheCallerSaid() {
        assertEquals("courier", ScamScripts.match("company", emptySet(), "Your FedEx parcel has drugs, we are connecting you to Mumbai police")?.id)
        assertEquals("digital-arrest", ScamScripts.match("police", setOf("stay-on"), "")?.id)
        assertEquals("kyc", ScamScripts.match("bank", emptySet(), "")?.id)
        assertEquals("power", ScamScripts.match("company", emptySet(), "your electricity will be cut tonight, bill pending")?.id)
        assertEquals("buyer", ScamScripts.match("stranger", setOf("asks-pay"), "I am army officer, scan this to receive the advance")?.id)
        assertEquals("job", ScamScripts.match("stranger", emptySet(), "part time job, like YouTube videos and earn")?.id)
        assertEquals("sextortion", ScamScripts.match("stranger", emptySet(), "I recorded your video call, it will go viral")?.id)
        assertEquals("digital-arrest", ScamScripts.match("", emptySet(), "आप डिजिटल अरेस्ट में हैं")?.id)
    }

    @Test fun anOrdinaryCallMatchesNothing() {
        assertNull(ScamScripts.match("family", emptySet(), "Coming home late, eat dinner"))
    }

    @Test fun spotsHurryAndSecrecy() {
        assertTrue(ScamScripts.hurrySigns(emptySet(), "You must pay immediately"))
        assertTrue(ScamScripts.secrecySigns(emptySet(), "Don't tell your family about this case"))
        assertFalse(ScamScripts.secrecySigns(emptySet(), "Call me when you reach"))
    }

    @Test fun namesScriptsSaidInHindiAndTamilAndFromTheAiReading() {
        assertEquals("power", ScamScripts.match("", emptySet(), "आज रात आपकी बिजली काट दी जाएगी")?.id)
        assertEquals("courier", ScamScripts.match("", emptySet(), "உங்கள் பெயரில் ஒரு பார்சல் வந்துள்ளது")?.id)
        assertEquals("job", ScamScripts.match("", emptySet(), "घर से काम करके रोज़ 5000 कमाइए")?.id)
        // A caller's words keywords miss; the AI's plain-English reading names the script.
        assertEquals(null, ScamScripts.match("", emptySet(), "sir your son is with us, send money"))
        assertEquals("digital-arrest", ScamScripts.fromAiReading("This is a fake police threat claiming your son was arrested; police never ask for money on a call.")?.id)
    }
}
