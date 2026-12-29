package com.ehgallery.app.ui.reader

import com.ehgallery.app.data.model.ReaderSettings

/** Pure helpers for the reader's image prefetch window (unit-testable). */
internal object ReaderPrefetch {
    /**
     * Whether the image of page [index] should be prefetched when the user is on
     * [current], given the configured [preloadCount] (0..30).
     *
     * Always true for the current page. With preloading enabled the next
     * [preloadCount] pages and the previous page are warmed; with 0 nothing
     * besides the current page is prefetched.
     */
    fun shouldPrefetchImage(index: Int, current: Int, preloadCount: Int): Boolean {
        val preload = ReaderSettings.clampPreloadCount(preloadCount)
        if (index == current) return true
        if (preload <= 0) return false
        return index in (current + 1)..(current + preload) || index == current - 1
    }
}
