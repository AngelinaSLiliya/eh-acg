package com.ehgallery.app.ui.favorites

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ehgallery.app.core.toUserMessage
import com.ehgallery.app.data.EhRepository
import com.ehgallery.app.data.local.AppPreferences
import com.ehgallery.app.data.model.FavoriteCategory
import com.ehgallery.app.data.model.GalleryItem
import com.ehgallery.app.data.net.EhException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.yield

data class FavoritesUiState(
    val selectedCategory: Int? = null,
    /**
     * Local search text (title + gallery category). It is never sent to the
     * site as a keyword: the first page is always loaded for the selected
     * favorite folder and remaining pages are pulled in the background while a
     * search is active, so matching stays local and as complete as possible.
     */
    val searchText: String = "",
    /**
     * Whether the in-page search field is open. Kept in the VM so it, and the
     * keyword above, survive switching bottom tabs / visiting a gallery.
     */
    val searchActive: Boolean = false,
    val categories: List<FavoriteCategory> = emptyList(),
    val items: List<GalleryItem> = emptyList(),
    val nextUrl: String? = null,
    val notice: String? = null,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    /** True while a search is walking through the remaining favorite pages. */
    val isAutoFetching: Boolean = false,
    /** Silent background refresh: existing items stay visible and in place. */
    val isRefreshing: Boolean = false,
    /** Bumped when a non-silent load finishes; the list scrolls to the top once. */
    val scrollToTopToken: Long = 0L,
    val errorMessage: String? = null,
    val loadMoreError: String? = null,
    val loginRequired: Boolean = false,
    val hasLoadedOnce: Boolean = false,
    /** GID currently being removed; a confirmation is in progress on the UI side. */
    val removingGid: Long? = null,
)

sealed interface FavoritesEvent {
    data class Message(val text: String) : FavoritesEvent
}

class FavoritesViewModel(
    private val repository: EhRepository,
    @Suppress("UNUSED_PARAMETER") prefs: AppPreferences,
) : ViewModel() {

    private val _state = MutableStateFlow(
        FavoritesUiState(
            loginRequired = !repository.auth.value.isLoggedIn,
            isLoading = repository.auth.value.isLoggedIn,
            categories = EhRepository.defaultFavoriteCategories(),
        ),
    )
    val state: StateFlow<FavoritesUiState> = _state.asStateFlow()

    private val _events = Channel<FavoritesEvent>(Channel.BUFFERED)
    val events: Flow<FavoritesEvent> = _events.receiveAsFlow()

    private var loadJob: Job? = null
    private var loadMoreJob: Job? = null
    private var autoFetchJob: Job? = null
    private var autoFetchToken: Long = 0L
    private var generation: Int = 0
    private val mutationLock = Mutex()
    private var lastLoggedIn: Boolean = repository.auth.value.isLoggedIn
    private var lastSessionEpoch: Long = repository.currentSessionEpoch()
    private var lastLoadedRevision: Long = -1L

    /** True while FavoritesRoute is on screen; the auto-page walk stops on leave. */
    private var screenVisible: Boolean = false

    /**
     * Called by a DisposableEffect while the favorites page is composed.
     * Returning to the page after leaving mid-search resumes filling in the
     * remaining pages from the current nextUrl.
     */
    fun onScreenEntered() {
        screenVisible = true
        maybeStartAutoFetch()
    }

    /** The user left the page (tab switch / opened a gallery): stop auto-paging. */
    fun onScreenLeft() {
        screenVisible = false
        stopAutoFetch()
    }

    /**
     * Called when the screen is (re)entered or the login state changes. A fresh
     * visit refreshes the first page so changes made in gallery detail show up.
     */
    fun onAuthChanged(loggedIn: Boolean) {
        val sessionEpoch = repository.currentSessionEpoch()
        if (sessionEpoch != lastSessionEpoch) {
            // The account changed while this page was not composed (logout /
            // login happened on another tab or the login screen). Drop the
            // previous account's favorites and search state before loading the
            // new account; never show one account's list to another.
            lastSessionEpoch = sessionEpoch
            lastLoggedIn = false
            lastLoadedRevision = -1L
            invalidate()
            _state.update {
                FavoritesUiState(
                    loginRequired = !loggedIn,
                    isLoading = loggedIn,
                    categories = it.categories,
                )
            }
            if (!loggedIn) return
        }
        if (!loggedIn) {
            lastLoggedIn = false
            lastLoadedRevision = -1L
            invalidate()
            _state.update {
                FavoritesUiState(
                    loginRequired = true,
                    categories = it.categories,
                )
            }
            return
        }
        val wasLoggedIn = lastLoggedIn
        lastLoggedIn = true
        val snapshot = _state.value
        if (!wasLoggedIn || snapshot.loginRequired || !snapshot.hasLoadedOnce) {
            // Login just completed (or the session expired and was renewed):
            // clear the stale loginRequired flag BEFORE reload(), otherwise the
            // old guard returned early and favorites only appeared after a
            // restart.
            _state.update { it.copy(loginRequired = false) }
            reload()
        } else if (repository.favoritesRevision.value != lastLoadedRevision) {
            // A favorite was added/removed/changed elsewhere (e.g. gallery
            // detail or the card heart): refresh in place without clearing the
            // list or its scroll state.
            reload(silent = true)
        }
    }

    /**
     * Called from FavoritesRoute when [EhRepository.favoritesRevision] changes
     * while the page is visible (the card heart removed/edited a favorite).
     * A revision already loaded, or one caused by [removeFavorite], is ignored
     * so no duplicate request or list flicker is produced.
     */
    fun onFavoritesRevisionChanged() {
        if (!repository.auth.value.isLoggedIn) return
        if (!lastLoggedIn || _state.value.loginRequired) return
        if (repository.favoritesRevision.value == lastLoadedRevision) return
        val snapshot = _state.value
        // Our own removal updates the list and acknowledges the revision after
        // the mutation lock is released; don't race it with a reload.
        if (snapshot.removingGid != null || mutationLock.isLocked) return
        // A load is already running; reload() schedules a follow-up itself when
        // the revision changed while it was in flight.
        if (snapshot.isLoading || snapshot.isRefreshing) return
        reload(silent = true)
    }

    /** Opens the in-page search field. Typing is purely local. */
    fun openSearch() {
        _state.update { it.copy(searchActive = true) }
        maybeStartAutoFetch()
    }

    /** Closes the in-page search and clears its local filter. */
    fun closeSearch() {
        stopAutoFetch()
        _state.update { it.copy(searchActive = false, searchText = "") }
    }

    /** Local-only: updates the filter and (if pages remain) resumes auto-paging. */
    fun onSearchTextChange(text: String) {
        _state.update { it.copy(searchText = text) }
        maybeStartAutoFetch()
    }

    /**
     * Historically triggered a server-side favorites keyword search. Search is
     * now local, so the IME action only gives the auto-paging walk a nudge and
     * never triggers reload().
     */
    fun submitSearch() {
        maybeStartAutoFetch()
    }

    /**
     * Clears the local keyword without leaving search mode. The page-walk keeps
     * running while search stays open, so the full folder ends up available for
     * the next keyword.
     */
    fun clearSearch() {
        _state.update { it.copy(searchText = "") }
        maybeStartAutoFetch()
    }

    /** Clears keyword + category and reloads the unfiltered first page. */
    fun clearAllFilters() {
        stopAutoFetch()
        _state.update { it.copy(searchText = "", searchActive = false, selectedCategory = null) }
        reload()
    }

    fun selectCategory(index: Int?) {
        if (_state.value.selectedCategory == index) return
        _state.update { it.copy(selectedCategory = index) }
        reload()
    }

    fun refresh() = reload()

    fun retry() = reload()

    private fun reload(silent: Boolean = false) {
        val snapshot = _state.value
        if (snapshot.loginRequired) return
        val myGeneration = ++generation
        loadJob?.cancel()
        loadMoreJob?.cancel()
        loadMoreJob = null
        stopAutoFetch()
        val revisionAtRequest = repository.favoritesRevision.value
        _state.update {
            if (silent) {
                it.copy(
                    isRefreshing = true,
                    isLoadingMore = false,
                    isAutoFetching = false,
                    errorMessage = null,
                    loadMoreError = null,
                    loginRequired = false,
                )
            } else {
                it.copy(
                    isLoading = true,
                    isRefreshing = false,
                    isLoadingMore = false,
                    isAutoFetching = false,
                    errorMessage = null,
                    loadMoreError = null,
                    items = emptyList(),
                    nextUrl = null,
                    notice = null,
                    removingGid = null,
                    hasLoadedOnce = false,
                    loginRequired = false,
                )
            }
        }
        loadJob = viewModelScope.launch {
            try {
                // Always load the folder without a server keyword: the local
                // title+category filter is applied on top of these items.
                val page = repository.getFavorites(
                    category = snapshot.selectedCategory,
                    keyword = "",
                )
                if (myGeneration != generation) return@launch
                // 1.3.0: all gids on a loaded favorites page are known-favorited
                // for the global card hearts (pre-existing favorites were
                // previously heart-outline because only local saveFavorite
                // updated knownFavoritedGids).
                repository.rememberKnownFavoritedGids(page.items.map { it.gid }, expectedEpoch = lastSessionEpoch)
                lastLoadedRevision = revisionAtRequest
                _state.update { current ->
                    current.copy(
                        categories = page.categories.ifEmpty {
                            current.categories.ifEmpty { EhRepository.defaultFavoriteCategories() }
                        },
                        items = page.items,
                        nextUrl = page.nextUrl,
                        notice = page.notice,
                        isLoading = false,
                        isRefreshing = false,
                        isLoadingMore = false,
                        isAutoFetching = false,
                        errorMessage = null,
                        loginRequired = false,
                        hasLoadedOnce = true,
                        scrollToTopToken = if (silent) current.scrollToTopToken else current.scrollToTopToken + 1L,
                    )
                }
                // A search may ask for all remaining pages; resume/replace the
                // walk from the first page's nextUrl.
                maybeStartAutoFetch()
                scheduleRevisionFollowUpIfNeeded(myGeneration, revisionAtRequest)
            } catch (e: CancellationException) {
                throw e
            } catch (e: EhException.NotLoggedIn) {
                if (myGeneration != generation) return@launch
                stopAutoFetch()
                _state.update {
                    FavoritesUiState(
                        loginRequired = true,
                        categories = it.categories,
                    )
                }
            } catch (e: Throwable) {
                if (myGeneration != generation) return@launch
                if (silent && _state.value.items.isNotEmpty()) {
                    _state.update { it.copy(isRefreshing = false) }
                    // Keep a search's walk through the remaining pages alive:
                    // the old list (and nextUrl) is still shown, so continue
                    // matching instead of leaving a stale "scanning" state.
                    maybeStartAutoFetch()
                    _events.send(FavoritesEvent.Message("刷新失败：${e.toUserMessage()}"))
                    return@launch
                }
                _state.update {
                    it.copy(
                        isLoading = false,
                        isRefreshing = false,
                        errorMessage = e.toUserMessage(),
                        hasLoadedOnce = true,
                    )
                }
            }
        }
    }

    /**
     * A favorite changed while a reload was in flight: the response may predate
     * the change, so run one silent refresh once the current load settles.
     * The comparison against [lastLoadedRevision] keeps this from looping: a
     * refresh only schedules a follow-up when a new revision arrived meanwhile.
     */
    private fun scheduleRevisionFollowUpIfNeeded(myGeneration: Int, revisionAtRequest: Long) {
        if (myGeneration != generation) return
        if (repository.favoritesRevision.value == revisionAtRequest) return
        viewModelScope.launch {
            yield()
            onFavoritesRevisionChanged()
        }
    }

    /** Manual "load more": always available when a nextUrl exists and no auto walk runs. */
    fun loadMore() {
        val snapshot = _state.value
        val nextUrl = snapshot.nextUrl ?: return
        if (snapshot.isLoading || snapshot.isLoadingMore || snapshot.isRefreshing || snapshot.loginRequired) return
        if (snapshot.isAutoFetching || autoFetchJob?.isActive == true) return
        val myGeneration = generation
        _state.update { it.copy(isLoadingMore = true, loadMoreError = null) }
        loadMoreJob = viewModelScope.launch {
            try {
                val page = repository.getFavoritesNext(nextUrl)
                if (myGeneration != generation) return@launch
                repository.rememberKnownFavoritedGids(page.items.map { it.gid }, expectedEpoch = lastSessionEpoch)
                _state.update { current ->
                    if (myGeneration != generation) {
                        current
                    } else {
                        current.copy(
                            items = (current.items + page.items).distinctBy { it.galleryKey },
                            nextUrl = page.nextUrl?.takeIf { it != nextUrl },
                            categories = page.categories.ifEmpty { current.categories },
                            notice = page.notice ?: current.notice,
                            isLoadingMore = false,
                            loadMoreError = null,
                        )
                    }
                }
                // If the user is searching, one manual retry that succeeded lets
                // the sequential background walk continue; a failure stops it.
                maybeStartAutoFetch()
            } catch (e: CancellationException) {
                throw e
            } catch (e: EhException.NotLoggedIn) {
                if (myGeneration != generation) return@launch
                _state.update {
                    FavoritesUiState(
                        loginRequired = true,
                        categories = it.categories,
                    )
                }
            } catch (e: Throwable) {
                if (myGeneration != generation) return@launch
                _state.update {
                    it.copy(
                        isLoadingMore = false,
                        loadMoreError = e.toUserMessage(),
                    )
                }
            }
        }
    }

    /**
     * While the in-page search is active and the loaded favorites still have a
     * nextUrl, walk the remaining pages sequentially so every favorite becomes
     * available to the local title+category filter. This starts as soon as
     * search is opened (not only after the first character) and each page is
     * appended so results grow with the loaded items.
     *
     * Stop conditions: all pages loaded, the search is closed/cleared, the
     * screen is left, a reload supersedes the walk, or a page fails (failure
     * is surfaced via loadMoreError and never retried automatically). A manual
     * [loadMore] remains available after the walk stops.
     */
    private fun maybeStartAutoFetch() {
        if (!screenVisible) return
        val snapshot = _state.value
        if (snapshot.nextUrl == null) return
        if (!lastLoggedIn || snapshot.loginRequired) return
        if (!snapshot.searchActive) return
        if (snapshot.isLoading || snapshot.isRefreshing || snapshot.isLoadingMore) return
        if (snapshot.loadMoreError != null) return
        if (autoFetchJob?.isActive == true) return
        val myGeneration = generation
        val token = ++autoFetchToken
        autoFetchJob = viewModelScope.launch {
            try {
                // Mark the whole walk as active up front (including the debounce
                // and the throttle wait between pages) so the UI can show a
                // truthful "scanning remaining favorites" state without gaps.
                _state.update { state ->
                    if (myGeneration == generation) state.copy(isAutoFetching = true) else state
                }
                // Small debounce: typing "fate" should not start paging on "f".
                delay(AUTO_FETCH_START_DELAY_MS)
                while (true) {
                    if (myGeneration != generation) break
                    if (!screenVisible) break
                    val current = _state.value
                    if (!current.searchActive) break
                    if (current.loginRequired || current.isLoading || current.isRefreshing) break
                    if (current.loadMoreError != null) break
                    val pageNextUrl = current.nextUrl ?: break
                    // A manual load-more may still be finishing; let it own the
                    // next page instead of racing it.
                    if (loadMoreJob?.isActive == true) break
                    _state.update { state ->
                        if (myGeneration != generation) {
                            state
                        } else {
                            state.copy(isLoadingMore = true, loadMoreError = null)
                        }
                    }
                    val page = try {
                        // Sequential: the next request is only sent after this
                        // one returned. EhApi.favoritesNext is paced by the
                        // shared 3.1s favorites/search throttle.
                        repository.getFavoritesNext(pageNextUrl)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: EhException.NotLoggedIn) {
                        if (myGeneration == generation) {
                            _state.update {
                                FavoritesUiState(
                                    loginRequired = true,
                                    categories = it.categories,
                                )
                            }
                        }
                        break
                    } catch (e: Throwable) {
                        if (myGeneration == generation) {
                            _state.update {
                                it.copy(
                                    isAutoFetching = false,
                                    isLoadingMore = false,
                                    loadMoreError = e.toUserMessage(),
                                )
                            }
                        }
                        break
                    }
                    if (myGeneration != generation) break
                    repository.rememberKnownFavoritedGids(page.items.map { it.gid }, expectedEpoch = lastSessionEpoch)
                    _state.update { state ->
                        if (myGeneration != generation) {
                            state
                        } else {
                            state.copy(
                                items = (state.items + page.items).distinctBy { it.galleryKey },
                                nextUrl = page.nextUrl?.takeIf { it != pageNextUrl },
                                categories = page.categories.ifEmpty { state.categories },
                                notice = page.notice ?: state.notice,
                                isLoadingMore = false,
                                loadMoreError = null,
                            )
                        }
                    }
                }
            } finally {
                // Only the newest walk may clear the shared loading flags, so a
                // cancelled walk finishing late cannot clobber its replacement.
                if (autoFetchToken == token) {
                    _state.update { current ->
                        if (current.isAutoFetching) {
                            current.copy(isAutoFetching = false, isLoadingMore = false)
                        } else {
                            current
                        }
                    }
                }
            }
        }
    }

    /** Cancels the background auto-page walk and clears its loading flags. */
    private fun stopAutoFetch() {
        autoFetchJob?.cancel()
        autoFetchJob = null
        autoFetchToken++
        _state.update { current ->
            if (current.isAutoFetching) {
                current.copy(isAutoFetching = false, isLoadingMore = false)
            } else {
                current
            }
        }
    }

    /**
     * Removes a favorite. The UI has already shown a confirmation dialog. The
     * site is authoritative, so a successful call updates the local list
     * optimistically and the next screen visit refreshes from the server.
     */
    fun removeFavorite(item: GalleryItem) {
        if (mutationLock.isLocked) return
        if (_state.value.removingGid != null) return
        _state.update { it.copy(removingGid = item.gid) }
        viewModelScope.launch {
            mutationLock.withLock {
                try {
                    repository.removeFavorite(item.gid, item.token)
                    // Our own removal is already applied below; acknowledge its
                    // revision so the revision observer does not refresh again
                    // (no duplicate request / list flash).
                    lastLoadedRevision = repository.favoritesRevision.value
                    _state.update { current ->
                        val selected = current.selectedCategory
                        current.copy(
                            items = current.items.filterNot { it.galleryKey == item.galleryKey },
                            categories = if (selected != null) {
                                current.categories.map { category ->
                                    if (category.index == selected) {
                                        category.copy(count = (category.count - 1).coerceAtLeast(0))
                                    } else {
                                        category
                                    }
                                }
                            } else {
                                current.categories
                            },
                            removingGid = null,
                        )
                    }
                    _events.send(FavoritesEvent.Message("已取消收藏"))
                } catch (e: CancellationException) {
                    _state.update { it.copy(removingGid = null) }
                    throw e
                } catch (e: EhException.NotLoggedIn) {
                    _state.update {
                        FavoritesUiState(
                            loginRequired = true,
                            categories = it.categories,
                        )
                    }
                } catch (e: Throwable) {
                    _state.update { it.copy(removingGid = null) }
                    _events.send(FavoritesEvent.Message("取消收藏失败：${e.toUserMessage()}"))
                }
            }
        }
    }

    private fun invalidate() {
        generation++
        loadJob?.cancel()
        loadMoreJob?.cancel()
        loadJob = null
        loadMoreJob = null
        stopAutoFetch()
    }

    private companion object {
        /** Let the user finish a burst of keystrokes before walking remaining pages. */
        const val AUTO_FETCH_START_DELAY_MS = 350L
    }
}
