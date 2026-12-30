package com.ehgallery.app.data.parser

import com.ehgallery.app.data.model.GalleryCategory
import com.ehgallery.app.data.model.matchesChineseFilter
import com.ehgallery.app.data.net.EhException
import com.ehgallery.app.data.net.EhUrls
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Parser tests for the 1.3.0 official home feeds. Fixtures are trimmed from
 * EhPanda's real compact-list captures (see fixtures/README.md); no network is
 * touched. Toplist coverage includes the real first-page pager (next p=1) and
 * a constructed last-page pager with no next link.
 */
class EhFeedParserTest {
    private fun fixture(name: String): String =
        requireNotNull(javaClass.classLoader?.getResource("fixtures/$name")) {
            "missing fixture $name"
        }.readText()

    @Test
    fun parsesPopularCompactRowsAndNeverHasANextPage() {
        val page = EhFeedParser.parsePopular(fixture("eh_popular_compact.html"))

        assertEquals(2, page.items.size)
        // /popular has no pagination at all: the trimmed fixture has only two
        // rows and no pager, and the parser must not invent a next page.
        assertNull(page.nextPage)

        val chinese = page.items[0]
        assertEquals(2668615L, chinese.gid)
        assertEquals("8e077da1d9", chinese.token)
        assertTrue(chinese.title.startsWith("[Hinahara Emi] Himetomo [Chinese]"))
        assertEquals(GalleryCategory.MANGA, chinese.category)
        assertEquals("HandsomeRiley", chinese.uploader)
        assertEquals(30, chinese.pages)
        assertEquals(5.0, chinese.rating, 0.001)
        assertTrue(chinese.thumbUrl.startsWith("https://ehgt.org/"))
        assertEquals(
            listOf(
                "language:chinese",
                "language:translated",
                "female:sole female",
                "male:sole male",
                "artist:hinahara emi",
                "other:full censorship",
            ),
            chinese.tags.map { it.fullName },
        )
        assertTrue(chinese.matchesChineseFilter())

        val english = page.items[1]
        assertEquals(2668532L, english.gid)
        assertEquals("86c2faab8c", english.token)
        assertEquals("DUMBKOALA - Wish Upon A Bra (English)", english.title)
        assertEquals(GalleryCategory.MISC, english.category)
        assertEquals("Teacher152", english.uploader)
        assertEquals(130, english.pages)
        assertEquals(3.0, english.rating, 0.001)
        assertTrue(english.thumbUrl.startsWith("https://ehgt.org/"))
        assertEquals(
            listOf("language:english", "artist:dumb koala", "other:3d"),
            english.tags.map { it.fullName },
        )
        assertFalse(english.matchesChineseFilter())
    }

    @Test
    fun parsesToplistFirstPageAndFollowsTheRealPager() {
        val html = fixture("eh_toplist_alltime_page1.html")
        val page = EhFeedParser.parseToplist(html, currentPage = 0)

        assertEquals(3, page.items.size)
        // Real tl=11 first-page fixture: the '>' link is toplist.php?tl=11&p=1.
        // Only 3 rows are present, so this also proves nextPage is not derived
        // from a row count.
        assertEquals(1, page.nextPage)

        val english = page.items[0]
        assertEquals(596447L, english.gid)
        assertEquals("3894f02c20", english.token)
        assertEquals("[LemonFont] Shapeshifter Part 1-3", english.title)
        assertEquals(GalleryCategory.WESTERN, english.category)
        assertEquals("Project_Demise", english.uploader)
        assertEquals(345, english.pages)
        assertEquals(5.0, english.rating, 0.001)
        assertTrue(english.thumbUrl.startsWith("https://ehgt.org/"))
        assertEquals("language:english", english.tags.first().fullName)
        assertTrue(english.tags.any { it.namespace == "female" && it.name == "bbw" })
        assertFalse(english.matchesChineseFilter())

        val noLanguage = page.items[1]
        assertEquals(508505L, noLanguage.gid)
        assertEquals("6b3c6730f0", noLanguage.token)
        assertEquals("GAME OVER", noLanguage.title)
        assertEquals(GalleryCategory.IMAGE_SET, noLanguage.category)
        assertEquals("pocky00", noLanguage.uploader)
        assertEquals(800, noLanguage.pages)
        assertEquals(4.5, noLanguage.rating, 0.001)
        assertTrue(noLanguage.tags.isNotEmpty())
        assertFalse(noLanguage.tags.any { it.namespace == "language" })
        assertFalse(noLanguage.matchesChineseFilter())

        val chinese = page.items[2]
        assertEquals(2202334L, chinese.gid)
        assertEquals("72e60e36cb", chinese.token)
        assertTrue(chinese.title.startsWith("[PCrow] Sweet Fever"))
        assertEquals(GalleryCategory.DOUJINSHI, chinese.category)
        assertEquals("small79", chinese.uploader)
        assertEquals(40, chinese.pages)
        assertEquals(5.0, chinese.rating, 0.001)
        assertTrue(chinese.tags.any { it.fullName == "language:chinese" })
        assertTrue(chinese.tags.any { it.fullName == "language:translated" })
        assertTrue(chinese.tags.any { it.fullName == "parody:genshin impact" })
        assertTrue(chinese.matchesChineseFilter())

        // The same pager links (pages 0..6 and 199) parsed with a later current
        // page must choose the smallest p greater than that page: 2 for page 1,
        // 6 for page 5, 199 for page 6 (the next link there is the last page),
        // and none for the final p=199 page.
        assertEquals(2, EhFeedParser.parseToplist(html, currentPage = 1).nextPage)
        assertEquals(6, EhFeedParser.parseToplist(html, currentPage = 5).nextPage)
        assertEquals(199, EhFeedParser.parseToplist(html, currentPage = 6).nextPage)
        assertNull(EhFeedParser.parseToplist(html, currentPage = 199).nextPage)
    }

    @Test
    fun lastPageWithNoNextLinkReturnsNullNextPage() {
        val page = EhFeedParser.parseToplist(
            fixture("eh_toplist_alltime_last_page.html"),
            currentPage = 199,
        )
        // Rows still parse on the last page; nextPage comes only from the pager.
        assertEquals(3, page.items.size)
        assertEquals(596447L, page.items.first().gid)
        assertEquals("[LemonFont] Shapeshifter Part 1-3", page.items.first().title)
        assertNull(page.nextPage)
    }

    @Test
    fun nextPageIgnoresForeignEarlierAndNonToplistPagerLinks() {
        val html = """
            <html><body>
            <table class="ptt"><tr>
              <td><a href="https://e-hentai.org/toplist.php?tl=11">1</a></td>
              <td><a href="https://e-hentai.org/toplist.php?tl=11&amp;p=2">3</a></td>
              <td><a href="https://e-hentai.org/toplist.php?tl=11&amp;p=4">5</a></td>
              <td><a href="https://e-hentai.org/toplist.php?tl=11&amp;p=3">4</a></td>
              <td><a href="https://e-hentai.org/toplist.php?tl=11&amp;p=0">1</a></td>
              <td><a href="https://evil.example/toplist.php?tl=11&amp;p=1">foreign</a></td>
              <td><a href="https://e-hentai.org/galleryop.php?p=1">not a toplist</a></td>
            </tr></table>
            <table class="ptb"><tr>
              <td><a href="/toplist.php?tl=11&amp;p=3">4</a></td>
              <td><a href="/toplist.php?tl=11&amp;p=1">2</a></td>
            </tr></table>
            </body></html>
        """.trimIndent()
        val document = Jsoup.parse(html, EhUrls.HOST)

        assertEquals(2, EhFeedParser.nextToplistPage(document, currentPage = 1))
        assertNull(EhFeedParser.nextToplistPage(document, currentPage = 4))
    }

    @Test
    fun unparseableFeedThrowsParseAndSiteErrorsAreDetected() {
        val changedLayout = "<html><body><h1>changed layout</h1></body></html>"
        assertThrows(EhException.Parse::class.java) { EhFeedParser.parsePopular(changedLayout) }
        assertThrows(EhException.Parse::class.java) {
            EhFeedParser.parseToplist(changedLayout, currentPage = 0)
        }

        // Galleries are linked but not in a row shape we understand: report a
        // layout change instead of silently returning an empty feed.
        val unsupportedLayout = """
            <html><body><div class="itg">
              <a href="https://e-hentai.org/g/1234/abcdef1234/">Unsupported row</a>
            </div></body></html>
        """.trimIndent()
        assertThrows(EhException.Parse::class.java) {
            EhFeedParser.parseToplist(unsupportedLayout, currentPage = 0)
        }

        // Explicit site error pages keep their usual classification.
        val siteError = """<html><body><div class="d"><p>Some site error</p></div></body></html>"""
        val error = assertThrows(EhException.Site::class.java) {
            EhFeedParser.parseToplist(siteError, currentPage = 0)
        }
        assertEquals("Some site error", error.message)
    }
}
