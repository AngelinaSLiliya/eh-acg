package com.ehgallery.app.data.dedupe

import com.ehgallery.app.data.model.GalleryTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for the real screenshots reported by the user (2026-12-29):
 * the HIGH:LAND "LOVE RECETTE" recommendation rows and the "Houkago Kyouhansha"
 * tag-search rows were not merged because `(Blue Archive)` was embedded in the
 * main-title key, so a version with `(Blue Archive)` in the first segment
 * (`LOVE RECETTE (Blue Archive) [English]`) got a different key than a version
 * with the same extra inside a `|` subtitle (`LOVE RECETTE | ... (Blue Archive)`).
 */
class RealSampleDedupeTest {
    private fun tags(vararg raw: String): List<GalleryTag> = raw.map {
        val i = it.indexOf(':')
        GalleryTag(it.substring(0, i), it.substring(i + 1))
    }

    private fun meta(gid: Long, title: String, pages: Int, language: String = "chinese"): DedupeGalleryMeta =
        DedupeGalleryMeta(
            gid = gid,
            token = "tok$gid",
            title = title,
            category = "Doujinshi",
            posted = 1L,
            pages = pages,
            rating = 4.5,
            tags = tags(
                "language:$language", "language:translated", "parody:blue archive",
                "character:fuuka aikiyo", "character:sensei", "group:high land", "artist:takashima shoa",
                "male:sole male", "female:halo", "female:horns", "female:sole female", "female:twintails",
                "other:full censorship",
            ),
        )

    private val recette = listOf(
        meta(3638311L, "[HIGH:LAND (Takashima Shoa)] LOVE RECETTE (Blue Archive) [Chinese] [白杨汉化组] [Decensored] [Digital]", 24),
        meta(3534791L, "[HIGH:LAND (Takashima Shoa)] LOVE RECETTE (Blue Archive) [Chinese] [山樱汉化] [Digital]", 26),
        meta(3499969L, "[HIGH:LAND (Takashima Shoa)] LOVE RECETTE | Recipe for Love (Blue Archive) [English] [head empty] [Digital]", 25, "english"),
        meta(3492449L, "[HIGH:LAND (Takashima Shoa)] LOVE RECETTE | 러브 르쎄뜨 (Blue Archive) [Korean] [Digital]", 22, "korean"),
        meta(3490680L, "[HIGH:LAND (Takashima Shoa)] LOVE RECETTE (Blue Archive) [Chinese] [白杨汉化组] [Digital]", 26),
        meta(3490170L, "[HIGH:LAND (Takashima Shoa)] LOVE RECETTE (Blue Archive) [Digital]", 24, "japanese"),
    )

    private val kyouhan = listOf(
        meta(4293383L, "[HIGH:LAND (Takashima Shoa)] Houkago Kyouhansha - After school Accomplice. (Blue Archive) [English] [Pinandhita論理型] [Digital]", 33, "english"),
        meta(4236263L, "[HIGH:LAND (Takashima Shoa)] Houkago Kyouhansha - After school Accomplice. (Blue Archive) [English] [BigGlobes] [Digital]", 32, "english"),
        meta(4123208L, "[HIGH:LAND (Takashima Shoa)] Houkago Kyouhansha - After school Accomplice. | 방과 후 공범자 (Blue Archive) [Korean] [Digital]", 31, "korean"),
        meta(4122543L, "[HIGH:LAND (Takashima Shoa)] Houkago Kyouhansha - After school Accomplice. | 放学后的共犯 (Blue Archive) [Chinese] [欶澜汉化组] [Digital]", 32),
        meta(4121284L, "[HIGH:LAND (Takashima Shoa)] Houkago Kyouhansha - After school Accomplice. (Blue Archive) [Digital]", 32, "japanese"),
    )

    private val hash = DedupeCoverHash(0L, 0L)

    @Test
    fun additionalInfoPositionDoesNotChangeTheMainTitle() {
        val before = DedupeTitleParser.parse("LOVE RECETTE (Blue Archive) [English]", recette[2])
        val after = DedupeTitleParser.parse("LOVE RECETTE | Recipe for Love (Blue Archive) [English]", recette[2])
        assertEquals("love recette", before.mainTitle)
        assertEquals("love recette", after.mainTitle)
        assertEquals(listOf("blue archive"), before.extras)
        assertEquals(listOf("blue archive"), after.extras)
        assertTrue(before.sameAs(after))
    }

    @Test
    fun loveRecetteChineseEnglishJapaneseVersionsMergeIntoOneGroup() {
        val result = DedupeGrouper.group(recette, recette.associate { it.gid to hash })
        assertEquals(2, result.groups.size)
        val merged = result.groups.first { it.memberGids.size > 1 }
        assertEquals(
            setOf(3638311L, 3534791L, 3499969L, 3490680L, 3490170L),
            merged.memberGids.toSet(),
        )
        // The 22-page Korean version is kept separate by the strict group page
        // guard (24..26 vs 22 = 4 pages > 3 and > 15% of 22 = 3.3).
        assertEquals(listOf(3492449L), result.groups.first { it.memberGids.size == 1 }.memberGids)
    }

    @Test
    fun houkagoKyouhanshaAllFiveVersionsMergeIntoOneGroup() {
        val result = DedupeGrouper.group(kyouhan, kyouhan.associate { it.gid to hash })
        assertEquals(1, result.groups.size)
        assertEquals(
            setOf(4293383L, 4236263L, 4123208L, 4122543L, 4121284L),
            result.groups.single().memberGids.toSet(),
        )
    }

    @Test
    fun differentAdditionalInformationStillBlocksTheMerge() {
        val a = meta(1L, "Work (Series A) [Chinese]", 20)
        val b = meta(2L, "Work | subtitle (Series B) [English]", 20, "english")
        val result = DedupeMatcher.match(a, b, hash, hash)
        // Additional-information differences are reported as TITLE_MISMATCH
        // (the detail mentions the differing extras).
        assertEquals(DedupeMatchReason.TITLE_MISMATCH, result.reason)
    }
}
