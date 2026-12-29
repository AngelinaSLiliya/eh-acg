package com.ehgallery.app.data.net

import com.ehgallery.app.data.model.GalleryCategory
import com.ehgallery.app.data.model.SearchCriteria
import com.ehgallery.app.data.model.SearchLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/** 1.2.1: "搜索时默认加上中文筛选" applied to query criteria. */
class DefaultChineseSearchTest {
    @Test
    fun anyLanguageBecomesChineseWhenTheSettingIsOn() {
        val criteria = SearchCriteria(keyword = "blue archive")
        val effective = applyDefaultChineseSearch(criteria, defaultChineseOnly = true)
        assertEquals(SearchLanguage.CHINESE, effective.language)
        assertEquals("blue archive", effective.keyword)
    }

    @Test
    fun anyLanguageStaysAnyWhenTheSettingIsOff() {
        val criteria = SearchCriteria(keyword = "blue archive")
        val effective = applyDefaultChineseSearch(criteria, defaultChineseOnly = false)
        assertEquals(SearchLanguage.ANY, effective.language)
        assertSame(criteria, effective)
    }

    @Test
    fun explicitOtherLanguagesAreRespectedEvenWhenTheSettingIsOn() {
        val english = SearchCriteria(keyword = "x", language = SearchLanguage.ENGLISH)
        assertEquals(SearchLanguage.ENGLISH, applyDefaultChineseSearch(english, true).language)
        val japanese = SearchCriteria(tags = listOf("parody:blue archive"), language = SearchLanguage.JAPANESE)
        assertEquals(SearchLanguage.JAPANESE, applyDefaultChineseSearch(japanese, true).language)
        val chinese = SearchCriteria(language = SearchLanguage.CHINESE)
        assertSame(chinese, applyDefaultChineseSearch(chinese, true))
    }

    @Test
    fun otherFiltersArePreservedAndTheDefaultFeedKeepsItsIdentity() {
        val criteria = SearchCriteria(
            tags = listOf("artist:koizumi"),
            categories = setOf(GalleryCategory.DOUJINSHI),
            minRating = 4,
            pagesFrom = 10,
            pagesTo = 50,
        )
        val effective = applyDefaultChineseSearch(criteria, true)
        assertEquals(criteria.tags, effective.tags)
        assertEquals(criteria.categories, effective.categories)
        assertEquals(4, effective.minRating)
        assertEquals(10, effective.pagesFrom)
        assertEquals(50, effective.pagesTo)
        // The visible/default criteria stay untouched: home detection keeps
        // working because SearchCriteria() itself is not mutated.
        assertEquals(SearchLanguage.ANY, SearchCriteria().language)
        assertEquals(SearchLanguage.CHINESE, applyDefaultChineseSearch(SearchCriteria(), true).language)
    }
}
