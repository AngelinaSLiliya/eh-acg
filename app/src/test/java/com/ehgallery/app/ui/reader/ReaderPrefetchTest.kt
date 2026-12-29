package com.ehgallery.app.ui.reader

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderPrefetchTest {
    @Test
    fun defaultWindowWarmsCurrentPreviousAndNextTenPages() {
        val current = 20
        assertTrue(ReaderPrefetch.shouldPrefetchImage(20, current, 10))
        assertTrue(ReaderPrefetch.shouldPrefetchImage(19, current, 10))
        for (index in 21..30) {
            assertTrue("page $index should be prefetched", ReaderPrefetch.shouldPrefetchImage(index, current, 10))
        }
        assertFalse(ReaderPrefetch.shouldPrefetchImage(18, current, 10))
        assertFalse(ReaderPrefetch.shouldPrefetchImage(31, current, 10))
    }

    @Test
    fun zeroDisablesAllPreloadingExceptTheCurrentPage() {
        assertTrue(ReaderPrefetch.shouldPrefetchImage(0, 0, 0))
        assertFalse(ReaderPrefetch.shouldPrefetchImage(1, 0, 0))
        assertFalse(ReaderPrefetch.shouldPrefetchImage(0, 1, 0))
        assertFalse(ReaderPrefetch.shouldPrefetchImage(2, 1, 0))
    }

    @Test
    fun configuredCountsOneAndThirtyAndOutOfRangeValuesAreHandled() {
        assertTrue(ReaderPrefetch.shouldPrefetchImage(6, 5, 1))
        assertFalse(ReaderPrefetch.shouldPrefetchImage(7, 5, 1))
        assertTrue(ReaderPrefetch.shouldPrefetchImage(4, 5, 1))
        assertTrue(ReaderPrefetch.shouldPrefetchImage(35, 5, 30))
        assertFalse(ReaderPrefetch.shouldPrefetchImage(36, 5, 30))
        // Out-of-range values are clamped to 0..30.
        assertFalse(ReaderPrefetch.shouldPrefetchImage(6, 5, -3))
        assertTrue(ReaderPrefetch.shouldPrefetchImage(35, 5, 99))
        assertFalse(ReaderPrefetch.shouldPrefetchImage(36, 5, 99))
    }
}
