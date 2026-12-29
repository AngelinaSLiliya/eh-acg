package com.ehgallery.app.ui.history

import androidx.lifecycle.ViewModel
import com.ehgallery.app.data.EhRepository
import com.ehgallery.app.data.download.GalleryDownloadState
import com.ehgallery.app.data.local.AppPreferences
import com.ehgallery.app.data.model.ReadingHistoryEntry
import kotlinx.coroutines.flow.StateFlow
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * State holder for the "history & downloads" page.
 *
 * Search history moved inline to the search screen in 1.1, so it is no longer
 * exposed here. Reading history stays in [AppPreferences]; offline downloads
 * are owned by the repository's download manager and mirrored as a state flow.
 */
class HistoryViewModel(
    private val repository: EhRepository,
    @Suppress("UNUSED_PARAMETER") prefs: AppPreferences,
) : ViewModel() {
    /** Reading progress list (newest first), kept in AppPreferences by the repository. */
    val readingHistory: StateFlow<List<ReadingHistoryEntry>> = repository.readingHistory

    /** Offline download states keyed by "$gid/$token", including active jobs. */
    val downloads: StateFlow<Map<String, GalleryDownloadState>> = repository.downloads

    fun removeReading(gid: Long, token: String) {
        repository.removeReadingHistory(gid, token)
    }

    fun clearReading() {
        repository.clearReadingHistory()
    }

    /**
     * True when at least one page image of the gallery is stored on disk, so
     * the reader can open it without a network connection.
     */
    fun hasOfflineDownload(gid: Long, token: String): Boolean =
        repository.downloadMeta(gid, token)?.pageFiles?.isNotEmpty() == true

    /** Resumes an unfinished/failed download; pages already on disk are reused. */
    fun resumeDownload(state: GalleryDownloadState) {
        repository.startDownload(state.gid, state.token, state.title, state.totalPages)
    }

    /** Stops the active job; pages already saved stay available offline. */
    fun cancelDownload(gid: Long, token: String) {
        repository.cancelDownload(gid, token)
    }

    /** Removes the local files and metadata of one gallery (site favorites/history untouched). */
    fun deleteDownload(gid: Long, token: String) {
        repository.deleteDownload(gid, token)
    }
}

private val HISTORY_DATE_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")

/**
 * "刚刚 / N 分钟前 / N 小时前 / N 天前 / yyyy-MM-dd" for millisecond epoch
 * timestamps. Uses java.time (minSdk 26), no extra library.
 */
fun formatHistoryTime(timestampMs: Long, nowMs: Long = System.currentTimeMillis()): String {
    val diff = nowMs - timestampMs
    return when {
        diff < 60_000L -> "刚刚"
        diff < 3_600_000L -> "${diff / 60_000L} 分钟前"
        diff < 86_400_000L -> "${diff / 3_600_000L} 小时前"
        diff < 30L * 86_400_000L -> "${diff / 86_400_000L} 天前"
        else -> Instant.ofEpochMilli(timestampMs)
            .atZone(ZoneId.systemDefault())
            .format(HISTORY_DATE_FORMATTER)
    }
}
