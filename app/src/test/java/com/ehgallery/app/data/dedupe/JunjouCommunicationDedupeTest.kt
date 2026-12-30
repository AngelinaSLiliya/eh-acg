package com.ehgallery.app.data.dedupe

import com.ehgallery.app.data.model.GalleryTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression for the user-reported (2026-12-30) "Junjou Communication" group:
 *
 *  A gid 4439610 (30p, 4.31, SoulDmashi)
 *    (C109)[Nanao Jyuukou (Nanao)]Blue Archive) [Chinese] Junjou Communication | 纯情 亲密交流[牛肉牛肉XSoulDmashi汉化] [Digital]
 *  B gid 4438870 (31p, 4.47, ShorelineTrans)
 *    [Nanao Jyuukou (Nanao)] Junjou Communication |  纯情亲密交流  (Blue Archive) [Chinese] [欶澜汉化组]  [Digital]
 *  C gid 4438529 (30p, 4.37, raicoolloo)
 *    [Nanao Jyuukou (Nanao)] Junjou Communication (Blue Archive) [Digital]
 *
 * A is missing the `(` before `Blue Archive)`. Before the fix the stray `)`
 * made A's signature uncertain and leaked "blue archive" into its main title
 * (`blue archive junjou communication`), so A vs B and A vs C were rejected
 * with TITLE_UNCERTAIN. A stray `)` whose preceding text is a recognised
 * tag/author/activity/language name is now repaired into an implicit `(...)`
 * group, so A parses like B/C: mainTitle "junjou communication", extras
 * ["blue archive"], no issues, certain=true.
 *
 * Author/group, category, pages (30/31/30: all pairwise diffs <= 1, within the
 * 3-page / 15% guard) and the real cover hashes all pass:
 * A-B d=9/a=1, A-C d=6/a=0, B-C d=7/a=1 (thresholds 10/10). Language is not a
 * guard in the matcher (LOVE RECETTE merges Japanese/Chinese/English versions),
 * so the Japanese C also joins the same group.
 *
 * gdata values (title, tags, filecount, rating, uploader, thumb) were fetched
 * from api.e-hentai.org on 2026-12-30.
 */
class JunjouCommunicationDedupeTest {
    private fun tags(vararg raw: String): List<GalleryTag> = raw.map {
        val i = it.indexOf(':')
        GalleryTag(it.substring(0, i), it.substring(i + 1))
    }

    private val meltyLikeShared = arrayOf(
        "parody:blue archive", "character:kei tendou", "character:sensei",
        "group:nanao heavy industries", "artist:nanao", "male:sole male",
    )

    private val junjouA = DedupeGalleryMeta(
        gid = 4439610L,
        token = "a4d6addf02",
        title = "(C109)[Nanao Jyuukou (Nanao)]Blue Archive) [Chinese] Junjou Communication | 纯情 亲密交流[牛肉牛肉XSoulDmashi汉化] [Digital]",
        category = "Doujinshi",
        uploader = "SoulDmashi",
        pages = 30,
        rating = 4.31,
        tags = tags(
            *meltyLikeShared,
            "language:chinese", "language:translated",
            "female:halo", "female:nakadashi", "female:sole female",
            "other:rough translation",
        ),
        // Real gdata chain fields: A is a revision, not the same chain as B/C.
        parentGid = 4439599L,
        firstGid = 4438786L,
    )

    private val junjouB = DedupeGalleryMeta(
        gid = 4438870L,
        token = "50a5ca35f9",
        title = "[Nanao Jyuukou (Nanao)] Junjou Communication |  纯情亲密交流  (Blue Archive) [Chinese] [欶澜汉化组]  [Digital]",
        category = "Doujinshi",
        uploader = "ShorelineTrans",
        pages = 31,
        rating = 4.47,
        tags = tags(
            *meltyLikeShared,
            "language:chinese", "language:translated",
            "female:halo", "female:nakadashi", "female:sole female",
            "female:squirting", "female:very long hair", "female:x-ray",
        ),
    )

    private val junjouC = DedupeGalleryMeta(
        gid = 4438529L,
        token = "568b3d6475",
        title = "[Nanao Jyuukou (Nanao)] Junjou Communication (Blue Archive) [Digital]",
        category = "Doujinshi",
        uploader = "raicoolloo",
        pages = 30,
        rating = 4.37,
        tags = tags(
            *meltyLikeShared,
            "language:japanese",
            "female:sole female", "female:very long hair",
        ),
    )

    // CoverHash of the real 250x348 gdata thumbnails:
    // A https://ehgt.org/w/02/912/05765-g8aa2qjo.webp
    // B https://ehgt.org/w/02/912/16397-s9lteu7t.webp
    // C https://ehgt.org/w/02/911/88438-cyxwofb4.webp
    private val hashA = DedupeCoverHash(
        dHash = 0x941e65432009c9a0UL.toLong(),
        aHash = 0xb1f8fcfcfdfcUL.toLong(),
    )
    private val hashB = DedupeCoverHash(
        dHash = 0xd01f694320494960UL.toLong(),
        aHash = 0xb5f8fcfcfdfcUL.toLong(),
    )
    private val hashC = DedupeCoverHash(
        dHash = 0xc21e65432049c9e0UL.toLong(),
        aHash = 0xb1f8fcfcfdfcUL.toLong(),
    )

    private val allHashes = mapOf(
        junjouA.gid to hashA,
        junjouB.gid to hashB,
        junjouC.gid to hashC,
    )

    @Test
    fun junjouCommunicationAllThreeVersionsNowMerge() {
        val sigA = DedupeTitleParser.parse(junjouA.title, junjouA)
        val sigB = DedupeTitleParser.parse(junjouB.title, junjouB)
        val sigC = DedupeTitleParser.parse(junjouC.title, junjouC)
        for (sig in listOf(sigA, sigB, sigC)) {
            assertEquals("junjou communication", sig.mainTitle)
            assertEquals(listOf("blue archive"), sig.extras)
            assertTrue(sig.numbers.isEmpty())
            assertTrue(sig.markers.isEmpty())
            assertTrue(sig.certain)
        }
        assertTrue(sigA.sameAs(sigB))
        assertTrue(sigA.sameAs(sigC))

        // Real cover hashes: every pair is within the 10/10 thresholds.
        assertEquals(9, hashA.dHashDistance(hashB))
        assertEquals(1, hashA.aHashDistance(hashB))
        assertEquals(6, hashA.dHashDistance(hashC))
        assertEquals(0, hashA.aHashDistance(hashC))
        assertEquals(7, hashB.dHashDistance(hashC))
        assertEquals(1, hashB.aHashDistance(hashC))

        assertEquals(DedupeMatchReason.MATCHED, DedupeMatcher.match(junjouA, junjouB, hashA, hashB).reason)
        assertEquals(DedupeMatchReason.MATCHED, DedupeMatcher.match(junjouA, junjouC, hashA, hashC).reason)
        assertEquals(DedupeMatchReason.MATCHED, DedupeMatcher.match(junjouB, junjouC, hashB, hashC).reason)

        val grouped = DedupeGrouper.group(listOf(junjouA, junjouB, junjouC), allHashes)
        assertEquals(1, grouped.groups.size)
        assertEquals(
            setOf(4439610L, 4438870L, 4438529L),
            grouped.groups.single().memberGids.toSet(),
        )
    }

    @Test
    fun missingCoverHashStillBlocksTheMerge() {
        // After the title repair the next gate is the mandatory cover hash.
        val result = DedupeMatcher.match(junjouA, junjouB, null, null)
        assertFalse(result.matched)
        assertEquals(DedupeMatchReason.MISSING_COVER, result.reason)
        assertEquals(3, DedupeGrouper.group(listOf(junjouA, junjouB, junjouC), emptyMap()).groups.size)
    }

    @Test
    fun unrecognizedProseBeforeStrayCloseStillMakesTheTitleUncertain() {
        // Only recognised bracket payloads are repaired. Arbitrary prose before
        // a stray `)` must not become an extra and match a well-formed title.
        val malformed = junjouA.copy(
            gid = 1L,
            title = "Work Extra) [Chinese]",
            pages = 20,
            parentGid = null,
            firstGid = null,
        )
        val wellFormed = junjouA.copy(
            gid = 2L,
            title = "Work (Extra) [Chinese]",
            pages = 20,
            parentGid = null,
            firstGid = null,
        )
        assertFalse(DedupeTitleParser.parse(malformed.title, malformed).certain)
        assertTrue(DedupeTitleParser.parse(wellFormed.title, wellFormed).certain)
        assertEquals(
            DedupeMatchReason.TITLE_UNCERTAIN,
            DedupeMatcher.match(malformed, wellFormed, hashA, hashB).reason,
        )
    }

    @Test
    fun onlyRoundCloseIsRepairedNotStraySquareClose() {
        // The repair is deliberately limited to a missing `(`; a missing `[`
        // still makes the signature uncertain.
        val malformed = junjouA.copy(
            gid = 3L,
            title = "[Nanao Jyuukou (Nanao)] Blue Archive] [Chinese] Junjou Communication [Digital]",
            pages = 20,
            parentGid = null,
            firstGid = null,
        )
        assertFalse(DedupeTitleParser.parse(malformed.title, malformed).certain)
        assertEquals(
            DedupeMatchReason.TITLE_UNCERTAIN,
            DedupeMatcher.match(malformed, junjouB, hashA, hashB).reason,
        )
    }

    @Test
    fun groupingVersionWasBumpedForTheMissingOpenBracketRepair() {
        // Old persisted auto groups must be rebuilt after the rule change.
        assertTrue(DEDUPE_GROUPING_VERSION >= 4)
    }
}
