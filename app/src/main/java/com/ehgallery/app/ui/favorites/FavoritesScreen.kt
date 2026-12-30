package com.ehgallery.app.ui.favorites

import androidx.activity.compose.BackHandler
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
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
import com.ehgallery.app.ui.components.BackToTopButton
import com.ehgallery.app.ui.components.EmptyState
import com.ehgallery.app.ui.components.ErrorState
import com.ehgallery.app.ui.components.GalleryListCard
import com.ehgallery.app.ui.components.LoadingState
import com.ehgallery.app.ui.components.LocalGalleryFilter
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
    val favoritesRevision by repository.favoritesRevision.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val focusManager = LocalFocusManager.current
    var removingItem by remember { mutableStateOf<GalleryItem?>(null) }
    // Hoisted above the loading/error/empty branches so returning from a
    // gallery restores the exact scroll position instead of recreating it.
    val listState = rememberLazyListState()

    // The initial value must never trigger a refresh: entering the page is
    // handled by onAuthChanged() (which also compares the revision). Only
    // revision changes observed while this page is composed are forwarded.
    var seenFavoritesRevision by remember { mutableStateOf(favoritesRevision) }

    DisposableEffect(Unit) {
        vm.onScreenEntered()
        onDispose { vm.onScreenLeft() }
    }

    // 1.3.0: consume each scroll-to-top request once. The token lives in the
    // ViewModel, which survives pager page disposal; without remembering the
    // consumed value every return to Favorites would jump back to the top and
    // defeat the "remember scroll position" requirement.
    var handledScrollToTopToken by rememberSaveable { mutableStateOf(0L) }
    LaunchedEffect(state.scrollToTopToken) {
        if (state.scrollToTopToken > handledScrollToTopToken) {
            handledScrollToTopToken = state.scrollToTopToken
            listState.scrollToItem(0)
        }
    }

    LaunchedEffect(auth.isLoggedIn) {
        vm.onAuthChanged(auth.isLoggedIn)
    }

    LaunchedEffect(auth.isLoggedIn, favoritesRevision) {
        if (favoritesRevision == seenFavoritesRevision) return@LaunchedEffect
        seenFavoritesRevision = favoritesRevision
        if (auth.isLoggedIn) {
            // The card heart on this page removed or edited a favorite: refresh
            // in place. Our own removeFavorite() acknowledges its revision so
            // this does not cause a duplicate request.
            vm.onFavoritesRevisionChanged()
        }
    }

    LaunchedEffect(Unit) {
        vm.events.collect { event ->
            when (event) {
                is FavoritesEvent.Message -> snackbarHostState.showSnackbar(event.text)
            }
        }
    }

    // A new local query should show matches from the top, not from wherever the
    // unfiltered list was scrolled to. Favorites still keep their scroll
    // position for tab switches and gallery round-trips (query unchanged): the
    // remembered previous value makes the effect a no-op on re-entry.
    var lastScrollQuery by remember { mutableStateOf(state.searchText) }
    LaunchedEffect(state.searchText) {
        if (state.searchText == lastScrollQuery) return@LaunchedEffect
        lastScrollQuery = state.searchText
        if (state.searchActive && state.searchText.isNotBlank() && listState.firstVisibleItemIndex > 0) {
            listState.scrollToItem(0)
        }
    }

    BackHandler(enabled = state.searchActive) {
        focusManager.clearFocus()
        vm.closeSearch()
    }

    val query = state.searchText.trim()
    val searching = query.isNotEmpty()
    val filteredItems = remember(state.items, state.searchText) {
        LocalGalleryFilter.filter(
            items = state.items,
            query = state.searchText,
            title = { it.title },
            category = { it.category },
        )
    }
    // True while a local search is still pulling the remaining pages (auto
    // walk, or a manual retry that resumes it). Derived from the VM's real
    // loading flags so an interrupted walk never looks like it is still
    // scanning.
    val autoScanning = searching && (state.isAutoFetching || state.isLoadingMore)
    val totalCount = remember(state.categories, state.selectedCategory, state.items.size) {
        val fromCategories = if (state.selectedCategory != null) {
            state.categories.firstOrNull { it.index == state.selectedCategory }?.count ?: 0
        } else {
            state.categories.sumOf { it.count }
        }
        maxOf(fromCategories, state.items.size)
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            FavoritesHeader(
                loggedIn = auth.isLoggedIn,
                displayName = auth.displayName,
                loading = state.isLoading || state.isLoadingMore || state.isRefreshing || state.isAutoFetching,
                searchActive = state.searchActive,
                onOpenSearch = vm::openSearch,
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
                if (state.searchActive) {
                    FavoritesSearchRow(
                        searchText = state.searchText,
                        onSearchTextChange = vm::onSearchTextChange,
                        onSubmit = vm::submitSearch,
                        onClear = vm::clearSearch,
                        onClose = vm::closeSearch,
                    )
                }
                FavoritesCategoryRow(
                    categories = state.categories,
                    selectedCategory = state.selectedCategory,
                    onSelect = vm::selectCategory,
                )
                FavoritesMetaRow(
                    state = state,
                    matchedCount = filteredItems.size,
                    totalCount = totalCount,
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
                        state.items.isEmpty() && searching && (autoScanning || state.loadMoreError != null) -> {
                            FavoritesNoMatchState(
                                query = query,
                                loadedCount = 0,
                                totalCount = totalCount,
                                scanning = autoScanning,
                                failure = if (autoScanning) null else state.loadMoreError,
                                onClearSearch = vm::clearSearch,
                                onRetryMore = vm::loadMore,
                            )
                        }
                        state.items.isEmpty() -> {
                            val hasFilters = state.selectedCategory != null || searching
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 12.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                EmptyState(
                                    icon = Icons.Outlined.FavoriteBorder,
                                    title = if (hasFilters) "没有匹配的收藏" else "收藏夹还是空的",
                                    message = when {
                                        searching && state.selectedCategory != null ->
                                            "当前收藏分类下没有标题或分类包含“$query”的收藏。可以清除搜索，或查看全部分类。"
                                        searching ->
                                            "没有标题或分类包含“$query”的收藏。可以清除搜索，或刷新同步。"
                                        state.selectedCategory != null ->
                                            "当前收藏分类下没有收藏。可以查看全部分类，或去搜索页发现喜欢的画廊。"
                                        else ->
                                            "在画廊详情页点击“收藏”，它就会出现在这里，并按站点收藏夹分类。"
                                    },
                                    actionLabel = when {
                                        searching -> "清除搜索"
                                        hasFilters -> "清除筛选"
                                        else -> "刷新"
                                    },
                                    onAction = when {
                                        searching -> vm::clearSearch
                                        hasFilters -> vm::clearAllFilters
                                        else -> vm::refresh
                                    },
                                    secondaryActionLabel = if (searching && state.selectedCategory != null) {
                                        "查看全部分类"
                                    } else {
                                        null
                                    },
                                    onSecondaryAction = if (searching && state.selectedCategory != null) {
                                        vm::clearAllFilters
                                    } else {
                                        null
                                    },
                                )
                            }
                        }
                        filteredItems.isEmpty() -> FavoritesNoMatchState(
                            query = query,
                            loadedCount = state.items.size,
                            totalCount = totalCount,
                            scanning = autoScanning,
                            failure = state.loadMoreError,
                            onClearSearch = vm::clearSearch,
                            onRetryMore = vm::loadMore,
                        )
                        else -> FavoritesList(
                            state = state,
                            visibleItems = filteredItems,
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
    searchActive: Boolean,
    onOpenSearch: () -> Unit,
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
            if (!searchActive) {
                IconButton(onClick = onOpenSearch) {
                    Icon(
                        imageVector = Icons.Outlined.Search,
                        contentDescription = "搜索收藏",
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
    onClose: () -> Unit,
) {
    val focusManager = LocalFocusManager.current
    val focusRequester = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    // The row only enters composition while search is active (or when the user
    // taps the search icon), so this runs once per opening: wait until the
    // TextField is attached, then focus it, which raises the IME. Retry once if
    // focus was not reported (same pattern as the main search header).
    LaunchedEffect(Unit) {
        var attempt = 0
        while (!focused && attempt < 2) {
            withFrameNanos { }
            runCatching { focusRequester.requestFocus() }
            withFrameNanos { }
            attempt++
        }
    }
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
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextField(
            value = searchText,
            onValueChange = onSearchTextChange,
            modifier = Modifier
                .weight(1f)
                .focusRequester(focusRequester)
                .onFocusChanged { focused = it.isFocused },
            placeholder = {
                Text(
                    text = "搜索收藏（标题、分类）",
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
                    IconButton(onClick = onClear) {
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
                    // Local-only search: the IME action just folds the keyboard.
                    focusManager.clearFocus()
                    onSubmit()
                },
            ),
        )
        Spacer(Modifier.width(2.dp))
        TextButton(
            onClick = {
                focusManager.clearFocus()
                onClose()
            },
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
        ) {
            Text(
                text = "取消",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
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
    matchedCount: Int,
    totalCount: Int,
) {
    if (state.isLoading) return
    if (state.errorMessage != null) return
    val filtering = state.searchText.isNotBlank()
    // The VM starts walking the remaining pages as soon as search opens, so a
    // spinner is shown even before a keyword is typed (no "scanning to match"
    // wording in that case, just the folder count).
    val scanning = state.isAutoFetching || state.isLoadingMore
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (scanning) {
            CircularProgressIndicator(
                color = MaterialTheme.colorScheme.primary,
                strokeWidth = 2.dp,
                modifier = Modifier.size(13.dp),
            )
            Spacer(Modifier.width(6.dp))
        }
        val countText = when {
            filtering -> buildString {
                append("匹配 $matchedCount 个")
                if (scanning) {
                    append(" · 正在扫描剩余收藏（已加载 ${state.items.size}")
                    if (totalCount > 0) append(" / $totalCount")
                    append("）")
                } else if (state.loadMoreError != null && state.nextUrl != null) {
                    append(" · 已加载 ${state.items.size}")
                    if (totalCount > 0) append(" / $totalCount")
                    append("（加载中断）")
                } else if (state.nextUrl == null) {
                    append(" · 已扫描全部 ${state.items.size} 个收藏")
                } else {
                    append(" · 已加载 ${state.items.size}")
                    if (totalCount > 0) append(" / $totalCount")
                }
            }
            totalCount > 0 -> "共 $totalCount 个收藏"
            state.items.isNotEmpty() -> "已加载 ${state.items.size} 个收藏"
            else -> "收藏"
        }
        Text(
            text = countText,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        if (state.items.isNotEmpty() && !filtering) {
            Text(
                text = "长按可取消收藏",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
            )
        }
    }
}

/**
 * Shown when a local search matches none of the loaded favorites. While the
 * remaining pages are still being pulled in, a spinner plus a way out
 * ("清除搜索") is shown instead of a misleading "no match" message.
 */
@Composable
private fun FavoritesNoMatchState(
    query: String,
    loadedCount: Int,
    totalCount: Int,
    scanning: Boolean,
    failure: String?,
    onClearSearch: () -> Unit,
    onRetryMore: () -> Unit,
) {
    if (scanning) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            LoadingState(label = "正在加载剩余收藏以匹配搜索…")
            Text(
                text = "已扫描 $loadedCount${if (totalCount > 0) " / $totalCount" else ""} 个收藏",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            TextButton(onClick = onClearSearch) {
                Text("清除搜索")
            }
        }
        return
    }
    val message = if (failure != null) {
        "已扫描 $loadedCount 个收藏，继续加载失败：$failure。可以重试加载，或清除搜索。"
    } else {
        "已扫描全部 $loadedCount 个收藏，没有标题或分类包含“$query”的收藏。仅按标题与分类搜索。"
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        EmptyState(
            icon = Icons.Outlined.Search,
            title = "没有匹配的收藏",
            message = message,
            actionLabel = if (failure != null) "重试加载" else "清除搜索",
            onAction = if (failure != null) onRetryMore else onClearSearch,
            secondaryActionLabel = if (failure != null) "清除搜索" else null,
            onSecondaryAction = if (failure != null) onClearSearch else null,
        )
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
    visibleItems: List<GalleryItem>,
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
        state.isAutoFetching,
        state.isRefreshing,
        state.loadMoreError,
        state.items.size,
    ) {
        if (shouldLoadMore && state.nextUrl != null && !state.isLoadingMore && !state.isAutoFetching &&
            state.loadMoreError == null && !state.isLoading && !state.isRefreshing
        ) {
            onLoadMore()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 80.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(
                items = visibleItems,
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
                    state.isLoadingMore || state.isAutoFetching -> LoadingState(
                        label = if (state.searchText.isNotBlank()) {
                            "正在加载更多收藏以匹配搜索…"
                        } else {
                            "加载更多收藏…"
                        },
                    )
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
                        text = if (state.searchText.isNotBlank()) {
                            "已扫描全部 ${state.items.size} 个收藏 · 匹配 ${visibleItems.size} 个"
                        } else {
                            "已经到底了 · 共 ${state.items.size} 个收藏"
                        },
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
        BackToTopButton(
            listState = listState,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp),
        )
    }
}
