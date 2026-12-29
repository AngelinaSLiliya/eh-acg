package com.ehgallery.app.data.net

import com.ehgallery.app.data.model.GalleryCategory
import com.ehgallery.app.data.model.SearchCriteria
import com.ehgallery.app.data.model.SearchLanguage

data class BuiltSearchQuery(
    val searchText: String = "",
    val categoriesMask: Int? = null,
    val useAdvancedSearch: Boolean = false,
    val minRating: Int = 0,
    val pagesFrom: Int? = null,
    val pagesTo: Int? = null,
)

/**
 * Turns user-friendly filters into the actual E-Hentai search query.
 *
 * E-Hentai's web search has no "order by" parameter; it always uses the site's
 * default ordering. It does support a minimum rating and a page-count range via
 * the advanced-search flags. Search text is limited to 200 characters and at
 * most 5 name/tag inclusion terms.
 */
/**
 * 1.2.1: "搜索时默认加上中文筛选". When the preference is enabled and the
 * criteria have no explicit language (ANY), the query is searched as CHINESE;
 * an explicit other language (English/Japanese/Korean/OTHER) is respected.
 * Only user-facing searches use this helper — recommendation seed searches keep
 * their own "仅推荐中文" switch.
 */
fun applyDefaultChineseSearch(criteria: SearchCriteria, defaultChineseOnly: Boolean): SearchCriteria =
    if (defaultChineseOnly && criteria.language == SearchLanguage.ANY) {
        criteria.copy(language = SearchLanguage.CHINESE)
    } else {
        criteria
    }
object SearchQueryBuilder {
    const val MAX_QUERY_LENGTH = 200
    const val MAX_TAGS = 5

    private val TAG_NAMESPACES = setOf(
        "artist", "a",
        "character", "char", "c",
        "cosplayer", "cos",
        "female", "f",
        "group", "circle", "g",
        "language", "lang", "l",
        "location", "loc",
        "male", "m",
        "mixed", "x",
        "other", "o",
        "parody", "series", "p",
        "reclass", "r",
        "tag",
        "temp",
    )

    fun externalString(criteria: SearchCriteria): String = composeSearchText(criteria)

    fun validate(criteria: SearchCriteria): String? {
        if (criteria.minRating != 0 && criteria.minRating !in 2..5) {
            return "最低评分只能是 2–5 星或不限。"
        }
        val from = criteria.pagesFrom
        val to = criteria.pagesTo
        if (from != null && (from < 0 || from > 9999)) return "最少页数需在 0–9999 之间。"
        if (to != null && (to < 0 || to > 9999)) return "最多页数需在 0–9999 之间。"
        if (from != null && to != null && from > to) return "页数范围有误：最少页数不能大于最多页数。"
        val text = composeSearchText(criteria)
        if (text.length > MAX_QUERY_LENGTH) {
            return "搜索条件过长（${text.length}/$MAX_QUERY_LENGTH 字符），请精简关键词、标题或标签。"
        }
        val cleanedTags = parseTags(criteria.tags)
        if (cleanedTags.size > MAX_TAGS) return "标签最多填写 $MAX_TAGS 个。"
        return null
    }

    fun build(criteria: SearchCriteria): BuiltSearchQuery {
        validate(criteria)?.let { throw EhException.Validation(it) }
        val searchText = composeSearchText(criteria)
        val selected = criteria.categories.ifEmpty { GalleryCategory.entries.toSet() }
        val mask = if (selected.size >= GalleryCategory.entries.size) {
            null
        } else {
            selected.fold(0) { acc, category -> acc or category.bit }
        }
        val advanced = criteria.minRating in 2..5 || criteria.pagesFrom != null || criteria.pagesTo != null
        return BuiltSearchQuery(
            searchText = searchText,
            // f_cats is the complement of the categories that should be shown.
            categoriesMask = mask?.let { GalleryCategory.ALL_BITS and it.inv() },
            useAdvancedSearch = advanced,
            minRating = criteria.minRating.takeIf { it in 2..5 } ?: 0,
            pagesFrom = criteria.pagesFrom,
            pagesTo = criteria.pagesTo,
        )
    }

    fun composeSearchText(criteria: SearchCriteria): String {
        val terms = mutableListOf<String>()
        cleanKeyword(criteria.keyword).takeIf { it.isNotEmpty() }?.let(terms::add)
        // 1.2.1 uploader homepage: `uploader:"name"` restricts the search to
        // that uploader. Quotes in the name are stripped so the phrase stays
        // valid; E-Hentai accepts quoted uploader names (including spaces).
        cleanPhrase(criteria.uploader).takeIf { it.isNotEmpty() }?.let { terms += "uploader:\"$it\"" }
        cleanPhrase(criteria.title).takeIf { it.isNotEmpty() }?.let { terms += "title:\"$it\"" }
        cleanPhrase(criteria.artist).takeIf { it.isNotEmpty() }?.let { terms += "artist:\"$it\"" }
        for (tag in parseTags(criteria.tags)) {
            terms += "${tag.first}:\"${tag.second}\""
        }
        val language = criteria.language
        if (language != SearchLanguage.ANY && language.value.isNotBlank()) {
            terms += "language:${language.value}"
        }
        return terms.joinToString(" ").trim()
    }

    /**
     * Returns (namespace, tag text) pairs. A plain tag becomes `tag:"..."`.
     * A known namespace prefix such as `female:` or `f:` is preserved.
     */
    internal fun parseTags(rawTags: List<String>): List<Pair<String, String>> {
        val result = mutableListOf<Pair<String, String>>()
        for (raw in rawTags) {
            // The UI lets users separate tags with commas/newlines; callers may
            // also pass one tag per list element (search history).
            val pieces = raw.split(',', '，', ';', '；', '\n').map { it.trim() }.filter { it.isNotEmpty() }
            for (piece in pieces) {
                val withoutQuotes = piece.trim().trim('"', '\'', '“', '”')
                val namespaceRegex = Regex("^([A-Za-z][A-Za-z0-9_-]*)\\s*:\\s*(.+)$")
                val match = namespaceRegex.matchEntire(withoutQuotes)
                val namespace: String
                val value: String
                if (match != null && match.groupValues[1].lowercase() in TAG_NAMESPACES) {
                    namespace = match.groupValues[1].lowercase()
                    value = cleanPhrase(match.groupValues[2].trimEnd('$').trim())
                } else {
                    namespace = "tag"
                    value = cleanPhrase(withoutQuotes.trimEnd('$'))
                }
                if (value.isNotEmpty()) result += namespace to value
            }
        }
        return result
    }

    private fun cleanKeyword(raw: String): String =
        raw.replace(Regex("\\s+"), " ").trim()

    private fun cleanPhrase(raw: String): String =
        raw.replace('"', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()
}
