package com.ehgallery.app.data.download

import com.ehgallery.app.core.toUserMessage
import com.ehgallery.app.data.model.GalleryDetail
import com.ehgallery.app.data.model.GalleryPage
import com.ehgallery.app.data.model.GalleryPageRef
import com.ehgallery.app.data.net.EhException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Downloads every page image of a gallery into [DownloadStore] in the
 * background. Images are stored as raw bytes (so GIF/WebP stay animated) and
 * written atomically; failures are isolated per page and the job can be
 * cancelled or resumed from the pages already on disk.
 *
 * Only the app's own download jobs touch the filesystem here; page HTML is
 * fetched sequentially with a small delay to stay polite to the site's
 * page-open rate limit.
 */
class DownloadManager(
    private val store: DownloadStore,
    private val scope: CoroutineScope,
    private val detailProvider: suspend (Long, String) -> GalleryDetail,
    private val pageProvider: suspend (Long, String, GalleryPageRef) -> GalleryPage,
    private val imageProvider: suspend (String) -> ByteArray,
    private val previewChunkProvider: suspend (Long, String, Int) -> List<GalleryPageRef>,
    private val retryDelayMs: Long = RETRY_DELAY_MS,
    private val pageIntervalMs: Long = PAGE_INTERVAL_MS,
) {
    private val _states = MutableStateFlow<Map<String, GalleryDownloadState>>(emptyMap())
    val states: StateFlow<Map<String, GalleryDownloadState>> = _states.asStateFlow()

    private val lock = Any()
    private val jobs = ConcurrentHashMap<String, Job>()
    private val generations = ConcurrentHashMap<String, Long>()

    init {
        val initial = HashMap<String, GalleryDownloadState>()
        for (meta in store.allMetas()) {
            val key = downloadKey(meta.gid, meta.token)
            initial[key] = stateFromMeta(meta)
        }
        _states.value = initial
    }

    private fun stateFromMeta(meta: DownloadMeta): GalleryDownloadState {
        val total = meta.totalPages.coerceAtLeast(meta.pageFiles.size)
        val count = meta.pageFiles.size
        return GalleryDownloadState(
            gid = meta.gid,
            token = meta.token,
            status = if (total > 0 && count >= total) DownloadStatus.COMPLETED else DownloadStatus.PARTIAL,
            title = meta.title,
            category = meta.category,
            totalPages = total,
            downloadedPages = count,
            bytes = store.dirSize(meta.gid, meta.token),
            thumbUrl = meta.thumbUrl,
            updatedAt = meta.updatedAt,
            imported = meta.imported,
            localCoverPath = if (meta.imported) {
                meta.pageFiles.keys.minOrNull()?.let { index -> store.localImagePath(meta.gid, meta.token, index) }
            } else {
                null
            },
        )
    }

    /** Publishes a freshly imported local-only gallery to the downloads StateFlow. */
    fun registerImported(meta: DownloadMeta) {
        if (!meta.imported) return
        val key = downloadKey(meta.gid, meta.token)
        _states.update { it + (key to stateFromMeta(meta)) }
    }

    fun state(gid: Long, token: String): GalleryDownloadState =
        _states.value[downloadKey(gid, token)] ?: store.meta(gid, token)?.let(::stateFromMeta)
            ?: GalleryDownloadState(
                gid = gid,
                token = token,
                category = store.meta(gid, token)?.category,
            )

    fun meta(gid: Long, token: String): DownloadMeta? = store.meta(gid, token)

    fun localImagePath(gid: Long, token: String, index: Int): String? =
        store.localImagePath(gid, token, index)

    /**
     * Starts (or resumes) downloading all pages. Pages already on disk are
     * skipped; previously failed pages are retried. No-op while already active.
     */
    fun start(gid: Long, token: String, title: String = "", totalPages: Int = 0) {
        val key = downloadKey(gid, token)
        // Imported local-only galleries have synthetic ids and must never hit the site.
        if (store.meta(gid, token)?.imported == true) return
        val generation: Long
        val job: Job
        synchronized(lock) {
            if (jobs[key]?.isActive == true) return
            generation = (generations[key] ?: 0L) + 1L
            generations[key] = generation
            val existingMeta = store.meta(gid, token)
            val existingCount = existingMeta?.pageFiles?.size ?: 0
            val knownTotal = maxOf(totalPages, existingMeta?.totalPages ?: 0, existingCount)
            val initial = GalleryDownloadState(
                gid = gid,
                token = token,
                status = DownloadStatus.DOWNLOADING,
                title = existingMeta?.title?.ifBlank { title } ?: title,
                category = existingMeta?.category,
                totalPages = knownTotal,
                downloadedPages = existingCount,
                failedPages = 0,
                bytes = store.dirSize(gid, token),
                error = null,
                // Keep the cover we already know about until the detail arrives.
                thumbUrl = existingMeta?.thumbUrl.orEmpty(),
                updatedAt = System.currentTimeMillis(),
            )
            _states.update { it + (key to initial) }
            job = scope.launch(start = CoroutineStart.LAZY) {
                runDownload(gid, token, generation, title, knownTotal)
            }
            jobs[key] = job
            job.invokeOnCompletion {
                synchronized(lock) {
                    if (jobs[key] === job) jobs.remove(key)
                }
            }
        }
        job.start()
    }

    /** Cancels the active job; pages already saved stay available offline. */
    fun cancel(gid: Long, token: String) {
        val key = downloadKey(gid, token)
        val job: Job?
        synchronized(lock) {
            job = jobs.remove(key)
        }
        if (job != null) {
            job.cancel()
            return
        }
        // No active job (e.g. state got stuck): normalize to partial/idle from disk.
        val meta = store.meta(gid, token)
        val count = meta?.pageFiles?.size ?: 0
        _states.update { map ->
            val current = map[key] ?: return@update map
            if (!current.isActive) return@update map
            map + (key to current.copy(
                status = if (count > 0) DownloadStatus.PARTIAL else DownloadStatus.IDLE,
                downloadedPages = count,
                bytes = store.dirSize(gid, token),
                category = meta?.category ?: current.category,
                updatedAt = System.currentTimeMillis(),
            ))
        }
    }

    /** Deletes the downloaded files and any running job for this gallery. */
    fun delete(gid: Long, token: String) {
        val key = downloadKey(gid, token)
        val job: Job?
        synchronized(lock) {
            generations[key] = (generations[key] ?: 0L) + 1L
            job = jobs.remove(key)
            store.delete(gid, token)
            _states.update { it - key }
        }
        job?.cancel()
    }

    fun deleteAll() {
        val running: List<Job>
        synchronized(lock) {
            generations.keys.forEach { generations[it] = (generations[it] ?: 0L) + 1L }
            running = jobs.values.toList()
            jobs.clear()
            store.deleteAll()
            _states.value = emptyMap()
        }
        running.forEach { it.cancel() }
    }

    private suspend fun runDownload(
        gid: Long,
        token: String,
        generation: Long,
        fallbackTitle: String,
        knownTotal: Int,
    ) {
        val key = downloadKey(gid, token)
        try {
            currentCoroutineContext().ensureActive()
            val detail = detailProvider(gid, token)
            val maxPreview = detail.previewPages.maxOfOrNull { it.index + 1 } ?: 0
            val total = maxOf(detail.pages, maxPreview, knownTotal)
            if (total <= 0) throw EhException.Validation("这个画廊没有可下载的页面。")
            val existing = store.meta(gid, token)
            var meta = (existing ?: DownloadMeta(gid = gid, token = token)).copy(
                title = detail.title.ifBlank { fallbackTitle },
                thumbUrl = detail.thumbUrl.ifBlank { existing?.thumbUrl.orEmpty() },
                category = detail.category ?: existing?.category,
                totalPages = total,
            )
            if (!commitMeta(key, generation, meta)) {
                currentCoroutineContext().ensureActive()
                return
            }
            val refs = detail.previewPages.associateBy { it.index }.toMutableMap()
            var bytes = store.dirSize(gid, token)
            updateState(key, generation) { current ->
                (current ?: GalleryDownloadState(gid, token)).copy(
                    status = DownloadStatus.DOWNLOADING,
                    title = meta.title,
                    category = meta.category,
                    totalPages = total,
                    downloadedPages = meta.pageFiles.size,
                    failedPages = 0,
                    bytes = bytes,
                    error = null,
                    thumbUrl = meta.thumbUrl,
                    updatedAt = System.currentTimeMillis(),
                )
            }

            var failed = 0
            var lastError: String? = null
            for (index in 0 until total) {
                currentCoroutineContext().ensureActive()
                if (store.localImagePath(gid, token, index) != null) continue
                try {
                    var attempt = 0
                    while (true) {
                        attempt++
                        try {
                            val ref = resolveRef(gid, token, index, refs)
                                ?: throw EhException.Parse("找不到第 ${index + 1} 页的地址。")
                            val page = pageProvider(gid, token, ref)
                            val data = imageProvider(page.imageUrl)
                            val fileName = store.writePage(
                                gid = gid,
                                token = token,
                                index = index,
                                bytes = data,
                                extension = imageExtension(data, page.imageUrl),
                            )
                            meta = meta.copy(pageFiles = meta.pageFiles + (index to fileName))
                            if (!commitMeta(key, generation, meta)) {
                                currentCoroutineContext().ensureActive()
                                return
                            }
                            // Incremental total for live progress (avoid walking all
                            // files for every page); the final state recomputes it.
                            bytes += data.size.toLong()
                            updateState(key, generation) { current ->
                                (current ?: GalleryDownloadState(gid, token)).copy(
                                    status = DownloadStatus.DOWNLOADING,
                                    title = meta.title,
                                    category = meta.category,
                                    totalPages = total,
                                    downloadedPages = meta.pageFiles.size,
                                    failedPages = failed,
                                    bytes = bytes,
                                    error = null,
                                    thumbUrl = meta.thumbUrl,
                                    updatedAt = System.currentTimeMillis(),
                                )
                            }
                            break
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            if (attempt >= PAGE_ATTEMPTS) throw e
                            delay(retryDelayMs)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    failed++
                    lastError = e.toUserMessage()
                    updateState(key, generation) { current ->
                        (current ?: GalleryDownloadState(gid, token)).copy(
                            status = DownloadStatus.DOWNLOADING,
                            title = meta.title,
                            category = meta.category,
                            totalPages = total,
                            downloadedPages = meta.pageFiles.size,
                            failedPages = failed,
                            bytes = bytes,
                            error = "第 ${index + 1} 页失败：$lastError",
                            thumbUrl = meta.thumbUrl,
                            updatedAt = System.currentTimeMillis(),
                        )
                    }
                }
                delay(pageIntervalMs)
            }

            val stored = store.meta(gid, token) ?: meta
            val done = stored.pageFiles.size
            val complete = done >= total
            updateState(key, generation) { current ->
                if (current == null) return@updateState null
                val error = when {
                    complete -> null
                    failed > 0 -> "有 $failed 页下载失败：${lastError ?: "未知错误"}"
                    else -> null
                }
                current.copy(
                    status = if (complete) DownloadStatus.COMPLETED else DownloadStatus.PARTIAL,
                    title = stored.title,
                    category = stored.category ?: current.category,
                    totalPages = total,
                    downloadedPages = done,
                    failedPages = failed,
                    bytes = store.dirSize(gid, token),
                    error = error,
                    thumbUrl = stored.thumbUrl.ifBlank { current.thumbUrl },
                    updatedAt = System.currentTimeMillis(),
                )
            }
        } catch (e: CancellationException) {
            finishInterrupted(key, gid, token, generation, fallbackTitle)
            throw e
        } catch (e: Throwable) {
            val message = e.toUserMessage()
            updateState(key, generation) { current ->
                val meta = store.meta(gid, token)
                if (meta == null) {
                    // The attempt failed before any metadata was written (for
                    // example the first detail request failed while offline,
                    // forbidden, rate-limited or timed out). Keep the entry in
                    // the list with the error instead of silently dropping it,
                    // so the UI can show the failure and offer retry/delete.
                    val done = current?.downloadedPages ?: 0
                    (current ?: GalleryDownloadState(gid, token)).copy(
                        status = if (done > 0) DownloadStatus.PARTIAL else DownloadStatus.IDLE,
                        title = current?.title?.ifBlank { fallbackTitle } ?: fallbackTitle,
                        category = current?.category,
                        totalPages = maxOf(knownTotal, current?.totalPages ?: 0),
                        downloadedPages = done,
                        bytes = current?.bytes ?: 0L,
                        error = message,
                        thumbUrl = current?.thumbUrl.orEmpty(),
                        updatedAt = System.currentTimeMillis(),
                    )
                } else {
                    val count = meta.pageFiles.size
                    val total = maxOf(meta.totalPages, knownTotal, count)
                    (current ?: GalleryDownloadState(gid, token)).copy(
                        status = if (total > 0 && count >= total) DownloadStatus.COMPLETED else DownloadStatus.PARTIAL,
                        title = meta.title.ifBlank { fallbackTitle },
                        category = meta.category ?: current?.category,
                        totalPages = total,
                        downloadedPages = count,
                        bytes = store.dirSize(gid, token),
                        error = message,
                        thumbUrl = meta.thumbUrl.ifBlank { current?.thumbUrl.orEmpty() },
                        updatedAt = System.currentTimeMillis(),
                    )
                }
            }
        }
    }

    /** Records what was downloaded before a cancellation/delete so state stays truthful. */
    private fun finishInterrupted(
        key: String,
        gid: Long,
        token: String,
        generation: Long,
        fallbackTitle: String,
    ) {
        updateState(key, generation) { current ->
            val meta = store.meta(gid, token)
            if (meta == null) return@updateState null
            val count = meta.pageFiles.size
            val total = maxOf(meta.totalPages, current?.totalPages ?: 0, count)
            (current ?: GalleryDownloadState(gid, token)).copy(
                status = when {
                    total > 0 && count >= total -> DownloadStatus.COMPLETED
                    count > 0 -> DownloadStatus.PARTIAL
                    else -> DownloadStatus.IDLE
                },
                title = meta.title.ifBlank { fallbackTitle },
                category = meta.category ?: current?.category,
                totalPages = total,
                downloadedPages = count,
                bytes = store.dirSize(gid, token),
                error = null,
                thumbUrl = meta.thumbUrl.ifBlank { current?.thumbUrl.orEmpty() },
                updatedAt = System.currentTimeMillis(),
            )
        }
    }

    private suspend fun resolveRef(
        gid: Long,
        token: String,
        index: Int,
        refs: MutableMap<Int, GalleryPageRef>,
    ): GalleryPageRef? {
        refs[index]?.let { return it }
        val firstChunk = index / PREVIEW_CHUNK_SIZE
        for (chunk in listOf(firstChunk, firstChunk - 1, firstChunk + 1)) {
            if (chunk < 0) continue
            val fetched = previewChunkProvider(gid, token, chunk)
            fetched.forEach { refs[it.index] = it }
            refs[index]?.let { return it }
        }
        return null
    }

    /**
     * Saves metadata (and records the page as present) only while this job is
     * still the current generation for the gallery. If the download was deleted
     * or superseded, the metadata write is skipped so a deleted gallery cannot
     * be resurrected on disk.
     */
    private fun commitMeta(key: String, generation: Long, meta: DownloadMeta): Boolean {
        synchronized(lock) {
            if (generations[key] != generation) return false
            store.saveMeta(meta)
            return true
        }
    }

    /**
     * Applies a state change only if this job's generation is still current.
     * Prevents a cancelled/deleted job from overwriting a newer download or
     * resurrecting a deleted gallery.
     */
    private inline fun updateState(
        key: String,
        generation: Long,
        transform: (GalleryDownloadState?) -> GalleryDownloadState?,
    ) {
        synchronized(lock) {
            if (generations[key] != generation) return
            _states.update { map ->
                val next = transform(map[key])
                if (next == null) map - key else map + (key to next)
            }
        }
    }

    private companion object {
        const val PREVIEW_CHUNK_SIZE = 20
        const val PAGE_ATTEMPTS = 2
        const val RETRY_DELAY_MS = 1_000L
        const val PAGE_INTERVAL_MS = 300L
    }
}
