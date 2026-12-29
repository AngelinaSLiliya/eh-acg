package com.ehgallery.app.ui.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderOfflineNoticeTest {
    @Test
    fun directOfflineEntryWithCompleteDownload() {
        assertEquals(
            "当前无网络，已直接进入离线阅读（共 10 页）",
            ReaderOfflineNotice.text(offlineDirect = true, totalPages = 10, downloadedCount = 10),
        )
    }

    @Test
    fun directOfflineEntryWithPartialDownloadExplainsMissingPages() {
        val text = ReaderOfflineNotice.text(offlineDirect = true, totalPages = 12, downloadedCount = 4)
        assertTrue(text.startsWith("当前无网络，已直接进入离线阅读（共 12 页）"))
        assertTrue(text.contains("已下载 4/12 页，缺页需联网后重试"))
    }

    @Test
    fun automaticFallbackAfterDetailFailure() {
        assertEquals(
            "无法连接站点，已进入离线阅读（使用本地下载）",
            ReaderOfflineNotice.text(offlineDirect = false, totalPages = 8, downloadedCount = 8),
        )
    }

    @Test
    fun automaticFallbackWithPartialDownloadAlsoExplainsMissingPages() {
        val text = ReaderOfflineNotice.text(offlineDirect = false, totalPages = 8, downloadedCount = 3)
        assertTrue(text.startsWith("无法连接站点，已进入离线阅读（使用本地下载）"))
        assertTrue(text.contains("已下载 3/8 页，缺页需联网后重试"))
    }

    @Test
    fun countsAreClampedAndZeroDownloadedIsReportedAsIncomplete() {
        assertEquals(
            "当前无网络，已直接进入离线阅读（共 6 页）",
            ReaderOfflineNotice.text(offlineDirect = true, totalPages = 6, downloadedCount = 99),
        )
        val text = ReaderOfflineNotice.text(offlineDirect = true, totalPages = 6, downloadedCount = 0)
        assertTrue(text.contains("已下载 0/6 页，缺页需联网后重试"))
        // Defensive: no pages at all never crashes or shows a division.
        assertEquals(
            "当前无网络，已直接进入离线阅读（共 0 页）",
            ReaderOfflineNotice.text(offlineDirect = true, totalPages = 0, downloadedCount = 0),
        )
    }
}
