package com.ehgallery.app.ui.gallery

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.DownloadDone
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.ehgallery.app.data.EhRepository
import com.ehgallery.app.data.download.GalleryDownloadState
import com.ehgallery.app.data.download.downloadKey
import com.ehgallery.app.data.local.AppPreferences
import com.ehgallery.app.data.model.GalleryDetail
import com.ehgallery.app.data.model.GalleryTag
import com.ehgallery.app.data.net.EhUrls
import com.ehgallery.app.ui.components.CategoryBadge
import com.ehgallery.app.ui.components.CoverImage
import com.ehgallery.app.ui.components.ErrorState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Locale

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
    val clipboardManager = LocalClipboardManager.current
    val historyEntry = history.firstOrNull { it.gid == gid && it.token == token }
    val download = downloads[downloadKey(gid, token)]
    var showDeleteDownloadDialog by remember { mutableStateOf(false) }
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
                isLoggedIn = auth.isLoggedIn,
                continuePage = historyEntry?.page,
                tagTranslations = tagTranslations,
                onBack = onBack,
                onRefresh = vm::refresh,
                onRead = { page -> onOpenReader(gid, token, page) },
                onFavorite = {
                    if (auth.isLoggedIn) vm.openFavoriteSheet() else onOpenLogin()
                },
                download = download,
                onDownload = vm::startDownload,
                onCancelDownload = vm::cancelDownload,
                onDeleteDownload = { showDeleteDownloadDialog = true },
                onSearchTag = onSearchTag,
                onSearchUploader = onSearchUploader,
                onCopyTitle = { text, label ->
                    clipboardManager.setText(AnnotatedString(text))
                    scope.launch {
                        snackbarHostState.showSnackbar("已复制$label")
                    }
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
                    "将删除本机保存的 ${download?.downloadedPages ?: 0} 页图片" +
                        (if ((download?.bytes ?: 0L) > 0L) "（约 ${formatBytes(download?.bytes ?: 0L)}）" else "") +
                        "。删除后这些页面需要联网重新加载；不影响站点收藏与历史记录。",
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
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailContent(
    detail: GalleryDetail,
    refreshing: Boolean,
    isLoggedIn: Boolean,
    continuePage: Int?,
    tagTranslations: Map<String, String>,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onRead: (Int) -> Unit,
    onFavorite: () -> Unit,
    download: GalleryDownloadState?,
    onDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onDeleteDownload: () -> Unit,
    onSearchTag: (GalleryTag) -> Unit,
    onSearchUploader: (String) -> Unit,
    onCopyTitle: (text: String, label: String) -> Unit,
    onOpenBrowser: () -> Unit,
) {
    val favorited = detail.favorite?.favorited == true
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding(),
            contentPadding = PaddingValues(bottom = 28.dp),
        ) {
            item(key = "hero") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(300.dp),
                ) {
                    CoverImage(
                        url = detail.thumbUrl,
                        contentDescription = detail.title,
                        modifier = Modifier.fillMaxSize(),
                        shape = RoundedCornerShape(0.dp),
                        contentScale = ContentScale.Crop,
                    )
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .background(
                                Brush.verticalGradient(
                                    listOf(
                                        Color.Transparent,
                                        Color.Transparent,
                                        MaterialTheme.colorScheme.background.copy(alpha = 0.65f),
                                        MaterialTheme.colorScheme.background,
                                    ),
                                ),
                            ),
                    )
                }
            }
            item(key = "body") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Text(
                            text = detail.title,
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = { onCopyTitle(detail.title, "标题") },
                            modifier = Modifier.size(38.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ContentCopy,
                                contentDescription = "复制标题",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    if (detail.titleJpn.isNotBlank()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text(
                                text = detail.titleJpn,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(top = 6.dp),
                            )
                            IconButton(
                                onClick = { onCopyTitle(detail.titleJpn, "日文标题") },
                                modifier = Modifier.size(38.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.ContentCopy,
                                    contentDescription = "复制日文标题",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(17.dp),
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CategoryBadge(detail.category)
                        if (detail.rating > 0.0) {
                            val ratingText = buildString {
                                append(String.format(Locale.US, "%.2f", detail.rating))
                                detail.ratingCount?.takeIf { it > 0 }?.let { append(" · $it 人评分") }
                            }
                            MetaPill(
                                text = ratingText,
                                icon = Icons.Rounded.Star,
                                iconTint = Color(0xFFD99A3F),
                            )
                        }
                        if (detail.pages > 0) MetaPill("${detail.pages} 页")
                        if (detail.language.isNotBlank()) MetaPill(detail.language)
                        if (detail.fileSize.isNotBlank()) MetaPill(detail.fileSize)
                        if (detail.posted.isNotBlank()) MetaPill(detail.posted)
                        if (detail.uploader.isNotBlank()) {
                            // 1.2.1: tapping the uploader opens their homepage
                            // (all galleries filtered by this uploader).
                            MetaPill(
                                text = "上传者 · ${detail.uploader}",
                                icon = Icons.Outlined.Person,
                                trailingIcon = Icons.Outlined.ChevronRight,
                                onClick = { onSearchUploader(detail.uploader) },
                            )
                        }
                        if (detail.favoriteCount != null) MetaPill("已被收藏 ${detail.favoriteCount} 次")
                    }

                    Spacer(Modifier.height(18.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(
                            // "继续阅读" restores the latest reading-history page
                            // inside the reader (-1), so the saved page is read at
                            // the moment the reader opens and cannot be a stale
                            // value captured by the detail screen. Without history
                            // this is simply "开始阅读" from page 0.
                            onClick = {
                                if (continuePage != null) {
                                    // -1: restore the latest saved page inside the
                                    // reader (same convention as the reader route's
                                    // default `page` argument).
                                    onRead(-1)
                                } else {
                                    onRead(0)
                                }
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
                            onClick = onFavorite,
                            modifier = Modifier.height(52.dp),
                            shape = RoundedCornerShape(16.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp),
                            colors = if (favorited) {
                                ButtonDefaults.filledTonalButtonColors(
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                            } else {
                                ButtonDefaults.filledTonalButtonColors()
                            },
                        ) {
                            Icon(
                                imageVector = if (favorited) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder,
                                contentDescription = null,
                                modifier = Modifier.size(19.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (favorited) "已收藏" else "收藏",
                                maxLines = 1,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }

                    // Always available: start over from the first page without
                    // deleting the saved progress (the reader records the new
                    // page as the user reads).
                    TextButton(
                        onClick = { onRead(0) },
                        contentPadding = PaddingValues(horizontal = 2.dp, vertical = 2.dp),
                        modifier = Modifier.padding(top = 2.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.MenuBook,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("从头观看", style = MaterialTheme.typography.labelLarge)
                    }

                    if (detail.pages > 0 || download != null) {
                        Spacer(Modifier.height(12.dp))
                        DownloadCard(
                            detail = detail,
                            download = download,
                            onDownload = onDownload,
                            onCancel = onCancelDownload,
                            onDelete = onDeleteDownload,
                        )
                    }

                    TextButton(
                        onClick = onOpenBrowser,
                        contentPadding = PaddingValues(horizontal = 2.dp, vertical = 4.dp),
                        modifier = Modifier.padding(top = 2.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("在浏览器中打开", style = MaterialTheme.typography.labelMedium)
                    }

                    if (detail.tags.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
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
                        val grouped = detail.tags.groupBy { it.namespace }
                        grouped.forEach { (namespace, tags) ->
                            Column(Modifier.padding(top = 12.dp)) {
                                // Group heading is Chinese only (no small English
                                // namespace subtitle).
                                Text(
                                    text = namespaceLabel(namespace),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Spacer(Modifier.height(6.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    tags.forEach { tag ->
                                        Surface(
                                            onClick = { onSearchTag(tag) },
                                            shape = RoundedCornerShape(10.dp),
                                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        ) {
                                            Text(
                                                // Chinese name when the local tag
                                                // database has one, otherwise the
                                                // original English tag name.
                                                text = tagTranslations[tag.fullName] ?: tag.name,
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircleOverlayButton(
                icon = Icons.AutoMirrored.Outlined.ArrowBack,
                contentDescription = "返回",
                onClick = onBack,
            )
            CircleOverlayButton(
                icon = Icons.Outlined.Refresh,
                contentDescription = "刷新画廊信息",
                onClick = onRefresh,
                showSpinner = refreshing,
            )
        }
    }
}

/**
 * Offline download control on the gallery detail screen. Shows progress while
 * downloading and lets the user resume/cancel/delete local copies.
 */
@Composable
private fun DownloadCard(
    detail: GalleryDetail,
    download: GalleryDownloadState?,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
) {
    val total = download?.totalPages?.takeIf { it > 0 } ?: detail.pages
    val done = download?.downloadedPages ?: 0
    val failed = download?.failedPages ?: 0
    val bytes = download?.bytes ?: 0L
    val active = download?.isActive == true
    val complete = download != null && download.isComplete
    val partial = !active && !complete && done > 0
    val errorText = download?.error.orEmpty()
    // No pages and no meta yet (e.g. the first detail request failed): the
    // entry now stays in the state map, so surface the failure and a retry.
    val failedState = download != null && !active && !complete && !partial && errorText.isNotBlank()
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 0.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
            ) {
                Icon(
                    imageVector = if (complete) Icons.Outlined.DownloadDone else Icons.Outlined.Download,
                    contentDescription = null,
                    tint = when {
                        complete -> MaterialTheme.colorScheme.primary
                        failedState -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .size(20.dp),
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = when {
                            active -> "正在下载 $done / $total 页"
                            complete -> "已下载 · 共 $done 页"
                            partial -> "已下载 $done / $total 页（未完成）"
                            failedState -> "下载失败"
                            else -> "下载本地"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    val statusText: String? = when {
                        active -> buildString {
                            append("已保存 ${formatBytes(bytes)}")
                            if (failed > 0) append(" · $failed 页失败，完成后可再次继续重试")
                        }
                        complete -> "${formatBytes(bytes)} · 可离线阅读"
                        partial -> buildString {
                            append("${formatBytes(bytes)} · 可继续下载剩余页面")
                            if (failed > 0) append("（上次 $failed 页失败）")
                        }
                        failedState -> errorText
                        else -> null
                    }
                    if (!statusText.isNullOrBlank()) {
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (failedState) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    // PARTIAL/failed downloads that still have pages keep their
                    // size/resume hint above; show the concrete error below it.
                    if (errorText.isNotBlank() && !active && !failedState) {
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = errorText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (active) {
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(
                    progress = { download?.fraction ?: 0f },
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                )
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(
                        onClick = onCancel,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    ) {
                        Text("取消下载")
                    }
                }
            } else {
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (partial || failedState) {
                        TextButton(
                            onClick = onDelete,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        ) {
                            Text("删除")
                        }
                        Spacer(Modifier.width(6.dp))
                    }
                    when {
                        complete -> TextButton(
                            onClick = onDelete,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        ) {
                            Text("删除下载")
                        }
                        else -> FilledTonalButton(
                            onClick = onDownload,
                            modifier = Modifier.height(38.dp),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Download,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                // A plain cancelled partial download can simply be
                                // resumed; only failures are phrased as a retry.
                                text = when {
                                    failedState || (partial && errorText.isNotBlank()) -> "重试下载"
                                    partial -> "继续下载"
                                    else -> "下载本地"
                                },
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.0f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
    return String.format(Locale.US, "%.2f GB", mb / 1024.0)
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
private fun CircleOverlayButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    showSpinner: Boolean = false,
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = Color.Black.copy(alpha = 0.42f),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
        modifier = Modifier.size(46.dp),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (showSpinner) {
                CircularProgressIndicator(
                    color = Color(0xFFFFC66D),
                    strokeWidth = 2.2.dp,
                    modifier = Modifier.size(20.dp),
                )
            } else {
                Icon(
                    imageVector = icon,
                    contentDescription = contentDescription,
                    tint = Color.White,
                    modifier = Modifier.size(22.dp),
                )
            }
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
                // Local pages exist even though the site is unreachable: let the
                // user read them offline explicitly (no automatic navigation, so
                // coming back from the reader stays on this screen).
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

private fun namespaceLabel(namespace: String): String = when (namespace.lowercase(Locale.US)) {
    "language" -> "语言"
    "parody" -> "原作"
    "character" -> "角色"
    // Labels follow the bundled tag database (EhTagTranslation) namespaces.
    "artist" -> "艺术家"
    "group", "circle" -> "团队"
    "cosplayer" -> "Coser"
    "female" -> "女性"
    "male" -> "男性"
    "mixed" -> "混合"
    "other" -> "其他"
    "location" -> "地点"
    "reclass" -> "重新分类"
    "temp" -> "临时标签"
    // Never surface an English namespace heading; unknown/future namespaces are
    // grouped under a Chinese fallback.
    else -> "其他"
}
