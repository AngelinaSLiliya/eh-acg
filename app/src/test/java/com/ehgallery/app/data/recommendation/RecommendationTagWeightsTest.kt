package com.ehgallery.app.data.recommendation

import com.ehgallery.app.data.model.GalleryCategory
import com.ehgallery.app.data.model.GalleryItem
import com.ehgallery.app.data.model.GalleryTag
import com.ehgallery.app.data.model.RecommendationSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests for the namespace weight table that drives the recommendation engine:
 * work/series (`parody`) tags are boosted, content tags are the neutral
 * baseline, and artist/group/circle tags are reduced but still contribute.
 */
class RecommendationTagWeightsTest {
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
    fun namespaceWeightsRankParodyAboveContentAboveArtistAndGroup() {
        // The explicit table: work/series > content baseline > creator tags.
        assertEquals(1.5, RecommendationTagWeights.PARODY, 0.0)
        assertEquals(1.1, RecommendationTagWeights.CHARACTER, 0.0)
        assertEquals(1.0, RecommendationTagWeights.CONTENT, 0.0)
        assertEquals(0.7, RecommendationTagWeights.COSPLAYER, 0.0)
        assertEquals(0.8, RecommendationTagWeights.ARTIST, 0.0)
        assertEquals(0.7, RecommendationTagWeights.GROUP, 0.0)
        assertEquals(0.7, RecommendationTagWeights.CIRCLE, 0.0)

        val parody = TagPriors.staticWeight("parody:blue archive")
        val character = TagPriors.staticWeight("character:kikyou")
        val content = TagPriors.staticWeight("female:big breasts")
        val artist = TagPriors.staticWeight("artist:koizumi")
        val group = TagPriors.staticWeight("group:some circle")
        val circle = TagPriors.staticWeight("circle:some circle")
        assertTrue("parody must beat content", parody > content)
        assertTrue("content must beat artist", content > artist)
        assertTrue("content must beat group", content > group)
        assertTrue("parody must beat character", parody > character)
        assertTrue("character is slightly above content", character > content)
        assertTrue("artist must still contribute", artist > 0.0)
        assertTrue("group must still contribute", group > 0.0)
        assertEquals(group, circle, 0.0)
        assertEquals(RecommendationTagWeights.GROUP, RecommendationEngine.namespaceWeight("group"), 0.0)

        // Ignored namespaces and the AI tag never carry a static weight.
        assertEquals(0.0, TagPriors.staticWeight("language:chinese"), 0.0)
        assertEquals(0.0, TagPriors.staticWeight("other:ai generated"), 0.0)

        // TagWeightModel uses the same table: with a one-document corpus the
        // IDF blend is 1.0, so the weights are exactly the namespace weights.
        val model = TagWeightModel.build(
            listOf(
                listOf(
                    "parody:blue archive",
                    "female:big breasts",
                    "artist:koizumi",
                    "group:some circle",
                    "language:chinese",
                ),
            ),
        )
        assertEquals(1.5, model.weight("parody:blue archive"), 1e-9)
        assertEquals(1.0, model.weight("female:big breasts"), 1e-9)
        assertEquals(0.8, model.weight("artist:koizumi"), 1e-9)
        assertEquals(0.7, model.weight("group:some circle"), 1e-9)
        assertTrue(model.terms(listOf("parody:blue archive", "language:chinese")).keys == setOf("parody:blue archive"))
    }

    @Test
    fun profileAndSeedsRankParodyAboveContentAndCreatorTags() {
        val feedback = snapshot(
            preferences = listOf(
                preference("parody:blue archive", TagPreferenceState.LIKE),
                preference("character:kikyou", TagPreferenceState.LIKE),
                preference("female:big breasts", TagPreferenceState.LIKE),
                preference("artist:koizumi", TagPreferenceState.LIKE),
                preference("group:some circle", TagPreferenceState.LIKE),
            ),
        )
        val profile = RecommendationEngine.buildProfile(
            favorites = emptyList(),
            feedback = feedback,
            now = 1_700_000_000_000L,
        )

        // Cold start: preference weight 2.0 x idf 1.0 x namespace weight.
        val byName = profile.tags.associateBy { it.fullName }
        assertEquals(3.0, byName.getValue("parody:blue archive").weight, 1e-9)
        assertEquals(2.2, byName.getValue("character:kikyou").weight, 1e-9)
        assertEquals(2.0, byName.getValue("female:big breasts").weight, 1e-9)
        assertEquals(1.6, byName.getValue("artist:koizumi").weight, 1e-9)
        assertEquals(1.4, byName.getValue("group:some circle").weight, 1e-9)
        assertEquals(
            listOf(
                "parody:blue archive",
                "character:kikyou",
                "female:big breasts",
                "artist:koizumi",
                "group:some circle",
            ),
            profile.tags.map { it.fullName },
        )
        assertEquals("parody:blue archive", profile.seeds.first().fullName)
        assertTrue(profile.seeds.any { it.fullName == "artist:koizumi" })
        assertTrue(profile.seeds.any { it.fullName == "group:some circle" })
    }

    @Test
    fun parodyCandidateOutranksContentArtistAndGroupCandidates() {
        val favorites = listOf(
            item(
                1L,
                "parody:blue archive", "character:kikyou", "female:big breasts",
                "male:sole male", "artist:koizumi", "group:some circle", "language:chinese",
            ),
            item(
                2L,
                "parody:blue archive", "character:kikyou", "female:big breasts",
                "male:sole male", "artist:koizumi", "group:some circle", "language:chinese",
            ),
        )
        val profile = RecommendationEngine.buildProfile(
            favorites = favorites,
            sampleLimit = 30,
            now = 1_700_000_000_000L,
        )
        // All five candidates share the same rating/category/language and the
        // same female tag; only the matched namespace differs. Equal tags in
        // both favorites mean every tag has the same IDF, isolating the
        // namespace weights.
        val work = item(100L, "parody:blue archive", "female:big breasts", "language:chinese")
        val content = item(101L, "male:sole male", "female:big breasts", "language:chinese")
        val artist = item(102L, "artist:koizumi", "female:big breasts", "language:chinese")
        val group = item(103L, "group:some circle", "female:big breasts", "language:chinese")
        val unrelated = item(104L, "parody:other work", "female:big breasts", "language:chinese")

        val batch = RecommendationEngine.buildBatch(
            profile = profile,
            candidatesBySeed = mapOf("parody:blue archive" to listOf(work, content, artist, group, unrelated)),
            readingGids = emptySet(),
            settings = settings(),
            generatedAt = 1_700_000_000_000L,
        )!!

        assertEquals(listOf(100L, 101L, 102L, 103L, 104L), batch.items.map { it.gallery.gid })
        val scores = batch.items.associate { it.gallery.gid to it.score }
        assertTrue("parody match must outrank content match", scores.getValue(100L) > scores.getValue(101L))
        assertTrue("content match must outrank artist match", scores.getValue(101L) > scores.getValue(102L))
        assertTrue("artist match must still outrank a non-matching parody", scores.getValue(102L) > scores.getValue(104L))
        assertTrue("artist match must outrank group match", scores.getValue(102L) > scores.getValue(103L))
        assertTrue("group match must still contribute", scores.getValue(103L) > scores.getValue(104L))

        // matchedTags are ordered by contribution: parody first for the work
        // candidate, while the neutral female tag outranks the reduced artist
        // tag for the artist candidate.
        val itemsByGid = batch.items.associateBy { it.gallery.gid }
        assertEquals("parody:blue archive", itemsByGid.getValue(100L).matchedTags.first())
        val artistMatched = itemsByGid.getValue(102L).matchedTags
        assertTrue(artistMatched.contains("artist:koizumi"))
        assertTrue(
            artistMatched.indexOf("female:big breasts") < artistMatched.indexOf("artist:koizumi"),
        )
    }

    @Test
    fun seedSelectionKeepsParodyEvenWhenContentAndCharacterTagsDominate() {
        // Content / character / artist / group tags appear in all 10 favorites
        // and therefore outweigh the single parody tag. The seed guarantee must
        // still keep one parody seed and replace the weakest creator seed.
        val favorites = (1L..10L).map { gid ->
            if (gid == 1L) {
                item(
                    gid,
                    "character:kikyou", "female:big breasts", "male:sole male",
                    "artist:koizumi", "group:some circle", "parody:blue archive", "language:chinese",
                )
            } else {
                item(
                    gid,
                    "character:kikyou", "female:big breasts", "male:sole male",
                    "artist:koizumi", "group:some circle", "language:chinese",
                )
            }
        }
        val profile = RecommendationEngine.buildProfile(
            favorites = favorites,
            sampleLimit = 30,
            now = 1_700_000_000_000L,
        )

        // Sanity check: by raw weight, parody is not in the top five.
        val topFive = profile.tags.take(RecommendationEngine.MAX_SEEDS).map { it.namespace }
        assertTrue(topFive.isNotEmpty())
        assertTrue("parody should be outweighed before seed selection", "parody" !in topFive)

        assertEquals(RecommendationEngine.MAX_SEEDS, profile.seeds.size)
        assertTrue(
            "parody seed must be guaranteed",
            profile.seeds.any { it.fullName == "parody:blue archive" },
        )
        assertTrue(profile.seeds.any { it.fullName == "character:kikyou" })
        assertTrue(profile.seeds.any { it.fullName == "female:big breasts" })
        assertTrue("the weakest creator seed is replaced", profile.seeds.none { it.namespace == "group" })
    }

    @Test
    fun hubSelectionPrefersParodyOverArtistAndGroupWithEqualCooccurrence() {
        val documents = listOf(
            listOf("character:kikyou", "parody:blue archive", "group:some circle"),
            listOf("character:kikyou", "parody:blue archive", "group:some circle"),
            listOf("character:kikyou", "artist:koizumi"),
            listOf("character:kikyou", "artist:koizumi"),
        )
        val model = CooccurrenceModel.build(documents)
        val hubs = model.hubCandidates(
            seeds = listOf("character:kikyou"),
            idf = { 1.0 },
            limit = 3,
        )
        assertEquals(
            listOf("parody:blue archive", "artist:koizumi", "group:some circle"),
            hubs.map { it.fullName },
        )
        // Equal P(hub | seed) = 0.5, so the order is the namespace weight.
        assertEquals(0.75, hubs[0].score, 1e-9)
        assertEquals(0.4, hubs[1].score, 1e-9)
        assertEquals(0.35, hubs[2].score, 1e-9)
    }
}
