package com.ehgallery.app.ui.gallery

import com.ehgallery.app.data.dedupe.DedupeTitleContext
import com.ehgallery.app.data.dedupe.DedupeTitleParser
import com.ehgallery.app.data.model.GalleryDetail
import com.ehgallery.app.data.model.GalleryItem
import com.ehgallery.app.data.model.GalleryTag
import com.ehgallery.app.data.net.SearchQueryBuilder
import java.util.Locale

/**
 * 1.3.0 detail page "相似推荐": keep up to ten highest-rated works similar to
 * the current gallery. Pure logic so it can be unit-tested without Android.
 *
 * Seeds are the current gallery's most identifying tags (group / artist /
 * parody / character first, then the remaining non-language namespaces). The
 * search itself is executed by the ViewModel through the normal search API;
 * candidates are filtered and sorted here.
 */
object SimilarGalleryPicker {
    const val LIMIT = 10

    /** Namespace priority for similarity seeds; `language` is never a seed. */
    private val SEED_NAMESPACE_ORDER = listOf(
        "group", "artist", "parody", "character",
        "female", "male", "other", "mixed", "cosplayer", "reclass", "location", "temp", "tag",
    )

    fun seeds(detail: GalleryDetail, limit: Int = LIMIT): List<String> {
        if (limit <= 0) return emptyList()
        val byNamespace = detail.tags
            .filter { it.namespace != "language" }
            .groupBy { it.namespace }
        val result = LinkedHashSet<String>()
        for (namespace in SEED_NAMESPACE_ORDER) {
            for (tag in byNamespace[namespace].orEmpty()) {
                if (tag.fullName.isNotBlank()) result += tag.fullName
                if (result.size >= limit) return result.toList()
            }
        }
        // Any namespace not in the priority list still contributes as a last
        // resort (e.g. future E-Hentai tag namespaces).
        for (tag in detail.tags) {
            if (tag.namespace == "language" || tag.namespace in SEED_NAMESPACE_ORDER) continue
            if (tag.fullName.isNotBlank()) result += tag.fullName
            if (result.size >= limit) return result.toList()
        }
        return result.toList()
    }

    /**
     * Tags used for the first inclusion (AND) search. This must stay within
     * [SearchQueryBuilder.MAX_TAGS] (the site accepts at most five inclusion
     * terms). [LIMIT] is the number of recommendations to display and must not
     * be reused here: a six-to-ten-tag query fails validation, which used to
     * make the whole section silently disappear.
     */
    fun searchSeeds(detail: GalleryDetail): List<String> =
        seeds(detail, limit = SearchQueryBuilder.MAX_TAGS)

    /**
     * Narrower fallback seeds when the first tag search yields too few
     * results. Prefer the work/series and character tags (`parody` then
     * `character`) so the fallback stays "same series" instead of collapsing
     * into the same author/circle; if neither exists, fill from [seeds].
     */
    fun fallbackSeeds(detail: GalleryDetail, limit: Int = 2): List<String> {
        if (limit <= 0) return emptyList()
        val result = LinkedHashSet<String>()
        for (namespace in listOf("parody", "character")) {
            detail.tags.firstOrNull {
                it.namespace == namespace && it.fullName.isNotBlank()
            }?.let { result += it.fullName }
            if (result.size >= limit) return result.toList()
        }
        for (seed in seeds(detail, limit = detail.tags.size)) {
            result += seed
            if (result.size >= limit) break
        }
        return result.toList()
    }

    /**
     * Removes the current gallery and duplicates, then sorts by rating
     * (descending), favorite count (descending) and page count (descending),
     * keeping at most [limit] items.
     *
     * 1.2.2 feedback "相似推荐有重复": candidates are de-duplicated by the same
     * conservative title signature as the dedupe engine (normalized main title
     * + extras, parsed with the gallery's own tag context). Using the context
     * is important for malformed titles such as `...]Blue Archive) Junjou
     * Communication`: without it the missing-`(` repair cannot run and the
     * current work's other uploads would neither be excluded nor folded.
     *
     * Different series with the same prose (e.g. `Summer (Blue Archive)` vs
     * `Summer (Azur Lane)`) have different extras and therefore stay separate.
     * Candidates without a usable title are skipped so they cannot bypass the
     * de-duplication set; uncertain titles fall back to their raw normalized
     * text so only identical raw titles fold.
     */
    fun pick(
        currentGid: Long,
        candidates: List<GalleryItem>,
        limit: Int = LIMIT,
        currentTitle: String = "",
        currentTags: List<GalleryTag> = emptyList(),
    ): List<GalleryItem> {
        if (limit <= 0) return emptyList()
        val currentKey = signatureKey(currentTitle, currentTags)
        val seen = HashSet<String>()
        return candidates
            .asSequence()
            .filter { it.gid != currentGid && it.title.isNotBlank() }
            .distinctBy { it.gid }
            .sortedWith(
                compareByDescending<GalleryItem> { it.rating }
                    .thenByDescending { it.favoriteCount ?: 0 }
                    .thenByDescending { it.pages },
            )
            .filter { item ->
                val key = signatureKey(item.title, item.tags)
                if (key.isEmpty()) return@filter false
                if (currentKey.isNotEmpty() && key == currentKey) return@filter false
                seen.add(key)
            }
            .take(limit)
            .toList()
    }

    /**
     * Conservative work key used to fold different versions of one gallery:
     * `certain` main title plus its sorted extras (series/character context).
     * Falls back to whitespace-normalized raw text for uncertain titles.
     */
    private fun signatureKey(title: String, tags: List<GalleryTag>): String {
        if (title.isBlank()) return ""
        val signature = runCatching {
            DedupeTitleParser.parse(title, DedupeTitleContext.fromTags(tags))
        }.getOrNull()
        if (signature != null && signature.certain && signature.mainTitle.isNotBlank()) {
            return "s:" + signature.mainTitle + "\u0000" + signature.extras.joinToString("\u0001")
        }
        val raw = title.trim().lowercase(Locale.ROOT).replace(WhitespaceRegex, " ")
        return if (raw.isBlank()) "" else "r:$raw"
    }

    private val WhitespaceRegex = Regex("\\s+")
}
