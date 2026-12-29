package com.ehgallery.app.ui.history

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.DownloadDone
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.ehgallery.app.core.NetworkStatus
import com.ehgallery.app.data.EhRepository
import com.ehgallery.app.data.download.DownloadStatus
import com.ehgallery.app.data.download.GalleryDownloadState
import com.ehgallery.app.data.local.AppPreferences
import com.ehgallery.app.data.model.ReadingHistoryEntry
import com.ehgallery.app.ui.components.CoverImage
import com.ehgallery.app.ui.components.EmptyState
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Top-level "history & downloads" page with two segments: reading progress and
 * offline downloads. Search history moved inline to the search screen in 1.1.
 *
 * [modifier] already contains the shell's bottom-bar padding; the header handles
 * status-bar insets. Both list scroll positions are remembered across tab
 * switches.
 *
 * Entry rule shared by reading records and downloads:
 *  - online -> open the gallery detail page ([onOpenGallery]);
 *  - offline with local pages -> open the reader directly in offline mode
 *    ([onOpenOfflineReader]); reading records pass their saved page, downloads
 *    pass -1 so the reader restores history/the first downloaded page;
 *  - offline without local pages -> stay here and show a bottom snackbar.
 */
@Composable
fun HistoryRoute(
    repository: EhRepository,
    prefs: AppPreferences,
    onOpenGallery: (gid: Long, token: String) -> Unit,
    onOpenOfflineReader: (gid: Long, token: String, page: Int) -> Unit,
    onOpenSearch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val vm: HistoryViewModel = viewModel(
        factory = viewModelFactory {
            initializer { HistoryViewModel(repository, prefs) }
        },
    )
    val readingHistory by vm.readingHistory.collectAsStateWithLifecycle()
    val downloads by vm.downloads.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    var selectedTab by rememberSaveable { mutableStateOf(0) }
    val readingListState = rememberLazyListState()
    val downloadListState = rememberLazyListState()
    var pendingClearReading by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<GalleryDownloadState?>(null) }

    // Newest activity first; an active job keeps bumping updatedAt as pages are
    // saved so it stays on top until the user cancels/finishes it.
    val downloadList = remember(downloads) {
        downloads.values.sortedWith(
            compareByDescending<GalleryDownloadState> { it.updatedAt }
                .thenBy { it.displayTitle },
        )
    }

    val showMessage: (String) -> Unit = { message ->
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message)
        }
    }

    // Same entry rule for reading records and downloaded items.
    val openEntry: (gid: Long, token: String, page: Int) -> Unit = { gid, token, page ->
        when {
            NetworkStatus.isOnline(context) -> onOpenGallery(gid, token)
            vm.hasOfflineDownload(gid, token) -> onOpenOfflineReader(gid, token, page)
            else -> showMessage("当前无网络，且该画廊没有本地下载")
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 4.dp),
            ) {
                Text(
                    text = "历史与下载",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "继续上次的阅读，管理本地下载",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            HistoryTabs(
                selectedTab = selectedTab,
                readingCount = readingHistory.size,
                downloadCount = downloadList.size,
                onSelect = { selectedTab = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
            )
            Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                if (selectedTab == 0) {
                    ReadingHistoryContent(
                        entries = readingHistory,
                        listState = readingListState,
                        onOpen = { entry -> openEntry(entry.gid, entry.token, entry.page) },
                        onDelete = { entry ->
                            vm.removeReading(entry.gid, entry.token)
                            showMessage("已删除阅读记录")
                        },
                        onClear = { pendingClearReading = true },
                        onGoSearch = onOpenSearch,
                    )
                } else {
                    DownloadsContent(
                        downloads = downloadList,
                        listState = downloadListState,
                        onOpen = { state -> openEntry(state.gid, state.token, -1) },
                        onCancel = { state ->
                            vm.cancelDownload(state.gid, state.token)
                            showMessage(
                                if (state.hasDownload) {
                                    "已取消下载，已保存的页面仍可离线阅读"
                                } else {
                                    "已取消下载"
                                },
                            )
                        },
                        onResume = { state -> vm.resumeDownload(state) },
                        onDelete = { state -> pendingDelete = state },
                        onGoSearch = onOpenSearch,
                    )
                }
            }
        }
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 16.dp, vertical = 12.dp),
        )
    }

    if (pendingClearReading) {
        ClearHistoryDialog(
            title = "清空阅读记录？",
            message = "将删除全部阅读进度，此操作无法撤销。",
            onConfirm = {
                vm.clearReading()
                pendingClearReading = false
                showMessage("已清空阅读记录")
            },
            onDismiss = { pendingClearReading = false },
        )
    }

    pendingDelete?.let { state ->
        DeleteDownloadDialog(
            state = state,
            onConfirm = {
                vm.deleteDownload(state.gid, state.token)
                pendingDelete = null
                showMessage("已删除本地下载")
            },
            onDismiss = { pendingDelete = null },
        )
    }
}

@Composable
private fun HistoryTabs(
    selectedTab: Int,
    readingCount: Int,
    downloadCount: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp)
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            HistoryTab(
                label = "阅读记录",
                icon = Icons.Outlined.MenuBook,
                count = readingCount,
                selected = selectedTab == 0,
                onClick = { onSelect(0) },
                modifier = Modifier.weight(1f),
            )
            HistoryTab(
                label = "下载",
                icon = Icons.Outlined.Download,
                count = downloadCount,
                selected = selectedTab == 1,
                onClick = { onSelect(1) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun HistoryTab(
    label: String,
    icon: ImageVector,
    count: Int,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(14.dp)
    val contentColor = if (selected) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(
        modifier = modifier
            .height(42.dp)
            .clip(shape)
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .selectable(selected = selected, onClick = onClick, role = Role.Tab),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = contentColor,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
        )
        if (count > 0) {
            Spacer(Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(
                        if (selected) {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHighest
                        },
                    )
                    .padding(horizontal = 6.dp, vertical = 1.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = count.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    color = contentColor,
                )
            }
        }
    }
}

@Composable
private fun ReadingHistoryContent(
    entries: List<ReadingHistoryEntry>,
    listState: LazyListState,
    onOpen: (ReadingHistoryEntry) -> Unit,
    onDelete: (ReadingHistoryEntry) -> Unit,
    onClear: () -> Unit,
    onGoSearch: () -> Unit,
) {
    if (entries.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            EmptyState(
                icon = Icons.Outlined.MenuBook,
                title = "还没有阅读记录",
                message = "打开画廊开始阅读后，这里会记录你的阅读进度，方便随时继续。",
                actionLabel = "去搜索",
                onAction = onGoSearch,
            )
        }
    } else {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "reading-header") {
                HistoryListHeader(countLabel = "共 ${entries.size} 条阅读记录", onClear = onClear)
            }
            items(
                items = entries,
                key = { entry -> "${entry.gid}/${entry.token}" },
            ) { entry ->
                ReadingHistoryCard(
                    entry = entry,
                    onOpen = { onOpen(entry) },
                    onDelete = { onDelete(entry) },
                )
            }
        }
    }
}

@Composable
private fun HistoryListHeader(
    countLabel: String,
    onClear: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 4.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = countLabel,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(
            onClick = onClear,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
        ) {
            Icon(
                imageVector = Icons.Outlined.DeleteSweep,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text("清空", style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun ReadingHistoryCard(
    entry: ReadingHistoryEntry,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
) {
    val shape = RoundedCornerShape(20.dp)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .clickable(onClick = onOpen)
                .padding(start = 10.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CoverImage(
                url = entry.thumbUrl,
                contentDescription = entry.title,
                modifier = Modifier.width(60.dp).height(84.dp),
                shape = RoundedCornerShape(12.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f).padding(vertical = 1.dp)) {
                Text(
                    text = entry.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "第 ${entry.page + 1} / ${entry.totalPages} 页",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = "·",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = formatHistoryTime(entry.updatedAt),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.height(8.dp))
                val progress = entry.progress.coerceIn(0f, 1f)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(progress)
                            .height(3.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(MaterialTheme.colorScheme.primary),
                    )
                }
            }
            Spacer(Modifier.width(2.dp))
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Outlined.DeleteOutline,
                    contentDescription = "删除这条阅读记录",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun DownloadsContent(
    downloads: List<GalleryDownloadState>,
    listState: LazyListState,
    onOpen: (GalleryDownloadState) -> Unit,
    onCancel: (GalleryDownloadState) -> Unit,
    onResume: (GalleryDownloadState) -> Unit,
    onDelete: (GalleryDownloadState) -> Unit,
    onGoSearch: () -> Unit,
) {
    if (downloads.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            EmptyState(
                icon = Icons.Outlined.Download,
                title = "还没有本地下载",
                message = "在画廊详情页或阅读器右上角菜单点击“下载本地”后，会出现在这里",
                actionLabel = "去搜索",
                onAction = onGoSearch,
            )
        }
    } else {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "download-header") {
                DownloadListHeader(
                    count = downloads.size,
                    totalBytes = downloads.sumOf { it.bytes },
                )
            }
            items(
                items = downloads,
                key = { state -> state.key },
            ) { state ->
                DownloadCard(
                    state = state,
                    onOpen = { onOpen(state) },
                    onCancel = { onCancel(state) },
                    onResume = { onResume(state) },
                    onDelete = { onDelete(state) },
                )
            }
        }
    }
}

@Composable
private fun DownloadListHeader(
    count: Int,
    totalBytes: Long,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 4.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (totalBytes > 0L) {
                "共 $count 个本地下载 · 占用 ${formatBytes(totalBytes)}"
            } else {
                "共 $count 个本地下载"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun DownloadCard(
    state: GalleryDownloadState,
    onOpen: () -> Unit,
    onCancel: () -> Unit,
    onResume: () -> Unit,
    onDelete: () -> Unit,
) {
    val shape = RoundedCornerShape(20.dp)
    val title = state.displayTitle
    val active = state.isActive
    val complete = state.status == DownloadStatus.COMPLETED
    val hasProblem = !complete && (state.failedPages > 0 || !state.error.isNullOrBlank())
    val accent = when {
        active || complete -> MaterialTheme.colorScheme.primary
        hasProblem -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val showProgress = !complete && (active || state.totalPages > 0)
    val meta = buildString {
        if (state.bytes > 0L) append("占用 ${formatBytes(state.bytes)}")
        if (state.updatedAt > 0L) {
            if (isNotEmpty()) append(" · ")
            append(formatHistoryTime(state.updatedAt))
        }
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpen)
                    .padding(start = 10.dp, top = 10.dp, bottom = 8.dp, end = 12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                CoverImage(
                    url = state.thumbUrl,
                    contentDescription = title,
                    modifier = Modifier.width(60.dp).height(84.dp),
                    shape = RoundedCornerShape(12.dp),
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f).padding(top = 1.dp)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = if (complete) {
                                Icons.Outlined.DownloadDone
                            } else {
                                Icons.Outlined.Download
                            },
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = downloadStatusText(state),
                            style = MaterialTheme.typography.labelMedium,
                            color = accent,
                            fontWeight = if (active || complete) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (meta.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = meta,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (!state.error.isNullOrBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = state.error.orEmpty(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (showProgress) {
                if (active && state.totalPages <= 0) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp)
                            .height(4.dp),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    )
                } else {
                    LinearProgressIndicator(
                        progress = { state.fraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp)
                            .height(4.dp),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    )
                }
                Spacer(Modifier.height(2.dp))
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 8.dp, bottom = 6.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (active) {
                    TextButton(
                        onClick = onCancel,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    ) {
                        Text("取消")
                    }
                } else {
                    if (!complete) {
                        FilledTonalButton(
                            onClick = onResume,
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
                                text = "继续下载",
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                        Spacer(Modifier.width(4.dp))
                    }
                    TextButton(
                        onClick = onDelete,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("删除", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
}

/** Short status line for a download card, e.g. "正在下载 3 / 10 页". */
private fun downloadStatusText(state: GalleryDownloadState): String = when (state.status) {
    DownloadStatus.DOWNLOADING -> if (state.totalPages > 0) {
        "正在下载 ${state.downloadedPages} / ${state.totalPages} 页"
    } else {
        "正在准备下载…"
    }
    DownloadStatus.COMPLETED -> "已完成 ${state.downloadedPages} 页"
    DownloadStatus.PARTIAL -> when {
        state.totalPages > 0 && state.downloadedPages > 0 -> buildString {
            append("已下载 ${state.downloadedPages} / ${state.totalPages} 页")
            if (state.failedPages > 0) append(" · ${state.failedPages} 页失败")
        }
        state.totalPages > 0 -> buildString {
            append("尚未下载 · 共 ${state.totalPages} 页")
            if (state.failedPages > 0) append(" · ${state.failedPages} 页失败")
        }
        state.downloadedPages > 0 -> buildString {
            append("已下载 ${state.downloadedPages} 页")
            if (state.failedPages > 0) append(" · ${state.failedPages} 页失败")
        }
        state.failedPages > 0 -> "下载失败 · ${state.failedPages} 页失败"
        else -> "等待下载"
    }
    DownloadStatus.IDLE -> if (state.totalPages > 0) {
        "等待下载 · 共 ${state.totalPages} 页"
    } else {
        "等待下载"
    }
}

@Composable
private fun DeleteDownloadDialog(
    state: GalleryDownloadState,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val title = state.displayTitle
    val sizePart = if (state.bytes > 0L) "，占用 ${formatBytes(state.bytes)}" else ""
    val message = "将删除《$title》的本地下载（已保存 ${state.downloadedPages} 页$sizePart）。" +
        "此操作不会影响站点收藏与阅读记录，且无法撤销。"
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("删除本地下载？") },
        text = { Text(message) },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) {
                Text("删除")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
    )
}

@Composable
private fun ClearHistoryDialog(
    title: String,
    message: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) {
                Text("清空")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
    )
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.0f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
    return String.format(Locale.US, "%.2f GB", mb / 1024.0)
}
