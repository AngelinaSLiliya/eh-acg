package com.ehgallery.app.ui.search

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.activity.compose.BackHandler
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.Velocity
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
import com.ehgallery.app.data.model.GalleryCategory
import com.ehgallery.app.data.model.GalleryItem
import com.ehgallery.app.data.model.SearchCriteria
import com.ehgallery.app.data.model.SearchHistoryEntry
import com.ehgallery.app.data.model.TagSuggestion
import com.ehgallery.app.ui.components.BackToTopButton
import com.ehgallery.app.ui.components.EmptyState
import com.ehgallery.app.ui.components.ErrorState
import com.ehgallery.app.ui.components.GalleryListCard
import com.ehgallery.app.ui.components.LoadingState
import kotlinx.coroutines.flow.MutableStateFlow
import com.ehgallery.app.ui.components.categoryAccent
import com.ehgallery.app.ui.components.shimmer
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt

private val EMPTY_SEARCH_DEDUPE_SNAPSHOT = MutableStateFlow(DedupeStoreSnapshot())

@Composable
private fun SearchError(
    message: String,
    onRetry: () -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        ErrorState(
            title = "搜索失败",
            message = message,
            onRetry = onRetry,
        )
    }
}

@Composable
private fun NoticeCard(text: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                imageVector = Icons.Outlined.Info,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun SearchRoute(
    repository: EhRepository,
    prefs: AppPreferences,
    onOpenGallery: (GalleryItem) -> Unit,
    onOpenLogin: () -> Unit,
    onOpenSettings: () -> Unit = {},
    modifier: Modifier = Modifier,
    /**
     * Opens the screen on a fixed criteria set (gallery tag links) instead of
     * the default feed. The root Search tab leaves this null.
     */
    initialCriteria: SearchCriteria? = null,
    /** Non-null on the tag-search page pushed from a gallery; shown as a back arrow. */
    onBack: (() -> Unit)? = null,
    /**
     * 1.2.1: non-null on the uploader homepage pushed from a gallery's uploader
     * chip. The page is scoped to this uploader (criteria.uploader is locked in
     * the ViewModel); the back row shows "上传者主页 / 上传者 · <name>".
     */
    uploaderPage: String? = null,
    /** 1.3.0 root Search tab: incremented when the user taps Search/Home's search button. */
    focusRequest: Int = 0,
    /** 1.3.0: incremented by Home search button / History "去搜索" for a fresh search (reset + bottom input). */
    resetRequest: Int = 0,
    /** Root Search tab reports whether the IME is visible (hides bottom bar / pauses pager). */
    onSearchInteractingChanged: (Boolean) -> Unit = {},
    /** Root Search tab: clearing via system Back returns to the new Home tab. */
    onReturnHome: () -> Unit = {},
) {
    val rootTab = initialCriteria == null && onBack == null && uploaderPage == null
    val vm: SearchViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                SearchViewModel(
                    repository = repository,
                    prefs = prefs,
                    initialCriteria = initialCriteria,
                    observePendingSearches = initialCriteria == null,
                    searchOnly = rootTab,
                )
            }
        },
    )
    val state by vm.state.collectAsStateWithLifecycle()
    val recommendation by vm.recommendation.collectAsStateWithLifecycle()
    val refreshConfirmRequired by vm.recommendationRefreshConfirmation.collectAsStateWithLifecycle()
    val recommendIntroDismissed by vm.recommendIntroDismissed.collectAsStateWithLifecycle()
    val history by vm.searchHistory.collectAsStateWithLifecycle()
    val searchChineseOnlyDefault by prefs.searchChineseOnlyByDefault.collectAsStateWithLifecycle()
    // Global site-request pause (persisted by the dedupe circuit breaker).
    val dedupePauseSnapshot by (repository.dedupe?.snapshot ?: EMPTY_SEARCH_DEDUPE_SNAPSHOT)
        .collectAsStateWithLifecycle()
    var showFilters by remember { mutableStateOf(false) }
    var showClearHistoryConfirm by remember { mutableStateOf(false) }
    var fieldFocused by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    // Only this screen's own focused field should drive its IME layout and the
    // bottom-bar visibility. The window IME also belongs to the local-search
    // fields on Favorites/History (and those adjacent pager pages stay composed),
    // so bare imeVisible=true would let an off-screen Search page report
    // "interacting" and pull the UI/bar into the wrong state.
    val searchImeVisible = isSearchImeActive(fieldFocused, imeVisible)
    val showSuggestions = fieldFocused &&
        state.fieldText.isNotBlank() &&
        state.tagSuggestions.isNotEmpty()
    // Inline search history: right under the search box while it is focused
    // and empty. Typing switches to the existing tag suggestions instead.
    val showHistory = fieldFocused &&
        state.fieldText.isBlank() &&
        history.isNotEmpty()
    // Only the root Search tab has home content; tag-search pages
    // (initialCriteria != null) always show their normal search results and
    // keep their header fixed.
    val isRoot = rootTab
    val isTagSearchPage = initialCriteria != null || onBack != null
    val isUploaderPage = uploaderPage != null
    // 1.3.0: recommendation/default home lives on the new Home tab. The root
    // Search tab is a pure search screen with a docked bottom input that moves
    // to the top once a search/result state exists.
    val isHome = false
    val isRecommendationHome = false
    val rootIdle = isRoot && state.criteria.isDefault
    val hasSearchState = isRoot && (!state.criteria.isDefault || state.fieldText.isNotBlank())
    // 1.3.0 root Search back behaviour (IME-aware so a keyboard-dismissed focus
    // never swallows Back or keeps the bottom bar hidden):
    //  - keyboard open → first Back only dismisses the keyboard (keeps text);
    //  - docked idle with an unsent draft → clear the draft;
    //  - active search/results → clear the query and return to the Home tab;
    //  - clean idle → default system Back (exit).
    val rootBackEnabled = if (rootIdle) {
        imeVisible || state.fieldText.isNotBlank()
    } else {
        isRoot && hasSearchState && !showFilters
    }
    BackHandler(enabled = rootBackEnabled) {
        when {
            imeVisible -> focusManager.clearFocus()
            rootIdle -> {
                focusManager.clearFocus()
                vm.onFieldChange("")
                vm.resetToIdle()
            }
            else -> {
                focusManager.clearFocus()
                vm.resetToIdle()
                onReturnHome()
            }
        }
    }
    // 1.2.2: team/artist header links open a dedicated-looking tag page.
    val singleTag = initialCriteria?.tags?.singleOrNull()
    val singleTagNs = singleTag?.substringBefore(':', "")?.lowercase().orEmpty()
    val tagPageTitle = when (singleTagNs) {
        "group", "circle" -> "团队主页"
        "artist", "a" -> "作者主页"
        else -> "标签搜索"
    }
    val tagPageSubtitle = when (singleTagNs) {
        "group", "circle" -> "该团队参与的作品"
        "artist", "a" -> "该作者参与的作品"
        else -> "按标签查找画廊"
    }
    // Title of the compact top bar shown while the full SearchHeader is
    // collapsed: recommendation home -> "为你推荐", other home content ->
    // "搜索", and real search results -> "搜索结果".
    val compactSearchTitle = when {
        isUploaderPage -> "上传者主页"
        isRecommendationHome -> "为你推荐"
        isHome -> "搜索"
        else -> "搜索结果"
    }
    val searchFieldFocusRequester = remember { FocusRequester() }
    val softwareKeyboardController = LocalSoftwareKeyboardController.current
    var handledFocusRequest by rememberSaveable { mutableIntStateOf(0) }
    var handledResetRequest by rememberSaveable { mutableIntStateOf(0) }
    suspend fun focusRootSearchField() {
        // FocusRequester can fail on the first frame while the bottom input is
        // still being attached; retry a few frames and only then raise the IME.
        var focused = false
        for (attempt in 0 until 3) {
            withFrameNanos { }
            focused = runCatching { searchFieldFocusRequester.requestFocus() }.isSuccess
            if (focused) break
            delay(60)
        }
        if (focused) softwareKeyboardController?.show()
    }
    // 1.3.0 root Search focus/reset requests:
    //  - a normal Search tab tap (focusRequest) only focuses the bottom input
    //    when the page is already idle; existing results are kept and the
    //    request is consumed so it cannot leak into a later Back-to-idle;
    //  - Home's search button / History "去搜索" (resetRequest) resets to the
    //    docked bottom input and then focuses it (even if results were shown).
    LaunchedEffect(rootIdle, focusRequest, resetRequest) {
        if (!isRoot) return@LaunchedEffect
        if (resetRequest > handledResetRequest) {
            handledResetRequest = resetRequest
            val wasIdle = rootIdle
            vm.resetToIdle()
            if (wasIdle && focusRequest > handledFocusRequest) {
                handledFocusRequest = focusRequest
                focusRootSearchField()
            }
            return@LaunchedEffect
        }
        if (focusRequest > handledFocusRequest) {
            handledFocusRequest = focusRequest
            if (rootIdle) focusRootSearchField()
        }
    }
    LaunchedEffect(searchImeVisible, isRoot) {
        if (isRoot) onSearchInteractingChanged(searchImeVisible)
    }
    // Actual focus state of the search TextField, updated synchronously by its
    // onFocusChanged. Compose 1.7's FocusRequester.requestFocus() returns Unit
    // (it only throws when unattached), so this is how expandHeader() detects
    // whether a request took effect before retrying once.
    val searchFieldFocusState = remember { mutableStateOf(false) }
    // Re-entering the home page (app resume / back from another tab or gallery)
    // lets the VM retry a failed 24h auto-refresh once and apply inputs changed
    // elsewhere; it must not disturb an ongoing search.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, vm) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) vm.onHomeResumed()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Follow-finger collapsing header (root Search only). collapseFraction is
    // 0 for the full SearchHeader and 1 for the 48dp CompactSearchTopBar; the
    // header container's height is driven continuously by that fraction. Real
    // user drags consume nested-scroll delta in onPreScroll (down-drag collapses,
    // up-drag expands); fling/SideEffect/programmatic scrolls never change the
    // fraction. Releasing between the endpoints settles to the nearest end with
    // a short tween. The header is pinned (forced fully open, collapsing
    // forbidden) while focused/suggestions/history/filter-sheet/input-error or
    // on the tag-search page.
    val collapseScope = rememberCoroutineScope()
    val collapseFraction = remember { mutableFloatStateOf(0f) }
    val fullHeaderHeight = remember { mutableIntStateOf(0) }
    val compactBarHeightPx = with(LocalDensity.current) { CompactSearchTopBarHeight.roundToPx() }
    val collapseAnimationJob = remember { arrayOfNulls<Job>(1) }
    val headerPinned = isTagSearchPage ||
        fieldFocused ||
        showSuggestions ||
        showHistory ||
        showFilters ||
        state.inputError != null
    val headerPinnedState = rememberUpdatedState(headerPinned)
    val headerCanCollapseState = rememberUpdatedState(!isTagSearchPage)
    val fieldFocusedState = rememberUpdatedState(fieldFocused)

    fun cancelCollapseAnimation() {
        collapseAnimationJob[0]?.cancel()
        collapseAnimationJob[0] = null
    }

    // Animates the header fully open (fraction -> 0). Only the compact title
    // bar / search icon auto-focus the search field (and thereby raise the IME).
    fun expandHeader(focusSearch: Boolean) {
        val start = collapseFraction.floatValue
        cancelCollapseAnimation()
        if (!focusSearch && start <= 0f) return
        collapseAnimationJob[0] = collapseScope.launch {
            if (start > 0f) {
                animate(
                    initialValue = start,
                    targetValue = 0f,
                    animationSpec = tween(durationMillis = COLLAPSE_ANIMATION_DURATION_MS),
                ) { value, _ -> collapseFraction.floatValue = value }
                collapseFraction.floatValue = 0f
            }
            if (focusSearch) {
                // The full header is composed while fraction < 1 and remains
                // composed at 0. Wait one frame so the expanded header (and its
                // FocusRequester modifier) is definitely attached, then request
                // focus, which raises the keyboard. In Compose 1.7 requestFocus()
                // returns Unit and can throw while the requester is not attached
                // yet, so success is read from the TextField's onFocusChanged
                // state: if the field is still not focused (exception or silent
                // failure), wait one more frame and retry once (max 2 attempts).
                // A persistent failure still leaves the header fully expanded.
                // No input/filter is cleared and the content list is never
                // scrolled.
                var focused = false
                var attempt = 0
                while (!focused && attempt < 2) {
                    withFrameNanos { }
                    runCatching { searchFieldFocusRequester.requestFocus() }
                    focused = searchFieldFocusState.value
                    if (!focused) {
                        // Focus may be reported on the next frame; check once
                        // more before spending the retry.
                        withFrameNanos { }
                        focused = searchFieldFocusState.value
                    }
                    attempt++
                }
            }
        }
    }

    val headerNestedScrollConnection = remember {
        object : NestedScrollConnection {
            @Suppress("DEPRECATION")
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                // Only real user drags move the header. Fling ticks, SideEffect
                // and programmatic scrolls (scrollToItem) must never trigger a
                // collapse or expand.
                val userScroll = source == NestedScrollSource.UserInput ||
                    source == NestedScrollSource.Drag
                if (!userScroll) return Offset.Zero
                if (!headerCanCollapseState.value || headerPinnedState.value) return Offset.Zero
                // A new drag takes over from any running settle/expand animation.
                collapseAnimationJob[0]?.cancel()
                collapseAnimationJob[0] = null
                val rangePx = (fullHeaderHeight.intValue - compactBarHeightPx)
                    .coerceAtLeast(0)
                    .toFloat()
                val result = collapseFractionAfterScroll(
                    currentFraction = collapseFraction.floatValue,
                    availableY = available.y,
                    rangePx = rangePx,
                )
                if (result.fraction != collapseFraction.floatValue) {
                    collapseFraction.floatValue = result.fraction
                }
                if (result.consumedPx != 0f) {
                    // Return only what the header consumed; the remainder is
                    // left for the content list.
                    return Offset(0f, result.consumedPx)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (!headerCanCollapseState.value || headerPinnedState.value) return Velocity.Zero
                val start = collapseFraction.floatValue
                if (start <= 0f || start >= 1f) return Velocity.Zero
                val target = collapseSettleTarget(start)
                collapseAnimationJob[0]?.cancel()
                collapseAnimationJob[0] = collapseScope.launch {
                    animate(
                        initialValue = start,
                        targetValue = target,
                        animationSpec = tween(durationMillis = COLLAPSE_ANIMATION_DURATION_MS),
                    ) { value, _ -> collapseFraction.floatValue = value }
                    collapseFraction.floatValue = target
                }
                // Do not consume fling velocity: inertia scrolls the list only.
                return Velocity.Zero
            }
        }
    }
    // Focus lingering after the IME was dismissed with the system Back gesture
    // keeps `fieldFocused`/headerPinned true, so a content drag could never
    // collapse the header. A real user drag on the page content clears the focus
    // first; on the next frame the pinned check no longer blocks the
    // follow-finger collapse. This connection is attached to the content Column
    // only: scrolling the inline history list inside the header must not dismiss
    // it. showFilters/inputError pins still keep the header open afterwards.
    val contentFocusClearConnection = remember {
        object : NestedScrollConnection {
            @Suppress("DEPRECATION")
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                // Compose 1.7 dispatches user drags as UserInput; Drag is the
                // deprecated alias still used by older scrollable code. Never
                // clear focus for programmatic/side-effect scrolls (scrollToItem).
                val userScroll = source == NestedScrollSource.UserInput ||
                    source == NestedScrollSource.Drag
                if (userScroll && consumed.y != 0f && fieldFocusedState.value) {
                    focusManager.clearFocus()
                }
                return Offset.Zero
            }
        }
    }
    // Pinned states (focus, suggestions, inline history, filter sheet, input
    // error, tag-search page) force the full header open and forbid collapsing.
    LaunchedEffect(headerPinned) {
        if (headerPinned) expandHeader(focusSearch = false)
    }
    // Criteria changes (submit search, clear back to home, category chip,
    // filter apply, tag suggestion...) animate the header open and close the
    // inline tag panel.
    LaunchedEffect(state.criteria, isTagSearchPage) {
        expandHeader(focusSearch = false)
    }
    // Leaving the recommendation home / a mode change (recommendation disabled,
    // fallback, login state, NoFavorites, ...) animates the header open.
    LaunchedEffect(isHome, recommendation.mode) {
        if (isRoot) expandHeader(focusSearch = false)
    }

    val recBatch = recommendation.batch
    // 1.2 removed the home-page tag filter: the filter icon always mirrors the
    // SearchCriteria active-filter count like the full header's filter button.
    val compactFilterBadgeCount = state.criteria.activeFilterCount

    // 1.3.0 animated mode switch: docked bottom input ↔ top search header +
    // results. Going to results the content slides upward (bottom box → top),
    // returning slides back down; both modes share the dialog/sheet state below.
    AnimatedContent(
        targetState = rootIdle,
        transitionSpec = {
            if (targetState) {
                // results → docked input: content moves down
                (slideInVertically { -it / 3 } + fadeIn()) togetherWith
                    (slideOutVertically { it / 3 } + fadeOut())
            } else {
                // docked input → results: content moves up
                (slideInVertically { it / 3 } + fadeIn()) togetherWith
                    (slideOutVertically { -it / 3 } + fadeOut())
            }
        },
        label = "rootSearchMode",
        modifier = modifier,
    ) { idle ->
    if (idle) {
        // 1.3.0 docked bottom search input (root Search tab, no active query).
        // Suggestions/history pop UPWARD above the input; the filter sheet and
        // clear-history dialog below are shared with the result state.
        RootSearchIdle(
            state = state,
            history = history,
            fieldFocused = fieldFocused,
            onFieldFocusedChange = { fieldFocused = it },
            focusRequester = searchFieldFocusRequester,
            focusManager = focusManager,
            onFieldChange = vm::onFieldChange,
            onClearKeyword = {
                vm.onFieldChange("")
                vm.resetToIdle()
            },
            onSubmit = {
                focusManager.clearFocus()
                vm.submitKeyword()
            },
            onSelectSuggestion = { suggestion ->
                focusManager.clearFocus()
                vm.selectTagSuggestion(suggestion)
            },
            onSelectHistory = { entry ->
                focusManager.clearFocus()
                vm.selectHistory(entry)
            },
            onDeleteHistory = vm::deleteHistory,
            onRequestClearHistory = { showClearHistoryConfirm = true },
            imeVisible = searchImeVisible,
            onOpenFilters = {
                focusManager.clearFocus()
                showFilters = true
            },
            modifier = Modifier.fillMaxSize(),
        )
    } else {
    Box(modifier = Modifier.fillMaxSize().then(if (searchImeVisible) Modifier.imePadding() else Modifier)) {
        Column(
            Modifier
                .fillMaxSize()
                // The status-bar inset lives on the page column (not on the
                // header), so the content stays clear of the status bar even
                // while the SearchHeader is collapsed.
                .statusBarsPadding()
                .nestedScroll(headerNestedScrollConnection),
        ) {
            // Continuous follow-finger collapse: the wrapper's height goes from
            // the measured full SearchHeader height down to the 48dp compact bar
            // as collapseFraction goes 0 -> 1 (full header fades/clips out, the
            // compact bar fades in), so no blank area is ever left behind.
            CollapsibleSearchHeader(
                collapseFraction = collapseFraction,
                fullHeaderHeight = fullHeaderHeight,
                onFullHeaderMeasured = { height -> fullHeaderHeight.intValue = height },
                compactBar = {
                    CompactSearchTopBar(
                        title = compactSearchTitle,
                        filterBadgeCount = compactFilterBadgeCount,
                        onExpand = { expandHeader(focusSearch = true) },
                        onFilterClick = {
                            showFilters = true
                        },
                    )
                },
                fullHeader = {
                    SearchHeader(
                        fieldText = state.fieldText,
                        criteria = state.criteria,
                        inputError = state.inputError,
                        focusRequester = searchFieldFocusRequester,
                        history = history,
                        showHistory = showHistory,
                        onSelectHistory = vm::selectHistory,
                        onDeleteHistory = vm::deleteHistory,
                        onRequestClearHistory = { showClearHistoryConfirm = true },
                        onFieldChange = vm::onFieldChange,
                        onSubmit = vm::submitKeyword,
                        onClearKeyword = vm::clearKeyword,
                        onToggleCategory = vm::toggleCategory,
                        onAllCategories = vm::clearCategories,
                        onClearFilters = vm::resetFilters,
                        // The full-height SearchHeader filter button always opens
                        // the original SearchFilterSheet, including on the
                        // recommendation home. Only the collapsed compact title
                        // bar routes to the inline high-frequency tag panel.
                        onOpenFilters = { showFilters = true },
                        onBack = onBack,
                        pageTitle = if (isUploaderPage) "上传者主页" else tagPageTitle,
                        pageSubtitle = if (isUploaderPage) {
                            "上传者 · ${uploaderPage.orEmpty()}"
                        } else {
                            tagPageSubtitle
                        },
                        suggestions = state.tagSuggestions,
                        showSuggestions = showSuggestions,
                        onSelectSuggestion = vm::selectTagSuggestion,
                        onFocusChanged = { focused ->
                            fieldFocused = focused
                            searchFieldFocusState.value = focused
                        },
                    )
                },
            )
            val pauseUntil = dedupePauseSnapshot.pauseUntilMs
            if (pauseUntil > System.currentTimeMillis()) {
                val remainingMinutes =
                    ((pauseUntil - System.currentTimeMillis() + 59_999L) / 60_000L).coerceAtLeast(1L)
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 2.dp),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                ) {
                    Text(
                        text = "站点请求已暂停：" +
                            dedupePauseSnapshot.pauseReason.ifBlank { "站点限速或临时封禁" } +
                            "（约 $remainingMinutes 分钟后恢复；可在 设置 → 推荐 → 合并重复 提前恢复）",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
            // Page content (everything below the header/panel) is wrapped so the
            // focus-clearing connection only sees content scrolls, never the
            // inline history LazyColumn inside the header.
            Column(
                Modifier
                    .fillMaxSize()
                    .nestedScroll(contentFocusClearConnection),
            ) {
                when {
                    isHome && recommendation.mode == RecommendationMode.ACTIVE -> {
                        RecommendationHome(
                            state = recommendation,
                            onOpenGallery = onOpenGallery,
                            onRefresh = vm::refreshRecommendations,
                            onRotate = vm::rotateRecommendations,
                            onCancel = vm::cancelRecommendations,
                            onSelectMinRating = vm::setRecommendMinRating,
                            onNotInterested = vm::notInterested,
                            onUndoNotInterested = vm::undoNotInterested,
                            canUndoNotInterested = recommendation.lastNotInterested != null,
                            dedupe = repository.dedupe,
                            onOpenGif = { gid, token ->
                                onOpenGallery(GalleryItem(gid = gid, token = token, title = ""))
                            },
                        )
                    }
                    else -> Column(Modifier.fillMaxSize()) {
                        if (isHome &&
                            recommendation.mode == RecommendationMode.FALLBACK &&
                            recommendation.needsLogin
                        ) {
                            // Recommendations are enabled but nobody is signed in:
                            // explain the login requirement and offer login. Stays
                            // visible while signed out; the default gallery feed
                            // below keeps working (no recommendation request, no
                            // error page). The NoFavorites fallback never shows
                            // this card.
                            RecommendationLoginCard(
                                onOpenLogin = onOpenLogin,
                                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 2.dp),
                            )
                        }
                        if (isHome &&
                            recommendation.mode == RecommendationMode.FALLBACK &&
                            recommendation.needsPreferences
                        ) {
                            // 1.2 cold start: signed in and enabled, but there are
                            // neither favorites nor liked tag preferences. Prompt to
                            // set tag preferences above the default gallery feed.
                            RecommendationPreferencesCard(
                                onOpenSettings = onOpenSettings,
                                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 2.dp),
                            )
                        }
                        if (isHome &&
                            recommendation.mode == RecommendationMode.DISABLED &&
                            !recommendIntroDismissed
                        ) {
                            // Switch off (default): a dismissible short intro card
                            // above the ordinary default gallery feed. Once closed it
                            // stays hidden (persisted), leaving only the feed.
                            RecommendationIntroCard(
                                onOpenSettings = onOpenSettings,
                                onDismiss = vm::dismissRecommendIntro,
                                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 2.dp),
                            )
                        }
                        SearchContent(
                            state = state,
                            dedupe = repository.dedupe,
                            onOpenGallery = onOpenGallery,
                            onLoadMore = vm::loadMore,
                            onRetryInitial = vm::retryInitial,
                            onRetryMore = vm::retryLoadMore,
                            onClearAll = vm::clearAllAndSearch,
                            )
                    }
                }
            }
        }
    }
    }

        if (showFilters) {
            SearchFilterSheet(
                keyword = state.fieldText.trim(),
                initial = state.criteria,
                onDismiss = { showFilters = false },
                onApply = { filters ->
                    showFilters = false
                    vm.applyFilters(filters)
                },
                defaultChineseOnly = searchChineseOnlyDefault,
            )
        }
        if (refreshConfirmRequired && isHome &&
            recommendation.mode == RecommendationMode.ACTIVE
        ) {
            // Anti-mistap confirmation: a second manual network refresh inside
            // the 3-minute cooldown asks first. "仍要刷新" continues and moves the
            // timer; "取消" sends nothing. "换一批" is local and never shows this.
            AlertDialog(
                onDismissRequest = { vm.cancelRecommendationRefresh() },
                title = { Text("刷新不要太快") },
                text = {
                    Text(
                        "推荐生成会读取收藏页并搜索多个标签，短时间内反复刷新可能触发站点临时封禁" +
                            "（temporarily banned / opening pages too fast）。建议间隔几分钟后再试。",
                    )
                },
                confirmButton = {
                    TextButton(onClick = { vm.confirmRecommendationRefresh() }) {
                        Text("仍要刷新")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { vm.cancelRecommendationRefresh() }) {
                        Text("取消")
                    }
                },
            )
        }
        if (showClearHistoryConfirm) {
            AlertDialog(
                onDismissRequest = { showClearHistoryConfirm = false },
                title = { Text("清空搜索历史？") },
                text = { Text("只会清除本机的搜索记录，不会影响网站上的任何数据。") },
                confirmButton = {
                    TextButton(
                        onClick = {
                            showClearHistoryConfirm = false
                            vm.clearHistory()
                        },
                    ) { Text("清空") }
                },
                dismissButton = {
                    TextButton(onClick = { showClearHistoryConfirm = false }) { Text("取消") }
                },
            )
        }
    }
}

/**
 * 1.3.0 root Search tab, docked input state.
 *
 * The search field (and filter button) sit at the bottom above the IME; search
 * history / tag suggestions open UPWARD so the keyboard never hides them. On
 * submit the screen switches to the normal top SearchHeader + results layout.
 */
@Composable
private fun RootSearchIdle(
    state: SearchUiState,
    history: List<SearchHistoryEntry>,
    fieldFocused: Boolean,
    onFieldFocusedChange: (Boolean) -> Unit,
    focusRequester: FocusRequester,
    focusManager: androidx.compose.ui.focus.FocusManager,
    onFieldChange: (String) -> Unit,
    onClearKeyword: () -> Unit,
    onSubmit: () -> Unit,
    onSelectSuggestion: (TagSuggestion) -> Unit,
    onSelectHistory: (SearchHistoryEntry) -> Unit,
    onDeleteHistory: (String) -> Unit,
    onRequestClearHistory: () -> Unit,
    imeVisible: Boolean,
    onOpenFilters: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val showSuggestions = fieldFocused && state.fieldText.isNotBlank() && state.tagSuggestions.isNotEmpty()
    val showHistory = fieldFocused && state.fieldText.isBlank() && history.isNotEmpty()
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding(),
    ) {
        Box(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "搜索 E-Hentai",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "输入关键词、标题或中文标签",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                )
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (imeVisible) {
                        Modifier.imePadding().navigationBarsPadding()
                    } else {
                        Modifier
                    },
                )
                .padding(top = 4.dp, bottom = 10.dp),
        ) {
            if (showHistory) {
                SearchHistoryPanel(
                    history = history,
                    onSelect = { entry ->
                        focusManager.clearFocus()
                        onSelectHistory(entry)
                    },
                    onDelete = onDeleteHistory,
                    onClear = onRequestClearHistory,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            if (showSuggestions) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .heightIn(max = 280.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    TagSuggestionList(
                        suggestions = state.tagSuggestions,
                        onSelect = { suggestion ->
                            focusManager.clearFocus()
                            onSelectSuggestion(suggestion)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            if (state.inputError != null) {
                Text(
                    text = state.inputError,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 2.dp),
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val textFieldColors = TextFieldDefaults.colors(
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
                    value = state.fieldText,
                    onValueChange = onFieldChange,
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(focusRequester)
                        .onFocusChanged { onFieldFocusedChange(it.isFocused) },
                    placeholder = {
                        Text(
                            text = "搜索标题、关键词或中文标签",
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    textStyle = MaterialTheme.typography.bodyLarge,
                    singleLine = true,
                    shape = RoundedCornerShape(28.dp),
                    colors = textFieldColors,
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.Search,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    trailingIcon = if (state.fieldText.isNotEmpty()) {
                        {
                            IconButton(onClick = {
                                focusManager.clearFocus()
                                onClearKeyword()
                            }) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = "清除关键词",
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
                Spacer(Modifier.width(8.dp))
                val activeFilters = state.criteria.activeFilterCount
                Surface(
                    onClick = {
                        focusManager.clearFocus()
                        onOpenFilters()
                    },
                    modifier = Modifier.size(54.dp),
                    shape = RoundedCornerShape(18.dp),
                    color = if (activeFilters > 0) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    border = BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                    ),
                ) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        BadgedBox(
                            badge = {
                                if (activeFilters > 0) {
                                    Badge(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary,
                                    ) {
                                        Text("$activeFilters")
                                    }
                                }
                            },
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Tune,
                                contentDescription = if (activeFilters > 0) {
                                    "筛选，已启用 $activeFilters 项"
                                } else {
                                    "筛选"
                                },
                                tint = if (activeFilters > 0) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Height of the compact title bar shown while the full header is collapsed. */
private val CompactSearchTopBarHeight = 48.dp

/**
 * Animated container for the collapsing Search header (root Search only).
 *
 * [collapseFraction] drives the height continuously from the measured full
 * [SearchHeader] height (0) down to the 48dp compact title bar (1), clipping the
 * content so no blank area is reserved. The full header is measured with
 * unbounded height (only while essentially expanded, fraction <= 0.001) so its
 * real height is recorded even when the visible container is currently shorter.
 * The compact bar fades in behind the full header, which fades/clips out; at
 * fraction 1 only the compact bar remains composed (and interactive).
 */
@Composable
private fun CollapsibleSearchHeader(
    collapseFraction: State<Float>,
    fullHeaderHeight: State<Int>,
    onFullHeaderMeasured: (Int) -> Unit,
    compactBar: @Composable () -> Unit,
    fullHeader: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val fraction = collapseFraction.value.coerceIn(0f, 1f)
    val density = LocalDensity.current
    val compactHeightPx = with(density) { CompactSearchTopBarHeight.roundToPx() }
    val measuredFullHeightPx = fullHeaderHeight.value
    val fullHeightPx = measuredFullHeightPx.coerceAtLeast(compactHeightPx)
    val currentHeightPx = (fullHeightPx + (compactHeightPx - fullHeightPx) * fraction).roundToInt()
    val sizeModifier = if (measuredFullHeightPx > 0) {
        Modifier
            .height(with(density) { currentHeightPx.toDp() })
            .clipToBounds()
    } else {
        // First frame: wrap the full header so it can be measured; the measured
        // height then drives the fixed-height container from the next frame on.
        Modifier
    }
    Box(modifier = modifier.fillMaxWidth().then(sizeModifier)) {
        if (fraction > 0f) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .fillMaxWidth()
                    .graphicsLayer { alpha = fraction },
            ) {
                compactBar()
            }
        }
        if (fraction < 1f) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .fillMaxWidth()
                    .wrapContentHeight(unbounded = true, align = Alignment.Top)
                    .graphicsLayer { alpha = 1f - fraction }
                    .background(MaterialTheme.colorScheme.background),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .onSizeChanged { size ->
                            // Record only while essentially expanded, so the
                            // clipped animation frames never overwrite the real
                            // full height. This also tracks height changes such
                            // as the inline history/suggestions/chips expanding.
                            if (fraction <= 0.001f && size.height > 0) {
                                onFullHeaderMeasured(size.height)
                            }
                        },
                ) {
                    fullHeader()
                }
            }
        }
    }
}

/**
 * Compact replacement for the full [SearchHeader] while it is collapsed on the
 * root Search tab. It is a 48dp clickable title bar: tapping the row or the
 * search icon animates the full header open AND focuses the search field (IME);
 * it never clears conditions or scrolls the list. The filter icon toggles the
 * inline high-frequency tag panel on the recommendation home, and opens the
 * original filter sheet on other pages. [filterBadgeCount] > 0 highlights the
 * filter icon and shows a badge (inline tag filter/panel on the recommendation
 * home, or the active SearchCriteria filter count elsewhere). The status-bar
 * inset is handled by the page column above it.
 */
@Composable
private fun CompactSearchTopBar(
    title: String,
    filterBadgeCount: Int,
    onExpand: () -> Unit,
    onFilterClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(CompactSearchTopBarHeight)
            .clickable(onClick = onExpand)
            .padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onExpand) {
            Icon(
                imageVector = Icons.Outlined.Search,
                contentDescription = "展开搜索栏",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(onClick = onFilterClick) {
            BadgedBox(
                badge = {
                    if (filterBadgeCount > 0) {
                        Badge(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ) {
                            Text("$filterBadgeCount")
                        }
                    }
                },
            ) {
                Icon(
                    imageVector = Icons.Outlined.Tune,
                    contentDescription = "筛选",
                    tint = if (filterBadgeCount > 0) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchHeader(
    fieldText: String,
    criteria: SearchCriteria,
    inputError: String?,
    focusRequester: FocusRequester,
    history: List<SearchHistoryEntry>,
    showHistory: Boolean,
    onSelectHistory: (SearchHistoryEntry) -> Unit,
    onDeleteHistory: (String) -> Unit,
    onRequestClearHistory: () -> Unit,
    onFieldChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onClearKeyword: () -> Unit,
    onToggleCategory: (GalleryCategory) -> Unit,
    onAllCategories: () -> Unit,
    onClearFilters: () -> Unit,
    onOpenFilters: () -> Unit,
    onBack: (() -> Unit)? = null,
    /** Back-row title/subtitle; the tag-search page keeps the defaults. */
    pageTitle: String = "标签搜索",
    pageSubtitle: String = "按标签查找画廊",
    suggestions: List<TagSuggestion> = emptyList(),
    showSuggestions: Boolean = false,
    onSelectSuggestion: (TagSuggestion) -> Unit = {},
    onFocusChanged: (Boolean) -> Unit = {},
) {
    val focusManager = LocalFocusManager.current
    // The status-bar inset is handled once by the page Column in SearchRoute so
    // the content stays below the status bar even when this header is collapsed.
    Column(modifier = Modifier.fillMaxWidth()) {
        // The old root brand row (brand icon + "EH Acg / e-hentai.org" + account
        // avatar) was removed per device feedback. Only the tag-search page keeps
        // a top row, with the back arrow and its titles; the avatar is gone too.
        if (onBack != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 18.dp, end = 8.dp, top = 8.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.offset(x = (-8).dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "返回画廊",
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        text = pageTitle,
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = pageSubtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        letterSpacing = 0.6.sp,
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val textFieldColors = TextFieldDefaults.colors(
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
                value = fieldText,
                onValueChange = onFieldChange,
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focusRequester)
                    .onFocusChanged { onFocusChanged(it.isFocused) },
                placeholder = {
                    Text(
                        text = "搜索标题、关键词或中文标签",
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                textStyle = MaterialTheme.typography.bodyLarge,
                singleLine = true,
                shape = RoundedCornerShape(28.dp),
                colors = textFieldColors,
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Outlined.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                trailingIcon = if (fieldText.isNotEmpty()) {
                    {
                        IconButton(onClick = {
                            focusManager.clearFocus()
                            onClearKeyword()
                        }) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "清除关键词",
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
            Spacer(Modifier.width(8.dp))
            val activeFilters = criteria.activeFilterCount
            Surface(
                onClick = {
                    focusManager.clearFocus()
                    onOpenFilters()
                },
                modifier = Modifier.size(54.dp),
                shape = RoundedCornerShape(18.dp),
                color = if (activeFilters > 0) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                },
                border = BorderStroke(
                    1.dp,
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                ),
            ) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    BadgedBox(
                        badge = {
                            if (activeFilters > 0) {
                                Badge(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary,
                                ) {
                                    Text("$activeFilters")
                                }
                            }
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Tune,
                            contentDescription = if (activeFilters > 0) {
                                "筛选，已启用 $activeFilters 项"
                            } else {
                                "筛选"
                            },
                            tint = if (activeFilters > 0) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }
            }
        }

        // Inline search history sits directly below the search field (not a
        // bottom sheet). Typing non-empty text replaces it with tag suggestions.
        if (showHistory && history.isNotEmpty()) {
            SearchHistoryPanel(
                history = history,
                onSelect = { entry ->
                    focusManager.clearFocus()
                    onSelectHistory(entry)
                },
                onDelete = onDeleteHistory,
                onClear = onRequestClearHistory,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 2.dp),
            )
        }

        if (showSuggestions && suggestions.isNotEmpty()) {
            TagSuggestionList(
                suggestions = suggestions,
                onSelect = { suggestion ->
                    focusManager.clearFocus()
                    onSelectSuggestion(suggestion)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 2.dp),
            )
        }

        if (inputError != null) {
            Text(
                text = inputError,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 22.dp, vertical = 2.dp),
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val chipColors = FilterChipDefaults.filterChipColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            FilterChip(
                selected = criteria.categories.isEmpty(),
                onClick = {
                    focusManager.clearFocus()
                    onAllCategories()
                },
                label = { Text("全部") },
                leadingIcon = if (criteria.categories.isEmpty()) {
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
            GalleryCategory.entries.forEach { category ->
                val selected = category in criteria.categories
                FilterChip(
                    selected = selected,
                    onClick = {
                        focusManager.clearFocus()
                        onToggleCategory(category)
                    },
                    label = { Text(category.label) },
                    leadingIcon = {
                        Box(
                            Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(categoryAccent(category)),
                        )
                    },
                    colors = chipColors,
                )
            }
        }

        if (criteria.activeFilterCount > 0) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 18.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = criteria.searchSummary(),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = {
                    focusManager.clearFocus()
                    onClearFilters()
                }) {
                    Text("清除筛选", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

/**
 * Chinese/English tag suggestions for the search box, backed by the bundled
 * EhTagTranslation names (local, no network). Tapping a row searches that tag
 * (e.g. 蔚蓝档案 -> parody:blue archive).
 */
@Composable
private fun TagSuggestionList(
    suggestions: List<TagSuggestion>,
    onSelect: (TagSuggestion) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
        ),
        shadowElevation = 3.dp,
    ) {
        Column(Modifier.fillMaxWidth()) {
            suggestions.forEachIndexed { index, suggestion ->
                if (index > 0) {
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(suggestion) }
                        .padding(horizontal = 14.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = suggestion.translation.ifBlank { suggestion.name },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = buildString {
                                if (suggestion.namespaceLabel.isNotBlank()) {
                                    append(suggestion.namespaceLabel).append(" · ")
                                }
                                append(suggestion.fullName)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "标签",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            Text(
                text = "标签译名：EhTagTranslation · CC BY-NC-SA 3.0 CN",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 14.dp, top = 1.dp, bottom = 7.dp),
            )
        }
    }
}

@Composable
internal fun SearchContent(
    state: SearchUiState,
    dedupe: DedupeRepository?,
    onOpenGallery: (GalleryItem) -> Unit,
    onLoadMore: () -> Unit,
    onRetryInitial: () -> Unit,
    onRetryMore: () -> Unit,
    onClearAll: () -> Unit,
) {
    when {
        state.isLoading -> SearchSkeleton()
        state.errorMessage != null -> SearchError(
            message = state.errorMessage.orEmpty(),
            onRetry = onRetryInitial,
        )
        state.items.isEmpty() -> SearchEmpty(
            criteria = state.criteria,
            notice = state.notice,
            onRetry = onRetryInitial,
            onClearAll = onClearAll,
        )
        else -> key(state.criteria) {
            SearchResults(
                state = state,
                dedupe = dedupe,
                onOpenGallery = onOpenGallery,
                onLoadMore = onLoadMore,
                onRetryMore = onRetryMore,
            )
        }
    }
}

@Composable
private fun SearchResults(
    state: SearchUiState,
    dedupe: DedupeRepository?,
    onOpenGallery: (GalleryItem) -> Unit,
    onLoadMore: () -> Unit,
    onRetryMore: () -> Unit,
) {
    val listState = rememberLazyListState()
    // 1.2 conservative dedupe: gdata + cached cover hashes produce strict work
    // groups. Never-visible duplicates are removed immediately; on-screen or
    // already-browsed duplicates stay with a version badge until the next
    // refresh (new search / filter / retry / manual refresh).
    val dedupeSnapshot by (dedupe?.snapshot ?: EMPTY_SEARCH_DEDUPE_SNAPSHOT).collectAsStateWithLifecycle()
    val dedupeEnabled = dedupe != null && dedupeSnapshot.settings.enabled
    val groupsByGid: Map<Long, DedupeGroupInfo> =
        if (dedupeEnabled) dedupeSnapshot.groupsByGid() else emptyMap()
    var everVisibleCsv by rememberSaveable { mutableStateOf("") }
    val everVisible = remember(everVisibleCsv) {
        everVisibleCsv.split(',').mapNotNull { it.toLongOrNull() }.toSet()
    }
    // Manually blocked work groups are hidden as a whole (all members).
    val blockedGroupIds = dedupeSnapshot.blockedGroupIds
    val sourceItems = remember(state.items, groupsByGid, blockedGroupIds, dedupeEnabled) {
        if (!dedupeEnabled) {
            state.items
        } else {
            state.items.filter { item -> groupsByGid[item.gid]?.id !in blockedGroupIds }
        }
    }
    val plan = remember(sourceItems, groupsByGid, everVisibleCsv, dedupeEnabled) {
        if (!dedupeEnabled) {
            DedupeVisibilityPlanner.plan(sourceItems, emptyMap(), emptySet())
        } else {
            DedupeVisibilityPlanner.plan(
                items = sourceItems,
                groupsByGid = groupsByGid,
                everVisibleGids = everVisible,
                mergeEverVisible = false,
            )
        }
    }
    val displayItems = plan.items
    val hiddenDuplicateCount = plan.hiddenCount
    val pendingMergeCount = plan.pendingMergeCount
    var dialogGroup by remember { mutableStateOf<DedupeGroupInfo?>(null) }

    val showDedupeHint = hiddenDuplicateCount > 0 || pendingMergeCount > 0
    val showNotice = !state.notice.isNullOrBlank()
    val headerRowCount = 1 + (if (showDedupeHint) 1 else 0) + (if (showNotice) 1 else 0)

    // Track which gids actually entered the viewport; gdata is queued only for
    // those and cover hashes are computed only from cached thumbnails.
    LaunchedEffect(listState, headerRowCount, plan) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.map { it.index } }
            .collect { indices ->
                val visible = indices
                    .filter { it >= headerRowCount && it < headerRowCount + displayItems.size }
                    .mapNotNull { idx -> displayItems.getOrNull(idx - headerRowCount)?.item }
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

    val shouldLoadMore by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            info.totalItemsCount > 0 && lastVisible >= info.totalItemsCount - 4
        }
    }
    // Only a user scroll near the bottom triggers the next page automatically.
    // Folding shortens the list while isScrollInProgress is false, so it never
    // causes an automatic load-more; the footer button is always available.
    LaunchedEffect(
        shouldLoadMore,
        listState.isScrollInProgress,
        state.nextUrl,
        state.isLoadingMore,
        state.loadMoreError,
        state.items.size,
    ) {
        if (listState.isScrollInProgress && shouldLoadMore && state.nextUrl != null &&
            !state.isLoadingMore && state.loadMoreError == null && !state.isLoading
        ) {
            onLoadMore()
        }
    }

    Box(Modifier.fillMaxSize()) {
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "result_header_${state.criteria.hashCode()}") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val totalText = state.totalCount?.let {
                    "找到约 ${formatCount(it)} 个结果"
                } ?: "搜索结果"
                Text(
                    text = totalText,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        if (showDedupeHint) {
            item(key = "dedupe_hint_${state.criteria.hashCode()}") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 2.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .padding(top = 1.dp)
                            .size(15.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = buildString {
                            if (hiddenDuplicateCount > 0) {
                                append("已折叠 ").append(hiddenDuplicateCount).append(" 条重复结果（同作品多版本）")
                            }
                            if (pendingMergeCount > 0) {
                                if (hiddenDuplicateCount > 0) append(" · ")
                                append(pendingMergeCount).append(" 条已浏览的重复将在下次刷新合并")
                            }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        if (showNotice) {
            item(key = "notice_${state.criteria.hashCode()}") {
                NoticeCard(state.notice.orEmpty())
            }
        }
        itemsIndexed(
            items = displayItems,
            key = { _, display -> display.item.galleryKey },
        ) { _, display ->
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
                        TextButton(
                            onClick = { dialogGroup = groupsByGid[display.gid] },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        ) {
                            Text(
                                text = if (display.hasPendingMerge) {
                                    "同作品 ${display.versionCount} 个版本 · 待下次刷新合并"
                                } else {
                                    "同作品 ${display.versionCount} 个版本"
                                },
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                }
            }
        }
        item(key = "footer_${state.criteria.hashCode()}") {
            when {
                state.isLoadingMore -> LoadingState(label = "加载更多…")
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
                else -> Column(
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
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(bottom = 6.dp),
                        )
                    }
                    if (state.nextUrl != null) {
                        OutlinedButton(
                            onClick = onLoadMore,
                            enabled = !state.isLoadingMore && !state.isLoading,
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Text("加载下一页")
                        }
                    } else {
                        Text(
                            text = "已经到底了 · 共 ${displayItems.size} 部",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
    BackToTopButton(
        listState = listState,
        modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
    )
    }

    val activeGroup = dialogGroup
    if (activeGroup != null && dedupe != null) {
        DedupeGroupDialog(
            group = activeGroup,
            snapshot = dedupeSnapshot,
            onOpenVersion = { gid, token ->
                dialogGroup = null
                onOpenGallery(GalleryItem(gid = gid, token = token, title = ""))
            },
            onSplit = { gid -> dedupe.splitGid(gid); dialogGroup = null },
            onMerge = { a, b -> dedupe.mergeGroups(a, b); dialogGroup = null },
            onBlock = { groupId, blocked -> dedupe.setBlocked(groupId, blocked) },
            onRestoreAuto = { gid -> dedupe.restoreAuto(gid); dialogGroup = null },
            onDismiss = { dialogGroup = null },
        )
    }
}


@Composable
private fun SearchEmpty(
    criteria: SearchCriteria,
    notice: String?,
    onRetry: () -> Unit,
    onClearAll: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        item(key = "search_empty") {
            EmptyState(
                icon = Icons.Outlined.Search,
                title = "没有找到相关画廊",
                message = notice?.takeIf { it.isNotBlank() }
                    ?: "没有符合条件的画廊。可以试试减少筛选条件，或换一个关键词。",
                actionLabel = if (criteria.isDefault) "重新加载" else "清空全部条件",
                onAction = if (criteria.isDefault) onRetry else onClearAll,
                secondaryActionLabel = if (criteria.isDefault) null else "重试当前条件",
                onSecondaryAction = if (criteria.isDefault) null else onRetry,
            )
        }
    }
}

@Composable
private fun SearchSkeleton() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
    ) {
        Text(
            text = "正在搜索…",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp, bottom = 10.dp),
        )
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            repeat(3) { SkeletonCard() }
        }
    }
}

@Composable
private fun SkeletonCard() {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
    ) {
        Row(Modifier.fillMaxWidth().padding(10.dp)) {
            Box(
                Modifier
                    .size(width = 104.dp, height = 146.dp)
                    .shimmer(RoundedCornerShape(16.dp)),
            )
            Spacer(Modifier.width(14.dp))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .height(146.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(17.dp)
                            .shimmer(RoundedCornerShape(6.dp)),
                    )
                    Spacer(Modifier.height(7.dp))
                    Box(
                        Modifier
                            .fillMaxWidth(0.72f)
                            .height(17.dp)
                            .shimmer(RoundedCornerShape(6.dp)),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(58.dp).height(18.dp).shimmer(RoundedCornerShape(6.dp)))
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.width(62.dp).height(14.dp).shimmer(RoundedCornerShape(6.dp)))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(30.dp).height(14.dp).shimmer(RoundedCornerShape(6.dp)))
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.width(45.dp).height(14.dp).shimmer(RoundedCornerShape(6.dp)))
                }
            }
        }
    }
}

private fun formatCount(value: Int): String =
    NumberFormat.getIntegerInstance(Locale.CHINA).format(value)
