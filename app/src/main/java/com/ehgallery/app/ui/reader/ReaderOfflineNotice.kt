package com.ehgallery.app.ui.reader

/**
 * Builds the one-time bottom notice shown when the reader starts in offline
 * mode. Pure so the wording can be unit-tested.
 */
internal object ReaderOfflineNotice {
    /** Shown when the user deliberately opened a local download without network. */
    const val DIRECT_PREFIX = "当前无网络，已直接进入离线阅读"

    /** Shown when the detail request failed and local pages were used instead. */
    const val FALLBACK_TEXT = "无法连接站点，已进入离线阅读（使用本地下载）"

    /**
     * @param offlineDirect true for history/download offline entry, false for the
     *   automatic fallback after a failed detail request.
     * @param totalPages total page count reported by the local metadata.
     * @param downloadedCount pages actually present on disk (0..totalPages).
     */
    fun text(offlineDirect: Boolean, totalPages: Int, downloadedCount: Int): String {
        val total = totalPages.coerceAtLeast(0)
        val downloaded = downloadedCount.coerceIn(0, total)
        val base = if (offlineDirect) {
            "$DIRECT_PREFIX（共 $total 页）"
        } else {
            FALLBACK_TEXT
        }
        // Only mention missing pages when the local download is incomplete.
        return if (downloaded < total) {
            "$base。已下载 $downloaded/$total 页，缺页需联网后重试"
        } else {
            base
        }
    }
}
