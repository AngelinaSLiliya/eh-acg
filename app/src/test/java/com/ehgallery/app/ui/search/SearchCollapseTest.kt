package com.ehgallery.app.ui.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM tests for the pure follow-finger collapse math of the root Search header:
 * user-drag consumption, leaving the remainder to the list, and the release
 * settle target.
 */
class SearchCollapseTest {
    private val eps = 1e-4

    @Test
    fun downwardDragCollapsesHeaderAndLeavesExtraDeltaForList() {
        // Start expanded; a -50px drag over a 200px range moves fraction to 0.25
        // and consumes all 50px (the list gets nothing).
        val first = collapseFractionAfterScroll(currentFraction = 0f, availableY = -50f, rangePx = 200f)
        assertEquals(0.25, first.fraction.toDouble(), eps)
        assertEquals(-50.0, first.consumedPx.toDouble(), eps)

        // Near collapsed, only the remaining 40px is consumed; the other -60px is
        // left for the list.
        val nearEnd = collapseFractionAfterScroll(currentFraction = 0.8f, availableY = -100f, rangePx = 200f)
        assertEquals(1.0, nearEnd.fraction.toDouble(), eps)
        assertEquals(-40.0, nearEnd.consumedPx.toDouble(), eps)

        // Fully collapsed: nothing is consumed and the whole drag scrolls the list.
        val collapsed = collapseFractionAfterScroll(currentFraction = 1f, availableY = -80f, rangePx = 200f)
        assertEquals(1.0, collapsed.fraction.toDouble(), eps)
        assertEquals(0.0, collapsed.consumedPx.toDouble(), eps)
    }

    @Test
    fun upwardDragExpandsHeaderAndLeavesExtraDeltaForList() {
        // Partially collapsed: a +100px pull expands by 0.5.
        val half = collapseFractionAfterScroll(currentFraction = 1f, availableY = 100f, rangePx = 200f)
        assertEquals(0.5, half.fraction.toDouble(), eps)
        assertEquals(100.0, half.consumedPx.toDouble(), eps)

        // Only the used 40px is consumed; the remaining +60px goes to the list.
        val expanded = collapseFractionAfterScroll(currentFraction = 0.2f, availableY = 100f, rangePx = 200f)
        assertEquals(0.0, expanded.fraction.toDouble(), eps)
        assertEquals(40.0, expanded.consumedPx.toDouble(), eps)

        // Fully expanded: pulling up consumes nothing.
        val atStart = collapseFractionAfterScroll(currentFraction = 0f, availableY = 100f, rangePx = 200f)
        assertEquals(0.0, atStart.fraction.toDouble(), eps)
        assertEquals(0.0, atStart.consumedPx.toDouble(), eps)
    }

    @Test
    fun zeroRangeOrZeroDeltaLeavesFractionUnchanged() {
        val noRange = collapseFractionAfterScroll(0.5f, -100f, 0f)
        assertEquals(0.5, noRange.fraction.toDouble(), eps)
        assertEquals(0.0, noRange.consumedPx.toDouble(), eps)

        val negativeRange = collapseFractionAfterScroll(0.5f, 100f, -10f)
        assertEquals(0.5, negativeRange.fraction.toDouble(), eps)
        assertEquals(0.0, negativeRange.consumedPx.toDouble(), eps)

        val noDelta = collapseFractionAfterScroll(0.4f, 0f, 200f)
        assertEquals(0.4, noDelta.fraction.toDouble(), eps)
        assertEquals(0.0, noDelta.consumedPx.toDouble(), eps)
    }

    @Test
    fun outOfRangeFractionsAreClamped() {
        val over = collapseFractionAfterScroll(1.5f, -100f, 200f)
        assertEquals(1.0, over.fraction.toDouble(), eps)
        assertEquals(0.0, over.consumedPx.toDouble(), eps)

        val under = collapseFractionAfterScroll(-0.3f, 100f, 200f)
        assertEquals(0.0, under.fraction.toDouble(), eps)
        assertEquals(0.0, under.consumedPx.toDouble(), eps)
    }

    @Test
    fun settlePicksNearestEndpointAtHalfThreshold() {
        assertEquals(0.0, collapseSettleTarget(0f).toDouble(), eps)
        assertEquals(0.0, collapseSettleTarget(0.49f).toDouble(), eps)
        // 0.5 is the threshold: at/above it the header settles collapsed.
        assertEquals(1.0, collapseSettleTarget(0.5f).toDouble(), eps)
        assertEquals(1.0, collapseSettleTarget(0.51f).toDouble(), eps)
        assertEquals(1.0, collapseSettleTarget(1f).toDouble(), eps)
        assertEquals(0.0, collapseSettleTarget(0.6f, threshold = 0.7f).toDouble(), eps)
        assertTrue(COLLAPSE_ANIMATION_DURATION_MS in 180..240)
    }
}
