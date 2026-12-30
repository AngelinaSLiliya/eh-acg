package com.ehgallery.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ehgallery.app.core.toUserMessage
import com.ehgallery.app.data.EhRepository
import com.ehgallery.app.data.download.GalleryDownloadState
import com.ehgallery.app.data.dedupe.DedupeStoreSnapshot
import com.ehgallery.app.data.local.AppPreferences
import com.ehgallery.app.data.model.AuthState
import com.ehgallery.app.data.model.ReaderSettings
import com.ehgallery.app.data.model.RecommendationSettings
import com.ehgallery.app.data.model.ThemeMode
import com.ehgallery.app.data.net.diagnostic.DiagnosticProbe
import com.ehgallery.app.data.net.diagnostic.GuestHttp
import com.ehgallery.app.data.net.diagnostic.NetworkDiagnostic
import com.ehgallery.app.data.recommendation.FeedbackSnapshot
import com.ehgallery.app.data.recommendation.MyTagsImportResult
import com.ehgallery.app.data.recommendation.TagPreferenceState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** State of the on-demand four-target guest network diagnostic (1.2.0). */
data class DiagnosticsUiState(
    val loading: Boolean = false,
    val result: NetworkDiagnostic? = null,
    val error: String? = null,
)

class SettingsViewModel(
    private val repository: EhRepository,
    private val prefs: AppPreferences,
) : ViewModel() {
    val auth: StateFlow<AuthState> = repository.auth
    val themeMode: StateFlow<ThemeMode> = prefs.themeMode
    val dynamicColor: StateFlow<Boolean> = prefs.dynamicColor
    val readerSettings: StateFlow<ReaderSettings> = prefs.readerSettings
    val recommendSettings: StateFlow<RecommendationSettings> = prefs.recommendSettings
    val searchChineseOnlyByDefault: StateFlow<Boolean> = prefs.searchChineseOnlyByDefault

    /**
     * 1.3.0: "刷新提醒" switch (key `recommend_refresh_prompt_enabled`, default
     * true). When on, the second recommendation refresh within 3 minutes prompts
     * for confirmation; when off, refreshes happen immediately.
     */
    val recommendRefreshPromptEnabled: StateFlow<Boolean> = prefs.recommendRefreshPromptEnabled
    val downloads: StateFlow<Map<String, GalleryDownloadState>> = repository.downloads
    val feedback: StateFlow<FeedbackSnapshot> = repository.feedback
    /** Dedupe settings / pause state (null when dedupe is unavailable). */
    val dedupeSnapshot: StateFlow<DedupeStoreSnapshot?> =
        repository.dedupe?.snapshot ?: MutableStateFlow(null)

    private val _diagnostics = MutableStateFlow(DiagnosticsUiState())
    val diagnostics: StateFlow<DiagnosticsUiState> = _diagnostics.asStateFlow()

    private val _refreshingProfile = MutableStateFlow(false)
    val refreshingProfile: StateFlow<Boolean> = _refreshingProfile.asStateFlow()

    private val _loggingOut = MutableStateFlow(false)
    val loggingOut: StateFlow<Boolean> = _loggingOut.asStateFlow()

    /** One-off snackbar messages. */
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private var profileRefreshRequested = false
    private var clearingCache = false
    private var clearingDownloads = false

    init {
        // Fill in the display name once per signed-in session when it is still empty.
        viewModelScope.launch {
            repository.auth.collect { auth ->
                if (!auth.isLoggedIn) {
                    profileRefreshRequested = false
                } else if (auth.displayName.isNullOrBlank() && !profileRefreshRequested) {
                    profileRefreshRequested = true
                    refreshProfile()
                }
            }
        }
    }

    private suspend fun refreshProfile() {
        _refreshingProfile.value = true
        try {
            runCatching { repository.refreshProfileNow() }
        } finally {
            _refreshingProfile.value = false
        }
    }

    /**
     * Manual retry for the account display name. Runs the same profile fetch as
     * the automatic attempt and reports the outcome through a snackbar:
     * "已获取用户名：X" on success, "未能获取用户名，请检查网络后重试。" otherwise.
     * Taps are ignored while a fetch (automatic or manual) is already running.
     */
    fun retryProfile() {
        if (_refreshingProfile.value) return
        _refreshingProfile.value = true
        viewModelScope.launch {
            try {
                val name = runCatching { repository.refreshProfileNow() }.getOrNull()
                _refreshingProfile.value = false
                val resolved = name?.trim().orEmpty()
                _messages.emit(
                    if (resolved.isNotEmpty()) {
                        "已获取用户名：$resolved"
                    } else {
                        "未能获取用户名，请检查网络后重试。"
                    },
                )
            } catch (e: CancellationException) {
                throw e
            } finally {
                _refreshingProfile.value = false
            }
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        prefs.setThemeMode(mode)
    }

    /** 1.2.2: Material You dynamic color — manual opt-in, default off. */
    fun setDynamicColor(enabled: Boolean) {
        prefs.setDynamicColor(enabled)
    }

    fun updateReaderSettings(settings: ReaderSettings) {
        prefs.setReaderSettings(settings)
    }

    /** 1.2.2: choosing a mode from Settings also counts as answering the first-run prompt. */
    fun setReaderModePrompted(prompted: Boolean) {
        prefs.setReaderModePrompted(prompted)
    }

    /** 基于收藏的推荐总开关；关闭时不生成/展示推荐，其余推荐选项保留用户选择。 */
    fun setRecommendEnabled(enabled: Boolean) {
        prefs.setRecommendEnabled(enabled)
    }

    /** 仅推荐带 language:chinese 标签的作品（按标签判断，不是按界面语言）。 */
    fun setRecommendChineseOnly(chineseOnly: Boolean) {
        prefs.setRecommendChineseOnly(chineseOnly)
    }

    /** 是否允许推荐结果包含 other:ai generated 标签的作品；该标签始终不参与算法。 */
    fun setRecommendAllowAi(allowAi: Boolean) {
        prefs.setRecommendAllowAi(allowAi)
    }

    /** 是否让已收藏作品（含读过的收藏）也能出现在推荐结果里。 */
    fun setRecommendIncludeFavorited(includeFavorited: Boolean) {
        prefs.setRecommendIncludeFavorited(includeFavorited)
    }

    /** 1.2.1: searches with no explicit language default to language:chinese. */
    fun setSearchChineseOnlyByDefault(enabled: Boolean) {
        prefs.setSearchChineseOnlyByDefault(enabled)
    }

    /** 1.3.0: turns the "3 分钟内重复刷新" confirmation prompt on or off. */
    fun setRecommendRefreshPromptEnabled(enabled: Boolean) {
        prefs.setRecommendRefreshPromptEnabled(enabled)
    }

    fun logout() {
        if (_loggingOut.value) return
        _loggingOut.value = true
        viewModelScope.launch {
            try {
                repository.logout()
                _messages.emit("已退出登录")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _messages.emit("退出登录失败：${e.toUserMessage()}")
            } finally {
                _loggingOut.value = false
            }
        }
    }

    fun diagnose() {
        if (_diagnostics.value.loading) return
        _diagnostics.update { it.copy(loading = true, result = null, error = null) }
        viewModelScope.launch {
            try {
                // Manual four-target diagnostic: strictly guest (zero cookies),
                // manual timeouts with one transient retry, never the login client.
                val result = withContext(Dispatchers.IO) {
                    DiagnosticProbe(
                        client = GuestHttp.createManualClient(),
                        startup = false,
                    ).diagnose()
                }
                _diagnostics.update { it.copy(loading = false, result = result, error = null) }
            } catch (e: CancellationException) {
                _diagnostics.update { it.copy(loading = false) }
                throw e
            } catch (e: Throwable) {
                _diagnostics.update {
                    it.copy(loading = false, result = null, error = e.toUserMessage())
                }
            }
        }
    }

    /**
     * 1.2.0: shows a diagnostic produced by the startup check (or another caller)
     * WITHOUT running the probe again. The user can still tap "重新诊断".
     */
    fun applyExternalDiagnostic(result: NetworkDiagnostic) {
        _diagnostics.value = DiagnosticsUiState(loading = false, result = result, error = null)
    }

    /** Manual read-only My Tags import (uses the logged-in client). */
    fun importMyTags() {
        viewModelScope.launch {
            val result = runCatching { repository.importMyTags() }.getOrNull()
            val message = when (result) {
                is MyTagsImportResult.Success -> {
                    val parts = buildList {
                        if (result.watchedCount > 0) add("喜欢 ${result.watchedCount} 个")
                        if (result.hiddenCount > 0) add("不看 ${result.hiddenCount} 个")
                    }
                    if (parts.isEmpty()) "My Tags 已导入（没有可用的喜欢/不看标签）"
                    else "My Tags 已导入：${parts.joinToString("、")}"
                }
                MyTagsImportResult.NotLoggedIn -> "请先登录 E-Hentai 账号再导入 My Tags"
                is MyTagsImportResult.Failure -> result.message
                null -> "My Tags 导入失败，请稍后重试或手动设置标签偏好"
            }
            _messages.emit(message)
        }
    }

    /** Adds or updates a local tag preference (LIKE/HIDE). */
    fun setTagPreference(fullName: String, state: TagPreferenceState) {
        val ok = repository.setTagPreference(fullName, state)
        viewModelScope.launch {
            _messages.emit(
                if (ok) {
                    if (state == TagPreferenceState.LIKE) "已加入喜欢的标签：$fullName"
                    else "已设为不看：$fullName"
                } else {
                    "标签格式无效，请输入 namespace:name（例如 artist:asanagi）"
                },
            )
        }
    }

    fun removeTagPreference(fullName: String) {
        repository.removeTagPreference(fullName)
    }

    /** 1.2 dedupe master switch (search + recommendation folding). */
    fun setDedupeEnabled(enabled: Boolean) {
        repository.dedupe?.setEnabled(enabled)
    }

    /** Whether recommendation generation/live exclusion drops read work groups. */
    fun setDedupeFilterReadGroups(enabled: Boolean) {
        repository.dedupe?.setFilterReadGroups(enabled)
    }

    /** Unblocks every manually blocked work group. */
    fun unblockAllDedupeGroups() {
        val dedupe = repository.dedupe ?: return
        dedupe.snapshot.value.blockedGroupIds.toList().forEach { groupId ->
            dedupe.setBlocked(groupId, false)
        }
    }

    /** Lifts the persisted site-wide pause early (after the user confirms). */
    fun clearDedupePause() {
        repository.dedupe?.clearPause()
    }

    fun clearImageCache() {
        if (clearingCache) return
        clearingCache = true
        viewModelScope.launch {
            try {
                val cleared = withContext(Dispatchers.IO) {
                    runCatching { repository.clearImageCache() }.isSuccess
                }
                _messages.emit(if (cleared) "已清除图片缓存" else "清除图片缓存失败，请稍后重试。")
            } catch (e: CancellationException) {
                throw e
            } finally {
                clearingCache = false
            }
        }
    }

    fun deleteAllDownloads() {
        if (clearingDownloads) return
        clearingDownloads = true
        viewModelScope.launch {
            try {
                val cleared = withContext(Dispatchers.IO) {
                    runCatching { repository.deleteAllDownloads() }.isSuccess
                }
                _messages.emit(if (cleared) "已清除全部本地下载" else "清除本地下载失败，请稍后重试。")
            } catch (e: CancellationException) {
                throw e
            } finally {
                clearingDownloads = false
            }
        }
    }
}
