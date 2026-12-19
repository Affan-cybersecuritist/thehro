package app.thehro.core

import org.junit.Assert.assertEquals
import org.junit.Test

class ReleaseCodeTest {
    // The trusted person's phone runs js/release.js; it must make the same code as this phone checks.
    @Test
    fun matchesTheWebHelperCode() {
        val code = ReleaseCode.generate("0123456789abcdefghij".toByteArray(), "req-42", Payment("lucky.prize@ybl", "Prize Desk", 4999.0))
        assertEquals("596069", code) // node: releaseCode(base64url(secret), {id:"req-42", vpa:"lucky.prize@ybl", amount:"4999.00"})
    }

    // The trusted person's page looks alerts up by this id; js/app.js computes the same SHA-256.
    @Test
    fun pairIdMatchesTheWebPage() {
        assertEquals("59fb592aa75d73e325edbc4034a698ba8dc0e9ed129f86a7108743819d295313", app.thehro.data.CommunityReports.pairId("0123456789abcdefghij".toByteArray()))
    }
}
