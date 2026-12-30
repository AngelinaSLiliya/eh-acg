package com.ehgallery.app.ui.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.ehgallery.app.data.EhRepository
import com.ehgallery.app.data.dedupe.DedupeGroupInfo
import com.ehgallery.app.data.dedupe.DedupeRepository
import com.ehgallery.app.data.dedupe.DedupeStoreSnapshot
import com.ehgallery.app.data.dedupe.DedupeVisibilityPlanner
import com.ehgallery.app.data.local.AppPreferences
import com.ehgallery.app.data.model.EhToplistType
import com.ehgallery.app.data.model.GalleryItem
import com.ehgallery.app.data.model.matchesChineseFilter
import com.ehgallery.app.ui.components.BackToTopButton
import com.ehgallery.app.ui.components.EmptyState
import com.ehgallery.app.ui.components.ErrorState
import com.ehgallery.app.ui.components.GalleryListCard
import com.ehgallery.app.ui.components.LoadingState
import com.ehgallery.app.ui.search.DedupeGroupDialog
import com.ehgallery.app.ui.search.RecommendationHome
import com.ehgallery.app.ui.search.RecommendationIntroCard
import com.ehgallery.app.ui.search.RecommendationLoginCard
import com.ehgallery.app.ui.search.RecommendationPreferencesCard
import com.ehgallery.app.ui.search.RecommendationMode
import com.ehgallery.app.ui.search.RecommendationUiState
import com.ehgallery.app.ui.search.SearchContent
import com.ehgallery.app.ui.search.SearchUiState
import com.ehgallery.app.ui.search.SearchViewModel
import kotlinx.coroutines.flow.MutableStateFlow

/** The three channels shown at the top of the new Home tab. */
enum class HomeChannel(val label: String) {
    RECOMMEND("推荐"),
    POPULAR("EH 热门"),
    TOPLIST("EH 排行"),
}

private val EmptyHomeDedupeSnapshot = MutableStateFlow(DedupeStoreSnapshot())

/**
 * 1.3.0 Home tab: left-top search button + three click-only channel buttons
 * (推荐 / EH 热门 / EH 排行) in the old search-box area.
 *
 * 推荐 keeps the personal algorithm (moving the former Search home here, with
 * its login/preference/intro cards and fallback default feed). EH 热门 is the
 * official Popular block; EH 排行 is the official Toplists feed with
 * day/month/year/all-time switching. Each channel keeps its own scroll state
 * (SaveableStateProvider keyed by channel) and data (ViewModels persist while
 * the main tabs back-stack entry is alive).
 */
@Composable
fun HomeRoute(
    repository: EhRepository,
    prefs: AppPreferences,
    onOpenGallery: (GalleryItem) -> Unit,
    onOpenLogin: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSearch: () -> Unit,
    isSelected: Boolean,
    modifier: Modifier = Modifier,
) {
    val recommendationVm: SearchViewModel = viewModel(
        key = "home-recommendation",
        factory = viewModelFactory {
            initializer {
                SearchViewModel(
                    repository = repository,
                    prefs = prefs,
                    initialCriteria = null,
                    observePendingSearches = false,
                    searchOnly = false,
                )
            }
        },
    )
    val feedVm: EhFeedViewModel = viewModel(
        key = "home-eh-feeds",
        factory = viewModelFactory {
            initializer { EhFeedViewModel(repository) }
        },
    )

    val state by recommendationVm.state.collectAsStateWithLifecycle()
    val recommendation by recommendationVm.recommendation.collectAsStateWithLifecycle()
    val refreshConfirmRequired by recommendationVm.recommendationRefreshConfirmation.collectAsStateWithLifecycle()
    val recommendIntroDismissed by recommendationVm.recommendIntroDismissed.collectAsStateWithLifecycle()
    val popularState by feedVm.popular.collectAsStateWithLifecycle()
    val toplistState by feedVm.toplist.collectAsStateWithLifecycle()
    val chineseOnly by feedVm.chineseOnly.collectAsStateWithLifecycle()
    val toplistType by feedVm.toplistType.collectAsStateWithLifecycle()

    var channelName by rememberSaveable { mutableStateOf(HomeChannel.RECOMMEND.name) }
    val channel = HomeChannel.entries.firstOrNull { it.name == channelName } ?: HomeChannel.RECOMMEND
    val channelStateHolder = rememberSaveableStateHolder()
    val selectedRecommendation = rememberUpdatedState(isSelected && channel == HomeChannel.RECOMMEND)

    // Recommendation auto-refresh/resume logic mirrors the old Search home:
    // called when the Home tab is selected (not on every recomposition) and on
    // app resume while Home/推荐 is visible.
    LaunchedEffect(isSelected, channel) {
        if (isSelected && channel == HomeChannel.RECOMMEND) recommendationVm.onHomeResumed()
        if (isSelected && channel == HomeChannel.POPULAR) feedVm.loadPopular()
        if (isSelected && channel == HomeChannel.TOPLIST) feedVm.loadToplist()
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, recommendationVm) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && selectedRecommendation.value) {
                recommendationVm.onHomeResumed()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding(),
    ) {
        // Top row: only a search button at the top-left. The full search
        // input/filter UI lives on the Search tab (docked at the bottom first).
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                onClick = onOpenSearch,
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(
                    1.dp,
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                ),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Search,
                        contentDescription = "搜索",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "搜索",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.weight(1f))
        }
        // The old search-box position now holds the three channel buttons.
        // They are click-only (no horizontal swipe) so the pager gesture stays
        // exclusive to the bottom navigation tabs.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            HomeChannel.entries.forEach { item ->
                val selected = item == channel
                Surface(
                    onClick = { channelName = item.name },
                    shape = RoundedCornerShape(16.dp),
                    color = if (selected) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    border = BorderStroke(
                        1.dp,
                        if (selected) {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                        } else {
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                        },
                    ),
                    modifier = Modifier.weight(1f),
                ) {
                    Box(
                        modifier = Modifier.padding(vertical = 9.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = item.label,
                            style = MaterialTheme.typography.titleSmall,
                            color = if (selected) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            channelStateHolder.SaveableStateProvider(channel.name) {
                when (channel) {
                    HomeChannel.RECOMMEND -> HomeRecommendationContent(
                        state = state,
                        recommendation = recommendation,
                        recommendIntroDismissed = recommendIntroDismissed,
                        repository = repository,
                        recommendationVm = recommendationVm,
                        onOpenGallery = onOpenGallery,
                        onOpenLogin = onOpenLogin,
                        onOpenSettings = onOpenSettings,
                    )
                    HomeChannel.POPULAR -> EhFeedList(
                        state = popularState,
                        isToplist = false,
                        toplistType = toplistType,
                        onSelectToplistType = feedVm::selectToplistType,
                        chineseOnly = chineseOnly,
                        onChineseOnlyChange = feedVm::setChineseOnly,
                        onRefresh = { feedVm.refresh(toplists = false) },
                        onRetry = { feedVm.retryCurrent(toplists = false) },
                        onLoadMore = {},
                        dedupe = repository.dedupe,
                        onOpenGallery = onOpenGallery,
                    )
                    HomeChannel.TOPLIST -> EhFeedList(
                        state = toplistState,
                        isToplist = true,
                        toplistType = toplistType,
                        onSelectToplistType = feedVm::selectToplistType,
                        chineseOnly = chineseOnly,
                        onChineseOnlyChange = feedVm::setChineseOnly,
                        onRefresh = { feedVm.refresh(toplists = true) },
                        onRetry = { feedVm.retryCurrent(toplists = true) },
                        onLoadMore = feedVm::loadMoreToplist,
                        dedupe = repository.dedupe,
                        onOpenGallery = onOpenGallery,
                    )
                }
            }
        }
    }

    // 1.3.0 refresh prompt: there is no persistent warning banner. The dialog
    // only appears on the second manual refresh click within three minutes (the
    // first click refreshes immediately); the user can tick "以后不再提示" and
    // re-enable it in 设置 → 推荐.
    if (refreshConfirmRequired && recommendation.mode == RecommendationMode.ACTIVE) {
        var dontAskAgain by remember(refreshConfirmRequired) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { recommendationVm.cancelRecommendationRefresh() },
            title = { Text("刷新不要太快") },
            text = {
                Column {
                    Text(
                        "推荐生成会读取收藏页并搜索多个标签，短时间内反复刷新可能触发站点临时封禁" +
                            "（temporarily banned / opening pages too fast）。建议间隔几分钟后再试。",
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Checkbox(
                            checked = dontAskAgain,
                            onCheckedChange = { dontAskAgain = it },
                        )
                        Text(
                            text = "以后不再提示（可在 设置 → 推荐 重新开启）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    recommendationVm.confirmRecommendationRefresh(dontAskAgain)
                }) {
                    Text("仍要刷新")
                }
            },
            dismissButton = {
                TextButton(onClick = { recommendationVm.cancelRecommendationRefresh() }) {
                    Text("取消")
                }
            },
        )
    }
}

@Composable
private fun HomeRecommendationContent(
    state: SearchUiState,
    recommendation: RecommendationUiState,
    recommendIntroDismissed: Boolean,
    repository: EhRepository,
    recommendationVm: SearchViewModel,
    onOpenGallery: (GalleryItem) -> Unit,
    onOpenLogin: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    if (recommendation.mode == RecommendationMode.ACTIVE) {
        RecommendationHome(
            state = recommendation,
            onOpenGallery = onOpenGallery,
            onRefresh = recommendationVm::refreshRecommendations,
            onRotate = recommendationVm::rotateRecommendations,
            onCancel = recommendationVm::cancelRecommendations,
            onSelectMinRating = recommendationVm::setRecommendMinRating,
            onNotInterested = recommendationVm::notInterested,
            onUndoNotInterested = recommendationVm::undoNotInterested,
            canUndoNotInterested = recommendation.lastNotInterested != null,
            dedupe = repository.dedupe,
            onOpenGif = { gid, token ->
                onOpenGallery(GalleryItem(gid = gid, token = token, title = ""))
            },
            modifier = Modifier.fillMaxSize(),
        )
    } else {
        Column(Modifier.fillMaxSize()) {
            if (recommendation.mode == RecommendationMode.FALLBACK && recommendation.needsLogin) {
                RecommendationLoginCard(
                    onOpenLogin = onOpenLogin,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 2.dp),
                )
            }
            if (recommendation.mode == RecommendationMode.FALLBACK && recommendation.needsPreferences) {
                RecommendationPreferencesCard(
                    onOpenSettings = onOpenSettings,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 2.dp),
                )
            }
            if (recommendation.mode == RecommendationMode.DISABLED && !recommendIntroDismissed) {
                RecommendationIntroCard(
                    onOpenSettings = onOpenSettings,
                    onDismiss = recommendationVm::dismissRecommendIntro,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 2.dp),
                )
            }
            SearchContent(
                state = state,
                dedupe = repository.dedupe,
                onOpenGallery = onOpenGallery,
                onLoadMore = recommendationVm::loadMore,
                onRetryInitial = recommendationVm::retryInitial,
                onRetryMore = recommendationVm::retryLoadMore,
                onClearAll = recommendationVm::clearAllAndSearch,
            )
        }
    }
}

/**
 * Official EH feed list (Popular or Toplists) with:
 * - toplist time-window chips (日/月/年/总榜; the site has no weekly list),
 * - 仅中文 switch (client-side `language:chinese` tag filter),
 * - local dedupe / blocked-group filtering, load-more for toplists,
 * - back-to-top FAB. GalleryListCard's favorite heart comes from the global
 *   CardFavoriteProvider in AppRoot.
 */
@Composable
private fun EhFeedList(
    state: EhFeedUiState,
    isToplist: Boolean,
    toplistType: EhToplistType,
    onSelectToplistType: (EhToplistType) -> Unit,
    chineseOnly: Boolean,
    onChineseOnlyChange: (Boolean) -> Unit,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    dedupe: DedupeRepository?,
    onOpenGallery: (GalleryItem) -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        if (isToplist) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val chipColors = FilterChipDefaults.filterChipColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                EhToplistType.entries.forEach { type ->
                    val selected = type == toplistType
                    FilterChip(
                        selected = selected,
                        onClick = { onSelectToplistType(type) },
                        label = { Text(type.label) },
                        leadingIcon = if (selected) {
                            {
                                Icon(
                                    imageVector = Icons.Outlined.Check,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        } else {
                            null
                        },
                        colors = chipColors,
                    )
                }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp, top = if (isToplist) 0.dp else 4.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (isToplist) "官方 Toplists · 日/月/年/总榜" else "官方 Popular",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "仅中文",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(4.dp))
            Switch(
                checked = chineseOnly,
                onCheckedChange = onChineseOnlyChange,
            )
            IconButton(onClick = onRefresh, enabled = !state.loading && !state.loadingMore) {
                Icon(
                    imageVector = Icons.Outlined.Refresh,
                    contentDescription = "刷新",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            when {
                state.loading && state.items.isEmpty() -> LoadingState(
                    label = if (isToplist) "正在加载 EH 排行…" else "正在加载 EH 热门…",
                    modifier = Modifier.align(Alignment.Center),
                )
                state.error != null && state.items.isEmpty() -> ErrorState(
                    title = if (isToplist) "加载 EH 排行失败" else "加载 EH 热门失败",
                    message = state.error.orEmpty(),
                    onRetry = onRetry,
                    modifier = Modifier.align(Alignment.Center),
                )
                else -> EhFeedItems(
                    state = state,
                    isToplist = isToplist,
                    chineseOnly = chineseOnly,
                    onRefresh = onRefresh,
                    onRetry = onRetry,
                    onLoadMore = onLoadMore,
                    dedupe = dedupe,
                    onOpenGallery = onOpenGallery,
                )
            }
        }
    }
}

@Composable
private fun EhFeedItems(
    state: EhFeedUiState,
    isToplist: Boolean,
    chineseOnly: Boolean,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    dedupe: DedupeRepository?,
    onOpenGallery: (GalleryItem) -> Unit,
) {
    val listState = rememberLazyListState()
    val dedupeSnapshot by (dedupe?.snapshot ?: EmptyHomeDedupeSnapshot).collectAsStateWithLifecycle()
    val dedupeEnabled = dedupe != null && dedupeSnapshot.settings.enabled
    val groupsByGid: Map<Long, DedupeGroupInfo> =
        if (dedupeEnabled) dedupeSnapshot.groupsByGid() else emptyMap()
    val blockedGroupIds = dedupeSnapshot.blockedGroupIds
    val sourceItems = remember(state.items, chineseOnly, groupsByGid, blockedGroupIds, dedupeEnabled) {
        state.items
            .asSequence()
            .filter { !chineseOnly || it.matchesChineseFilter() }
            .filter { item -> !dedupeEnabled || groupsByGid[item.gid]?.id !in blockedGroupIds }
            .toList()
    }
    val plan = remember(sourceItems, groupsByGid, dedupeEnabled) {
        if (!dedupeEnabled) {
            DedupeVisibilityPlanner.plan(sourceItems, emptyMap(), emptySet())
        } else {
            DedupeVisibilityPlanner.plan(
                items = sourceItems,
                groupsByGid = groupsByGid,
                everVisibleGids = emptySet(),
                mergeEverVisible = false,
            )
        }
    }
    val displayItems = plan.items
    val hiddenDuplicateCount = plan.hiddenCount
    val headerRowCount = 0

    // Queue gdata/cover hashes only for rows that actually entered the
    // viewport (same respectful, bounded behaviour as search results).
    LaunchedEffect(listState, displayItems, dedupe) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.map { it.index } }
            .collect { indices ->
                val visible = indices
                    .filter { it >= headerRowCount && it < headerRowCount + displayItems.size }
                    .mapNotNull { idx -> displayItems.getOrNull(idx - headerRowCount)?.item }
                if (visible.isEmpty()) return@collect
                dedupe?.onItemsVisible(visible)
                visible.forEach { dedupe?.requestCoverHash(it) }
            }
    }

    if (sourceItems.isEmpty()) {
        val canLoadMore = isToplist && state.nextPage != null
        EmptyState(
            icon = Icons.Outlined.Info,
            title = if (chineseOnly) "当前没有中文作品" else "暂无内容",
            message = if (chineseOnly) {
                "当前已加载的列表中没有带 language:chinese 标签的作品；可以关闭“仅中文”，或刷新/加载下一页。"
            } else {
                "官方列表暂时没有返回内容，可稍后刷新重试。"
            },
            actionLabel = if (canLoadMore) {
                if (state.loadingMore) "正在加载下一页…" else "加载下一页"
            } else {
                "刷新"
            },
            onAction = if (canLoadMore) onLoadMore else onRefresh,
            secondaryActionLabel = if (canLoadMore) "刷新" else null,
            onSecondaryAction = if (canLoadMore) onRefresh else null,
        )
        return
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(
                count = displayItems.size,
                key = { index -> "eh_feed_${displayItems[index].gid}_$index" },
            ) { index ->
                val display = displayItems[index]
                Column(Modifier.fillMaxWidth()) {
                    GalleryListCard(
                        item = display.item,
                        onClick = { onOpenGallery(display.item) },
                    )
                    if (display.versionCount > 1) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            Text(
                                text = "同作品 ${display.versionCount} 个版本",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
            }
            item(key = "eh_feed_footer") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (hiddenDuplicateCount > 0) {
                        Text(
                            text = "已折叠 $hiddenDuplicateCount 项",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 6.dp),
                        )
                    }
                    if (state.loadMoreError != null) {
                        Text(
                            text = state.loadMoreError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(bottom = 4.dp),
                        )
                    }
                    if (isToplist && state.nextPage != null) {
                        OutlinedButton(
                            onClick = onLoadMore,
                            enabled = !state.loadingMore && !state.loading,
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Text(if (state.loadingMore) "正在加载下一页…" else "加载下一页")
                        }
                    } else if (!state.loadingMore) {
                        Text(
                            text = if (isToplist) "已经到底了" else "以上为 EH 官方 Popular 列表",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (state.error != null && state.items.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        TextButton(onClick = onRetry) { Text("刷新失败，点击重试") }
                    }
                }
            }
        }
        BackToTopButton(
            listState = listState,
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
        )
    }
}
