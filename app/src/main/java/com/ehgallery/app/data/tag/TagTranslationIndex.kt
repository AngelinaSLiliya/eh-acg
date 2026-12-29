package com.ehgallery.app.data.tag

import com.ehgallery.app.data.model.TagSuggestion
import java.util.Locale

/**
 * In-memory index over the bundled EhTagTranslation names (English <-> Chinese).
 *
 * Used by the search box's tag suggestions: typing `蔚蓝档案` suggests
 * `parody:blue archive` (Chinese name match), typing `blue archive` or `蓝图`
 * suggests the same tag via its English name. Selecting a suggestion or pressing
 * Search with an exact tag name runs that tag's gallery search.
 *
 * Pure Kotlin (no Android dependencies) so it can be unit-tested directly.
 */
class TagTranslationIndex(entries: List<TagSuggestion>) {
    private data class Indexed(
        val entry: TagSuggestion,
        val chinese: String,
        val english: String,
        val fullName: String,
    )

    private val indexed: List<Indexed> = entries.map {
        Indexed(
            entry = it,
            chinese = it.translation.lowercase(Locale.ROOT),
            english = it.name.lowercase(Locale.ROOT),
            fullName = it.fullName.lowercase(Locale.ROOT),
        )
    }

    private val byFullName: Map<String, TagSuggestion> =
        entries.associateBy { it.fullName.lowercase(Locale.ROOT) }

    /**
     * Returns up to [limit] tags matching [rawQuery] by Chinese translation,
     * English tag name or `namespace:name`. Exact matches rank first, then
     * prefix matches, then substring matches; ties prefer more useful content
     * namespaces (parody / character / artist / ...).
     */
    fun suggest(rawQuery: String, limit: Int = DEFAULT_LIMIT): List<TagSuggestion> {
        val query = normalize(rawQuery)
        if (query.isEmpty() || limit <= 0) return emptyList()
        val ranked = ArrayList<Pair<Int, TagSuggestion>>()
        for (item in indexed) {
            val rank = when {
                item.chinese == query || item.english == query || item.fullName == query -> 0
                item.chinese.startsWith(query) || item.english.startsWith(query) ||
                    item.fullName.startsWith(query) -> 1
                item.chinese.contains(query) || item.english.contains(query) ||
                    item.fullName.contains(query) -> 2
                else -> continue
            }
            ranked += rank to item.entry
        }
        return ranked
            .sortedWith(
                compareBy<Pair<Int, TagSuggestion>> { it.first }
                    .thenBy { namespacePriority(it.second.namespace) }
                    .thenBy { it.second.translation.length }
                    .thenBy { it.second.name.length }
                    .thenBy { it.second.name },
            )
            .take(limit)
            .map { it.second }
    }

    /**
     * Returns the tag whose Chinese name, English name or `namespace:name`
     * equals [rawQuery]; null when the query is not an exact tag name. Used to
     * make pressing Search on `蔚蓝档案` open the `parody:blue archive` search
     * instead of searching the Chinese text as a keyword.
     */
    fun exact(rawQuery: String): TagSuggestion? {
        val query = normalize(rawQuery)
        if (query.isEmpty()) return null
        byFullName[query]?.let { return it }
        return indexed
            .asSequence()
            .filter { it.chinese == query || it.english == query }
            .map { it.entry }
            .minWithOrNull(
                compareBy<TagSuggestion> { namespacePriority(it.namespace) }
                    .thenBy { it.translation.length }
                    .thenBy { it.name.length }
                    .thenBy { it.name },
            )
    }

    /**
     * Chinese translation of exactly `namespace:name` (case-insensitive, with
     * surrounding/repeated whitespace normalized), or null when the tag is not
     * in the bundled table.
     *
     * The lookup is always namespaced: `parody:halo`, `female:halo` and
     * `male:halo` are distinct tags even though they share a name, so a plain
     * name lookup would be ambiguous and is deliberately not supported.
     */
    fun translation(namespace: String, name: String): String? {
        val ns = normalize(namespace)
        val tagName = normalize(name)
        if (ns.isEmpty() || tagName.isEmpty()) return null
        return byFullName["$ns:$tagName"]?.translation
    }

    val size: Int get() = indexed.size

    companion object {
        const val DEFAULT_LIMIT = 6

        // Gallery-content namespaces first; language/location/other last. The
        // bundled asset has no rows/reclass namespaces.
        private val NAMESPACE_PRIORITY = listOf(
            "parody", "character", "artist", "group", "cosplayer",
            "female", "male", "mixed", "other", "location", "language",
        )

        private fun namespacePriority(namespace: String): Int {
            val index = NAMESPACE_PRIORITY.indexOf(namespace.lowercase(Locale.ROOT))
            return if (index >= 0) index else NAMESPACE_PRIORITY.size
        }

        internal fun normalize(raw: String): String =
            raw.trim().replace(Regex("\\s+"), " ").lowercase(Locale.ROOT)

        /**
         * Parses the TSV generated by `tools/build_tag_db.py`:
         * `#ns<TAB>namespace<TAB>label` header lines followed by
         * `namespace<TAB>english<TAB>chinese` rows. Other `#` lines are ignored.
         */
        fun parseTsv(text: String): TagTranslationIndex {
            val labels = HashMap<String, String>()
            val rows = ArrayList<Triple<String, String, String>>()
            for (line in text.lineSequence()) {
                if (line.isBlank()) continue
                if (line.startsWith("#")) {
                    val parts = line.split('\t')
                    if (parts.size >= 3 && parts[0] == "#ns") labels[parts[1].trim()] = parts[2].trim()
                    continue
                }
                val parts = line.split('\t')
                if (parts.size < 3) continue
                val namespace = parts[0].trim()
                val english = parts[1].trim()
                val chinese = parts[2].trim()
                if (namespace.isNotEmpty() && english.isNotEmpty() && chinese.isNotEmpty()) {
                    rows += Triple(namespace, english, chinese)
                }
            }
            val entries = rows.map { (namespace, english, chinese) ->
                TagSuggestion(
                    namespace = namespace,
                    name = english,
                    translation = chinese,
                    namespaceLabel = labels[namespace].orEmpty(),
                )
            }
            return TagTranslationIndex(entries)
        }
    }
}
