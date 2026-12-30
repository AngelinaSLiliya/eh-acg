package com.ehgallery.app.data.dedupe

/**
 * Author/tag context needed to classify bracket groups.
 *
 * - [artistNames] / [groupNames]: normalised gdata artist/group tag names.
 *   A bracket group whose content contains one of these is an author/credit
 *   modifier and is deleted.
 * - [nonAuthorTagNames]: normalised names of every non-author tag (parody,
 *   character, female, other, ...). Used only for the "translator directly
 *   after a language marker" rule: if the following group matches one of
 *   these tags it is content (e.g. `(Blue Archive)`), not a translator, and
 *   is kept as extra information.
 */
data class DedupeTitleContext(
    val artistNames: Set<String> = emptySet(),
    val groupNames: Set<String> = emptySet(),
    val nonAuthorTagNames: Set<String> = emptySet(),
) {
    companion object {
        fun from(meta: DedupeGalleryMeta): DedupeTitleContext = fromTags(meta.tags)

        /**
         * Builds the same context from a plain gallery tag list. Used by
         * callers that only have [com.ehgallery.app.data.model.GalleryTag]s
         * (e.g. similar-recommendation title de-duplication), so their title
         * signature matches the dedupe engine even for malformed titles like
         * the missing-`(` Junjou Communication upload.
         */
        fun fromTags(tags: List<com.ehgallery.app.data.model.GalleryTag>): DedupeTitleContext =
            DedupeTitleContext(
                artistNames = tags.asSequence()
                    .filter { it.namespace.trim().equals("artist", ignoreCase = true) }
                    .map { DedupeText.normalize(it.name) }
                    .filter { it.isNotEmpty() }
                    .toSet(),
                groupNames = tags.asSequence()
                    .filter { it.namespace.trim().equals("group", ignoreCase = true) }
                    .map { DedupeText.normalize(it.name) }
                    .filter { it.isNotEmpty() }
                    .toSet(),
                nonAuthorTagNames = tags.asSequence()
                    .filter {
                        !it.namespace.trim().equals("artist", ignoreCase = true) &&
                            !it.namespace.trim().equals("group", ignoreCase = true)
                    }
                    .map { DedupeText.normalize(it.name) }
                    .filter { it.isNotEmpty() }
                    .toSet(),
            )
    }
}

/**
 * Conservative title parser for the §4.1 rules (user-confirmed 4 points).
 *
 * High-level contract:
 * 1. Decode HTML entities, NFKC, lowercase.
 * 2. Split on every top-level `|` (the first segment is the main title; later
 *    segments are subtitle/alias prose and are NOT compared as prose).
 * 3. Parse every top-level bracket group `[...]`, `【...】`, `(...)`; nested
 *    brackets stay inside their outer group (`[Fatalpulse (Asanagi)]`).
 *    Delete ONLY:
 *      - event/activity groups: `(C108)`, `(COMIC1☆10)`, `(Futaket 29)`,
 *        `(CT33)`, `(例大祭)`, `(紅楼夢)`, `(サンクリ)`, ...
 *      - author/group groups matching the gallery's `artist:*` / `group:*` tags
 *      - language/translation/version groups (`[Chinese]`, `[Digital]`,
 *        `[Decensored]`, `[AI Translation]`, `[白杨汉化组]`, `[DL版]`, ...)
 *      - a square-bracket group directly following a language/version marker
 *        with only whitespace in between (`[English] [Fated Circle]`), unless
 *        it matches a non-author tag (e.g. `(Blue Archive)` is parentheses and
 *        is kept anyway; `[Blue Archive]` would be kept because of the tag).
 *      - a round-bracket bilingual alias/subtitle group containing a top-level
 *        `|`, e.g. `(Sorairo Encore | 天蓝色的Encore)`: it must have at least
 *        two non-empty `|` alternatives and contain both Latin and non-Latin
 *        letters. The `|` is the same alias separator as at the top level, so
 *        the group is not content information. It is still kept as an extra
 *        when it matches a known non-author tag (e.g.
 *        `(Blue Archive | 蔚蓝档案)`).
 *    Everything else is kept as extra information and must match on both sides.
 *    Square-bracket-only adjacency is a deliberate conservative refinement:
 *    parentheses after a language marker (e.g. `(Series A)`) are kept, because
 *    losing a real content extra could allow a false merge, while keeping a
 *    translator group only causes a missed merge. The alias rule is likewise
 *    limited to round brackets with an explicit top-level `|` and mixed
 *    Latin/non-Latin text; a plain `(Series A)`, a same-script
 *    `(Series A | Series B)` and `(Sorairo Encore)` stay content extras that
 *    must match.
 * 4. Issue normalization across ALL segments: full-width digits, `II`/`III`,
 *    `②`, `Vol.2`, `Volume 2`, `第2話/第2话`, `#2`, `上/中/下`,
 *    `前編/後編/前篇/后篇`, ranges (`1-37`, `1—37`, `1～37`, `Vol.1-3`),
 *    bundles (`1+2`), collections (`合集/总集/総集編/Complete/Omnibus`),
 *    `番外/Extra/Side Story/After`, `续篇/Sequel/Part 2`.
 * 5. A signature is `certain=false` when brackets are unclosed/mismatched, the
 *    main title is empty, a range is reversed, or sequence numbers conflict
 *    across segments (more than one distinct number without a collection/range
 *    marker). Uncertain signatures never match.
 *    One narrow repair: a stray `)` whose preceding text (since the previous
 *    bracket group) is itself a recognised activity / author / group / language
 *    / non-author-tag name is turned into an implicit round-bracket group.
 *    Real sample: `[Nanao Jyuukou (Nanao)]Blue Archive) [Chinese] Title` is
 *    parsed like `[Nanao Jyuukou (Nanao)] (Blue Archive) [Chinese] Title`.
 *    Any other stray or mismatched bracket still makes the title uncertain, and
 *    the repair never invents an extra from unrecognised prose.
 *
 * Known conservative limitations (accepted by the spec): a translated main
 * title that was rewritten (not just given a `|` subtitle) will not match; an
 * extra present on one side only will block a merge.
 */
object DedupeTitleParser {
    private val OPEN_TO_CLOSE = mapOf('[' to ']', '【' to '】', '(' to ')')
    private val CLOSE_TO_OPEN = mapOf(']' to '[', '】' to '【', ')' to '(')

    // --- bracket classification -------------------------------------------------

    private val ACTIVITY_REGEXES = listOf(
        Regex("^c\\d{2,3}$"),
        Regex("^comic1[☆★]?\\d*$"),
        Regex("^comicmarket\\d*$"),
        Regex("^comiket\\d*$"),
        Regex("^futaket\\d*$"),
        Regex("^ふたけっと\\d*$"),
        Regex("^ct\\d{1,3}$"),
        Regex("^例大祭[a-z]*\\d*$"),
        Regex("^紅楼夢[a-z]*\\d*$"),
        Regex("^红楼梦[a-z]*\\d*$"),
        Regex("^サンクリ[a-z]*\\d*$"),
        Regex("^suncre[a-z]*\\d*$"),
        Regex("^m3\\d*$"),
        Regex("^comitia[a-z]*\\d*$"),
        Regex("^こみトレ[a-z]*\\d*$"),
        Regex("^とら祭り[a-z]*\\d*$"),
        Regex("^ぷにケット[a-z]*\\d*$"),
        Regex("^歌姫庭園[a-z]*\\d*$"),
        Regex("^ネコケット[a-z]*\\d*$"),
        Regex("^criteria[a-z]*\\d*$"),
    )

    private val LANGUAGE_TOKENS = setOf(
        // languages
        "chinese", "english", "japanese", "korean", "spanish", "french", "german", "russian",
        "portuguese", "italian", "vietnamese", "thai", "indonesian", "polish", "dutch", "turkish",
        "arabic", "hindi", "ukrainian", "czech", "hungarian", "swedish", "danish", "finnish",
        "norwegian", "greek", "romanian", "bulgarian", "serbian", "croatian", "catalan", "tagalog",
        "malay", "filipino", "bengali", "persian", "hebrew", "estonian", "latvian", "lithuanian",
        "slovak", "slovene", "mandarin", "cantonese",
        // translation / scanlation
        "translated", "translation", "translations", "translator", "translators", "translate",
        "scanlation", "scanlations", "scans", "scan",
        // version / release / status
        "digital", "decensored", "uncensored", "ongoing", "sample", "dl",
    )

    private val LANGUAGE_CJK_MARKERS = listOf(
        "中文", "汉化", "漢化", "中国翻訳", "中国翻译", "中国語", "中国语", "繁體中文", "繁体中文",
        "簡體中文", "简体中文", "繁體", "繁体", "簡體", "简体", "中文字幕", "英文", "日文", "韩文",
        "韓文", "日本語", "英語", "英语", "英訳", "英译", "中訳", "中译", "韓訳", "韩译", "和訳",
        "和译", "翻譯", "翻译", "翻訳", "機翻", "机翻", "字幕", "字幕组", "字幕組", "汉化组",
        "漢化組", "個人", "个人", "無修正", "无修正", "無碼", "无码", "サンプル", "dl版", "DL版",
        "西班牙语", "法语", "德语", "俄语", "葡萄牙语", "意大利语", "越南语", "泰语", "印尼语",
        "波兰语", "荷兰语", "土耳其语", "阿拉伯语", "印地语", "韩语", "日文版", "英文版", "中文版",
    )

    // --- issue / collection markers --------------------------------------------

    private val RANGE_REGEX = Regex(
        "(?<![\\p{L}\\p{N}])(?:(?:vol(?:ume)?|ch(?:apter)?|ep(?:isode)?|第)\\s*\\.?\\s*)?(\\d+)\\s*[-–—~～〜−]\\s*(\\d+)(?:\\s*(?:話|话|巻|卷|集|章|部))?(?![\\p{L}\\p{N}])",
    )
    private val PLUS_REGEX = Regex(
        "(?<![\\p{L}\\p{N}])\\d+(?:\\s*\\+\\s*\\d+)+(?![\\p{L}\\p{N}])",
    )
    private val EXPLICIT_NUMBER_REGEX = Regex(
        "(?<![\\p{L}\\p{N}])(?:vol(?:ume)?|ch(?:apter)?|ep(?:isode)?|no|number)\\s*\\.?\\s*(\\d+)(?![\\p{L}\\p{N}])",
    )
    private val KANJI_ORDINAL_REGEX = Regex(
        "第\\s*(\\d+)\\s*(?:話|话|巻|卷|集|章|部)",
    )
    private val HASH_NUMBER_REGEX = Regex("#\\s*(\\d+)(?![\\p{L}\\p{N}])")
    private val PART_REGEX = Regex(
        "(?<![\\p{L}\\p{N}])(?:part|pt)\\s*\\.?\\s*(viii|iii|vii|ii|iv|vi|ix|\\d+)(?![\\p{L}\\p{N}])",
    )
    private val ROMAN_REGEX = Regex(
        "(?<![\\p{L}\\p{N}])(viii|iii|vii|ii|iv|vi|ix)(?![\\p{L}\\p{N}])",
    )
    private val VOLUME_DIRECTION_REGEX = Regex(
        "(?<![\\p{L}\\p{N}])(上|中|下)(?:巻|卷|編|篇|部)?(?![\\p{L}\\p{N}])",
    )
    private val PREFIX_SUFFIX_PART_REGEX = Regex(
        "(?<![\\p{L}\\p{N}])(前|後|后|中)(?:編|篇|编)(?![\\p{L}\\p{N}])",
    )
    private val COLLECTION_REGEX = Regex(
        "合集(?:篇|編)?|总集(?:篇|編)?|總集(?:篇|編)?|総集(?:編|篇)?|全集|" +
            "(?<![\\p{L}\\p{N}])(?:complete|omnibus|collection)(?![\\p{L}\\p{N}])",
    )
    private val SEQUEL_REGEX = Regex(
        "续篇|續篇|续集|續集|続編|(?<![\\p{L}\\p{N}])sequel(?![\\p{L}\\p{N}])",
    )
    private val EXTRA_REGEX = Regex(
        "番外(?:編|篇|编)?|(?<![\\p{L}\\p{N}])extra(?![\\p{L}\\p{N}])",
    )
    private val SIDE_STORY_REGEX = Regex(
        "(?<![\\p{L}\\p{N}])side\\s*story(?![\\p{L}\\p{N}])",
    )
    private val AFTER_REGEX = Regex(
        "(?<![\\p{L}\\p{N}])after(?![\\p{L}\\p{N}])",
    )
    private val BARE_NUMBER_REGEX = Regex(
        "(?<![\\p{L}\\p{N}])(\\d+)(?![\\p{L}\\p{N}])",
    )

    // --- public API -------------------------------------------------------------

    /** Parses [title] using author/tag context from [meta] (null = no context). */
    fun parse(title: String, meta: DedupeGalleryMeta? = null): DedupeTitleSignature =
        parse(title, meta?.let { DedupeTitleContext.from(it) } ?: DedupeTitleContext())

    fun parse(title: String, context: DedupeTitleContext): DedupeTitleSignature {
        val decoded = DedupeText.decodeHtmlEntities(title)
        val normalized = DedupeText.nfkc(decoded).lowercase()
        val segments = splitTopLevel(normalized)
        val first = segments.firstOrNull().orEmpty()
        val rest = if (segments.size > 1) segments.subList(1, segments.size) else emptyList()

        var certain = true
        val extras = LinkedHashSet<String>()
        val issues = IssueAccumulator()

        val firstScan = scanSegment(first, context)
        if (!firstScan.certain) certain = false
        val firstClassified = classifyGroups(first, firstScan.groups, context)
        for (group in firstClassified) {
            if (group.kind == GroupKind.OTHER) {
                val normalizedInner = DedupeText.normalize(group.raw.inner)
                if (normalizedInner.isNotEmpty()) {
                    extras += normalizedInner
                }
            }
        }
        val firstStripped = parseIssues(firstScan.plain, issues)
        // The main title is the prose of the first segment WITHOUT the kept
        // bracket information. Additional information is compared separately
        // through `extras`, so the same `(Blue Archive)` (or series name) in the
        // first segment vs. in a `|` subtitle no longer changes the main title.
        // (Real sample: `LOVE RECETTE (Blue Archive)` vs. `LOVE RECETTE | ... (Blue Archive)`.)
        val mainTitle = DedupeText.normalize(firstStripped)

        for (segment in rest) {
            val scan = scanSegment(segment, context)
            if (!scan.certain) certain = false
            val classified = classifyGroups(segment, scan.groups, context)
            for (group in classified) {
                if (group.kind == GroupKind.OTHER) {
                    val normalizedInner = DedupeText.normalize(group.raw.inner)
                    if (normalizedInner.isNotEmpty()) extras += normalizedInner
                }
            }
            // Issues in every segment participate, even though the prose does not.
            parseIssues(scan.plain, issues)
        }

        val issueSignature = issues.finish()
        val finalCertain = certain && !issues.conflict && mainTitle.isNotEmpty()
        return DedupeTitleSignature(
            mainTitle = mainTitle,
            extras = extras.sorted(),
            issues = issueSignature,
            certain = finalCertain,
            rawTitle = title,
        )
    }

    /** Convenience: true only when both signatures are certain and fully equal. */
    fun matches(a: DedupeTitleSignature, b: DedupeTitleSignature): Boolean = a.sameAs(b)

    fun titlesMatch(
        aTitle: String,
        aMeta: DedupeGalleryMeta?,
        bTitle: String,
        bMeta: DedupeGalleryMeta?,
    ): Boolean = parse(aTitle, aMeta).sameAs(parse(bTitle, bMeta))

    // --- scanning ---------------------------------------------------------------

    private data class RawGroup(
        val start: Int,
        val endExclusive: Int,
        val inner: String,
        val open: Char,
    )

    private data class ScannedSegment(
        val plain: String,
        val groups: List<RawGroup>,
        val certain: Boolean,
    )

    private enum class GroupKind { ACTIVITY, AUTHOR, LANGUAGE, TRANSLATOR, ALIAS, OTHER }

    private data class ClassifiedGroup(val raw: RawGroup, val kind: GroupKind)

    /** Splits on every top-level `|` (pipes inside brackets do not split). */
    private fun splitTopLevel(text: String): List<String> {
        val parts = ArrayList<String>()
        val stack = ArrayDeque<Char>()
        var start = 0
        for (i in text.indices) {
            val c = text[i]
            if (c in OPEN_TO_CLOSE) {
                stack.addLast(OPEN_TO_CLOSE.getValue(c))
            } else if (c in CLOSE_TO_OPEN) {
                if (stack.isNotEmpty() && stack.last() == c) stack.removeLast()
            } else if (c == '|' && stack.isEmpty()) {
                parts += text.substring(start, i)
                start = i + 1
            }
        }
        parts += text.substring(start)
        return parts
    }

    /**
     * Extracts top-level bracket groups (nesting allowed) and returns the text
     * outside all groups. Unclosed/mismatched/stray brackets make `certain=false`,
     * except for the narrow missing-`(` repair described in [isRecognizedOrphan]:
     * a stray `)` directly after a recognised tag/author/activity/language name
     * closes an implicit `(...)` group around that name instead.
     */
    private fun scanSegment(segment: String, context: DedupeTitleContext): ScannedSegment {
        val groups = ArrayList<RawGroup>()
        val plain = StringBuilder()
        var certain = true
        var i = 0
        // Index right after the previous group, i.e. where the current run of
        // plain text starts; used to recover the text before a stray `)`.
        var lastBoundary = 0
        while (i < segment.length) {
            val c = segment[i]
            if (c in OPEN_TO_CLOSE) {
                val start = i
                val stack = ArrayDeque<Char>()
                stack.addLast(OPEN_TO_CLOSE.getValue(c))
                i++
                var closed = false
                while (i < segment.length) {
                    val d = segment[i]
                    if (d in OPEN_TO_CLOSE) {
                        stack.addLast(OPEN_TO_CLOSE.getValue(d))
                    } else if (d in CLOSE_TO_OPEN) {
                        if (stack.isNotEmpty() && stack.last() == d) {
                            stack.removeLast()
                            if (stack.isEmpty()) {
                                closed = true
                                i++
                                break
                            }
                        } else {
                            certain = false
                        }
                    }
                    i++
                }
                if (!closed) {
                    certain = false
                    break
                }
                val inner = segment.substring(start + 1, i - 1)
                groups += RawGroup(start = start, endExclusive = i, inner = inner, open = c)
                plain.append(' ')
                lastBoundary = i
            } else if (c in CLOSE_TO_OPEN) {
                val orphanRaw = segment.substring(lastBoundary, i)
                val orphan = orphanRaw.trim()
                if (certain && c == ')' && orphan.isNotEmpty() && isRecognizedOrphan(orphan, context)) {
                    // Missing opening `(`, e.g. `[Author]Blue Archive) [Chinese]`:
                    // treat the recognised text since the previous group as an
                    // implicit `(...)` group so it is classified normally.
                    plain.setLength(plain.length - orphanRaw.length)
                    plain.append(' ')
                    val start = lastBoundary + orphanRaw.indexOfFirst { !it.isWhitespace() }
                    groups += RawGroup(start = start, endExclusive = i + 1, inner = orphan, open = '(')
                    lastBoundary = i + 1
                    i++
                } else {
                    certain = false
                    i++
                }
            } else {
                plain.append(c)
                i++
            }
        }
        return ScannedSegment(plain = plain.toString(), groups = groups, certain = certain)
    }

    /**
     * True when [orphan] (the text before a stray `)`) is a known bracket
     * payload: an activity, an author/group name, a language/version marker, or
     * a non-author tag name. Only then is the missing `(` repaired. Arbitrary
     * prose before a stray `)` is left uncertain, so a malformed title can never
     * turn its main title into an extra and merge with another work.
     */
    private fun isRecognizedOrphan(orphan: String, context: DedupeTitleContext): Boolean =
        isActivityGroup(orphan) ||
            DedupeText.matchesAnyName(orphan, context.artistNames) ||
            DedupeText.matchesAnyName(orphan, context.groupNames) ||
            isLanguageOrVersionGroup(orphan) ||
            DedupeText.matchesAnyName(orphan, context.nonAuthorTagNames)

    private fun classifyGroups(
        segment: String,
        groups: List<RawGroup>,
        context: DedupeTitleContext,
    ): List<ClassifiedGroup> {
        val out = ArrayList<ClassifiedGroup>(groups.size)
        var previousWasLanguageMarker = false
        var previousEnd = -1
        for (group in groups) {
            val gap = if (previousEnd < 0) segment.substring(0, group.start) else segment.substring(previousEnd, group.start)
            val adjacent = gap.isBlank()
            val kind = when {
                isActivityGroup(group.inner) -> GroupKind.ACTIVITY
                DedupeText.matchesAnyName(group.inner, context.artistNames) ||
                    DedupeText.matchesAnyName(group.inner, context.groupNames) -> GroupKind.AUTHOR

                isLanguageOrVersionGroup(group.inner) -> GroupKind.LANGUAGE

                // Only a square-bracket group directly after a language marker is
                // treated as translator/version credit (see the class KDoc).
                previousWasLanguageMarker && adjacent && isSquareLike(group.open) &&
                    !DedupeText.matchesAnyName(group.inner, context.nonAuthorTagNames) ->
                    GroupKind.TRANSLATOR

                isTitleAliasGroup(group.inner, group.open, context) -> GroupKind.ALIAS

                else -> GroupKind.OTHER
            }
            out += ClassifiedGroup(group, kind)
            previousWasLanguageMarker = kind == GroupKind.LANGUAGE
            previousEnd = group.endExclusive
        }
        return out
    }

    private fun isSquareLike(open: Char): Boolean = open == '[' || open == '【'

    /**
     * A round-bracket group that lists alternative titles separated by a
     * top-level `|` in two scripts, e.g. `(Sorairo Encore | 天蓝色的Encore)`.
     * The `|` is the same subtitle/alias separator as at the top level, so the
     * group is not content information. To stay conservative it must have at
     * least two non-empty alternatives AND contain both Latin and non-Latin
     * letters: a same-script `(Series A | Series B)` stays a content extra.
     * A group that matches a known non-author tag (e.g.
     * `(Blue Archive | 蔚蓝档案)`) is content and stays an extra; author,
     * activity and language groups were already classified before this check.
     * Square brackets are never treated as aliases (they are credit/metadata
     * slots), and a plain `(Series A)` or `(Sorairo Encore)` stays an extra.
     */
    private fun isTitleAliasGroup(inner: String, open: Char, context: DedupeTitleContext): Boolean {
        if (open != '(') return false
        if (splitTopLevel(inner).count { it.isNotBlank() } < 2) return false
        var hasLatin = false
        var hasNonLatin = false
        for (cp in inner.codePoints().toArray()) {
            if (!Character.isLetter(cp)) continue
            if (Character.UnicodeScript.of(cp) == Character.UnicodeScript.LATIN) {
                hasLatin = true
            } else {
                hasNonLatin = true
            }
            if (hasLatin && hasNonLatin) break
        }
        if (!hasLatin || !hasNonLatin) return false
        return !DedupeText.matchesAnyName(inner, context.nonAuthorTagNames)
    }

    private fun isActivityGroup(inner: String): Boolean {
        val compact = buildString {
            val normalized = DedupeText.nfkc(inner).lowercase()
            for (c in normalized) {
                if (c.isLetterOrDigit() || c == '☆' || c == '★') append(c)
            }
        }
        if (compact.isEmpty()) return false
        return ACTIVITY_REGEXES.any { it.matches(compact) }
    }

    private fun isLanguageOrVersionGroup(inner: String): Boolean {
        val normalized = DedupeText.normalize(inner)
        if (normalized.isEmpty()) return false
        if (LANGUAGE_CJK_MARKERS.any { normalized.contains(it) }) return true
        return normalized.split(' ').any { it in LANGUAGE_TOKENS }
    }

    // --- issue parsing ----------------------------------------------------------

    private class IssueAccumulator {
        val numbers = LinkedHashSet<Int>()
        var isRange = false
        var isCollection = false
        val markers = LinkedHashSet<String>()
        var conflict = false

        fun addNumber(number: Int) {
            numbers += number
        }

        fun addRange(start: Int, end: Int) {
            if (start > end) conflict = true
            isRange = true
            markers += "range"
            numbers += start
            numbers += end
        }

        fun addBundle(bundleNumbers: List<Int>) {
            if (bundleNumbers.isEmpty()) {
                conflict = true
                return
            }
            isCollection = true
            markers += "bundle"
            numbers += bundleNumbers
        }

        fun addCollection() {
            isCollection = true
            markers += "collection"
        }

        fun addMarker(marker: String) {
            markers += marker
        }

        fun finish(): DedupeIssueSignature {
            // More than one distinct sequence number without a range/collection
            // marker means segments disagree (e.g. "Title 2 | Vol.3") -> uncertain.
            if (numbers.size > 1 && !isRange && !isCollection) conflict = true
            return DedupeIssueSignature(
                numbers = numbers.toSet(),
                isRange = isRange,
                isCollection = isCollection,
                markers = markers.toSet(),
            )
        }
    }

    /**
     * Strips every recognised issue/collection expression from [text], records
     * it in [acc], and returns the remaining text (to be normalised into the
     * main title).
     */
    private fun parseIssues(text: String, acc: IssueAccumulator): String {
        var s = text

        s = replaceMatches(s, RANGE_REGEX) { m ->
            val start = m.groupValues[1].toIntOrNull()
            val end = m.groupValues[2].toIntOrNull()
            if (start != null && end != null) acc.addRange(start, end) else acc.conflict = true
        }

        s = replaceMatches(s, PLUS_REGEX) { m ->
            val nums = Regex("\\d+").findAll(m.value).mapNotNull { it.value.toIntOrNull() }.toList()
            acc.addBundle(nums)
        }

        s = replaceMatches(s, EXPLICIT_NUMBER_REGEX) { m ->
            m.groupValues[1].toIntOrNull()?.let { acc.addNumber(it) } ?: run { acc.conflict = true }
        }
        s = replaceMatches(s, KANJI_ORDINAL_REGEX) { m ->
            m.groupValues[1].toIntOrNull()?.let { acc.addNumber(it) } ?: run { acc.conflict = true }
        }
        s = replaceMatches(s, HASH_NUMBER_REGEX) { m ->
            m.groupValues[1].toIntOrNull()?.let { acc.addNumber(it) } ?: run { acc.conflict = true }
        }

        // Part 2 / Part II must be handled before the standalone Roman pass.
        s = replaceMatches(s, PART_REGEX) { m ->
            val raw = m.groupValues[1]
            val n = raw.toIntOrNull() ?: romanToInt(raw)
            if (n != null) {
                acc.addNumber(n)
                acc.addMarker("part")
            } else {
                acc.conflict = true
            }
        }

        s = replaceMatches(s, ROMAN_REGEX) { m ->
            romanToInt(m.groupValues[1])?.let { acc.addNumber(it) }
        }

        s = replaceMatches(s, VOLUME_DIRECTION_REGEX) { m ->
            val n = when (m.groupValues[1]) {
                "上" -> 1
                "中" -> 2
                "下" -> 3
                else -> null
            }
            n?.let { acc.addNumber(it) }
        }
        s = replaceMatches(s, PREFIX_SUFFIX_PART_REGEX) { m ->
            val n = when (m.groupValues[1]) {
                "前" -> 1
                "中" -> 2
                "後", "后" -> 3
                else -> null
            }
            n?.let { acc.addNumber(it) }
        }

        s = replaceMatches(s, COLLECTION_REGEX) { acc.addCollection() }
        s = replaceMatches(s, SEQUEL_REGEX) { acc.addMarker("sequel") }
        s = replaceMatches(s, EXTRA_REGEX) { acc.addMarker("extra") }
        s = replaceMatches(s, SIDE_STORY_REGEX) { acc.addMarker("side_story") }
        s = replaceMatches(s, AFTER_REGEX) { acc.addMarker("after") }

        // Bare numbers last: every explicit form above has already been removed.
        s = replaceMatches(s, BARE_NUMBER_REGEX) { m ->
            m.groupValues[1].toIntOrNull()?.let { acc.addNumber(it) } ?: run { acc.conflict = true }
        }
        return s
    }

    private inline fun replaceMatches(
        text: String,
        regex: Regex,
        crossinline onMatch: (MatchResult) -> Unit,
    ): String =
        regex.replace(text) { match ->
            onMatch(match)
            " "
        }

    private fun romanToInt(raw: String): Int? = when (raw.lowercase()) {
        "ii" -> 2
        "iii" -> 3
        "iv" -> 4
        "vi" -> 6
        "vii" -> 7
        "viii" -> 8
        "ix" -> 9
        else -> null
    }
}
