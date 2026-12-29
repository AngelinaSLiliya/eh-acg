package com.ehgallery.app.data.recommendation

import com.ehgallery.app.data.model.GalleryCategory
import com.ehgallery.app.data.model.GalleryItem
import com.ehgallery.app.data.model.GalleryTag
import com.ehgallery.app.data.model.RecommendationSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** JVM tests for the 1.2 recommendation engine (local TF-IDF, feedback, hubs, groups). */
class RecommendationEngineTest {
    private fun item(
        gid: Long,
        vararg tags: String,
        pages: Int = 20,
        rating: Double = 4.5,
        favoriteCount: Int? = null,
        category: GalleryCategory? = GalleryCategory.DOUJINSHI,
    ): GalleryItem = GalleryItem(
        gid = gid,
        token = "tok$gid",
        title = "Gallery $gid",
        category = category,
        pages = pages,
        rating = rating,
        favoriteCount = favoriteCount,
        tags = tags.map { raw ->
            val separator = raw.indexOf(':')
            if (separator <= 0) GalleryTag("", raw) else GalleryTag(
                raw.substring(0, separator),
                raw.substring(separator + 1),
            )
        },
    )

    private fun settings(
        chineseOnly: Boolean = false,
        allowAi: Boolean = true,
        includeFavorited: Boolean = false,
    ): RecommendationSettings = RecommendationSettings(
        enabled = true,
        chineseOnly = chineseOnly,
        allowAi = allowAi,
        includeFavorited = includeFavorited,
    )

    private fun preference(fullName: String, state: TagPreferenceState): TagPreference =
        TagPreference(
            fullName = fullName,
            state = state,
            weight = if (state == TagPreferenceState.HIDE) -2.0 else 2.0,
            source = TagPreferenceSource.LOCAL,
        )

    private fun snapshot(
        preferences: List<TagPreference> = emptyList(),
        notInterested: List<NotInterestedEntry> = emptyList(),
        profileVersion: Long = 1L,
    ): FeedbackSnapshot = FeedbackSnapshot(
        profileVersion = profileVersion,
        tagPreferences = preferences,
        notInterested = notInterested,
    )

    @Test
    fun profileFromFavoritesHasTagsSeedsAndBoundedHubs() {
        val favorites = listOf(
            item(1L, "artist:koizumi", "parody:blue archive", "female:big breasts", "language:chinese"),
            item(2L, "artist:koizumi", "parody:blue archive", "character:kikyou", "language:chinese"),
            item(3L, "artist:other", "parody:blue archive", "male:sole male", "language:chinese"),
        )
        val profile = RecommendationEngine.buildProfile(favorites = favorites, sampleLimit = 30)
        assertTrue(profile.tags.isNotEmpty())
        assertEquals(3, profile.sampleCount)
        assertTrue(profile.seeds.isNotEmpty())
        assertTrue(profile.seeds.size <= RecommendationEngine.MAX_SEEDS)
        assertTrue(profile.hubTags.size <= RecommendationEngine.MAX_HUB_TAGS)
        assertTrue(profile.favoriteTags.contains("artist:koizumi"))
        // language:* never becomes a profile tag.
        assertTrue(profile.tags.none { it.namespace == "language" })
    }

    @Test
    fun coldStartWithLikedTagPreferencesBuildsAProfileWithoutFavorites() {
        val feedback = snapshot(
            preferences = listOf(
                preference("artist:koizumi", TagPreferenceState.LIKE),
                preference("parody:blue archive", TagPreferenceState.LIKE),
            ),
        )
        val profile = RecommendationEngine.buildProfile(
            favorites = emptyList(),
            feedback = feedback,
            now = 1_700_000_000_000L,
        )
        assertTrue(profile.tags.isNotEmpty())
        assertTrue(profile.seeds.isNotEmpty())
        assertTrue(profile.seeds.map { it.fullName }.contains("artist:koizumi"))
        assertTrue(profile.preferenceTags.contains("parody:blue archive"))
    }

    @Test
    fun emptyProfileWhenNoFavoritesAndNoPreferences() {
        val profile = RecommendationEngine.buildProfile(favorites = emptyList())
        assertTrue(profile.isEmpty)
        assertTrue(profile.seeds.isEmpty())
        assertTrue(profile.hubTags.isEmpty())
    }

    @Test
    fun buildBatchScoresMatchingCandidateHigherAndExplainsMatchedTags() {
        val favorites = listOf(
            item(1L, "artist:koizumi", "parody:blue archive", "character:kikyou", "language:chinese"),
            item(2L, "artist:koizumi", "parody:blue archive", "character:kikyou", "language:chinese"),
        )
        val profile = RecommendationEngine.buildProfile(favorites = favorites, sampleLimit = 30)
        val candidate = item(
            100L,
            "artist:koizumi", "parody:blue archive", "character:kikyou", "language:chinese",
            rating = 4.8,
        )
        val unrelated = item(200L, "artist:someone", "parody:other work", "language:chinese", rating = 3.0)
        val batch = RecommendationEngine.buildBatch(
            profile = profile,
            candidatesBySeed = mapOf("artist:koizumi" to listOf(candidate, unrelated)),
            readingGids = emptySet(),
            settings = settings(),
            generatedAt = 1_700_000_000_000L,
        )
        assertNotNull(batch)
        val batchNotNull = batch!!
        assertEquals(RecommendationEngine.ALGORITHM_VERSION, batchNotNull.algorithmVersion)
        assertEquals(RecommendationEngine.GROUPING_VERSION, batchNotNull.groupingVersion)
        val top = batchNotNull.items.first()
        assertEquals(100L, top.gallery.gid)
        assertTrue(top.matchedTags.isNotEmpty())
        assertTrue(top.matchedTags.contains("artist:koizumi"))
        assertTrue(top.score > batchNotNull.items.first { it.gallery.gid == 200L }.score)
        assertTrue(top.groupKey.isNotBlank())
    }

    @Test
    fun groupingKeepsOneRepresentativePerGroupAndHonoursPreferredRepresentative() {
        val favorites = listOf(
            item(1L, "artist:koizumi", "parody:blue archive", "language:chinese"),
            item(2L, "artist:koizumi", "parody:blue archive", "language:chinese"),
        )
        val profile = RecommendationEngine.buildProfile(favorites = favorites, sampleLimit = 30)
        val candidateA = item(10L, "artist:koizumi", "parody:blue archive", "language:chinese", rating = 4.9)
        val candidateB = item(11L, "artist:koizumi", "parody:blue archive", "language:chinese", rating = 4.0)
        val grouping = MapRecommendationGrouping(
            gidToGroup = mapOf(10L to 1L, 11L to 1L),
            representativeByGroup = mapOf(1L to 11L),
        )
        val batch = RecommendationEngine.buildBatch(
            profile = profile,
            candidatesBySeed = mapOf("artist:koizumi" to listOf(candidateA, candidateB)),
            readingGids = emptySet(),
            settings = settings(),
            generatedAt = 1L,
            grouping = grouping,
        )!!
        assertEquals(1, batch.items.size)
        assertEquals(11L, batch.items.single().gallery.gid)
        assertEquals(listOf(10L, 11L), batch.items.single().groupMemberGids)
        assertEquals(2, batch.items.single().groupCount)
    }

    @Test
    fun aReadMemberExcludesTheWholeGroup() {
        val favorites = listOf(
            item(1L, "artist:koizumi", "parody:blue archive", "language:chinese"),
            item(2L, "artist:koizumi", "parody:blue archive", "language:chinese"),
        )
        val profile = RecommendationEngine.buildProfile(favorites = favorites, sampleLimit = 30)
        val candidateA = item(10L, "artist:koizumi", "parody:blue archive", "language:chinese")
        val candidateB = item(11L, "artist:koizumi", "parody:blue archive", "language:chinese")
        val grouping = MapRecommendationGrouping(mapOf(10L to 1L, 11L to 1L))
        val batch = RecommendationEngine.buildBatch(
            profile = profile,
            candidatesBySeed = mapOf("artist:koizumi" to listOf(candidateA, candidateB)),
            readingGids = setOf(11L),
            settings = settings(),
            generatedAt = 1L,
            grouping = grouping,
        )!!
        assertTrue(batch.items.isEmpty())
        assertTrue(batch.excludedGroupCount >= 1)
    }

    @Test
    fun includeFavoritedAllowsFavoritesButNotReadNonFavorites() {
        val favorites = listOf(
            item(1L, "artist:koizumi", "parody:blue archive", "language:chinese"),
            item(2L, "artist:koizumi", "parody:blue archive", "language:chinese"),
        )
        val profile = RecommendationEngine.buildProfile(favorites = favorites, sampleLimit = 30)
        val favoriteCandidate = item(10L, "artist:koizumi", "parody:blue archive", "language:chinese")
        val readOnlyCandidate = item(11L, "artist:koizumi", "parody:blue archive", "language:chinese")
        val candidates = mapOf("artist:koizumi" to listOf(favoriteCandidate, readOnlyCandidate))

        val excludedBatch = RecommendationEngine.buildBatch(
            profile = profile,
            candidatesBySeed = candidates,
            readingGids = setOf(10L, 11L),
            settings = settings(includeFavorited = false),
            generatedAt = 1L,
            allFavoriteGids = setOf(10L),
        )!!
        assertTrue(excludedBatch.items.isEmpty())

        val includedBatch = RecommendationEngine.buildBatch(
            profile = profile,
            candidatesBySeed = candidates,
            readingGids = setOf(10L, 11L),
            settings = settings(includeFavorited = true),
            generatedAt = 1L,
            allFavoriteGids = setOf(10L),
        )!!
        val gids = includedBatch.items.map { it.gallery.gid }
        assertTrue(gids.contains(10L))
        assertFalse(gids.contains(11L))
    }

    @Test
    fun chineseOnlyAndAllowAiFilterCandidates() {
        val favorites = listOf(
            item(1L, "artist:koizumi", "parody:blue archive", "language:chinese"),
            item(2L, "artist:koizumi", "parody:blue archive", "language:chinese"),
        )
        val profile = RecommendationEngine.buildProfile(favorites = favorites, sampleLimit = 30)
        val english = item(10L, "artist:koizumi", "parody:blue archive", "language:english")
        val ai = item(11L, "artist:koizumi", "parody:blue archive", "language:chinese", "other:ai generated")
        val chinese = item(12L, "artist:koizumi", "parody:blue archive", "language:chinese")

        val chineseOnlyBatch = RecommendationEngine.buildBatch(
            profile = profile,
            candidatesBySeed = mapOf("artist:koizumi" to listOf(english, chinese)),
            readingGids = emptySet(),
            settings = settings(chineseOnly = true),
            generatedAt = 1L,
        )!!
        assertEquals(listOf(12L), chineseOnlyBatch.items.map { it.gallery.gid })

        val noAiBatch = RecommendationEngine.buildBatch(
            profile = profile,
            candidatesBySeed = mapOf("artist:koizumi" to listOf(ai, chinese)),
            readingGids = emptySet(),
            settings = settings(allowAi = false),
            generatedAt = 1L,
        )!!
        assertEquals(listOf(12L), noAiBatch.items.map { it.gallery.gid })
    }

    @Test
    fun hiddenTagPreferenceExcludesCandidatesCarryingIt() {
        val feedback = snapshot(
            preferences = listOf(preference("female:big breasts", TagPreferenceState.HIDE)),
        )
        val profile = RecommendationEngine.buildProfile(
            favorites = listOf(item(1L, "artist:koizumi", "parody:blue archive", "language:chinese")),
            feedback = feedback,
            sampleLimit = 30,
        )
        val hidden = item(10L, "artist:koizumi", "parody:blue archive", "female:big breasts", "language:chinese")
        val visible = item(11L, "artist:koizumi", "parody:blue archive", "language:chinese")
        val batch = RecommendationEngine.buildBatch(
            profile = profile,
            candidatesBySeed = mapOf("artist:koizumi" to listOf(hidden, visible)),
            readingGids = emptySet(),
            settings = settings(),
            generatedAt = 1L,
            feedback = feedback,
        )!!
        assertEquals(listOf(11L), batch.items.map { it.gallery.gid })
    }

    @Test
    fun notInterestedHidesGroupAndUndoRestoresIt() {
        val favorites = listOf(
            item(1L, "artist:koizumi", "parody:blue archive", "language:chinese"),
            item(2L, "artist:koizumi", "parody:blue archive", "language:chinese"),
        )
        val profile = RecommendationEngine.buildProfile(favorites = favorites, sampleLimit = 30)
        val a = item(10L, "artist:koizumi", "parody:blue archive", "language:chinese", rating = 4.9)
        val b = item(11L, "artist:koizumi", "parody:blue archive", "language:chinese", rating = 4.0)
        val grouping = MapRecommendationGrouping(mapOf(10L to 1L, 11L to 1L))
        val batch = RecommendationEngine.buildBatch(
            profile = profile,
            candidatesBySeed = mapOf("artist:koizumi" to listOf(a, b)),
            readingGids = emptySet(),
            settings = settings(),
            generatedAt = 1L,
            grouping = grouping,
        )!!
        val entry = NotInterestedEntry(
            gid = 11L,
            groupKey = batch.items.single().groupKey,
            memberGids = listOf(10L, 11L),
            tags = listOf("artist:koizumi", "parody:blue archive"),
        )
        val dismissed = snapshot(notInterested = listOf(entry))
        val reranked = RecommendationEngine.rerank(batch, dismissed)
        assertTrue(reranked.none { it.gallery.gid == 11L || it.groupMemberGids.contains(11L) })

        val restored = RecommendationEngine.rerank(batch, snapshot())
        assertTrue(restored.any { it.groupMemberGids.contains(11L) })
    }

    @Test
    fun rotationShowsThirtyGroupsPerPageAndWraps() {
        val items = (1L..70L).map { gid ->
            RecommendedGallery(
                gallery = item(gid, "artist:koizumi", "language:chinese"),
                score = 1.0 - gid / 1000.0,
                matchedTags = listOf("artist:koizumi"),
            )
        }
        assertEquals(30, RecommendationRotation.page(items, 0).size)
        assertEquals(30, RecommendationRotation.nextOffset(items, 0))
        assertEquals(10, RecommendationRotation.page(items, 60).size)
        assertEquals(0, RecommendationRotation.nextOffset(items, 60))
        assertEquals(0, RecommendationRotation.nextOffset(emptyList(), 0))
    }

    @Test
    fun favoriteSamplerUsesAtMostTwoPagesAndThirtyNewestUniqueFavorites() {
        val firstPage = (1L..25L).map { item(it, "artist:koizumi", "language:chinese") }
        val secondPage = (21L..45L).map { item(it, "artist:koizumi", "language:chinese") }
        val pages = listOf(
            com.ehgallery.app.data.model.FavoritesPage(items = firstPage, nextUrl = "p2"),
            com.ehgallery.app.data.model.FavoritesPage(items = secondPage, nextUrl = "p3"),
        )
        assertEquals(45, FavoriteSampler.uniqueCount(pages))
        val sample = FavoriteSampler.sample(pages, sampleLimit = 30)
        assertEquals(30, sample.favorites.size)
        assertEquals(2, sample.pagesRead)
        assertEquals(45, sample.allReadGids.size)
        // Newest-first order is preserved: 1..25 then 26..30.
        assertEquals((1L..30L).toList(), sample.favorites.map { it.gid })
        assertFalse(FavoriteSampler.shouldReadNextPage(30, hasNextPage = true))
        assertTrue(FavoriteSampler.shouldReadNextPage(29, hasNextPage = true))
    }

    @Test
    fun nullBatchWhenProfileHasNoTags() {
        val profile = RecommendationEngine.buildProfile(favorites = emptyList())
        val batch = RecommendationEngine.buildBatch(
            profile = profile,
            candidatesBySeed = emptyMap(),
            readingGids = emptySet(),
            settings = settings(),
            generatedAt = 1L,
        )
        assertNull(batch)
    }
}
