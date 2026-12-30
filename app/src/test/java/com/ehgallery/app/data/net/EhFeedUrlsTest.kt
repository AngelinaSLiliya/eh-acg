package com.ehgallery.app.data.net

import com.ehgallery.app.data.model.EhToplistType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Pure URL tests for the 1.3.0 official Popular and Toplists feeds. */
class EhFeedUrlsTest {
    @Test
    fun popularUrlTargetsPopularWithForcedCompactLayout() {
        val url = EhUrls.popular()
        assertEquals("https", url.scheme)
        assertEquals("e-hentai.org", url.host)
        assertEquals("/popular", url.encodedPath)
        assertEquals("dm_l", url.queryParameter("inline_set"))
        assertNull(url.queryParameter("p"))
        assertEquals("https://e-hentai.org/popular?inline_set=dm_l", url.toString())
    }

    @Test
    fun toplistUrlUsesOfficialTlAndZeroBasedPageParameter() {
        val first = EhUrls.toplist(EhToplistType.ALL_TIME)
        assertEquals("https", first.scheme)
        assertEquals("e-hentai.org", first.host)
        assertEquals("/toplist.php", first.encodedPath)
        assertEquals("11", first.queryParameter("tl"))
        // Page 0 is the first page: no p parameter, like the site's own page-1 link.
        assertNull(first.queryParameter("p"))
        assertEquals("https://e-hentai.org/toplist.php?tl=11", first.toString())

        val second = EhUrls.toplist(EhToplistType.ALL_TIME, 1)
        assertEquals("11", second.queryParameter("tl"))
        assertEquals("1", second.queryParameter("p"))
        assertEquals("https://e-hentai.org/toplist.php?tl=11&p=1", second.toString())
        // Toplists are always compact and their pager links carry no inline_set;
        // the URL builder intentionally matches the site's pagination links.
        assertNull(second.queryParameter("inline_set"))

        val day = EhUrls.toplist(EhToplistType.DAY)
        assertEquals("15", day.queryParameter("tl"))
        assertNull(day.queryParameter("p"))

        val month = EhUrls.toplist(EhToplistType.MONTH, 2)
        assertEquals("13", month.queryParameter("tl"))
        assertEquals("2", month.queryParameter("p"))

        val year = EhUrls.toplist(EhToplistType.YEAR, 199)
        assertEquals("12", year.queryParameter("tl"))
        assertEquals("199", year.queryParameter("p"))
    }
}
