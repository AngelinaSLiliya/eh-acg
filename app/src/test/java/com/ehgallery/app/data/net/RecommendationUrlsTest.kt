package com.ehgallery.app.data.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Pure URL tests for recommendation-sampling favorites requests. No network is
 * touched; these guard the fragile parts: favorited-time ordering parameter,
 * compact layout being held by a cookie rather than forced onto next-page URLs,
 * and host validation of site-provided next cursors.
 */
class RecommendationUrlsTest {
    @Test
    fun recommendationFavoritesUrlRequestsFavoritedTimeOrderAcrossAllFolders() {
        val url = EhUrls.recommendationFavorites()
        assertEquals("https", url.scheme)
        assertEquals("e-hentai.org", url.host)
        assertEquals("/favorites.php", url.encodedPath)
        assertEquals("all", url.queryParameter("favcat"))
        assertEquals("fs_f", url.queryParameter("inline_set"))
        // The layout is not requested through inline_set (only one value is
        // possible); the repository holds sl=dm_0 as a temporary cookie instead.
        assertEquals(1, url.queryParameterValues("inline_set").size)
    }

    @Test
    fun recommendationNextUrlKeepsTheSitesCursorAndDoesNotForceCompactLayout() {
        val raw = "https://e-hentai.org/favorites.php?favcat=all&next=2301191-1622386290"
        val next = EhUrls.recommendationFavoritesNext(raw)
        assertNotNull(next)
        val nextUrl = next!!
        assertEquals("https", nextUrl.scheme)
        assertEquals("e-hentai.org", nextUrl.host)
        assertEquals("/favorites.php", nextUrl.encodedPath)
        assertEquals("all", nextUrl.queryParameter("favcat"))
        assertEquals("2301191-1622386290", nextUrl.queryParameter("next"))
        // Crucially not EhUrls.listPageUrl: that helper would add inline_set=dm_l,
        // which must not override the temporary fs=f sort cookie.
        assertNull(nextUrl.queryParameter("inline_set"))

        // Existing favorites/list pagination behavior is unchanged.
        val regular = EhUrls.listPageUrl(raw)
        assertNotNull(regular)
        val regularUrl = regular!!
        assertEquals("dm_l", regularUrl.queryParameter("inline_set"))
    }

    @Test
    fun recommendationNextUrlNormalizesRelativeAndHttpInputsToHttpsEhentai() {
        val rootRelative = EhUrls.recommendationFavoritesNext("/favorites.php?favcat=all&next=50")
        assertNotNull(rootRelative)
        val rootRelativeUrl = rootRelative!!
        assertEquals("e-hentai.org", rootRelativeUrl.host)
        assertEquals("https", rootRelativeUrl.scheme)
        assertEquals("50", rootRelativeUrl.queryParameter("next"))

        val protocolRelative = EhUrls.recommendationFavoritesNext("//e-hentai.org/favorites.php?favcat=all&next=60")
        assertNotNull(protocolRelative)
        val protocolRelativeUrl = protocolRelative!!
        assertEquals("https", protocolRelativeUrl.scheme)
        assertEquals("60", protocolRelativeUrl.queryParameter("next"))

        val httpInput = EhUrls.recommendationFavoritesNext("http://www.e-hentai.org/favorites.php?favcat=all&next=70")
        assertNotNull(httpInput)
        val httpInputUrl = httpInput!!
        assertEquals("https", httpInputUrl.scheme)
        assertEquals("www.e-hentai.org", httpInputUrl.host)
        assertEquals("70", httpInputUrl.queryParameter("next"))
    }

    @Test
    fun recommendationNextUrlRejectsForeignHostsSchemesAndPaths() {
        val rejected = listOf(
            "",
            "   ",
            "https://evil.example/favorites.php?next=1",
            "https://e-hentai.org.evil.example/favorites.php?next=1",
            "https://evil.example/?next=https://e-hentai.org/favorites.php",
            "https://exhentai.org/favorites.php?next=1",
            "javascript:alert(1)",
            "file:///favorites.php?next=1",
            "data:text/html,favorites.php",
            "https://e-hentai.org/g/4038697/248e8cb40d/",
            "https://e-hentai.org/favorites.php/../g/1/abc/",
            "not a url at all",
        )
        for (raw in rejected) {
            assertNull("expected rejection for <$raw>", EhUrls.recommendationFavoritesNext(raw))
        }
    }
}
