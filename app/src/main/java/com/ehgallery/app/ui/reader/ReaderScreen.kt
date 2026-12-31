@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.ehgallery.app.ui.reader

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.DownloadDone
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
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
import com.ehgallery.app.data.model.ReaderMode
import com.ehgallery.app.data.model.ReaderSettings
import com.ehgallery.app.data.model.ReadingDirection
import com.ehgallery.app.ui.gallery.FavoriteSheet
import com.ehgallery.app.ui.components.ThumbCropTransformation
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

private val ReaderBg = Color.Black
private val ReaderAmber = Color(0xFFFFC66D)
private val ReaderCream = Color(0xFFF7EFE3)
private val ReaderMuted = Color(0xFFB9B2A7)
private const val READER_CHROME_AUTO_HIDE_MS = 2200L

@Composable
fun ReaderRoute(
    repository: EhRepository,
    prefs: AppPreferences,
    gid: Long,
    token: String,
    startPage: Int,
    onBack: () -> Unit,
    onOpenLogin: () -> Unit,
    offlineDirect: Boolean = false,
) {
    val vm: ReaderViewModel = viewModel(
        key = "reader-$gid-$token",
        factory = viewModelFactory {
            initializer {
                ReaderViewModel(repository, prefs, gid, token, startPage, offlineDirect)
            }
        },
    )
    val ui by vm.state.collectAsStateWithLifecycle()
    val settings by prefs.readerSettings.collectAsStateWithLifecycle()
    val auth by repository.auth.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    val view = LocalView.current
    val activity = remember(view) { view.context.findReaderActivity() }
    var chromeVisible by remember { mutableStateOf(true) }
    var menuExpanded by remember { mutableStateOf(false) }
    var scrubbing by remember { mutableStateOf(false) }
    var showDeleteDownloadDialog by remember { mutableStateOf(false) }
    // The offline explanation is shown once per reader entry; recompositions,
    // paging and preloads must never pop it again.
    var offlineNoticeShown by rememberSaveable { mutableStateOf(false) }
    val downloads by repository.downloads.collectAsStateWithLifecycle()
    val download = downloads[downloadKey(gid, token)]
    val readerModePrompted by prefs.readerModePrompted.collectAsStateWithLifecycle()
    var showModeDialog by remember { mutableStateOf(false) }
    var showThumbnails by remember { mutableStateOf(false) }
    // 1.2.2: local files for downloaded pages, used as thumbnail previews in the
    // reader's thumbnail browser (offline-safe).
    val localPagePaths: Map<Int, String> = remember(showThumbnails, download?.downloadedPages, ui.totalPages) {
        if (!showThumbnails) return@remember emptyMap()
        val meta = repository.downloadMeta(gid, token) ?: return@remember emptyMap()
        buildMap {
            for (index in meta.pageFiles.keys) {
                repository.localPagePath(gid, token, index)?.let { put(index, it) }
            }
        }
    }

    val contentReady = !ui.loading && ui.error == null && ui.totalPages > 0
    // 1.2.2: first time entering the reader, ask for the preferred reading mode.
    LaunchedEffect(contentReady, readerModePrompted) {
        if (contentReady && !readerModePrompted) showModeDialog = true
    }
    val offlineNoticeText = remember(ui.offline, ui.offlineDirect, ui.localOnly, ui.totalPages, ui.downloadedCount) {
        if (ui.offline && !ui.localOnly) {
            ReaderOfflineNotice.text(ui.offlineDirect, ui.totalPages, ui.downloadedCount)
        } else {
            null
        }
    }

    // If the user signed in from the reader (heart while logged out), refresh
    // only the favorite state — never reset the page position.
    LaunchedEffect(auth.isLoggedIn) {
        vm.onAuthChanged(auth.isLoggedIn)
    }

    LaunchedEffect(Unit) {
        vm.events.collect { event ->
            when (event) {
                is ReaderEvent.Message -> {
                    scope.launch { snackbarHostState.showSnackbar(event.text) }
                }
                is ReaderEvent.MessageAndOpenLogin -> {
                    // The reader leaves composition as soon as we navigate, which
                    // would cancel a Snackbar; use a Toast so the login-expired
                    // message is actually visible on the login screen.
                    Toast.makeText(context, event.text, Toast.LENGTH_LONG).show()
                    onOpenLogin()
                }
            }
        }
    }

    // Bottom snackbar explaining why the reader is showing local pages only.
    // Keyed on the offline state (not on currentPage), plus the shown flag, so
    // it fires exactly once when the offline reading session becomes ready.
    LaunchedEffect(contentReady, ui.offline, ui.offlineDirect, ui.localOnly, ui.totalPages, ui.downloadedCount, showModeDialog) {
        val text = offlineNoticeText
        if (contentReady && ui.offline && text != null && !offlineNoticeShown && !showModeDialog) {
            offlineNoticeShown = true
            snackbarHostState.showSnackbar(
                message = text,
                duration = SnackbarDuration.Long,
            )
        }
    }

    // The reader hides/shows the system bars while the chrome toggles. While the
    // bars are hidden, WindowInsets.statusBars/navigationBars drop to 0, so
    // statusBarsPadding() made the title overlap the status-bar icons right
    // after showing the chrome again. Remember the height measured while the
    // bars are visible and keep using it for the chrome (and the loading/error
    // back button) regardless of the transient hidden state.
    val density = LocalDensity.current
    val liveStatusBarPx = WindowInsets.statusBars.getTop(density)
    val liveNavBarPx = WindowInsets.navigationBars.getBottom(density)
    var topInsetPx by remember { mutableIntStateOf(liveStatusBarPx) }
    var bottomInsetPx by remember { mutableIntStateOf(liveNavBarPx) }
    LaunchedEffect(liveStatusBarPx) {
        if (liveStatusBarPx > topInsetPx) topInsetPx = liveStatusBarPx
    }
    LaunchedEffect(liveNavBarPx) {
        if (liveNavBarPx > bottomInsetPx) bottomInsetPx = liveNavBarPx
    }
    val topInset = with(density) { topInsetPx.toDp() }
    val bottomInset = with(density) { bottomInsetPx.toDp() }

    // Auto-hide chrome once, when the first page set is ready. Opening the menu
    // cancels that hide; after that chrome follows user taps.
    val showThumbnailsNow by rememberUpdatedState(showThumbnails)
    LaunchedEffect(contentReady) {
        if (contentReady) {
            delay(READER_CHROME_AUTO_HIDE_MS)
            if (!menuExpanded && !scrubbing && !vm.state.value.sheet.visible && !showThumbnailsNow) {
                chromeVisible = false
            }
        }
    }

    DisposableEffect(chromeVisible, activity, view) {
        val controller = activity?.let { WindowCompat.getInsetsController(it.window, view) }
        if (controller != null) {
            if (chromeVisible) {
                controller.show(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose { }
    }

    DisposableEffect(activity, view) {
        onDispose {
            activity?.let {
                WindowCompat.getInsetsController(it.window, view)
                    .show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    DisposableEffect(settings.keepScreenOn, view) {
        val previous = view.keepScreenOn
        view.keepScreenOn = settings.keepScreenOn
        onDispose { view.keepScreenOn = previous }
    }

    val toggleChrome: () -> Unit = {
        chromeVisible = !chromeVisible
        if (!chromeVisible) menuExpanded = false
    }
    val isRtlPaged = settings.mode == ReaderMode.PAGED && settings.direction == ReadingDirection.RTL
    // Tap zones are programmatic jumps (not scroll callbacks), so they use the
    // jump request path that the pager/list applies exactly once.
    val goPrevious: () -> Unit = { vm.jumpToPage(ui.currentPage - 1) }
    val goNext: () -> Unit = { vm.jumpToPage(ui.currentPage + 1) }
    val onTapFraction: (Float) -> Unit = { fraction ->
        when {
            fraction < 0.3f -> if (isRtlPaged) goNext() else goPrevious()
            fraction > 0.7f -> if (isRtlPaged) goPrevious() else goNext()
            else -> toggleChrome()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ReaderBg),
    ) {
        when {
            ui.loading -> ReaderLoadingState(onBack = onBack, topInset = topInset)
            ui.error != null || ui.totalPages <= 0 -> ReaderErrorState(
                message = ui.error ?: "这个画廊没有可阅读的页面。",
                onBack = onBack,
                onRetry = vm::retryInitial,
                topInset = topInset,
            )
            settings.mode == ReaderMode.PAGED -> PagedReader(
                ui = ui,
                reverseLayout = settings.direction == ReadingDirection.RTL,
                onSetCurrentPage = vm::setCurrentPage,
                onRetryPage = vm::retryPage,
                onTapFraction = onTapFraction,
                onToggleChrome = toggleChrome,
            )
            else -> VerticalReader(
                ui = ui,
                onSetCurrentPage = vm::setCurrentPage,
                onRetryPage = vm::retryPage,
                onToggleChrome = toggleChrome,
            )
        }

        if (contentReady) {
            AnimatedVisibility(
                visible = chromeVisible,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter),
            ) {
                ReaderTopChrome(
                    ui = ui,
                    settings = settings,
                    menuExpanded = menuExpanded,
                    onMenuExpandedChange = { menuExpanded = it },
                    onBack = onBack,
                    onSettingsChange = { prefs.setReaderSettings(it) },
                    topInset = topInset,
                    favorited = ui.favorited,
                    download = download,
                    onDownload = {
                        repository.startDownload(gid, token, ui.title, ui.totalPages)
                        scope.launch {
                            snackbarHostState.showSnackbar("已开始下载，可在阅读器菜单中查看进度或取消")
                        }
                    },
                    onCancelDownload = { repository.cancelDownload(gid, token) },
                    onDeleteDownload = { showDeleteDownloadDialog = true },
                    onFavorite = {
                        if (auth.isLoggedIn) {
                            vm.openFavoriteSheet()
                        } else {
                            // Toast survives the navigation to the login screen;
                            // a reader Snackbar would disappear with the route.
                            Toast.makeText(context, "请先登录后再收藏。", Toast.LENGTH_SHORT).show()
                            onOpenLogin()
                        }
                    },
                    onOpenThumbnails = { showThumbnails = true },
                )
            }
            AnimatedVisibility(
                visible = chromeVisible,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                ReaderBottomChrome(
                    ui = ui,
                    settings = settings,
                    onPageJump = vm::jumpToPage,
                    bottomInset = bottomInset,
                    onScrubbingChange = { scrubbing = it },
                )
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                // Sits just above the bottom chrome while it is visible, and close
                // to the screen bottom once the chrome auto-hides. The host is
                // drawn after (on top of) the chrome and is never inside its
                // AnimatedVisibility, so hiding the chrome doesn't hide it.
                .padding(
                    start = 16.dp,
                    end = 16.dp,
                    bottom = if (chromeVisible) bottomInset + 88.dp else bottomInset + 12.dp,
                ),
        )
    }

    // Favorite sheet hosted in the reader: choose folder/note or remove without
    // leaving the reading screen. The gallery detail screen syncs its state
    // from the repository cache after returning.
    if (!ui.localOnly) {
        FavoriteSheet(
            sheet = ui.sheet,
            galleryTitle = ui.title.ifBlank { "当前画廊" },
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
            title = { Text(if (ui.localOnly) "删除本地导入？" else "删除本地下载？") },
            text = {
                Text(
                    if (ui.localOnly) {
                        "将删除应用内保存的 ${download?.downloadedPages ?: 0} 页本地导入副本，并清除对应阅读记录；" +
                            "原 EHV / 源目录文件不受影响。删除后无法继续阅读，且无法撤销。"
                    } else {
                        "将删除本机保存的 ${download?.downloadedPages ?: 0} 页图片。" +
                            "删除后这些页面需要联网重新加载；不影响站点收藏与历史记录。"
                    },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteDownloadDialog = false
                        repository.deleteDownload(gid, token)
                        // Imported content has no network fallback: leave the reader
                        // instead of letting later page turns re-create a stale history record.
                        if (ui.localOnly) onBack()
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

    if (showThumbnails) {
        ReaderThumbnailSheet(
            ui = ui,
            localPagePaths = localPagePaths,
            onLoadThumbs = { vm.loadAllThumbRefs(localPagePaths.keys) },
            onDismiss = {
                vm.cancelThumbRefs()
                showThumbnails = false
            },
            onSelect = { index ->
                vm.cancelThumbRefs()
                vm.jumpToPage(index)
                showThumbnails = false
            },
        )
    }

    if (showModeDialog) {
        ReaderModeChoiceDialog(
            currentMode = settings.mode,
            onSelect = { mode ->
                prefs.setReaderSettings(settings.copy(mode = mode))
                prefs.setReaderModePrompted(true)
                showModeDialog = false
            },
            onDismiss = {
                prefs.setReaderModePrompted(true)
                showModeDialog = false
            },
        )
    }
}

@Composable
private fun PagedReader(
    ui: ReaderUiState,
    reverseLayout: Boolean,
    onSetCurrentPage: (Int) -> Unit,
    onRetryPage: (Int) -> Unit,
    onTapFraction: (Float) -> Unit,
    onToggleChrome: () -> Unit,
) {
    val lastIndex = (ui.totalPages - 1).coerceAtLeast(0)
    val pagerState = rememberPagerState(
        initialPage = ui.currentPage.coerceIn(0, lastIndex),
        pageCount = { ui.totalPages },
    )

    // Programmatic jumps (slider, previous/next buttons, tap zones) -> pager.
    // Only a new jump request moves the pager: a plain currentPage update that
    // came from the user's own swipe must never scroll the pager back. Old jump
    // ids are not replayed after switching reading modes or recomposing.
    var handledJumpId by remember { mutableLongStateOf(ui.jumpId) }
    LaunchedEffect(ui.jumpId) {
        if (ui.jumpId == handledJumpId) return@LaunchedEffect
        handledJumpId = ui.jumpId
        if (ui.totalPages > 0) {
            pagerState.scrollToPage(ui.jumpPage.coerceIn(0, ui.totalPages - 1))
        }
    }
    // Pager -> ViewModel (user swipes).
    LaunchedEffect(pagerState, ui.totalPages) {
        snapshotFlow { pagerState.currentPage }
            .distinctUntilChanged()
            .collect { page -> onSetCurrentPage(page) }
    }

    HorizontalPager(
        state = pagerState,
        reverseLayout = reverseLayout,
        modifier = Modifier.fillMaxSize(),
    ) { page ->
        ReaderPageItem(
            index = page,
            state = ui.pages[page],
            vertical = false,
            enableTapZones = true,
            onRetry = { onRetryPage(page) },
            onTapFraction = onTapFraction,
            onToggleChrome = onToggleChrome,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun VerticalReader(
    ui: ReaderUiState,
    onSetCurrentPage: (Int) -> Unit,
    onRetryPage: (Int) -> Unit,
    onToggleChrome: () -> Unit,
) {
    val lastIndex = (ui.totalPages - 1).coerceAtLeast(0)
    val initialPage = ui.currentPage.coerceIn(0, lastIndex)
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = initialPage,
    )

    // Initial placement + user scroll -> ViewModel.
    //
    // `restorePage` positions the list explicitly (scrollToItem waits for the
    // first layout, so no placeholder height or first-frame index can move us
    // away from the saved page). Only after that succeeds is the scroll ->
    // ViewModel write-back started, and the first value it reports is the page
    // the ViewModel already asked for. A wrong first frame therefore can never
    // overwrite the reading history with page 0 (which used to make the next
    // "continue reading" — and the prefetch window — restart from page 1).
    var initialPositioned by remember { mutableStateOf(false) }
    LaunchedEffect(listState, ui.totalPages) {
        if (ui.totalPages <= 0) return@LaunchedEffect
        val restorePage = ui.currentPage.coerceIn(0, ui.totalPages - 1)
        listState.scrollToItem(restorePage)
        initialPositioned = true
        snapshotFlow { listState.firstVisibleItemIndex }
            .distinctUntilChanged()
            .collect { page -> onSetCurrentPage(page) }
    }

    // Programmatic jumps (slider/buttons/tap zones) -> list. These are the only
    // events allowed to move the list from outside a scroll gesture.
    var handledJumpId by remember { mutableLongStateOf(ui.jumpId) }
    LaunchedEffect(ui.jumpId) {
        if (ui.jumpId == handledJumpId) return@LaunchedEffect
        handledJumpId = ui.jumpId
        if (ui.totalPages <= 0) return@LaunchedEffect
        // Never let a jump race the initial restore (which runs first).
        snapshotFlow { initialPositioned }.first { it }
        listState.scrollToItem(ui.jumpPage.coerceIn(0, ui.totalPages - 1))
    }

    // 1.0.7: vertical-mode zoom is GLOBAL. Every page is laid out at
    // viewportWidth * zoom, and the whole list scrolls through the enlarged
    // content; pinch/double-tap scale all pages together (not one image at a
    // time) and horizontal drags pan the enlarged artwork. Horizontal paged
    // mode keeps its per-page zoom (ZoomablePageImage).
    var zoom by remember { mutableFloatStateOf(1f) }
    var panX by remember { mutableFloatStateOf(0f) }

    // BoxWithConstraints resolves the viewport width *before* the LazyColumn is
    // composed and measured. The previous onSizeChanged state started at 0, so
    // the first list measure saw zero-height loading placeholders (all pages
    // collapsed to 0dp), which made LazyColumn pick the wrong first visible
    // item for the initial index. Deriving the width from the layout
    // constraints removes that broken first frame entirely.
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(ReaderBg)
            .clipToBounds(),
    ) {
        val viewportWidthPx = with(LocalDensity.current) { maxWidth.roundToPx() }

        // Keep the horizontal pan offset valid if the viewport width changes
        // (split screen / foldable / multi-window) while zoomed.
        LaunchedEffect(viewportWidthPx) {
            panX = panX.coerceIn(-viewportWidthPx * (zoom - 1f), 0f)
        }

        LazyColumn(
            state = listState,
            // Gestures live on the list content, not on the full-screen Box, so
            // the top/bottom chrome overlays (slider, buttons, menu) keep
            // receiving their own drags even while the pages are zoomed.
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(viewportWidthPx) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val pressed = event.changes.count { it.pressed }
                            if (pressed > 1) {
                                // Pinch: zoom the whole reading view and keep the
                                // horizontal point under the fingers stable.
                                val zoomChange = event.calculateZoom()
                                val panChange = event.calculatePan()
                                val oldZoom = zoom
                                val newZoom = (oldZoom * zoomChange).coerceIn(1f, READER_MAX_SCALE)
                                if (newZoom <= 1.005f) {
                                    zoom = 1f
                                    panX = 0f
                                } else {
                                    val centroidX = event.calculateCentroid(useCurrent = false).x
                                    val contentX = (centroidX - panX) / oldZoom
                                    zoom = newZoom
                                    panX = (centroidX - contentX * newZoom + panChange.x)
                                        .coerceIn(-viewportWidthPx * (newZoom - 1f), 0f)
                                }
                                event.changes.forEach { change ->
                                    if (change.pressed) change.consume()
                                }
                            } else if (pressed == 1 && zoom > 1.005f) {
                                // Single finger at >1x: a horizontal drag pans the
                                // enlarged artwork; a vertical drag is left to the
                                // LazyColumn so scrolling still moves through the
                                // zoomed content.
                                val change = event.changes.firstOrNull { it.pressed } ?: break
                                val dx = change.positionChange().x
                                val dy = change.positionChange().y
                                if (abs(dx) > abs(dy)) {
                                    panX = (panX + dx).coerceIn(-viewportWidthPx * (zoom - 1f), 0f)
                                    change.consume()
                                }
                            }
                        } while (event.changes.any { it.pressed })
                    }
                }
                .pointerInput(viewportWidthPx) {
                    detectTapGestures(
                        onDoubleTap = {
                            if (zoom > 1.005f) {
                                zoom = 1f
                                panX = 0f
                            } else {
                                zoom = READER_DOUBLE_TAP_SCALE
                                panX = -(viewportWidthPx * (READER_DOUBLE_TAP_SCALE - 1f) / 2f)
                            }
                        },
                        onTap = { onToggleChrome() },
                    )
                },
        ) {
            items(count = ui.totalPages, key = { it }) { page ->
                ReaderVerticalPageItem(
                    index = page,
                    state = ui.pages[page],
                    zoom = zoom,
                    panXPx = panX,
                    viewportWidthPx = viewportWidthPx,
                    onRetry = { onRetryPage(page) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun ReaderTopChrome(
    ui: ReaderUiState,
    settings: ReaderSettings,
    menuExpanded: Boolean,
    onMenuExpandedChange: (Boolean) -> Unit,
    onBack: () -> Unit,
    onSettingsChange: (ReaderSettings) -> Unit,
    topInset: Dp,
    favorited: Boolean,
    download: GalleryDownloadState?,
    onDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onDeleteDownload: () -> Unit,
    onFavorite: () -> Unit,
    onOpenThumbnails: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    listOf(
                        Color(0xF2000000),
                        Color(0xB3000000),
                        Color(0x00000000),
                    ),
                ),
            )
            .padding(top = topInset),
    ) {
        // Swallow taps on empty chrome space so they don't fall through to the
        // page's tap zones (title/indicators area should never turn a page).
        Box(
            modifier = Modifier
                .matchParentSize()
                .pointerInput(Unit) { detectTapGestures(onTap = {}) },
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = "返回",
                    tint = ReaderCream,
                )
            }
            Text(
                text = ui.title,
                style = MaterialTheme.typography.titleMedium,
                color = ReaderCream,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (ui.offline) {
                Text(
                    text = "离线",
                    style = MaterialTheme.typography.labelSmall,
                    color = ReaderAmber,
                    modifier = Modifier.padding(start = 2.dp, end = 2.dp),
                )
            }
            if (!ui.localOnly) {
                IconButton(onClick = onFavorite) {
                    Icon(
                        imageVector = if (favorited) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder,
                        contentDescription = if (favorited) "已收藏，点击管理收藏" else "收藏",
                        tint = if (favorited) Color(0xFFFF7A9A) else ReaderCream,
                    )
                }
            }
            Text(
                text = "${ui.currentPage + 1} / ${ui.totalPages}",
                style = MaterialTheme.typography.labelMedium,
                color = ReaderCream.copy(alpha = 0.82f),
                modifier = Modifier.padding(horizontal = 6.dp),
            )
            Box {
                IconButton(onClick = { onMenuExpandedChange(true) }) {
                    Icon(
                        imageVector = Icons.Outlined.MoreVert,
                        contentDescription = "阅读设置",
                        tint = ReaderCream,
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { onMenuExpandedChange(false) },
                ) {
                    DropdownMenuItem(
                        text = { Text("缩略图浏览") },
                        onClick = {
                            onMenuExpandedChange(false)
                            onOpenThumbnails()
                        },
                        leadingIcon = {
                            Icon(Icons.Outlined.GridView, contentDescription = null)
                        },
                    )
                    HorizontalDivider()
                    ReaderMenuSectionLabel("阅读模式")
                    ReaderMode.entries.forEach { mode ->
                        DropdownMenuItem(
                            text = { Text(mode.label) },
                            onClick = {
                                onSettingsChange(settings.copy(mode = mode))
                                onMenuExpandedChange(false)
                            },
                            leadingIcon = {
                                RadioButton(selected = settings.mode == mode, onClick = null)
                            },
                        )
                    }
                    if (settings.mode == ReaderMode.PAGED) {
                        HorizontalDivider()
                        ReaderMenuSectionLabel("翻页方向")
                        ReadingDirection.entries.forEach { direction ->
                            DropdownMenuItem(
                                text = { Text(direction.label) },
                                onClick = {
                                    onSettingsChange(settings.copy(direction = direction))
                                    onMenuExpandedChange(false)
                                },
                                leadingIcon = {
                                    RadioButton(selected = settings.direction == direction, onClick = null)
                                },
                            )
                        }
                    }
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = { Text("保持屏幕常亮") },
                        onClick = { onSettingsChange(settings.copy(keepScreenOn = !settings.keepScreenOn)) },
                        trailingIcon = {
                            Switch(
                                checked = settings.keepScreenOn,
                                onCheckedChange = { onSettingsChange(settings.copy(keepScreenOn = it)) },
                            )
                        },
                    )
                    HorizontalDivider()
                    val dlTotal = download?.totalPages?.takeIf { it > 0 } ?: ui.totalPages
                    val dlDone = download?.downloadedPages ?: 0
                    if (ui.localOnly || download?.imported == true) {
                        if (download != null) {
                            DropdownMenuItem(
                                text = { Text("本地导入 $dlDone 页 · 删除导入") },
                                onClick = {
                                    onMenuExpandedChange(false)
                                    onDeleteDownload()
                                },
                                leadingIcon = {
                                    Icon(Icons.Outlined.DownloadDone, contentDescription = null)
                                },
                            )
                        }
                    } else {
                        when {
                            download?.isActive == true -> DropdownMenuItem(
                                text = { Text("取消下载（$dlDone / $dlTotal）") },
                                onClick = {
                                    onMenuExpandedChange(false)
                                    onCancelDownload()
                                },
                                leadingIcon = {
                                    Icon(Icons.Outlined.Close, contentDescription = null)
                                },
                            )
                            download?.isComplete == true -> DropdownMenuItem(
                                text = { Text("已下载 $dlDone 页 · 删除下载") },
                                onClick = {
                                    onMenuExpandedChange(false)
                                    onDeleteDownload()
                                },
                                leadingIcon = {
                                    Icon(Icons.Outlined.DownloadDone, contentDescription = null)
                                },
                            )
                            dlDone > 0 -> DropdownMenuItem(
                                text = { Text("继续下载（$dlDone / $dlTotal）") },
                                onClick = {
                                    onMenuExpandedChange(false)
                                    onDownload()
                                },
                                leadingIcon = {
                                    Icon(Icons.Outlined.Download, contentDescription = null)
                                },
                            )
                            else -> DropdownMenuItem(
                                text = { Text("下载本地（离线阅读）") },
                                onClick = {
                                    onMenuExpandedChange(false)
                                    onDownload()
                                },
                                leadingIcon = {
                                    Icon(Icons.Outlined.Download, contentDescription = null)
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReaderMenuSectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 2.dp),
    )
}

/**
 * 1.2.2 reader thumbnail browser: an adaptive grid of page previews (site
 * preview thumbnails or local downloaded files) with page numbers and a
 * highlighted current page. Tapping a thumbnail jumps to that page.
 */
@Composable
private fun ReaderThumbnailSheet(
    ui: ReaderUiState,
    localPagePaths: Map<Int, String>,
    onLoadThumbs: () -> Unit,
    onDismiss: () -> Unit,
    onSelect: (Int) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val gridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    LaunchedEffect(Unit) {
        onLoadThumbs()
        if (ui.currentPage > 0) {
            runCatching { gridState.scrollToItem(ui.currentPage) }
        }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 700.dp)
                .padding(bottom = 12.dp),
        ) {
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
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "第 ${ui.currentPage + 1} / ${ui.totalPages} 页",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(10.dp))
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 92.dp),
                state = gridState,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .heightIn(max = 600.dp),
            ) {
                items(ui.totalPages, key = { it }) { index ->
                    val localPath = localPagePaths[index]
                    val thumbRef = ui.pageRefs[index]
                    val thumbUrl = thumbRef?.thumbUrl.orEmpty()
                    val selected = index == ui.currentPage
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(0.72f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .then(
                                if (selected) {
                                    Modifier.border(
                                        2.dp,
                                        MaterialTheme.colorScheme.primary,
                                        RoundedCornerShape(10.dp),
                                    )
                                } else {
                                    Modifier
                                },
                            )
                            .clickable { onSelect(index) },
                    ) {
                        when {
                            localPath != null -> SubcomposeAsyncImage(
                                model = ImageRequest.Builder(LocalContext.current)
                                    .data(File(localPath))
                                    .crossfade(120)
                                    .build(),
                                contentDescription = "第 ${index + 1} 页",
                                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                                loading = {
                                    Box(
                                        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                    )
                                },
                                error = { ReaderThumbPlaceholder() },
                                success = { SubcomposeAsyncImageContent() },
                            )
                            thumbUrl.isNotBlank() -> SubcomposeAsyncImage(
                                // 1.2.2: preview thumbnails are slices of a
                                // shared sprite sheet; crop this page's slice.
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
                                contentDescription = "第 ${index + 1} 页",
                                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                                loading = { ReaderThumbPlaceholder() },
                                error = { ReaderThumbPlaceholder() },
                                success = { SubcomposeAsyncImageContent() },
                            )
                            else -> ReaderThumbPlaceholder()
                        }
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(5.dp)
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
        }
    }
}

@Composable
private fun ReaderThumbPlaceholder() {
    Box(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Outlined.Image,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
private fun ReaderBottomChrome(
    ui: ReaderUiState,
    settings: ReaderSettings,
    onPageJump: (Int) -> Unit,
    bottomInset: Dp,
    onScrubbingChange: (Boolean) -> Unit,
) {
    val total = ui.totalPages
    val rtl = settings.mode == ReaderMode.PAGED && settings.direction == ReadingDirection.RTL
    var sliderValue by remember { mutableFloatStateOf(ui.currentPage.toFloat()) }
    var dragging by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        onDispose { onScrubbingChange(false) }
    }
    LaunchedEffect(ui.currentPage, total) {
        if (!dragging) sliderValue = ui.currentPage.toFloat()
    }
    val leftEnabled = if (rtl) ui.currentPage < total - 1 else ui.currentPage > 0
    val rightEnabled = if (rtl) ui.currentPage > 0 else ui.currentPage < total - 1
    // While the user drags the page slider, show the page under the thumb
    // (and the top hint) instead of the page currently being displayed; the
    // jump itself still happens on release (onValueChangeFinished).
    val draggingPage = if (total > 0) {
        sliderValue.roundToInt().coerceIn(0, total - 1)
    } else {
        0
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    listOf(
                        Color(0x00000000),
                        Color(0xCC000000),
                        Color(0xF2000000),
                    ),
                ),
            )
            .padding(bottom = bottomInset),
    ) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .pointerInput(Unit) { detectTapGestures(onTap = {}) },
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
        ) {
            Text(
                text = if (dragging && total > 1) {
                    "跳转到第 ${draggingPage + 1} 页 / 共 $total 页 · 松手跳转"
                } else {
                    "第 ${ui.currentPage + 1} 页 · 共 $total 页"
                },
                style = MaterialTheme.typography.labelMedium,
                color = if (dragging && total > 1) ReaderAmber else ReaderCream.copy(alpha = 0.65f),
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp, bottom = 2.dp),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = {
                        if (rtl) {
                            onPageJump((ui.currentPage + 1).coerceAtMost(total - 1))
                        } else {
                            onPageJump((ui.currentPage - 1).coerceAtLeast(0))
                        }
                    },
                    enabled = leftEnabled,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.KeyboardArrowLeft,
                        contentDescription = if (rtl) "下一页" else "上一页",
                        tint = if (leftEnabled) ReaderCream else ReaderCream.copy(alpha = 0.28f),
                    )
                }
                Slider(
                    value = sliderValue.coerceIn(0f, (total - 1).coerceAtLeast(1).toFloat()),
                    onValueChange = { value ->
                        if (total > 1) {
                            dragging = true
                            sliderValue = value
                            onScrubbingChange(true)
                        }
                    },
                    onValueChangeFinished = {
                        if (total > 1) {
                            dragging = false
                            onScrubbingChange(false)
                            onPageJump(sliderValue.roundToInt().coerceIn(0, total - 1))
                        }
                    },
                    valueRange = 0f..(total - 1).coerceAtLeast(1).toFloat(),
                    steps = (total - 2).coerceAtLeast(0),
                    enabled = total > 1,
                    modifier = Modifier.weight(1f),
                    colors = SliderDefaults.colors(
                        thumbColor = ReaderAmber,
                        activeTrackColor = ReaderAmber,
                        inactiveTrackColor = Color.White.copy(alpha = 0.24f),
                    ),
                )
                IconButton(
                    onClick = {
                        if (rtl) {
                            onPageJump((ui.currentPage - 1).coerceAtLeast(0))
                        } else {
                            onPageJump((ui.currentPage + 1).coerceAtMost(total - 1))
                        }
                    },
                    enabled = rightEnabled,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.KeyboardArrowRight,
                        contentDescription = if (rtl) "上一页" else "下一页",
                        tint = if (rightEnabled) ReaderCream else ReaderCream.copy(alpha = 0.28f),
                    )
                }
            }
        }
    }
}

@Composable
private fun ReaderLoadingState(onBack: () -> Unit, topInset: Dp) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ReaderBg),
    ) {
        IconButton(
            onClick = onBack,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 4.dp, end = 4.dp, top = topInset + 4.dp, bottom = 4.dp),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                contentDescription = "返回",
                tint = ReaderCream,
            )
        }
        Column(
            modifier = Modifier.align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            CircularProgressIndicator(
                color = ReaderAmber,
                strokeWidth = 2.5.dp,
                modifier = Modifier.size(30.dp),
            )
            Text(
                text = "正在准备阅读…",
                style = MaterialTheme.typography.bodyMedium,
                color = ReaderMuted,
                modifier = Modifier.padding(top = 14.dp),
            )
        }
    }
}

@Composable
private fun ReaderErrorState(
    message: String,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    topInset: Dp,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ReaderBg),
    ) {
        IconButton(
            onClick = onBack,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 4.dp, end = 4.dp, top = topInset + 4.dp, bottom = 4.dp),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                contentDescription = "返回",
                tint = ReaderCream,
            )
        }
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                imageVector = Icons.Outlined.ErrorOutline,
                contentDescription = null,
                tint = ReaderAmber,
                modifier = Modifier.size(38.dp),
            )
            Text(
                text = "无法打开阅读器",
                style = MaterialTheme.typography.titleLarge,
                color = ReaderCream,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 14.dp),
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = ReaderMuted,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 8.dp),
            )
            Spacer(Modifier.height(20.dp))
            Row {
                Button(
                    onClick = onRetry,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ReaderAmber,
                        contentColor = Color(0xFF22170C),
                    ),
                ) {
                    Text("重试", fontWeight = FontWeight.SemiBold)
                }
                TextButton(onClick = onBack) {
                    Text("返回", color = ReaderCream.copy(alpha = 0.8f))
                }
            }
        }
    }
}

private tailrec fun Context.findReaderActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findReaderActivity()
    else -> null
}
