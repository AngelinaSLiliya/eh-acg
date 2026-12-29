package com.ehgallery.app.ui.search

import com.ehgallery.app.data.model.GalleryItem
import java.text.Normalizer
import java.util.Locale

/**
 * Result of [dedupeSearchItems]: [items] are the surviving galleries in their
 * original order and [hiddenCount] is the number of dropped duplicate rows
 * (`input.size - items.size`).
 */
data class SearchDedupeResult(
    val items: List<GalleryItem>,
    val hiddenCount: Int,
)

/**
 * Collapses multilingual / alternate-version duplicates in search results that
 * are already in display order. The first occurrence wins, so callers pass the
 * locally sorted list: switching the sort order can change which version of a
 * work survives while the original `state.items` stays untouched.
 *
 * Two entries are treated as the same work when either:
 *  - they have the same [GalleryItem.gid] (a duplicate row of the same gallery,
 *    regardless of title/pages), or
 *  - their [searchDedupeTitleKey] is non-empty and equal AND their
 *    [GalleryItem.pages] are exactly equal (`0 == 0` counts as equal; `0` vs a
 *    known page count does not).
 *
 * Deliberately NOT used for matching: tags, uploader, category, rating or fuzzy
 * title similarity. Sharing tags and a page count is not enough to merge two
 * different works. Known limitation: two versions whose titles were completely
 * rewritten in another language AND whose leading author/circle prefixes differ
 * produce different keys and therefore stay visible.
 *
 * This is a pure display-layer operation: the input list is never modified, no
 * data is deleted, nothing is persisted, and a new search/load-more simply
 * recomputes the result.
 */
fun dedupeSearchItems(items: List<GalleryItem>): SearchDedupeResult {
    if (items.size <= 1) return SearchDedupeResult(items = items, hiddenCount = 0)
    val seenGids = HashSet<Long>(items.size)
    val seenTitleAndPages = HashSet<TitleAndPages>(items.size)
    val kept = ArrayList<GalleryItem>(items.size)
    for (item in items) {
        // The same gid is the same gallery even if the row/title differs.
        if (!seenGids.add(item.gid)) continue
        val titleKey = searchDedupeTitleKey(item.title)
        if (titleKey.isNotEmpty()) {
            // Register the gid even for a title duplicate: a later row with that
            // gid is still the same gallery.
            if (!seenTitleAndPages.add(TitleAndPages(titleKey, item.pages))) continue
        }
        kept.add(item)
    }
    val hiddenCount = items.size - kept.size
    // No duplicates: return the very same list so callers keep identity.
    return if (hiddenCount == 0) {
        SearchDedupeResult(items = items, hiddenCount = 0)
    } else {
        SearchDedupeResult(items = kept, hiddenCount = hiddenCount)
    }
}

private data class TitleAndPages(val titleKey: String, val pages: Int)

/**
 * Normalized matching key for a gallery title, used only by [dedupeSearchItems].
 *
 * Rules, in order:
 *  1. Unicode NFKC (full-width letters/digits/brackets become half-width) and
 *     lower-case.
 *  2. Consecutive bracket groups at the very beginning (`[...]`, `【...】` or
 *     `(...)`, possibly separated by whitespace) are the author/circle prefix.
 *     Their contents are kept as prefix tokens after removing language/version
 *     markers, so `[Circle A] Title` and `Title` (or `[Circle B] Title`) do not
 *     collide. Leading groups containing only a language marker (`[Chinese]`,
 *     `(English)`) contribute no prefix token.
 *  3. The rest of the title has all `[...]` / `【...】` groups removed (translator,
 *     language, version and other bracketed suffixes). Ordinary `(...)` content
 *     in the body is preserved; language/version words inside it are removed as
 *     markers.
 *  4. Language/version markers are removed case-insensitively: ASCII markers
 *     only as whole tokens (word boundary), CJK markers as substrings because
 *     Chinese/Japanese titles are not space-separated. A bare `版`/`翻譯`/`翻译`/
 *     `翻訳` left over after stripping a marker from the same token is dropped
 *     too (e.g. `中文版`, `中文翻譯`, `繁體中文版`).
 *  5. Remaining runs of letters/digits become tokens (anything else is a
 *     separator, whitespace collapsed); the key is the prefix tokens followed by
 *     the body tokens joined by single spaces.
 *  6. If that is empty (e.g. a language word before an entirely bracketed title,
 *     `中文 [作品名]`), fall back to cleaning the whole NFKC string while only
 *     discarding bracket characters and markers, so bracket contents survive.
 *  7. A key shorter than 2 characters is returned as `""`; empty keys never take
 *     part in title matching (a single character is too collision-prone).
 *
 * This is a deliberately conservative normalized-title match: it never looks at
 * tags, page count alone or similarity scores.
 */
internal fun searchDedupeTitleKey(title: String): String {
    if (title.isBlank()) return ""
    val normalized = Normalizer.normalize(title, Normalizer.Form.NFKC)
        .lowercase(Locale.ROOT)
        .trim()
    if (normalized.isEmpty()) return ""

    // 1) Leading consecutive bracket groups -> author/circle prefix tokens.
    val prefixContents = ArrayList<String>()
    var remaining = normalized
    while (true) {
        val match = LEADING_BRACKET_GROUP.find(remaining) ?: break
        prefixContents.add(
            match.groupValues[1]
                .ifEmpty { match.groupValues[2] }
                .ifEmpty { match.groupValues[3] },
        )
        remaining = remaining.substring(match.range.last + 1).trimStart()
    }
    val prefixTokens = prefixContents.flatMap { titleTokens(it) }

    // 2) Body: drop non-leading square/CJK-lenticular bracket groups entirely;
    // ordinary parentheses stay (only markers inside them are removed).
    val body = LENTICULAR_OR_SQUARE_GROUP.replace(remaining, " ")
    val bodyTokens = titleTokens(body)

    var key = (prefixTokens + bodyTokens).joinToString(" ")
    if (key.isEmpty()) {
        // 3) Fallback: clean the whole string, keeping every bracket's content,
        // removing only bracket characters (separators) and markers.
        key = titleTokens(normalized).joinToString(" ")
    }
    return if (key.length < 2) "" else key
}

private val LEADING_BRACKET_GROUP = Regex("""^\s*(?:\[([^\]]*)\]|【([^】]*)】|\(([^)]*)\))""")
private val LENTICULAR_OR_SQUARE_GROUP = Regex("""\[[^\]]*\]|【[^】]*】""")
private val NON_LETTER_OR_DIGIT = Regex("""[^\p{L}\p{N}]+""")

/**
 * ASCII language/version markers, matched as whole tokens (a "word boundary"
 * for ASCII words after everything non-alphanumeric became a separator).
 * The CJK markers and `sample`/`サンプル` forms are handled below.
 */
private val ASCII_LANGUAGE_VERSION_MARKERS: Set<String> = setOf(
    "chinese",
    "english",
    "japanese",
    "korean",
    "translated",
    "translation",
    "translate",
    "digital",
    "decensored",
    "uncensored",
    "sample",
)

/**
 * CJK language/version markers. They are removed as substrings within a token
 * because CJK titles rarely separate words with spaces (e.g. `作品中文版`).
 * Longest markers are tried first so `繁體中文` is removed as a whole instead of
 * leaving stray characters behind; a bare `版`/`翻譯`/`翻译`/`翻訳` left after a
 * marker was removed is dropped in [titleTokens].
 */
private val CJK_LANGUAGE_VERSION_MARKERS: List<String> = listOf(
    "繁體中文",
    "繁体中文",
    "簡體中文",
    "简体中文",
    "中文字幕",
    "中国翻訳",
    "中国翻译",
    "日本語",
    "英語",
    "英语",
    "無修正",
    "无修正",
    "無碼",
    "无码",
    "サンプル",
    "dl版",
    "中文",
    "汉化",
    "漢化",
    "中国語",
    "中国语",
    "繁體",
    "繁体",
    "簡體",
    "简体",
    "英文",
    "日文",
    "韩文",
    "韓文",
).sortedByDescending { it.length }

/** Suffixes that only label a language/version when attached to a removed marker. */
private val LEFTOVER_MARKER_SUFFIXES: Set<String> = setOf("版", "翻譯", "翻译", "翻訳")

/**
 * Turns a raw title fragment into lowercase alphanumeric tokens: non-letter/
 * non-digit runs are separators, ASCII language/version markers are dropped as
 * whole tokens, and CJK markers are removed as substrings.
 */
private fun titleTokens(raw: String): List<String> {
    if (raw.isEmpty()) return emptyList()
    val tokens = ArrayList<String>()
    for (token in NON_LETTER_OR_DIGIT.split(raw)) {
        if (token.isEmpty()) continue
        if (token in ASCII_LANGUAGE_VERSION_MARKERS) continue
        var cleaned = token
        var removedMarker = false
        for (marker in CJK_LANGUAGE_VERSION_MARKERS) {
            if (cleaned.contains(marker)) {
                cleaned = cleaned.replace(marker, "")
                removedMarker = true
            }
        }
        if (cleaned.isEmpty()) continue
        // Removing a CJK marker can leave a bare ASCII marker behind, e.g.
        // `中文English` -> `english`; never keep a marker as a title token.
        if (cleaned in ASCII_LANGUAGE_VERSION_MARKERS) continue
        // `中文版`, `繁體中文版`, `中文翻譯`, `サンプル版` -> drop the bare suffix left
        // behind by the marker; an actual word such as `作品版` is kept.
        if (removedMarker && cleaned in LEFTOVER_MARKER_SUFFIXES) continue
        tokens.add(cleaned)
    }
    return tokens
}
