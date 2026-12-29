package com.ehgallery.app.data.dedupe

import com.ehgallery.app.data.model.GalleryItem
import com.ehgallery.app.data.model.GalleryTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** JVM tests for the 1.2 conservative dedupe rules, store, visibility planner and gate. */
class DedupeDataTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun tags(vararg raw: String): List<GalleryTag> = raw.map {
        val separator = it.indexOf(':')
        GalleryTag(it.substring(0, separator), it.substring(separator + 1))
    }

    private fun authorTags(language: String = "chinese"): List<GalleryTag> = buildList {
        add(GalleryTag("language", language))
        add(GalleryTag("language", "translated"))
        add(GalleryTag("group", "fatalpulse"))
        add(GalleryTag("artist", "asanagi"))
    }

    private fun meta(
        gid: Long,
        title: String,
        pages: Int,
        tags: List<GalleryTag> = authorTags(),
        category: String = "Doujinshi",
        rating: Double = 4.0,
        posted: Long = 1_700_000_000L + gid,
        firstGid: Long? = null,
        currentGid: Long? = null,
    ): DedupeGalleryMeta = DedupeGalleryMeta(
        gid = gid,
        token = "tok$gid",
        title = title,
        category = category,
        posted = posted,
        pages = pages,
        rating = rating,
        tags = tags,
        firstGid = firstGid,
        currentGid = currentGid,
    )

    private val sameHash = DedupeCoverHash(0L, 0L)

    private fun hashes(vararg gids: Long): Map<Long, DedupeCoverHash> =
        gids.associateWith { sameHash }

    private val kijouin63 = "[Fatalpulse (Asanagi)] Kijouin Sensei no Harem LIVE - Kijouin Sensei&#039;s Harem Project | VictimGirls 騎乘院老師的後宮計畫 [Chinese] [Decensored] [Digital]"
    private val kijouin62 = "[Fatalpulse (Asanagi)] Kijouin Sensei no Harem LIVE - Kijouin Sensei&#039;s Harem Project | 骑乘院老师的后宫计划 [Chinese] [白杨汉化组] [Digital]"
    private val kijouin60ai = "[Fatalpulse (Asanagi)] Kijouin Sensei no Harem LIVE - Kijouin Sensei&#039;s Harem Project [Digital] [Chinese] [AI Translation]"
    private val kijouin60en = "[Fatalpulse (Asanagi)] Kijouin Sensei no Harem LIVE - Kijouin Sensei&#039;s Harem Project [English] [Digital]"
    private val nek55 = "[Fatalpulse (Asanagi)] Nekozoku Musume wa Ningen o Kau. - CAT GIRLS KEEP A HUMAN | VictimGirls 飼養人類的貓娘。 [Chinese] [Decensored] [Digital]"
    private val nek52 = "[Fatalpulse (Asanagi)] Nekozoku Musume wa Ningen o Kau. - CAT GIRLS KEEP A HUMAN | 猫族少女养了个人类。[Chinese] [白杨汉化组] [Digital]"
    private val nek57 = "[Fatalpulse (Asanagi)] Nekozoku Musume wa Ningen o Kau. - CAT GIRLS KEEP A HUMAN [Chinese] [Digital]"
    private val kikyouZh = "[Fatalpulse (Asanagi)] Kikyou vs Kazusa (Blue Archive) [Chinese]"
    private val kikyouEn = "[Fatalpulse (Asanagi)] Kikyou vs Kazusa (Blue Archive) [English]"
    private val musumeZh = "[Asanagi] Musume to Issho ni Cosplay AV Debut suru 39-sai [Chinese] [無邪気漢化組]"
    private val musumeEn = "[Asanagi] Musume to Issho ni Cosplay AV Debut suru 39-sai [English] [Fated Circle]"

    @Test
    fun realKijouinFourVersionsMergeIntoOneGroup() {
        val metas = listOf(
            meta(3853040L, kijouin63, 63),
            meta(3495208L, kijouin62, 62),
            meta(3493971L, kijouin60ai, 60),
            meta(3531172L, kijouin60en, 60, tags = authorTags("english") + GalleryTag("parody", "fate grand order")),
        )
        val result = DedupeGrouper.group(metas, hashes(3853040L, 3495208L, 3493971L, 3531172L))
        assertEquals(1, result.groups.size)
        assertEquals(setOf(3853040L, 3495208L, 3493971L, 3531172L), result.groups.single().memberGids.toSet())
    }

    @Test
    fun nekozokuDoesNotChain52And57Through55() {
        val metas = listOf(
            meta(4136470L, nek55, 55),
            meta(3717828L, nek52, 52),
            meta(3717694L, nek57, 57),
        )
        val result = DedupeGrouper.group(metas, hashes(4136470L, 3717828L, 3717694L))
        assertEquals(2, result.groups.size)
    }

    @Test
    fun jinseiKikyouAndMusumeSamplesMerge() {
        val jinsei = listOf(
            meta(3599800L, "[Fatalpulse (Asanagi)] Jinsei Recycle - RECYCLE of the LIFE | VictimGirls 人生RECYCLE [Chinese] [Decensored] [Digital]", 55),
            meta(3278614L, "[Fatalpulse (Asanagi)] Jinsei Recycle - RECYCLE of the LIFE [Chinese] [柚香農業] [Digital]", 53),
        )
        assertEquals(1, DedupeGrouper.group(jinsei, hashes(3599800L, 3278614L)).groups.size)

        val kikyou = listOf(
            meta(3922878L, kikyouZh, 5),
            meta(3912264L, kikyouEn, 5, tags = authorTags("english")),
        )
        assertEquals(1, DedupeGrouper.group(kikyou, hashes(3922878L, 3912264L)).groups.size)

        val asanagiOnly = tags("artist:asanagi")
        val musume = listOf(
            meta(3283040L, musumeZh, 6, tags = asanagiOnly),
            meta(3287342L, musumeEn, 5, tags = asanagiOnly + GalleryTag("language", "english")),
        )
        // Conservative trade-off: 6 vs 5 pages differs by 1, which is > 15% of the smaller\n        // count (0.75), so the strict rule keeps them separate even though the titles match.\n        assertEquals(2, DedupeGrouper.group(musume, hashes(3283040L, 3287342L)).groups.size)
    }

    @Test
    fun garekiVolumesAndCollectionsDoNotMerge() {
        val metas = listOf("Gareki 22", "Gareki 25", "Gareki 32", "Gareki 39", "Gareki 40", "Gareki 1-37")
            .mapIndexed { index, title -> meta(100L + index, title, 20) }
        val result = DedupeGrouper.group(metas, metas.associate { it.gid to sameHash })
        assertEquals(6, result.groups.size)
    }

    @Test
    fun goblinSingleVolumeAndBundleDoNotMerge() {
        val metas = listOf(
            meta(1L, "Goblin Suki Suki Elf Musume 2", 5),
            meta(2L, "Goblin Suki Suki Elf Musume | 1+2", 19),
        )
        assertEquals(2, DedupeGrouper.group(metas, hashes(1L, 2L)).groups.size)
    }

    @Test
    fun additionalInformationMustMatch() {
        val metas = listOf(
            meta(1L, "Work (Series A) [Chinese]", 20),
            meta(2L, "Work (Series B) [Chinese]", 20),
            meta(3L, "Work (C108) [Chinese]", 20),
            meta(4L, "Work [Chinese]", 20),
        )
        val result = DedupeGrouper.group(metas, hashes(1L, 2L, 3L, 4L))
        // (Series A) vs (Series B) differ; (C108) is an activity and is removed,
        // so the C108 version merges with the plain one.
        assertEquals(3, result.groups.size)
        assertEquals(setOf(3L, 4L), result.groups.first { 3L in it.memberGids }.memberGids.toSet())
    }

    @Test
    fun coverHashIsRequiredAndMustPassBothThresholds() {
        val a = meta(1L, "Same Title", 20)
        val b = meta(2L, "Same Title", 20)
        assertEquals(2, DedupeGrouper.group(listOf(a, b), emptyMap()).groups.size)
        val far = DedupeCoverHash(dHash = (1L shl 11) - 1L, aHash = 0L)
        assertEquals(2, DedupeGrouper.group(listOf(a, b), mapOf(1L to sameHash, 2L to far)).groups.size)
        val close = DedupeCoverHash(dHash = (1L shl 10) - 1L, aHash = 0L)
        assertEquals(1, DedupeGrouper.group(listOf(a, b), mapOf(1L to sameHash, 2L to close)).groups.size)
    }

    @Test
    fun authorsAndCategoryAndPagesAreGuards() {
        val base = meta(1L, "Work", 20)
        val otherAuthor = meta(2L, "Work", 20, tags = tags("artist:someone", "group:other"))
        val otherCategory = meta(3L, "Work", 20, category = "Manga")
        val otherPages = meta(4L, "Work", 30)
        assertEquals(2, DedupeGrouper.group(listOf(base, otherAuthor), hashes(1L, 2L)).groups.size)
        assertEquals(2, DedupeGrouper.group(listOf(base, otherCategory), hashes(1L, 3L)).groups.size)
        assertEquals(2, DedupeGrouper.group(listOf(base, otherPages), hashes(1L, 4L)).groups.size)
    }

    @Test
    fun versionChainMergesWithoutCoverAndPrefersCurrentOrNewestPosted() {
        val old = meta(
            4114987L, "Yachiru 1—17话", 809,
            firstGid = 3950621L, currentGid = 4425433L, rating = 4.9, posted = 100L,
        )
        val newer = meta(
            4196504L, "Yachiru 1—18话", 845,
            firstGid = 3950621L, currentGid = 4425433L, rating = 4.0, posted = 200L,
        )
        val current = meta(
            4425433L, "Yachiru 1—18话", 845,
            firstGid = 3950621L, currentGid = 4425433L, rating = 2.0, posted = 50L,
        )
        val result = DedupeGrouper.group(listOf(old, newer, current), emptyMap())
        assertEquals(1, result.groups.size)
        assertEquals(4425433L, result.groups.single().representativeGid)
        // Without a current member the newest posted wins, not the rating.
        assertEquals(4196504L, DedupeGrouper.group(listOf(old, newer), emptyMap()).groups.single().representativeGid)
    }

    @Test
    fun titleParserKeepsAdditionalBracketInformation() {
        val plain = DedupeTitleParser.parse("Work (C108) [Chinese]", meta(1L, "Work (C108) [Chinese]", 20))
        val series = DedupeTitleParser.parse("Work (Blue Archive) [Chinese]", meta(1L, "Work (Blue Archive) [Chinese]", 20))
        assertTrue(plain.certain)
        assertTrue(plain.extras.isEmpty())
        assertTrue(series.extras.isNotEmpty())
        assertEquals("work", plain.mainTitle)
    }

    @Test
    fun gdataParserHandlesChainAndOriginalEntries() {
        val body = """
            {"gmetadata":[
              {"gid":4197544,"token":"80a4cbe2a0","title":"[Tamagoro] Uchira Warui Ko Nande [Chinese]","category":"Manga","posted":"1789752254","filecount":"135","rating":"4.54","expunged":false,"tags":["language:chinese","group:fatalpulse","artist:asanagi"],"parent_gid":"4165239","parent_key":"a3fe585b36","first_gid":"4145761","first_key":"8b9bfd114a","current_gid":"4342695","current_key":"47eb64bac0"},
              {"gid":4439763,"token":"1403718b73","title":"Recent Original","category":"Artist CG","posted":1798513781,"filecount":4,"rating":0.5,"expunged":0,"tags":[]},
              {"gid":9999,"error":"Key mismatch"}
            ]}
        """.trimIndent()
        val entries = GdataParser.parse(body)
        assertEquals(2, entries.size)
        val chain = entries.first { it.gid == 4197544L }
        assertEquals(4165239L, chain.parentGid)
        assertEquals(4145761L, chain.firstGid)
        assertEquals(4342695L, chain.currentGid)
        assertEquals(4145761L, chain.chainKey)
        assertEquals(135, chain.pages)
        assertEquals(4.54, chain.rating, 0.0001)
        assertEquals(listOf("asanagi"), chain.artistNames.toList())
        val original = entries.first { it.gid == 4439763L }
        assertEquals(4439763L, original.chainKey)
        assertEquals(null, original.firstGid)
        assertEquals(4, original.pages)
    }

    @Test
    fun coverHashFromArgbDistinguishesDifferentImages() {
        fun gradient(reverse: Boolean): IntArray {
            val size = 32
            val pixels = IntArray(size * size)
            for (y in 0 until size) {
                for (x in 0 until size) {
                    val ratio = if (reverse) 1f - x / (size - 1f) else x / (size - 1f)
                    val v = (20 + 200 * ratio).toInt()
                    pixels[y * size + x] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
                }
            }
            return pixels
        }
        val a = CoverHash.fromArgb(gradient(false), 32, 32)
        val b = CoverHash.fromArgb(gradient(false), 32, 32)
        val c = CoverHash.fromArgb(gradient(true), 32, 32)
        assertNotNull(a)
        assertEquals(0, a!!.dHashDistance(b!!))
        assertEquals(0, a.aHashDistance(b))
        assertTrue(a.dHashDistance(c!!) > 10)
        assertEquals(null, CoverHash.fromArgb(IntArray(4), 2, 2))
    }

    @Test
    fun storeRoundTripsAndKeepsManualGroups() {
        val file = File(temporaryFolder.root, "dedupe_store.json")
        val store = DedupeStore(file, now = { 1000L })
        val a = meta(1L, "Work", 20)
        val b = meta(2L, "Work", 20)
        assertTrue(store.putMetadata(listOf(a, b)))
        assertTrue(store.putCoverHash(1L, sameHash))
        assertTrue(store.applyAutoGroups(listOf(DedupeGroupInfo("auto-1", listOf(1L, 2L), 1L))))
        assertEquals(2, store.groupFor(1L)?.memberGids?.size)
        assertTrue(store.putManualGroup(DedupeGroupInfo("manual:1", listOf(1L), 1L, manual = true)))
        assertEquals("manual:1", store.groupFor(1L)?.id)
        // Auto regrouping must not override the manual split.
        assertTrue(store.applyAutoGroups(listOf(DedupeGroupInfo("auto-1", listOf(1L, 2L), 1L))))
        assertEquals("manual:1", store.groupFor(1L)?.id)
        assertEquals(listOf(2L), store.groupFor(2L)?.memberGids)

        val reloaded = DedupeStore(file)
        assertNotNull(reloaded.metaFor(1L))
        assertNotNull(reloaded.coverFor(1L))
        assertEquals("manual:1", reloaded.groupFor(1L)?.id)
    }

    @Test
    fun visibilityPlannerRemovesUnseenAndKeepsBrowsedWithBadge() {
        val group = DedupeGroupInfo("g:1", listOf(1L, 2L, 3L), 2L)
        val groupsByGid = group.memberGids.associateWith { group }
        fun item(gid: Long) = GalleryItem(gid = gid, token = "t$gid", title = "G$gid")
        val items = listOf(item(1L), item(2L), item(3L))

        val unseen = DedupeVisibilityPlanner.plan(items, groupsByGid, emptySet())
        assertEquals(listOf(2L), unseen.items.map { it.gid })
        assertEquals(2, unseen.hiddenCount)

        val browsed = DedupeVisibilityPlanner.plan(items, groupsByGid, setOf(3L))
        assertEquals(listOf(3L), browsed.items.map { it.gid })
        assertTrue(browsed.items.single().hasPendingMerge)
        assertEquals(2, browsed.hiddenCount)

        val refreshed = DedupeVisibilityPlanner.plan(items, groupsByGid, setOf(3L), mergeEverVisible = true)
        assertEquals(listOf(2L), refreshed.items.map { it.gid })
        assertFalse(refreshed.items.single().hasPendingMerge)
        assertEquals(2, refreshed.hiddenCount)
    }

    @Test
    fun networkPauseGateOnlyGatesSiteHosts() {
        assertTrue(NetworkPauseGate.isSiteHost("e-hentai.org"))
        assertTrue(NetworkPauseGate.isSiteHost("api.e-hentai.org"))
        assertTrue(NetworkPauseGate.isSiteHost("forums.e-hentai.org"))
        assertTrue(NetworkPauseGate.isSiteHost("ehgt.org"))
        assertTrue(NetworkPauseGate.isSiteHost("abc.hath.network"))
        assertFalse(NetworkPauseGate.isSiteHost("api.github.com"))
        assertFalse(NetworkPauseGate.isSiteHost("github.com"))
        assertFalse(NetworkPauseGate.isSiteHost("not-e-hentai.org"))
        assertFalse(NetworkPauseGate.isSiteHost("e-hentai.org.evil.com"))
    }
}
