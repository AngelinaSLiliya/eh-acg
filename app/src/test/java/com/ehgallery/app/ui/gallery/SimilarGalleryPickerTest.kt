package com.ehgallery.app.ui.gallery

import com.ehgallery.app.data.model.GalleryDetail
import com.ehgallery.app.data.model.GalleryItem
import com.ehgallery.app.data.model.GalleryTag
import com.ehgallery.app.data.model.SearchCriteria
import com.ehgallery.app.data.net.SearchQueryBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Detail page "相似推荐": seed selection, query limits and rating picker. */
class SimilarGalleryPickerTest {
    private fun tag(full: String): GalleryTag {
        val i = full.indexOf(':')
        return GalleryTag(full.substring(0, i), full.substring(i + 1))
    }

    private fun item(
        gid: Long,
        rating: Double,
        pages: Int = 20,
        fav: Int? = null,
        title: String = "G$gid",
        tags: List<GalleryTag> = emptyList(),
    ): GalleryItem =
        GalleryItem(
            gid = gid,
            token = "t$gid",
            title = title,
            rating = rating,
            pages = pages,
            favoriteCount = fav,
            tags = tags,
        )

    @Test
    fun seedsPreferGroupArtistParodyCharacterAndExcludeLanguage() {
        val detail = GalleryDetail(
            gid = 1,
            token = "t",
            title = "T",
            tags = listOf(
                tag("language:chinese"),
                tag("language:translated"),
                tag("female:big breasts"),
                tag("parody:blue archive"),
                tag("character:sensei"),
                tag("group:high land"),
                tag("artist:takashima shoa"),
            ),
        )
        assertEquals(
            listOf("group:high land", "artist:takashima shoa", "parody:blue archive", "character:sensei", "female:big breasts"),
            SimilarGalleryPicker.seeds(detail, limit = 5),
        )
        assertFalse(SimilarGalleryPicker.seeds(detail, limit = 10).any { it.startsWith("language:") })
    }

    @Test
    fun seedsRespectLimitAndReturnEmptyWithoutTags() {
        val detail = GalleryDetail(gid = 1, token = "t", title = "T", tags = listOf(tag("group:a"), tag("artist:b"), tag("parody:c")))
        assertEquals(listOf("group:a", "artist:b"), SimilarGalleryPicker.seeds(detail, limit = 2))
        assertTrue(SimilarGalleryPicker.seeds(GalleryDetail(gid = 1, token = "t", title = "T"), limit = 5).isEmpty())
    }

    @Test
    fun searchSeedsNeverExceedFiveTagQueryLimitEvenWhenTenResultsAreRequested() {
        // Regression for 1.3.0: LIMIT was raised from 5 to 10 and reused as the
        // seed count. EH/query validation rejects more than five inclusion
        // tags, so the search threw and the whole similar section vanished.
        val detail = GalleryDetail(
            gid = 1,
            token = "t",
            title = "T",
            tags = listOf(
                tag("group:a"),
                tag("artist:b"),
                tag("parody:c"),
                tag("character:d"),
                tag("female:e"),
                tag("male:f"),
                tag("tag:g"),
                tag("other:h"),
            ),
        )
        val querySeeds = SimilarGalleryPicker.searchSeeds(detail)
        assertEquals(5, querySeeds.size)
        assertNull(SearchQueryBuilder.validate(SearchCriteria(tags = querySeeds)))

        // Pin the old failure mode: ten seeds are rejected by the shared
        // query validator rather than being sent to the site.
        val overloadedSeeds = SimilarGalleryPicker.seeds(detail, SimilarGalleryPicker.LIMIT)
        assertEquals(8, overloadedSeeds.size)
        assertNotNull(SearchQueryBuilder.validate(SearchCriteria(tags = overloadedSeeds)))
    }

    @Test
    fun pickExcludesCurrentAndSortsByRatingThenFavoriteCountThenPages() {
        val candidates = listOf(
            item(1, 5.0),            // current gallery -> excluded
            item(2, 4.2),
            item(3, 4.9, fav = 10),
            item(4, 4.9, fav = 30),
            item(5, 4.9, fav = 30, pages = 40),
            item(6, 4.7),
            item(7, 4.8),
            item(3, 5.0),            // duplicate gid -> first occurrence kept
        )
        val picked = SimilarGalleryPicker.pick(currentGid = 1, candidates = candidates, limit = 5)
        assertEquals(listOf(5L, 4L, 3L, 7L, 6L), picked.map { it.gid })
        assertEquals(5, picked.size)
        assertTrue(picked.none { it.gid == 1L })
    }

    @Test
    fun pickReturnsAvailableItemsWhenFewerThanFive() {
        val picked = SimilarGalleryPicker.pick(currentGid = 9, candidates = listOf(item(9, 5.0), item(10, 4.5)), limit = 5)
        assertEquals(listOf(10L), picked.map { it.gid })
        assertTrue(SimilarGalleryPicker.pick(currentGid = 9, candidates = listOf(item(9, 5.0)), limit = 5).isEmpty())
    }

    @Test
    fun pickFoldsDuplicateTitlesAndExcludesCurrentWorksVersions() {
        val candidates = listOf(
            item(20, 5.0, pages = 36, title = "[HIGH:LAND (Takashima Shoa)] Melty Sugar Drop 2 (Blue Archive) [Chinese]"),
            item(21, 5.0, pages = 35, title = "[HIGH:LAND (Takashima Shoa)] Melty Sugar Drop 2 (Blue Archive) [English]"),
            item(22, 4.8, pages = 30, title = "[Artist] Other Work [Chinese]"),
            item(23, 5.0, pages = 30, title = "Current Work [Chinese]"),
        )
        val picked = SimilarGalleryPicker.pick(
            currentGid = 1,
            candidates = candidates,
            currentTitle = "Current Work [English]",
        )
        // Duplicate versions of one work collapse to the highest rated one; the
        // current work's other version is excluded.
        assertEquals(listOf(20L, 22L), picked.map { it.gid })
    }

    @Test
    fun pickUsesTagContextToExcludeAndFoldMissingOpenParenJunjouTitles() {
        // Real sample: A's title has a stray `)` after Blue Archive. Only the
        // gallery's own tags let the dedupe parser repair it; without context
        // A's key would become "blue archive junjou communication" and B/C
        // would neither be excluded nor folded.
        val junjouTags = listOf(
            tag("language:chinese"), tag("language:translated"),
            tag("parody:blue archive"), tag("character:kei tendou"), tag("character:sensei"),
            tag("group:nanao heavy industries"), tag("artist:nanao"),
            tag("female:halo"), tag("male:sole male"),
        )
        val titleA = "(C109)[Nanao Jyuukou (Nanao)]Blue Archive) [Chinese] Junjou Communication | 纯情 亲密交流[牛肉牛肉XSoulDmashi汉化] [Digital]"
        val titleB = "[Nanao Jyuukou (Nanao)] Junjou Communication |  纯情亲密交流  (Blue Archive) [Chinese] [欶澜汉化组]  [Digital]"
        val titleC = "[Nanao Jyuukou (Nanao)] Junjou Communication (Blue Archive) [Digital]"
        val candidates = listOf(
            item(4438870, 4.8, pages = 31, title = titleB, tags = junjouTags),
            item(4438529, 4.7, pages = 30, title = titleC, tags = junjouTags),
            item(4439000, 4.6, pages = 30, title = "[Other] Another Work [Chinese]", tags = listOf(tag("language:chinese"))),
        )
        val picked = SimilarGalleryPicker.pick(
            currentGid = 4439610,
            candidates = candidates,
            currentTitle = titleA,
            currentTags = junjouTags,
        )
        assertEquals(listOf(4439000L), picked.map { it.gid })
    }

    @Test
    fun pickKeepsDifferentSeriesWithSameMainTitleAndSkipsEmptyTitles() {
        val blueArchive = listOf(tag("artist:artist a"), tag("parody:blue archive"))
        val azurLane = listOf(tag("artist:artist b"), tag("parody:azur lane"))
        val candidates = listOf(
            item(30, 5.0, title = "[Artist A] Summer (Blue Archive) [Chinese]", tags = blueArchive),
            item(31, 4.9, title = "[Artist B] Summer (Azur Lane) [Chinese]", tags = azurLane),
            item(32, 5.0, title = "Summer (Blue Archive) [English]", tags = blueArchive),
            item(33, 5.0, title = "   "),
            item(34, 5.0, title = ""),
        )
        val picked = SimilarGalleryPicker.pick(currentGid = 1, candidates = candidates, limit = 5)
        // 30 and 32 are the same work -> keep the higher rated one; 31 is a
        // different series with the same prose and must not be folded; empty
        // titles are skipped.
        assertEquals(listOf(30L, 31L), picked.map { it.gid })
    }

    @Test
    fun fallbackSeedsPreferParodyAndCharacterOverGroupAndArtist() {
        val detail = GalleryDetail(
            gid = 1,
            token = "t",
            title = "T",
            tags = listOf(
                tag("group:high land"),
                tag("artist:takashima shoa"),
                tag("parody:blue archive"),
                tag("character:sensei"),
                tag("female:big breasts"),
            ),
        )
        assertEquals(listOf("parody:blue archive", "character:sensei"), SimilarGalleryPicker.fallbackSeeds(detail))
        // Without parody/character, fall back to the regular seed order.
        val creatorOnly = GalleryDetail(
            gid = 1,
            token = "t",
            title = "T",
            tags = listOf(tag("group:a"), tag("artist:b"), tag("female:big breasts")),
        )
        assertEquals(listOf("group:a", "artist:b"), SimilarGalleryPicker.fallbackSeeds(creatorOnly))
    }
}
