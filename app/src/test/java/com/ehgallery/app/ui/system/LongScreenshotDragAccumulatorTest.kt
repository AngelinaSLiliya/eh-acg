package com.ehgallery.app.ui.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM tests for the MIUI long-screenshot drag accumulator.
 *
 * 向上拖动应累计正滚动位移；累计值触顶后冻结，只有间隔足够长的下一次
 * DOWN 才会开启新会话并清零。
 */
class LongScreenshotDragAccumulatorTest {
    @Test
    fun upwardDragAccumulatesPositiveScroll() {
        val accumulator = LongScreenshotDragAccumulator()
        accumulator.onDown(1_000f, 0L)
        accumulator.onMove(900f, 16L)
        assertEquals(100, accumulator.scrollY)
    }

    @Test
    fun eachMoveAddsItsOwnDelta() {
        val accumulator = LongScreenshotDragAccumulator()
        accumulator.onDown(1_000f, 0L)
        accumulator.onMove(940f, 16L)
        assertEquals(60, accumulator.scrollY)
        accumulator.onMove(900f, 32L)
        assertEquals(100, accumulator.scrollY)
        accumulator.onMove(820f, 48L)
        assertEquals(180, accumulator.scrollY)
    }

    @Test
    fun moveWithoutDownIsIgnored() {
        val accumulator = LongScreenshotDragAccumulator()
        accumulator.onMove(100f, 0L)
        assertEquals(0, accumulator.scrollY)

        accumulator.onDown(500f, 16L)
        accumulator.onMove(400f, 32L)
        assertEquals(100, accumulator.scrollY)
    }

    @Test
    fun onEndResetsStartButKeepsTotal() {
        val accumulator = LongScreenshotDragAccumulator()
        accumulator.onDown(500f, 0L)
        accumulator.onMove(400f, 16L)
        accumulator.onEnd(32L)
        assertEquals(100, accumulator.scrollY)

        // UP/CANCEL 后没有新的 DOWN，后续 MOVE 不应再改变累计值。
        accumulator.onMove(0f, 48L)
        assertEquals(100, accumulator.scrollY)

        accumulator.onDown(300f, 64L)
        accumulator.onMove(250f, 80L)
        assertEquals(150, accumulator.scrollY)
    }

    @Test
    fun downwardDragIsClampedAtZero() {
        val accumulator = LongScreenshotDragAccumulator()
        accumulator.onDown(100f, 0L)
        accumulator.onMove(160f, 16L)
        accumulator.onMove(200f, 32L)
        assertEquals(0, accumulator.scrollY)
    }

    @Test
    fun fractionalMovesAccumulateWithoutLosingSubPixelDeltas() {
        val accumulator = LongScreenshotDragAccumulator()
        accumulator.onDown(500f, 0L)
        repeat(100) { accumulator.onMove(500f - 0.5f * (it + 1), 16L * (it + 1)) }
        assertEquals(50, accumulator.scrollY)
    }

    @Test
    fun resetClearsAccumulatedOffsetForTheNextCapture() {
        val accumulator = LongScreenshotDragAccumulator()
        accumulator.onDown(1000f, 0L)
        accumulator.onMove(400f, 16L)
        assertEquals(600, accumulator.scrollY)
        accumulator.onEnd(32L)
        accumulator.reset()
        assertEquals(0, accumulator.scrollY)
        accumulator.onMove(300f, 48L) // orphan MOVE after reset is ignored
        assertEquals(0, accumulator.scrollY)
    }

    @Test
    fun atEndReflectsTheSafetyCap() {
        val accumulator = LongScreenshotDragAccumulator(maxScrollPx = 100)
        assertFalse(accumulator.isAtEnd)
        accumulator.onDown(500f, 0L)
        accumulator.onMove(400f, 16L)
        assertTrue(accumulator.isAtEnd)
    }

    @Test
    fun scrollIsCappedAtMax() {
        val accumulator = LongScreenshotDragAccumulator(maxScrollPx = 100)
        accumulator.onDown(500f, 0L)
        accumulator.onMove(350f, 16L)
        assertEquals(100, accumulator.scrollY)

        // 已经触顶，后续向上拖动不再增加位移。
        accumulator.onMove(300f, 32L)
        assertEquals(100, accumulator.scrollY)
        accumulator.onMove(250f, 48L)
        assertEquals(100, accumulator.scrollY)
    }

    @Test
    fun cappedSessionResetsAfterGap() {
        val accumulator = LongScreenshotDragAccumulator(maxScrollPx = 100)
        accumulator.onDown(500f, 0L)
        accumulator.onMove(350f, 16L)
        accumulator.onEnd(32L)
        assertEquals(100, accumulator.scrollY)

        val newSessionAt = 32L + LongScreenshotDragAccumulator.SESSION_GAP_MS + 1L
        accumulator.onDown(500f, newSessionAt)
        assertEquals(0, accumulator.scrollY)

        accumulator.onMove(450f, newSessionAt + 16L)
        assertEquals(50, accumulator.scrollY)
    }

    @Test
    fun continuousStepsInSameSessionDoNotReset() {
        val accumulator = LongScreenshotDragAccumulator(maxScrollPx = 100)
        accumulator.onDown(500f, 0L)
        accumulator.onMove(450f, 600L)
        accumulator.onMove(400f, 1_200L)
        // 每次事件间隔都小于 1500ms，即使总时长超过 1500ms 也不清零。
        accumulator.onMove(350f, 1_800L)
        assertEquals(100, accumulator.scrollY)
        accumulator.onMove(300f, 2_400L)
        assertEquals(100, accumulator.scrollY)

        // 触顶后短时间内再次按下仍属同一会话，不重置累计值。
        accumulator.onEnd(2_416L)
        accumulator.onDown(500f, 2_500L)
        assertEquals(100, accumulator.scrollY)
    }
}
