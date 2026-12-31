package com.ehgallery.app.ui.history

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ehgallery.app.data.EhRepository
import com.ehgallery.app.data.download.GalleryDownloadState
import com.ehgallery.app.data.download.ImportProgress
import com.ehgallery.app.data.download.ImportSummary
import com.ehgallery.app.data.local.AppPreferences
import com.ehgallery.app.data.model.ReadingHistoryEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * In-page local search state for one of the two history tabs.
 *
 * The keyword lives in [HistoryViewModel] so it survives switching between the
 * reading and downloads tabs as well as switching bottom tabs; each tab keeps
 * an independent query. Only title + gallery category are matched locally, so
 * there is no network request and no state to clear on dispose.
 */
data class HistorySearchState(
    val active: Boolean = false,
    val query: String = "",
)

/** State for the SAF local-download import flow shown on the downloads segment. */
data class ImportUiState(
    val active: Boolean = false,
    val progress: ImportProgress = ImportProgress(),
    val summary: ImportSummary? = null,
)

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

    private val _readingSearch = MutableStateFlow(HistorySearchState())

    /** Search state of the reading-history tab (independent from downloads). */
    val readingSearch: StateFlow<HistorySearchState> = _readingSearch.asStateFlow()

    private val _downloadSearch = MutableStateFlow(HistorySearchState())

    /** Search state of the downloads tab (independent from reading history). */
    val downloadSearch: StateFlow<HistorySearchState> = _downloadSearch.asStateFlow()

    private val _importState = MutableStateFlow(ImportUiState())

    /** Active progress / final summary of a local-download import. */
    val importState: StateFlow<ImportUiState> = _importState.asStateFlow()

    private var importJob: Job? = null

    fun openReadingSearch() {
        _readingSearch.update { it.copy(active = true) }
    }

    /** Closing the search clears its keyword so the unfiltered list returns. */
    fun closeReadingSearch() {
        _readingSearch.value = HistorySearchState()
    }

    fun onReadingQueryChange(query: String) {
        _readingSearch.update { it.copy(query = query) }
    }

    /** Clears the keyword but keeps the search field open. */
    fun clearReadingQuery() {
        _readingSearch.update { it.copy(query = "") }
    }

    fun openDownloadSearch() {
        _downloadSearch.update { it.copy(active = true) }
    }

    /** Closing the search clears its keyword so the unfiltered list returns. */
    fun closeDownloadSearch() {
        _downloadSearch.value = HistorySearchState()
    }

    fun onDownloadQueryChange(query: String) {
        _downloadSearch.update { it.copy(query = query) }
    }

    /** Clears the keyword but keeps the search field open. */
    fun clearDownloadQuery() {
        _downloadSearch.update { it.copy(query = "") }
    }

    fun importFolder(treeUri: Uri) {
        startImport { onProgress -> repository.importLocalFolder(treeUri, onProgress) }
    }

    fun importImages(uris: List<Uri>) {
        if (uris.isEmpty()) return
        startImport { onProgress -> repository.importLocalImages(uris, onProgress) }
    }

    fun importArchives(uris: List<Uri>) {
        if (uris.isEmpty()) return
        startImport { onProgress -> repository.importLocalArchives(uris, onProgress) }
    }

    fun cancelImport() {
        importJob?.cancel()
    }

    fun clearImportSummary() {
        _importState.update { it.copy(summary = null) }
    }

    private fun startImport(block: suspend ((ImportProgress) -> Unit) -> ImportSummary) {
        if (_importState.value.active) return
        _importState.value = ImportUiState(
            active = true,
            progress = ImportProgress(currentTitle = "准备导入…"),
        )
        importJob = viewModelScope.launch {
            try {
                val summary = block { progress ->
                    _importState.update { it.copy(progress = progress) }
                }
                _importState.value = ImportUiState(
                    active = false,
                    progress = _importState.value.progress,
                    summary = summary,
                )
            } catch (e: CancellationException) {
                val p = _importState.value.progress
                _importState.value = ImportUiState(
                    active = false,
                    progress = p,
                    summary = ImportSummary(
                        imported = p.imported,
                        skipped = p.skipped,
                        failed = p.failed,
                        cancelled = true,
                    ),
                )
                throw e
            } catch (e: Throwable) {
                _importState.value = ImportUiState(
                    active = false,
                    progress = _importState.value.progress,
                    summary = ImportSummary(error = e.message?.takeIf { it.isNotBlank() } ?: "未知错误"),
                )
            } finally {
                importJob = null
            }
        }
    }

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
