package com.ehgallery.app.ui.favorites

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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.ehgallery.app.data.EhRepository
import com.ehgallery.app.data.local.AppPreferences
import com.ehgallery.app.data.model.FavoriteCategory
import com.ehgallery.app.data.model.GalleryItem
import com.ehgallery.app.ui.components.EmptyState
import com.ehgallery.app.ui.components.ErrorState
import com.ehgallery.app.ui.components.GalleryListCard
import com.ehgallery.app.ui.components.LoadingState
import com.ehgallery.app.ui.gallery.favoriteSlotColor

@Composable
fun FavoritesRoute(
    repository: EhRepository,
    prefs: AppPreferences,
    onOpenGallery: (GalleryItem) -> Unit,
    onOpenLogin: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val vm: FavoritesViewModel = viewModel(
        factory = viewModelFactory {
            initializer { FavoritesViewModel(repository, prefs) }
        },
    )
    val state by vm.state.collectAsStateWithLifecycle()
    val auth by repository.auth.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var removingItem by remember { mutableStateOf<GalleryItem?>(null) }
    // Hoisted above the loading/error/empty branches so returning from a
    // gallery restores the exact scroll position instead of recreating it.
    val listState = rememberLazyListState()

    LaunchedEffect(state.scrollToTopToken) {
        if (state.scrollToTopToken > 0L) {
            listState.scrollToItem(0)
        }
    }

    LaunchedEffect(auth.isLoggedIn) {
        vm.onAuthChanged(auth.isLoggedIn)
    }
    LaunchedEffect(Unit) {
        vm.events.collect { event ->
            when (event) {
                is FavoritesEvent.Message -> snackbarHostState.showSnackbar(event.text)
            }
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            FavoritesHeader(
                loggedIn = auth.isLoggedIn,
                displayName = auth.displayName,
                loading = state.isLoading || state.isLoadingMore,
                onRefresh = vm::refresh,
            )
            if (state.loginRequired || !auth.isLoggedIn) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    EmptyState(
                        icon = Icons.Outlined.Lock,
                        title = "登录后查看收藏",
                        message = "收藏夹、收藏分类与备注会与 e-hentai.org 账号同步。登录后即可在这里管理。",
                        actionLabel = "去登录",
                        onAction = onOpenLogin,
                    )
                }
            } else {
                FavoritesSearchRow(
                    searchText = state.searchText,
                    onSearchTextChange = vm::onSearchTextChange,
                    onSubmit = vm::submitSearch,
                    onClear = vm::clearSearch,
                )
                FavoritesCategoryRow(
                    categories = state.categories,
                    selectedCategory = state.selectedCategory,
                    onSelect = vm::selectCategory,
                )
                FavoritesMetaRow(
                    state = state,
                    hasFilters = state.selectedCategory != null || state.searchText.isNotBlank(),
                )
                if (!state.notice.isNullOrBlank()) {
                    FavoritesNotice(state.notice.orEmpty())
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                ) {
                    when {
                        state.isLoading -> Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            LoadingState(label = "正在同步收藏…")
                        }
                        state.errorMessage != null -> Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            ErrorState(
                                title = "加载收藏失败",
                                message = state.errorMessage.orEmpty(),
                                onRetry = vm::retry,
                            )
                        }
                        state.items.isEmpty() -> {
                            val hasFilters = state.selectedCategory != null || state.searchText.isNotBlank()
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 12.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                EmptyState(
                                    icon = Icons.Outlined.FavoriteBorder,
                                    title = if (hasFilters) "没有匹配的收藏" else "收藏夹还是空的",
                                    message = if (hasFilters) {
                                        "当前分类或搜索条件下没有收藏。可以清除筛选，或去搜索页发现喜欢的画廊。"
                                    } else {
                                        "在画廊详情页点击“收藏”，它就会出现在这里，并按站点收藏夹分类。"
                                    },
                                    actionLabel = if (hasFilters) "清除筛选" else "刷新",
                                    onAction = if (hasFilters) vm::clearAllFilters else vm::refresh,
                                )
                            }
                        }
                        else -> FavoritesList(
                            state = state,
                            listState = listState,
                            onOpenGallery = onOpenGallery,
                            onLongPress = { item ->
                                if (state.removingGid == null) removingItem = item
                            },
                            onLoadMore = vm::loadMore,
                            onRetryMore = vm::loadMore,
                        )
                    }
                }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 12.dp, vertical = 8.dp),
        )
    }

    val pendingRemoval = removingItem
    if (pendingRemoval != null) {
        AlertDialog(
            onDismissRequest = { removingItem = null },
            title = { Text("取消收藏？") },
            text = {
                Text("将《${pendingRemoval.title}》从 e-hentai.org 的收藏中移除。此操作会同步到你的账号。")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        removingItem = null
                        vm.removeFavorite(pendingRemoval)
                    },
                ) {
                    Text("取消收藏", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { removingItem = null }) {
                    Text("保留")
                }
            },
        )
    }
}

@Composable
private fun FavoritesHeader(
    loggedIn: Boolean,
    displayName: String?,
    loading: Boolean,
    onRefresh: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = 20.dp, end = 10.dp, top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = "收藏",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = when {
                    !loggedIn -> "登录后同步站点收藏"
                    !displayName.isNullOrBlank() -> "已登录为 $displayName"
                    else -> "与 e-hentai.org 同步"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        if (loggedIn) {
            if (loading) {
                Box(
                    modifier = Modifier.size(48.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(
                        color = MaterialTheme.colorScheme.primary,
                        strokeWidth = 2.2.dp,
                        modifier = Modifier.size(20.dp),
                    )
                }
            } else {
                IconButton(onClick = onRefresh) {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = "刷新收藏",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FavoritesSearchRow(
    searchText: String,
    onSearchTextChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onClear: () -> Unit,
) {
    val focusManager = LocalFocusManager.current
    val colors = TextFieldDefaults.colors(
        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        focusedIndicatorColor = Color.Transparent,
        unfocusedIndicatorColor = Color.Transparent,
        disabledIndicatorColor = Color.Transparent,
        cursorColor = MaterialTheme.colorScheme.primary,
        focusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant,
        unfocusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    TextField(
        value = searchText,
        onValueChange = onSearchTextChange,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        placeholder = {
            Text(
                text = "搜索收藏（标题、标签、备注）",
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        textStyle = MaterialTheme.typography.bodyMedium,
        singleLine = true,
        shape = RoundedCornerShape(26.dp),
        colors = colors,
        leadingIcon = {
            Icon(
                imageVector = Icons.Outlined.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        trailingIcon = if (searchText.isNotEmpty()) {
            {
                IconButton(onClick = {
                    focusManager.clearFocus()
                    onClear()
                }) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "清除收藏搜索",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            null
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(
            onSearch = {
                focusManager.clearFocus()
                onSubmit()
            },
        ),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FavoritesCategoryRow(
    categories: List<FavoriteCategory>,
    selectedCategory: Int?,
    onSelect: (Int?) -> Unit,
) {
    val focusManager = LocalFocusManager.current
    val chipColors = FilterChipDefaults.filterChipColors(
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
    )
    val totalCount = categories.sumOf { it.count }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilterChip(
            selected = selectedCategory == null,
            onClick = {
                focusManager.clearFocus()
                onSelect(null)
            },
            label = { Text(if (totalCount > 0) "全部 $totalCount" else "全部") },
            colors = chipColors,
        )
        categories.forEach { category ->
            FilterChip(
                selected = selectedCategory == category.index,
                onClick = {
                    focusManager.clearFocus()
                    onSelect(category.index)
                },
                label = {
                    Text(if (category.count > 0) "${category.name} ${category.count}" else category.name)
                },
                leadingIcon = {
                    Box(
                        Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(favoriteSlotColor(category.index)),
                    )
                },
                colors = chipColors,
            )
        }
    }
}

@Composable
private fun FavoritesMetaRow(
    state: FavoritesUiState,
    hasFilters: Boolean,
) {
    if (state.isLoading) return
    val total = if (state.selectedCategory != null) {
        state.categories.firstOrNull { it.index == state.selectedCategory }?.count ?: 0
    } else {
        state.categories.sumOf { it.count }
    }
    if (state.errorMessage != null) return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val countText = when {
            total > 0 -> "共 $total 个收藏"
            state.items.isNotEmpty() -> "已加载 ${state.items.size} 个收藏"
            else -> "收藏"
        }
        Text(
            text = countText,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        if (state.items.isNotEmpty()) {
            Text(
                text = if (hasFilters) "长按可取消收藏" else "长按可取消收藏",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
            )
        }
    }
}

@Composable
private fun FavoritesNotice(text: String) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.8f),
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                imageVector = Icons.Outlined.Info,
                contentDescription = null,
                modifier = Modifier
                    .padding(top = 1.dp)
                    .size(17.dp),
            )
            Spacer(Modifier.width(7.dp))
            Text(text = text, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun FavoritesList(
    state: FavoritesUiState,
    listState: LazyListState,
    onOpenGallery: (GalleryItem) -> Unit,
    onLongPress: (GalleryItem) -> Unit,
    onLoadMore: () -> Unit,
    onRetryMore: () -> Unit,
) {
    val shouldLoadMore by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            info.totalItemsCount > 0 && lastVisible >= info.totalItemsCount - 3
        }
    }
    LaunchedEffect(
        shouldLoadMore,
        state.nextUrl,
        state.isLoadingMore,
        state.loadMoreError,
        state.items.size,
    ) {
        if (shouldLoadMore && state.nextUrl != null && !state.isLoadingMore &&
            state.loadMoreError == null && !state.isLoading
        ) {
            onLoadMore()
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(
            items = state.items,
            key = { it.galleryKey },
        ) { item ->
            Column(Modifier.fillMaxWidth()) {
                GalleryListCard(
                    item = item,
                    onClick = { onOpenGallery(item) },
                    onLongClick = { onLongPress(item) },
                    modifier = Modifier.alpha(if (state.removingGid == item.gid) 0.55f else 1f),
                )
                if (!item.favoriteNote.isNullOrBlank()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 12.dp, top = 4.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Surface(
                            shape = RoundedCornerShape(7.dp),
                            color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.7f),
                            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                        ) {
                            Text(
                                text = "备注",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                        Spacer(Modifier.width(7.dp))
                        Text(
                            text = item.favoriteNote.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(top = 1.dp),
                        )
                    }
                }
            }
        }
        item(key = "favorites_footer") {
            when {
                state.isLoadingMore -> LoadingState(label = "加载更多收藏…")
                state.loadMoreError != null -> Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = state.loadMoreError,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center,
                    )
                    TextButton(onClick = onRetryMore) {
                        Text("重试加载")
                    }
                }
                state.nextUrl == null -> Text(
                    text = "已经到底了 · 共 ${state.items.size} 个收藏",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 14.dp),
                )
                else -> Spacer(Modifier.height(8.dp))
            }
        }
    }
}
