package com.ehgallery.app.data.dedupe

import org.jsoup.parser.Parser
import java.text.Normalizer

/**
 * Small, dependency-light text helpers shared by the title parser, the matcher
 * and the identity helpers on [DedupeGalleryMeta].
 *
 * Everything here is pure JVM (no Android APIs) so the whole dedupe data layer
 * can be unit tested on the JVM. The normalisation contract used throughout:
 *
 * 1. decode HTML entities (only for titles, via jsoup's entity table);
 * 2. NFKC (full-width ASCII -> ASCII, circled digits -> digits, Ⅱ -> II ...);
 * 3. lowercase;
 * 4. every run of non letter/digit characters becomes one space and is trimmed.
 *
 * Keeping one shared normalisation is important: the gdata tags and the title
 * brackets must agree on what "asanagi" / "asanagi" means.
 */
internal object DedupeText {
    private val NON_WORD = Regex("[^\\p{L}\\p{N}]+")

    private val CHINESE_TITLE_MARKERS = Regex(
        "(?i)\\bchinese\\b|中文|汉化|漢化|中国翻訳|中国翻译|中国語|中国语|繁體中文|繁体中文|簡體中文|简体中文|中文字幕",
    )
    private val UNCENSORED_TITLE_MARKERS = Regex(
        "(?i)\\buncensored\\b|\\bdecensored\\b|無修正|无修正|無碼|无码",
    )

    /** Decodes HTML entities such as `&#039;` / `&amp;` without parsing markup. */
    fun decodeHtmlEntities(raw: String): String =
        if (raw.indexOf('&') < 0) raw else Parser.unescapeEntities(raw, false)

    fun nfkc(raw: String): String = Normalizer.normalize(raw, Normalizer.Form.NFKC)

    /**
     * NFKC -> lowercase -> non letter/digit runs to single spaces -> trim.
     * Does not decode HTML entities; callers that need that decode first.
     */
    fun normalize(raw: String): String {
        if (raw.isEmpty()) return ""
        val s = nfkc(raw).lowercase()
        return s.replace(NON_WORD, " ").trim()
    }

    /** Title-specific normalisation: decode HTML entities first, then [normalize]. */
    fun normalizeTitle(raw: String): String = normalize(decodeHtmlEntities(raw))

    fun tokens(raw: String): List<String> {
        val n = normalize(raw)
        if (n.isEmpty()) return emptyList()
        return n.split(' ').filter { it.isNotEmpty() }
    }

    fun compact(raw: String): String = tokens(raw).joinToString("")

    /**
     * True when [phrase]'s normalised tokens occur contiguously in [content].
     * e.g. content "Fatalpulse (Asanagi)", phrase "asanagi" -> true.
     */
    fun containsPhrase(content: String, phrase: String): Boolean {
        val c = tokens(content)
        val p = tokens(phrase)
        if (p.isEmpty() || c.isEmpty() || p.size > c.size) return false
        for (i in 0..(c.size - p.size)) {
            var ok = true
            for (j in p.indices) {
                if (c[i + j] != p[j]) {
                    ok = false
                    break
                }
            }
            if (ok) return true
        }
        return false
    }

    /**
     * Matches a bracket group's content against one tag/author name.
     *
     * Token matching avoids deleting unrelated extras for short names (an
     * artist called "ai" must not match "(Maid)"). For names of at least four
     * compact characters we additionally allow a compact substring match so
     * "Fatal Pulse" matches "Fatalpulse" and vice versa.
     */
    fun matchesName(content: String, name: String): Boolean {
        val nameTokens = tokens(name)
        if (nameTokens.isEmpty()) return false
        if (containsPhrase(content, name)) return true
        val nameCompact = nameTokens.joinToString("")
        if (nameCompact.length >= 4) {
            val contentCompact = compact(content)
            if (contentCompact.contains(nameCompact)) return true
        }
        return false
    }

    fun matchesAnyName(content: String, names: Collection<String>): Boolean =
        names.any { matchesName(content, it) }

    fun isChineseText(text: String): Boolean = CHINESE_TITLE_MARKERS.containsMatchIn(text)

    fun isUncensoredText(text: String): Boolean = UNCENSORED_TITLE_MARKERS.containsMatchIn(text)
}
