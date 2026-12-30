package com.ehgallery.app.ui.components

import com.ehgallery.app.data.model.GalleryCategory

/**
 * Pure local search shared by Favorites, Reading history and Downloads.
 *
 * The search is deliberately limited to what is already available offline and
 * cheap to evaluate: the gallery title and its [GalleryCategory.label]. Tags,
 * favorite notes, uploaders, gids and other metadata are never matched, and
 * typing never triggers a search request.
 */
object LocalGalleryFilter {
    /**
     * True when [query] is blank, or when it is contained in [title] or in the
     * label of [category]. Matching trims surrounding whitespace and ignores
     * case. A null category never matches a non-blank query.
     */
    fun matches(title: String, category: GalleryCategory?, query: String): Boolean {
        val needle = query.trim()
        if (needle.isEmpty()) return true
        if (title.contains(needle, ignoreCase = true)) return true
        val categoryLabel = category?.label ?: return false
        return categoryLabel.contains(needle, ignoreCase = true)
    }

    /**
     * Filters [items] with [matches], using [title] and [category] to read the
     * searchable fields. Original order is preserved; a blank query returns
     * [items] unchanged.
     */
    fun <T> filter(
        items: List<T>,
        query: String,
        title: (T) -> String,
        category: (T) -> GalleryCategory?,
    ): List<T> {
        if (query.isBlank()) return items
        return items.filter { matches(title(it), category(it), query) }
    }
}
