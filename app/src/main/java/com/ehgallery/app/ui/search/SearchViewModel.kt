package com.ehgallery.app.ui.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ehgallery.app.core.toUserMessage
import com.ehgallery.app.data.EhRepository
import com.ehgallery.app.data.local.AppPreferences
import com.ehgallery.app.data.model.GalleryCategory
import com.ehgallery.app.data.model.GalleryItem
import com.ehgallery.app.data.model.GalleryTag
import com.ehgallery.app.data.model.RecommendationSettings
import com.ehgallery.app.data.model.SearchCriteria
import com.ehgallery.app.data.model.SearchHistoryEntry
import com.ehgallery.app.data.model.SearchLanguage
import com.ehgallery.app.data.net.applyDefaultChineseSearch
import com.ehgallery.app.data.model.TagSuggestion
import com.ehgallery.app.data.net.SearchQueryBuilder
import com.ehgallery.app.data.recommendation.RecommendationBatch
import com.ehgallery.app.data.recommendation.RecommendationResult
import com.ehgallery.app.data.recommendation.RecommendedGallery
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SearchUiState(
    val fieldText: String = "",
    val criteria: SearchCriteria = SearchCriteria(),
    val items: List<GalleryItem> = emptyList(),
    val nextUrl: String? = null,
    val totalCount: Int? = null,
    val notice: String? = null,
    val isLoading: Boolean = true,
    val isLoadingMore: Boolean = false,
    val errorMessage: String? = null,
    val loadMoreError: String? = null,
    /** Local input problem (too long query, bad page range...). Old results stay visible. */
    val inputError: String? = null,
    /** Chinese/English tag suggestions for the current search-box text (local DB). */
    val tagSuggestions: List<TagSuggestion> = emptyList(),
    /**
     * True while [items]/[isLoading]/[errorMessage] represent the ordinary default
     * gallery feed (`SearchCriteria()`). Home content reuses that feed when it
     * falls back to the default feed instead of issuing a duplicate request, and
     * recommendation mode never starts it.
     */
    val isDefaultFeed: Boolean = false,
)

class SearchViewModel(
    private val repository: EhRepository,
    private val prefs: AppPreferences,
    /**
     * When set, the screen opens directly on this search (used by the gallery
     * tag links) instead of consuming a pending search or loading the home
     * content. Such a screen is never affected by the recommendation feed.
     */
    private val initialCriteria: SearchCriteria? = null,
    /**
     * Only the root Search tab should consume one-shot requests posted by
     * History; a tag-search screen pushed on top must not steal them.
     */
    private val observePendingSearches: Boolean = true,
    /**
     * 1.3.0: the root Search tab is now a pure search screen whose input starts
     * docked at the bottom. It must not load the recommendation/default home
     * feed. The Home tab creates a separate SearchViewModel with searchOnly=false
     * for the personal recommendation feed.
     */
    private val searchOnly: Boolean = false,
) : ViewModel() {

    /** Only the root Search tab owns the recommendation home content. */
    private val isRoot: Boolean = initialCriteria == null

    /**
     * 1.2.1 uploader homepage scope. When set, every search executed by this
     * ViewModel is forced to this uploader, so clearing the keyword, resetting
     * filters, choosing a tag suggestion or picking a history entry can never
     * silently escape the uploader's page.
     */
    private val fixedUploader: String = initialCriteria?.uploader?.trim().orEmpty()

    private val _state = MutableStateFlow(SearchUiState())
    val state: StateFlow<SearchUiState> = _state.asStateFlow()

    /** Recommendation home content; only rendered while [SearchUiState.criteria] is default. */
    private val _recommendation = MutableStateFlow(RecommendationUiState())
    val recommendation: StateFlow<RecommendationUiState> = _recommendation.asStateFlow()

    val searchHistory: StateFlow<List<SearchHistoryEntry>> = repository.searchHistory

    /** Whether the home intro card was dismissed while recommendations are off. */
    val recommendIntroDismissed: StateFlow<Boolean> = prefs.recommendIntroDismissed

    private var searchJob: Job? = null
    private var loadMoreJob: Job? = null
    private var suggestionJob: Job? = null
    private var recommendationJob: Job? = null
    private var tagTranslationJob: Job? = null
    private var generation: Int = 0
    private var recommendationGeneration: Int = 0
    private var tagTranslationGeneration: Int = 0

    /** chineseOnly/allowAi of the pool currently shown or being generated. */
    private var activeRecommendationQuery: RecommendationQuery? = null

    /** Cache identity for which an automatic 24h refresh was already attempted. */
    private var autoRefreshAttemptedKey: String? = null

    /** Live read gids; excluded per the current batch settings (1.1.1). */
    private var readingRecommendationGids: Set<Long> = emptySet()

    /** Live known-favorited gids; hidden only while the current batch excludes favorites. */
    private var knownFavoritedRecommendationGids: Set<Long> = emptySet()

    /**
     * [EhRepository.favoritesRevision] observed when the feed last fell back to
     * the default feed. Used by [onHomeResumed] to recover from a NoFavorites
     * fallback after the user favorites something new.
     */
    private var fallbackFavoritesRevision: Long? = null

    /**
     * 1.2: feedback profile version at the moment of a fallback. Used together
     * with [fallbackFavoritesRevision] so a NoProfile/NoFavorites fallback
     * retries once the user adds favorites OR tag preferences/feedback.
     */
    private var fallbackProfileVersion: Long? = null

    /**
     * 1.2: the full ranked group pool before any local "not interested" rerank.
     * Kept so undoing a dismissal can restore the hidden group and re-score the
     * pool from the original candidates (zero network).
     */
    private var recommendationBaseBatch: RecommendationBatch? = null

    /**
     * Wall-clock time of the most recent user-triggered *network* recommendation
     * refresh (manual 刷新 / 重新生成 / 重试生成). Null until the first such trigger.
     * Kept on the ViewModel so it survives recompositions and state resets; the
     * automatic initial generation, the 24h background refresh and local actions
     * (换一批 / rating / tag filters) do not update it. Used to require
     * confirmation when the user refreshes again within
     * [RECOMMENDATION_REFRESH_COOLDOWN_MS] (3 minutes).
     */
    private var lastRecommendationRefreshAtMs: Long? = null

    /**
     * True while the "刷新不要太快" confirmation dialog should be shown. Set when a
     * manual refresh/retry is requested inside the cooldown window; cleared by
     * confirming, cancelling, or when the recommendation state changes away from
     * an active home.
     */
    private val _recommendationRefreshConfirmation = MutableStateFlow(false)
    val recommendationRefreshConfirmation: StateFlow<Boolean> =
        _recommendationRefreshConfirmation.asStateFlow()

    /** Latest recommended-settings + login snapshot; also kept while searching. */
    private var observedInputs: RecommendationInputs? = null

    init {
        if (initialCriteria != null) {
            // A gallery tag link opens a dedicated search page for that exact
            // tag and records it in history so it can be revisited later.
            runSearch(initialCriteria, recordHistory = !initialCriteria.isDefault)
        } else if (searchOnly) {
            // 1.3.0 root Search tab: idle until the user submits something.
            // No recommendation work, no default feed request.
            _state.update { it.copy(isLoading = false, isDefaultFeed = false) }
            if (observePendingSearches) {
                viewModelScope.launch {
                    repository.pendingSearch.filterNotNull().collect { criteria ->
                        repository.clearPendingSearch()
                        runSearch(criteria, recordHistory = !criteria.isDefault)
                    }
                }
            }
        } else {
            // A request posted from History before this screen was created wins
            // over the default home content. Snapshot the inputs we are about
            // to evaluate so the collector below does not repeat that work.
            observedInputs = RecommendationInputs.of(
                settings = prefs.recommendSettings.value,
                loggedIn = repository.auth.value.isLoggedIn,
            )
            readingRecommendationGids = repository.readingHistory.value.map { it.gid }.toSet()
            knownFavoritedRecommendationGids = repository.knownFavoritedGids.value
            val pending = repository.pendingSearch.value
            if (pending != null) {
                repository.clearPendingSearch()
                runSearch(pending, recordHistory = !pending.isDefault)
            } else {
                showHome()
            }
            if (observePendingSearches) {
                viewModelScope.launch {
                    repository.pendingSearch.filterNotNull().collect { criteria ->
                        repository.clearPendingSearch()
                        runSearch(criteria, recordHistory = !criteria.isDefault)
                    }
                }
            }
            // React to the recommendation switches and the login state only
            // while the home content is on screen. During a real search the
            // collector records the newest inputs; showHome() applies them when
            // the user returns to the default criteria, so results are never
            // interrupted by a settings/login change.
            viewModelScope.launch {
                combine(prefs.recommendSettings, repository.auth) { settings, auth ->
                    RecommendationInputs.of(settings, auth.isLoggedIn)
                }
                    .distinctUntilChanged()
                    .collect { current ->
                        val previous = observedInputs
                        observedInputs = current
                        if (previous != null && previous != current) {
                            onRecommendationInputsChanged(previous, current)
                        }
                    }
            }
            // Live exclusion: reading/favoriting changes are re-applied locally to
            // the current recommendation page (no network, no regeneration). The
            // gids to hide are derived from the CURRENT batch with
            // recommendationExcludedGids(), so includeFavorited=true keeps
            // favorited galleries visible while read-not-favorited ones disappear.
            // The current rotation offset is kept and normalized by the page helper
            // when the eligible pool shrinks.
            viewModelScope.launch {
                combine(repository.readingHistory, repository.knownFavoritedGids) { reading, favorited ->
                    reading.map { it.gid }.toSet() to favorited
                }
                    .distinctUntilChanged()
                    .collect { (reading, favorited) ->
                        if (reading == readingRecommendationGids &&
                            favorited == knownFavoritedRecommendationGids
                        ) {
                            return@collect
                        }
                        readingRecommendationGids = reading
                        knownFavoritedRecommendationGids = favorited
                        val rec = _recommendation.value
                        if (rec.mode == RecommendationMode.ACTIVE && rec.batch != null) {
                            applyRecommendationView()
                        }
                    }
            }
            // Dedupe settings / blocked groups can change while the
            // recommendation home is visible; re-apply the local view so the
            // read-group filter switch and group blocking take effect at once
            // (zero network).
            viewModelScope.launch {
                repository.dedupe?.snapshot?.collect {
                    val rec = _recommendation.value
                    if (rec.mode == RecommendationMode.ACTIVE && rec.batch != null) {
                        applyRecommendationView()
                    }
                }
            }
            // 1.2 cold start: a NoProfile fallback (no favorites, no liked tag
            // preferences) must recover once the user adds a tag preference or
            // feedback. The settings collector above does not fire for feedback
            // changes, so watch the feedback snapshot here (zero network until a
            // real profile signal exists).
            viewModelScope.launch {
                repository.feedback.collect {
                    val rec = _recommendation.value
                    val settings = prefs.recommendSettings.value
                    if (rec.mode == RecommendationMode.FALLBACK &&
                        rec.needsPreferences &&
                        settings.enabled &&
                        repository.auth.value.isLoggedIn
                    ) {
                        enterRecommendationHome(settings)
                    }
                }
            }
        }
    }

    fun onFieldChange(text: String) {
        _state.update { it.copy(fieldText = text, inputError = null) }
        refreshTagSuggestions(text)
    }

    /**
     * Looks up bundled tag translations (no network). Suggestions are shown by
     * the search header while the field has focus. Only the latest query wins.
     */
    private fun refreshTagSuggestions(text: String) {
        suggestionJob?.cancel()
        val query = text.trim()
        if (query.isEmpty()) {
            if (_state.value.tagSuggestions.isNotEmpty()) {
                _state.update { it.copy(tagSuggestions = emptyList()) }
            }
            return
        }
        suggestionJob = viewModelScope.launch {
            val suggestions = try {
                repository.tagSuggestions(query)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // A missing/corrupt asset must not break ordinary keyword search.
                emptyList()
            }
            if (_state.value.fieldText.trim() == query) {
                _state.update { it.copy(tagSuggestions = suggestions) }
            }
        }
    }

    /**
     * Selecting a suggestion searches that tag — the same query produced by
     * tapping a tag on a gallery — while keeping the non-text filters (category
     * chips, language, rating, page range). The typed text is cleared.
     */
    fun selectTagSuggestion(suggestion: TagSuggestion) {
        suggestionJob?.cancel()
        val current = _state.value.criteria
        val criteria = current.copy(
            keyword = "",
            title = "",
            artist = "",
            tags = listOf(suggestion.fullName),
        )
        runSearch(criteria, recordHistory = true)
    }

    fun submitKeyword() {
        val text = _state.value.fieldText.trim()
        if (text.isEmpty()) {
            val criteria = _state.value.criteria.copy(keyword = "")
            runSearch(criteria, recordHistory = !criteria.isDefault)
            return
        }
        viewModelScope.launch {
            val exact = try {
                repository.exactTagSuggestion(text)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                null
            }
            // Ignore the lookup if the user kept typing while it was running.
            if (_state.value.fieldText.trim() != text) return@launch
            if (exact != null) {
                // Typing a Chinese/English tag name and pressing Search opens
                // that tag's gallery search directly (e.g. 蔚蓝档案 -> parody:blue archive).
                selectTagSuggestion(exact)
            } else {
                val criteria = _state.value.criteria.copy(keyword = text)
                runSearch(criteria, recordHistory = !criteria.isDefault)
            }
        }
    }

    fun clearKeyword() {
        val criteria = _state.value.criteria.copy(keyword = "")
        runSearch(criteria, recordHistory = !criteria.isDefault)
    }

    fun toggleCategory(category: GalleryCategory) {
        val current = _state.value.criteria.categories
        val next = if (category in current) current - category else current + category
        val normalized = if (next.size >= GalleryCategory.entries.size) emptySet() else next
        val criteria = _state.value.criteria.copy(
            keyword = _state.value.fieldText.trim(),
            categories = normalized,
        )
        runSearch(criteria, recordHistory = !criteria.isDefault)
    }

    fun clearCategories() {
        if (_state.value.criteria.categories.isEmpty()) return
        val criteria = _state.value.criteria.copy(
            keyword = _state.value.fieldText.trim(),
            categories = emptySet(),
        )
        runSearch(criteria, recordHistory = !criteria.isDefault)
    }

    fun applyFilters(filters: SearchCriteria) {
        // The keyword always comes from the visible search field, so applying
        // filters never silently drops text the user just typed.
        val criteria = filters.copy(keyword = _state.value.fieldText.trim())
        runSearch(criteria, recordHistory = !criteria.isDefault)
    }

    fun resetFilters() {
        val criteria = SearchCriteria(keyword = _state.value.fieldText.trim())
        runSearch(criteria, recordHistory = !criteria.isDefault)
    }

    fun clearAllAndSearch() {
        if (searchOnly) {
            resetToIdle()
            return
        }
        runSearch(SearchCriteria(), recordHistory = false)
    }

    /**
     * 1.3.0 root Search tab: clear the query/filters/results and return to the
     * docked bottom input state. Used by the back gesture / clear-all actions.
     */
    fun resetToIdle() {
        generation++
        searchJob?.cancel()
        searchJob = null
        loadMoreJob?.cancel()
        loadMoreJob = null
        suggestionJob?.cancel()
        suggestionJob = null
        _state.value = SearchUiState(
            fieldText = "",
            criteria = SearchCriteria(),
            items = emptyList(),
            isLoading = false,
            isDefaultFeed = false,
        )
    }

    fun selectHistory(entry: SearchHistoryEntry) {
        runSearch(entry.criteria, recordHistory = false)
    }

    fun deleteHistory(id: String) = repository.removeSearchHistory(id)

    fun clearHistory() = repository.clearSearchHistory()

    fun retryInitial() {
        val snapshot = _state.value
        if (searchOnly && snapshot.criteria.isDefault) return
        if (isRoot && snapshot.criteria.isDefault) {
            if (_recommendation.value.mode == RecommendationMode.ACTIVE) {
                refreshRecommendations()
            } else {
                // Guide/fallback home: explicitly retry the ordinary default feed.
                executeSearch(SearchCriteria(), recordHistory = false)
            }
            return
        }
        runSearch(snapshot.criteria, recordHistory = false)
    }

    fun retryLoadMore() {
        loadMore()
    }

    // ---------------------------------------------------------------------
    // Recommendation home content
    // ---------------------------------------------------------------------

    /** Persists the manual rating filter (0/3/4); the collected flow re-filters locally. */
    fun setRecommendMinRating(minRating: Int) {
        prefs.setRecommendMinRating(minRating)
    }

    /**
     * 1.2 "不感兴趣": hides the whole known group, down-weights its
     * non-generic tags and re-ranks the current candidate pool immediately
     * (local only, zero network). Can be undone from the header.
     */
    fun notInterested(item: RecommendedGallery) {
        val rec = _recommendation.value
        if (rec.mode != RecommendationMode.ACTIVE) return
        val batch = rec.batch ?: return
        val entry = repository.recordNotInterested(item)
        val base = recommendationBaseBatch ?: batch
        val reranked = repository.rerankRecommendations(base, currentRecommendationExcludedGids(base))
        recommendationBaseBatch = base
        _recommendation.update {
            it.copy(
                batch = reranked,
                lastNotInterested = entry,
            )
        }
        applyRecommendationView(requestedOffset = 0)
    }

    /** Undoes the most recent "not interested" and re-ranks locally again. */
    fun undoNotInterested() {
        val rec = _recommendation.value
        if (rec.mode != RecommendationMode.ACTIVE) return
        val entry = rec.lastNotInterested ?: return
        repository.undoNotInterested(entry)
        val base = recommendationBaseBatch ?: rec.batch ?: return
        val reranked = repository.rerankRecommendations(base, currentRecommendationExcludedGids(base))
        _recommendation.update {
            it.copy(
                batch = reranked,
                lastNotInterested = null,
            )
        }
        applyRecommendationView(requestedOffset = 0)
    }

    /**
     * Permanently dismisses the home-page recommendation intro card (while the
     * master switch is off). Stored in preferences, so it stays dismissed across
     * restarts and across later enabling/disabling of recommendations.
     */
    fun dismissRecommendIntro() {
        prefs.setRecommendIntroDismissed(true)
    }

    /**
     * Manual "刷新" and "重试": regenerates immediately. When an old batch is on
     * screen it stays visible while refreshing; if the refresh fails the old
     * batch is kept and a light "刷新失败" notice offers another retry. A batch
     * without content shows the error state with retry instead.
     *
     * Anti-mistap guard: generation reads favorites pages and searches multiple
     * tags, so triggering it again within [RECOMMENDATION_REFRESH_COOLDOWN_MS]
     * (3 minutes) of the last manual network trigger first raises the
     * "刷新不要太快" confirmation ([recommendationRefreshConfirmation]) instead
     * of starting a request. The first trigger and triggers at/after 3 minutes
     * start immediately. "换一批" is local and never goes through this path.
     * While a generation/refresh is already running the existing anti-duplicate
     * behaviour applies (no second request, no dialog).
     */
    fun refreshRecommendations() {
        if (!isRoot) return
        val settings = prefs.recommendSettings.value
        if (!settings.enabled || !repository.auth.value.isLoggedIn) {
            // The collector may not have caught up with a very recent switch.
            _recommendationRefreshConfirmation.value = false
            showHome()
            return
        }
        val rec = _recommendation.value
        if (rec.mode != RecommendationMode.ACTIVE) {
            _recommendationRefreshConfirmation.value = false
            return
        }
        // A generation/refresh is already running: keep the existing
        // anti-duplicate behaviour (the UI disables/hides the button too).
        if (rec.loading || rec.refreshing) {
            _recommendationRefreshConfirmation.value = false
            return
        }
        if (activeRecommendationQuery != RecommendationQuery.of(settings)) {
            // The collector has not processed a very recent chineseOnly/allowAi
            // change yet; entering fresh avoids keeping an incompatible batch.
            _recommendationRefreshConfirmation.value = false
            enterRecommendationHome(settings)
            return
        }
        val now = System.currentTimeMillis()
        val last = lastRecommendationRefreshAtMs
        if (last != null && now - last < RECOMMENDATION_REFRESH_COOLDOWN_MS) {
            // Inside the 3-minute window (the second refresh click) the dialog
            // is the only warning; there is no persistent banner. If the user
            // chose "don't remind me again" (or disabled it in Settings), the
            // refresh proceeds directly instead of showing the dialog.
            if (!prefs.recommendRefreshPromptEnabled.value) {
                _recommendationRefreshConfirmation.value = false
                lastRecommendationRefreshAtMs = now
                startManualRecommendationRefresh(settings)
                return
            }
            _recommendationRefreshConfirmation.value = true
            return
        }
        _recommendationRefreshConfirmation.value = false
        lastRecommendationRefreshAtMs = now
        startManualRecommendationRefresh(settings)
    }

    /**
     * Confirms "仍要刷新" in the cooldown dialog: continues the manual refresh
     * and moves the last-trigger timestamp to now, so another confirmation is
     * required only after a fresh 3 minutes. Never sends a request while a
     * generation/refresh is already running.
     */
    fun confirmRecommendationRefresh(dontAskAgain: Boolean = false) {
        _recommendationRefreshConfirmation.value = false
        if (dontAskAgain) prefs.setRecommendRefreshPromptEnabled(false)
        if (!isRoot) return
        val settings = prefs.recommendSettings.value
        if (!settings.enabled || !repository.auth.value.isLoggedIn) {
            showHome()
            return
        }
        val rec = _recommendation.value
        if (rec.mode != RecommendationMode.ACTIVE) return
        if (rec.loading || rec.refreshing) return
        if (activeRecommendationQuery != RecommendationQuery.of(settings)) {
            enterRecommendationHome(settings)
            return
        }
        lastRecommendationRefreshAtMs = System.currentTimeMillis()
        startManualRecommendationRefresh(settings)
    }

    /** Cancels the "刷新不要太快" dialog ("取消"): no request is sent. */
    fun cancelRecommendationRefresh() {
        _recommendationRefreshConfirmation.value = false
    }

    /**
     * Shared body of a manual network refresh (first trigger, post-cooldown
     * trigger, or confirmed "仍要刷新"). Resets the automatic-refresh attempt
     * mark, applies a changed rating view and regenerates while keeping any old
     * batch on screen as the failure fallback.
     */
    private fun startManualRecommendationRefresh(settings: RecommendationSettings) {
        // A manual refresh resets the automatic-refresh attempt mark.
        autoRefreshAttemptedKey = null
        if (_recommendation.value.minRating != settings.minRating) {
            applyRecommendationView(minRating = settings.minRating, requestedOffset = 0)
        }
        startRecommendationGeneration(
            settings = settings,
            keepBatchOnFailure = _recommendation.value.batch != null,
        )
    }

    /**
     * "换一批": rotates to the next page of the current candidate pool. Pure
     * local rotation — no network request, no settings/cache change. Disabled
     * (no-op) when the filtered pool fits in a single page.
     */
    fun rotateRecommendations() {
        val rec = _recommendation.value
        if (rec.mode != RecommendationMode.ACTIVE || rec.batch == null || !rec.canRotate) return
        val nextOffset = nextRecommendationOffset(rec.rotationOffset, rec.eligibleCount)
        applyRecommendationView(requestedOffset = nextOffset)
    }

    /**
     * Cancels the in-progress first generation. Old results are ignored via the
     * generation counter, and the UI offers "重新生成" (which calls
     * [refreshRecommendations]). A background refresh that keeps a batch on
     * screen is not cancellable from the UI.
     */
    fun cancelRecommendations() {
        if (!isRoot) return
        val rec = _recommendation.value
        if (rec.mode != RecommendationMode.ACTIVE || rec.batch != null || !rec.loading) return
        recommendationGeneration++
        recommendationJob?.cancel()
        recommendationJob = null
        autoRefreshAttemptedKey = null
        _recommendationRefreshConfirmation.value = false
        _recommendation.update { it.copy(loading = false, refreshing = false) }
    }

    /**
     * Called from the screen's ON_RESUME (first composition, app foreground,
     * switching back to the Search tab, or returning from a gallery). On the
     * default home content this catches the case where the screen kept the same
     * batch while 24h elapsed: a compatible, stale cache that has not been
     * attempted yet gets one background refresh that keeps the old content and
     * the current rotation on screen (failure only sets cacheNotice). The
     * attempt-key guard means the same cache is never auto-refreshed twice, an
     * in-flight generation/refresh is never duplicated, and a search in
     * progress, an error/cancelled state and a signed-out fallback are left
     * untouched. A NoFavorites fallback is retried only when favorites changed
     * since that fallback (e.g. the user just favorited a gallery), so returning
     * from the favorites screen can bring the recommendation feed back. showHome()
     * and manual refresh reset the attempt mark.
     *
     * The FALLBACK branch also recovers directly once the user is signed in:
     * a needsLogin fallback (or a missing favorites revision) always retries
     * here, without waiting for the auth collector to deliver the login. A
     * NoFavorites fallback (needsLogin=false) still retries only when favorites
     * changed, so an ordinary tab switch does not restart generation.
     */
    fun onHomeResumed() {
        if (!isRoot || searchOnly) return
        if (!_state.value.criteria.isDefault) return
        val settings = prefs.recommendSettings.value
        val loggedIn = repository.auth.value.isLoggedIn
        val rec = _recommendation.value
        if (!settings.enabled) {
            if (rec.mode == RecommendationMode.DISABLED && _state.value.isDefaultFeed) return
            showInactiveHome(settings, loggedIn)
            return
        }
        if (!loggedIn) {
            if (rec.mode == RecommendationMode.FALLBACK && rec.needsLogin && _state.value.isDefaultFeed) return
            showInactiveHome(settings, loggedIn = false)
            return
        }
        val poolMatches = rec.batch == null || isRecommendationCacheCompatible(rec.batch, settings)
        if (rec.mode == RecommendationMode.ACTIVE &&
            activeRecommendationQuery == RecommendationQuery.of(settings) &&
            poolMatches
        ) {
            val batch = rec.batch
            if (batch != null) {
                if (rec.minRating != settings.minRating) {
                    applyRecommendationView(minRating = settings.minRating, requestedOffset = 0)
                } else {
                    // Keep the current rotation; recompute with the latest
                    // read/favorited gids (the exclusion collector normally did
                    // this already, this is a cheap safety net).
                    applyRecommendationView()
                }
                if (shouldStartStaleRecommendationRefresh(
                        batch = batch,
                        nowMillis = System.currentTimeMillis(),
                        refreshing = rec.refreshing,
                        autoRefreshAttemptedKey = autoRefreshAttemptedKey,
                    )
                ) {
                    autoRefreshAttemptedKey = recommendationCacheKey(batch)
                    startRecommendationGeneration(settings, keepBatchOnFailure = true)
                }
            }
            return
        }
        if (rec.mode == RecommendationMode.FALLBACK) {
            // Recover as soon as login succeeded: don't wait for the auth
            // collector. A needsLogin fallback always retries here (a signed-in
            // user must never stay on the login-prompt card). A NoFavorites
            // fallback (needsLogin=false) only retries when favorites changed
            // since that fallback, or when no revision was recorded, so a plain
            // tab switch does not re-run the 20-30s generation.
            val fallbackRevision = fallbackFavoritesRevision
            val shouldRetry = rec.needsLogin ||
                fallbackRevision == null ||
                repository.favoritesRevision.value != fallbackRevision ||
                fallbackProfileVersion != repository.feedback.value.profileVersion
            if (shouldRetry) {
                enterRecommendationHome(settings)
            }
            return
        }
        enterRecommendationHome(settings)
    }

    /**
     * Shows the default (home) content of the root Search tab: the recommendation
     * feed when enabled and signed in, otherwise the intro card / fallback feed.
     * Never issues the ordinary default feed request while recommendation mode
     * is active. Called whenever the criteria become default again.
     */
    private fun showHome() {
        if (!isRoot) return
        val settings = prefs.recommendSettings.value
        val loggedIn = repository.auth.value.isLoggedIn
        syncObservedInputs(settings, loggedIn)

        val rec = _recommendation.value
        val onDefaultCriteria = _state.value.criteria.isDefault
        val wantRecommendation = settings.enabled && loggedIn
        val poolMatches = rec.batch == null || isRecommendationCacheCompatible(rec.batch, settings)
        if (onDefaultCriteria) {
            if (wantRecommendation &&
                rec.mode == RecommendationMode.ACTIVE &&
                activeRecommendationQuery == RecommendationQuery.of(settings) &&
                poolMatches
            ) {
                // Already on the recommendation home (e.g. pressing Search with
                // an empty field): keep a running generation, refresh and the
                // current rotation untouched; only apply a changed rating filter.
                if (rec.minRating != settings.minRating) {
                    applyRecommendationView(minRating = settings.minRating, requestedOffset = 0)
                }
                return
            }
            if (!wantRecommendation) {
                val desiredMode = if (settings.enabled) {
                    RecommendationMode.FALLBACK
                } else {
                    RecommendationMode.DISABLED
                }
                val desiredNeedsLogin = settings.enabled && !loggedIn
                if (rec.mode == desiredMode &&
                    rec.needsLogin == desiredNeedsLogin &&
                    _state.value.isDefaultFeed
                ) {
                    // Already showing the intro card / fallback with the default feed.
                    return
                }
            }
        }

        if (wantRecommendation) {
            enterRecommendationHome(settings)
        } else {
            showInactiveHome(settings, loggedIn)
        }
    }

    /**
     * Enters the recommendation home: cached batch first, otherwise generate.
     * Always resets the rotation and the automatic-refresh attempt mark. A stale
     * (>= 24h) compatible cache is shown immediately and refreshed once in the
     * background.
     */
    private fun enterRecommendationHome(settings: RecommendationSettings) {
        if (!isRoot) return
        cancelRecommendationWork()
        switchToDefaultCriteriaWithoutFeed()
        activeRecommendationQuery = RecommendationQuery.of(settings)

        val cached = repository.cachedRecommendationBatch()
            ?.takeIf { isRecommendationCacheCompatible(it, settings) }
        if (cached != null) {
            recommendationBaseBatch = cached
            val page = recommendationPage(
                batch = cached,
                minRating = settings.minRating,
                requestedOffset = 0,
                excludedGids = currentRecommendationExcludedGids(cached),
            )
            _recommendation.value = RecommendationUiState(
                mode = RecommendationMode.ACTIVE,
                needsLogin = false,
                loading = false,
                refreshing = false,
                batch = cached,
                minRating = settings.minRating,
                rotationOffset = page.offset,
                eligibleCount = page.eligibleCount,
                afterExclusionCount = page.afterExclusionCount,
                afterRatingCount = page.afterRatingCount,
                displayedItems = page.items,
                canRotate = page.canRotate,
            )
            loadRecommendationTagTranslations(cached)
            val cacheKey = recommendationCacheKey(cached)
            if (shouldStartStaleRecommendationRefresh(
                    batch = cached,
                    nowMillis = System.currentTimeMillis(),
                    refreshing = false,
                    autoRefreshAttemptedKey = autoRefreshAttemptedKey,
                )
            ) {
                // Keep the old batch on screen; the fixed 24h refresh runs once
                // in the background for this cache / home entry. A failure is
                // reported as a light notice and never retried automatically.
                autoRefreshAttemptedKey = cacheKey
                startRecommendationGeneration(settings, keepBatchOnFailure = true)
            }
        } else {
            // No cache, or the cache was generated for other chineseOnly/allowAi
            // switches: show the generating state and regenerate.
            _recommendation.value = RecommendationUiState(
                mode = RecommendationMode.ACTIVE,
                needsLogin = false,
                loading = true,
                minRating = settings.minRating,
            )
            startRecommendationGeneration(settings, keepBatchOnFailure = false)
        }
    }

    /**
     * Switches the home content to the intro card (switch off) or the plain
     * default feed (enabled but signed out: FALLBACK with needsLogin=true so the
     * home shows the login-requirement card), cancelling any recommendation work.
     */
    private fun showInactiveHome(settings: RecommendationSettings, loggedIn: Boolean) {
        cancelRecommendationWork()
        val needsLogin = settings.enabled && !loggedIn
        _recommendation.value = RecommendationUiState(
            mode = if (needsLogin) {
                RecommendationMode.FALLBACK
            } else {
                RecommendationMode.DISABLED
            },
            needsLogin = needsLogin,
            minRating = settings.minRating,
        )
        ensureDefaultFeedHome()
    }

    /**
     * Applies a settings/login change while the home content is visible.
     * minRating-only changes never touch the network or the cache; chineseOnly /
     * allowAi changes regenerate when the current pool does not match; switching
     * off or logging out cancels work and shows the guide/fallback feed.
     */
    private fun onRecommendationInputsChanged(
        previous: RecommendationInputs,
        current: RecommendationInputs,
    ) {
        if (!isRoot) return
        // Never interrupt a real search result; the newest inputs stay in
        // observedInputs and showHome() applies them on the next home entry.
        if (!_state.value.criteria.isDefault) return
        val settings = prefs.recommendSettings.value
        val rec = _recommendation.value
        if (!current.enabled) {
            showInactiveHome(settings, loggedIn = current.loggedIn)
            return
        }
        if (!current.loggedIn) {
            showInactiveHome(settings, loggedIn = false)
            return
        }
        // Enabled and signed in: the home content is (or becomes) the recommendation feed.
        when (rec.mode) {
            RecommendationMode.DISABLED -> enterRecommendationHome(settings)
            RecommendationMode.FALLBACK -> {
                // NoFavorites fallback: only a real switch/login change asks for
                // another attempt; a minRating-only change is local and must not
                // trigger a network generation loop.
                val shouldEvaluate = !previous.enabled ||
                    !previous.loggedIn ||
                    previous.query != current.query
                if (shouldEvaluate) {
                    enterRecommendationHome(settings)
                } else if (rec.minRating != current.minRating) {
                    _recommendation.update { it.copy(minRating = current.minRating) }
                }
            }
            RecommendationMode.ACTIVE -> {
                val poolMatches = rec.batch == null || isRecommendationCacheCompatible(rec.batch, settings)
                if (activeRecommendationQuery != current.query || !poolMatches) {
                    // chineseOnly / allowAi changed and the current pool no
                    // longer matches: regenerate (or reuse a matching cache).
                    // Rotation resets to the first batch.
                    enterRecommendationHome(settings)
                } else if (rec.minRating != current.minRating) {
                    // Local-only re-filter; instant, no network, no cache change,
                    // rotation resets to the first batch.
                    applyRecommendationView(minRating = current.minRating, requestedOffset = 0)
                }
            }
        }
    }

    /**
     * Leaves the default criteria for a real search. Any in-flight
     * recommendation generation/refresh is cancelled so a late result can never
     * overwrite search results; the next home entry re-evaluates from cache and
     * the latest settings/auth.
     */
    private fun leaveHomeForSearch() {
        if (!isRoot) return
        recommendationGeneration++
        recommendationJob?.cancel()
        recommendationJob = null
        // "每次进入首页" resets the auto-refresh attempt mark.
        autoRefreshAttemptedKey = null
        _recommendationRefreshConfirmation.value = false
        _recommendation.update { it.copy(loading = false, refreshing = false) }
    }

    private fun cancelRecommendationWork() {
        recommendationGeneration++
        recommendationJob?.cancel()
        recommendationJob = null
        tagTranslationGeneration++
        tagTranslationJob?.cancel()
        tagTranslationJob = null
        activeRecommendationQuery = null
        autoRefreshAttemptedKey = null
        fallbackFavoritesRevision = null
        _recommendationRefreshConfirmation.value = false
    }

    /**
     * Switches the visible criteria back to the default without issuing the
     * default feed request. An already loaded/loading default feed is kept so a
     * later fallback (NotLoggedIn/NoFavorites) can reuse it.
     */
    private fun switchToDefaultCriteriaWithoutFeed() {
        val snapshot = _state.value
        if (snapshot.criteria.isDefault && snapshot.isDefaultFeed) return
        if (snapshot.criteria.isDefault &&
            !snapshot.isDefaultFeed &&
            !snapshot.isLoading &&
            !snapshot.isLoadingMore &&
            snapshot.items.isEmpty() &&
            snapshot.fieldText.isEmpty() &&
            snapshot.errorMessage == null &&
            snapshot.inputError == null &&
            snapshot.tagSuggestions.isEmpty()
        ) {
            return
        }
        generation++
        searchJob?.cancel()
        loadMoreJob?.cancel()
        suggestionJob?.cancel()
        loadMoreJob = null
        _state.update {
            it.copy(
                fieldText = "",
                criteria = SearchCriteria(),
                items = emptyList(),
                nextUrl = null,
                totalCount = null,
                notice = null,
                isLoading = false,
                isLoadingMore = false,
                errorMessage = null,
                loadMoreError = null,
                inputError = null,
                tagSuggestions = emptyList(),
                isDefaultFeed = false,
            )
        }
    }

    /** Ensures the ordinary default feed is loading or already available (guide/fallback home). */
    private fun ensureDefaultFeedHome() {
        val snapshot = _state.value
        if (snapshot.criteria.isDefault && snapshot.isDefaultFeed) return
        executeSearch(SearchCriteria(), recordHistory = false)
    }

    /**
     * Launches one generation/refresh with the given settings. Only the newest
     * generation may apply its result; cancelling the job additionally interrupts
     * the repository call. With a batch on screen ([keepBatchOnFailure]) the old
     * content stays visible and the state shows "refreshing".
     */
    private fun startRecommendationGeneration(
        settings: RecommendationSettings,
        keepBatchOnFailure: Boolean,
    ) {
        // Any new generation supersedes a pending manual-refresh confirmation.
        _recommendationRefreshConfirmation.value = false
        // Entering ACTIVE / starting a new generation clears the fallback marker.
        fallbackFavoritesRevision = null
        val myGeneration = ++recommendationGeneration
        recommendationJob?.cancel()
        recommendationJob = null
        activeRecommendationQuery = RecommendationQuery.of(settings)

        val rec = _recommendation.value
        if (keepBatchOnFailure && rec.batch != null) {
            _recommendation.value = rec.copy(
                minRating = settings.minRating,
                loading = false,
                refreshing = true,
                errorMessage = null,
                cacheNotice = null,
            )
        } else {
            // No content to preserve: drop any old batch/tags and show generating.
            tagTranslationGeneration++
            tagTranslationJob?.cancel()
            tagTranslationJob = null
            _recommendation.value = rec.copy(
                minRating = settings.minRating,
                loading = true,
                refreshing = false,
                batch = null,
                rotationOffset = 0,
                eligibleCount = 0,
                afterExclusionCount = 0,
                afterRatingCount = 0,
                displayedItems = emptyList(),
                canRotate = false,
                errorMessage = null,
                cacheNotice = null,
                tagTranslations = emptyMap(),
            )
        }

        recommendationJob = viewModelScope.launch {
            val result: RecommendationResult = try {
                repository.generateRecommendations(settings)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // The data layer normally maps failures to Failure; stay safe if not.
                RecommendationResult.Failure(e.toUserMessage())
            }
            if (myGeneration != recommendationGeneration) return@launch
            applyRecommendationResult(result, keepBatchOnFailure)
        }
    }

    private fun applyRecommendationResult(
        result: RecommendationResult,
        keepBatchOnFailure: Boolean,
    ) {
        if (_recommendation.value.mode != RecommendationMode.ACTIVE) return
        when (result) {
            is RecommendationResult.Success -> {
                val rec = _recommendation.value
                val batch = result.batch
                recommendationBaseBatch = batch
                val page = recommendationPage(
                    batch = batch,
                    minRating = rec.minRating,
                    requestedOffset = 0,
                    excludedGids = currentRecommendationExcludedGids(batch),
                )
                recommendationJob = null
                _recommendation.value = rec.copy(
                    loading = false,
                    refreshing = false,
                    batch = batch,
                    // A new batch supersedes any earlier "not interested" undo.
                    lastNotInterested = null,
                    // A new generation (manual refresh or the 24h refresh) resets
                    // the rotation to the first batch.
                    rotationOffset = page.offset,
                    eligibleCount = page.eligibleCount,
                    afterExclusionCount = page.afterExclusionCount,
                    afterRatingCount = page.afterRatingCount,
                    displayedItems = page.items,
                    canRotate = page.canRotate,
                    errorMessage = null,
                    cacheNotice = null,
                )
                loadRecommendationTagTranslations(batch)
            }
            RecommendationResult.NotLoggedIn -> {
                // Not signed in: fall back to the default gallery feed with
                // needsLogin=true (the home shows a persistent login-requirement
                // card; no empty-favorites page). Never leave the UI stuck in a
                // loading state. Drop any cached batch so re-entering the home
                // page while signed out cannot resurrect it.
                recommendationJob = null
                repository.clearRecommendationCache()
                fallbackToDefaultFeed(needsLogin = true)
            }
            RecommendationResult.NoFavorites -> {
                // No favorites at all: the old batch is no longer valid. Drop the
                // cached batch too, so re-entering the home page does not
                // resurrect recommendations that the fallback just replaced.
                recommendationJob = null
                repository.clearRecommendationCache()
                fallbackToDefaultFeed(needsLogin = false)
            }
            RecommendationResult.NoProfile -> {
                // 1.2 cold start: no favorites and no liked tag preferences.
                // Fall back to the default feed and prompt for tag preferences.
                recommendationJob = null
                repository.clearRecommendationCache()
                fallbackToDefaultFeed(needsLogin = false)
                _recommendation.update { it.copy(needsPreferences = true) }
            }
            is RecommendationResult.Failure -> {
                recommendationJob = null
                val rec = _recommendation.value
                val message = result.message.ifBlank { "推荐生成失败，请稍后重试。" }
                if (keepBatchOnFailure && rec.batch != null) {
                    // Keep the old recommendation and report a light notice.
                    _recommendation.value = rec.copy(
                        loading = false,
                        refreshing = false,
                        cacheNotice = "刷新失败：$message",
                        errorMessage = null,
                    )
                } else {
                    _recommendation.value = rec.copy(
                        loading = false,
                        refreshing = false,
                        cacheNotice = null,
                        errorMessage = message,
                    )
                }
            }
        }
    }

    private fun fallbackToDefaultFeed(needsLogin: Boolean) {
        recommendationGeneration++
        recommendationJob = null
        _recommendationRefreshConfirmation.value = false
        tagTranslationGeneration++
        tagTranslationJob?.cancel()
        tagTranslationJob = null
        activeRecommendationQuery = null
        autoRefreshAttemptedKey = null
        // Remember the favorites revision at fallback time so onHomeResumed can
        // retry generation once the user favorites something new.
        fallbackFavoritesRevision = repository.favoritesRevision.value
        fallbackProfileVersion = repository.feedback.value.profileVersion
        val minRating = _recommendation.value.minRating
        _recommendation.value = RecommendationUiState(
            mode = RecommendationMode.FALLBACK,
            needsLogin = needsLogin,
            minRating = minRating,
        )
        ensureDefaultFeedHome()
    }

    /**
     * Fetches Chinese names for the first [RECOMMENDATION_TOP_TAG_LIMIT] high
     * frequency tags (bundled local index; failures fall back to the English tag
     * name in the UI). Only the latest translation request may apply.
     */
    private fun loadRecommendationTagTranslations(batch: RecommendationBatch) {
        val topTags = batch.topTags.take(RECOMMENDATION_TOP_TAG_LIMIT)
        val wanted = topTags.map { it.fullName }.toSet()
        val existing = _recommendation.value.tagTranslations.filterKeys { it in wanted }
        if (existing.size != _recommendation.value.tagTranslations.size) {
            _recommendation.update { it.copy(tagTranslations = existing) }
        }
        val myGeneration = ++tagTranslationGeneration
        tagTranslationJob?.cancel()
        tagTranslationJob = null
        if (topTags.isEmpty()) return
        val missing = topTags
            .filter { it.fullName !in existing }
            .map { GalleryTag(namespace = it.namespace, name = it.name) }
        if (missing.isEmpty()) return
        tagTranslationJob = viewModelScope.launch {
            val loaded = try {
                repository.tagTranslations(missing)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                emptyMap()
            }
            if (myGeneration != tagTranslationGeneration) return@launch
            _recommendation.update { state ->
                if (state.mode != RecommendationMode.ACTIVE || state.batch == null) {
                    state
                } else {
                    state.copy(tagTranslations = existing + loaded)
                }
            }
        }
    }

    /** Recomputes the visible rotation page from the current batch and local filters. */
    private fun applyRecommendationView(
        minRating: Int = _recommendation.value.minRating,
        requestedOffset: Int = _recommendation.value.rotationOffset,
    ) {
        _recommendation.update { state ->
            val page = recommendationPage(
                batch = state.batch,
                minRating = minRating,
                requestedOffset = requestedOffset,
                excludedGids = currentRecommendationExcludedGids(state.batch),
            )
            state.copy(
                minRating = minRating,
                rotationOffset = page.offset,
                eligibleCount = page.eligibleCount,
                afterExclusionCount = page.afterExclusionCount,
                afterRatingCount = page.afterRatingCount,
                displayedItems = page.items,
                canRotate = page.canRotate,
            )
        }
    }

    /**
     * gids hidden from the recommendation page for [batch], derived from the live
     * read / known-favorited sets. Favorited galleries are allowed when the batch
     * has includeFavorited=true; read-not-favorited ones stay hidden.
     */
    private fun currentRecommendationExcludedGids(batch: RecommendationBatch?): Set<Long> =
        recommendationExcludedGids(
            batch = batch,
            readingGids = if (repository.dedupe?.settings?.filterReadGroups == false) {
                emptySet()
            } else {
                readingRecommendationGids
            },
            knownFavoritedGids = knownFavoritedRecommendationGids,
        )

    private fun syncObservedInputs(settings: RecommendationSettings, loggedIn: Boolean) {
        observedInputs = RecommendationInputs.of(settings, loggedIn)
    }

    // ---------------------------------------------------------------------
    // Search
    // ---------------------------------------------------------------------

    /**
     * Entry point for every search-producing action. On the root Search tab,
     * default criteria never hit the network directly: they always go through
     * [showHome] so recommendation mode does not start the default feed request.
     * Tag-search pages (initialCriteria != null) keep the ordinary behaviour.
     */
    private fun runSearch(criteria: SearchCriteria, recordHistory: Boolean) {
        if (searchOnly && criteria.isDefault) {
            // Root Search tab: clearing all conditions returns to the docked
            // bottom search-ready state instead of loading a home feed.
            resetToIdle()
            return
        }
        if (isRoot && criteria.isDefault) {
            // Clearing the keyword on an already-default home only needs the
            // visible field cleared; the home content itself must stay intact.
            _state.update { current ->
                if (current.criteria.isDefault &&
                    (current.fieldText.isNotEmpty() ||
                        current.tagSuggestions.isNotEmpty() ||
                        current.inputError != null)
                ) {
                    current.copy(
                        fieldText = "",
                        tagSuggestions = emptyList(),
                        inputError = null,
                    )
                } else {
                    current
                }
            }
            showHome()
            return
        }
        executeSearch(criteria, recordHistory)
    }

    private fun executeSearch(criteria: SearchCriteria, recordHistory: Boolean) {
        // Keep the uploader homepage scoped even when the UI action replaced
        // the criteria (e.g. reset filters / history entry / tag suggestion).
        val scopedCriteria = if (fixedUploader.isNotEmpty() && criteria.uploader != fixedUploader) {
            criteria.copy(uploader = fixedUploader)
        } else {
            criteria
        }
        val validation = SearchQueryBuilder.validate(scopedCriteria)
        if (validation != null) {
            // Keep the previous result list intact; only show the input error.
            _state.update {
                it.copy(
                    fieldText = scopedCriteria.keyword,
                    inputError = validation,
                )
            }
            return
        }

        if (isRoot && !searchOnly && !scopedCriteria.isDefault) {
            // Leaving the home content for a real search: cancel recommendation
            // work so a late result cannot replace these search results.
            leaveHomeForSearch()
        }

        val myGeneration = ++generation
        searchJob?.cancel()
        loadMoreJob?.cancel()
        suggestionJob?.cancel()
        loadMoreJob = null

        // 1.2.1: uploader-homepage searches are not written to search history
        // (the page is reached from a gallery's uploader chip, not typed in);
        // this also keeps `uploader:` scopes out of the root search history.
        if (recordHistory && !scopedCriteria.isDefault && fixedUploader.isEmpty()) {
            repository.addSearchHistory(scopedCriteria)
        }

        _state.update {
            it.copy(
                fieldText = scopedCriteria.keyword,
                criteria = scopedCriteria,
                items = emptyList(),
                nextUrl = null,
                totalCount = null,
                notice = null,
                isLoading = true,
                isLoadingMore = false,
                errorMessage = null,
                loadMoreError = null,
                inputError = null,
                tagSuggestions = emptyList(),
                isDefaultFeed = scopedCriteria.isDefault,
            )
        }

        searchJob = viewModelScope.launch {
            try {
                // 1.2.1 "搜索时默认加上中文筛选": when the user has not chosen a
                // specific language (ANY), add language:chinese at query time.
                // The visible criteria stay unchanged so the default-feed/home
                // detection and the filter sheet keep their meaning; explicit
                // other languages (English/Japanese/...) and the "其他语言"
                // option are searched as chosen. Recommendation seed searches
                // go through EhRepository directly and are not affected.
                //
                // 1.2.1 uploader homepage: entering an uploader's page should
                // show ALL of their uploads, so the default Chinese filter is
                // not applied there (the user can still pick a language in the
                // filter sheet). Every other search keeps the preference.
                val effectiveCriteria = applyDefaultChineseSearch(
                    criteria = scopedCriteria,
                    defaultChineseOnly = prefs.searchChineseOnlyByDefault.value && fixedUploader.isEmpty(),
                )
                val page = repository.search(effectiveCriteria)
                if (myGeneration != generation) return@launch
                _state.update {
                    it.copy(
                        items = page.items,
                        nextUrl = page.nextUrl,
                        totalCount = page.totalCount,
                        notice = page.notice,
                        isLoading = false,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (myGeneration != generation) return@launch
                _state.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = e.toUserMessage(),
                    )
                }
            }
        }
    }

    fun loadMore() {
        val snapshot = _state.value
        val nextUrl = snapshot.nextUrl ?: return
        if (snapshot.isLoading || snapshot.isLoadingMore) return
        val myGeneration = generation
        _state.update { it.copy(isLoadingMore = true, loadMoreError = null) }
        loadMoreJob = viewModelScope.launch {
            try {
                val page = repository.searchNext(nextUrl)
                if (myGeneration != generation) return@launch
                _state.update { current ->
                    if (myGeneration != generation) {
                        current
                    } else {
                        current.copy(
                            items = (current.items + page.items).distinctBy { it.galleryKey },
                            // Guard against a server returning the same cursor.
                            nextUrl = page.nextUrl?.takeIf { it != nextUrl },
                            totalCount = page.totalCount ?: current.totalCount,
                            notice = page.notice ?: current.notice,
                            isLoadingMore = false,
                            loadMoreError = null,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (myGeneration != generation) return@launch
                _state.update {
                    it.copy(
                        isLoadingMore = false,
                        loadMoreError = e.toUserMessage(),
                    )
                }
            }
        }
    }
}
