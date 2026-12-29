package com.ehgallery.app.data.net

import com.ehgallery.app.data.model.SearchCriteria
import com.ehgallery.app.data.model.SearchLanguage
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 1.2.1 uploader homepage: `uploader:"name"` query scope, criteria semantics
 * and backward compatibility of serialized search history entries.
 */
class UploaderSearchTest {
    @Test
    fun uploaderOnlyCriteriaBuildsUploaderPhrase() {
        val criteria = SearchCriteria(uploader = "Xvpn")
        assertFalse(criteria.isDefault)
        assertTrue(criteria.hasAnyText)
        assertEquals(0, criteria.activeFilterCount)
        assertTrue(criteria.searchSummary().contains("上传者：Xvpn"))

        assertEquals("uploader:\"Xvpn\"", SearchQueryBuilder.build(criteria).searchText)
        val url = EhUrls.search(criteria)
        assertEquals("uploader:\"Xvpn\"", url.queryParameter("f_search"))
    }

    @Test
    fun uploaderScopeCombinesWithKeywordAndLanguage() {
        val criteria = SearchCriteria(
            keyword = "ai generated",
            uploader = "Xvpn",
            language = SearchLanguage.JAPANESE,
        )
        assertEquals(
            "ai generated uploader:\"Xvpn\" language:japanese",
            SearchQueryBuilder.build(criteria).searchText,
        )
    }

    @Test
    fun uploaderNameWithSpacesIsQuotedAndQuotesAreStripped() {
        val criteria = SearchCriteria(uploader = "Some \"Uploader\"  Name")
        assertEquals("uploader:\"Some Uploader Name\"", SearchQueryBuilder.build(criteria).searchText)
    }

    @Test
    fun uploaderTermCountsTowardQueryLengthValidation() {
        // `uploader:"..."` adds 11 characters around the name.
        assertNotNull(SearchQueryBuilder.validate(SearchCriteria(uploader = "x".repeat(190))))
        assertEquals(null, SearchQueryBuilder.validate(SearchCriteria(uploader = "x".repeat(189))))
    }

    @Test
    fun oldSearchHistoryJsonWithoutUploaderDecodesToEmptyScope() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val decoded = json.decodeFromString<SearchCriteria>("{\"keyword\":\"blue archive\"}")
        assertEquals("blue archive", decoded.keyword)
        assertEquals("", decoded.uploader)
        assertEquals("blue archive", SearchQueryBuilder.build(decoded).searchText)
    }
}
