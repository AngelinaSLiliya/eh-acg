package com.ehgallery.app.data.net

import com.ehgallery.app.data.model.GalleryCategory
import com.ehgallery.app.data.model.SearchCriteria
import com.ehgallery.app.data.model.SearchLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchQueryBuilderTest {
    @Test
    fun emptyCriteriaUsesCompactHomeFeed() {
        val criteria = SearchCriteria()
        val url = EhUrls.search(criteria)
        assertEquals("/", url.encodedPath)
        assertEquals("dm_l", url.queryParameter("inline_set"))
        assertNull(url.queryParameter("f_search"))
        assertNull(url.queryParameter("f_cats"))
        assertNull(url.queryParameter("advsearch"))
        val built = SearchQueryBuilder.build(criteria)
        assertEquals("", built.searchText)
        assertNull(built.categoriesMask)
    }

    @Test
    fun categoryMaskUsesSiteBitOrderAndIsComplemented() {
        // Non-H is bit 256 on the site; f_cats excludes everything else.
        val nonH = SearchQueryBuilder.build(SearchCriteria(categories = setOf(GalleryCategory.NON_H)))
        assertEquals(767, nonH.categoriesMask)
        assertEquals("767", EhUrls.search(SearchCriteria(categories = setOf(GalleryCategory.NON_H))).queryParameter("f_cats"))

        // Doujinshi (2) + Manga (4) = 6; complement in 10 bits = 1017.
        val two = SearchQueryBuilder.build(
            SearchCriteria(categories = setOf(GalleryCategory.DOUJINSHI, GalleryCategory.MANGA)),
        )
        assertEquals(1017, two.categoriesMask)

        // Selecting every category is the same as "all": no f_cats parameter.
        val all = SearchQueryBuilder.build(SearchCriteria(categories = GalleryCategory.entries.toSet()))
        assertNull(all.categoriesMask)
        assertNull(EhUrls.search(SearchCriteria(categories = GalleryCategory.entries.toSet())).queryParameter("f_cats"))
    }

    @Test
    fun composesTitleArtistTagsAndLanguage() {
        val criteria = SearchCriteria(
            keyword = "test  query",
            title = "animator  skill",
            artist = "koizumi",
            tags = listOf("big breasts", "female:stockings", "f: \"pantyhose\"", "artist:foo"),
            language = SearchLanguage.CHINESE,
        )
        val expected = "test query title:\"animator skill\" artist:\"koizumi\" " +
            "tag:\"big breasts\" female:\"stockings\" f:\"pantyhose\" artist:\"foo\" language:chinese"
        assertEquals(expected, SearchQueryBuilder.build(criteria).searchText)
        val url = EhUrls.search(criteria)
        assertEquals(expected, url.queryParameter("f_search"))
    }

    @Test
    fun tagsSplitOnCommasAndNewlinesAndLimitIsEnforced() {
        val parsed = SearchQueryBuilder.parseTags(listOf("big breasts, stockings\nl:chinese", "foo；bar"))
        assertEquals(
            listOf("tag" to "big breasts", "tag" to "stockings", "l" to "chinese", "tag" to "foo", "tag" to "bar"),
            parsed,
        )
        val tooMany = SearchCriteria(tags = listOf("a,b,c,d,e,f"))
        val error = SearchQueryBuilder.validate(tooMany)
        assertNotNull(error)
        assertTrue(error!!.contains("5"))
    }

    @Test
    fun advancedFiltersMapToSiteParameters() {
        val criteria = SearchCriteria(
            keyword = "test",
            minRating = 4,
            pagesFrom = 20,
            pagesTo = 60,
        )
        val url = EhUrls.search(criteria)
        assertEquals("1", url.queryParameter("advsearch"))
        assertEquals("on", url.queryParameter("f_sr"))
        assertEquals("4", url.queryParameter("f_srdd"))
        assertEquals("on", url.queryParameter("f_sp"))
        assertEquals("20", url.queryParameter("f_spf"))
        assertEquals("60", url.queryParameter("f_spt"))
        assertEquals("test", url.queryParameter("f_search"))
    }

    @Test
    fun pageRangeWithOneOpenEndKeepsBlankParameter() {
        val url = EhUrls.search(SearchCriteria(pagesTo = 30))
        assertEquals("1", url.queryParameter("advsearch"))
        assertEquals("on", url.queryParameter("f_sp"))
        assertEquals("", url.queryParameter("f_spf"))
        assertEquals("30", url.queryParameter("f_spt"))
        assertNull(url.queryParameter("f_sr"))
        assertNull(url.queryParameter("f_srdd"))
    }

    @Test
    fun validationRejectsBadRatingPagesAndLongQueries() {
        assertNotNull(SearchQueryBuilder.validate(SearchCriteria(minRating = 1)))
        assertNotNull(SearchQueryBuilder.validate(SearchCriteria(minRating = 6)))
        assertNotNull(SearchQueryBuilder.validate(SearchCriteria(pagesFrom = 50, pagesTo = 20)))
        assertNotNull(SearchQueryBuilder.validate(SearchCriteria(pagesFrom = -1)))
        val longError = SearchQueryBuilder.validate(SearchCriteria(keyword = "a".repeat(201)))
        assertNotNull(longError)
        assertTrue(longError!!.contains("201/200"))
        assertEquals(0, SearchQueryBuilder.validate(SearchCriteria(keyword = "a".repeat(200)))?.length ?: 0)
    }

    @Test
    fun nextPageUrlIsValidatedAndForcedToCompactLayout() {
        val next = EhUrls.listPageUrl("https://e-hentai.org/?f_search=Test&f_cats=767&next=2336861")
        assertNotNull(next)
        assertEquals("dm_l", next!!.queryParameter("inline_set"))
        assertEquals("2336861", next.queryParameter("next"))
        assertEquals("767", next.queryParameter("f_cats"))

        val favoritesNext = EhUrls.listPageUrl("https://e-hentai.org/favorites.php?favcat=all&next=99")
        assertNotNull(favoritesNext)
        assertEquals("dm_l", favoritesNext!!.queryParameter("inline_set"))

        assertNull(EhUrls.listPageUrl("https://evil.example/?next=1"))
        assertNull(EhUrls.listPageUrl("javascript:alert(1)"))
        val relative = EhUrls.listPageUrl("/?next=123")
        assertNotNull(relative)
        assertEquals("e-hentai.org", relative!!.host)
        assertEquals("dm_l", relative.queryParameter("inline_set"))
    }

    @Test
    fun galleryTagLinkSearchesByItsExactTag() {
        // A gallery detail tag is passed as `GalleryTag.fullName` in
        // SearchCriteria.tags; spaces must stay inside one quoted tag phrase
        // and no advanced-search flags should be added.
        val criteria = SearchCriteria(
            tags = listOf(
                "parody:azur lane",
                "female:stockings",
                "other:ai generated",
                "artist:200x zoom",
                "temp:foo bar",
            ),
        )
        val expected = "parody:\"azur lane\" female:\"stockings\" other:\"ai generated\" " +
            "artist:\"200x zoom\" temp:\"foo bar\""
        assertEquals(expected, SearchQueryBuilder.build(criteria).searchText)
        val url = EhUrls.search(criteria)
        assertEquals(expected, url.queryParameter("f_search"))
        assertEquals("dm_l", url.queryParameter("inline_set"))
        assertNull(url.queryParameter("advsearch"))
        assertNull(url.queryParameter("f_cats"))

        val single = SearchCriteria(tags = listOf("artist:koizumi"))
        assertNull(SearchQueryBuilder.validate(single))
        assertTrue(single.activeFilterCount == 1)
        assertEquals("标签：artist:koizumi", single.searchSummary())

        // An un-namespaced tag still becomes a plain tag search.
        assertEquals(
            "tag:\"stockings\"",
            SearchQueryBuilder.build(SearchCriteria(tags = listOf("stockings"))).searchText,
        )
    }
}
