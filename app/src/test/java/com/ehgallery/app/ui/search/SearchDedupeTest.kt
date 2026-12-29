package com.ehgallery.app.ui.search

import com.ehgallery.app.data.model.GalleryItem
import com.ehgallery.app.data.model.GalleryTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM tests for automatic multilingual/duplicate merging of search results:
 * the normalized title-key rules (language/version markers, translator
 * brackets, leading author/circle prefixes, full-width/case, fallbacks and the
 * minimum key length) and the first-wins, order-preserving dedupe behaviour.
 */
class SearchDedupeTest {
    private fun item(
        gid: Long,
        title: String,
        pages: Int,
        tags: List<GalleryTag> = emptyList(),
    ) = GalleryItem(
        gid = gid,
        token = "token$gid",
        title = title,
        pages = pages,
        tags = tags,
    )

    @Test
    fun sameGidIsHiddenEvenWhenTitleAndPagesDiffer() {
        val items = listOf(
            item(10, "First Title", pages = 20),
            // Same gid: hidden even though title and pages differ.
            item(10, "Completely Different Title", pages = 99),
            // Different gid, same title/pages as the hidden row above: kept,
            // because the hidden gid duplicate did not register that title key.
            item(11, "Completely Different Title", pages = 99),
        )

        val result = dedupeSearchItems(items)

        assertEquals(listOf(10L, 11L), result.items.map { it.gid })
        assertEquals(1, result.hiddenCount)
        // The first row of the duplicated gid survives.
        assertEquals("First Title", result.items.first().title)
    }

    @Test
    fun commonLanguageVersionAndTranslatorVariantsMergeKeepingFirst() {
        val variants = listOf(
            "[Circle (Artist)] My Title (English)",
            "[Circle (Artist)] My Title [Chinese]",
            "[Circle (Artist)] My Title [中国翻訳] [DL版]",
            "[Circle (Artist)] My Title (Translated) [無修正]",
            "[Circle (Artist)] My Title [Translator] [Sample]",
            // Full-width letters/brackets/parentheses and different case.
            "[Ｃｉｒｃｌｅ (Ａｒｔｉｓｔ)] Ｍｙ Ｔｉｔｌｅ （Ｅｎｇｌｉｓｈ）",
            // A leading language-only group must not swallow the next group,
            // which is still part of the author/circle prefix.
            "(English) [Circle (Artist)] My Title",
        )

        variants.forEach { title ->
            assertEquals(
                "unexpected key for: $title",
                "circle artist my title",
                searchDedupeTitleKey(title),
            )
        }

        val items = variants.mapIndexed { index, title ->
            item(gid = 100L + index, title = title, pages = 24)
        }
        val result = dedupeSearchItems(items)

        assertEquals(listOf(100L), result.items.map { it.gid })
        assertEquals(variants.size - 1, result.hiddenCount)
        // First entry in input order is the one kept.
        assertEquals(variants.first(), result.items.single().title)
    }

    @Test
    fun sameTitleWithDifferentPageCountsDoesNotMerge() {
        val items = listOf(
            item(1, "[Circle] Same Title [English]", pages = 20),
            item(2, "[Circle] Same Title [Chinese]", pages = 21),
            item(3, "[Circle] Same Title [Chinese]", pages = 0),
            // Same key and both pages == 0: this one is a duplicate.
            item(4, "[Circle] Same Title [Chinese]", pages = 0),
        )

        val result = dedupeSearchItems(items)

        // 20 != 21 != 0, so those three stay; 0 == 0 merges.
        assertEquals(listOf(1L, 2L, 3L), result.items.map { it.gid })
        assertEquals(1, result.hiddenCount)
        assertEquals(
            searchDedupeTitleKey(items[0].title),
            searchDedupeTitleKey(items[1].title),
        )
    }

    @Test
    fun differentTitlesWithSamePagesAndTagsDoNotMerge() {
        val sharedTags = listOf(
            GalleryTag(namespace = "female", name = "big breasts"),
            GalleryTag(namespace = "parody", name = "blue archive"),
        )
        val items = listOf(
            item(1, "[Circle] First Story", pages = 30, tags = sharedTags),
            item(2, "[Circle] Second Story", pages = 30, tags = sharedTags),
            item(3, "[Circle] First Story 2", pages = 30, tags = sharedTags),
        )

        val result = dedupeSearchItems(items)

        // Identical tags + identical page count are NOT enough: matching never
        // looks at tags, so all three different titles stay visible.
        assertEquals(listOf(1L, 2L, 3L), result.items.map { it.gid })
        assertEquals(0, result.hiddenCount)
        assertEquals("circle first story", searchDedupeTitleKey(items[0].title))
        assertEquals("circle second story", searchDedupeTitleKey(items[1].title))
        assertEquals("circle first story 2", searchDedupeTitleKey(items[2].title))
    }

    @Test
    fun differentLeadingAuthorPrefixesDoNotMerge() {
        val items = listOf(
            item(1, "[Circle Alpha] Shared Title [English]", pages = 18),
            item(2, "[Circle Beta] Shared Title [English]", pages = 18),
            // No author prefix at all: a different key from both prefixed rows.
            item(3, "Shared Title [English]", pages = 18),
            // Same prefix + same generic title + same pages: duplicate of gid 1.
            item(4, "[Circle Alpha] Shared Title [Chinese]", pages = 18),
        )

        val result = dedupeSearchItems(items)

        assertEquals(listOf(1L, 2L, 3L), result.items.map { it.gid })
        assertEquals(1, result.hiddenCount)
        assertEquals("circle alpha shared title", searchDedupeTitleKey(items[0].title))
        assertEquals("circle beta shared title", searchDedupeTitleKey(items[1].title))
        assertEquals("shared title", searchDedupeTitleKey(items[2].title))
        assertEquals("circle alpha shared title", searchDedupeTitleKey(items[3].title))
    }

    @Test
    fun fullyBracketedTitlesUseBracketAwareFallbackAndMerge() {
        val expected = "星之梦"
        // The title itself is entirely inside brackets: the leading bracket
        // group supplies the key, and trailing language/version groups vanish.
        assertEquals(expected, searchDedupeTitleKey("【星之梦】"))
        assertEquals(expected, searchDedupeTitleKey("[星之梦]"))
        assertEquals(expected, searchDedupeTitleKey("【星之梦】 [English] [DL版]"))
        // Main cleanup removes the non-leading bracketed title and is left with
        // only the language word -> empty, so the whole-string fallback keeps
        // the bracket contents (removing only brackets and markers).
        assertEquals(expected, searchDedupeTitleKey("中文 [星之梦]"))

        val items = listOf(
            item(1, "【星之梦】", pages = 12),
            item(2, "[星之梦] [English]", pages = 12),
            item(3, "中文 [星之梦]", pages = 12),
            item(4, "【星之梦】", pages = 12),
        )
        val result = dedupeSearchItems(items)

        assertEquals(listOf(1L), result.items.map { it.gid })
        assertEquals(3, result.hiddenCount)
    }

    @Test
    fun emptySingleAndInputListAreSafe() {
        val empty = dedupeSearchItems(emptyList())
        assertTrue(empty.items.isEmpty())
        assertEquals(0, empty.hiddenCount)

        val single = item(7, "[Circle] Only One [English]", pages = 9)
        val singleResult = dedupeSearchItems(listOf(single))
        assertEquals(listOf(single), singleResult.items)
        assertEquals(0, singleResult.hiddenCount)

        // A single item whose title yields no usable key is still kept.
        val emptyKeySingle = dedupeSearchItems(listOf(item(8, "?!", pages = 2)))
        assertEquals(listOf(8L), emptyKeySingle.items.map { it.gid })
        assertEquals(0, emptyKeySingle.hiddenCount)

        val original = listOf(
            item(1, "[Circle] Same Title (English)", pages = 16),
            item(2, "[Circle] Same Title [Chinese]", pages = 16),
            item(3, "Unique Title", pages = 4),
        )
        val snapshot = original.toList()
        val result = dedupeSearchItems(original)
        // The input list and its entries are left untouched.
        assertEquals(snapshot, original)
        assertEquals(listOf(1L, 3L), result.items.map { it.gid })
        assertEquals(1, result.hiddenCount)

        val mutableInput = original.toMutableList()
        val mutableResult = dedupeSearchItems(mutableInput)
        assertEquals(snapshot, mutableInput)
        assertEquals(listOf(1L, 3L), mutableResult.items.map { it.gid })
    }

    @Test
    fun preservesOrderHiddenCountAndAppliesNormalizationRules() {
        val items = listOf(
            item(11, "[Circle] Same Title (English)", pages = 20), // kept
            item(12, "Unique One", pages = 3), // kept
            item(13, "[Circle] Same Title [Chinese]", pages = 20), // title+pages dup of 11
            item(12, "Another Title", pages = 8), // same gid as 12
            item(11, "Different Title", pages = 9), // same gid as 11
            item(14, "Unique Two", pages = 3), // kept
            item(15, "Unique One", pages = 4), // kept: same title, different pages
        )

        val result = dedupeSearchItems(items)

        // First occurrences win, in input order; hiddenCount = input - kept.
        assertEquals(listOf(11L, 12L, 14L, 15L), result.items.map { it.gid })
        assertEquals(3, result.hiddenCount)
        assertEquals(items.size - result.items.size, result.hiddenCount)
        assertEquals(
            listOf("Unique One", "Unique Two", "Unique One"),
            result.items.drop(1).map { it.title },
        )

        // Non-alphanumeric separators collapse to single spaces.
        assertEquals("my title", searchDedupeTitleKey("  My---Title!!!  "))
        // Language/version markers: CJK substrings (including a bare 版 left
        // after 中文) and whole-token, case-insensitive ASCII markers.
        assertEquals("my title", searchDedupeTitleKey("My Title 汉化"))
        assertEquals("my title", searchDedupeTitleKey("My Title 繁體中文"))
        assertEquals("my title", searchDedupeTitleKey("My Title 中文版"))
        assertEquals("my title", searchDedupeTitleKey("My Title 無碼"))
        assertEquals("my title", searchDedupeTitleKey("My Title 日本語"))
        assertEquals("my title", searchDedupeTitleKey("My Title サンプル"))
        assertEquals(
            "my title",
            searchDedupeTitleKey("My Title [Digital] [Uncensored] [Korean]"),
        )
        assertEquals("my title", searchDedupeTitleKey("My Title (Japanese) Translation"))

        // Keys shorter than 2 characters are treated as empty and never merge.
        assertEquals("", searchDedupeTitleKey(""))
        assertEquals("", searchDedupeTitleKey("   "))
        assertEquals("", searchDedupeTitleKey("A"))
        assertEquals("", searchDedupeTitleKey("？"))
        assertEquals("ab", searchDedupeTitleKey("AB"))

        val shortItems = listOf(
            item(21, "A", pages = 5),
            item(22, "A", pages = 5),
            item(23, "?!", pages = 5),
            item(24, "?!", pages = 5),
            item(25, "AB", pages = 5),
            item(26, "ab", pages = 5),
        )
        val shortResult = dedupeSearchItems(shortItems)
        // A/?! have empty keys -> all four stay; AB/ab share key "ab" -> 26 hides.
        assertEquals(listOf(21L, 22L, 23L, 24L, 25L), shortResult.items.map { it.gid })
        assertEquals(1, shortResult.hiddenCount)
    }
}
