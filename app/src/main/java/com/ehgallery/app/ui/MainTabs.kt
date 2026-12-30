package com.ehgallery.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ehgallery.app.data.EhRepository
import com.ehgallery.app.data.local.AppPreferences
import com.ehgallery.app.data.model.GalleryItem
import com.ehgallery.app.data.net.diagnostic.NetworkDiagnostic
import com.ehgallery.app.data.update.UpdateManager
import com.ehgallery.app.ui.favorites.FavoritesRoute
import com.ehgallery.app.ui.history.HistoryRoute
import com.ehgallery.app.ui.home.HomeRoute
import com.ehgallery.app.ui.search.SearchRoute
import com.ehgallery.app.ui.settings.SettingsRoute
import kotlinx.coroutines.flow.distinctUntilChanged

/** One entry of the bottom navigation bar (1.3.0: Home comes before Search). */
internal data class TabSpec(
    val route: String,
    val label: String,
    val icon: ImageVector,
    val selectedIcon: ImageVector,
)

/**
 * 1.3.0 bottom navigation: 主页 / 搜索 / 收藏 / 历史 / 设置.
 *
 * The third tab keeps the full in-page title "历史与下载" (HistoryRoute); the
 * bottom label is shortened to "历史" so five tabs fit on small screens.
 */
internal val mainTabs = listOf(
    TabSpec(Routes.HOME, "主页", Icons.Outlined.Home, Icons.Rounded.Home),
    TabSpec(Routes.SEARCH, "搜索", Icons.Outlined.Search, Icons.Rounded.Search),
    TabSpec(Routes.FAVORITES, "收藏", Icons.Outlined.FavoriteBorder, Icons.Rounded.Favorite),
    TabSpec(Routes.HISTORY, "历史", Icons.Outlined.History, Icons.Outlined.History),
    TabSpec(Routes.SETTINGS, "设置", Icons.Outlined.Settings, Icons.Outlined.Settings),
)

/**
 * The bottom bar may only be hidden while both the requested tab and the page
 * actually shown by the pager are Search, and Search's own input is active.
 * During a swipe the selected tab lags the pager by a frame; without the pager
 * check a stale SEARCH selection could leave the bar hidden over Favorites.
 */
internal fun shouldHideMainBottomBar(
    selectedTab: String,
    pagerRoute: String,
    searchInputActive: Boolean,
): Boolean =
    selectedTab == Routes.SEARCH && pagerRoute == Routes.SEARCH && searchInputActive

/**
 * Swipe-to-switch is disabled for the whole duration of a visible IME. This
 * closes the Enter + simultaneous right-swipe race: submitting a search clears
 * focus immediately, but the pager stays locked until the keyboard has fully
 * retracted instead of letting that same gesture advance to Favorites.
 */
internal fun isMainPagerEnabled(
    selectedTab: String,
    imeVisible: Boolean,
    hideBottomBar: Boolean,
    settingsInSubpage: Boolean,
): Boolean =
    !imeVisible && !hideBottomBar && !(selectedTab == Routes.SETTINGS && settingsInSubpage)

/** Shared bottom navigation bar used by the pager shell and pushed tab pages. */
@Composable
internal fun AppBottomBar(
    selectedRoute: String,
    onTabSelected: (String) -> Unit,
) {
    Column {
        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
        )
        NavigationBar(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            tonalElevation = 0.dp,
        ) {
            mainTabs.forEach { tab ->
                val selected = selectedRoute == tab.route
                NavigationBarItem(
                    selected = selected,
                    onClick = { onTabSelected(tab.route) },
                    icon = {
                        Icon(
                            imageVector = if (selected) tab.selectedIcon else tab.icon,
                            contentDescription = tab.label,
                        )
                    },
                    label = { Text(tab.label) },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        selectedTextColor = MaterialTheme.colorScheme.onSurface,
                        indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                )
            }
        }
    }
}

/**
 * Scaffold for pushed pages that still show the bottom navigation bar (tag
 * search / uploader homepage). Tab clicks are routed through the shared tab
 * controller in AppRoot, which pops back to the main pager and selects the tab.
 */
@Composable
internal fun TabScaffold(
    selectedRoute: String,
    onTabSelected: (String) -> Unit,
    content: @Composable (PaddingValues) -> Unit,
) {
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = { AppBottomBar(selectedRoute = selectedRoute, onTabSelected = onTabSelected) },
        content = content,
    )
}

/**
 * 1.3.0 main shell: five tab roots inside a follow-finger HorizontalPager plus
 * the shared bottom bar. Tab roots keep their ViewModels (scoped to the MAIN
 * back-stack entry) and rememberSaveable UI state (via SaveableStateProvider),
 * so switching tabs or rotating preserves scroll positions / search content.
 */
@Composable
internal fun MainTabsHost(
    repository: EhRepository,
    prefs: AppPreferences,
    updateManager: UpdateManager,
    selectedTab: String,
    onTabSelected: (String) -> Unit,
    onPagerTabSelected: (String) -> Unit,
    searchFocusRequest: Int,
    searchResetRequest: Int,
    onOpenSearchNew: () -> Unit,
    settingsResetRequest: Int,
    pendingNetworkDiagnostic: NetworkDiagnostic?,
    onDiagnosticConsumed: () -> Unit,
    onOpenGallery: (GalleryItem) -> Unit,
    onOpenLogin: () -> Unit,
    onOpenReader: (Long, String, Int) -> Unit,
    onOpenOfflineReader: (Long, String, Int) -> Unit,
) {
    val tabRoutes = remember { mainTabs.map { it.route } }
    val initialIndex = tabRoutes.indexOf(selectedTab).coerceAtLeast(0)
    val pagerState = rememberPagerState(initialPage = initialIndex) { tabRoutes.size }
    val stateHolder = rememberSaveableStateHolder()

    // Bottom bar / swipe state.
    var searchInteracting by remember { mutableStateOf(false) }
    var settingsInSubpage by remember { mutableStateOf(false) }
    // Keep the old reference stable for callbacks; reassigned when a tab is
    // selected while the previous page was Search.
    LaunchedEffect(selectedTab) {
        if (selectedTab != Routes.SEARCH) searchInteracting = false
    }

    // External tab selection (bottom bar / Home search button / History "去搜索")
    // drives the pager with an animated horizontal transition.
    LaunchedEffect(selectedTab) {
        val index = tabRoutes.indexOf(selectedTab).coerceAtLeast(0)
        if (pagerState.currentPage != index) {
            pagerState.animateScrollToPage(index)
        }
    }

    // A settle from a user swipe updates the selected tab (without triggering
    // the click-only auto-focus behaviour). Keep the collector alive and read
    // the latest selectedTab through rememberUpdatedState: capturing the plain
    // parameter here made a swipe back to the initial Home page skip
    // onPagerTabSelected (Search bar over Home content). Restarting this effect
    // on every selectedTab change would be wrong too: snapshotFlow emits the
    // current settledPage immediately and could pull a just-tapped tab back.
    val currentSelectedTab by rememberUpdatedState(selectedTab)
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .collect { page ->
                val route = tabRoutes.getOrNull(page) ?: return@collect
                if (route != currentSelectedTab) onPagerTabSelected(route)
            }
    }

    // The pager state is what is actually on screen while a drag settles, and
    // selectedTab is updated one frame later. Requiring both to be Search means
    // a stale selection can never hide the bar over the Favorites page.
    val pagerRoute = tabRoutes.getOrNull(pagerState.currentPage) ?: selectedTab
    val hideBottomBar = shouldHideMainBottomBar(selectedTab, pagerRoute, searchInteracting)
    // Any visible IME owns the gesture layer. In particular, pressing the
    // search key and starting a horizontal drag at the same time must not let
    // the drag advance to Favorites while the keyboard is still closing.
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val pagerEnabled = isMainPagerEnabled(
        selectedTab = selectedTab,
        imeVisible = imeVisible,
        hideBottomBar = hideBottomBar,
        settingsInSubpage = settingsInSubpage,
    )

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            if (!hideBottomBar) {
                AppBottomBar(selectedRoute = selectedTab, onTabSelected = onTabSelected)
            }
        },
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            HorizontalPager(
                state = pagerState,
                userScrollEnabled = pagerEnabled,
                key = { index -> tabRoutes[index] },
                modifier = Modifier.fillMaxSize(),
            ) { page ->
                val route = tabRoutes[page]
                stateHolder.SaveableStateProvider(route) {
                    when (route) {
                        Routes.HOME -> HomeRoute(
                            repository = repository,
                            prefs = prefs,
                            onOpenGallery = onOpenGallery,
                            onOpenLogin = onOpenLogin,
                            onOpenSettings = { onTabSelected(Routes.SETTINGS) },
                            onOpenSearch = onOpenSearchNew,
                            isSelected = selectedTab == Routes.HOME,
                            modifier = Modifier.fillMaxSize(),
                        )
                        Routes.SEARCH -> SearchRoute(
                            repository = repository,
                            prefs = prefs,
                            onOpenGallery = onOpenGallery,
                            onOpenLogin = onOpenLogin,
                            onOpenSettings = { onTabSelected(Routes.SETTINGS) },
                            modifier = Modifier.fillMaxSize(),
                            focusRequest = searchFocusRequest,
                            resetRequest = searchResetRequest,
                            onSearchInteractingChanged = { searchInteracting = it },
                            onReturnHome = { onTabSelected(Routes.HOME) },
                        )
                        Routes.FAVORITES -> FavoritesRoute(
                            repository = repository,
                            prefs = prefs,
                            onOpenGallery = onOpenGallery,
                            onOpenLogin = onOpenLogin,
                            modifier = Modifier.fillMaxSize(),
                        )
                        Routes.HISTORY -> HistoryRoute(
                            repository = repository,
                            prefs = prefs,
                            onOpenGallery = { gid, token ->
                                onOpenGallery(GalleryItem(gid = gid, token = token, title = ""))
                            },
                            onOpenOfflineReader = onOpenOfflineReader,
                            onOpenSearch = onOpenSearchNew,
                            modifier = Modifier.fillMaxSize(),
                        )
                        Routes.SETTINGS -> SettingsRoute(
                            repository = repository,
                            prefs = prefs,
                            onOpenLogin = onOpenLogin,
                            updateManager = updateManager,
                            initialNetworkDiagnostic = pendingNetworkDiagnostic,
                            onDiagnosticConsumed = onDiagnosticConsumed,
                            resetToRootRequest = settingsResetRequest,
                            onSubpageChanged = { settingsInSubpage = it },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
    }
}
