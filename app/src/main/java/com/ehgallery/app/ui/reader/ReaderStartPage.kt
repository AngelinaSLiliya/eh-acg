package com.ehgallery.app.ui.reader

/**
 * Pure helpers deciding where a reading session starts. Kept free of Android
 * and repository dependencies so the restoration rules can be unit-tested.
 */
internal object ReaderStartPage {
    /** Route value meaning "restore the saved reading-history page". */
    const val RESTORE_FROM_HISTORY = -1

    /**
     * Resolves the zero-based page the reader opens at.
     *
     * - An explicit [initialStartPage] `>= 0` always wins ("从头阅读" passes 0).
     * - `-1` (or any negative value, used by "继续阅读") restores the saved
     *   [historyPage].
     * - Missing history falls back to the first page.
     * - The result is clamped into `0..totalPages-1` (0 when there are no pages).
     */
    fun resolve(initialStartPage: Int, historyPage: Int?, totalPages: Int): Int {
        if (totalPages <= 0) return 0
        val requested = if (initialStartPage >= 0) initialStartPage else (historyPage ?: 0)
        return requested.coerceIn(0, totalPages - 1)
    }

    /**
     * Page used when reading straight from a local download (offline direct
     * entry or the network-failure fallback).
     *
     * It first applies the same rules as [resolve], then keeps the requested
     * page when its image is actually on disk. A page that is not downloaded
     * (e.g. history points at a page that was never saved) falls back to the
     * first downloaded page, or 0 when nothing is available.
     */
    fun resolveOffline(
        initialStartPage: Int,
        historyPage: Int?,
        downloadedPages: Set<Int>,
        totalPages: Int,
    ): Int {
        if (totalPages <= 0) return 0
        val requested = resolve(initialStartPage, historyPage, totalPages)
        if (requested in downloadedPages) return requested
        return downloadedPages.minOrNull()?.coerceIn(0, totalPages - 1) ?: 0
    }

    /**
     * Whether opening an offline session may write its start page to the saved
     * reading history.
     *
     * Only true when [resolveOffline] lands on the page that was actually
     * requested (explicit page, or the saved history page for `-1`). If the
     * requested page is not downloaded and the reader falls back to the first
     * downloaded page, the saved progress must be left untouched: e.g. history
     * page 20 with only pages 0–9 on disk should stay at 20, otherwise merely
     * opening the offline reader would destroy the real progress. The user's
     * own page turns later update history through `setCurrentPage` /
     * `jumpToPage` as usual.
     */
    fun shouldRecordOfflineStart(
        initialStartPage: Int,
        historyPage: Int?,
        downloadedPages: Set<Int>,
        totalPages: Int,
    ): Boolean {
        if (totalPages <= 0) return false
        val requested = resolve(initialStartPage, historyPage, totalPages)
        val start = resolveOffline(initialStartPage, historyPage, downloadedPages, totalPages)
        return start == requested && start in downloadedPages
    }
}
