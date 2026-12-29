package com.ehgallery.app.data.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Pure tests for the 1.1.2 UID profile fallback helpers: the `ipb_member_id`
 * cookie value must be ASCII digits, and the only fallback URL is the fixed
 * forums `index.php?showuser=<uid>` page. No network or Android needed.
 */
class ProfileFallbackTest {
    @Test
    fun memberIdValidationAcceptsOnlyAsciiDigits() {
        assertEquals("7614614", memberIdForProfileUrl("7614614"))
        assertEquals("7614614", memberIdForProfileUrl("  7614614  "))
        assertEquals("0", memberIdForProfileUrl("0"))
        assertEquals("12345678901234567890", memberIdForProfileUrl("12345678901234567890"))

        assertNull(memberIdForProfileUrl(null))
        assertNull(memberIdForProfileUrl(""))
        assertNull(memberIdForProfileUrl("   "))
        assertNull(memberIdForProfileUrl("12a"))
        assertNull(memberIdForProfileUrl("abc"))
        assertNull(memberIdForProfileUrl("12 34"))
        assertNull(memberIdForProfileUrl("-1"))
        assertNull(memberIdForProfileUrl("+1"))
        assertNull(memberIdForProfileUrl("12.3"))
        // Other-script digits are not valid cookie ids: only ASCII '0'..'9'.
        assertNull(memberIdForProfileUrl("１２３"))
        assertNull(memberIdForProfileUrl("١٢٣"))
    }

    @Test
    fun fallbackProfileUrlIsTheFixedForumsShowUserUrl() {
        val url = profileUrlForMemberId("7614614")
        assertEquals("https", url.scheme)
        assertEquals("forums.e-hentai.org", url.host)
        assertEquals("/index.php", url.encodedPath)
        assertEquals("7614614", url.queryParameter("showuser"))
        assertEquals(
            "https://forums.e-hentai.org/index.php?showuser=7614614",
            url.toString(),
        )
        // No other parameters or path segments are added by the helper.
        assertEquals("showuser=7614614", url.query)
    }
}
