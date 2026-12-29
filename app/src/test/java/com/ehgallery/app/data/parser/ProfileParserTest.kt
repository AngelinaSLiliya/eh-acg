package com.ehgallery.app.data.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Pure JVM tests for the forums profile parsing used by the 1.1.2 display-name
 * fallback (forums index -> #userlinks showuser link, and the fixed
 * `index.php?showuser=<uid>` profile page). No network: snippets mirror the
 * reference DOM shapes (#userlinks links, #profilename child + avatar siblings).
 */
class ProfileParserTest {
    @Test
    fun parsesShowUserProfileLinkFromUserLinks() {
        val html = """
            <html><body>
              <div id="userlinks">
                <a href="https://forums.e-hentai.org/index.php?act=UserCP">User CP</a>
                <a href="https://forums.e-hentai.org/index.php?showuser=7614614">My Profile</a>
              </div>
            </body></html>
        """.trimIndent()
        assertEquals(
            "https://forums.e-hentai.org/index.php?showuser=7614614",
            ProfileParser.parseProfileUrl(html),
        )

        // Relative links resolve against the forums base URL.
        val relative = """<div id="userlinks"><a href="index.php?showuser=42">Profile</a></div>"""
        assertEquals(
            "https://forums.e-hentai.org/index.php?showuser=42",
            ProfileParser.parseProfileUrl(relative),
        )

        // Links outside #userlinks are ignored; no link / no userlinks -> null.
        assertNull(
            ProfileParser.parseProfileUrl(
                """<div id="other"><a href="/index.php?showuser=1">x</a></div>""",
            ),
        )
        assertNull(ProfileParser.parseProfileUrl("<html><body>no user links</body></html>"))
    }

    @Test
    fun parsesDisplayNameFromDirectShowUserProfilePage() {
        // Shape of https://forums.e-hentai.org/index.php?showuser=<uid>:
        // #profilename holds the display name (first child element), and the
        // avatar image lives in the sibling two levels below.
        val html = """
            <html><body>
              <div id="profilename"><span>Test User</span></div>
              <div class="spacer"></div>
              <div class="photo"><img src="/uploads/avatar.png" /></div>
            </body></html>
        """.trimIndent()
        val baseUrl = "https://forums.e-hentai.org/index.php?showuser=7614614"
        val profile = ProfileParser.parseProfile(html, baseUrl)
        assertNotNull(profile)
        assertEquals("Test User", profile!!.displayName)
        assertEquals("https://forums.e-hentai.org/uploads/avatar.png", profile.avatarUrl)

        // Blank first child falls back to the element's whole text.
        val plain = """<div id="profilename"><span></span>Plain Name</div>"""
        assertEquals("Plain Name", ProfileParser.parseProfile(plain, baseUrl)?.displayName)

        // Pages without a usable #profilename are not treated as a profile.
        assertNull(ProfileParser.parseProfile("<html><body>not a profile</body></html>", baseUrl))
        assertNull(
            ProfileParser.parseProfile(
                """<div id="profilename"><span>   </span></div>""",
                baseUrl,
            ),
        )
    }
}
