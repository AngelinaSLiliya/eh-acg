package com.ehgallery.app.ui.search

import com.ehgallery.app.data.model.GalleryItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM tests for the local search-result sorting: site order for DEFAULT,
 * rating descending (0-star items kept), page count ascending/descending (0-page
 * items kept), stable ties and empty-list safety.
 */
class SearchSortTest {
    private fun item(
        gid: Long,
        rating: Double = 0.0,
        pages: Int = 0,
    ) = GalleryItem(
        gid = gid,
        token = "token$gid",
        title = "Gallery $gid",
        rating = rating,
        pages = pages,
    )

    @Test
    fun defaultKeepsTheOriginalSiteOrder() {
        val items = listOf(
            item(5, rating = 2.0, pages = 10),
            item(1, rating = 4.9, pages = 80),
            item(3, rating = 0.0, pages = 0),
            item(2, rating = 3.5, pages = 25),
        )

        val result = sortSearchItems(items, SearchSortOption.DEFAULT)

        assertEquals(listOf(5L, 1L, 3L, 2L), result.map { it.gid })
        assertEquals(items, result)
        // DEFAULT returns the list as-is (no copy/reorder).
        assertSame(items, result)
    }

    @Test
    fun ratingDescendingIncludesZeroRatedItemsAndKeepsTiesStable() {
        // gid 1 and 3 tie at 4.5 (pages differ, so pages must not affect the
        // order); gid 2 and 5 tie at 3.0; gid 4 and 6 tie at 0.0 (kept at the end).
        val items = listOf(
            item(1, rating = 4.5, pages = 30),
            item(2, rating = 3.0, pages = 100),
            item(3, rating = 4.5, pages = 10),
            item(4, rating = 0.0, pages = 80),
            item(5, rating = 3.0, pages = 5),
            item(6, rating = 0.0, pages = 2),
        )

        val result = sortSearchItems(items, SearchSortOption.RATING_DESC)

        assertEquals(listOf(1L, 3L, 2L, 5L, 4L, 6L), result.map { it.gid })
        // Every input item is still present and the input list was not mutated.
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L, 6L), items.map { it.gid })
        assertEquals(items.size, result.size)
    }

    @Test
    fun pagesDescendingIncludesZeroPageItemsAndKeepsTiesStable() {
        // gid 3 and 6 tie at 50 pages; 1 and 4 tie at 20; 2 and 5 tie at 0
        // (kept at the end). Ratings differ, so rating must not affect the order.
        val items = listOf(
            item(1, rating = 1.0, pages = 20),
            item(2, rating = 5.0, pages = 0),
            item(3, rating = 2.0, pages = 50),
            item(4, rating = 4.0, pages = 20),
            item(5, rating = 3.0, pages = 0),
            item(6, rating = 0.0, pages = 50),
        )

        val result = sortSearchItems(items, SearchSortOption.PAGES_DESC)

        assertEquals(listOf(3L, 6L, 1L, 4L, 2L, 5L), result.map { it.gid })
        // Zero-page entries are kept (at the end), not dropped.
        assertEquals(listOf(2L, 5L), result.takeLast(2).map { it.gid })
    }

    @Test
    fun pagesAscendingIncludesZeroPageItemsAndKeepsTiesStable() {
        val items = listOf(
            item(1, rating = 1.0, pages = 20),
            item(2, rating = 5.0, pages = 0),
            item(3, rating = 2.0, pages = 50),
            item(4, rating = 4.0, pages = 20),
            item(5, rating = 3.0, pages = 0),
            item(6, rating = 0.0, pages = 50),
        )

        val result = sortSearchItems(items, SearchSortOption.PAGES_ASC)

        assertEquals(listOf(2L, 5L, 1L, 4L, 3L, 6L), result.map { it.gid })
        // Zero-page entries are kept (at the front), not dropped.
        assertEquals(listOf(2L, 5L), result.take(2).map { it.gid })
    }

    @Test
    fun emptyListsAreSafeForEveryOptionAndSortingDoesNotMutateTheInput() {
        SearchSortOption.entries.forEach { option ->
            val result = sortSearchItems(emptyList(), option)
            assertTrue("expected empty result for $option", result.isEmpty())
        }

        val original = listOf(
            item(1, rating = 1.0, pages = 10),
            item(2, rating = 3.0, pages = 5),
        )
        val sorted = sortSearchItems(original, SearchSortOption.RATING_DESC)
        assertEquals(listOf(1L, 2L), original.map { it.gid })
        assertEquals(listOf(2L, 1L), sorted.map { it.gid })
        // Ties across all fields still fall back to the original order.
        val identical = listOf(item(9, 2.5, 12), item(7, 2.5, 12), item(8, 2.5, 12))
        SearchSortOption.entries.forEach { option ->
            assertEquals(listOf(9L, 7L, 8L), sortSearchItems(identical, option).map { it.gid })
        }
    }
}
