package com.ehgallery.app.ui.search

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ehgallery.app.data.dedupe.DedupeGroupInfo
import com.ehgallery.app.data.dedupe.DedupeRepository
import com.ehgallery.app.data.dedupe.DedupeStoreSnapshot
import com.ehgallery.app.data.dedupe.DedupeVisibilityPlanner
import com.ehgallery.app.data.model.GalleryItem
import com.ehgallery.app.data.recommendation.RecommendationBatch
import com.ehgallery.app.data.recommendation.RecommendedGallery
import com.ehgallery.app.ui.components.EmptyState
import com.ehgallery.app.ui.components.ErrorState
import com.ehgallery.app.ui.components.GalleryListCard
import kotlinx.coroutines.flow.MutableStateFlow

private val EMPTY_DEDUPE_SNAPSHOT = MutableStateFlow(DedupeStoreSnapshot())

/**
 * Short intro card shown on the default Search home while the recommendation
 * master switch is off.
 */
@Composable
fun RecommendationIntroCard(
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(17.dp),
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "基于收藏的推荐",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "默认关闭 · 需要到 设置 → 推荐 手动开启",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "关闭推荐提示",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = "开启后，搜索首页会根据你的收藏、浏览与阅读反馈以及标签偏好为你推荐画廊；每条推荐会显示主要命中的标签。推荐功能需要账号登录才可使用。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                FilledTonalButton(
                    onClick = onOpenSettings,
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Settings,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text("去设置开启", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

/**
 * Login prompt shown above the default gallery feed when the recommendation
 * master switch is on but the user is not signed in (FALLBACK + needsLogin).
 */
@Composable
fun RecommendationLoginCard(
    onOpenLogin: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Person,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(17.dp),
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "推荐功能需要账号登录才可使用",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                    )
                    Text(
                        text = "登录后将根据你的收藏与标签偏好生成推荐",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                FilledTonalButton(
                    onClick = onOpenLogin,
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Person,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text("去登录", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

/**
 * 1.2 cold-start prompt: recommendations are enabled and signed in, but there
 * are neither favorites nor liked tag preferences. Shown above the default
 * gallery feed; the user can set tag preferences in Settings → 推荐.
 */
@Composable
fun RecommendationPreferencesCard(
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Text(
                text = "还没有足够的推荐依据",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "你还没有收藏，也没有设置喜欢的标签。可以先在 设置 → 推荐 → 标签偏好 里选择喜欢的标签（或从 My Tags 导入），再回来生成推荐。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                FilledTonalButton(
                    onClick = onOpenSettings,
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Settings,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text("去设置标签偏好", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

/**
 * The recommendation home content (only rendered while the switch is on and the
 * user is signed in). Shows generating / error / cancelled states when no batch
 * is available, otherwise the cached batch with the local rating filter and
 * "换一批" rotation. 1.2: no home-page tag filter; each card shows its matched
 * tags and a "not interested" action, and known duplicates are folded with
 * version badges / footer count.
 */
@Composable
fun RecommendationHome(
    state: RecommendationUiState,
    onOpenGallery: (GalleryItem) -> Unit,
    onRefresh: () -> Unit,
    onRotate: () -> Unit,
    onCancel: () -> Unit,
    onSelectMinRating: (Int) -> Unit,
    onNotInterested: (RecommendedGallery) -> Unit,
    onUndoNotInterested: () -> Unit,
    canUndoNotInterested: Boolean,
    dedupe: DedupeRepository?,
    onOpenGif: (Long, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    when {
        state.batch != null -> RecommendationList(
            state = state,
            onOpenGallery = onOpenGallery,
            onRefresh = onRefresh,
            onRotate = onRotate,
            onSelectMinRating = onSelectMinRating,
            onNotInterested = onNotInterested,
            onUndoNotInterested = onUndoNotInterested,
            canUndoNotInterested = canUndoNotInterested,
            dedupe = dedupe,
            onOpenGif = onOpenGif,
            modifier = modifier,
        )
        state.loading -> RecommendationGenerating(onCancel = onCancel, modifier = modifier)
        state.errorMessage != null -> RecommendationError(
            message = state.errorMessage.orEmpty(),
            onRetry = onRefresh,
            modifier = modifier,
        )
        else -> RecommendationCancelled(onRetry = onRefresh, modifier = modifier)
    }
}

@Composable
private fun RecommendationGenerating(
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Text(
            text = "为你推荐",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(12.dp))
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 26.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator(
                    color = MaterialTheme.colorScheme.primary,
                    strokeWidth = 3.dp,
                    modifier = Modifier.size(34.dp),
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    text = "正在生成推荐",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "正在读取收藏样本并分析标签，约需 20–30 秒。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "生成完成后会缓存 24 小时；期间可以取消，稍后再试。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(18.dp))
                OutlinedButton(
                    onClick = onCancel,
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Text("取消生成")
                }
            }
        }
    }
}

@Composable
private fun RecommendationError(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        item(key = "recommendation_error") {
            ErrorState(
                title = "推荐生成失败",
                message = message,
                onRetry = onRetry,
                retryLabel = "重试生成",
            )
        }
    }
}

@Composable
private fun RecommendationCancelled(
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        item(key = "recommendation_cancelled") {
            EmptyState(
                icon = Icons.Outlined.AutoAwesome,
                title = "已取消生成",
                message = "推荐尚未生成。生成需要读取收藏样本并分析标签，约 20–30 秒；也可以随时重新开始。",
                actionLabel = "重新生成",
                onAction = onRetry,
            )
        }
    }
}

@Composable
private fun RecommendationList(
    state: RecommendationUiState,
    onOpenGallery: (GalleryItem) -> Unit,
    onRefresh: () -> Unit,
    onRotate: () -> Unit,
    onSelectMinRating: (Int) -> Unit,
    onNotInterested: (RecommendedGallery) -> Unit,
    onUndoNotInterested: () -> Unit,
    canUndoNotInterested: Boolean,
    dedupe: DedupeRepository?,
    onOpenGif: (Long, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val batch = state.batch ?: return
    val listState = rememberLazyListState()
    val dedupeSnapshot by (dedupe?.snapshot ?: EMPTY_DEDUPE_SNAPSHOT).collectAsState()
    val dedupeEnabled = dedupe != null && dedupeSnapshot.settings.enabled
    val groupsByGid: Map<Long, DedupeGroupInfo> =
        if (dedupeEnabled) dedupeSnapshot.groupsByGid() else emptyMap()
    var everVisibleCsv by rememberSaveable { mutableStateOf("") }
    val everVisible = remember(everVisibleCsv) {
        everVisibleCsv.split(',').mapNotNull { it.toLongOrNull() }.toSet()
    }

    // New rotation page / new batch / changed rating: start from the top and
    // reset the ever-visible set so the refresh merges everything again.
    val scrollKey = "${state.rotationOffset}|${state.minRating}|${batch.generatedAt}"
    var lastHandledScrollKey by rememberSaveable { mutableStateOf(scrollKey) }
    LaunchedEffect(scrollKey) {
        if (scrollKey != lastHandledScrollKey) {
            lastHandledScrollKey = scrollKey
            everVisibleCsv = ""
            listState.scrollToItem(0)
        }
    }

    // Manually blocked work groups are hidden as a whole in the recommendation
    // feed too (all known members of the group).
    val blockedGroupIds = dedupeSnapshot.blockedGroupIds
    val sourceRecommended = remember(state.displayedItems, groupsByGid, blockedGroupIds, dedupeEnabled) {
        if (!dedupeEnabled) {
            state.displayedItems
        } else {
            state.displayedItems.filter { item ->
                groupsByGid[item.gallery.gid]?.id !in blockedGroupIds
            }
        }
    }
    val plan = remember(sourceRecommended, groupsByGid, everVisibleCsv, dedupeEnabled) {
        if (!dedupeEnabled) {
            DedupeVisibilityPlanner.plan(sourceRecommended.map { it.gallery }, emptyMap(), emptySet())
        } else {
            DedupeVisibilityPlanner.plan(
                items = sourceRecommended.map { it.gallery },
                groupsByGid = groupsByGid,
                everVisibleGids = everVisible,
                mergeEverVisible = false,
            )
        }
    }
    val visibleGids = remember(plan) { plan.items.map { it.gid } }
    val hiddenCount = plan.hiddenCount
    val groupByGid = remember(plan, groupsByGid) {
        plan.items.mapNotNull { display ->
            groupsByGid[display.gid]?.let { display.gid to it }
        }.toMap()
    }
    var dialogGroup by remember { mutableStateOf<DedupeGroupInfo?>(null) }

    // Track which gids actually entered the viewport; queue gdata only for
    // those and hash only already-cached thumbnails. Header rows: the header
    // card plus an optional refresh-failure notice row (recomputed on every
    // composition so the index mapping stays correct when the notice appears).
    val headerRowCount = 1 + if (!state.cacheNotice.isNullOrBlank()) 1 else 0
    LaunchedEffect(listState, headerRowCount, plan) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.map { it.index } }
            .collect { indices ->
                val visible = indices.filter { it >= headerRowCount && it < headerRowCount + plan.items.size }
                    .mapNotNull { idx -> plan.items.getOrNull(idx - headerRowCount)?.item }
                if (visible.isEmpty()) return@collect
                val current = everVisibleCsv.split(',').mapNotNull { it.toLongOrNull() }.toMutableSet()
                var changed = false
                for (item in visible) {
                    if (current.add(item.gid)) changed = true
                }
                if (changed) everVisibleCsv = current.sorted().joinToString(",")
                dedupe?.onItemsVisible(visible)
                visible.forEach { dedupe?.requestCoverHash(it) }
            }
    }

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "recommendation_header") {
            RecommendationHeader(
                batch = batch,
                state = state,
                onRefresh = onRefresh,
                onRotate = onRotate,
                onSelectMinRating = onSelectMinRating,
                onUndoNotInterested = onUndoNotInterested,
                canUndoNotInterested = canUndoNotInterested,
            )
        }
        val notice = state.cacheNotice
        if (!notice.isNullOrBlank()) {
            item(key = "recommendation_notice") {
                RecommendationNoticeCard(text = notice, onRetry = onRefresh)
            }
        }
        if (plan.items.isEmpty()) {
            item(key = "recommendation_empty") {
                RecommendationFilterEmpty(
                    minRating = state.minRating,
                    totalCount = batch.items.size,
                    afterExclusionCount = state.afterExclusionCount,
                    afterRatingCount = state.afterRatingCount,
                    includeFavorited = batch.includeFavorited,
                    onClearFilter = { onSelectMinRating(0) },
                    onRefresh = onRefresh,
                )
            }
        } else {
            itemsIndexed(
                items = plan.items,
                key = { index, display -> "recommendation_${display.gid}_$index" },
            ) { _, display ->
                val recommended = state.displayedItems.firstOrNull { it.gallery.gid == display.gid }
                if (recommended == null) {
                    GalleryListCard(
                        item = display.item,
                        onClick = { onOpenGallery(display.item) },
                    )
                } else {
                    RecommendationCard(
                        item = recommended,
                        translations = state.tagTranslations,
                        versionCount = display.versionCount,
                        hasPendingMerge = display.hasPendingMerge,
                        onOpenGallery = { onOpenGallery(recommended.gallery) },
                        onNotInterested = { onNotInterested(recommended) },
                        onOpenGroup = {
                            groupByGid[display.gid]?.let { dialogGroup = it }
                        },
                    )
                }
            }
            item(key = "recommendation_footer") {
                RecommendationFooter(
                    shown = plan.items.size,
                    eligible = state.eligibleCount,
                    total = batch.items.size,
                    hiddenCount = hiddenCount,
                )
            }
        }
    }

    val activeDialogGroup = dialogGroup
    if (activeDialogGroup != null && dedupe != null) {
        DedupeGroupDialog(
            group = activeDialogGroup,
            snapshot = dedupeSnapshot,
            onOpenVersion = { gid, token ->
                dialogGroup = null
                onOpenGif(gid, token)
            },
            onSplit = { gid -> dedupe.splitGid(gid); dialogGroup = null },
            onMerge = { a, b -> dedupe.mergeGroups(a, b); dialogGroup = null },
            onBlock = { groupId, blocked -> dedupe.setBlocked(groupId, blocked) },
            onRestoreAuto = { gid -> dedupe.restoreAuto(gid); dialogGroup = null },
            onDismiss = { dialogGroup = null },
        )
    }
}

/**
 * One recommendation card: the normal gallery card plus the 1.2 explainability
 * row (matched tags), the "not interested" action and the version badge for a
 * deduplicated work group.
 */
@Composable
private fun RecommendationCard(
    item: RecommendedGallery,
    translations: Map<String, String>,
    versionCount: Int,
    hasPendingMerge: Boolean,
    onOpenGallery: () -> Unit,
    onNotInterested: () -> Unit,
    onOpenGroup: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        GalleryListCard(
            item = item.gallery,
            onClick = onOpenGallery,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val tags = item.matchedTags.take(3)
            Text(
                text = if (tags.isEmpty()) {
                    item.primaryReason.ifBlank { "推荐" }
                } else {
                    "命中：" + tags.joinToString(" · ") { fullName ->
                        translations[fullName]?.takeIf { it.isNotBlank() }
                            ?: fullName.substringAfter(':', fullName)
                    }
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (versionCount > 1) {
                TextButton(
                    onClick = onOpenGroup,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                ) {
                    Text(
                        text = if (hasPendingMerge) "同作品 $versionCount 个版本" else "$versionCount 个版本",
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
            TextButton(
                onClick = onNotInterested,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
            ) {
                Text("不感兴趣", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun RecommendationHeader(
    batch: RecommendationBatch,
    state: RecommendationUiState,
    onRefresh: () -> Unit,
    onRotate: () -> Unit,
    onSelectMinRating: (Int) -> Unit,
    onUndoNotInterested: () -> Unit,
    canUndoNotInterested: Boolean,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "为你推荐",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = recommendationSummary(batch),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (state.refreshing) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = "刷新中…",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(
                    onClick = onRotate,
                    enabled = state.canRotate,
                    shape = RoundedCornerShape(13.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                ) {
                    Text("换一批", style = MaterialTheme.typography.labelLarge)
                }
                OutlinedButton(
                    onClick = onRefresh,
                    enabled = !state.refreshing,
                    shape = RoundedCornerShape(13.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("刷新", style = MaterialTheme.typography.labelLarge)
                }
                if (canUndoNotInterested) {
                    TextButton(onClick = onUndoNotInterested) {
                        Text("撤销“不感兴趣”", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.65f),
                contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Info,
                        contentDescription = null,
                        modifier = Modifier
                            .padding(top = 1.dp)
                            .size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "请勿频繁刷新：推荐生成会读取收藏页并搜索多个标签，刷新太快可能触发站点临时封禁（建议间隔数分钟以上）。",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            RatingFilterRow(minRating = state.minRating, onSelect = onSelectMinRating)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RatingFilterRow(
    minRating: Int,
    onSelect: (Int) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = "评分筛选（仅在本机过滤当前推荐）",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val chipColors = FilterChipDefaults.filterChipColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            listOf(0 to "不限", 3 to "3 星以上", 4 to "4 星以上").forEach { (value, label) ->
                FilterChip(
                    selected = minRating == value,
                    onClick = { onSelect(value) },
                    label = { Text(label) },
                    colors = chipColors,
                )
            }
        }
    }
}

/** Light notice kept on screen when a manual/automatic refresh fails but the old batch is still shown. */
@Composable
private fun RecommendationNoticeCard(
    text: String,
    onRetry: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.22f)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Outlined.Info,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onRetry) {
                Text("重试", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
private fun RecommendationFilterEmpty(
    minRating: Int,
    totalCount: Int,
    afterExclusionCount: Int,
    afterRatingCount: Int,
    includeFavorited: Boolean,
    onClearFilter: () -> Unit,
    onRefresh: () -> Unit,
) {
    val reason = recommendationEmptyReason(
        totalCount = totalCount,
        afterExclusionCount = afterExclusionCount,
        afterRatingCount = afterRatingCount,
    ) ?: RecommendationEmptyReason.POOL_EMPTY
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = when (reason) {
                    RecommendationEmptyReason.POOL_EMPTY -> "暂时没有匹配的候选作品"
                    RecommendationEmptyReason.ALL_EXCLUDED ->
                        if (includeFavorited) "候选都已读过" else "候选都已读过或已收藏"
                    RecommendationEmptyReason.RATING_FILTERED -> "没有符合评分的候选"
                },
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = when (reason) {
                    RecommendationEmptyReason.POOL_EMPTY ->
                        "已根据你的标签画像搜索候选，但这批搜索没有返回可推荐的作品。可以重新生成，或稍后再试。"
                    RecommendationEmptyReason.ALL_EXCLUDED -> if (includeFavorited) {
                        "这批推荐里未收藏的候选都已读过，已从推荐流中移除。可以重新生成一批，或稍后再看。"
                    } else {
                        "这批推荐里的候选都已读过或已收藏，已从推荐流中移除。可以重新生成一批，或稍后再看。"
                    }
                    RecommendationEmptyReason.RATING_FILTERED ->
                        "当前按“$minRating 星以上”在本机筛选后没有剩余作品。列表评分为约值；可以改为“不限”查看其余候选。"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(12.dp))
            if (reason == RecommendationEmptyReason.RATING_FILTERED) {
                Button(
                    onClick = onClearFilter,
                    shape = RoundedCornerShape(13.dp),
                ) {
                    Text("改为不限")
                }
            } else {
                Button(
                    onClick = onRefresh,
                    shape = RoundedCornerShape(13.dp),
                ) {
                    Text("重新生成")
                }
            }
        }
    }
}

@Composable
private fun RecommendationFooter(
    shown: Int,
    eligible: Int,
    total: Int,
    hiddenCount: Int,
) {
    val text = buildString {
        if (hiddenCount > 0) {
            append("已折叠 ")
            append(hiddenCount)
            append(" 项")
            append(" · ")
        }
        append("已展示 ")
        append(shown)
        append(" 部")
        if (eligible != total) {
            append(" · 可展示候选 ")
            append(eligible)
            append(" 部")
        }
        append(" · 候选池共 ")
        append(total)
        append(" 部")
        if (eligible > shown) append(" · 点“换一批”继续看")
    }
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
    )
}
