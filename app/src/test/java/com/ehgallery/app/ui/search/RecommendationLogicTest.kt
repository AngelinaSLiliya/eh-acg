package com.ehgallery.app.ui.search

import com.ehgallery.app.data.model.GalleryItem
import com.ehgallery.app.data.model.RecommendationSettings
import com.ehgallery.app.data.recommendation.RecommendationBatch
import com.ehgallery.app.data.recommendation.RecommendedGallery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** JVM tests for the 1.2 recommendation home logic (rating filter, rotation, group exclusion). */
class RecommendationLogicTest {
    private fun item(
        gid: Long,
        rating: Double = 4.5,
        groupMembers: List<Long> = emptyList(),
    ): RecommendedGallery = RecommendedGallery(
        gallery = GalleryItem(gid = gid, token = "tok$gid", title = "G$gid", rating = rating),
        score = 1.0,
        matchedTags = listOf("artist:koizumi"),
        seedTags = listOf("artist:koizumi"),
        groupKey = if (groupMembers.isEmpty()) "gid:$gid" else "g:${groupMembers.first()}",
        groupMemberGids = groupMembers.ifEmpty { listOf(gid) },
        groupCount = groupMembers.size.coerceAtLeast(1),
    )

    private fun batch(
        items: List<RecommendedGallery>,
        generatedAt: Long = 1_000L,
        algorithmVersion: Int = 2,
        profileVersion: Long = 1L,
    ): RecommendationBatch = RecommendationBatch(
        generatedAt = generatedAt,
        sampleCount = 30,
        topTags = emptyList(),
        seedTags = listOf("artist:koizumi"),
        items = items,
        chineseOnly = false,
        allowAi = true,
        includeFavorited = false,
        favoritePoolGids = emptyList(),
        algorithmVersion = algorithmVersion,
        groupingVersion = if (algorithmVersion >= 2) 1 else 0,
        profileVersion = profileVersion,
    )

    private fun settings(
        chineseOnly: Boolean = false,
        allowAi: Boolean = true,
        includeFavorited: Boolean = false,
    ) = RecommendationSettings(
        enabled = true,
        chineseOnly = chineseOnly,
        allowAi = allowAi,
        includeFavorited = includeFavorited,
    )

    @Test
    fun cacheCompatibilityRequiresAlgorithmTwoAndSameSwitches() {
        val b = batch(listOf(item(1L)))
        assertTrue(isRecommendationCacheCompatible(b, settings()))
        assertFalse(isRecommendationCacheCompatible(batch(listOf(item(1L)), algorithmVersion = 1), settings()))
        assertFalse(isRecommendationCacheCompatible(b, settings(chineseOnly = true)))
        assertFalse(isRecommendationCacheCompatible(b, settings(allowAi = false)))
        assertFalse(isRecommendationCacheCompatible(b, settings(includeFavorited = true)))
        assertFalse(isRecommendationCacheCompatible(null, settings()))
    }

    @Test
    fun pageExcludesCandidatesByGidAndByAnyGroupMember() {
        val items = listOf(
            item(1L),
            item(2L, groupMembers = listOf(2L, 3L)),
            item(4L),
        )
        val b = batch(items)
        val page = recommendationPage(b, minRating = 0, requestedOffset = 0, excludedGids = setOf(3L))
        assertEquals(listOf(1L, 4L), page.items.map { it.gallery.gid })
        assertEquals(2, page.eligibleCount)
        assertEquals(2, page.afterExclusionCount)

        val pageByOwnGid = recommendationPage(b, minRating = 0, requestedOffset = 0, excludedGids = setOf(1L))
        assertEquals(listOf(2L, 4L), pageByOwnGid.items.map { it.gallery.gid })
    }

    @Test
    fun ratingFilterIsLocalAndReportsRealCounts() {
        val b = batch(listOf(item(1L, rating = 4.6), item(2L, rating = 3.2), item(3L, rating = 2.0)))
        val filtered = recommendationPage(b, minRating = 4, requestedOffset = 0)
        assertEquals(listOf(1L), filtered.items.map { it.gallery.gid })
        assertEquals(1, filtered.eligibleCount)
        assertEquals(3, filtered.afterExclusionCount)
        assertEquals(1, filtered.afterRatingCount)

        val none = recommendationPage(b, minRating = 0, requestedOffset = 0)
        assertEquals(3, none.items.size)
        assertEquals(3, none.eligibleCount)
    }

    @Test
    fun rotationShowsThirtyPerPageAndWraps() {
        val items = (1L..70L).map { item(it) }
        val b = batch(items)
        val first = recommendationPage(b, minRating = 0, requestedOffset = 0)
        assertEquals(30, first.items.size)
        assertTrue(first.canRotate)
        val second = recommendationPage(b, minRating = 0, requestedOffset = nextRecommendationOffset(0, 70))
        assertEquals(30, second.items.size)
        assertEquals(31L, second.items.first().gallery.gid)
        val last = recommendationPage(b, minRating = 0, requestedOffset = 60)
        assertEquals(10, last.items.size)
        assertEquals(0, nextRecommendationOffset(60, 70))
    }

    @Test
    fun singlePageCannotRotate() {
        val b = batch((1L..30L).map { item(it) })
        val page = recommendationPage(b, minRating = 0, requestedOffset = 0)
        assertFalse(page.canRotate)
        assertEquals(0, nextRecommendationOffset(0, 30))
    }

    @Test
    fun emptyReasonPrefersPoolThenExclusionThenRating() {
        assertEquals(RecommendationEmptyReason.POOL_EMPTY, recommendationEmptyReason(0, 0, 0))
        assertEquals(RecommendationEmptyReason.ALL_EXCLUDED, recommendationEmptyReason(5, 0, 0))
        assertEquals(RecommendationEmptyReason.RATING_FILTERED, recommendationEmptyReason(5, 5, 0))
        assertNull(recommendationEmptyReason(5, 5, 3))
    }

    @Test
    fun excludedGidsRespectIncludeFavoritedSemantics() {
        val reading = setOf(1L, 2L)
        val knownFav = setOf(1L)
        val include = batch(emptyList()).copy(includeFavorited = true, favoritePoolGids = listOf(1L))
        // includeFavorited=true: the read+favorited gallery is allowed; the
        // read-not-favorited one stays excluded.
        assertEquals(setOf(2L), recommendationExcludedGids(include, reading, knownFav))
        // includeFavorited=false: read + known favorited are both excluded.
        assertEquals(setOf(1L, 2L), recommendationExcludedGids(batch(emptyList()), reading, knownFav))
        // No batch information: everything known is hidden.
        assertEquals(setOf(1L, 2L), recommendationExcludedGids(null, reading, knownFav))
    }

    @Test
    fun cacheKeyIncludesVersionAndProfileVersion() {
        val b = batch(listOf(item(1L)), generatedAt = 10L, profileVersion = 2L)
        val key = recommendationCacheKey(b)
        assertTrue(key.contains(":2:"))
        assertTrue(recommendationCacheKey(b.copy(profileVersion = 3L)) != key)
        assertTrue(recommendationCacheKey(b.copy(algorithmVersion = 1)) != key)
    }

    @Test
    fun summaryUsesFixedSampleAndMarksIncludedFavorites() {
        val base = batch(emptyList()).copy(topTags = emptyList())
        assertTrue(recommendationSummary(base).startsWith("基于最近 30 部收藏"))
        assertFalse(recommendationSummary(base).contains("可含已收藏"))
        assertTrue(recommendationSummary(base.copy(includeFavorited = true)).contains("可含已收藏"))
    }

    @Test
    fun staleRefreshRunsAtMostOncePerCacheKey() {
        val b = batch(listOf(item(1L)), generatedAt = 0L)
        assertTrue(isRecommendationCacheStale(b, RECOMMENDATION_CACHE_TTL_MS + 1))
        assertTrue(
            shouldStartStaleRecommendationRefresh(
                batch = b,
                nowMillis = RECOMMENDATION_CACHE_TTL_MS + 1,
                refreshing = false,
                autoRefreshAttemptedKey = null,
            ),
        )
        assertFalse(
            shouldStartStaleRecommendationRefresh(
                batch = b,
                nowMillis = RECOMMENDATION_CACHE_TTL_MS + 1,
                refreshing = false,
                autoRefreshAttemptedKey = recommendationCacheKey(b),
            ),
        )
    }
}
