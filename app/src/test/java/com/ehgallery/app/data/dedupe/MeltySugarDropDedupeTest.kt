package com.ehgallery.app.data.dedupe

import com.ehgallery.app.data.model.GalleryTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression for the user-reported (2026-12-30) HIGH:LAND "Melty Sugar Drop 2"
 * pair that was not folded in recommendations/search:
 *
 *  A gid 3534790 (38p, 4.50, lnstrumental)
 *    [HIGH:LAND (Takashima Shoa)] Melty Sugar Drop 2 (Blue Archive) [Chinese] [山樱汉化] [Digital]
 *  B gid 3490586 (35p, 4.66, ShorelineTrans)
 *    [HIGH:LAND (Takashima Shoa)] Melty Sugar Drop 2 (Sorairo Encore | 天蓝色的Encore) (Blue Archive) [Chinese] [欶澜汉化组] [Digital]
 *
 * Before the fix both parsed to `mainTitle = "melty sugar drop"` and issues
 * `{2}`, and author/group, category and pages (38 vs 35: diff 3 <= 3 and
 * 3 <= 15% of 35) all passed. The only failing check was TITLE_MISMATCH because
 * B's `(Sorairo Encore | 天蓝色的Encore)` was kept as extra information while A
 * has no such group. It is a bilingual title-alias group (the same `|` alias
 * separator as at the top level), so it is now ignored. The real cover hashes
 * of both thumbnails are dHash distance 0 / aHash distance 2, i.e. they pass
 * the 10/10 thresholds; a missing cover hash still blocks the merge.
 *
 * gdata values (title, tags, filecount, rating, uploader, thumb) were fetched
 * from api.e-hentai.org on 2026-12-30.
 */
class MeltySugarDropDedupeTest {
    private fun tags(vararg raw: String): List<GalleryTag> = raw.map {
        val i = it.indexOf(':')
        GalleryTag(it.substring(0, i), it.substring(i + 1))
    }

    private val sharedTags = arrayOf(
        "language:chinese", "language:translated", "parody:blue archive",
        "character:mari iochi", "character:sensei", "group:high land", "artist:takashima shoa",
        "male:sole male", "female:catgirl", "female:halo", "female:kemonomimi",
        "female:sole female", "other:full censorship",
    )

    private val meltyA = DedupeGalleryMeta(
        gid = 3534790L,
        token = "10343b2e72",
        title = "[HIGH:LAND (Takashima Shoa)] Melty Sugar Drop 2 (Blue Archive) [Chinese] [山樱汉化] [Digital]",
        category = "Doujinshi",
        uploader = "lnstrumental",
        pages = 38,
        rating = 4.50,
        tags = tags(*sharedTags),
    )

    private val meltyB = DedupeGalleryMeta(
        gid = 3490586L,
        token = "80264abfa0",
        title = "[HIGH:LAND (Takashima Shoa)] Melty Sugar Drop 2 (Sorairo Encore | 天蓝色的Encore) (Blue Archive) [Chinese] [欶澜汉化组] [Digital]",
        category = "Doujinshi",
        uploader = "ShorelineTrans",
        pages = 35,
        rating = 4.66,
        tags = tags(*sharedTags, "female:nakadashi", "female:x-ray"),
    )

    // CoverHash of the real 250x355 gdata thumbnails:
    // A https://ehgt.org/w/02/002/50884-91l4814h.webp
    // B https://ehgt.org/w/01/972/98394-51qbq9hk.webp
    private val hashA = DedupeCoverHash(
        dHash = 0x93ac3dacb2f3f3b3UL.toLong(),
        aHash = 0xc10207067f3b3d5fUL.toLong(),
    )
    private val hashB = DedupeCoverHash(
        dHash = 0x93ac3dacb2f3f3b3UL.toLong(),
        aHash = 0xc10007067f393d5fUL.toLong(),
    )

    @Test
    fun meltySugarDropChineseVersionsNowMerge() {
        val sigA = DedupeTitleParser.parse(meltyA.title, meltyA)
        val sigB = DedupeTitleParser.parse(meltyB.title, meltyB)
        assertEquals("melty sugar drop", sigA.mainTitle)
        assertEquals("melty sugar drop", sigB.mainTitle)
        assertEquals(listOf("blue archive"), sigA.extras)
        assertEquals(listOf("blue archive"), sigB.extras)
        assertEquals(setOf(2), sigA.numbers)
        assertEquals(setOf(2), sigB.numbers)
        assertTrue(sigA.certain)
        assertTrue(sigB.certain)
        assertTrue(sigA.sameAs(sigB))

        // Real cover hashes: both distances are within the 10/10 thresholds.
        assertEquals(0, hashA.dHashDistance(hashB))
        assertEquals(2, hashA.aHashDistance(hashB))

        val result = DedupeMatcher.match(meltyA, meltyB, hashA, hashB)
        assertTrue(result.detail, result.matched)
        assertEquals(DedupeMatchReason.MATCHED, result.reason)

        val grouped = DedupeGrouper.group(
            listOf(meltyA, meltyB),
            mapOf(meltyA.gid to hashA, meltyB.gid to hashB),
        )
        assertEquals(1, grouped.groups.size)
        assertEquals(setOf(3534790L, 3490586L), grouped.groups.single().memberGids.toSet())
    }

    @Test
    fun userReportedSpellingOfTheAliasAlsoParsesTheSame() {
        // The screenshot text differs slightly from gdata ("Sora iro" / extra
        // spaces / 软澜 vs 欶澜); the alias rule must not depend on that spelling.
        val reported = meltyB.copy(
            title = "[HIGH:LAND (Takashima Shoa)] Melty Sugar Drop 2 (Sora iro Encore | 天蓝色的 Encore) (Blue Archive) [Chinese] [软澜汉化组] [Digital]",
        )
        val sig = DedupeTitleParser.parse(reported.title, reported)
        assertEquals("melty sugar drop", sig.mainTitle)
        assertEquals(listOf("blue archive"), sig.extras)
        assertEquals(setOf(2), sig.numbers)
        assertTrue(sig.certain)
        val result = DedupeMatcher.match(meltyA, reported, hashA, hashB)
        assertTrue(result.detail, result.matched)
    }

    @Test
    fun missingCoverHashStillBlocksTheMerge() {
        // Once the extras mismatch is fixed the next gate is the mandatory
        // cover hash: without a hash on either side the pair must stay apart.
        val result = DedupeMatcher.match(meltyA, meltyB, null, null)
        assertFalse(result.matched)
        assertEquals(DedupeMatchReason.MISSING_COVER, result.reason)
        assertEquals(2, DedupeGrouper.group(listOf(meltyA, meltyB), emptyMap()).groups.size)
    }

    @Test
    fun additionalInformationDifferencesStillBlockTheMerge() {
        // Plain and same-script additional information is still compared
        // strictly; only the bilingual pipe alias is ignored.
        val a = meltyA.copy(gid = 1L, title = "Work (Series A) [Chinese]", pages = 20)
        val b = meltyB.copy(gid = 2L, title = "Work (Series B) [Chinese]", pages = 20)
        assertEquals(
            DedupeMatchReason.TITLE_MISMATCH,
            DedupeMatcher.match(a, b, hashA, hashB).reason,
        )

        // A same-script `(A | B)` group is NOT a bilingual alias: it stays an
        // extra and must match.
        val pipeSameScript = meltyA.copy(
            gid = 3L,
            title = "Work (Series A | Series B) [Chinese]",
            pages = 20,
        )
        val plain = meltyB.copy(gid = 4L, title = "Work [Chinese]", pages = 20)
        assertEquals(
            DedupeMatchReason.TITLE_MISMATCH,
            DedupeMatcher.match(pipeSameScript, plain, hashA, hashB).reason,
        )

        // `(Blue Archive | 蔚蓝档案)` matches `parody:blue archive`, so it is
        // content and must not be dropped like an untagged alias.
        val taggedPipe = meltyA.copy(
            gid = 5L,
            title = "Work (Blue Archive | 蔚蓝档案) [Chinese]",
            pages = 20,
        )
        val plainWork = meltyB.copy(gid = 6L, title = "Work [Chinese]", pages = 20)
        assertEquals(
            DedupeMatchReason.TITLE_MISMATCH,
            DedupeMatcher.match(taggedPipe, plainWork, hashA, hashB).reason,
        )
    }

    @Test
    fun groupingVersionWasBumpedForTheAliasRule() {
        // Old persisted auto groups must be rebuilt after the rule change.
        assertTrue(DEDUPE_GROUPING_VERSION >= 3)
    }
}
