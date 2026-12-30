@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.ehgallery.app.ui.gallery

import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.DownloadDone
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import coil.compose.SubcomposeAsyncImage
import coil.compose.SubcomposeAsyncImageContent
import coil.request.ImageRequest
import coil.size.Size
import com.ehgallery.app.data.EhRepository
import com.ehgallery.app.data.download.GalleryDownloadState
import com.ehgallery.app.data.download.downloadKey
import com.ehgallery.app.data.local.AppPreferences
import com.ehgallery.app.data.model.GalleryDetail
import com.ehgallery.app.data.model.GalleryCategory
import com.ehgallery.app.data.model.GalleryItem
import com.ehgallery.app.data.model.GalleryPageRef
import com.ehgallery.app.data.model.GalleryTag
import com.ehgallery.app.data.net.EhUrls
import com.ehgallery.app.ui.components.CoverImage
import com.ehgallery.app.ui.components.ErrorState
import com.ehgallery.app.ui.components.ThumbCropTransformation
import com.ehgallery.app.ui.components.categoryAccent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

/** Tag namespaces shown in the header (团队 / 作者) instead of the tag list. */
private val HEADER_GROUP_NAMESPACES = setOf("group", "circle")
private val HEADER_ARTIST_NAMESPACES = setOf("artist", "a")

/** Namespaces not shown in the flat tag list: language + header team/artist. */
private val EXCLUDED_TAG_NAMESPACES = setOf("language", "group", "circle", "artist", "a")

@Composable
fun GalleryDetailRoute(
    repository: EhRepository,
    prefs: AppPreferences,
    gid: Long,
    token: String,
    onBack: () -> Unit,
    onOpenReader: (gid: Long, token: String, page: Int) -> Unit,
    onOpenOfflineReader: (gid: Long, token: String) -> Unit,
    onOpenLogin: () -> Unit,
    onSearchTag: (GalleryTag) -> Unit,
    /** 1.2.1: opens the uploader homepage filtered to [uploader]. */
    onSearchUploader: (String) -> Unit,
    /** 1.2.2: opens another gallery (similar recommendations). */
    onOpenGallery: (GalleryItem) -> Unit,
) {
    val vm: GalleryDetailViewModel = viewModel(
        key = "gallery-$gid-$token",
        factory = viewModelFactory {
            initializer { GalleryDetailViewModel(repository, prefs, gid, token) }
        },
    )
    val state by vm.state.collectAsStateWithLifecycle()
    val auth by repository.auth.collectAsStateWithLifecycle()
    val history by repository.readingHistory.collectAsStateWithLifecycle()
    val downloads by repository.downloads.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    // 1.2.2: platform ClipboardManager + Toast (Compose LocalClipboardManager copy was unreliable).
    val clipboard = remember(context) { context.getSystemService(ClipboardManager::class.java) }
    val historyEntry = history.firstOrNull { it.gid == gid && it.token == token }
    val download = downloads[downloadKey(gid, token)]
    var showDeleteDownloadDialog by remember { mutableStateOf(false) }
    var showDownloadDialog by remember { mutableStateOf(false) }
    var showCopyHint by remember { mutableStateOf(false) }
    // 1.2.2: one-time small guide for the top-bar one-click copy button.
    // Keyed on Unit: persisting the flag must not restart this effect (which
    // would cancel the 6s auto-hide delay and leave the hint visible).
    LaunchedEffect(Unit) {
        if (!prefs.detailCopyHintShown.value) {
            showCopyHint = true
            delay(6000)
            showCopyHint = false
            // Persist only after the hint ran its course, so a config change
            // mid-hint does not lose it permanently; manual close/copy persists
            // immediately below.
            prefs.setDetailCopyHintShown(true)
        }
    }
    // Chinese tag names come from the bundled tag database (no network). Map is
    // keyed by GalleryTag.fullName; untranslated tags are simply absent and the
    // chip falls back to the original English name.
    var tagTranslations by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    val detailTags = state.detail?.tags
    LaunchedEffect(detailTags) {
        val tags = detailTags.orEmpty()
        if (tags.isEmpty()) {
            tagTranslations = emptyMap()
            return@LaunchedEffect
        }
        tagTranslations = try {
            repository.tagTranslations(tags)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // A missing/corrupt bundled database must never break the detail
            // page; English tag names remain readable.
            emptyMap()
        }
    }

    LaunchedEffect(auth.isLoggedIn) {
        vm.onAuthChanged(auth.isLoggedIn)
    }

    LaunchedEffect(Unit) {
        vm.events.collect { event ->
            when (event) {
                is GalleryDetailEvent.Message -> {
                    scope.launch { snackbarHostState.showSnackbar(event.text) }
                }
                is GalleryDetailEvent.MessageAndOpenLogin -> {
                    scope.launch { snackbarHostState.showSnackbar(event.text) }
                    onOpenLogin()
                }
            }
        }
    }

    // 1.2.2: local page files (downloaded) used as detail thumbnail previews.
    val localPagePaths: Map<Int, String> = remember(download?.isComplete, download?.downloadedPages, state.detail?.pages) {
        if (download?.isComplete != true) return@remember emptyMap()
        val meta = repository.downloadMeta(gid, token) ?: return@remember emptyMap()
        buildMap {
            for (index in meta.pageFiles.keys) {
                repository.localPagePath(gid, token, index)?.let { put(index, it) }
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        val detail = state.detail
        when {
            detail == null && state.error != null -> {
                // When the detail request failed but local pages exist, offer a
                // manual offline entry. Never auto-navigate: returning from the
                // reader would otherwise bounce straight back into it.
                val localMeta = repository.downloadMeta(gid, token)
                    ?.takeIf { it.pageFiles.isNotEmpty() }
                DetailErrorScreen(
                    message = state.error.orEmpty(),
                    onBack = onBack,
                    onRetry = vm::retry,
                    onLogin = onOpenLogin,
                    offlinePageCount = localMeta?.pageFiles?.size,
                    onOpenOfflineReader = localMeta?.let {
                        { onOpenOfflineReader(gid, token) }
                    },
                )
            }
            detail == null -> DetailLoadingScreen(onBack = onBack)
            else -> DetailContent(
                detail = detail,
                refreshing = state.refreshing,
                download = download,
                showCopyHint = showCopyHint,
                onDismissCopyHint = {
        showCopyHint = false
        prefs.setDetailCopyHintShown(true)
    },
                continuePage = historyEntry?.page,
                tagTranslations = tagTranslations,
                thumbRefs = state.thumbRefs,
                thumbLoading = state.thumbLoading,
                thumbError = state.thumbError,
                similar = state.similar,
                similarLoading = state.similarLoading,
                localPagePaths = localPagePaths,
                onBack = onBack,
                onRefresh = vm::refresh,
                onRead = { page -> onOpenReader(gid, token, page) },
                onFavorite = {
                    if (auth.isLoggedIn) vm.openFavoriteSheet() else onOpenLogin()
                },
                onDownloadClick = { showDownloadDialog = true },
                onLoadNextThumbChunk = vm::loadNextThumbChunk,
                onOpenSimilar = onOpenGallery,
                onSearchTag = onSearchTag,
                onSearchUploader = onSearchUploader,
                onCopyTitle = { text, label ->
                    showCopyHint = false
                    prefs.setDetailCopyHintShown(true)
                    val ok = runCatching {
                        clipboard?.setPrimaryClip(ClipData.newPlainText(label, text))
                    }.isSuccess
                    val message = if (ok) "已复制$label" else "复制失败"
                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                    scope.launch { snackbarHostState.showSnackbar(message) }
                },
                onOpenBrowser = {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(EhUrls.galleryUrl(gid, token))))
                    }.onFailure {
                        scope.launch { snackbarHostState.showSnackbar("没有可用的浏览器来打开此链接。") }
                    }
                },
            )
        }
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
        )
    }

    val detail = state.detail
    if (detail != null) {
        FavoriteSheet(
            sheet = state.sheet,
            galleryTitle = detail.title,
            onDismiss = vm::dismissFavoriteSheet,
            onSelectCategory = vm::selectSheetCategory,
            onNoteChange = vm::onSheetNoteChange,
            onSave = vm::saveFavorite,
            onRemove = vm::removeFavoriteFromSheet,
        )
    }

    if (showDeleteDownloadDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDownloadDialog = false },
            title = { Text("删除本地下载？") },
            text = {
                Text(
                    "将删除本机保存的 ${download?.downloadedPages ?: 0} 页图片。" +
                        "删除后这些页面需要联网重新加载；不影响站点收藏与历史记录。",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteDownloadDialog = false
                        vm.deleteDownload()
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) {
                    Text("删除")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDownloadDialog = false }) {
                    Text("取消")
                }
            },
        )
    }

    // 1.2.2: download confirmation / progress / manage dialogs. The download
    // size is shown ONLY in the confirmation dialog; the page itself never
    // displays it.
    if (showDownloadDialog && detail != null) {
        val active = download?.isActive == true
        val complete = download != null && download.isComplete
        val done = download?.downloadedPages ?: 0
        val total = download?.totalPages?.takeIf { it > 0 } ?: detail.pages
        val partial = !active && !complete && done > 0
        val errorText = download?.error.orEmpty()
        val failedState = download != null && !active && !complete && !partial && errorText.isNotBlank()
        when {
            active -> AlertDialog(
                onDismissRequest = { showDownloadDialog = false },
                title = { Text("正在下载") },
                text = {
                    Column {
                        Text("已下载 $done / $total 页")
                        Spacer(Modifier.height(10.dp))
                        LinearProgressIndicator(
                            progress = { download?.fraction ?: 0f },
                            modifier = Modifier.fillMaxWidth(),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.surfaceVariant,
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        showDownloadDialog = false
                        vm.cancelDownload()
                    }) { Text("取消下载") }
                },
                dismissButton = {
                    TextButton(onClick = { showDownloadDialog = false }) { Text("关闭") }
                },
            )
            complete -> AlertDialog(
                onDismissRequest = { showDownloadDialog = false },
                title = { Text("已下载") },
                text = { Text("已下载 · 共 $done 页，可离线阅读。") },
                confirmButton = {
                    TextButton(
                        onClick = {
                            showDownloadDialog = false
                            showDeleteDownloadDialog = true
                        },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) { Text("删除下载") }
                },
                dismissButton = {
                    TextButton(onClick = { showDownloadDialog = false }) { Text("关闭") }
                },
            )
            else -> {
                val sizeText = detail.fileSize.takeIf { it.isNotBlank() }
                    ?.let { "预计约 $it" }
                    ?: "大小以实际下载为准"
                AlertDialog(
                    onDismissRequest = { showDownloadDialog = false },
                    title = { Text(if (partial || failedState) "继续下载" else "下载本地") },
                    text = {
                        Column {
                            Text("共 $total 页 · $sizeText")
                            if (partial) {
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    "已下载 $done / $total 页，继续下载剩余页面。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (failedState && errorText.isNotBlank()) {
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    "上次下载失败：$errorText",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "下载后可离线阅读；过程中可在顶栏查看进度或取消。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            showDownloadDialog = false
                            vm.startDownload()
                        }) { Text(if (partial || failedState) "继续下载" else "开始下载") }
                    },
                    dismissButton = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (partial || failedState) {
                                TextButton(
                                    onClick = {
                                        showDownloadDialog = false
                                        showDeleteDownloadDialog = true
                                    },
                                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                                ) { Text("删除") }
                            }
                            TextButton(onClick = { showDownloadDialog = false }) { Text("取消") }
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun DetailContent(
    detail: GalleryDetail,
    refreshing: Boolean,
    download: GalleryDownloadState?,
    showCopyHint: Boolean,
    onDismissCopyHint: () -> Unit,
    continuePage: Int?,
    tagTranslations: Map<String, String>,
    thumbRefs: Map<Int, GalleryPageRef>,
    thumbLoading: Boolean,
    thumbError: String?,
    similar: List<GalleryItem>,
    similarLoading: Boolean,
    localPagePaths: Map<Int, String>,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onRead: (Int) -> Unit,
    onFavorite: () -> Unit,
    onDownloadClick: () -> Unit,
    onLoadNextThumbChunk: () -> Unit,
    onOpenSimilar: (GalleryItem) -> Unit,
    onSearchTag: (GalleryTag) -> Unit,
    onSearchUploader: (String) -> Unit,
    onCopyTitle: (text: String, label: String) -> Unit,
    onOpenBrowser: () -> Unit,
) {
    val favorited = detail.favorite?.favorited == true
    var titleExpanded by remember(detail.gid) { mutableStateOf(false) }
    var titleOverflow by remember(detail.gid) { mutableStateOf(false) }
    // Keep the collapsed header (title + author chips + uploader) within the
    // 152dp cover height even with Android's larger font scales: reduce the
    // collapsed title lines only when the system font is scaled up. Expanding
    // still shows the full title regardless of the limit.
    val fontScale = LocalDensity.current.fontScale
    val collapsedTitleLines = when {
        fontScale >= 1.35f -> 1
        fontScale >= 1.1f -> 2
        else -> 3
    }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val showBackToTop by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 600
        }
    }
    val groupTags = detail.tags.filter { it.namespace.lowercase(Locale.US) in HEADER_GROUP_NAMESPACES }
    val artistTags = detail.tags.filter { it.namespace.lowercase(Locale.US) in HEADER_ARTIST_NAMESPACES }
    val flatTags = detail.tags.filter { it.namespace.lowercase(Locale.US) !in EXCLUDED_TAG_NAMESPACES }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding(),
            contentPadding = PaddingValues(bottom = 96.dp),
        ) {
            item(key = "topbar") {
                Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "返回",
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = { onCopyTitle(detail.title, "标题") }) {
                        Icon(
                            imageVector = Icons.Outlined.ContentCopy,
                            contentDescription = "复制标题",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                    IconButton(onClick = onRefresh) {
                        if (refreshing) {
                            CircularProgressIndicator(
                                color = MaterialTheme.colorScheme.primary,
                                strokeWidth = 2.2.dp,
                                modifier = Modifier.size(20.dp),
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Outlined.Refresh,
                                contentDescription = "刷新画廊信息",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(21.dp),
                            )
                        }
                    }
                    IconButton(onClick = onFavorite) {
                        Icon(
                            imageVector = if (favorited) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder,
                            contentDescription = if (favorited) "已收藏，点击管理收藏" else "收藏",
                            tint = if (favorited) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    IconButton(onClick = onDownloadClick) {
                        val active = download?.isActive == true
                        val complete = download != null && download.isComplete
                        if (active) {
                            CircularProgressIndicator(
                                color = MaterialTheme.colorScheme.primary,
                                strokeWidth = 2.2.dp,
                                modifier = Modifier.size(20.dp),
                            )
                        } else {
                            Icon(
                                imageVector = if (complete) Icons.Outlined.DownloadDone else Icons.Outlined.Download,
                                contentDescription = if (complete) "已下载，点击管理" else "下载本地",
                                tint = if (complete) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(21.dp),
                            )
                        }
                    }
                }
                if (showCopyHint) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 20.dp, end = 12.dp, top = 2.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "点复制图标一键复制标题 · 长按标题可选择文字",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                                IconButton(onClick = onDismissCopyHint, modifier = Modifier.size(28.dp)) {
                                    Icon(
                                        imageVector = Icons.Outlined.Close,
                                        contentDescription = "关闭提示",
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                            }
                        }
                    }
                }
                }
            }

            item(key = "header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .padding(top = 4.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    CoverImage(
                        url = detail.thumbUrl,
                        contentDescription = detail.title,
                        modifier = Modifier
                            .width(100.dp)
                            .height(152.dp)
                            .shadow(6.dp, RoundedCornerShape(14.dp)),
                        shape = RoundedCornerShape(14.dp),
                        contentScale = ContentScale.Crop,
                    )
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        // 1.2.2: compact 3-line title; expandable on demand. The
                        // collapsed header (title + author chips + uploader) stays
                        // within the cover height (152dp).
                        // 1.2.2: long-press the title to select text (one-click
                        // copy remains in the top bar with a small guide hint).
                        SelectionContainer {
                            Text(
                                text = detail.title,
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontSize = 16.sp,
                                    lineHeight = 21.sp,
                                    fontWeight = FontWeight.Bold,
                                ),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = if (titleExpanded) Int.MAX_VALUE else collapsedTitleLines,
                                overflow = TextOverflow.Ellipsis,
                                onTextLayout = { result ->
                                    if (!titleExpanded) titleOverflow = result.hasVisualOverflow
                                },
                            )
                        }
                        if (titleOverflow || titleExpanded) {
                            Text(
                                text = if (titleExpanded) "收起" else "展开",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .clickable { titleExpanded = !titleExpanded }
                                    .padding(vertical = 2.dp),
                            )
                        }
                        if (groupTags.isNotEmpty() || artistTags.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            // No "团队/作者" text labels; compact chips in one
                            // horizontally scrollable row (each opens its own page).
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                groupTags.forEach { tag ->
                                    HeaderLinkChip(
                                        text = tagTranslations[tag.fullName] ?: tag.name,
                                        onClick = { onSearchTag(tag) },
                                    )
                                }
                                artistTags.forEach { tag ->
                                    HeaderLinkChip(
                                        text = tagTranslations[tag.fullName] ?: tag.name,
                                        onClick = { onSearchTag(tag) },
                                    )
                                }
                            }
                        }
                        if (detail.uploader.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                    .clickable { onSearchUploader(detail.uploader) }
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Person,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(13.dp),
                                )
                                Spacer(Modifier.width(3.dp))
                                Text(
                                    text = "上传者 · ${detail.uploader}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.width(2.dp))
                                Icon(
                                    imageVector = Icons.Outlined.ChevronRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }
                    }
                }
            }

            item(key = "meta") {
                Column(modifier = Modifier.padding(horizontal = 20.dp)) {
                    Spacer(Modifier.height(14.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CategoryMetaPill(detail.category)
                        if (detail.rating > 0.0) {
                            // 1.2.2: rating score only — the rater count is not shown.
                            MetaPill(
                                text = String.format(Locale.US, "%.2f", detail.rating),
                                icon = Icons.Rounded.Star,
                                iconTint = Color(0xFFD99A3F),
                            )
                        }
                        if (detail.pages > 0) MetaPill("${detail.pages} 页")
                        if (detail.favoriteCount != null) MetaPill("已被收藏 ${detail.favoriteCount} 次")
                    }

                    Spacer(Modifier.height(16.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(
                            onClick = {
                                if (continuePage != null) onRead(-1) else onRead(0)
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(52.dp),
                            shape = RoundedCornerShape(16.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.MenuBook,
                                contentDescription = null,
                                modifier = Modifier.size(19.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = if (continuePage != null) "继续阅读 · 第 ${continuePage + 1} 页" else "开始阅读",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        FilledTonalButton(
                            onClick = { onRead(0) },
                            modifier = Modifier.height(52.dp),
                            shape = RoundedCornerShape(16.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.MenuBook,
                                contentDescription = null,
                                modifier = Modifier.size(19.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "从头观看",
                                maxLines = 1,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }

                    TextButton(
                        onClick = onOpenBrowser,
                        contentPadding = PaddingValues(horizontal = 2.dp, vertical = 4.dp),
                        modifier = Modifier.padding(top = 4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("在浏览器中打开", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            if (flatTags.isNotEmpty()) {
                item(key = "tags") {
                    Column(modifier = Modifier.padding(horizontal = 20.dp).padding(top = 10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "标签",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = "点击标签可搜索同标签画廊",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            flatTags.forEach { tag ->
                                // 1.2.2: plain clickable Box (no Material minimum 48dp
                                // touch-target padding) so rows stay compact.
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                        .clickable { onSearchTag(tag) }
                                        .padding(horizontal = 10.dp, vertical = 5.dp),
                                ) {
                                    Text(
                                        text = tagTranslations[tag.fullName] ?: tag.name,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (detail.pages > 0) {
                item(key = "thumbnails") {
                    ThumbnailStrip(
                        totalPages = detail.pages,
                        thumbRefs = thumbRefs,
                        localPagePaths = localPagePaths,
                        loading = thumbLoading,
                        error = thumbError,
                        onLoadNextChunk = onLoadNextThumbChunk,
                        onOpenPage = { index -> onRead(index) },
                    )
                }
            }

            if (similarLoading || similar.isNotEmpty()) {
                item(key = "similar") {
                    SimilarSection(
                        items = similar,
                        loading = similarLoading,
                        onOpen = onOpenSimilar,
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = showBackToTop,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(16.dp),
        ) {
            Surface(
                onClick = {
                    scope.launch { listState.animateScrollToItem(0) }
                },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                shadowElevation = 6.dp,
                modifier = Modifier.size(46.dp),
            ) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Outlined.ArrowUpward,
                        contentDescription = "回到顶部",
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun HeaderLinkChip(text: String, onClick: () -> Unit) {
    // Compact clickable row (no Material minimum 48dp height) to keep the header
    // aligned and within the cover height.
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Icon(
            imageVector = Icons.Outlined.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(13.dp),
        )
    }
}

/** Category pill matching [MetaPill]'s exact height/padding/typography. */
@Composable
private fun CategoryMetaPill(category: GalleryCategory?) {
    if (category == null) return
    val accent = categoryAccent(category)
    Surface(
        shape = RoundedCornerShape(11.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(accent),
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = category.label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun ThumbnailStrip(
    totalPages: Int,
    thumbRefs: Map<Int, GalleryPageRef>,
    localPagePaths: Map<Int, String>,
    loading: Boolean,
    error: String?,
    onLoadNextChunk: () -> Unit,
    onOpenPage: (Int) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val rowState = rememberLazyListState()
    val loadedIndexes = remember(thumbRefs, localPagePaths, totalPages) {
        (0 until totalPages).filter { thumbRefs.containsKey(it) || localPagePaths.containsKey(it) }
    }
    val hasUnloaded = loadedIndexes.size < totalPages
    val nearEnd by remember(totalPages, thumbRefs.size) {
        derivedStateOf {
            val last = rowState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            last >= thumbRefs.size - 3
        }
    }
    LaunchedEffect(nearEnd, loading, error, hasUnloaded, expanded) {
        if (!expanded && nearEnd && hasUnloaded && !loading && error == null) onLoadNextChunk()
    }
    // Expanded view: if nothing is loaded yet, fetch the first chunk.
    LaunchedEffect(expanded, loadedIndexes.isEmpty(), loading, error) {
        if (expanded && loadedIndexes.isEmpty() && !loading && error == null) onLoadNextChunk()
    }
    Column(modifier = Modifier.fillMaxWidth().padding(top = 18.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "缩略图",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "共 $totalPages 页",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (expanded) "收起" else "展开",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Icon(
                    imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = if (expanded) "收起缩略图" else "展开缩略图",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        if (!expanded) {
            // Collapsed: compact horizontal strip (auto-loads next chunks near the end).
            LazyRow(
                state = rowState,
                contentPadding = PaddingValues(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                items(totalPages, key = { it }) { index ->
                    PageThumb(
                        index = index,
                        thumbRef = thumbRefs[index],
                        localPath = localPagePaths[index],
                        onClick = { onOpenPage(index) },
                        modifier = Modifier.width(76.dp).height(106.dp),
                    )
                }
                if (error != null) {
                    item(key = "thumb_retry") {
                        Surface(
                            onClick = onLoadNextChunk,
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.width(76.dp).height(106.dp),
                        ) {
                            Box(Modifier.fillMaxSize().padding(6.dp), contentAlignment = Alignment.Center) {
                                Text(
                                    text = "加载失败\n点击重试",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error,
                                    maxLines = 2,
                                )
                            }
                        }
                    }
                }
            }
        } else {
            // Expanded: a 4-column grid that grows downward; long galleries can
            // load the next 20-page chunk with one tap (no long horizontal drag).
            Column(modifier = Modifier.padding(horizontal = 20.dp)) {
                loadedIndexes.chunked(4).forEach { rowIndexes ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        rowIndexes.forEach { index ->
                            PageThumb(
                                index = index,
                                thumbRef = thumbRefs[index],
                                localPath = localPagePaths[index],
                                onClick = { onOpenPage(index) },
                                modifier = Modifier.weight(1f).aspectRatio(0.72f),
                            )
                        }
                        repeat(4 - rowIndexes.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
                when {
                    error != null -> TextButton(
                        onClick = onLoadNextChunk,
                        contentPadding = PaddingValues(horizontal = 2.dp, vertical = 4.dp),
                    ) { Text("缩略图加载失败，点击重试") }
                    loading -> Row(
                        modifier = Modifier.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "正在加载更多缩略图…",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    hasUnloaded -> TextButton(
                        onClick = onLoadNextChunk,
                        contentPadding = PaddingValues(horizontal = 2.dp, vertical = 4.dp),
                    ) { Text("加载更多缩略图（已显示 ${loadedIndexes.size} / $totalPages 页）") }
                }
            }
        }
    }
}

@Composable
private fun PageThumb(
    index: Int,
    thumbRef: GalleryPageRef?,
    localPath: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val thumbUrl = thumbRef?.thumbUrl.orEmpty()
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier,
    ) {
        Box(Modifier.fillMaxSize()) {
            when {
                localPath != null -> SubcomposeAsyncImage(
                    model = ImageRequest.Builder(LocalContext.current)
                        .data(File(localPath))
                        .crossfade(120)
                        .build(),
                    contentDescription = "第 ${index + 1} 页缩略图",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                    loading = { ThumbPlaceholder() },
                    error = { ThumbPlaceholder() },
                    success = { SubcomposeAsyncImageContent() },
                )
                thumbUrl.isNotBlank() -> SubcomposeAsyncImage(
                    // 1.2.2: sprite sheets — crop this page's slice from the
                    // shared preview sprite (original size so CSS px offsets match).
                    model = ImageRequest.Builder(LocalContext.current)
                        .data(thumbUrl)
                        .size(Size.ORIGINAL)
                        .transformations(
                            ThumbCropTransformation(
                                offsetX = thumbRef?.thumbOffsetX ?: 0,
                                offsetY = thumbRef?.thumbOffsetY ?: 0,
                                width = thumbRef?.thumbWidth ?: 0,
                                height = thumbRef?.thumbHeight ?: 0,
                            ),
                        )
                        .crossfade(120)
                        .build(),
                    contentDescription = "第 ${index + 1} 页缩略图",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                    loading = { ThumbPlaceholder() },
                    error = { ThumbPlaceholder() },
                    success = { SubcomposeAsyncImageContent() },
                )
                else -> ThumbPlaceholder()
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(4.dp)
                    .background(Color.Black.copy(alpha = 0.62f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 5.dp, vertical = 1.dp),
            ) {
                Text(
                    text = "${index + 1}",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                )
            }
        }
    }
}

@Composable
private fun ThumbPlaceholder() {
    Box(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Outlined.Image,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun SimilarSection(
    items: List<GalleryItem>,
    loading: Boolean,
    onOpen: (GalleryItem) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(top = 20.dp)) {
        Text(
            text = "相似推荐",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 20.dp),
        )
        Spacer(Modifier.height(10.dp))
        if (loading && items.isEmpty()) {
            Column {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    items(5) {
                        Box(
                            modifier = Modifier
                                .width(108.dp)
                                .height(150.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "正在加载相似推荐…",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
            }
        } else {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                items(items, key = { it.gid }) { item ->
                    SimilarCard(item = item, onClick = { onOpen(item) })
                }
            }
        }
    }
}

@Composable
private fun SimilarCard(item: GalleryItem, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .width(108.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
    ) {
        CoverImage(
            url = item.thumbUrl,
            contentDescription = item.title,
            modifier = Modifier.width(108.dp).height(150.dp),
            shape = RoundedCornerShape(12.dp),
            contentScale = ContentScale.Crop,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = item.title,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(2.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (item.rating > 0.0) {
                Icon(
                    imageVector = Icons.Rounded.Star,
                    contentDescription = null,
                    tint = Color(0xFFD99A3F),
                    modifier = Modifier.size(12.dp),
                )
                Spacer(Modifier.width(2.dp))
                Text(
                    text = String.format(Locale.US, "%.1f", item.rating),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (item.pages > 0) {
                Spacer(Modifier.width(4.dp))
                Text(
                    text = "· ${item.pages} 页",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun MetaPill(
    text: String,
    icon: ImageVector? = null,
    iconTint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    trailingIcon: ImageVector? = null,
    onClick: (() -> Unit)? = null,
) {
    val content: @Composable () -> Unit = {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(4.dp))
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
            if (trailingIcon != null) {
                Spacer(Modifier.width(2.dp))
                Icon(
                    imageVector = trailingIcon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(15.dp),
                )
            }
        }
    }
    if (onClick != null) {
        Surface(
            onClick = onClick,
            shape = RoundedCornerShape(11.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            content()
        }
    } else {
        Surface(
            shape = RoundedCornerShape(11.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            content()
        }
    }
}

@Composable
private fun DetailLoadingScreen(onBack: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Column(
            modifier = Modifier.align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            CircularProgressIndicator(
                color = MaterialTheme.colorScheme.primary,
                strokeWidth = 2.5.dp,
                modifier = Modifier.size(30.dp),
            )
            Text(
                text = "正在加载画廊…",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 14.dp),
            )
        }
        Surface(
            onClick = onBack,
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .padding(12.dp)
                .size(44.dp),
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = "返回",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

@Composable
private fun DetailErrorScreen(
    message: String,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onLogin: (() -> Unit)? = null,
    offlinePageCount: Int? = null,
    onOpenOfflineReader: (() -> Unit)? = null,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                ErrorState(
                    title = "无法加载画廊",
                    message = message,
                    onRetry = onRetry,
                )
                if (onOpenOfflineReader != null) {
                    Button(
                        onClick = onOpenOfflineReader,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.padding(top = 4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.DownloadDone,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("离线阅读（已下载）", fontWeight = FontWeight.SemiBold)
                    }
                    if (offlinePageCount != null && offlinePageCount > 0) {
                        Text(
                            text = "已下载 $offlinePageCount 页，可直接离线阅读",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
                if (onLogin != null) {
                    TextButton(onClick = onLogin) {
                        Text("去登录")
                    }
                }
            }
        }
        Surface(
            onClick = onBack,
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .padding(12.dp)
                .size(44.dp),
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = "返回",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}
