package com.ehgallery.app.ui.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderStartPageTest {
    @Test
    fun explicitPageWinsOverHistory() {
        // "从头阅读" passes 0 and must not be replaced by the saved history.
        assertEquals(0, ReaderStartPage.resolve(0, historyPage = 7, totalPages = 20))
        // An explicit page also wins over the saved history.
        assertEquals(7, ReaderStartPage.resolve(7, historyPage = 3, totalPages = 20))
        // Explicit last page stays the (zero-based) last page.
        assertEquals(19, ReaderStartPage.resolve(19, historyPage = 3, totalPages = 20))
    }

    @Test
    fun restoreFromHistoryUsesTheSavedPage() {
        // The detail "继续阅读" button and the route default pass -1.
        assertEquals(7, ReaderStartPage.resolve(-1, historyPage = 7, totalPages = 20))
        // Any other negative value means the same as -1.
        assertEquals(7, ReaderStartPage.resolve(-5, historyPage = 7, totalPages = 20))
    }

    @Test
    fun missingHistoryStartsAtZeroOrExplicitPage() {
        assertEquals(0, ReaderStartPage.resolve(-1, historyPage = null, totalPages = 20))
        assertEquals(3, ReaderStartPage.resolve(3, historyPage = null, totalPages = 20))
    }

    @Test
    fun outOfRangePagesAreCoerced() {
        // History / explicit page past the end -> last page.
        assertEquals(19, ReaderStartPage.resolve(-1, historyPage = 500, totalPages = 20))
        assertEquals(19, ReaderStartPage.resolve(500, historyPage = 3, totalPages = 20))
        // Negative history -> first page.
        assertEquals(0, ReaderStartPage.resolve(-1, historyPage = -9, totalPages = 20))
        // Single-page galleries always resolve to page 0.
        assertEquals(0, ReaderStartPage.resolve(-1, historyPage = 5, totalPages = 1))
        assertEquals(0, ReaderStartPage.resolve(9, historyPage = 5, totalPages = 1))
    }

    @Test
    fun noPagesAlwaysResolvesToZero() {
        assertEquals(0, ReaderStartPage.resolve(-1, historyPage = 4, totalPages = 0))
        assertEquals(0, ReaderStartPage.resolve(4, historyPage = 4, totalPages = 0))
        assertEquals(0, ReaderStartPage.resolve(-1, historyPage = 4, totalPages = -3))
    }

    @Test
    fun offlineKeepsRequestedPageOnlyWhenItIsDownloaded() {
        val downloaded = setOf(2, 4, 9)
        // History page 4 is on disk -> restore it.
        assertEquals(4, ReaderStartPage.resolveOffline(-1, historyPage = 4, downloadedPages = downloaded, totalPages = 10))
        // Explicit page 9 is on disk -> use it.
        assertEquals(9, ReaderStartPage.resolveOffline(9, historyPage = 4, downloadedPages = downloaded, totalPages = 10))
        // Explicit page 0 is not downloaded -> first downloaded page (2).
        assertEquals(2, ReaderStartPage.resolveOffline(0, historyPage = null, downloadedPages = downloaded, totalPages = 10))
    }

    @Test
    fun offlineFallsBackToFirstDownloadedPageWhenHistoryIsNotLocal() {
        val downloaded = setOf(5, 6, 7)
        // History points at page 1, which was never downloaded -> 5.
        assertEquals(5, ReaderStartPage.resolveOffline(-1, historyPage = 1, downloadedPages = downloaded, totalPages = 10))
        // A history page beyond the total page count is first clamped, then the
        // clamped page (9) is not downloaded -> 5.
        assertEquals(5, ReaderStartPage.resolveOffline(-1, historyPage = 99, downloadedPages = downloaded, totalPages = 10))
        // No local pages at all -> 0 rather than a crash.
        assertEquals(0, ReaderStartPage.resolveOffline(-1, historyPage = 3, downloadedPages = emptySet(), totalPages = 10))
        // No pages in the gallery at all -> 0.
        assertEquals(0, ReaderStartPage.resolveOffline(8, historyPage = 3, downloadedPages = downloaded, totalPages = 0))
    }

    @Test
    fun offlineDownloadedPagesBeyondMetadataTotalAreCoerced() {
        // Metadata says 5 total pages but page index 8 is on disk (stale metadata):
        // the resolved page must still be a valid index.
        assertEquals(8, ReaderStartPage.resolveOffline(8, historyPage = null, downloadedPages = setOf(8), totalPages = 10))
        assertEquals(9, ReaderStartPage.resolveOffline(-1, historyPage = 50, downloadedPages = setOf(4, 9), totalPages = 10))
    }

    @Test
    fun offlineStartIsRecordedWhenTheRequestedPageIsDownloaded() {
        // "继续阅读": history page 4 is on disk -> safe to refresh history.
        assertTrue(
            ReaderStartPage.shouldRecordOfflineStart(
                initialStartPage = -1,
                historyPage = 4,
                downloadedPages = setOf(2, 4, 9),
                totalPages = 10,
            ),
        )
        // Explicit page ("从头阅读" passes 0) that is on disk -> recorded.
        assertTrue(
            ReaderStartPage.shouldRecordOfflineStart(
                initialStartPage = 0,
                historyPage = 7,
                downloadedPages = setOf(0, 1, 2),
                totalPages = 10,
            ),
        )
        // No history yet: the default page 0 is downloaded -> recorded.
        assertTrue(
            ReaderStartPage.shouldRecordOfflineStart(
                initialStartPage = -1,
                historyPage = null,
                downloadedPages = setOf(0, 1, 2),
                totalPages = 10,
            ),
        )
    }

    @Test
    fun offlineFallbackToFirstDownloadedPageDoesNotOverwriteHistory() {
        // The reported bug: history is page 20 but only pages 0-9 are on disk.
        // resolveOffline falls back to page 0, and opening the reader must NOT
        // write page 0 into the saved history.
        val downloaded = (0..9).toSet()
        assertEquals(0, ReaderStartPage.resolveOffline(-1, historyPage = 20, downloadedPages = downloaded, totalPages = 100))
        assertFalse(
            ReaderStartPage.shouldRecordOfflineStart(
                initialStartPage = -1,
                historyPage = 20,
                downloadedPages = downloaded,
                totalPages = 100,
            ),
        )
        // Explicit page 5 is not downloaded -> fallback to the first downloaded
        // page must not be recorded as the new progress either.
        assertFalse(
            ReaderStartPage.shouldRecordOfflineStart(
                initialStartPage = 5,
                historyPage = 20,
                downloadedPages = setOf(2, 3, 4),
                totalPages = 100,
            ),
        )
        // No history and page 0 is missing -> fallback must not create a bogus
        // page-0 history entry.
        assertFalse(
            ReaderStartPage.shouldRecordOfflineStart(
                initialStartPage = -1,
                historyPage = null,
                downloadedPages = setOf(5, 6, 7),
                totalPages = 10,
            ),
        )
    }

    @Test
    fun offlineStartRecordingHandlesClampingAndMissingPages() {
        // Out-of-range history is clamped to the last page (9); when page 9 is
        // downloaded, the clamped requested page is available -> recorded.
        assertTrue(
            ReaderStartPage.shouldRecordOfflineStart(
                initialStartPage = -1,
                historyPage = 99,
                downloadedPages = setOf(4, 9),
                totalPages = 10,
            ),
        )
        // Same clamped history, but the last page is not downloaded -> fallback
        // to page 4 -> not recorded.
        assertFalse(
            ReaderStartPage.shouldRecordOfflineStart(
                initialStartPage = -1,
                historyPage = 99,
                downloadedPages = setOf(4, 5),
                totalPages = 10,
            ),
        )
        // Nothing downloaded / no pages: never recorded.
        assertFalse(
            ReaderStartPage.shouldRecordOfflineStart(
                initialStartPage = -1,
                historyPage = 0,
                downloadedPages = emptySet(),
                totalPages = 10,
            ),
        )
        assertFalse(
            ReaderStartPage.shouldRecordOfflineStart(
                initialStartPage = 0,
                historyPage = 0,
                downloadedPages = setOf(0),
                totalPages = 0,
            ),
        )
    }
}
