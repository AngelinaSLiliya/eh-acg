package com.ehgallery.app.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ehgallery.app.core.toUserMessage
import com.ehgallery.app.data.EhRepository
import com.ehgallery.app.data.model.EhToplistType
import com.ehgallery.app.data.model.GalleryItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One official E-Hentai home feed (Popular or one Toplist page). */
data class EhFeedUiState(
    val items: List<GalleryItem> = emptyList(),
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val error: String? = null,
    val loadMoreError: String? = null,
    val nextPage: Int? = null,
    val loadedOnce: Boolean = false,
    val loadedToplistType: EhToplistType? = null,
)

/**
 * 1.3.0 Home tab: official EH Popular and Toplists feeds.
 *
 * Guest-accessible, independent from the personal recommendation algorithm and
 * from login state. The Chinese-only toggle is a client-side filter over the
 * compact-row language tags (`language:chinese`); no extra request is sent when
 * it changes. Each feed's loaded data is kept while switching home channels or
 * bottom tabs.
 */
class EhFeedViewModel(
    private val repository: EhRepository,
) : ViewModel() {
    private val _popular = MutableStateFlow(EhFeedUiState())
    val popular: StateFlow<EhFeedUiState> = _popular.asStateFlow()

    private val _toplist = MutableStateFlow(EhFeedUiState())
    val toplist: StateFlow<EhFeedUiState> = _toplist.asStateFlow()

    private val _chineseOnly = MutableStateFlow(false)
    val chineseOnly: StateFlow<Boolean> = _chineseOnly.asStateFlow()

    private val _toplistType = MutableStateFlow(EhToplistType.DAY)
    val toplistType: StateFlow<EhToplistType> = _toplistType.asStateFlow()

    private var popularJob: Job? = null
    private var toplistJob: Job? = null
    private var popularGeneration = 0
    private var toplistGeneration = 0

    fun setChineseOnly(enabled: Boolean) {
        _chineseOnly.value = enabled
    }

    fun loadPopular(force: Boolean = false) {
        val current = _popular.value
        if (!force && (current.loadedOnce || current.loading)) return
        popularJob?.cancel()
        val myGeneration = ++popularGeneration
        _popular.update {
            it.copy(
                loading = true,
                error = null,
                loadMoreError = null,
                // On a manual refresh keep old items visible while loading;
                // only an initial load shows the skeleton.
                items = if (force) it.items else emptyList(),
                loadedOnce = if (force) it.loadedOnce else false,
            )
        }
        popularJob = viewModelScope.launch {
            try {
                val page = repository.popularGalleries()
                if (myGeneration != popularGeneration) return@launch
                _popular.value = EhFeedUiState(
                    items = page.items,
                    loading = false,
                    loadedOnce = true,
                    nextPage = null,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (myGeneration != popularGeneration) return@launch
                _popular.update {
                    it.copy(
                        loading = false,
                        error = e.toUserMessage(),
                        loadedOnce = true,
                    )
                }
            }
        }
    }

    fun loadToplist(force: Boolean = false) {
        val current = _toplist.value
        val type = _toplistType.value
        if (!force && current.loadedOnce && current.loadedToplistType == type && !current.loading) return
        if (!force && current.loading && current.loadedToplistType == type) return
        toplistJob?.cancel()
        val myGeneration = ++toplistGeneration
        _toplist.update {
            it.copy(
                loading = true,
                loadingMore = false,
                error = null,
                loadMoreError = null,
                items = if (force && it.loadedToplistType == type) it.items else emptyList(),
                nextPage = if (force && it.loadedToplistType == type) it.nextPage else null,
                loadedOnce = if (force && it.loadedToplistType == type) it.loadedOnce else false,
                loadedToplistType = type,
            )
        }
        toplistJob = viewModelScope.launch {
            try {
                val page = repository.toplistGalleries(type, page = 0)
                if (myGeneration != toplistGeneration) return@launch
                _toplist.value = EhFeedUiState(
                    items = page.items,
                    loading = false,
                    loadedOnce = true,
                    nextPage = page.nextPage,
                    loadedToplistType = type,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (myGeneration != toplistGeneration) return@launch
                _toplist.update {
                    it.copy(
                        loading = false,
                        error = e.toUserMessage(),
                        loadedOnce = true,
                    )
                }
            }
        }
    }

    fun selectToplistType(type: EhToplistType) {
        if (_toplistType.value == type) return
        _toplistType.value = type
        // Reset the old type's rows immediately; switching back to a type
        // reloads it from page 0 (keeps the current page/type deterministic).
        _toplist.value = EhFeedUiState(loadedToplistType = type)
        loadToplist(force = false)
    }

    fun loadMoreToplist() {
        val current = _toplist.value
        val next = current.nextPage ?: return
        if (current.loading || current.loadingMore) return
        val type = current.loadedToplistType ?: _toplistType.value
        val myGeneration = toplistGeneration
        _toplist.update { it.copy(loadingMore = true, loadMoreError = null) }
        toplistJob = viewModelScope.launch {
            try {
                val page = repository.toplistGalleries(type, page = next)
                if (myGeneration != toplistGeneration) return@launch
                _toplist.update { state ->
                    if (myGeneration != toplistGeneration || state.loadedToplistType != type) {
                        state
                    } else {
                        state.copy(
                            items = (state.items + page.items).distinctBy { it.gid },
                            loadingMore = false,
                            nextPage = page.nextPage,
                            loadMoreError = null,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (myGeneration != toplistGeneration) return@launch
                _toplist.update { it.copy(loadingMore = false, loadMoreError = e.toUserMessage()) }
            }
        }
    }

    fun retryCurrent(toplists: Boolean) {
        if (toplists) loadToplist(force = true) else loadPopular(force = true)
    }

    fun refresh(toplists: Boolean) {
        if (toplists) loadToplist(force = true) else loadPopular(force = true)
    }
}
