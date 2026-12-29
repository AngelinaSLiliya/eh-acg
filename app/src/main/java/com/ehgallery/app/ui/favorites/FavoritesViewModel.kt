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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class FavoritesUiState(
    val selectedCategory: Int? = null,
    val searchText: String = "",
    val categories: List<FavoriteCategory> = emptyList(),
    val items: List<GalleryItem> = emptyList(),
    val nextUrl: String? = null,
    val notice: String? = null,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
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
    private var generation: Int = 0
    private val mutationLock = Mutex()
    private var lastLoggedIn: Boolean = repository.auth.value.isLoggedIn
    private var lastLoadedRevision: Long = -1L

    /**
     * Called when the screen is (re)entered or the login state changes. A fresh
     * visit refreshes the first page so changes made in gallery detail show up.
     */
    fun onAuthChanged(loggedIn: Boolean) {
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
            // A favorite was added/removed elsewhere (e.g. gallery detail):
            // refresh in place without clearing the list or its scroll state.
            reload(silent = true)
        }
    }

    fun onSearchTextChange(text: String) {
        _state.update { it.copy(searchText = text) }
    }

    fun submitSearch() = reload()

    fun clearSearch() {
        _state.update { it.copy(searchText = "") }
        reload()
    }

    fun clearAllFilters() {
        _state.update { it.copy(searchText = "", selectedCategory = null) }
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
        _state.update {
            if (silent) {
                it.copy(
                    isRefreshing = true,
                    errorMessage = null,
                    loadMoreError = null,
                    loginRequired = false,
                )
            } else {
                it.copy(
                    isLoading = true,
                    isRefreshing = false,
                    isLoadingMore = false,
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
                val page = repository.getFavorites(
                    category = snapshot.selectedCategory,
                    keyword = snapshot.searchText.trim(),
                )
                if (myGeneration != generation) return@launch
                lastLoadedRevision = repository.favoritesRevision.value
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
                        errorMessage = null,
                        loginRequired = false,
                        hasLoadedOnce = true,
                        scrollToTopToken = if (silent) current.scrollToTopToken else current.scrollToTopToken + 1L,
                    )
                }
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
                if (silent && _state.value.items.isNotEmpty()) {
                    _state.update { it.copy(isRefreshing = false) }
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

    fun loadMore() {
        val snapshot = _state.value
        val nextUrl = snapshot.nextUrl ?: return
        if (snapshot.isLoading || snapshot.isLoadingMore || snapshot.loginRequired) return
        val myGeneration = generation
        _state.update { it.copy(isLoadingMore = true, loadMoreError = null) }
        loadMoreJob = viewModelScope.launch {
            try {
                val page = repository.getFavoritesNext(nextUrl)
                if (myGeneration != generation) return@launch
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
    }
}
