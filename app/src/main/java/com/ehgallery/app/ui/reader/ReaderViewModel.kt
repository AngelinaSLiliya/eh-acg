package com.ehgallery.app.ui.reader

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ehgallery.app.core.toUserMessage
import com.ehgallery.app.data.EhRepository
import com.ehgallery.app.data.download.DownloadMeta
import com.ehgallery.app.data.local.AppPreferences
import com.ehgallery.app.data.model.FavoriteState
import com.ehgallery.app.data.model.GalleryCategory
import com.ehgallery.app.data.model.GalleryPage
import com.ehgallery.app.data.model.GalleryPageRef
import com.ehgallery.app.data.model.ReadingHistoryEntry
import com.ehgallery.app.data.model.ReaderSettings
import com.ehgallery.app.data.net.EhApi
import com.ehgallery.app.data.net.EhException
import com.ehgallery.app.ui.gallery.FavoriteSheetUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

sealed interface PageUiState {
    data object Loading : PageUiState
    /**
     * [localPath] is set when the page image is available from the offline
     * download store; the reader then decodes the local file instead of
     * fetching the network URL again.
     */
    data class Ready(val page: GalleryPage, val localPath: String? = null) : PageUiState
    data class Error(val message: String) : PageUiState
}

data class ReaderUiState(
    val title: String = "",
    val thumbUrl: String = "",
    val category: GalleryCategory? = null,
    val totalPages: Int = 0,
    val currentPage: Int = 0,
    val pageRefs: Map<Int, GalleryPageRef> = emptyMap(),
    val pages: Map<Int, PageUiState> = emptyMap(),
    val loading: Boolean = true,
    val error: String? = null,
    /** Favorite state of this gallery (from the detail page / favorite editor). */
    val favorite: FavoriteState? = null,
    /** Bottom sheet state for favoriting directly from the reader top bar. */
    val sheet: FavoriteSheetUiState = FavoriteSheetUiState(),
    /** True when the gallery detail could not be fetched and local downloads are shown. */
    val offline: Boolean = false,
    /**
     * True when the reader was entered through the offline route (history /
     * downloads while offline). No network detail request is made in that case.
     */
    val offlineDirect: Boolean = false,
    /** True for a local-only import; suppress the “no network” explanation. */
    val localOnly: Boolean = false,
    /**
     * Number of pages that were actually available from the local download
     * store when an offline reading session was created. Lets the route explain
     * partial downloads ("已下载 X/N 页，缺页需联网后重试").
     */
    val downloadedCount: Int = 0,
    /**
     * Monotonic id of the latest *programmatic* page jump (slider, previous/next
     * buttons, tap zones). 0 means no jump has been requested yet. The pager /
     * vertical list scrolls only in response to a new [jumpId], so a plain
     * [currentPage] update coming from the user's own scroll can never pull the
     * view back. See [ReaderViewModel.jumpToPage] vs. [ReaderViewModel.setCurrentPage].
     */
    val jumpId: Long = 0L,
    /** Target page of the jump identified by [jumpId] (zero-based). */
    val jumpPage: Int = 0,
) {
    val favorited: Boolean get() = favorite?.favorited == true
}

sealed interface ReaderEvent {
    /** Lightweight message shown as a snackbar. */
    data class Message(val text: String) : ReaderEvent

    /** Login expired: show the message, then open the login screen. */
    data class MessageAndOpenLogin(val text: String) : ReaderEvent
}

/**
 * Reader state. Page tokens are fetched lazily in 20-page chunks (the preview
 * chunks of the gallery detail page); page HTML is then resolved to a signed
 * image URL. The current page and up to `preloadCount` following pages (plus
 * the previous page) are warmed (page data then image) so paging forward shows
 * cached images instead of a black placeholder. Downloaded pages are served
 * from the local download store and never hit the network.
 *
 * Also owns the favorite bottom-sheet state so the reader can favorite/unfavorite
 * without leaving the reader; the gallery detail screen gets the updated state
 * from the repository cache when returning.
 */
class ReaderViewModel(
    private val repository: EhRepository,
    private val prefs: AppPreferences,
    private val gid: Long,
    private val token: String,
    private val initialStartPage: Int,
    private val offlineDirect: Boolean = false,
) : ViewModel() {

    private val _state = MutableStateFlow(ReaderUiState())
    val state: StateFlow<ReaderUiState> = _state.asStateFlow()

    private val _events = Channel<ReaderEvent>(Channel.BUFFERED)
    val events: Flow<ReaderEvent> = _events.receiveAsFlow()

    private val refMutex = Mutex()
    private val pageJobs = HashMap<Int, Job>()
    private val pageTokens = HashMap<Int, Long>()
    private var detailJob: Job? = null
    private var prefetchJob: Job? = null
    private var prefetchAheadJob: Job? = null
    private var thumbRefsJob: Job? = null
    private var thumbRefsGeneration: Int = 0
    private var sheetJob: Job? = null
    private var favoriteRefreshJob: Job? = null
    private var lastSeenLoggedIn: Boolean = repository.auth.value.isLoggedIn
    /** Set when refreshing the favorite after a login change failed; retried lazily. */
    private var favoriteStale: Boolean = false

    init {
        loadDetail()
        // Changing the preload count in Settings while a reader is alive should
        // re-warm the pages ahead (and stop/hold off when set to 0).
        viewModelScope.launch {
            prefs.readerSettings
                .map { ReaderSettings.clampPreloadCount(it.preloadCount) }
                .distinctUntilChanged()
                .drop(1)
                .collect {
                    val current = _state.value
                    if (!current.loading && current.error == null && current.totalPages > 0) {
                        schedulePrefetch(current.currentPage)
                    }
                }
        }
    }

    /**
     * Refresh only the favorite state when the login state changes (e.g. the
     * user tapped the heart while logged out, logged in via WebView and came
     * back). Page position, loaded pages and zoom are not touched.
     */
    fun onAuthChanged(loggedIn: Boolean) {
        if (_state.value.localOnly) return
        if (loggedIn == lastSeenLoggedIn) return
        lastSeenLoggedIn = loggedIn
        refreshFavoriteState()
    }

    /**
     * Re-reads the favorite state after a login change. A failure is remembered
     * ([favoriteStale]) so opening the favorite sheet retries instead of keeping
     * a stale "not favorited" state for the rest of the reader session.
     */
    private fun refreshFavoriteState() {
        if (_state.value.localOnly) return
        favoriteRefreshJob?.cancel()
        favoriteRefreshJob = viewModelScope.launch {
            val revBefore = repository.favoritesRevision.value
            try {
                val detail = repository.getGalleryDetail(gid, token, force = true)
                val favorite = if (repository.favoritesRevision.value == revBefore) {
                    detail.favorite
                } else {
                    repository.cachedGalleryDetail(gid, token)?.favorite ?: detail.favorite
                }
                favoriteStale = false
                _state.update { it.copy(favorite = favorite) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                favoriteStale = true
            }
        }
    }

    fun retryInitial() {
        if (_state.value.localOnly) return
        if (_state.value.loading) return
        loadDetail()
    }

    private fun loadDetail() {
        detailJob?.cancel()
        prefetchJob?.cancel()
        prefetchAheadJob?.cancel()
        thumbRefsJob?.cancel()
        thumbRefsJob = null
        thumbRefsGeneration++
        sheetJob?.cancel()
        favoriteRefreshJob?.cancel()
        pageJobs.values.forEach { it.cancel() }
        pageJobs.clear()
        pageTokens.clear()
        _state.value = ReaderUiState(loading = true)
        detailJob = viewModelScope.launch {
            // Offline direct entry (history / downloads while offline): never
            // wait for the network detail request. Show the local download
            // immediately; only fall back to a normal load when nothing is
            // stored locally.
            if (offlineDirect) {
                val meta = repository.downloadMeta(gid, token)
                if (meta != null && meta.pageFiles.isNotEmpty()) {
                    loadOfflineDownload(meta, direct = true)
                    return@launch
                }
            }
            try {
                val detail = repository.getGalleryDetail(gid, token)
                // The detail request can succeed from the 10-minute in-memory
                // cache while the device is offline. Cached metadata must not
                // skip offline reading: when local pages exist and the network
                // is down, show the download (with the automatic offline
                // notice) and resolve the start page against the local pages
                // instead of requesting missing pages from the network.
                val cachedLocalMeta = repository.downloadMeta(gid, token)
                if (cachedLocalMeta != null &&
                    cachedLocalMeta.pageFiles.isNotEmpty() &&
                    !repository.isNetworkOnline()
                ) {
                    loadOfflineDownload(cachedLocalMeta, direct = false)
                    return@launch
                }
                val maxPreview = detail.previewPages.maxOfOrNull { it.index + 1 } ?: 0
                val total = maxOf(detail.pages, maxPreview)
                if (total <= 0) {
                    _state.update {
                        it.copy(loading = false, error = "这个画廊没有可阅读的页面。")
                    }
                    return@launch
                }
                val history = prefs.readingHistory.value.firstOrNull { it.gid == gid && it.token == token }
                val start = ReaderStartPage.resolve(initialStartPage, history?.page, total)
                val refs = detail.previewPages.associateBy { it.index }
                _state.value = ReaderUiState(
                    title = detail.title,
                    thumbUrl = detail.thumbUrl,
                    category = detail.category,
                    totalPages = total,
                    currentPage = start,
                    pageRefs = refs,
                    loading = false,
                    error = null,
                    favorite = detail.favorite,
                )
                applyLocalDownloadedPages()
                recordReading(start)
                ensurePageLoaded(start)
                // First screen: start warming the neighbours a little sooner than
                // the 220ms fling debounce, still anchored at the restored page.
                schedulePrefetch(start, PREFETCH_FIRST_DELAY_MS)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                val localMeta = repository.downloadMeta(gid, token)
                if (localMeta != null && localMeta.pageFiles.isNotEmpty()) {
                    // The detail request failed (e.g. offline): fall back to the
                    // pages saved in the local download store.
                    loadOfflineDownload(localMeta, direct = offlineDirect)
                } else {
                    _state.update {
                        it.copy(loading = false, error = e.toUserMessage())
                    }
                }
            }
        }
    }

    /** Marks every downloaded page as Ready from its local file. */
    private fun applyLocalDownloadedPages(meta: DownloadMeta? = repository.downloadMeta(gid, token)) {
        if (meta == null) return
        val localPages = buildMap<Int, PageUiState> {
            for (index in meta.pageFiles.keys) {
                val path = repository.localPagePath(gid, token, index) ?: continue
                put(
                    index,
                    PageUiState.Ready(
                        page = GalleryPage(index = index, imageUrl = ""),
                        localPath = path,
                    ),
                )
            }
        }
        if (localPages.isEmpty()) return
        _state.update { current ->
            current.copy(pages = localPages + current.pages.filterKeys { it !in localPages })
        }
    }

    /**
     * Offline fallback: render the downloaded pages when the gallery detail
     * cannot be fetched. Missing pages stay loadable on demand (if the network
     * comes back); fully downloaded galleries read end-to-end from disk.
     */
    private fun loadOfflineDownload(meta: DownloadMeta, direct: Boolean = offlineDirect) {
        val total = maxOf(meta.totalPages, (meta.pageFiles.keys.maxOrNull() ?: 0) + 1)
        if (total <= 0 || meta.pageFiles.isEmpty()) {
            _state.update { it.copy(loading = false, error = "这个画廊没有可阅读的页面。") }
            return
        }
        val history = prefs.readingHistory.value.firstOrNull { it.gid == gid && it.token == token }
        val downloaded = localPageIndexes(meta)
        // page >= 0 is an explicit page; -1 restores the local history page;
        // when that page is not on disk, fall back to the first downloaded page.
        val start = ReaderStartPage.resolveOffline(initialStartPage, history?.page, downloaded, total)
        _state.value = ReaderUiState(
            title = meta.title.ifBlank { "本地下载" },
            thumbUrl = meta.thumbUrl,
            category = meta.category,
            totalPages = total,
            currentPage = start,
            loading = false,
            error = null,
            offline = true,
            offlineDirect = direct,
            localOnly = meta.imported,
            downloadedCount = downloaded.size,
        )
        applyLocalDownloadedPages(meta)
        // Only persist the start page when it is the page that was requested
        // (explicit page, or the saved history page for -1). A fallback to the
        // first downloaded page because the requested page is not on disk must
        // NOT overwrite the real saved progress; a later real page turn writes
        // history through setCurrentPage/jumpToPage.
        if (ReaderStartPage.shouldRecordOfflineStart(initialStartPage, history?.page, downloaded, total)) {
            recordReading(start)
        }
        // Downloaded pages are Ready already; only a missing current page would
        // attempt the network here. Avoid prefetching in offline fallback.
        ensurePageLoaded(start)
    }

    /** Zero-based indexes whose image file is actually present on disk. */
    private fun localPageIndexes(meta: DownloadMeta? = repository.downloadMeta(gid, token)): Set<Int> {
        if (meta == null) return emptySet()
        return buildSet {
            for (index in meta.pageFiles.keys) {
                if (repository.localPagePath(gid, token, index) != null) add(index)
            }
        }
    }

    /**
     * Called by the pager / vertical list when the user's own scrolling changes
     * the visible page. It never asks the UI to scroll somewhere, so a scroll
     * callback can never fight the gesture that produced it. Safe to call with
     * the current page.
     */
    fun setCurrentPage(index: Int) {
        val current = _state.value
        if (current.loading || current.error != null || current.totalPages <= 0) return
        val safe = index.coerceIn(0, current.totalPages - 1)
        if (safe == current.currentPage) {
            // A retry of an errored current page is handled explicitly by retryPage().
            return
        }
        _state.update { it.copy(currentPage = safe) }
        recordReading(safe)
        ensurePageLoaded(safe)
        schedulePrefetch(safe)
    }

    /**
     * Programmatic jump requested from outside the scroll gesture: the page
     * slider, the previous/next buttons or the tap zones. Updates the current
     * page like [setCurrentPage] and additionally emits a one-shot jump request
     * ([ReaderUiState.jumpId] / [ReaderUiState.jumpPage]) so the pager or
     * vertical list scrolls to the requested page exactly once.
     */
    fun jumpToPage(index: Int) {
        val current = _state.value
        if (current.loading || current.error != null || current.totalPages <= 0) return
        val safe = index.coerceIn(0, current.totalPages - 1)
        if (safe == current.currentPage) return
        _state.update {
            it.copy(
                currentPage = safe,
                jumpId = it.jumpId + 1L,
                jumpPage = safe,
            )
        }
        recordReading(safe)
        ensurePageLoaded(safe)
        schedulePrefetch(safe)
    }

    fun retryPage(index: Int) {
        ensurePageLoaded(index, force = true)
    }

    // ---------------------------------------------------------------------
    // Prefetch: current page + configured preload window
    // ---------------------------------------------------------------------

    private fun prefetchAround(index: Int) {
        val total = _state.value.totalPages
        prefetchAheadJob?.cancel()
        val preload = preloadCount()
        if (preload <= 0) return
        // Immediate next pages (1..2, capped by the setting): page data + image,
        // enqueued as soon as each page resolves.
        for (offset in 1..minOf(2, preload)) {
            val target = index + offset
            if (target in 0 until total) ensurePageLoaded(target)
        }
        // One previous page keeps going back smooth.
        if (index - 1 in 0 until total) ensurePageLoaded(index - 1)
        // Warm the remaining pages up to the configured preload count in small
        // batches, so page HTML requests stay modest for the site's page-open
        // rate limit; each resolved image is prefetched concurrently by Coil.
        if (preload > 2) {
            prefetchAheadJob = viewModelScope.launch {
                // Let the immediate neighbour requests settle first, then warm the
                // remaining pages in small batches (2 page-HTML requests at a time).
                // Images are enqueued to Coil as soon as each page resolves, so
                // several image downloads run concurrently while page requests stay
                // modest for the site's page-open rate limit.
                delay(PREFETCH_AHEAD_INITIAL_DELAY_MS)
                var offset = 3
                while (offset <= preload) {
                    if (_state.value.currentPage != index) break
                    val limit = minOf(preloadCount(), preload)
                    if (offset > limit) break
                    val batch = ArrayList<Job>(PREFETCH_AHEAD_BATCH)
                    for (o in offset until minOf(offset + PREFETCH_AHEAD_BATCH, limit + 1)) {
                        val target = index + o
                        if (target !in 0 until total) break
                        val existing = _state.value.pages[target]
                        if (existing is PageUiState.Ready) {
                            // Already resolved: its image was prefetched when the page
                            // loaded (and Coil now caches images on disk regardless of
                            // response headers), so don't re-enqueue it on every page
                            // change — that caused redundant decodes and cache churn.
                            continue
                        } else {
                            ensurePageLoaded(target)?.let { batch += it }
                        }
                    }
                    batch.forEach { it.join() }
                    offset += PREFETCH_AHEAD_BATCH
                    delay(PREFETCH_AHEAD_SPACING_MS)
                }
            }
        }
    }

    /**
     * Debounced prefetch. The current page is requested immediately; neighbors
     * and the following `preloadCount` pages are requested only after the user settles on a page,
     * so a fast fling through a long gallery doesn't flood the site or image hosts.
     */
    private fun schedulePrefetch(index: Int, delayMs: Long = PREFETCH_DELAY_MS) {
        prefetchJob?.cancel()
        prefetchAheadJob?.cancel()
        prefetchJob = viewModelScope.launch {
            if (delayMs > 0L) delay(delayMs)
            prefetchAround(index)
        }
    }

    private fun preloadCount(): Int =
        ReaderSettings.clampPreloadCount(prefs.readerSettings.value.preloadCount)

    private fun ensurePageLoaded(index: Int, force: Boolean = false): Job? {
        val total = _state.value.totalPages
        if (index !in 0 until total) return null
        val existing = _state.value.pages[index]
        // Downloaded pages are read from the local file: no page HTML, no image
        // download, no prefetch. (A forced retry on a broken local image skips
        // this and fetches the page from the network instead.)
        val localOnly = _state.value.localOnly
        if (!force || localOnly) {
            val localPath = repository.localPagePath(gid, token, index)
            if (localPath != null) {
                if (existing !is PageUiState.Ready || existing.localPath != localPath) {
                    _state.update { s ->
                        s.copy(
                            pages = s.pages + (index to PageUiState.Ready(
                                page = GalleryPage(index = index, imageUrl = ""),
                                localPath = localPath,
                            )),
                        )
                    }
                }
                return null
            }
        }
        // A local import has no network fallback: never turn a missing/corrupt
        // local page into a request with the synthetic negative gid.
        if (localOnly) {
            if (existing !is PageUiState.Error) {
                _state.update { s ->
                    s.copy(
                        pages = s.pages + (index to PageUiState.Error("本地导入的文件缺失，无法重新加载")),
                    )
                }
            }
            return null
        }
        if (force) {
            pageJobs.remove(index)?.cancel()
        } else {
            when (existing) {
                is PageUiState.Ready, is PageUiState.Error -> return null
                is PageUiState.Loading -> if (pageJobs[index]?.isActive == true) return pageJobs[index]
                null -> Unit
            }
            if (pageJobs[index]?.isActive == true) return pageJobs[index]
        }

        val loadToken = (pageTokens[index] ?: 0L) + 1L
        pageTokens[index] = loadToken
        _state.update { it.copy(pages = it.pages + (index to PageUiState.Loading)) }

        val job = viewModelScope.launch {
            try {
                val ref = ensurePageRef(index)
                val page = repository.getGalleryPage(gid, token, ref)
                if (pageTokens[index] != loadToken) return@launch
                // A forced retry (e.g. a broken local file) keeps the fresh
                // network image instead of falling back to the same local file.
                val downloadedPath = if (force) null else repository.localPagePath(gid, token, index)
                _state.update { s ->
                    s.copy(pages = s.pages + (index to PageUiState.Ready(page, downloadedPath)))
                }
                // Prefetch the bitmap only for pages inside the configured window
                // (and not already available locally).
                if (downloadedPath == null &&
                    ReaderPrefetch.shouldPrefetchImage(index, _state.value.currentPage, preloadCount())
                ) {
                    repository.prefetchImage(page.imageUrl)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (pageTokens[index] == loadToken) {
                    _state.update { s ->
                        s.copy(pages = s.pages + (index to PageUiState.Error(e.toUserMessage())))
                    }
                }
            } finally {
                if (pageTokens[index] == loadToken) {
                    pageJobs.remove(index)
                }
            }
        }
        pageJobs[index] = job
        return job
    }

    private suspend fun ensurePageRef(index: Int): GalleryPageRef = refMutex.withLock {
        _state.value.pageRefs[index]?.let { return@withLock it }
        val firstChunk = index / PREVIEW_CHUNK_SIZE
        for (chunk in listOf(firstChunk, firstChunk - 1, firstChunk + 1)) {
            if (chunk < 0) continue
            val fetched = repository.getGalleryPreviewChunk(gid, token, chunk)
            if (fetched.isNotEmpty()) {
                // Merge into the latest state (never overwrite refs added by
                // the thumbnail loader concurrently).
                _state.update { current ->
                    current.copy(pageRefs = current.pageRefs + fetched.associateBy { it.index })
                }
            }
            _state.value.pageRefs[index]?.let { return@withLock it }
        }
        throw EhException.Parse("找不到第 ${index + 1} 页的地址，请重试。")
    }

    /**
     * 1.2.2 thumbnail browser: fetch remaining 20-page preview chunks so the
     * grid has site-provided preview URLs for all pages. Best-effort: a failed
     * chunk does not abort later chunks and missing pages show placeholders;
     * pages already available locally (downloaded) are skipped entirely, so a
     * complete download makes no preview requests. No full page images are
     * downloaded here.
     *
     * @param localPages indexes whose local file is already available.
     */
    fun loadAllThumbRefs(localPages: Set<Int> = emptySet()) {
        if (_state.value.totalPages <= 0 || _state.value.offline) return
        if (thumbRefsJob?.isActive == true) return
        val generation = ++thumbRefsGeneration
        thumbRefsJob = viewModelScope.launch {
            try {
                val total = _state.value.totalPages
                val chunkCount = (total + PREVIEW_CHUNK_SIZE - 1) / PREVIEW_CHUNK_SIZE
                val currentChunk = (_state.value.currentPage / PREVIEW_CHUNK_SIZE)
                    .coerceIn(0, (chunkCount - 1).coerceAtLeast(0))
                // Current page's chunk first, then neighbours, so the grid
                // around the current page is populated immediately.
                val order = (0 until chunkCount).sortedBy { kotlin.math.abs(it - currentChunk) }
                var fetchedAny = false
                for (chunk in order) {
                    val first = chunk * PREVIEW_CHUNK_SIZE
                    val last = minOf(first + PREVIEW_CHUNK_SIZE, total) - 1
                    val haveAll = (first..last).all {
                        _state.value.pageRefs.containsKey(it) || it in localPages
                    }
                    if (haveAll) continue
                    // Gentle spacing between preview-chunk requests; the job is
                    // cancelled when the thumbnail sheet closes.
                    if (fetchedAny) delay(THUMB_CHUNK_DELAY_MS)
                    try {
                        val fetched = refMutex.withLock {
                            val stillMissing = !(first..last).all {
                                _state.value.pageRefs.containsKey(it) || it in localPages
                            }
                            if (!stillMissing) {
                                emptyList()
                            } else {
                                repository.getGalleryPreviewChunk(gid, token, chunk)
                            }
                        }
                        if (fetched.isNotEmpty()) {
                            fetchedAny = true
                            _state.update { current ->
                                current.copy(pageRefs = current.pageRefs + fetched.associateBy { it.index })
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        // Best-effort per chunk: keep trying the remaining chunks
                        // so one transient failure does not leave every later
                        // page without a preview.
                        fetchedAny = true
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // best-effort; individual pages still load lazily when opened
            } finally {
                // Only clear the reference if this job is still the current one
                // (a quick close/reopen can start a newer job before this finally
                // block runs).
                if (thumbRefsGeneration == generation) thumbRefsJob = null
            }
        }
    }

    /** Cancels an in-flight thumbnail-ref prefetch (sheet dismissed). */
    fun cancelThumbRefs() {
        thumbRefsGeneration++
        thumbRefsJob?.cancel()
        thumbRefsJob = null
    }

    private fun recordReading(page: Int) {
        val current = _state.value
        if (current.title.isBlank() || current.totalPages <= 0) return
        prefs.recordReading(
            ReadingHistoryEntry(
                gid = gid,
                token = token,
                title = current.title,
                thumbUrl = current.thumbUrl,
                category = current.category,
                page = page,
                totalPages = current.totalPages,
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    // ---------------------------------------------------------------------
    // Favorites (same bottom-sheet flow as the gallery detail screen, but
    // hosted in the reader so the user never has to leave the page)
    // ---------------------------------------------------------------------

    fun openFavoriteSheet() {
        if (_state.value.localOnly || _state.value.loading || _state.value.error != null) return
        sheetJob?.cancel()
        _state.update { it.copy(sheet = FavoriteSheetUiState(visible = true, loading = true)) }
        sheetJob = viewModelScope.launch {
            // If the post-login favorite refresh failed, retry it alongside the
            // editor request; the editor result below is also trusted when the
            // cached favorite may be stale.
            val refreshDeferred = if (favoriteStale) {
                async { attempt { repository.getGalleryDetail(gid, token, force = true) } }
            } else {
                null
            }
            val (editorResult, categoriesResult) = coroutineScope {
                val editorDeferred = async { attempt { repository.loadFavoriteEditor(gid, token) } }
                val categoriesDeferred = async { attempt { repository.loadFavoriteCategories() } }
                editorDeferred.await() to categoriesDeferred.await()
            }
            refreshDeferred?.await()?.getOrNull()?.let { detail ->
                val favorite = repository.cachedGalleryDetail(gid, token)?.favorite ?: detail.favorite
                favoriteStale = false
                _state.update { it.copy(favorite = favorite) }
            }

            val editorError = editorResult.exceptionOrNull()
            val categoriesError = categoriesResult.exceptionOrNull()
            if (editorError is EhException.NotLoggedIn || categoriesError is EhException.NotLoggedIn) {
                expireSheetSession()
                return@launch
            }

            // Reading the popup is best effort: failing to read it must not
            // prevent favoriting; fall back to the cached detail state + defaults.
            val editor = editorResult.getOrNull()
            val repoCategories = repository.favoriteCategories.value
            val categories = editor?.categories?.takeIf { it.isNotEmpty() }
                ?: repoCategories.takeIf { it.isNotEmpty() }
                ?: categoriesResult.getOrNull()?.takeIf { it.isNotEmpty() }
                ?: EhRepository.defaultFavoriteCategories()

            val latestFavorite = _state.value.favorite
            // When the cached favorite may be stale (post-login refresh failed),
            // trust the live addfav form; otherwise the detail page's #gdf link
            // remains authoritative for "is favorited".
            val editorState = editor?.state
            val editorAuthoritative = editorState != null && (favoriteStale || latestFavorite == null)
            val favorited = if (editorAuthoritative) {
                editorState!!.favorited
            } else {
                latestFavorite?.favorited ?: (editorState?.favorited == true)
            }
            if (editorAuthoritative) {
                // Correct the heart/remove state using what the site's popup just told us.
                _state.update { it.copy(favorite = editorState) }
            }
            val prefilledCategory = editor?.state?.category ?: latestFavorite?.category
            val prefilledNote = editor?.state?.note ?: latestFavorite?.note.orEmpty()

            _state.update { current ->
                if (!current.sheet.visible) {
                    current
                } else {
                    current.copy(
                        sheet = current.sheet.copy(
                            loading = false,
                            categories = categories,
                            selectedCategory = prefilledCategory?.takeIf { wanted ->
                                categories.any { it.index == wanted }
                            },
                            note = prefilledNote,
                            noteBytes = utf8Bytes(prefilledNote),
                            currentlyFavorited = favorited,
                            editorMissing = favorited && (editor == null || editor.state.category == null),
                            error = null,
                        ),
                    )
                }
            }
        }
    }

    /** User closed the sheet (scrim/back/close button). Ignored while saving. */
    fun dismissFavoriteSheet() {
        if (_state.value.sheet.busy) return
        sheetJob?.cancel()
        _state.update { it.copy(sheet = FavoriteSheetUiState()) }
    }

    fun selectSheetCategory(index: Int) {
        _state.update { current ->
            if (current.sheet.busy || current.sheet.loading) {
                current
            } else {
                current.copy(sheet = current.sheet.copy(selectedCategory = index, error = null))
            }
        }
    }

    fun onSheetNoteChange(note: String) {
        _state.update { current ->
            if (current.sheet.busy || current.sheet.loading) {
                current
            } else {
                current.copy(
                    sheet = current.sheet.copy(
                        note = note,
                        noteBytes = utf8Bytes(note),
                        error = null,
                    ),
                )
            }
        }
    }

    fun saveFavorite() {
        val sheet = _state.value.sheet
        if (sheet.busy || sheet.loading) return
        val category = sheet.selectedCategory
        if (category == null) {
            _state.update {
                it.copy(sheet = it.sheet.copy(error = "请先选择一个收藏分类，再保存。"))
            }
            return
        }
        if (sheet.noteBytes > EhApi.MAX_FAVORITE_NOTE_BYTES) {
            _state.update {
                it.copy(
                    sheet = it.sheet.copy(
                        error = "备注过长：${sheet.noteBytes} 字节，最多 ${EhApi.MAX_FAVORITE_NOTE_BYTES} 字节（约 66 个汉字），请删减后再保存。",
                    ),
                )
            }
            return
        }
        val note = sheet.note
        val wasFavorited = sheet.currentlyFavorited
        _state.update { it.copy(sheet = it.sheet.copy(saving = true, error = null)) }
        viewModelScope.launch {
            try {
                repository.saveFavorite(gid, token, category, note)
                _state.update { current ->
                    current.copy(
                        favorite = FavoriteState(favorited = true, category = category, note = note),
                        sheet = FavoriteSheetUiState(),
                    )
                }
                emit(
                    ReaderEvent.Message(
                        if (wasFavorited) "已更新收藏分类" else "已收藏",
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: EhException.NotLoggedIn) {
                expireSheetSession()
            } catch (e: Throwable) {
                _state.update { current ->
                    current.copy(sheet = current.sheet.copy(saving = false, error = e.toUserMessage()))
                }
            }
        }
    }

    fun removeFavoriteFromSheet() {
        val sheet = _state.value.sheet
        if (sheet.busy || sheet.loading || !sheet.currentlyFavorited) return
        _state.update { it.copy(sheet = it.sheet.copy(removing = true, error = null)) }
        viewModelScope.launch {
            try {
                repository.removeFavorite(gid, token)
                _state.update { current ->
                    current.copy(
                        favorite = FavoriteState(favorited = false, category = null, note = ""),
                        sheet = FavoriteSheetUiState(),
                    )
                }
                emit(ReaderEvent.Message("已取消收藏"))
            } catch (e: CancellationException) {
                throw e
            } catch (e: EhException.NotLoggedIn) {
                expireSheetSession()
            } catch (e: Throwable) {
                _state.update { current ->
                    current.copy(sheet = current.sheet.copy(removing = false, error = e.toUserMessage()))
                }
            }
        }
    }

    /** Login expired while reading/favoriting: close the sheet, notify, open login. */
    private fun expireSheetSession() {
        sheetJob?.cancel()
        _state.update { it.copy(sheet = FavoriteSheetUiState()) }
        emit(ReaderEvent.MessageAndOpenLogin(EhException.NotLoggedIn.toUserMessage()))
    }

    private fun emit(event: ReaderEvent) {
        _events.trySend(event)
    }

    private suspend fun <T> attempt(block: suspend () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Result.failure(e)
        }

    private fun utf8Bytes(value: String): Int = value.toByteArray(Charsets.UTF_8).size

    private companion object {
        const val PREVIEW_CHUNK_SIZE = 20
        const val THUMB_CHUNK_DELAY_MS = 250L
        const val PREFETCH_DELAY_MS = 220L
        /** Shorter settle delay for the very first page of a reading session. */
        const val PREFETCH_FIRST_DELAY_MS = 100L
        const val PREFETCH_AHEAD_BATCH = 2
        const val PREFETCH_AHEAD_INITIAL_DELAY_MS = 300L
        const val PREFETCH_AHEAD_SPACING_MS = 120L
    }
}
