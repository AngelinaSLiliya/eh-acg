package com.ehgallery.app.data

import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import coil.ImageLoader
import coil.request.ImageRequest
import com.ehgallery.app.core.NetworkStatus
import com.ehgallery.app.core.toUserMessage
import com.ehgallery.app.data.local.AppPreferences
import com.ehgallery.app.data.download.DownloadManager
import com.ehgallery.app.data.download.DownloadMeta
import com.ehgallery.app.data.download.DownloadStore
import com.ehgallery.app.data.download.GalleryDownloadState
import com.ehgallery.app.data.download.ImportProgress
import com.ehgallery.app.data.download.ImportSummary
import com.ehgallery.app.data.download.LocalDownloadImporter
import com.ehgallery.app.data.dedupe.DedupeRepository
import com.ehgallery.app.data.model.AuthState
import com.ehgallery.app.data.model.ConnectionDiagnostic
import com.ehgallery.app.data.model.EhFeedPage
import com.ehgallery.app.data.model.EhToplistType
import com.ehgallery.app.data.model.FavoriteCategory
import com.ehgallery.app.data.model.FavoriteEditor
import com.ehgallery.app.data.model.FavoriteState
import com.ehgallery.app.data.model.FavoritesPage
import com.ehgallery.app.data.model.GalleryDetail
import com.ehgallery.app.data.model.GalleryItem
import com.ehgallery.app.data.model.GalleryPage
import com.ehgallery.app.data.model.GalleryPageRef
import com.ehgallery.app.data.model.GalleryTag
import com.ehgallery.app.data.model.ReadingHistoryEntry
import com.ehgallery.app.data.model.RecommendationSettings
import com.ehgallery.app.data.model.SearchCriteria
import com.ehgallery.app.data.model.SearchHistoryEntry
import com.ehgallery.app.data.model.SearchLanguage
import com.ehgallery.app.data.model.SearchPage
import com.ehgallery.app.data.model.TagSuggestion
import com.ehgallery.app.data.recommendation.FavoriteSample
import com.ehgallery.app.data.recommendation.FavoriteSampler
import com.ehgallery.app.data.recommendation.FeedbackSnapshot
import com.ehgallery.app.data.recommendation.FeedbackStore
import com.ehgallery.app.data.recommendation.MapRecommendationGrouping
import com.ehgallery.app.data.recommendation.MyTagsClient
import com.ehgallery.app.data.recommendation.MyTagsImportResult
import com.ehgallery.app.data.recommendation.NoGrouping
import com.ehgallery.app.data.recommendation.NotInterestedEntry
import com.ehgallery.app.data.recommendation.RecommendationGrouping
import com.ehgallery.app.data.recommendation.RecommendationBatch
import com.ehgallery.app.data.recommendation.RecommendationCache
import com.ehgallery.app.data.recommendation.RecommendationEngine
import com.ehgallery.app.data.recommendation.RecommendationResult
import com.ehgallery.app.data.recommendation.RecommendedGallery
import com.ehgallery.app.data.recommendation.TagPreference
import com.ehgallery.app.data.recommendation.TagPreferenceState
import com.ehgallery.app.data.tag.TagTranslationStore
import com.ehgallery.app.data.net.EhApi
import com.ehgallery.app.data.net.EhAuthException
import com.ehgallery.app.data.net.EhException
import com.ehgallery.app.data.net.CookieStore
import com.ehgallery.app.data.net.EhUrls
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Single facade used by the UI for network, account, favorites cache and
 * reading state. Authentication is derived from the persistent CookieStore.
 */
class EhRepository(
    private val context: Context,
    private val prefs: AppPreferences,
    private val api: EhApi,
    private val cookieStore: CookieStore,
    private val imageLoader: ImageLoader,
    private val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    /** Logged-in HTTP client, used only for the manual My Tags import. */
    private val httpClient: OkHttpClient? = null,
    /** 1.2 conservative dedupe (gdata/cover hash/global pause). */
    private val dedupeRepository: DedupeRepository? = null,
) {
    /** Bundled Chinese tag names used by tag suggestions and recommendation labels. */
    private val tagTranslationStore = TagTranslationStore(context.applicationContext.assets)

    /**
     * 1.2 local recommendation feedback and tag preferences (app-private
     * feedback.json). Never stores titles, favorite notes, cookies or passwords.
     */
    private val feedbackStore = FeedbackStore(File(context.applicationContext.filesDir, "feedback.json"))

    /** Public accessor for the search/recommendation UI and settings. */
    val dedupe: DedupeRepository? get() = dedupeRepository

    private val _feedback = MutableStateFlow(feedbackStore.snapshot())
    val feedback: StateFlow<FeedbackSnapshot> = _feedback.asStateFlow()

    init {
        syncFeedbackAccount()
    }

    private val downloadStore =
        DownloadStore(File(context.applicationContext.filesDir, "downloads"))

    private val downloadManager = DownloadManager(
        store = downloadStore,
        scope = appScope,
        detailProvider = { gid, token -> getGalleryDetail(gid, token) },
        pageProvider = { gid, token, ref -> api.galleryPage(gid, token, ref) },
        imageProvider = { url -> api.galleryImage(url) },
        previewChunkProvider = { gid, token, chunk -> api.galleryPreviewChunk(gid, token, chunk) },
    )

    private val localDownloadImporter = LocalDownloadImporter(
        context = context.applicationContext,
        store = downloadStore,
        onImported = downloadManager::registerImported,
    )

    /** Per-gallery offline download state, keyed by "$gid/$token". */
    val downloads: StateFlow<Map<String, GalleryDownloadState>> = downloadManager.states

    private val _auth = MutableStateFlow(
        AuthState(
            isLoggedIn = cookieStore.hasSignedIn(),
            displayName = prefs.displayName.value,
        ),
    )
    val auth: StateFlow<AuthState> = _auth.asStateFlow()

    /**
     * Monotonic auth-session generation. Incremented on every sign-in/logout
     * transition ([login] entry and failure, [completeWebLogin] success,
     * [onSignedIn], [logout]) so profile or display-name callbacks started in an
     * older session can never write under a newer account. Writes happen under
     * [sessionLock]; readers use the atomic value ([currentSessionEpoch]).
     */
    private val authEpoch = AtomicLong(0L)

    /**
     * Serializes auth-session display-name transitions: epoch bumps, name +
     * trust writes, and the epoch/trust checks before a late write.
     */
    private val sessionLock = Any()

    /**
     * Trust level of the currently stored display name (higher wins):
     * 0 = none / typed-username fallback, 1 = generic DOM fallback,
     * 2 = trusted WebView capture / login-response name, 3 = forums profile.
     * Guarded by [sessionLock]; reset to 0 whenever the user is signed out.
     */
    private var displayNameTrust = DISPLAY_NAME_TRUST_NONE

    /**
     * Monotonic id of the current auth session; it changes on every native
     * login, completed web login and logout. Callers may capture it and pass it
     * as `expectedEpoch` to [rememberDisplayName] (or compare it around their
     * own work) so a late callback from an old account is ignored.
     */
    fun currentSessionEpoch(): Long = authEpoch.get()

    /** Incremented whenever favorites change, so the favorites screen can refresh. */
    private val _favoritesRevision = MutableStateFlow(0L)
    val favoritesRevision: StateFlow<Long> = _favoritesRevision.asStateFlow()

    private val _favoriteCategories = MutableStateFlow<List<FavoriteCategory>>(emptyList())
    val favoriteCategories: StateFlow<List<FavoriteCategory>> = _favoriteCategories.asStateFlow()

    /**
     * Gids whose favorite state is known locally: favoriting adds the gid and
     * unfavoriting (category == null) removes it. Loaded from
     * [AppPreferences.knownFavoritedGids] so it survives restarts and persisted
     * on every change; cleared (memory + prefs) on login/logout so it never
     * leaks across accounts. The recommendation feed observes this together
     * with [readingHistory] for live exclusion, and recommendation generation
     * passes it into the engine's favorite pool.
     */
    private val _knownFavoritedGids = MutableStateFlow(prefs.knownFavoritedGids())
    val knownFavoritedGids: StateFlow<Set<Long>> = _knownFavoritedGids.asStateFlow()

    /** Serializes known-favorite memory + prefs updates (save vs clear vs save). */
    private val knownFavoritesLock = Any()

    /**
     * Bumped whenever [clearKnownFavoritedGids] runs (login/logout/account
     * switch). A saveFavorite in flight captures it before the API call and
     * only updates memory/prefs when it is unchanged afterwards, so an old
     * account's write completing after logout/login cannot leak a gid into the
     * next account's known-favorite set.
     */
    private val knownFavoritesEpoch = AtomicLong(0L)

    /**
     * 1.3.0: merges gids from a successfully loaded favorites page into the
     * locally known favorited set, so gallery-card hearts show as filled for
     * pre-existing favorites too (not only items favorited on this device).
     *
     * Callers capture [EhRepository.currentSessionEpoch] before loading and
     * pass it as [expectedEpoch]; a late page from an old account is ignored
     * (same epoch guard as [saveFavorite], and login/logout clears the set).
     */
    fun rememberKnownFavoritedGids(
        gids: Collection<Long>,
        expectedEpoch: Long = currentSessionEpoch(),
    ) {
        if (!auth.value.isLoggedIn) return
        val valid = gids.asSequence().filter { it > 0L }.toSet()
        if (valid.isEmpty()) return
        synchronized(knownFavoritesLock) {
            // Guard against a late favorites page from an old account. Callers
            // pass the auth session epoch captured before the request; authEpoch
            // (not knownFavoritesEpoch) is the right generation here: a failed
            // login bumps authEpoch only, which must not permanently disable
            // the sync for the next successful login.
            if (currentSessionEpoch() != expectedEpoch) return
            val current = _knownFavoritedGids.value
            val updated = current + valid
            if (updated != current) {
                _knownFavoritedGids.value = updated
                prefs.setKnownFavoritedGids(updated)
            }
        }
    }

    /**
     * A one-shot request from another screen (currently History) to run a
     * search. The Search screen consumes and clears it.
     */
    private val _pendingSearch = MutableStateFlow<SearchCriteria?>(null)
    val pendingSearch: StateFlow<SearchCriteria?> = _pendingSearch.asStateFlow()

    private val detailCache = ConcurrentHashMap<String, CachedDetail>()

    /** Local recommendation cache; the batch holds no account secrets or notes. */
    private val recommendationCache =
        RecommendationCache(File(context.applicationContext.filesDir, RECOMMENDATION_CACHE_FILE))

    /** In-memory mirror of [recommendationCache]; null means "not loaded/cleared". */
    @Volatile
    private var cachedRecommendation: RecommendationBatch? = null

    private val recommendationJobLock = Any()
    private var recommendationJob: Job? = null

    /**
     * Guards the recommendation cache's memory/file state together with
     * [recommendationEpoch]: [clearRecommendationCache] bumps the epoch, clears
     * memory and deletes the file under this lock, and the generation write-back
     * checks the epoch + login state and writes under the same lock. This makes
     * "clear" and "write result" atomic relative to each other, so a logout or
     * account switch can never let an old in-flight result repopulate the cache.
     */
    private val recommendationWriteLock = Any()

    /**
     * Incremented whenever the cache is cleared (including logout/login). A
     * generation captures it at start and only writes the cache when the epoch
     * is unchanged, so an in-flight run cannot resurrect a cleared batch.
     */
    private val recommendationEpoch = AtomicLong(0L)

    val displayName: StateFlow<String?> = prefs.displayName
    val readingHistory: StateFlow<List<ReadingHistoryEntry>> = prefs.readingHistory
    val searchHistory: StateFlow<List<SearchHistoryEntry>> = prefs.searchHistory

    // ---------------------------------------------------------------------
    // Search / gallery / reader
    // ---------------------------------------------------------------------

    suspend fun search(criteria: SearchCriteria): SearchPage = api.search(criteria)

    suspend fun searchNext(nextUrl: String): SearchPage = api.searchNext(nextUrl)

    /**
     * 1.3.0 official home feeds. Both endpoints are guest-accessible and are
     * simple pass-throughs to [EhApi]; no local cache is written (the new home
     * screen owns its own state), and no login or session switch is required.
     */
    suspend fun popularGalleries(): EhFeedPage = api.popular()

    /** One zero-based page of the official gallery toplist [type]. */
    suspend fun toplistGalleries(type: EhToplistType, page: Int = 0): EhFeedPage =
        api.toplist(type, page)

    /** Suggests tags matching a Chinese translation or English tag name. */
    suspend fun tagSuggestions(query: String): List<TagSuggestion> = tagTranslationStore.suggest(query)

    /** Exact Chinese/English/`ns:name` tag match, used when pressing Search. */
    suspend fun exactTagSuggestion(query: String): TagSuggestion? = tagTranslationStore.exact(query)

    fun requestSearch(criteria: SearchCriteria) {
        _pendingSearch.value = criteria
    }

    fun clearPendingSearch() {
        _pendingSearch.value = null
    }

    suspend fun getGalleryDetail(gid: Long, token: String, force: Boolean = false): GalleryDetail {
        val key = galleryKey(gid, token)
        val now = System.currentTimeMillis()
        if (!force) {
            detailCache[key]?.takeIf { now - it.fetchedAt < DETAIL_CACHE_TTL_MS }?.let {
                // Opening the detail page again from the short-lived cache still
                // counts as a view for the local feedback profile.
                recordDetailFeedback(it.detail)
                return it.detail
            }
        }
        val revisionBefore = _favoritesRevision.value
        val authBefore = _auth.value.isLoggedIn
        var detail = authAware { api.galleryDetail(gid, token) }
        // A favorite save/remove (or a login/logout) may have completed while
        // this detail request was in flight. Never let the older response
        // overwrite the newer favorite state: keep the cached favorite, or
        // re-fetch once if the account state itself changed mid-request.
        if (_favoritesRevision.value != revisionBefore) {
            val cached = detailCache[key]?.detail
            detail = when {
                cached != null -> detail.copy(
                    favorite = cached.favorite ?: detail.favorite,
                    favoriteCount = cached.favoriteCount ?: detail.favoriteCount,
                    favoriteName = cached.favoriteName,
                )
                _auth.value.isLoggedIn != authBefore -> authAware { api.galleryDetail(gid, token) }
                else -> detail
            }
        }
        detailCache[key] = CachedDetail(detail, now)
        recordDetailFeedback(detail)
        return detail
    }

    /**
     * Cache-only lookup (no network). Lets another screen sync favorite state
     * after it was changed elsewhere (e.g. favoriting inside the reader).
     */
    fun cachedGalleryDetail(gid: Long, token: String): GalleryDetail? =
        detailCache[galleryKey(gid, token)]?.detail

    suspend fun getGalleryPreviewChunk(gid: Long, token: String, chunk: Int): List<GalleryPageRef> =
        api.galleryPreviewChunk(gid, token, chunk)

    suspend fun getGalleryPage(gid: Long, token: String, ref: GalleryPageRef): GalleryPage =
        authAware { api.galleryPage(gid, token, ref) }

    fun prefetchImage(url: String) {
        if (url.isBlank()) return
        imageLoader.enqueue(
            ImageRequest.Builder(context)
                .data(url)
                .build(),
        )
    }

    // ---------------------------------------------------------------------
    // Offline downloads / page cache
    // ---------------------------------------------------------------------

    fun downloadState(gid: Long, token: String): GalleryDownloadState =
        downloadManager.state(gid, token)

    fun startDownload(gid: Long, token: String, title: String = "", totalPages: Int = 0) =
        downloadManager.start(gid, token, title, totalPages)

    fun cancelDownload(gid: Long, token: String) = downloadManager.cancel(gid, token)

    fun deleteDownload(gid: Long, token: String) {
        // Local imports have synthetic ids; drop their reading-history record too,
        // since it could never be opened as an E-Hentai gallery afterwards.
        if (downloadManager.meta(gid, token)?.imported == true) {
            prefs.removeReadingHistory(gid, token)
        }
        downloadManager.delete(gid, token)
    }

    fun deleteAllDownloads() {
        downloadManager.deleteAll()
        prefs.readingHistory.value.filter { it.gid < 0 }.forEach { entry ->
            prefs.removeReadingHistory(entry.gid, entry.token)
        }
    }

    fun downloadMeta(gid: Long, token: String): DownloadMeta? = downloadManager.meta(gid, token)

    /** Local absolute path of a downloaded page image, or null if not downloaded. */
    fun localPagePath(gid: Long, token: String, index: Int): String? =
        downloadManager.localImagePath(gid, token, index)

    // ---------------------------------------------------------------------
    // Local-only imports (SAF folder / loose images / ZIP-CBZ)
    // ---------------------------------------------------------------------

    suspend fun importLocalFolder(
        treeUri: Uri,
        onProgress: (ImportProgress) -> Unit = {},
    ): ImportSummary = localDownloadImporter.importFolder(treeUri, onProgress)

    suspend fun importLocalImages(
        uris: List<Uri>,
        onProgress: (ImportProgress) -> Unit = {},
    ): ImportSummary = localDownloadImporter.importImages(uris, onProgress)

    suspend fun importLocalArchives(
        uris: List<Uri>,
        onProgress: (ImportProgress) -> Unit = {},
    ): ImportSummary = localDownloadImporter.importArchives(uris, onProgress)

    fun clearImageCache() {
        imageLoader.memoryCache?.clear()
        imageLoader.diskCache?.clear()
    }

    // ---------------------------------------------------------------------
    // Favorites
    // ---------------------------------------------------------------------

    suspend fun getFavorites(category: Int?, keyword: String): FavoritesPage {
        val page = authAware { api.favorites(category, keyword) }
        updateFavoriteCategories(page.categories)
        return page
    }

    suspend fun getFavoritesNext(nextUrl: String): FavoritesPage {
        val page = authAware { api.favoritesNext(nextUrl) }
        updateFavoriteCategories(page.categories)
        return page
    }

    suspend fun loadFavoriteCategories(force: Boolean = false): List<FavoriteCategory> {
        if (!force && _favoriteCategories.value.isNotEmpty()) return _favoriteCategories.value
        return try {
            val page = api.favorites(category = null, keyword = "")
            updateFavoriteCategories(page.categories)
            _favoriteCategories.value.ifEmpty { defaultFavoriteCategories() }
        } catch (e: EhException.NotLoggedIn) {
            refreshAuth()
            throw e
        }
    }

    suspend fun loadFavoriteEditor(gid: Long, token: String): FavoriteEditor? {
        return try {
            val editor = api.favoriteEditor(gid, token)
            if (editor != null) {
                if (editor.categories.isNotEmpty() && _favoriteCategories.value.isEmpty()) {
                    _favoriteCategories.value = editor.categories
                }
                if (editor.state.favorited) {
                    val key = galleryKey(gid, token)
                    detailCache[key]?.let { entry ->
                        detailCache[key] = entry.copy(
                            detail = entry.detail.copy(favorite = editor.state),
                        )
                    }
                }
            }
            editor
        } catch (e: EhException.NotLoggedIn) {
            refreshAuth()
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Adds a favorite to [category], modifies it, or removes it when category is
     * null. The site popup endpoint handles all three cases.
     */
    suspend fun saveFavorite(gid: Long, token: String, category: Int?, note: String) {
        val knownEpoch = knownFavoritesEpoch.get()
        try {
            api.saveFavorite(gid, token, category, note)
        } catch (e: EhException.NotLoggedIn) {
            refreshAuth()
            throw e
        }
        // Live favorite knowledge for the recommendation feed. saveFavorite also
        // handles removal (category == null), so both favorite and unfavorite
        // paths are covered here. Only updated after the site accepted the write.
        // Memory + prefs are updated under one lock so concurrent saves cannot
        // persist a stale set; the epoch check drops the write if the account
        // was logged out / switched while the request was in flight.
        synchronized(knownFavoritesLock) {
            if (knownFavoritesEpoch.get() == knownEpoch) {
                val current = _knownFavoritedGids.value
                val updated = if (category == null) current - gid else current + gid
                _knownFavoritedGids.value = updated
                prefs.setKnownFavoritedGids(updated)
            }
        }
        val key = galleryKey(gid, token)
        detailCache[key]?.let { entry ->
            val old = entry.detail.favorite ?: FavoriteState()
            val newState = if (category == null) {
                FavoriteState(favorited = false, category = null, note = "")
            } else {
                FavoriteState(favorited = true, category = category, note = note)
            }
            val delta = when {
                !old.favorited && newState.favorited -> 1
                old.favorited && !newState.favorited -> -1
                else -> 0
            }
            val newCount = entry.detail.favoriteCount?.let { (it + delta).coerceAtLeast(0) }
            detailCache[key] = entry.copy(
                detail = entry.detail.copy(
                    favorite = newState,
                    favoriteCount = newCount,
                    favoriteName = null,
                ),
            )
        }
        _favoritesRevision.update { it + 1 }
        recordFavoriteFeedback(gid, token, favorited = category != null)
    }

    suspend fun removeFavorite(gid: Long, token: String) = saveFavorite(gid, token, null, "")

    // ---------------------------------------------------------------------
    // 1.2 recommendation feedback, tag preferences and My Tags (read-only)
    // ---------------------------------------------------------------------

    private fun feedbackAccountKey(): String =
        cookieStore.cookieValue(EhUrls.HOME.toHttpUrl(), CookieStore.KEY_MEMBER_ID)
            ?.takeIf { it.isNotBlank() }
            ?: "member"

    /**
     * Switches the feedback namespace with the signed-in account. A different
     * account (or logout) wipes local feedback and tag preferences so one
     * account's behavior/preferences can never leak into another's feed.
     */
    private fun syncFeedbackAccount() {
        if (cookieStore.hasSignedIn()) {
            feedbackStore.activateAccount(feedbackAccountKey())
        } else {
            feedbackStore.clear()
        }
        publishFeedback()
    }

    private fun publishFeedback() {
        _feedback.value = feedbackStore.snapshot()
    }

    private fun recordDetailFeedback(detail: GalleryDetail) {
        feedbackStore.recordDetailView(
            gid = detail.gid,
            tags = RecommendationEngine.normalizedTagNames(detail.tags),
            category = detail.category,
            rating = detail.rating,
        )
        publishFeedback()
    }

    private fun recordFavoriteFeedback(gid: Long, token: String, favorited: Boolean) {
        val detail = detailCache[galleryKey(gid, token)]?.detail
        feedbackStore.recordFavorite(
            gid = gid,
            favorited = favorited,
            tags = detail?.let { RecommendationEngine.normalizedTagNames(it.tags) }.orEmpty(),
            category = detail?.category,
            rating = detail?.rating,
        )
        publishFeedback()
    }

    /** Local tag preference (like / hide / neutral). Returns false for an invalid tag. */
    fun setTagPreference(
        fullName: String,
        state: TagPreferenceState,
        weight: Double? = null,
    ): Boolean {
        val result = feedbackStore.setTagPreference(fullName, state, weight)
        publishFeedback()
        return state == TagPreferenceState.NORMAL || result != null
    }

    fun removeTagPreference(fullName: String): Boolean {
        val removed = feedbackStore.removeTagPreference(fullName)
        publishFeedback()
        return removed
    }

    fun tagPreferences(): List<TagPreference> = feedbackStore.tagPreferences()

    /**
     * Manual, read-only import of the signed-in account's My Tags page.
     * Uses the normal logged-in HTTP client (the one backed by CookieStore);
     * never the zero-cookie diagnostic client. Runs on the IO dispatcher and
     * never throws for network/DOM failures.
     */
    suspend fun importMyTags(): MyTagsImportResult {
        if (!_auth.value.isLoggedIn) return MyTagsImportResult.NotLoggedIn
        val client = httpClient ?: return MyTagsImportResult.Failure(
            "My Tags 导入暂不可用，请手动设置标签偏好。",
        )
        val result = withContext(Dispatchers.IO) { MyTagsClient(client).fetch() }
        if (result is MyTagsImportResult.Success) {
            feedbackStore.importMyTags(result.preferences)
            publishFeedback()
        }
        return result
    }

    /** Marks a recommendation (and its whole known group) as "not interested". */
    fun recordNotInterested(item: RecommendedGallery): NotInterestedEntry {
        val entry = feedbackStore.recordNotInterested(
            gid = item.gallery.gid,
            groupKey = item.groupKey,
            memberGids = item.groupMemberGids.ifEmpty { listOf(item.gallery.gid) },
            tags = RecommendationEngine.normalizedTagNames(item.gallery.tags),
        )
        publishFeedback()
        return entry
    }

    fun undoNotInterested(entry: NotInterestedEntry) {
        feedbackStore.undoNotInterested(entry)
        publishFeedback()
    }

    /**
     * Re-scores the current candidate pool locally after a feedback change
     * (not interested / undo). Zero network requests.
     */
    fun rerankRecommendations(
        batch: RecommendationBatch,
        excludedGids: Set<Long> = emptySet(),
    ): RecommendationBatch {
        val snapshot = feedbackStore.snapshot()
        val reranked = RecommendationEngine.rerank(batch, snapshot, excludedGids)
        return batch.copy(items = reranked, profileVersion = snapshot.profileVersion)
    }

    // ---------------------------------------------------------------------
    // Recommendations (1.1)
    // ---------------------------------------------------------------------

    /**
     * Chinese translations for [tags], keyed by each tag's exact original
     * [GalleryTag.fullName] string. Tags without a bundled translation are
     * omitted. Lookups are namespaced, so the same English name in different
     * namespaces can resolve differently.
     */
    suspend fun tagTranslations(tags: List<GalleryTag>): Map<String, String> {
        if (tags.isEmpty()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        for (tag in tags) {
            if (tag.namespace.isBlank() || tag.name.isBlank()) continue
            val translated = tagTranslationStore.translation(tag.namespace, tag.name) ?: continue
            result[tag.fullName] = translated
        }
        return result
    }

    /**
     * Returns the last generated recommendation batch, reading the local cache
     * file on first use. No TTL is applied here; the UI decides whether a batch
     * is still fresh (24h). Returns null when no cache exists or it is corrupt.
     */
    fun cachedRecommendationBatch(): RecommendationBatch? = synchronized(recommendationWriteLock) {
        cachedRecommendation?.let { return it }
        // 1.2: old 1.1.x caches (algorithmVersion 1 / no group info) are not
        // reused; they are regenerated on first entry after the upgrade.
        val loaded = recommendationCache.loadCompatible() ?: return null
        cachedRecommendation = loaded
        loaded
    }

    /**
     * Clears the in-memory and on-disk recommendation cache and cancels any
     * generation still running, so a late result cannot repopulate the cache.
     *
     * The epoch bump + memory/file clear happen inside [recommendationWriteLock]
     * before the job is cancelled: the generation write-back uses the same lock
     * and refuses to write when the epoch changed or the session is gone. Even
     * if a generation is past its last suspension point, it either writes before
     * this clear (and is then wiped) or observes the new epoch and skips writing.
     */
    fun clearRecommendationCache() {
        synchronized(recommendationWriteLock) {
            recommendationEpoch.incrementAndGet()
            cachedRecommendation = null
            recommendationCache.clear()
        }
        // Cancel outside the cache lock; the generation's finally only touches
        // recommendationJobLock, so there is no lock-order cycle.
        cancelRecommendationJob()
    }

    /**
     * Generates a fresh recommendation batch from a favorites sample chosen by
     * [settings]: `sampleSize` (10..50, default 30), `samplingMode` (newest
     * favorites or a random draw from the read pool) and `includeFavorited`
     * (whether already-favorited galleries may be pushed). See
     * [sampleFavorites] for the page-reading rules.
     *
     * - Concurrent calls cancel the previous generation; the older caller sees
     *   a [CancellationException], which is always rethrown rather than turned
     *   into a [RecommendationResult.Failure].
     * - Not logged in -> [RecommendationResult.NotLoggedIn].
     * - No favorites -> [RecommendationResult.NoFavorites].
     * - No usable seed tags -> [RecommendationResult.Failure] with a message.
     * - At least one seed search succeeded -> [RecommendationResult.Success],
     *   even if fewer than `sampleSize` (or zero) items matched; an empty `items` list is
     *   a valid "nothing matched" result and the UI shows its empty state.
     * - Every seed search failed -> [RecommendationResult.Failure] with the
     *   first error's user-facing message.
     * - Any other error -> [RecommendationResult.Failure]; nothing is thrown to
     *   the UI except cancellation.
     *
     * Candidate searches go through [search] (the shared 3.1s search throttle)
     * and are never added to the search history.
     */
    suspend fun generateRecommendations(settings: RecommendationSettings): RecommendationResult {
        val job = appScope.async(Dispatchers.IO) { generateRecommendationsInternal(settings) }
        val previous = synchronized(recommendationJobLock) {
            val old = recommendationJob
            recommendationJob = job
            old
        }
        previous?.cancel()
        return try {
            job.await()
        } catch (e: CancellationException) {
            job.cancel()
            throw e
        } finally {
            synchronized(recommendationJobLock) {
                if (recommendationJob === job) recommendationJob = null
            }
        }
    }

    private suspend fun generateRecommendationsInternal(
        settings: RecommendationSettings,
    ): RecommendationResult {
        val epoch = recommendationEpoch.get()
        if (!_auth.value.isLoggedIn) return RecommendationResult.NotLoggedIn
        return try {
            val sample = sampleFavorites(settings)
            currentCoroutineContext().ensureActive()
            val feedbackSnapshot = feedbackStore.snapshot()
            val hasLikedPreferences = feedbackSnapshot.tagPreferences.any {
                it.state == TagPreferenceState.LIKE
            }
            if (sample.favorites.isEmpty() && !hasLikedPreferences) {
                return RecommendationResult.NoProfile
            }

            val profile = RecommendationEngine.buildProfile(
                favorites = sample.favorites,
                sampleLimit = RecommendationSettings.DEFAULT_SAMPLE_SIZE,
                feedback = feedbackSnapshot,
                now = System.currentTimeMillis(),
            )
            if (profile.seeds.isEmpty() && profile.hubTags.isEmpty()) {
                return if (sample.favorites.isEmpty()) {
                    RecommendationResult.NoProfile
                } else {
                    RecommendationResult.Failure(NO_USABLE_TAGS_MESSAGE)
                }
            }

            val language = if (settings.chineseOnly) SearchLanguage.CHINESE else SearchLanguage.ANY
            val candidatesBySeed = LinkedHashMap<String, List<GalleryItem>>()
            var successfulSearches = 0
            var firstError: Throwable? = null
            // Budget: at most 5 seed searches + 2 hub searches, on top of at
            // most 2 favorites pages => <= 9 requests per generation.
            val searchTags = (profile.seeds.map { it.fullName } + profile.hubTags)
                .distinct()
                .take(RecommendationEngine.MAX_SEEDS + RecommendationEngine.MAX_HUB_TAGS)
            for (seed in searchTags) {
                currentCoroutineContext().ensureActive()
                try {
                    // No minimum rating here: the recommendations screen filters
                    // `gallery.rating` locally. Never records search history.
                    val page = search(
                        SearchCriteria(
                            tags = listOf(seed),
                            language = language,
                        ),
                    )
                    candidatesBySeed[seed] = page.items
                    successfulSearches++
                } catch (e: CancellationException) {
                    throw e
                } catch (e: EhException.NotLoggedIn) {
                    refreshAuth()
                    return RecommendationResult.NotLoggedIn
                } catch (e: Throwable) {
                    if (firstError == null) firstError = e
                }
            }
            if (successfulSearches == 0) {
                val message = firstError?.toUserMessage() ?: "推荐生成失败，请稍后重试。"
                return RecommendationResult.Failure(message)
            }

            // "推荐中过滤已读作品组" (default on) can be switched off in
            // Settings → 推荐 → 合并重复; when off, read groups stay eligible
            // (the favorite / includeFavorited rules still apply).
            val filterReadGroups = dedupeRepository?.settings?.filterReadGroups ?: true
            val readingGids = if (filterReadGroups) {
                prefs.readingHistory.value.map { it.gid }.toSet()
            } else {
                emptySet()
            }
            // Locally known favorites (this session + persisted) join the read
            // pool in the engine's favorite pool. includeFavorited=true lets
            // them be recommended even when read; false excludes them. This
            // mirrors the UI's live exclusion
            // `readingGids - (batch.favoritePoolGids + knownFavoritedGids)`.
            val knownFavorites = _knownFavoritedGids.value
            val batch = RecommendationEngine.buildBatch(
                profile = profile,
                candidatesBySeed = candidatesBySeed,
                readingGids = readingGids,
                settings = settings,
                generatedAt = System.currentTimeMillis(),
                extraExcludeGids = sample.allReadGids,
                allFavoriteGids = sample.allReadGids + knownFavorites,
                feedback = feedbackSnapshot,
                grouping = recommendationGrouping(),
            ) ?: return RecommendationResult.Failure(NO_USABLE_TAGS_MESSAGE)

            // Write memory + disk under the same lock as clearRecommendationCache,
            // re-checking the epoch and login state inside the critical section.
            // A logout/login clears the cache under this lock (and bumps the
            // epoch), so an old result can never be written back after the clear.
            // If the epoch changed but the session is still valid (manual cache
            // clear), the batch is returned to the caller without being cached.
            val stillLoggedIn = synchronized(recommendationWriteLock) {
                if (!_auth.value.isLoggedIn) {
                    false
                } else {
                    if (recommendationEpoch.get() == epoch) {
                        cachedRecommendation = batch
                        recommendationCache.save(batch)
                    }
                    true
                }
            }
            if (!stillLoggedIn) return RecommendationResult.NotLoggedIn
            RecommendationResult.Success(batch)
        } catch (e: CancellationException) {
            throw e
        } catch (e: EhException.NotLoggedIn) {
            refreshAuth()
            RecommendationResult.NotLoggedIn
        } catch (e: Throwable) {
            RecommendationResult.Failure(e.toUserMessage())
        }
    }

    /**
     * Reads the favorites sampling pool ordered by favorited time, in compact
     * layout, and selects the profile sample according to [settings]:
     *
     * - up to [FavoriteSampler.MAX_PAGES] (4) pages are read in a loop;
     * - after each page the walk continues only while
     *   [FavoriteSampler.shouldReadNextPage] reports that the distinct pool is
     *   below [FavoriteSampler.poolTarget] and the site returned a next cursor
     *   (RECENT: `sampleSize` items needed; RANDOM: 2×sampleSize clamped 50..100);
     * - a later page failing for a non-session reason simply stops the walk and
     *   keeps the pages already read (cancellation and NotLoggedIn propagate);
     * - RECENT keeps the newest `sampleSize` entries, RANDOM shuffles the whole
     *   read pool and draws `sampleSize` unique entries; `allReadGids` covers
     *   the whole read pool in both modes.
     *
     * The site applies `inline_set=fs_f` (favorited-time order) via a redirect
     * that sets the `fs` cookie, and layout is controlled by the `sl` cookie
     * (`dm_0` = compact, the raw value behind the app's `inline_set=dm_l`).
     * Because there is only one `inline_set` query parameter, both are sent as
     * temporary cookie overrides: `sl=dm_0` and `fs=f`. They are held across
     * the redirect and every later page, never persisted, and the previous
     * `sl`/`fs` values are restored in `finally`, so the account's saved
     * favorites sort/layout is not changed permanently.
     *
     * UNVERIFIED against a real account: the exact redirect/cookie behavior of
     * `inline_set=fs_f` on `/favorites.php` and whether `#unext` keeps the sort
     * need real-device verification (see docs/real-account-checklist.md). The
     * code mirrors the reference implementations: SXJ's favorites sort dialog
     * (`inline_set=fs_f` = favorited time) and EhPanda's `fs` option.
     */
    @Suppress("UNUSED_PARAMETER")
    private suspend fun sampleFavorites(settings: RecommendationSettings): FavoriteSample =
        cookieStore.withTemporaryCookies(RECOMMENDATION_COOKIES) {
            val pages = ArrayList<FavoritesPage>(FavoriteSampler.MAX_PAGES)
            var nextUrl: String? = null
            for (index in 0 until FavoriteSampler.MAX_PAGES) {
                val page: FavoritesPage = if (index == 0) {
                    api.recommendationFavorites()
                } else {
                    val cursor = nextUrl
                    if (cursor == null) break
                    try {
                        api.recommendationFavoritesNext(cursor)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: EhException.NotLoggedIn) {
                        throw e
                    } catch (_: Throwable) {
                        // A failed later page must not throw away the pages
                        // already read: stop the walk with a shorter pool.
                        // Cancellation and session problems still propagate.
                        break
                    }
                }
                pages += page
                nextUrl = page.nextUrl
                if (!FavoriteSampler.shouldReadNextPage(
                        itemsRead = FavoriteSampler.uniqueCount(pages),
                        hasNextPage = nextUrl != null,
                        targetSize = RecommendationSettings.DEFAULT_SAMPLE_SIZE,
                    )
                ) {
                    break
                }
            }
            FavoriteSampler.sample(
                pages = pages,
                sampleLimit = RecommendationSettings.DEFAULT_SAMPLE_SIZE,
            )
        }

    /**
     * Group mapping for the recommendation engine, adapted from the dedupe
     * store (gid -> group id + preferred representative). When dedupe has not
     * discovered any group yet this is [NoGrouping].
     */
    private fun recommendationGrouping(): RecommendationGrouping {
        val dedupe = dedupeRepository ?: return NoGrouping
        val groups = dedupe.groupsForRecommendations()
        if (groups.isEmpty()) return NoGrouping
        val gidToGroup = LinkedHashMap<Long, Long?>()
        val representativeByGroup = HashMap<Long, Long>()
        for ((index, group) in groups.withIndex()) {
            val numericId = (index + 1).toLong()
            for (gid in group.memberGids) gidToGroup[gid] = numericId
            group.representativeGid?.let { representativeByGroup[numericId] = it }
        }
        return MapRecommendationGrouping(gidToGroup, representativeByGroup)
    }

    private fun cancelRecommendationJob() {
        val job = synchronized(recommendationJobLock) {
            val current = recommendationJob
            recommendationJob = null
            current
        }
        job?.cancel()
    }

    // ---------------------------------------------------------------------
    // Account
    // ---------------------------------------------------------------------

    /**
     * Signs in with the native forum form. On failure all cookies from the
     * attempt are removed so the app never keeps a half-authenticated session.
     *
     * Session/name rules (1.1.2): the auth epoch is bumped at entry and again on
     * failure, so profile requests started in the previous session are always
     * invalidated. The display name comes from the sign-in response when it
     * yields a name (trust = 2), otherwise from the username the user typed
     * (trust = 0). A successful background profile fetch later overwrites it
     * with trust = 3.
     */
    suspend fun login(username: String, password: String): AuthState {
        val trimmedUser = username.trim()
        if (trimmedUser.isEmpty()) throw EhException.Validation("请输入用户名。")
        if (password.isEmpty()) throw EhException.Validation("请输入密码。")
        clearWebViewCookies()
        // Entry transition: invalidate callbacks from the previous session and
        // clear the old account's name/trust before any credential is sent.
        synchronized(sessionLock) {
            authEpoch.incrementAndGet()
            cookieStore.clear()
            prefs.setDisplayName(null)
            displayNameTrust = DISPLAY_NAME_TRUST_NONE
        }
        // Never let a previous account's recommendations survive a new sign-in
        // attempt, even if this attempt fails.
        clearRecommendationCache()
        clearKnownFavoritedGids()
        refreshAuth()
        try {
            val name = api.signIn(trimmedUser, password)
            // 1.1.2: the login response does not always expose a display name.
            // Fall back to the username the user typed so the account UI still
            // shows a name; a successful background profile fetch below may
            // overwrite it with the forum display name.
            val cleanResponseName = sanitizeDisplayName(name)
            val fallbackName = cleanResponseName.ifEmpty { sanitizeDisplayName(trimmedUser) }
            synchronized(sessionLock) {
                prefs.setDisplayName(fallbackName.takeIf { it.isNotEmpty() })
                // Response name => trusted (2); typed-username fallback => 0 so
                // any later generic capture/profile may improve it.
                displayNameTrust = if (cleanResponseName.isNotEmpty()) {
                    DISPLAY_NAME_TRUST_TRUSTED
                } else {
                    DISPLAY_NAME_TRUST_NONE
                }
            }
            onSignedIn()
            if (name.isNullOrBlank()) {
                refreshProfileInBackground()
            } else {
                appScope.launch { runCatching { api.warmUpGallerySession() } }
            }
            return _auth.value
        } catch (e: Throwable) {
            // Failure transition: bump the epoch again and clear any partial
            // sign-in state so nothing from this attempt (or an earlier session)
            // can be written afterwards.
            synchronized(sessionLock) {
                authEpoch.incrementAndGet()
                cookieStore.clear()
                prefs.setDisplayName(null)
                displayNameTrust = DISPLAY_NAME_TRUST_NONE
            }
            refreshAuth()
            throw e
        }
    }

    /**
     * Imports cookies read from the WebView CookieManager after a successful
     * web sign-in. Headers should cover e-hentai.org and forums.e-hentai.org.
     *
     * [displayName] is an optional name captured from the WebView page (for
     * example the logged-in user link) before or while the cookies became
     * visible. [displayNameTrust] describes that capture: 1 = generic DOM
     * fallback, 2 = trusted capture (coerced to 1..2; default 2).
     *
     * The new session ALWAYS explicitly overwrites the stored name after the
     * cookies are imported and accepted, under [sessionLock]:
     * - a non-empty capture is stored with the (coerced) capture trust;
     * - an empty capture clears any previous account's name (trust 0), so a web
     *   login never keeps showing the old username.
     * [authEpoch] is bumped before that write, invalidating callbacks from the
     * previous session. Then [onSignedIn] runs and
     * [refreshProfileInBackground] may still replace the name with the forum
     * profile name (trust 3). Existing one-argument calls stay compatible.
     */
    suspend fun completeWebLogin(
        cookieHeaders: List<String>,
        displayName: String? = null,
        displayNameTrust: Int = 2,
    ): AuthState {
        clearRecommendationCache()
        clearKnownFavoritedGids()
        val cleanName = sanitizeDisplayName(displayName)
        val captureTrust = displayNameTrust.coerceIn(
            DISPLAY_NAME_TRUST_GENERIC,
            DISPLAY_NAME_TRUST_TRUSTED,
        )
        // Cookie import + success-path epoch bump + the explicit name/trust
        // overwrite happen under one lock: an in-flight profile/name callback
        // from the previous session either lands before (and is overwritten) or
        // observes the new epoch/cookies and is discarded.
        val signedIn = synchronized(sessionLock) {
            cookieStore.importWebViewCookies(*cookieHeaders.toTypedArray())
            cookieStore.promoteAuthCookiesToGalleryDomain()
            if (cookieStore.hasSignedIn()) {
                authEpoch.incrementAndGet()
                if (cleanName.isNotEmpty()) {
                    prefs.setDisplayName(cleanName)
                    this.displayNameTrust = captureTrust
                } else {
                    // No captured name: explicitly clear the old account's name.
                    prefs.setDisplayName(null)
                    this.displayNameTrust = DISPLAY_NAME_TRUST_NONE
                }
                true
            } else {
                false
            }
        }
        if (!signedIn) throw EhAuthException("网页登录尚未完成，请完成登录后再试。")
        onSignedIn()
        refreshProfileInBackground()
        return _auth.value
    }

    /**
     * Remembers a display name captured asynchronously from the WebView/JS
     * bridge that may arrive after [completeWebLogin] has already completed.
     *
     * Under [sessionLock] the write is applied only when ALL of these hold:
     * - [name] sanitizes to a non-empty value (null/blank never clears a name);
     * - the user is currently signed in;
     * - [expectedEpoch] is null or equals [currentSessionEpoch], so a callback
     *   from an older account is ignored;
     * - [trust] (default 1 = generic DOM fallback) is at least the trust of the
     *   stored name, so a generic capture never overwrites a trusted capture (2)
     *   or the forum profile name (3). Pass 2 for a trusted page capture.
     *   Stored trust is clamped to 0..3.
     *
     * When applied, the sanitized name and trust are stored and the auth
     * StateFlow is refreshed inside the lock. Otherwise the call is ignored.
     */
    fun rememberDisplayName(
        name: String?,
        expectedEpoch: Long? = null,
        trust: Int = 1,
    ) {
        val clean = sanitizeDisplayName(name)
        if (clean.isEmpty()) return
        synchronized(sessionLock) {
            if (!cookieStore.hasSignedIn()) return
            if (expectedEpoch != null && expectedEpoch != authEpoch.get()) return
            if (trust < displayNameTrust) return
            prefs.setDisplayName(clean)
            displayNameTrust = trust.coerceIn(
                DISPLAY_NAME_TRUST_NONE,
                DISPLAY_NAME_TRUST_PROFILE,
            )
            refreshAuth()
        }
    }

    suspend fun logout() {
        clearWebViewCookies()
        // Session teardown: clear cookies + name/trust and bump the epoch under
        // one lock so old profile/name callbacks can never write after logout
        // and the next account cannot inherit this account's username.
        synchronized(sessionLock) {
            cookieStore.clear()
            authEpoch.incrementAndGet()
            prefs.setDisplayName(null)
            displayNameTrust = DISPLAY_NAME_TRUST_NONE
        }
        refreshAuth()
        _favoriteCategories.value = emptyList()
        detailCache.clear()
        clearRecommendationCache()
        clearKnownFavoritedGids()
        _favoritesRevision.update { it + 1 }
    }

    /**
     * Fetches the forum profile in the background and stores the display name.
     *
     * Captures the auth epoch when called. When the profile arrives, the name is
     * applied only if the epoch is unchanged, the user is still signed in and
     * the sanitized name is non-empty; it is stored with trust 3 (profile) and
     * overwrites any existing name. Stale results are dropped.
     */
    fun refreshProfileInBackground() {
        val epoch = currentSessionEpoch()
        appScope.launch {
            runCatching { api.warmUpGallerySession() }
            val profile = runCatching { api.fetchProfile() }.getOrNull() ?: return@launch
            val cleanName = sanitizeDisplayName(profile.displayName)
            if (cleanName.isEmpty()) return@launch
            synchronized(sessionLock) {
                if (epoch == authEpoch.get() && cookieStore.hasSignedIn()) {
                    prefs.setDisplayName(cleanName)
                    displayNameTrust = DISPLAY_NAME_TRUST_PROFILE
                    refreshAuth()
                }
            }
        }
    }

    /**
     * Fetches and applies the forum profile name right now.
     *
     * Captures the auth epoch at start; the name is applied (trust 3, overriding
     * any existing name) only if the epoch is still current, the user is still
     * signed in and the sanitized name is non-empty. Returns the applied name
     * only when this session is still current afterwards; fetch failures, empty
     * names, or results invalidated by a logout/account switch return null, so
     * callers (e.g. Settings' retry Snackbar) never report another account's
     * name as this request's success.
     */
    suspend fun refreshProfileNow(): String? {
        val epoch = currentSessionEpoch()
        val profile = runCatching { api.fetchProfile() }.getOrNull() ?: return null
        val cleanName = sanitizeDisplayName(profile.displayName)
        if (cleanName.isEmpty()) return null
        val applied = synchronized(sessionLock) {
            if (epoch != authEpoch.get() || !cookieStore.hasSignedIn()) {
                false
            } else {
                prefs.setDisplayName(cleanName)
                displayNameTrust = DISPLAY_NAME_TRUST_PROFILE
                refreshAuth()
                true
            }
        }
        if (!applied) return null
        // Only report success while the same session is still current: if a
        // logout/account switch raced right after the write, the name may have
        // been cleared or replaced by the new account's name.
        return if (currentSessionEpoch() == epoch) cleanName else null
    }

    private fun onSignedIn() {
        _favoriteCategories.value = emptyList()
        detailCache.clear()
        clearRecommendationCache()
        clearKnownFavoritedGids()
        synchronized(sessionLock) {
            // Every successful sign-in finishes with a fresh epoch so callbacks
            // that captured an epoch before/during sign-in are invalidated.
            authEpoch.incrementAndGet()
            refreshAuth()
        }
        _favoritesRevision.update { it + 1 }
    }

    /** Drops locally known favorites from both memory and persisted prefs. */
    private fun clearKnownFavoritedGids() {
        synchronized(knownFavoritesLock) {
            knownFavoritesEpoch.incrementAndGet()
            _knownFavoritedGids.value = emptySet()
            prefs.setKnownFavoritedGids(emptySet())
        }
    }

    private fun refreshAuth() {
        var signedIn = cookieStore.hasSignedIn()
        if (!signedIn) {
            synchronized(sessionLock) {
                // Re-check under the lock: a sign-in that completed while this
                // stale "signed out" refresh was waiting must not have its name
                // or trust wiped.
                signedIn = cookieStore.hasSignedIn()
                if (!signedIn) {
                    prefs.setDisplayName(null)
                    displayNameTrust = DISPLAY_NAME_TRUST_NONE
                }
            }
        }
        _auth.value = AuthState(
            isLoggedIn = signedIn,
            displayName = if (signedIn) prefs.displayName.value else null,
        )
        syncFeedbackAccount()
    }

    private suspend fun clearWebViewCookies() {
        withContext(Dispatchers.Main.immediate) {
            runCatching {
                CookieManager.getInstance().removeAllCookies(null)
                CookieManager.getInstance().flush()
            }
        }
    }

    // ---------------------------------------------------------------------
    // Preferences / history / diagnostics
    // ---------------------------------------------------------------------

    fun recordReading(entry: ReadingHistoryEntry) {
        prefs.recordReading(entry)
        val detail = detailCache[galleryKey(entry.gid, entry.token)]?.detail
        feedbackStore.recordReadingProgress(
            gid = entry.gid,
            page = entry.page,
            total = entry.totalPages.takeIf { it > 0 } ?: detail?.pages ?: 0,
            tags = detail?.let { RecommendationEngine.normalizedTagNames(it.tags) }.orEmpty(),
            category = detail?.category ?: entry.category,
            rating = detail?.rating,
        )
        publishFeedback()
    }

    fun removeReadingHistory(gid: Long, token: String) = prefs.removeReadingHistory(gid, token)

    fun clearReadingHistory() = prefs.clearReadingHistory()

    fun addSearchHistory(criteria: SearchCriteria) = prefs.addSearchHistory(criteria)

    fun removeSearchHistory(id: String) = prefs.removeSearchHistory(id)

    fun clearSearchHistory() = prefs.clearSearchHistory()

    suspend fun diagnose(): ConnectionDiagnostic = api.diagnose()

    /**
     * True when Android reports a validated internet connection. Reader uses
     * this after loading a detail to decide whether the cached detail may be
     * treated as offline (no upload / no network-dependent actions).
     */
    fun isNetworkOnline(): Boolean = NetworkStatus.isOnline(context)

    private fun updateFavoriteCategories(categories: List<FavoriteCategory>) {
        if (categories.isNotEmpty()) _favoriteCategories.value = categories
    }

    private fun galleryKey(gid: Long, token: String) = "$gid/$token"

    private suspend fun <T> authAware(block: suspend () -> T): T {
        return try {
            block()
        } catch (e: EhException.NotLoggedIn) {
            refreshAuth()
            throw e
        }
    }

    private data class CachedDetail(val detail: GalleryDetail, val fetchedAt: Long)

    companion object {
        private const val DETAIL_CACHE_TTL_MS = 10 * 60 * 1000L
        private const val RECOMMENDATION_CACHE_FILE = "recommendation_cache.json"
        private const val NO_USABLE_TAGS_MESSAGE = "收藏中可用的标签不足，暂时无法生成推荐。"

        /** Display-name trust levels (higher wins): none/typed fallback, generic DOM, trusted capture/login response, forums profile. */
        private const val DISPLAY_NAME_TRUST_NONE = 0
        private const val DISPLAY_NAME_TRUST_GENERIC = 1
        private const val DISPLAY_NAME_TRUST_TRUSTED = 2
        private const val DISPLAY_NAME_TRUST_PROFILE = 3

        /**
         * Temporary favorites-page cookies for recommendation sampling:
         * `sl=dm_0` = compact layout, `fs=f` = favorited-time order. Restored
         * after the sampling walk (see sampleFavorites).
         */
        private val RECOMMENDATION_COOKIES: Map<String, String> = mapOf(
            "sl" to "dm_0",
            "fs" to "f",
        )

        fun defaultFavoriteCategories(): List<FavoriteCategory> =
            (0..9).map { FavoriteCategory(index = it, name = "收藏夹 ${it + 1}", count = 0) }
    }
}
