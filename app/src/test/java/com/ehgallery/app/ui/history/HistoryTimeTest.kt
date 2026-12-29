package com.ehgallery.app.ui.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryTimeTest {
    private val now = 1_800_000_000_000L

    @Test
    fun formatsRecentHistoryTimes() {
        assertEquals("刚刚", formatHistoryTime(now - 10_000L, now))
        assertEquals("5 分钟前", formatHistoryTime(now - 5 * 60_000L, now))
        assertEquals("3 小时前", formatHistoryTime(now - 3 * 3_600_000L, now))
        assertEquals("2 天前", formatHistoryTime(now - 2 * 86_400_000L, now))
    }

    @Test
    fun formatsOlderHistoryAsDate() {
        val text = formatHistoryTime(now - 45L * 86_400_000L, now)
        assertTrue("expected yyyy-MM-dd, got $text", Regex("""\d{4}-\d{2}-\d{2}""").matches(text))
    }
}

