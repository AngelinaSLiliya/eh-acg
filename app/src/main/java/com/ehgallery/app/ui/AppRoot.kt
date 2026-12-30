package com.ehgallery.app.ui

import android.net.Uri
import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Favorite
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.ehgallery.app.AppContainer
import com.ehgallery.app.BuildConfig
import com.ehgallery.app.data.model.SearchCriteria
import com.ehgallery.app.data.net.diagnostic.DiagnosticProbe
import com.ehgallery.app.data.net.diagnostic.GuestHttp
import com.ehgallery.app.data.net.diagnostic.NetworkDiagnostic
import com.ehgallery.app.data.update.UpdateState
import com.ehgallery.app.ui.favorites.FavoritesRoute
import com.ehgallery.app.ui.gallery.CardFavoriteProvider
import com.ehgallery.app.ui.gallery.GalleryDetailRoute
import com.ehgallery.app.ui.history.HistoryRoute
import com.ehgallery.app.ui.login.LoginRoute
import com.ehgallery.app.ui.login.WebLoginRoute
import com.ehgallery.app.ui.reader.ReaderRoute
import com.ehgallery.app.ui.search.SearchRoute
import com.ehgallery.app.ui.settings.SettingsRoute
import com.ehgallery.app.ui.startup.NetworkDiagnosticSaver
import com.ehgallery.app.ui.startup.NetworkProblemDialog
import com.ehgallery.app.ui.startup.SPLASH_DURATION_MS
import com.ehgallery.app.ui.startup.SPLASH_FADE_OUT_MS
import com.ehgallery.app.ui.startup.SplashOverlay
import com.ehgallery.app.ui.startup.StartupStage
import com.ehgallery.app.ui.startup.UpdateAvailableDialog
import com.ehgallery.app.ui.startup.UpdateDownloadingDialog
import com.ehgallery.app.ui.startup.UpdateInstallPermissionDialog
import com.ehgallery.app.ui.startup.UpdateInstallingDialog
import com.ehgallery.app.ui.startup.UpdateReadyDialog
import com.ehgallery.app.ui.startup.updateDialogKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

object Routes {
    const val MAIN = "main"
    const val HOME = "home"
    const val SEARCH = "search"
    const val FAVORITES = "favorites"
    const val HISTORY = "history"
    const val SETTINGS = "settings"
    const val LOGIN = "login"
    const val WEB_LOGIN = "web_login"
    const val TAG_SEARCH_PATTERN = "tag_search?tag={tag}"
    const val UPLOADER_SEARCH_PATTERN = "uploader_search?uploader={uploader}"

    fun gallery(gid: Long, token: String) = "gallery/$gid/$token"
    fun reader(gid: Long, token: String, page: Int, offline: Boolean = false) =
        "reader/$gid/$token?page=$page&offline=$offline"
    fun tagSearch(tag: String) = "tag_search?tag=${Uri.encode(tag)}"
    fun uploaderSearch(uploader: String) = "uploader_search?uploader=${Uri.encode(uploader)}"
}

@Composable
fun AppRoot(container: AppContainer) {
    val navController = rememberNavController()
    val repository = container.repository
    val prefs = container.prefs
    val updateManager = container.updateManager
    val lifecycleOwner = LocalLifecycleOwner.current

    // ---------------------------------------------------------------------
    // 1.2.0 launch sequence: 2 s splash → startup dialog queue
    // (network problem → update → version announcement). The splash is a pure
    // overlay: the shell below is already composed, so nothing blocks the
    // main thread and the network / update checks run in the background.
    // ---------------------------------------------------------------------

    // Splash: shown on the first frame and hidden after SPLASH_DURATION_MS.
    // The start timestamp is saveable, so rotating mid-splash does not restart
    // the two seconds and a finished splash is never replayed on rotation,
    // returning from the background or a saved-state restore.
    val splashStartedAt by rememberSaveable { mutableStateOf(SystemClock.elapsedRealtime()) }
    var splashVisible by rememberSaveable { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        if (splashVisible) {
            val elapsed = SystemClock.elapsedRealtime() - splashStartedAt
            val remaining = (SPLASH_DURATION_MS - elapsed).coerceAtLeast(0L)
            if (remaining > 0L) delay(remaining)
            splashVisible = false
        }
    }

    // Automatic guest network check (strictly cookie-less client, 10 s hard
    // limit inside DiagnosticProbe; a timed-out run has hasStartupProblem() ==
    // false and is silently ignored). The result is saveable: once it arrived
    // it is never probed again for this launch, and rotating the device keeps
    // the problem dialog (and its "查看诊断详情" payload) intact. If rotation
    // cancels an in-flight probe, the null result makes the effect run it again.
    var networkDiagnostic by rememberSaveable(stateSaver = NetworkDiagnosticSaver) {
        mutableStateOf<NetworkDiagnostic?>(null)
    }
    LaunchedEffect(Unit) {
        if (networkDiagnostic == null) {
            networkDiagnostic = withContext(Dispatchers.IO) {
                DiagnosticProbe(client = GuestHttp.createClient(), startup = true).diagnose()
            }
        }
    }

    // Startup update check: silent on failure (the manager returns to Idle and
    // never throws for network errors), throttled to once per 24 h inside the
    // manager. Re-running this effect after rotation is harmless: a completed
    // or cancelled attempt already recorded lastCheckMs, so it returns
    // Throttled without another network request.
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { updateManager.checkForUpdates(manual = false) }
    }
    val updateState by updateManager.state.collectAsStateWithLifecycle()

    // When the user comes back from the system "install unknown apps" screen or
    // from the package installer, let the manager retry / reset the install.
    DisposableEffect(lifecycleOwner, updateManager) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                updateManager.onResumeAfterInstallPermission()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // ---- Startup dialog queue state (all saveable) ----
    // Only one stage is active at a time and therefore only one dialog can be
    // on screen. The stage name is saved so a dismissed dialog never comes back
    // after rotation; dismissed dialogs advance the stage permanently.
    var stageName by rememberSaveable { mutableStateOf(StartupStage.NETWORK.name) }
    // Diagnostic handed to SettingsRoute when the user taps "查看诊断详情".
    var pendingNetworkDiagnostic by rememberSaveable(stateSaver = NetworkDiagnosticSaver) {
        mutableStateOf<NetworkDiagnostic?>(null)
    }

    // 1.3.0 bottom-tab pager state. selectedTab is hoisted so pushed pages that
    // still show the bottom bar (tag search / uploader homepage) can switch back
    // into the main pager through the same controller.
    var selectedTab by rememberSaveable { mutableStateOf(Routes.HOME) }
    var searchFocusRequest by rememberSaveable { mutableIntStateOf(0) }
    var searchResetRequest by rememberSaveable { mutableIntStateOf(0) }
    var settingsResetRequest by rememberSaveable { mutableIntStateOf(0) }

    fun popToMainIfNeeded() {
        if (navController.currentDestination?.route != Routes.MAIN) {
            val popped = navController.popBackStack(Routes.MAIN, inclusive = false)
            if (!popped) {
                navController.navigate(Routes.MAIN) { launchSingleTop = true }
            }
        }
    }

    // Bottom bar tap / Home search button / History "去搜索": explicit tab
    // selection. Search gets an auto-focus request (docked bottom input);
    // Settings always returns to its root page.
    val selectTab: (String) -> Unit = { tab ->
        if (tab == Routes.SEARCH) searchFocusRequest++
        if (tab == Routes.SETTINGS) settingsResetRequest++
        selectedTab = tab
        popToMainIfNeeded()
    }

    // A horizontal swipe settle: keep the selected tab in sync without the
    // tap-only auto-focus request. Swiping into Settings lands on its root.
    // Home's search button / History "去搜索": explicitly start a fresh search
    // (reset any previous results and dock the bottom input with auto-focus).
    // A normal bottom Search tab tap preserves existing results (state memory).
    val openSearchNew: () -> Unit = {
        searchResetRequest++
        searchFocusRequest++
        selectedTab = Routes.SEARCH
        popToMainIfNeeded()
    }

    val onPagerTabSelected: (String) -> Unit = { tab ->
        selectedTab = tab
        if (tab == Routes.SETTINGS) settingsResetRequest++
    }
    // Key of an update dialog the user explicitly closed while the manager kept
    // the underlying state (ReadyToInstall "稍后", permission / installer
    // prompts). Suppresses an immediate re-open of the very same dialog.
    var updateDismissedKey by rememberSaveable { mutableStateOf<String?>(null) }
    val seenAnnouncementVersion by prefs.lastSeenAnnouncementVersion.collectAsStateWithLifecycle()

    val openSettingsRoot: () -> Unit = {
        // Startup network problem → SettingsRoute handles initialNetworkDiagnostic
        // and opens the network page. Do not bump settingsResetRequest here so
        // that landing page is not overridden by a reset-to-root effect.
        selectedTab = Routes.SETTINGS
        popToMainIfNeeded()
    }

    // Queue advancement. Each stage either shows its dialog (and stays put until
    // the dialog's callbacks move it on) or advances to the next stage:
    //  - NETWORK: wait for the splash to finish and for the async check result;
    //    no startup problem (including a timeout) → silently go to UPDATE.
    //  - UPDATE: wait while the startup check is in flight; show whatever dialog
    //    the current UpdateState implies; when there is none (Idle, Disabled,
    //    UpToDate, Skipped, Error, manual Checking) or the user dismissed the
    //    dialog → ANNOUNCEMENT.
    //  - ANNOUNCEMENT: show WhatsNewDialog unless this version was already seen;
    //    its onDismiss records the version and goes to DONE.
    LaunchedEffect(
        stageName,
        splashVisible,
        networkDiagnostic,
        updateState,
        updateDismissedKey,
        seenAnnouncementVersion,
    ) {
        when (stageName) {
            StartupStage.NETWORK.name -> {
                if (splashVisible) return@LaunchedEffect
                val diagnostic = networkDiagnostic ?: return@LaunchedEffect
                if (!diagnostic.hasStartupProblem()) {
                    stageName = StartupStage.UPDATE.name
                }
            }
            StartupStage.UPDATE.name -> {
                val state = updateState
                if (state is UpdateState.Checking && !state.manual) return@LaunchedEffect
                val key = updateDialogKey(state)
                if (key != null && key != updateDismissedKey) return@LaunchedEffect
                stageName = StartupStage.ANNOUNCEMENT.name
            }
            StartupStage.ANNOUNCEMENT.name -> {
                if (seenAnnouncementVersion == BuildConfig.VERSION_NAME) {
                    stageName = StartupStage.DONE.name
                }
            }
            else -> Unit
        }
    }

    val networkProblem = networkDiagnostic?.takeIf { it.hasStartupProblem() }
    val currentUpdateKey = updateDialogKey(updateState)
    val showNetworkDialog = stageName == StartupStage.NETWORK.name &&
        !splashVisible && networkProblem != null
    val showUpdateDialog = stageName == StartupStage.UPDATE.name &&
        currentUpdateKey != null && currentUpdateKey != updateDismissedKey
    val showAnnouncement = stageName == StartupStage.ANNOUNCEMENT.name &&
        seenAnnouncementVersion != BuildConfig.VERSION_NAME

    Box(modifier = Modifier.fillMaxSize()) {
        // 1.3.0: one global card-favorite host. Every GalleryListCard in any
        // screen automatically gets the bottom-right heart + shared sheet.
        CardFavoriteProvider(
            repository = repository,
            onRequireLogin = { navController.navigate(Routes.LOGIN) },
        ) {
        NavHost(
            navController = navController,
            startDestination = Routes.MAIN,
            modifier = Modifier.fillMaxSize(),
        ) {
            composable(Routes.MAIN) {
                MainTabsHost(
                    repository = repository,
                    prefs = prefs,
                    updateManager = updateManager,
                    selectedTab = selectedTab,
                    onTabSelected = selectTab,
                    onPagerTabSelected = onPagerTabSelected,
                    searchFocusRequest = searchFocusRequest,
                    searchResetRequest = searchResetRequest,
                    onOpenSearchNew = openSearchNew,
                    settingsResetRequest = settingsResetRequest,
                    pendingNetworkDiagnostic = pendingNetworkDiagnostic,
                    onDiagnosticConsumed = { pendingNetworkDiagnostic = null },
                    onOpenGallery = { item ->
                        navController.navigate(Routes.gallery(item.gid, item.token))
                    },
                    onOpenLogin = { navController.navigate(Routes.LOGIN) },
                    onOpenReader = { readerGid, readerToken, page ->
                        navController.navigate(Routes.reader(readerGid, readerToken, page))
                    },
                    onOpenOfflineReader = { galleryGid, galleryToken, page ->
                        navController.navigate(Routes.reader(galleryGid, galleryToken, page, offline = true))
                    },
                )
            }
            composable(
                route = Routes.TAG_SEARCH_PATTERN,
                arguments = listOf(
                    navArgument("tag") { type = NavType.StringType },
                ),
            ) { entry ->
                val tag = entry.arguments?.getString("tag").orEmpty()
                TabScaffold(
                    selectedRoute = Routes.SEARCH,
                    onTabSelected = selectTab,
                ) { padding ->
                    SearchRoute(
                        repository = repository,
                        prefs = prefs,
                        onOpenGallery = { item ->
                            navController.navigate(Routes.gallery(item.gid, item.token))
                        },
                        onOpenLogin = { navController.navigate(Routes.LOGIN) },
                        onOpenSettings = { selectTab(Routes.SETTINGS) },
                        modifier = Modifier.padding(padding),
                        initialCriteria = SearchCriteria(tags = listOf(tag)),
                        onBack = { navController.popBackStack() },
                    )
                }
            }
            composable(
                route = Routes.UPLOADER_SEARCH_PATTERN,
                arguments = listOf(
                    navArgument("uploader") { type = NavType.StringType },
                ),
            ) { entry ->
                val uploader = entry.arguments?.getString("uploader").orEmpty()
                TabScaffold(
                    selectedRoute = Routes.SEARCH,
                    onTabSelected = selectTab,
                ) { padding ->
                    SearchRoute(
                        repository = repository,
                        prefs = prefs,
                        onOpenGallery = { item ->
                            navController.navigate(Routes.gallery(item.gid, item.token))
                        },
                        onOpenLogin = { navController.navigate(Routes.LOGIN) },
                        onOpenSettings = { selectTab(Routes.SETTINGS) },
                        modifier = Modifier.padding(padding),
                        initialCriteria = SearchCriteria(uploader = uploader),
                        onBack = { navController.popBackStack() },
                        uploaderPage = uploader,
                    )
                }
            }
            composable(
                route = "gallery/{gid}/{token}",
                arguments = listOf(
                    navArgument("gid") { type = NavType.LongType },
                    navArgument("token") { type = NavType.StringType },
                ),
            ) { entry ->
                val gid = entry.arguments?.getLong("gid") ?: return@composable
                val token = entry.arguments?.getString("token") ?: return@composable
                GalleryDetailRoute(
                    repository = repository,
                    prefs = prefs,
                    gid = gid,
                    token = token,
                    onBack = { navController.popBackStack() },
                    onOpenReader = { readerGid, readerToken, page ->
                        navController.navigate(Routes.reader(readerGid, readerToken, page))
                    },
                    onOpenOfflineReader = { galleryGid, galleryToken ->
                        navController.navigate(Routes.reader(galleryGid, galleryToken, -1, offline = true))
                    },
                    onOpenLogin = { navController.navigate(Routes.LOGIN) },
                    onSearchTag = { tag ->
                        navController.navigate(Routes.tagSearch(tag.fullName))
                    },
                    onSearchUploader = { uploader ->
                        navController.navigate(Routes.uploaderSearch(uploader))
                    },
                    onOpenGallery = { item ->
                        navController.navigate(Routes.gallery(item.gid, item.token))
                    },
                )
            }
            composable(
                route = "reader/{gid}/{token}?page={page}&offline={offline}",
                arguments = listOf(
                    navArgument("gid") { type = NavType.LongType },
                    navArgument("token") { type = NavType.StringType },
                    navArgument("page") {
                        type = NavType.IntType
                        defaultValue = -1
                    },
                    navArgument("offline") {
                        type = NavType.BoolType
                        defaultValue = false
                    },
                ),
            ) { entry ->
                val gid = entry.arguments?.getLong("gid") ?: return@composable
                val token = entry.arguments?.getString("token") ?: return@composable
                val startPage = entry.arguments?.getInt("page", -1) ?: -1
                val offlineDirect = entry.arguments?.getBoolean("offline", false) ?: false
                ReaderRoute(
                    repository = repository,
                    prefs = prefs,
                    gid = gid,
                    token = token,
                    startPage = startPage,
                    offlineDirect = offlineDirect,
                    onBack = { navController.popBackStack() },
                    onOpenLogin = { navController.navigate(Routes.LOGIN) },
                )
            }
            composable(Routes.LOGIN) {
                LoginRoute(
                    repository = repository,
                    onBack = { navController.popBackStack() },
                    onWebLogin = { navController.navigate(Routes.WEB_LOGIN) },
                )
            }
            composable(Routes.WEB_LOGIN) {
                WebLoginRoute(
                    repository = repository,
                    onBack = { navController.popBackStack() },
                    onLoggedIn = {
                        val popped = navController.popBackStack(Routes.LOGIN, inclusive = true)
                        if (!popped) navController.popBackStack()
                    },
                )
            }
        }
        }

        // Splash overlay on top of the already-composed shell. It fades out
        // after two seconds; the pointerInput consumes touches so taps during
        // the splash never reach the content underneath.
        AnimatedVisibility(
            visible = splashVisible,
            enter = EnterTransition.None,
            exit = fadeOut(animationSpec = tween(durationMillis = SPLASH_FADE_OUT_MS)),
            modifier = Modifier.fillMaxSize(),
        ) {
            SplashOverlay(
                versionName = BuildConfig.VERSION_NAME,
                modifier = Modifier.pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            awaitPointerEvent().changes.forEach { it.consume() }
                        }
                    }
                },
            )
        }
    }

    // ---- Startup dialogs: at most one is composed at any time ----
    when {
        showNetworkDialog && networkProblem != null -> {
            NetworkProblemDialog(
                diagnostic = networkProblem,
                onViewDetails = {
                    // Hand the finished diagnostic to SettingsRoute (it switches
                    // to the network page and injects the result without
                    // probing again) and close the dialog. The rest of the queue
                    // (update → announcement) continues on top of settings.
                    pendingNetworkDiagnostic = networkProblem
                    stageName = StartupStage.UPDATE.name
                    openSettingsRoot()
                },
                onDismiss = {
                    // Closed by hand or by the 10 s auto-close timer: never show
                    // this launch's network problem again.
                    stageName = StartupStage.UPDATE.name
                },
            )
        }
        showUpdateDialog -> {
            when (val state = updateState) {
                is UpdateState.Available -> UpdateAvailableDialog(
                    release = state.release,
                    onDownload = { updateManager.startDownload() },
                    onLater = {
                        updateDismissedKey = currentUpdateKey
                        updateManager.dismiss()
                    },
                    onIgnore = {
                        updateDismissedKey = currentUpdateKey
                        updateManager.skipVersion(state.release.versionName)
                    },
                )
                is UpdateState.Downloading -> UpdateDownloadingDialog(
                    state = state,
                    onCancel = { updateManager.cancelDownload() },
                )
                is UpdateState.ReadyToInstall -> UpdateReadyDialog(
                    release = state.release,
                    onInstall = { updateManager.installDownloaded() },
                    onLater = {
                        // dismiss() intentionally keeps a downloaded package;
                        // remember this dialog so it does not re-open at once.
                        updateDismissedKey = currentUpdateKey
                        updateManager.dismiss()
                    },
                )
                is UpdateState.NeedsInstallPermission -> UpdateInstallPermissionDialog(
                    release = state.release,
                    onOpenSettings = { updateManager.installDownloaded() },
                    onDismiss = { updateDismissedKey = currentUpdateKey },
                )
                is UpdateState.Installing -> UpdateInstallingDialog(
                    onDismiss = { updateDismissedKey = currentUpdateKey },
                )
                else -> Unit
            }
        }
        showAnnouncement -> {
            WhatsNewDialog(
                onDismiss = {
                    prefs.setLastSeenAnnouncementVersion(BuildConfig.VERSION_NAME)
                    stageName = StartupStage.DONE.name
                },
            )
        }
    }
}
