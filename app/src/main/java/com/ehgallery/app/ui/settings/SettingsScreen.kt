@file:OptIn(
    androidx.compose.foundation.ExperimentalFoundationApi::class,
    androidx.compose.material3.ExperimentalMaterial3Api::class,
)

package com.ehgallery.app.ui.settings

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BrightnessAuto
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Login
import androidx.compose.material.icons.outlined.Logout
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.NetworkCheck
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.ehgallery.app.BuildConfig
import com.ehgallery.app.R
import com.ehgallery.app.core.DiagnosticExplanations
import com.ehgallery.app.data.EhRepository
import com.ehgallery.app.data.dedupe.DedupeSettings
import com.ehgallery.app.data.dedupe.DedupeStoreSnapshot
import com.ehgallery.app.data.local.AppPreferences
import com.ehgallery.app.data.model.AuthState
import com.ehgallery.app.data.model.DiagnosticAdvice
import com.ehgallery.app.data.model.ReaderMode
import com.ehgallery.app.data.model.ReaderSettings
import com.ehgallery.app.data.model.ReadingDirection
import com.ehgallery.app.data.model.RecommendationSettings
import com.ehgallery.app.data.model.ThemeMode
import com.ehgallery.app.data.net.EhUrls
import com.ehgallery.app.ui.UpdateHistory
import com.ehgallery.app.ui.components.AvatarBubble
import com.ehgallery.app.ui.reader.ReaderModeChoiceDialog
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Update
import androidx.compose.material3.OutlinedTextField
import com.ehgallery.app.data.net.diagnostic.NetworkDiagnostic
import com.ehgallery.app.data.net.diagnostic.NetworkTarget
import com.ehgallery.app.data.net.diagnostic.TargetResult
import com.ehgallery.app.data.net.diagnostic.TargetStatus
import com.ehgallery.app.data.recommendation.FeedbackSnapshot
import com.ehgallery.app.data.recommendation.TagPreference
import com.ehgallery.app.data.recommendation.TagPreferenceState
import com.ehgallery.app.data.update.UpdateCheckResult
import com.ehgallery.app.data.update.UpdateManager
import com.ehgallery.app.data.update.UpdateRelease
import com.ehgallery.app.data.update.UpdateState
import com.ehgallery.app.ui.UpdateHistoryEntry

/**
 * Top-level settings destination. The root shows the inline account card and a
 * list of tappable entries; every other section (plus the update history) lives
 * on an in-place sub-page, so the route signature and the shell's bottom
 * navigation stay unchanged. The root [modifier] already carries the bottom
 * navigation-bar padding from the shell, so no bottom bar / extra nav padding
 * is added here; each page header handles status-bar insets.
 */
@Composable
fun SettingsRoute(
    repository: EhRepository,
    prefs: AppPreferences,
    onOpenLogin: () -> Unit,
    updateManager: UpdateManager,
    initialNetworkDiagnostic: NetworkDiagnostic? = null,
    onDiagnosticConsumed: () -> Unit = {},
    /** 1.3.0 pager shell: bumped when the user taps the Settings tab or swipes into it. */
    resetToRootRequest: Int = 0,
    /** 1.3.0 pager shell: true while a settings sub-page is open (disables page swipe). */
    onSubpageChanged: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val vm: SettingsViewModel = viewModel(
        factory = viewModelFactory {
            initializer { SettingsViewModel(repository, prefs) }
        },
    )
    val auth by vm.auth.collectAsStateWithLifecycle()
    val themeMode by vm.themeMode.collectAsStateWithLifecycle()
    val dynamicColor by vm.dynamicColor.collectAsStateWithLifecycle()
    val readerSettings by vm.readerSettings.collectAsStateWithLifecycle()
    val recommendSettings by vm.recommendSettings.collectAsStateWithLifecycle()
    val searchChineseOnlyByDefault by vm.searchChineseOnlyByDefault.collectAsStateWithLifecycle()
    val recommendRefreshPromptEnabled by vm.recommendRefreshPromptEnabled.collectAsStateWithLifecycle()
    val diagnostics by vm.diagnostics.collectAsStateWithLifecycle()
    val downloads by vm.downloads.collectAsStateWithLifecycle()
    val refreshingProfile by vm.refreshingProfile.collectAsStateWithLifecycle()
    val loggingOut by vm.loggingOut.collectAsStateWithLifecycle()
    val feedback by vm.feedback.collectAsStateWithLifecycle()
    val dedupeSnapshot by vm.dedupeSnapshot.collectAsStateWithLifecycle()
    val updateState by updateManager.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showLogoutDialog by remember { mutableStateOf(false) }
    var showClearDownloadsDialog by remember { mutableStateOf(false) }
    var showReaderModeDialog by remember { mutableStateOf(false) }
    // Root vs. in-place sub-page. Stored as the enum name (String) so it
    // survives process death without relying on enum saveability.
    var pageName by rememberSaveable { mutableStateOf(SettingsPage.ROOT.name) }
    // 1.3.0: version requested from 关于与其他 when opening 历史版本; null means
    // "no explicit target" and the current version is expanded by default.
    var updateHistoryTarget by rememberSaveable { mutableStateOf<String?>(null) }
    val page = SettingsPage.entries.firstOrNull { it.name == pageName } ?: SettingsPage.ROOT
    val openPage: (SettingsPage) -> Unit = {
        updateHistoryTarget = null
        pageName = it.name
    }
    val openVersionHistory: (String) -> Unit = { version ->
        updateHistoryTarget = version
        pageName = SettingsPage.UPDATE_HISTORY.name
    }
    val navigateBack: () -> Unit = {
        updateHistoryTarget = null
        pageName = if (page == SettingsPage.UPDATE_HISTORY) {
            SettingsPage.ABOUT_OTHER.name
        } else {
            SettingsPage.ROOT.name
        }
    }
    BackHandler(enabled = page != SettingsPage.ROOT, onBack = navigateBack)

    // 1.3.0: bottom-tab tap / swipe into Settings lands on the root page.
    // Skip while a startup network diagnostic is being handed in (that effect
    // below must be allowed to open the network page).
    LaunchedEffect(resetToRootRequest) {
        if (resetToRootRequest > 0 && initialNetworkDiagnostic == null) {
            pageName = SettingsPage.ROOT.name
            updateHistoryTarget = null
        }
    }
    // Tell the pager shell whether horizontal tab swipes are allowed (disabled
    // on settings sub-pages).
    LaunchedEffect(page) { onSubpageChanged(page != SettingsPage.ROOT) }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { onSubpageChanged(false) }
    }

    // 1.2.0: a network problem found at startup is handed over here. Show the
    // result directly on the network page WITHOUT running the probe again.
    LaunchedEffect(initialNetworkDiagnostic) {
        val incoming = initialNetworkDiagnostic ?: return@LaunchedEffect
        pageName = SettingsPage.NETWORK.name
        vm.applyExternalDiagnostic(incoming)
        onDiagnosticConsumed()
    }

    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val openRegister: () -> Unit = {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(EhUrls.REGISTER)))
        }.onFailure {
            scope.launch {
                snackbarHostState.showSnackbar("无法打开浏览器，请手动访问 forums.e-hentai.org 注册。")
            }
        }
    }

    LaunchedEffect(Unit) {
        vm.messages.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    val downloadCount = downloads.values.count { it.hasDownload }
    val downloadBytes = downloads.values.sumOf { it.bytes }
    val downloadingCount = downloads.values.count { it.isActive }
    val currentVersion = BuildConfig.VERSION_NAME.substringBefore("-debug")
    // 1.3.0: when 关于与其他 opens a version newer than the statically bundled
    // history (a release discovered from GitHub), synthesize its detailed entry
    // from the release notes so the 历史版本 page can expand it.
    val historyReleaseEntry: UpdateHistoryEntry? = run {
        val target = updateHistoryTarget ?: return@run null
        val release = when (val st = updateState) {
            is UpdateState.Available -> st.release
            is UpdateState.Downloading -> st.release
            is UpdateState.ReadyToInstall -> st.release
            is UpdateState.NeedsInstallPermission -> st.release
            is UpdateState.Installing -> st.release
            is UpdateState.Skipped -> st.release
            is UpdateState.Error -> st.release
            else -> null
        }
        if (release != null && release.versionName == target &&
            UpdateHistory.entries.none { it.version == target }
        ) {
            UpdateHistoryEntry(
                version = target,
                notes = UpdateHistory.releaseNotesLines(release.notes),
                summary = emptyList(),
            )
        } else {
            null
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        if (page == SettingsPage.ROOT) {
            SettingsRootPage(
                auth = auth,
                refreshingProfile = refreshingProfile,
                loggingOut = loggingOut,
                onOpenLogin = onOpenLogin,
                onOpenRegister = openRegister,
                onLogout = { showLogoutDialog = true },
                onRetryProfile = vm::retryProfile,
                themeMode = themeMode,
                readerSettings = readerSettings,
                recommendSettings = recommendSettings,
                searchChineseOnlyByDefault = searchChineseOnlyByDefault,
                downloadCount = downloadCount,
                downloadBytes = downloadBytes,
                currentVersion = currentVersion,
                updateState = updateState,
                onOpenPage = openPage,
            )
        } else {
            // `key(page)` gives every sub-page a fresh LazyColumn (fresh scroll
            // position) and drops the previous page's saveable UI state.
            key(page) {
                if (page == SettingsPage.UPDATE_HISTORY) {
                    // 1.3.0: a dedicated LazyColumn so the accordion can scroll to
                    // the version requested from 关于与其他.
                    Column(modifier = Modifier.fillMaxSize()) {
                        SettingsHeader(title = page.title, onBack = navigateBack)
                        UpdateHistoryContent(
                            currentVersion = currentVersion,
                            initialExpandedVersion = updateHistoryTarget,
                            extraEntry = historyReleaseEntry,
                            modifier = Modifier.fillMaxWidth().weight(1f),
                        )
                    }
                } else {
                    SettingsSubPage(title = page.title, onBack = navigateBack) {
                        when (page) {
                            SettingsPage.APPEARANCE -> AppearanceSection(
                                themeMode = themeMode,
                                onSelect = vm::setThemeMode,
                                dynamicColor = dynamicColor,
                                onDynamicColorChange = vm::setDynamicColor,
                            )
                            SettingsPage.READING -> ReadingSection(
                                settings = readerSettings,
                                onUpdate = vm::updateReaderSettings,
                                onRequestModeDialog = { showReaderModeDialog = true },
                            )
                            SettingsPage.RECOMMEND -> RecommendationSection(
                                settings = recommendSettings,
                                feedback = feedback,
                                loggedIn = auth.isLoggedIn,
                                refreshPromptEnabled = recommendRefreshPromptEnabled,
                                onEnabledChange = vm::setRecommendEnabled,
                                onChineseOnlyChange = vm::setRecommendChineseOnly,
                                onAllowAiChange = vm::setRecommendAllowAi,
                                onIncludeFavoritedChange = vm::setRecommendIncludeFavorited,
                                onRefreshPromptChange = vm::setRecommendRefreshPromptEnabled,
                                onImportMyTags = vm::importMyTags,
                                onSetTagPreference = vm::setTagPreference,
                                onRemoveTagPreference = vm::removeTagPreference,
                                dedupeSnapshot = dedupeSnapshot,
                                onDedupeEnabledChange = vm::setDedupeEnabled,
                                onDedupeFilterReadChange = vm::setDedupeFilterReadGroups,
                                onUnblockAllDedupe = vm::unblockAllDedupeGroups,
                                onClearDedupePause = vm::clearDedupePause,
                            )
                            SettingsPage.SEARCH -> SearchSection(
                                chineseOnlyByDefault = searchChineseOnlyByDefault,
                                onChineseOnlyByDefaultChange = vm::setSearchChineseOnlyByDefault,
                            )
                            SettingsPage.NETWORK -> NetworkSection(
                                diagnostics = diagnostics,
                                onDiagnose = vm::diagnose,
                            )
                            SettingsPage.STORAGE -> StorageSection(
                                downloadCount = downloadCount,
                                downloadBytes = downloadBytes,
                                downloadingCount = downloadingCount,
                                onClearCache = vm::clearImageCache,
                                onClearDownloads = { showClearDownloadsDialog = true },
                            )
                            SettingsPage.ABOUT_OTHER -> SettingsSections {
                                UpdateSection(
                                    updateManager = updateManager,
                                    state = updateState,
                                    currentVersion = currentVersion,
                                    onOpenVersionHistory = openVersionHistory,
                                )
                                AboutSection()
                                FeedbackSection(diagnostics = diagnostics.result)
                            }
                            SettingsPage.UPDATE_HISTORY, SettingsPage.ROOT -> Unit
                        }
                    }
                }
            }
        }
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }

    if (showLogoutDialog) {
        AlertDialog(
            onDismissRequest = { if (!loggingOut) showLogoutDialog = false },
            title = { Text("退出登录？") },
            text = {
                Text("退出后将清除本机保存的登录 Cookie 和网页登录状态；本地阅读记录与搜索记录会保留。")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showLogoutDialog = false
                        vm.logout()
                    },
                    enabled = !loggingOut,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) {
                    Text("退出登录")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showLogoutDialog = false },
                    enabled = !loggingOut,
                ) {
                    Text("取消")
                }
            },
        )
    }

    if (showClearDownloadsDialog) {
        val count = downloads.values.count { it.hasDownload }
        val bytes = downloads.values.sumOf { it.bytes }
        val importedCount = downloads.values.count { it.hasDownload && it.imported }
        AlertDialog(
            onDismissRequest = { showClearDownloadsDialog = false },
            title = { Text("清除全部本地下载？") },
            text = {
                Text(
                    "将删除本机保存的全部本地下载（$count 个画廊，约 ${formatBytes(bytes)}）。" +
                        if (importedCount > 0) {
                            "其中 $importedCount 个为本地导入，将一并删除应用内副本及对应阅读记录，不影响原 EHV / 源目录文件；其余画廊删除后需要联网重新加载。不影响登录与站点收藏。"
                        } else {
                            "删除后这些画廊需要联网重新加载；不影响登录、收藏与历史记录。"
                        },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearDownloadsDialog = false
                        vm.deleteAllDownloads()
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) {
                    Text("全部删除")
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDownloadsDialog = false }) {
                    Text("取消")
                }
            },
        )
    }

    if (showReaderModeDialog) {
        ReaderModeChoiceDialog(
            currentMode = readerSettings.mode,
            onSelect = { mode ->
                vm.updateReaderSettings(readerSettings.copy(mode = mode))
                vm.setReaderModePrompted(true)
                showReaderModeDialog = false
            },
            onDismiss = { showReaderModeDialog = false },
        )
    }
}

/** The settings root and every in-place sub-page reachable from it. */
private enum class SettingsPage {
    ROOT,
    APPEARANCE,
    READING,
    SEARCH,
    RECOMMEND,
    NETWORK,
    STORAGE,
    ABOUT_OTHER,
    UPDATE_HISTORY,
}

private val SettingsPage.title: String
    get() = when (this) {
        SettingsPage.ROOT -> "设置"
        SettingsPage.APPEARANCE -> "外观与主题"
        SettingsPage.READING -> "阅读"
        SettingsPage.SEARCH -> "搜索"
        SettingsPage.RECOMMEND -> "推荐"
        SettingsPage.NETWORK -> "网络与连接诊断"
        SettingsPage.STORAGE -> "存储"
        SettingsPage.ABOUT_OTHER -> "关于与其他"
        SettingsPage.UPDATE_HISTORY -> "历史版本"
    }

/** One tappable row on the settings root: icon + title + current-state summary + chevron. */
private data class SettingsNavItem(
    val page: SettingsPage,
    val title: String,
    val icon: ImageVector,
    val summary: String,
)

/**
 * Settings root: the inline account card plus a list of tappable entries.
 * Every other section lives on its own in-place sub-page.
 */
@Composable
private fun SettingsRootPage(
    auth: AuthState,
    refreshingProfile: Boolean,
    loggingOut: Boolean,
    onOpenLogin: () -> Unit,
    onOpenRegister: () -> Unit,
    onLogout: () -> Unit,
    onRetryProfile: () -> Unit,
    themeMode: ThemeMode,
    readerSettings: ReaderSettings,
    recommendSettings: RecommendationSettings,
    searchChineseOnlyByDefault: Boolean,
    downloadCount: Int,
    downloadBytes: Long,
    currentVersion: String,
    updateState: UpdateState,
    onOpenPage: (SettingsPage) -> Unit,
) {
    val appName = stringResource(R.string.app_name)
    val preloadSummary = if (readerSettings.preloadCount == 0) {
        "预加载关闭"
    } else {
        "预加载 ${readerSettings.preloadCount} 张"
    }
    val recommendSummary = if (recommendSettings.enabled) {
                        "已开启 · 固定近期 30 部收藏"
    } else {
        "已关闭"
    }
    val navItems = listOf(
        SettingsNavItem(
            page = SettingsPage.APPEARANCE,
            title = "外观与主题",
            icon = Icons.Outlined.BrightnessAuto,
            summary = "当前主题：${themeMode.label}",
        ),
        SettingsNavItem(
            page = SettingsPage.READING,
            title = "阅读",
            icon = Icons.Outlined.MenuBook,
            summary = "${readerSettings.mode.label} · ${readerSettings.direction.label} · $preloadSummary",
        ),
        SettingsNavItem(
            page = SettingsPage.RECOMMEND,
            title = "推荐",
            icon = Icons.Outlined.AutoAwesome,
            summary = recommendSummary,
        ),
        SettingsNavItem(
            page = SettingsPage.SEARCH,
            title = "搜索",
            icon = Icons.Outlined.Search,
            summary = if (searchChineseOnlyByDefault) "搜索默认仅中文" else "搜索默认不限语言",
        ),
        SettingsNavItem(
            page = SettingsPage.NETWORK,
            title = "网络与连接诊断",
            icon = Icons.Outlined.Wifi,
            summary = "系统 VPN/代理 · 连接诊断",
        ),
        SettingsNavItem(
            page = SettingsPage.STORAGE,
            title = "存储",
            icon = Icons.Outlined.DeleteSweep,
            summary = "本地下载 $downloadCount 个 · ${formatBytes(downloadBytes)}",
        ),
        SettingsNavItem(
            page = SettingsPage.ABOUT_OTHER,
            title = "关于与其他",
            icon = Icons.Outlined.Info,
            summary = "$appName · 当前版本 v$currentVersion · ${updateStateSummary(updateState)}",
        ),
    )
    Column(modifier = Modifier.fillMaxSize()) {
        SettingsHeader(title = "设置", subtitle = "账号、外观、阅读、推荐与更多")
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            item(key = "account") {
                AccountSection(
                    auth = auth,
                    refreshingProfile = refreshingProfile,
                    loggingOut = loggingOut,
                    onOpenLogin = onOpenLogin,
                    onOpenRegister = onOpenRegister,
                    onLogout = onLogout,
                    onRetryProfile = onRetryProfile,
                )
            }
            item(key = "settings_navigation") {
                SettingsNavCard(items = navItems, onOpenPage = onOpenPage)
            }
        }
    }
}

@Composable
private fun SettingsNavCard(
    items: List<SettingsNavItem>,
    onOpenPage: (SettingsPage) -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            items.forEachIndexed { index, item ->
                if (index > 0) {
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                    )
                }
                SettingsNavRow(item = item, onClick = { onOpenPage(item.page) })
            }
        }
    }
}

@Composable
private fun SettingsNavRow(
    item: SettingsNavItem,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = item.icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(19.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = item.summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(8.dp))
        Icon(
            imageVector = Icons.Outlined.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}

/** Shared sub-page shell: header with back arrow + a single scrollable content slot. */
@Composable
private fun SettingsSubPage(
    title: String,
    onBack: () -> Unit,
    content: @Composable () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        SettingsHeader(title = title, onBack = onBack)
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            item(key = "subpage_content") {
                content()
            }
        }
    }
}

/** Stacks several settings cards inside one merged sub-page. */
@Composable
private fun SettingsSections(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(20.dp),
        content = content,
    )
}

/**
 * Page header. The root shows a large title plus a subtitle; sub-pages pass
 * [onBack] to render a back arrow next to the title and no subtitle.
 */
@Composable
private fun SettingsHeader(
    title: String = "设置",
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(
                start = if (onBack != null) 8.dp else 20.dp,
                end = 20.dp,
                top = 10.dp,
                bottom = 6.dp,
            ),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "返回",
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
                Spacer(Modifier.width(4.dp))
            }
            Text(
                text = title,
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        if (!subtitle.isNullOrBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = if (onBack != null) 52.dp else 0.dp),
            )
        }
    }
}

/** A section title with a tinted icon above a rounded card. */
@Composable
internal fun SettingsSection(
    title: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, end = 4.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                content = content,
            )
        }
    }
}

@Composable
private fun AccountSection(
    auth: AuthState,
    refreshingProfile: Boolean,
    loggingOut: Boolean,
    onOpenLogin: () -> Unit,
    onOpenRegister: () -> Unit,
    onLogout: () -> Unit,
    onRetryProfile: () -> Unit,
) {
    SettingsSection(title = "账号", icon = Icons.Outlined.AccountCircle) {
        if (auth.isLoggedIn) {
            val name = auth.displayName?.takeIf { it.isNotBlank() }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AvatarBubble(name = auth.displayName, size = 52.dp)
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    if (name != null) {
                        // Username first: the signed-in account must be identifiable.
                        Text(
                            text = name,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "已登录 E-Hentai（EH）账号 · e-hentai.org",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary,
                            fontWeight = FontWeight.Medium,
                        )
                    } else {
                        // Never fall back to a bare "已登录 e-hentai.org": say whether
                        // the username is still loading or could not be fetched.
                        Text(
                            text = "已登录 E-Hentai（EH）账号",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(2.dp))
                        if (refreshingProfile) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(11.dp),
                                    strokeWidth = 1.5.dp,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = "用户名获取中…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        } else {
                            Text(
                                text = "用户名暂未获取到",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            if (name == null && !refreshingProfile) {
                // Manual retry: fetches the profile again and reports via snackbar.
                Spacer(Modifier.height(6.dp))
                TextButton(
                    onClick = onRetryProfile,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.primary),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text("重新获取用户名", style = MaterialTheme.typography.labelLarge)
                }
            }
            Spacer(Modifier.height(14.dp))
            OutlinedButton(
                onClick = onLogout,
                enabled = !loggingOut,
                modifier = Modifier.fillMaxWidth().height(46.dp),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
            ) {
                if (loggingOut) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("正在退出…", style = MaterialTheme.typography.labelLarge)
                } else {
                    Icon(
                        imageVector = Icons.Outlined.Logout,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("退出登录", style = MaterialTheme.typography.labelLarge)
                }
            }
            Spacer(Modifier.height(12.dp))
            HintRow(
                icon = Icons.Outlined.Security,
                text = "登录的是 E-Hentai（EH）账号；Cookie 经 Android Keystore 加密保存在本机，不会保存密码。",
            )
        } else {
            // Unmistakable identity banner: this app only signs in with an
            // E-Hentai (EH) account, never an account from another website.
            AccountIdentityBanner()
            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AvatarBubble(name = null, size = 52.dp)
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "未登录 E-Hentai（EH）账号",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "登录 E-Hentai（EH）账号后可同步站点收藏夹与备注；阅读记录仅保存在本机。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            Button(
                onClick = onOpenLogin,
                modifier = Modifier.fillMaxWidth().height(46.dp),
                shape = RoundedCornerShape(14.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Login,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text("登录 EH 账号", style = MaterialTheme.typography.labelLarge)
            }
            Spacer(Modifier.height(10.dp))
            OutlinedButton(
                onClick = onOpenRegister,
                modifier = Modifier.fillMaxWidth().height(46.dp),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.PersonAdd,
                    contentDescription = null,
                    modifier = Modifier.size(17.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text("注册 EH 账号", style = MaterialTheme.typography.labelLarge)
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = "没有 EH 账号？注册将用浏览器打开 forums.e-hentai.org 注册页。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            )
            Spacer(Modifier.height(12.dp))
            HintRow(
                icon = Icons.Outlined.Security,
                text = "登录的是 E-Hentai（EH）账号；Cookie 经 Android Keystore 加密保存在本机，不会保存密码。",
            )
        }
    }
}

/**
 * Prominent identity banner shown above the signed-out account state so it is
 * immediately clear that only an E-Hentai (EH) account can be used here.
 */
@Composable
private fun AccountIdentityBanner() {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                imageVector = Icons.Outlined.AccountCircle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.padding(top = 1.dp).size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "E-Hentai（EH）账号登录",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(1.dp))
                Text(
                    text = "不是其他网站账号 · 仅用于 e-hentai.org",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                )
            }
        }
    }
}

@Composable
private fun AppearanceSection(
    themeMode: ThemeMode,
    onSelect: (ThemeMode) -> Unit,
    dynamicColor: Boolean,
    onDynamicColorChange: (Boolean) -> Unit,
) {
    SettingsSection(title = "外观", icon = Icons.Outlined.BrightnessAuto) {
        Text(
            text = "主题",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "选择“跟随系统”时，会随设备的深色模式自动切换。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ThemeMode.entries.forEach { mode ->
                ChoicePill(
                    label = mode.label,
                    selected = themeMode == mode,
                    onClick = { onSelect(mode) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "莫奈取色（跟随壁纸）",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        "默认关闭。开启后使用系统壁纸动态取色（Material You）；关闭时使用 EH Acg 默认暖橙配色。"
                    } else {
                        "需要 Android 12 及以上系统；当前系统版本不支持，仍使用 EH Acg 默认配色。"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(12.dp))
            Switch(
                checked = dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
                onCheckedChange = onDynamicColorChange,
                enabled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
            )
        }
    }
}

@Composable
private fun ReadingSection(
    settings: ReaderSettings,
    onUpdate: (ReaderSettings) -> Unit,
    onRequestModeDialog: () -> Unit,
) {
    SettingsSection(title = "阅读", icon = Icons.Outlined.MenuBook) {
        Text(
            text = "默认阅读模式",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ReaderMode.entries.forEach { mode ->
                ChoicePill(
                    label = mode.label,
                    selected = settings.mode == mode,
                    onClick = { onUpdate(settings.copy(mode = mode)) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        Spacer(Modifier.height(16.dp))
        Text(
            text = "默认翻页方向",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ReadingDirection.entries.forEach { direction ->
                ChoicePill(
                    label = direction.label,
                    selected = settings.direction == direction,
                    onClick = { onUpdate(settings.copy(direction = direction)) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "保持屏幕常亮",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "阅读时不会自动熄屏",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(12.dp))
            Switch(
                checked = settings.keepScreenOn,
                onCheckedChange = { onUpdate(settings.copy(keepScreenOn = it)) },
            )
        }
        Spacer(Modifier.height(16.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "预加载图片",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "阅读时提前加载后续页面的图片，减少翻页黑屏。0 = 关闭，范围 0–30 张，默认 10 张；数值越大越流畅，也越耗流量。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(12.dp))
            Text(
                text = if (settings.preloadCount == 0) "关闭" else "${settings.preloadCount} 张",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Slider(
            value = settings.preloadCount.toFloat(),
            onValueChange = { value ->
                val count = ReaderSettings.clampPreloadCount(value.roundToInt())
                // Always write the rounded value: comparing against the
                // composition-time value could skip a quick drag back to the
                // previously rendered number and persist the wrong count.
                onUpdate(settings.copy(preloadCount = count))
            },
            valueRange = ReaderSettings.MIN_PRELOAD_COUNT.toFloat()..ReaderSettings.MAX_PRELOAD_COUNT.toFloat(),
            steps = ReaderSettings.MAX_PRELOAD_COUNT - ReaderSettings.MIN_PRELOAD_COUNT - 1,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        HintRow(
            icon = Icons.Outlined.Lightbulb,
            text = "阅读模式、翻页方向、常亮可在阅读器菜单临时切换；预加载数量在此调整，立即生效。",
        )
        Spacer(Modifier.height(10.dp))
        TextButton(
            onClick = onRequestModeDialog,
            contentPadding = PaddingValues(horizontal = 2.dp, vertical = 4.dp),
        ) {
            Text("重新选择阅读方式（左右翻页 / 上下滚动）")
        }
    }
}

/**
 * 1.2.1 "搜索" settings: when enabled, searches without an explicit language
 * filter (language = 不限) automatically add language:chinese at query time.
 * Recommendation seed searches keep their own "仅推荐中文" switch.
 */
@Composable
private fun SearchSection(
    chineseOnlyByDefault: Boolean,
    onChineseOnlyByDefaultChange: (Boolean) -> Unit,
) {
    SettingsSection(title = "搜索", icon = Icons.Outlined.Search) {
        RecommendationSwitchRow(
            title = "搜索时默认加上中文筛选",
            description = "开启后，搜索（关键词、标签搜索、首页默认画廊流）在未指定语言时自动加上 language:chinese 筛选，只显示中文作品；在筛选面板选择英文/日文等其它语言时按所选语言搜索。可在筛选面板看到提示；不影响推荐生成（推荐使用自己的“仅推荐中文”开关）。",
            checked = chineseOnlyByDefault,
            onCheckedChange = onChineseOnlyByDefaultChange,
        )
    }
}

@Composable
private fun RecommendationSection(
    settings: RecommendationSettings,
    feedback: FeedbackSnapshot,
    loggedIn: Boolean,
    refreshPromptEnabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    onChineseOnlyChange: (Boolean) -> Unit,
    onAllowAiChange: (Boolean) -> Unit,
    onIncludeFavoritedChange: (Boolean) -> Unit,
    onRefreshPromptChange: (Boolean) -> Unit,
    onImportMyTags: () -> Unit,
    onSetTagPreference: (String, TagPreferenceState) -> Unit,
    onRemoveTagPreference: (String) -> Unit,
    dedupeSnapshot: DedupeStoreSnapshot?,
    onDedupeEnabledChange: (Boolean) -> Unit,
    onDedupeFilterReadChange: (Boolean) -> Unit,
    onUnblockAllDedupe: () -> Unit,
    onClearDedupePause: () -> Unit,
) {
    SettingsSection(title = "推荐", icon = Icons.Outlined.AutoAwesome) {
        RecommendationSwitchRow(
            title = "基于收藏的推荐",
            description = "开启后，搜索首页会用根据最近 30 部收藏的标签偏好生成的推荐替换默认画廊流；搜索与筛选仍照常。默认关闭，需要手动开启。",
            checked = settings.enabled,
            onCheckedChange = onEnabledChange,
        )
        Spacer(Modifier.height(8.dp))
        HintRow(
            icon = Icons.Outlined.Info,
            text = "总开关关闭时不会生成或展示推荐，搜索首页会显示推荐简介卡片与默认画廊流（卡片可关闭，关闭后只显示默认画廊流）；其余选项仍可预先设置，开启后生效。",
        )
        Spacer(Modifier.height(16.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        Spacer(Modifier.height(16.dp))
        RecommendationSwitchRow(
            title = "仅推荐中文",
            description = "开启后只推荐带 language:chinese 标签的作品；没有该标签的中文作品不会出现在推荐里（推荐按标签判断）。",
            checked = settings.chineseOnly,
            onCheckedChange = onChineseOnlyChange,
        )
        Spacer(Modifier.height(16.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        Spacer(Modifier.height(16.dp))
        RecommendationSwitchRow(
            title = "推荐 AI 生成内容",
            description = "只控制推荐结果是否包含带 other:ai generated（AI生成）标签的作品；该标签始终不参与推荐算法（抽样、权重、种子与重合分）。关闭后推荐结果不会包含这类作品。",
            checked = settings.allowAi,
            onCheckedChange = onAllowAiChange,
        )
        Spacer(Modifier.height(16.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        Spacer(Modifier.height(16.dp))
        RecommendationSwitchRow(
            title = "推送已收藏作品",
            description = "关闭时排除已收藏；开启后本次读取到的收藏与本机已知的收藏（含读过的收藏）也可出现在推荐里，未收藏但本地读过的仍排除；更早收藏且已读、又不在读取池/已知收藏内的仍会按已读排除。修改后推荐缓存失效并重新生成。",
            checked = settings.includeFavorited,
            onCheckedChange = onIncludeFavoritedChange,
        )
        Spacer(Modifier.height(16.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        Spacer(Modifier.height(16.dp))
        RecommendationSwitchRow(
            title = "刷新提醒",
            description = "3 分钟内重复点击推荐刷新时会弹窗提醒；关闭后不再弹出，可随时在此重新开启。",
            checked = refreshPromptEnabled,
            onCheckedChange = onRefreshPromptChange,
        )
        Spacer(Modifier.height(16.dp))
        HintRow(
            icon = Icons.Outlined.Info,
            text = "固定使用最近 30 部收藏作为画像样本（按收藏时间从新到旧、时间衰减）；样本数量与抽选方式已移除。",
        )
        Spacer(Modifier.height(16.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        Spacer(Modifier.height(16.dp))
        DedupeSettingsSection(
            snapshot = dedupeSnapshot,
            onEnabledChange = onDedupeEnabledChange,
            onFilterReadChange = onDedupeFilterReadChange,
            onUnblockAll = onUnblockAllDedupe,
            onClearPause = onClearDedupePause,
        )
        Spacer(Modifier.height(16.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        Spacer(Modifier.height(16.dp))
        TagPreferencesSection(
            feedback = feedback,
            loggedIn = loggedIn,
            onImportMyTags = onImportMyTags,
            onSetTagPreference = onSetTagPreference,
            onRemoveTagPreference = onRemoveTagPreference,
        )
        Spacer(Modifier.height(16.dp))
        RecommendationGuide()
    }
}

@Composable
private fun DedupeSettingsSection(
    snapshot: DedupeStoreSnapshot?,
    onEnabledChange: (Boolean) -> Unit,
    onFilterReadChange: (Boolean) -> Unit,
    onUnblockAll: () -> Unit,
    onClearPause: () -> Unit,
) {
    val settings = snapshot?.settings ?: DedupeSettings()
    val now = System.currentTimeMillis()
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "合并重复（去重）",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(8.dp))
        RecommendationSwitchRow(
            title = "合并重复（搜索与推荐）",
            description = "按版本链、主标题与附加信息、作者/社团、分类、页数与已加载封面哈希严格合并；关闭后列表不再折叠、不请求 gdata、也不额外计算封面哈希。",
            checked = settings.enabled,
            onCheckedChange = onEnabledChange,
        )
        Spacer(Modifier.height(10.dp))
        RecommendationSwitchRow(
            title = "推荐中过滤已读作品组",
            description = "开启后，组内任一版本已读即整组不出现在推荐里；关闭后已读作品仍可能被推荐（仍受“推送已收藏作品”等开关影响）。",
            checked = settings.filterReadGroups,
            onCheckedChange = onFilterReadChange,
        )
        val blockedCount = snapshot?.blockedGroupIds?.size ?: 0
        if (blockedCount > 0) {
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "已屏蔽 $blockedCount 个作品组（整组在搜索与推荐中隐藏）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onUnblockAll) {
                    Text("取消全部屏蔽")
                }
            }
        }
        val pauseUntil = snapshot?.pauseUntilMs ?: 0L
        if (pauseUntil > now) {
            Spacer(Modifier.height(8.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = "站点请求已暂停",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                    Spacer(Modifier.height(2.dp))
                    val remainingMinutes = ((pauseUntil - now + 59_999L) / 60_000L).coerceAtLeast(1L)
                    Text(
                        text = (snapshot?.pauseReason.orEmpty().ifBlank { "站点限速或临时封禁" }) +
                            " · 约剩余 $remainingMinutes 分钟",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                    TextButton(onClick = onClearPause) {
                        Text("立即恢复请求")
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = "人工拆分、合并、屏蔽整组在列表卡片的“同作品 N 个版本”入口中操作；屏蔽组始终在搜索与推荐中整组隐藏。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun TagPreferencesSection(
    feedback: FeedbackSnapshot,
    loggedIn: Boolean,
    onImportMyTags: () -> Unit,
    onSetTagPreference: (String, TagPreferenceState) -> Unit,
    onRemoveTagPreference: (String) -> Unit,
) {
    var input by rememberSaveable { mutableStateOf("") }
    var selectedState by rememberSaveable { mutableStateOf(TagPreferenceState.LIKE.name) }
    val preferences = feedback.tagPreferences.sortedBy { it.fullName }
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "标签偏好（冷启动）",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = "没有收藏时，推荐会用这里的标签偏好作为初始画像；“喜欢”用于正向推荐，“不看”会排除带该标签的作品。标签使用 namespace:name 格式，例如 artist:asanagi、parody:blue archive。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("标签（namespace:name）") },
            placeholder = { Text("例如 artist:asanagi") },
        )
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ChoicePill(
                label = "喜欢",
                selected = selectedState == TagPreferenceState.LIKE.name,
                onClick = { selectedState = TagPreferenceState.LIKE.name },
                modifier = Modifier.weight(1f),
            )
            ChoicePill(
                label = "不看",
                selected = selectedState == TagPreferenceState.HIDE.name,
                onClick = { selectedState = TagPreferenceState.HIDE.name },
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            Button(
                onClick = {
                    val value = input.trim()
                    if (value.isNotEmpty()) {
                        onSetTagPreference(
                            value,
                            if (selectedState == TagPreferenceState.LIKE.name) {
                                TagPreferenceState.LIKE
                            } else {
                                TagPreferenceState.HIDE
                            },
                        )
                        input = ""
                    }
                },
                enabled = input.isNotBlank(),
                shape = RoundedCornerShape(12.dp),
            ) {
                Text("添加偏好")
            }
        }
        Spacer(Modifier.height(10.dp))
        if (preferences.isEmpty()) {
            Text(
                text = "还没有标签偏好。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                preferences.forEach { preference ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = preference.fullName,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = (if (preference.state == TagPreferenceState.HIDE) "不看" else "喜欢") +
                                    (if (preference.source.name == "MY_TAGS") " · 来自 My Tags" else " · 本地"),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(
                            onClick = { onRemoveTagPreference(preference.fullName) },
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Delete,
                                contentDescription = "删除 ${preference.fullName}",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        OutlinedButton(
            onClick = onImportMyTags,
            enabled = loggedIn,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.Download,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(if (loggedIn) "从 E-Hentai 导入 My Tags" else "登录后可导入 My Tags")
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = "只读手动导入：使用当前登录 Cookie 读取一次 /mytags 并转换为本地偏好；不会写回站点，也不会定时自动拉取。失败时本地偏好不受影响。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** A settings switch row: title + full (wrapping) explanation on the left, Switch on the right. */
@Composable
private fun RecommendationSwitchRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
    }
}

/**
 * 1.2.0: the long algorithm guide was removed. Only a one-sentence summary
 * remains; per-card hit tags explain each item. 1.3.0: the always-visible
 * refresh warning card was removed in favour of the "刷新提醒" switch, so the
 * guide keeps a short rate-limit reminder instead.
 */
@Composable
private fun RecommendationGuide() {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "推荐说明",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "推荐按你的标签偏好、收藏、浏览与阅读进度在本地排序；每条推荐会显示主要命中的标签。点“不感兴趣”可隐藏整组作品并在当前列表立即重排。推荐生成会读取收藏页并搜索多个标签，请不要频繁刷新，以免触发站点限流或临时封禁。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun NetworkSection(
    diagnostics: DiagnosticsUiState,
    onDiagnose: () -> Unit,
) {
    var showGuide by rememberSaveable { mutableStateOf(false) }
    SettingsSection(title = "网络", icon = Icons.Outlined.Wifi) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Icon(
                imageVector = Icons.Outlined.Public,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                modifier = Modifier.padding(top = 2.dp).size(15.dp),
            )
            Spacer(Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "使用系统 VPN/代理",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "本应用不内置代理。若无法加载封面，请确认 VPN 为全局/VPN 模式（封面域名 ehgt.org、原图域名 *.hath.network 也需走代理）。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        HintRow(
            icon = Icons.Outlined.Info,
            text = "游客模式诊断：不携带任何登录 Cookie、不影响登录状态。检查 e-hentai.org、forums.e-hentai.org、ehgt.org 与真实 *.hath.network 节点（自动发现，不伪造域名）。",
        )
        Spacer(Modifier.height(14.dp))
        OutlinedButton(
            onClick = onDiagnose,
            enabled = !diagnostics.loading,
            modifier = Modifier.fillMaxWidth().height(46.dp),
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
        ) {
            if (diagnostics.loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(8.dp))
                Text("正在诊断…", style = MaterialTheme.typography.labelLarge)
            } else {
                Icon(
                    imageVector = Icons.Outlined.NetworkCheck,
                    contentDescription = null,
                    modifier = Modifier.size(17.dp),
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    text = if (diagnostics.result != null || diagnostics.error != null) "重新诊断" else "连接诊断",
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
        if (diagnostics.loading) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = "正在检查四个目标，请稍候…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val result = diagnostics.result
        if (result != null) {
            Spacer(Modifier.height(12.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
                ) {
                    result.targets.forEachIndexed { index, row ->
                        if (index > 0) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                        }
                        DiagnosticTargetRow(row)
                    }
                }
            }
            val problems = result.targets.filter { it.status != TargetStatus.OK && it.status != TargetStatus.SKIPPED }
            Spacer(Modifier.height(10.dp))
            if (result.timedOut) {
                HintRow(
                    icon = Icons.Outlined.Info,
                    text = "本次诊断超时，未完成全部目标；启动时的异常提示会被放弃。可以点“重新诊断”再试一次。",
                )
            } else if (problems.isEmpty()) {
                HintRow(
                    icon = Icons.Outlined.CheckCircle,
                    text = "没有需要处理的异常。若 App 仍偶发失败，多为出口 IP 被限流或 VPN 瞬断，可参考下方“诊断说明”。",
                )
            } else {
                Text(
                    text = "需要留意",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(6.dp))
                problems.forEach { row ->
                    val advice = row.issue?.let { issue ->
                        when (row.target) {
                            NetworkTarget.SITE -> DiagnosticExplanations.site(issue)
                            NetworkTarget.EHGT, NetworkTarget.HATH -> DiagnosticExplanations.cover(issue)
                            NetworkTarget.FORUMS -> DiagnosticExplanations.site(issue)
                        }
                    }
                    if (advice != null) {
                        DiagnosticAdviceCard(
                            title = "${row.target.label}：${statusLabel(row.status)}",
                            advice = advice,
                        )
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }
        }
        val error = diagnostics.error
        if (error != null) {
            Spacer(Modifier.height(12.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.75f),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ErrorOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(top = 1.dp).size(16.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Surface(
            onClick = { showGuide = !showGuide },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(17.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "诊断说明：含义、常见原因与解决办法",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = if (showGuide) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = if (showGuide) "收起诊断说明" else "展开诊断说明",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (showGuide) {
            Spacer(Modifier.height(8.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    DiagnosticGuide()
                }
            }
        }
    }
}

private fun statusLabel(status: TargetStatus): String = when (status) {
    TargetStatus.OK -> "正常"
    TargetStatus.WARN -> "警告"
    TargetStatus.FAIL -> "失败"
    TargetStatus.SKIPPED -> "未测试"
}

@Composable
private fun statusColor(status: TargetStatus): androidx.compose.ui.graphics.Color = when (status) {
    TargetStatus.OK -> MaterialTheme.colorScheme.primary
    TargetStatus.WARN -> MaterialTheme.colorScheme.tertiary
    TargetStatus.FAIL -> MaterialTheme.colorScheme.error
    TargetStatus.SKIPPED -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
private fun DiagnosticTargetRow(row: TargetResult) {
    val color = statusColor(row.status)
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 9.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = when (row.status) {
                    TargetStatus.OK -> Icons.Outlined.CheckCircle
                    TargetStatus.WARN -> Icons.Outlined.Warning
                    TargetStatus.FAIL -> Icons.Outlined.ErrorOutline
                    TargetStatus.SKIPPED -> Icons.Outlined.Info
                },
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = row.target.label,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = statusLabel(row.status),
                style = MaterialTheme.typography.labelMedium,
                color = color,
            )
        }
        Spacer(Modifier.height(3.dp))
        Text(
            text = row.detail,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val extras = buildList {
            row.hostShown?.takeIf { it.isNotBlank() }?.let { add("节点：$it") }
            if (row.durationMs > 0) add("耗时 ${row.durationMs} ms")
            if (row.retried) add("已自动重试 1 次")
        }
        if (extras.isNotEmpty()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = extras.joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}


@Composable
private fun DiagnosticAdviceCard(
    title: String,
    advice: DiagnosticAdvice,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "含义：${advice.meaning}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (advice.solutions.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "解决办法",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                advice.solutions.forEach { line ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 5.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Text(
                            text = "·",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = line,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DiagnosticGuide() {
    GuideBlock(
        title = "诊断测的是什么",
        lines = listOf(
            "站点可达：请求 https://e-hentai.org/ 首页并解析画廊列表（遵守 3 秒节流；网络类失败会自动重试 1 次）。域名解析、超时、TLS、人机验证、403/429/5xx、限流页、页面解析失败都会显示“不可达”。",
            "封面可达：站点可达后，再请求首页第一张封面的实际图片地址（ehgt.org 或 *.hath.network，可能是非 443 端口）。“站点正常、封面不可达”说明这些域名/端口没走 VPN。",
            "诊断只反映这一次请求。VPN 挂着不代表这一次请求一定成功。",
        ),
    )
    GuideBlock(
        title = "常见原因与解决办法",
        lines = listOf(
            "VPN 是分应用/分流模式，EH Acg 没走 VPN：状态栏有 VPN 图标也可能没覆盖本应用。改全局/VPN 模式，或在分应用代理勾选 EH Acg（调试版 EH Acg Debug）；规则模式把 e-hentai.org、forums.e-hentai.org、ehgt.org、*.hath.network 加入代理。",
            "出口 IP 被 Cloudflare/站点限流或临时封禁（共享 VPN 最常见，时好时坏、换节点就好）：等 1–5 分钟或换节点；用“网页登录”完成验证可改善 Cloudflare；不要连续狂点诊断。",
            "刚连上 VPN、切节点或切换 Wi-Fi/移动数据：等 2–5 秒再重新诊断。",
            "DNS / 私人 DNS / IPv6：关闭“私人 DNS”或设为自动；VPN 的 DNS 改为自动/8.8.8.8；部分节点需要关闭 IPv6（IPv4-only）。",
            "站点自身 5xx 或手机时间不准：用浏览器确认站点状态；打开“自动设置时间”。",
            "用手机浏览器在同一 VPN 下打开 e-hentai.org 对比：浏览器也失败 → 节点/分流问题；浏览器能开而 App 失败 → 查分应用代理，或 App 的请求被风控/限流。",
        ),
    )
    GuideBlock(
        title = "提示文字对照",
        lines = listOf(
            "无法解析域名 → DNS 没解析出来。",
            "连接超时 / 无法连接服务器 / 网络连接失败 → 流量没走通 VPN，或节点不稳。",
            "站点要求完成人机验证 / 访问被拒绝（HTTP 403）/ 5xx → Cloudflare 或出口 IP 风控，或站点故障。",
            "请求过于频繁（HTTP 429）/ 搜索过于频繁 / 打开页面过快 / 临时封禁 / 页面解析失败 → 多半是出口 IP 被限流，或站点返回了非正常页面。",
            "安全连接失败（TLS）→ 系统时间或 VPN 干扰。",
        ),
    )
}

@Composable
private fun GuideBlock(
    title: String,
    lines: List<String>,
) {
    Column(Modifier.fillMaxWidth()) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        lines.forEach { line ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Text(
                    text = "·",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun DiagnosticRow(
    label: String,
    reachable: Boolean,
    detail: String,
) {
    val accent = if (reachable) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Box(
            modifier = Modifier
                .padding(top = 2.dp)
                .size(20.dp)
                .clip(CircleShape)
                .background(accent.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (reachable) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(14.dp),
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (reachable) "正常" else "不可达",
                    style = MaterialTheme.typography.labelSmall,
                    color = accent,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun StorageSection(
    downloadCount: Int,
    downloadBytes: Long,
    downloadingCount: Int,
    onClearCache: () -> Unit,
    onClearDownloads: () -> Unit,
) {
    SettingsSection(title = "存储", icon = Icons.Outlined.DeleteSweep) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "清除图片缓存",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "删除封面与阅读图片的临时缓存（已看过的阅读图会强制落盘以便回看），不影响登录、收藏、历史与本地下载。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(12.dp))
            OutlinedButton(
                onClick = onClearCache,
                modifier = Modifier.height(38.dp),
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
            ) {
                Text("清除", style = MaterialTheme.typography.labelLarge)
            }
        }
        Spacer(Modifier.height(16.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "本地下载",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = if (downloadCount > 0) {
                        "已下载 $downloadCount 个画廊，共 ${formatBytes(downloadBytes)}" +
                            (if (downloadingCount > 0) "，$downloadingCount 个正在下载" else "") +
                            "。已下载页面保存在应用私有目录，可离线阅读，回看不会重新加载。"
                    } else {
                        "还没有本地下载。可在画廊详情页或阅读器右上角菜单中下载本地页面。"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(12.dp))
            OutlinedButton(
                onClick = onClearDownloads,
                enabled = downloadCount > 0,
                modifier = Modifier.height(38.dp),
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
            ) {
                Text("全部删除", style = MaterialTheme.typography.labelLarge)
            }
        }
        Spacer(Modifier.height(12.dp))
        HintRow(
            icon = Icons.Outlined.Lightbulb,
            text = "“清除图片缓存”不会删除本地下载；已下载页面优先从本地读取。未下载的已读页面由图片缓存加速回看。",
        )
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(java.util.Locale.US, "%.0f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format(java.util.Locale.US, "%.1f MB", mb)
    return String.format(java.util.Locale.US, "%.2f GB", mb / 1024.0)
}

/** One-line update status used as part of the "关于与其他" root summary. */
private fun updateStateSummary(state: UpdateState): String = when (state) {
    UpdateState.Idle, UpdateState.Disabled -> "检查更新"
    is UpdateState.Checking -> "正在检查…"
    is UpdateState.Available -> "发现新版本 v${state.release.versionName}"
    is UpdateState.Downloading -> "正在下载 ${((state.progress ?: 0f) * 100).toInt()}%"
    is UpdateState.ReadyToInstall -> "下载完成，待安装"
    is UpdateState.NeedsInstallPermission -> "需要允许安装未知应用"
    is UpdateState.Installing -> "正在安装"
    is UpdateState.UpToDate -> "已是最新版本"
    is UpdateState.Skipped -> "已忽略 v${state.release.versionName}"
    is UpdateState.Error -> "检查/更新失败"
}

@Composable
private fun UpdateSection(
    updateManager: UpdateManager,
    state: UpdateState,
    currentVersion: String,
    onOpenVersionHistory: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    var autoDownload by remember { mutableStateOf(updateManager.autoDownload) }
    var checking by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val disabled = state is UpdateState.Disabled

    DisposableEffect(lifecycleOwner, updateManager) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                scope.launch { updateManager.onResumeAfterInstallPermission() }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    SettingsSection(title = "检查更新", icon = Icons.Outlined.Update) {
        // 1.3.0: 历史版本 now lives inside 关于与其他. Tapping this row opens the
        // accordion with the current version expanded; detailed notes are never
        // rendered inline here.
        UpdateVersionRow(
            title = "历史版本",
            subtitle = "当前版本 v$currentVersion · 查看各版本更新说明",
            onClick = { onOpenVersionHistory(currentVersion) },
        )
        Spacer(Modifier.height(3.dp))
        val lastCheck = updateManager.lastCheckMs
        Text(
            text = if (lastCheck > 0L) {
                "上次检查更新：${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(lastCheck))}"
            } else {
                "尚未检查过更新"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        OutlinedButton(
            onClick = {
                if (checking) return@OutlinedButton
                checking = true
                message = null
                scope.launch {
                    val result = runCatching { updateManager.checkForUpdates(manual = true) }.getOrNull()
                    checking = false
                    message = when (result) {
                        is UpdateCheckResult.UpdateAvailable -> "发现新版本 v${result.release.versionName}"
                        UpdateCheckResult.UpToDate -> "已是最新版本"
                        UpdateCheckResult.Skipped -> "该版本已被忽略，可在下方取消忽略"
                        UpdateCheckResult.Throttled -> "检查太频繁，请稍后再试"
                        UpdateCheckResult.Busy -> "正在下载或安装，请稍候"
                        UpdateCheckResult.Disabled -> "当前构建不启用更新检查（debug 或未配置仓库）"
                        is UpdateCheckResult.Failed -> result.message
                        null -> "检查更新失败，请稍后再试"
                    }
                }
            },
            enabled = !checking && !disabled,
            modifier = Modifier.fillMaxWidth().height(46.dp),
            shape = RoundedCornerShape(14.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
        ) {
            if (checking) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(8.dp))
                Text("正在检查更新…", style = MaterialTheme.typography.labelLarge)
            } else {
                Icon(
                    imageVector = Icons.Outlined.Update,
                    contentDescription = null,
                    modifier = Modifier.size(17.dp),
                )
                Spacer(Modifier.width(7.dp))
                Text("检查更新", style = MaterialTheme.typography.labelLarge)
            }
        }
        message?.let { text ->
            Spacer(Modifier.height(8.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(14.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = "自动下载更新",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "默认关闭。开启后，发现新版本会在后台下载 APK；下载完成仍需你确认并用系统安装器安装（Android 不允许静默安装）。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(12.dp))
            Switch(
                checked = autoDownload,
                onCheckedChange = {
                    autoDownload = it
                    updateManager.setAutoDownload(it)
                },
                enabled = !disabled,
            )
        }
        Spacer(Modifier.height(12.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        Spacer(Modifier.height(12.dp))
        when (state) {
            is UpdateState.Available -> {
                val release = state.release
                // 1.3.0: no release-notes summary here. Only the tappable version
                // row (opens 历史版本 with this version expanded) and the existing
                // action buttons remain.
                UpdateVersionRow(
                    title = "发现新版本 v${release.versionName}",
                    subtitle = "点击查看该版本的详细更新",
                    onClick = { onOpenVersionHistory(release.versionName) },
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = { updateManager.startDownload() },
                        shape = RoundedCornerShape(12.dp),
                    ) { Text("下载并更新") }
                    TextButton(onClick = { updateManager.dismiss() }) { Text("稍后") }
                    TextButton(onClick = { updateManager.skipVersion(release.versionName) }) {
                        Text("忽略此版本")
                    }
                }
            }
            is UpdateState.Downloading -> {
                val percent = ((state.progress ?: 0f) * 100).toInt()
                UpdateVersionRow(
                    title = "新版本 v${state.release.versionName}",
                    subtitle = "正在下载更新：$percent% · 点击查看详细更新",
                    onClick = { onOpenVersionHistory(state.release.versionName) },
                )
                Spacer(Modifier.height(6.dp))
                TextButton(onClick = { updateManager.cancelDownload() }) { Text("取消下载") }
            }
            is UpdateState.ReadyToInstall -> {
                UpdateVersionRow(
                    title = "新版本 v${state.release.versionName}",
                    subtitle = "下载完成，已校验 SHA-256、包名与签名",
                    onClick = { onOpenVersionHistory(state.release.versionName) },
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(
                        onClick = { updateManager.installDownloaded() },
                        shape = RoundedCornerShape(12.dp),
                    ) { Text("安装") }
                    TextButton(onClick = { updateManager.dismiss() }) { Text("稍后") }
                }
            }
            is UpdateState.NeedsInstallPermission -> {
                UpdateVersionRow(
                    title = "新版本 v${state.release.versionName}",
                    subtitle = "需要允许安装未知来源的应用",
                    onClick = { onOpenVersionHistory(state.release.versionName) },
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "已打开系统设置，授权后返回本页会自动重试安装。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(6.dp))
                Button(
                    onClick = { updateManager.installDownloaded() },
                    shape = RoundedCornerShape(12.dp),
                ) { Text("重新尝试安装") }
            }
            is UpdateState.Installing -> {
                UpdateVersionRow(
                    title = "新版本 v${state.release.versionName}",
                    subtitle = "已打开系统安装器",
                    onClick = { onOpenVersionHistory(state.release.versionName) },
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "请在系统界面确认安装。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(6.dp))
                TextButton(onClick = { updateManager.dismiss() }) { Text("关闭") }
            }
            is UpdateState.UpToDate -> Text(
                text = "已是最新版本。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            is UpdateState.Skipped -> {
                UpdateVersionRow(
                    title = "已忽略的新版本 v${state.release.versionName}",
                    subtitle = "点击查看该版本的详细更新",
                    onClick = { onOpenVersionHistory(state.release.versionName) },
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "启动时不再提示该版本。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(6.dp))
                TextButton(onClick = { updateManager.clearSkippedVersion() }) { Text("取消忽略") }
            }
            is UpdateState.Error -> {
                state.release?.let { release ->
                    UpdateVersionRow(
                        title = "新版本 v${release.versionName}",
                        subtitle = "点击查看该版本的详细更新",
                        onClick = { onOpenVersionHistory(release.versionName) },
                    )
                    Spacer(Modifier.height(6.dp))
                }
                if (state.manual) {
                    Text(
                        text = state.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            is UpdateState.Checking -> Text(
                text = "正在检查更新…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            UpdateState.Idle, UpdateState.Disabled -> if (disabled) {
                Text(
                    text = "当前构建不启用更新检查（debug 或未配置仓库）。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        val skipped = updateManager.skippedVersion
        if (skipped != null && state !is UpdateState.Skipped) {
            Spacer(Modifier.height(6.dp))
            TextButton(onClick = { updateManager.clearSkippedVersion() }) {
                Text("清除已忽略版本 v$skipped")
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = "更新来源：GitHub Releases",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * A purely informational, tappable version row on 关于与其他 → 检查更新. Tapping
 * it opens 设置 → 关于与其他 → 历史版本 with that version expanded; no release
 * notes or summary text is rendered here (1.3.0).
 */
@Composable
private fun UpdateVersionRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f), shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(8.dp))
        Icon(
            imageVector = Icons.Outlined.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
}

/**
 * 设置 → 关于与其他 → 历史版本 (1.3.0): newest-first accordion list.
 *
 * - The current version (derived from BuildConfig.VERSION_NAME without "-debug")
 *   is expanded by default; every other row starts collapsed.
 * - At most one row is expanded at a time: opening another version collapses the
 *   previous one, and tapping the expanded row collapses it.
 * - [initialExpandedVersion] is the version requested from 关于与其他. When it
 *   exists in [UpdateHistory.entries] that row is expanded and scrolled to the
 *   top; otherwise the default (current version) applies.
 *
 * Collapsed rows only show the version number, the optional “当前版本” badge and
 * the expand/collapse arrow; detailed notes are composed only while a row is expanded.
 */
@Composable
private fun UpdateHistoryContent(
    currentVersion: String,
    initialExpandedVersion: String? = null,
    extraEntry: UpdateHistoryEntry? = null,
    modifier: Modifier = Modifier,
) {
    // 1.3.0: a remotely discovered newer release can be expanded even though it
    // is not part of the statically bundled history list (prepended as newest).
    val entries = remember(extraEntry) {
        if (extraEntry != null && UpdateHistory.entries.none { it.version == extraEntry.version }) {
            listOf(extraEntry) + UpdateHistory.entries
        } else {
            UpdateHistory.entries
        }
    }
    val defaultExpanded = remember(currentVersion, initialExpandedVersion, extraEntry?.version) {
        initialExpandedVersion?.takeIf { requested -> entries.any { it.version == requested } }
            ?: UpdateHistory.initialExpandedVersionFor(currentVersion, null)
    }
    var expandedVersion by rememberSaveable(currentVersion, initialExpandedVersion, extraEntry?.version) {
        mutableStateOf(defaultExpanded)
    }
    val listState = rememberLazyListState()
    LaunchedEffect(currentVersion, initialExpandedVersion, extraEntry?.version) {
        val index = entries.indexOfFirst { it.version == defaultExpanded }
        if (index > 0) {
            listState.scrollToItem(index)
        }
    }
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        items(
            items = entries,
            key = { entry -> entry.version },
        ) { entry ->
            UpdateHistoryEntryCard(
                entry = entry,
                isCurrent = entry.version == currentVersion,
                expanded = expandedVersion == entry.version,
                onToggle = {
                    expandedVersion = UpdateHistory.toggleExpandedVersion(
                        currentlyExpanded = expandedVersion,
                        clickedVersion = entry.version,
                    )
                },
            )
        }
    }
}

@Composable
private fun UpdateHistoryEntryCard(
    entry: UpdateHistoryEntry,
    isCurrent: Boolean,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            width = 1.dp,
            color = if (expanded) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
            },
        ),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button, onClick = onToggle)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "v${entry.version}",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                )
                if (isCurrent) {
                    Spacer(Modifier.width(8.dp))
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                    ) {
                        Text(
                            text = "当前版本",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                Icon(
                    imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = if (expanded) {
                        "收起 v${entry.version} 的更新内容"
                    } else {
                        "展开 v${entry.version} 的更新内容"
                    },
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
            }
            if (expanded) {
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 14.dp),
                ) {
                    entry.notes.forEach { note ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text(
                                text = "·",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = note,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AboutSection() {
    SettingsSection(title = "关于", icon = Icons.Outlined.Info) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        Brush.linearGradient(
                            listOf(
                                MaterialTheme.colorScheme.primaryContainer,
                                MaterialTheme.colorScheme.secondaryContainer,
                            ),
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.ic_brand_book),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(24.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "版本 ${BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        Spacer(Modifier.height(14.dp))
        Text(
            text = "免责声明",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "本应用是第三方客户端，仅提供访问 e-hentai.org 的界面，不存储、不传播任何内容，与 e-hentai.org 官方无关。应用仅面向 18 岁及以上成年人，请遵守你所在地区的法律法规。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = "参考项目",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "界面与交互参考 EhViewer 开源项目，感谢其作者与贡献者。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        HintRow(
            icon = Icons.Outlined.Security,
            text = "本应用不内置代理，不保存密码；登录 Cookie 使用 Android Keystore 加密保存在本机。",
        )
    }
}

/** A rounded radio-style pill used for theme and reader defaults. */
@Composable
private fun ChoicePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(14.dp)
    val container = if (selected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val contentColor = if (selected) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Box(
        modifier = modifier
            .height(44.dp)
            .clip(shape)
            .background(container)
            .then(
                if (selected) {
                    Modifier.border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f), shape)
                } else {
                    Modifier
                },
            )
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = contentColor,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun HintRow(
    icon: ImageVector,
    text: String,
    modifier: Modifier = Modifier,
) {
    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
            modifier = Modifier.padding(top = 2.dp).size(14.dp),
        )
        Spacer(Modifier.width(7.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
