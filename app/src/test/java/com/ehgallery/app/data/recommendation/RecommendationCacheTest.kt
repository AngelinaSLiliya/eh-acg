package com.ehgallery.app.data.recommendation

import com.ehgallery.app.data.model.GalleryItem
import com.ehgallery.app.data.model.GalleryTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** JVM tests for the atomic JSON recommendation cache (1.2 schema). */
class RecommendationCacheTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun file(): File = File(temporaryFolder.root, "recommendation_cache.json")

    private fun sampleBatch(generatedAt: Long = 1_700_000_000_000L): RecommendationBatch =
        RecommendationBatch(
            generatedAt = generatedAt,
            sampleCount = 30,
            topTags = listOf(
                RecommendationTag("parody", "blue archive", 12, 1.2),
                RecommendationTag("artist", "koizumi", 7, 0.9),
            ),
            seedTags = listOf("parody:blue archive", "artist:koizumi"),
            items = listOf(
                RecommendedGallery(
                    gallery = GalleryItem(
                        gid = 4038697L,
                        token = "248e8cb40d",
                        title = "The Fool and Hideyoshi Overnight",
                        pages = 19,
                        rating = 4.5,
                        tags = listOf(
                            GalleryTag("parody", "blue archive"),
                            GalleryTag("language", "english"),
                        ),
                    ),
                    score = 0.72,
                    matchedTags = listOf("parody:blue archive", "artist:koizumi"),
                    seedTags = listOf("parody:blue archive"),
                    groupKey = "g:1",
                    groupMemberGids = listOf(4038697L, 4038698L),
                    groupCount = 2,
                    primaryReason = "收藏相似",
                ),
                RecommendedGallery(
                    gallery = GalleryItem(gid = 42L, token = "abcdef123456", title = "Second"),
                    score = 0.4,
                    matchedTags = listOf("artist:koizumi"),
                    seedTags = listOf("artist:koizumi"),
                    groupKey = "gid:42",
                    groupMemberGids = listOf(42L),
                    groupCount = 1,
                    primaryReason = "标签偏好",
                ),
            ),
            chineseOnly = true,
            allowAi = false,
            includeFavorited = false,
            favoritePoolGids = listOf(7L, 8L),
            algorithmVersion = RecommendationEngine.ALGORITHM_VERSION,
            groupingVersion = RecommendationEngine.GROUPING_VERSION,
            profileVersion = 5L,
            groupCount = 2,
            excludedGroupCount = 1,
            hubTags = listOf("female:big breasts"),
        )

    @Test
    fun saveThenLoadRoundTripsTheWholeBatch() {
        val cache = RecommendationCache(file())
        assertTrue(cache.save(sampleBatch()))
        assertTrue(file().isFile)

        val loaded = RecommendationCache(file()).load()
        assertNotNull(loaded)
        val batch = loaded!!
        assertEquals(2, batch.items.size)
        assertEquals("g:1", batch.items[0].groupKey)
        assertEquals(listOf(4038697L, 4038698L), batch.items[0].groupMemberGids)
        assertEquals("收藏相似", batch.items[0].primaryReason)
        assertEquals(2, batch.items[0].groupCount)
        assertEquals(RecommendationEngine.ALGORITHM_VERSION, batch.algorithmVersion)
        assertEquals(RecommendationEngine.GROUPING_VERSION, batch.groupingVersion)
        assertEquals(5L, batch.profileVersion)
        assertEquals(2, batch.groupCount)
        assertEquals(1, batch.excludedGroupCount)
        assertEquals(listOf("female:big breasts"), batch.hubTags)
        assertEquals(listOf(7L, 8L), batch.favoritePoolGids)
        assertEquals(0.72, batch.items[0].score, 0.0001)
    }

    @Test
    fun newBatchIsCompatibleWithTheCurrentEngine() {
        val batch = sampleBatch()
        val cache = RecommendationCache(file())
        assertTrue(cache.isCompatible(batch))
        assertTrue(cache.save(batch))
        assertNotNull(RecommendationCache(file()).loadCompatible())
    }

    @Test
    fun legacyJsonWithoutNewFieldsDecodesButIsIncompatible() {
        // Shape written by 1.1.x: no algorithmVersion / groupingVersion /
        // profileVersion / group fields, and the removed sampleSize /
        // samplingMode keys are present and must be ignored.
        val legacy = """
            {
              "generatedAt": 1700000000000,
              "sampleCount": 30,
              "topTags": [{"namespace":"artist","name":"koizumi","count":3,"weight":1.0}],
              "seedTags": ["artist:koizumi"],
              "items": [{
                "gallery": {"gid": 1, "token": "tok", "title": "Old"},
                "score": 0.5,
                "matchedTags": ["artist:koizumi"],
                "seedTags": ["artist:koizumi"]
              }],
              "chineseOnly": false,
              "allowAi": true,
              "includeFavorited": false,
              "sampleSize": 50,
              "samplingMode": "RANDOM"
            }
        """.trimIndent()
        file().writeText(legacy, Charsets.UTF_8)
        val cache = RecommendationCache(file())
        val loaded = cache.load()
        assertNotNull(loaded)
        assertEquals(1, loaded!!.algorithmVersion)
        assertEquals(0, loaded.groupingVersion)
        assertEquals(1, loaded.items.size)
        assertEquals("", loaded.items[0].groupKey)
        assertFalse(cache.isCompatible(loaded))
        assertNull(cache.loadCompatible())
    }

    @Test
    fun legacyCacheWithAlgorithmOneIsNotReused() {
        val legacy = sampleBatch().copy(algorithmVersion = 1, groupingVersion = 0)
        val cache = RecommendationCache(file())
        assertFalse(cache.isCompatible(legacy))
        assertTrue(cache.save(legacy))
        assertNull(RecommendationCache(file()).loadCompatible())
        // load() still returns the decodable legacy batch for diagnostics.
        assertNotNull(RecommendationCache(file()).load())
    }

    @Test
    fun corruptOrEmptyFileBehavesAsNoCache() {
        file().writeText("{not-json", Charsets.UTF_8)
        assertNull(RecommendationCache(file()).load())
        file().writeText("", Charsets.UTF_8)
        assertNull(RecommendationCache(file()).load())
    }

    @Test
    fun clearRemovesFileAndAnyLeftoverTempFile() {
        val cache = RecommendationCache(file())
        assertTrue(cache.save(sampleBatch()))
        cache.clear()
        assertFalse(file().exists())
        assertNull(RecommendationCache(file()).load())
    }
}
