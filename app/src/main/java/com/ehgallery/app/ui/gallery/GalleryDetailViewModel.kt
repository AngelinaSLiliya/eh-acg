package com.ehgallery.app.ui.gallery

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ehgallery.app.core.toUserMessage
import com.ehgallery.app.data.EhRepository
import com.ehgallery.app.data.local.AppPreferences
import com.ehgallery.app.data.model.FavoriteCategory
import com.ehgallery.app.data.model.FavoriteState
import com.ehgallery.app.data.model.GalleryDetail
import com.ehgallery.app.data.net.EhException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 备注在站点端最多 200 个 UTF-8 字节（约 66 个汉字）。 */
internal const val FAVORITE_NOTE_MAX_BYTES = 200

/** 收藏 BottomSheet 的界面状态。 */
data class FavoriteSheetUiState(
    val visible: Boolean = false,
    val loading: Boolean = true,
    val categories: List<FavoriteCategory> = emptyList(),
    val selectedCategory: Int? = null,
    val note: String = "",
    val noteBytes: Int = 0,
    /** 详情页 favorite 与弹窗 editor 综合后得到的“当前是否已收藏”。 */
    val currentlyFavorited: Boolean = false,
    /** 已登录且弹窗表单没读出来（editor == null）时，提示保存会覆盖原备注。 */
    val editorMissing: Boolean = false,
    val saving: Boolean = false,
    val removing: Boolean = false,
    val error: String? = null,
) {
    val busy: Boolean get() = saving || removing
    val noteTooLong: Boolean get() = noteBytes > FAVORITE_NOTE_MAX_BYTES
}

data class GalleryDetailUiState(
    val detail: GalleryDetail? = null,
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val error: String? = null,
    val sheet: FavoriteSheetUiState = FavoriteSheetUiState(),
)

sealed interface GalleryDetailEvent {
    /** 轻量提示（Snackbar）。 */
    data class Message(val text: String) : GalleryDetailEvent

    /** 登录失效：先提示，随后跳转登录页。 */
    data class MessageAndOpenLogin(val text: String) : GalleryDetailEvent
}

class GalleryDetailViewModel(
    private val repository: EhRepository,
    @Suppress("UNUSED_PARAMETER") prefs: AppPreferences,
    private val gid: Long,
    private val token: String,
) : ViewModel() {

    private val _state = MutableStateFlow(GalleryDetailUiState())
    val state: StateFlow<GalleryDetailUiState> = _state.asStateFlow()

    private val _events = Channel<GalleryDetailEvent>(Channel.BUFFERED)
    val events: Flow<GalleryDetailEvent> = _events.receiveAsFlow()

    private var loadJob: Job? = null
    private var sheetJob: Job? = null
    private var pendingForceReload = false
    private var lastSeenLoggedIn: Boolean = repository.auth.value.isLoggedIn

    init {
        load(force = false)
        // The reader (or any other screen) can change the favorite state; the
        // repository updates its detail cache and bumps favoritesRevision. Sync
        // the cached detail so returning from the reader shows the new heart
        // state without another network request.
        viewModelScope.launch {
            repository.favoritesRevision.drop(1).collect {
                val cached = repository.cachedGalleryDetail(gid, token) ?: return@collect
                _state.update { current ->
                    if (current.sheet.busy) current else current.copy(detail = cached)
                }
            }
        }
    }

    /**
     * Called by the route when the login state changes. A detail fetched while
     * logged out has a stale favorite state ("Add to Favorites" + no category),
     * so signing in from the favorite button must re-fetch the page.
     */
    fun onAuthChanged(loggedIn: Boolean) {
        if (loggedIn != lastSeenLoggedIn) {
            lastSeenLoggedIn = loggedIn
            load(force = true)
        }
    }

    // ---------------------------------------------------------------------
    // Detail
    // ---------------------------------------------------------------------

    fun refresh() = load(force = true)

    fun retry() = load(force = true)

    fun startDownload() {
        val detail = _state.value.detail ?: return
        repository.startDownload(gid, token, detail.title, detail.pages)
    }

    fun cancelDownload() = repository.cancelDownload(gid, token)

    fun deleteDownload() = repository.deleteDownload(gid, token)

    private fun load(force: Boolean) {
        if (loadJob?.isActive == true) {
            // Never drop a forced reload (refresh / login change) just because a
            // request is in flight; queue exactly one follow-up.
            if (force) pendingForceReload = true
            return
        }
        val hasDetail = _state.value.detail != null
        _state.update {
            it.copy(
                loading = !hasDetail,
                refreshing = hasDetail,
                error = null,
            )
        }
        loadJob = viewModelScope.launch {
            try {
                val revBefore = repository.favoritesRevision.value
                val detail = repository.getGalleryDetail(gid, token, force)
                // If a favorite save/remove happened while this request was in
                // flight, keep the newer favorite state instead of regressing.
                val merged = if (repository.favoritesRevision.value == revBefore) {
                    detail
                } else {
                    repository.cachedGalleryDetail(gid, token)?.let { cached ->
                        detail.copy(
                            favorite = cached.favorite,
                            favoriteCount = cached.favoriteCount,
                            favoriteName = cached.favoriteName,
                        )
                    } ?: detail
                }
                _state.update {
                    it.copy(
                        detail = merged,
                        loading = false,
                        refreshing = false,
                        error = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                val message = e.toUserMessage()
                if (_state.value.detail != null) {
                    // 已有内容时保留页面，只提示刷新失败。
                    _state.update { it.copy(loading = false, refreshing = false) }
                    emit(GalleryDetailEvent.Message("刷新失败：$message"))
                } else {
                    _state.update { it.copy(loading = false, refreshing = false, error = message) }
                }
            } finally {
                loadJob = null
                if (pendingForceReload) {
                    pendingForceReload = false
                    load(force = true)
                }
            }
        }
    }

    // ---------------------------------------------------------------------
    // Favorite bottom sheet
    // ---------------------------------------------------------------------

    fun openFavoriteSheet() {
        val detail = _state.value.detail ?: return
        sheetJob?.cancel()
        _state.update { it.copy(sheet = FavoriteSheetUiState(visible = true, loading = true)) }
        sheetJob = viewModelScope.launch {
            val (editorResult, categoriesResult) = coroutineScope {
                val editorDeferred = async { attempt { repository.loadFavoriteEditor(gid, token) } }
                val categoriesDeferred = async { attempt { repository.loadFavoriteCategories() } }
                editorDeferred.await() to categoriesDeferred.await()
            }

            val editorError = editorResult.exceptionOrNull()
            val categoriesError = categoriesResult.exceptionOrNull()
            if (editorError is EhException.NotLoggedIn || categoriesError is EhException.NotLoggedIn) {
                expireSheetSession()
                return@launch
            }

            // editor 读取失败（返回 null 或其它异常）不阻止收藏：降级到详情 favorite + 默认分类。
            val editor = editorResult.getOrNull()
            val repoCategories = repository.favoriteCategories.value
            val categories = editor?.categories?.takeIf { it.isNotEmpty() }
                ?: repoCategories.takeIf { it.isNotEmpty() }
                ?: categoriesResult.getOrNull()?.takeIf { it.isNotEmpty() }
                ?: EhRepository.defaultFavoriteCategories()

            val latestDetail = _state.value.detail ?: detail
            // The detail page's #gdf link is authoritative for "is favorited";
            // the popup parser is only a best-effort helper (its exact markup
            // cannot be verified without a real account). A default-selected
            // option in the popup must not make an unfavorited gallery look
            // favorited.
            val detailFavorite = latestDetail.favorite
            val favorited = detailFavorite?.favorited ?: (editor?.state?.favorited == true)
            // 契约预填优先级：editor.state → detail.favorite → 空。
            val prefilledCategory = editor?.state?.category ?: latestDetail.favorite?.category
            val prefilledNote = editor?.state?.note ?: latestDetail.favorite?.note.orEmpty()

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
                            // Warn when we could not read back the current note/folder;
                            // saving may overwrite the existing note.
                            editorMissing = favorited && (editor == null || editor.state.category == null),
                            error = null,
                        ),
                    )
                }
            }
        }
    }

    /** 用户关闭弹窗（点遮罩/下拉/返回键/关闭按钮）。保存或移除进行中时忽略。 */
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
                current.copy(
                    sheet = current.sheet.copy(selectedCategory = index, error = null),
                )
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
        if (sheet.noteBytes > FAVORITE_NOTE_MAX_BYTES) {
            _state.update {
                it.copy(
                    sheet = it.sheet.copy(
                        error = "备注过长：${sheet.noteBytes} 字节，最多 $FAVORITE_NOTE_MAX_BYTES 字节（约 66 个汉字），请删减后再保存。",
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
                val oldDetail = _state.value.detail
                val oldCount = oldDetail?.favoriteCount
                val newCount = when {
                    oldCount == null -> null
                    wasFavorited -> oldCount
                    else -> oldCount + 1
                }
                _state.update { current ->
                    current.copy(
                        detail = current.detail?.copy(
                            favorite = FavoriteState(favorited = true, category = category, note = note),
                            favoriteCount = newCount,
                            favoriteName = null,
                        ),
                        sheet = FavoriteSheetUiState(),
                    )
                }
                emit(
                    GalleryDetailEvent.Message(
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
        val wasFavorited = sheet.currentlyFavorited
        _state.update { it.copy(sheet = it.sheet.copy(removing = true, error = null)) }
        viewModelScope.launch {
            try {
                repository.removeFavorite(gid, token)
                val oldDetail = _state.value.detail
                val oldCount = oldDetail?.favoriteCount
                val newCount = if (oldCount == null) {
                    null
                } else if (wasFavorited) {
                    (oldCount - 1).coerceAtLeast(0)
                } else {
                    oldCount
                }
                _state.update { current ->
                    current.copy(
                        detail = current.detail?.copy(
                            favorite = FavoriteState(favorited = false, category = null, note = ""),
                            favoriteCount = newCount,
                            favoriteName = null,
                        ),
                        sheet = FavoriteSheetUiState(),
                    )
                }
                emit(GalleryDetailEvent.Message("已取消收藏"))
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

    /** 弹窗读写时发现登录失效：关闭弹窗、提示，并让界面跳转登录页。 */
    private fun expireSheetSession() {
        sheetJob?.cancel()
        _state.update { it.copy(sheet = FavoriteSheetUiState()) }
        emit(GalleryDetailEvent.MessageAndOpenLogin(EhException.NotLoggedIn.toUserMessage()))
    }

    private fun emit(event: GalleryDetailEvent) {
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
}
