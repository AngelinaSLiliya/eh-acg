package com.ehgallery.app.ui.search

import com.ehgallery.app.data.model.GalleryItem

/**
 * Local sorting choices for the search results that are already loaded on the
 * device. The site has no global sort parameter for this screen, so choosing an
 * option only reorders the loaded list — no network request, criteria change or
 * history entry.
 */
enum class SearchSortOption(val label: String) {
    DEFAULT("默认顺序"),
    RATING_DESC("评分从高到低"),
    PAGES_DESC("页数从多到少"),
    PAGES_ASC("页数从少到多"),
}

/**
 * Returns [items] ordered locally according to [option].
 *
 * - [SearchSortOption.DEFAULT] returns the list unchanged (site order).
 * - [SearchSortOption.RATING_DESC] sorts by rating descending; 0-star items are
 *   kept (at the end) until the user picks a different option.
 * - [SearchSortOption.PAGES_DESC] / [SearchSortOption.PAGES_ASC] sort by page
 *   count, 0-page entries included.
 *
 * Every branch uses `sortedWith`, which is a stable sort: items with the same
 * rating/pages keep their original relative (site) order, so no tie-breaker is
 * added. An empty list is returned as-is. The input list is never mutated.
 */
fun sortSearchItems(
    items: List<GalleryItem>,
    option: SearchSortOption,
): List<GalleryItem> = when (option) {
    SearchSortOption.DEFAULT -> items
    SearchSortOption.RATING_DESC -> items.sortedWith(compareByDescending { it.rating })
    SearchSortOption.PAGES_DESC -> items.sortedWith(compareByDescending { it.pages })
    SearchSortOption.PAGES_ASC -> items.sortedWith(compareBy { it.pages })
}
