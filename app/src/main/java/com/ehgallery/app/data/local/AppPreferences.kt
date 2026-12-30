package com.ehgallery.app.data.local

import android.content.Context
import android.content.SharedPreferences
import com.ehgallery.app.data.model.ReadingHistoryEntry
import com.ehgallery.app.data.model.ReaderSettings
import com.ehgallery.app.data.model.RecommendationSettings
import com.ehgallery.app.data.model.SearchCriteria
import com.ehgallery.app.data.model.SearchHistoryEntry
import com.ehgallery.app.data.model.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

/**
 * Small, synchronous preference store. Cookies are NOT stored here in clear text;
 * they go through [AndroidCookieCipher] via [setCookiePayload].
 */
class AppPreferences(context: Context) {
    private val appContext = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val _themeMode = MutableStateFlow(readThemeMode())
    val themeMode: StateFlow<ThemeMode> = _themeMode.asStateFlow()

    private val _dynamicColor = MutableStateFlow(prefs.getBoolean(KEY_DYNAMIC_COLOR, false))

    /**
     * 1.2.2: Material You (Monet) dynamic color from the system wallpaper.
     * Manually opt-in, default false (off); only effective on Android 12+.
     */
    val dynamicColor: StateFlow<Boolean> = _dynamicColor.asStateFlow()

    private val _readerSettings = MutableStateFlow(readReaderSettings())
    val readerSettings: StateFlow<ReaderSettings> = _readerSettings.asStateFlow()

    private val _readerModePrompted = MutableStateFlow(prefs.getBoolean(KEY_READER_MODE_PROMPTED, false))

    /** 1.2.2: whether the first-run "choose reading mode" prompt was already shown. */
    val readerModePrompted: StateFlow<Boolean> = _readerModePrompted.asStateFlow()

    private val _detailCopyHintShown = MutableStateFlow(prefs.getBoolean(KEY_DETAIL_COPY_HINT_SHOWN, false))

    /** 1.2.2: whether the one-time "copy title" hint on the detail top bar was shown. */
    val detailCopyHintShown: StateFlow<Boolean> = _detailCopyHintShown.asStateFlow()

    private val _searchHistory = MutableStateFlow(readSearchHistory())
    val searchHistory: StateFlow<List<SearchHistoryEntry>> = _searchHistory.asStateFlow()

    private val _readingHistory = MutableStateFlow(readReadingHistory())
    val readingHistory: StateFlow<List<ReadingHistoryEntry>> = _readingHistory.asStateFlow()

    private val _recommendSettings = MutableStateFlow(readRecommendSettings())

    /**
     * Recommendation feed preferences (1.1 / 1.1.1). Defaults: disabled, all
     * languages, AI-generated content allowed, no rating floor, favorited
     * galleries not included, 30 samples, recent sampling. Persisted under the
     * independent keys `recommend_enabled`, `recommend_chinese_only`,
     * `recommend_allow_ai`, `recommend_min_rating`,
     * `recommend_include_favorited`, `recommend_sample_size` and
     * `recommend_sampling_mode` (`recent`/`random`).
     */
    val recommendSettings: StateFlow<RecommendationSettings> = _recommendSettings.asStateFlow()

    private val _recommendIntroDismissed =
        MutableStateFlow(prefs.getBoolean(KEY_RECOMMEND_INTRO_DISMISSED, false))

    /**
     * Whether the user closed the recommendation intro card on the home page
     * while recommendations are turned off (key `recommend_intro_dismissed`,
     * default false). Deliberately kept separate from [recommendSettings] so
     * dismissing the card never affects recommendation cache/query comparisons.
     */
    val recommendIntroDismissed: StateFlow<Boolean> = _recommendIntroDismissed.asStateFlow()

    private val _searchChineseOnlyByDefault =
        MutableStateFlow(prefs.getBoolean(KEY_SEARCH_CHINESE_ONLY_DEFAULT, false))

    /**
     * 1.2.1: "搜索时默认加上中文筛选" (key `search_chinese_only_default`, default
     * false). Applied at query time when the search criteria have no explicit
     * language (SearchLanguage.ANY); recommendation seed searches are not
     * affected (they keep their own "仅推荐中文" switch).
     */
    val searchChineseOnlyByDefault: StateFlow<Boolean> = _searchChineseOnlyByDefault.asStateFlow()

    private val _recommendRefreshPromptEnabled =
        MutableStateFlow(prefs.getBoolean(KEY_RECOMMEND_REFRESH_PROMPT_ENABLED, true))

    /**
     * 1.3.0: "刷新提醒" (key `recommend_refresh_prompt_enabled`, default true).
     * When enabled, a second recommendation refresh within 3 minutes shows a
     * confirmation prompt; the prompt's "以后不再提示" checkbox and the switch in
     * 设置 → 推荐 both write this flag. When disabled, refreshes are immediate.
     */
    val recommendRefreshPromptEnabled: StateFlow<Boolean> =
        _recommendRefreshPromptEnabled.asStateFlow()

    private val _displayName = MutableStateFlow(prefs.getString(KEY_DISPLAY_NAME, null))
    val displayName: StateFlow<String?> = _displayName.asStateFlow()

    private val _lastSeenAnnouncementVersion =
        MutableStateFlow(prefs.getString(KEY_ANNOUNCEMENT_VERSION, null))

    /**
     * Version name (e.g. "1.0.7") for which the in-app "what's new" announcement
     * has already been acknowledged. Null means no announcement has been shown
     * yet; the dialog is shown once per installed version.
     */
    val lastSeenAnnouncementVersion: StateFlow<String?> = _lastSeenAnnouncementVersion.asStateFlow()

    fun setLastSeenAnnouncementVersion(version: String) {
        prefs.edit().putString(KEY_ANNOUNCEMENT_VERSION, version).apply()
        _lastSeenAnnouncementVersion.value = version
    }

    fun setThemeMode(mode: ThemeMode) {
        prefs.edit().putString(KEY_THEME_MODE, mode.name).apply()
        _themeMode.value = mode
    }

    fun setDynamicColor(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_DYNAMIC_COLOR, enabled).apply()
        _dynamicColor.value = enabled
    }

    fun setReaderModePrompted(prompted: Boolean) {
        prefs.edit().putBoolean(KEY_READER_MODE_PROMPTED, prompted).apply()
        _readerModePrompted.value = prompted
    }

    fun setDetailCopyHintShown(shown: Boolean) {
        prefs.edit().putBoolean(KEY_DETAIL_COPY_HINT_SHOWN, shown).apply()
        _detailCopyHintShown.value = shown
    }

    fun setReaderSettings(settings: ReaderSettings) {
        val normalized = settings.copy(
            preloadCount = ReaderSettings.clampPreloadCount(settings.preloadCount),
        )
        prefs.edit().putString(KEY_READER_SETTINGS, json.encodeToString(normalized)).apply()
        _readerSettings.value = normalized
    }

    fun setRecommendEnabled(enabled: Boolean) {
        _recommendSettings.update { it.copy(enabled = enabled) }
        prefs.edit().putBoolean(KEY_RECOMMEND_ENABLED, enabled).apply()
    }

    fun setRecommendChineseOnly(chineseOnly: Boolean) {
        _recommendSettings.update { it.copy(chineseOnly = chineseOnly) }
        prefs.edit().putBoolean(KEY_RECOMMEND_CHINESE_ONLY, chineseOnly).apply()
    }

    fun setRecommendAllowAi(allowAi: Boolean) {
        _recommendSettings.update { it.copy(allowAi = allowAi) }
        prefs.edit().putBoolean(KEY_RECOMMEND_ALLOW_AI, allowAi).apply()
    }

    /** [minRating] is clamped to 0..5; the recommendations UI uses 0/3/4. */
    fun setRecommendMinRating(minRating: Int) {
        val clamped = minRating.coerceIn(MIN_RECOMMEND_MIN_RATING, MAX_RECOMMEND_MIN_RATING)
        _recommendSettings.update { it.copy(minRating = clamped) }
        prefs.edit().putInt(KEY_RECOMMEND_MIN_RATING, clamped).apply()
    }

    fun setRecommendIncludeFavorited(includeFavorited: Boolean) {
        _recommendSettings.update { it.copy(includeFavorited = includeFavorited) }
        prefs.edit().putBoolean(KEY_RECOMMEND_INCLUDE_FAVORITED, includeFavorited).apply()
    }

    fun setRecommendIntroDismissed(dismissed: Boolean) {
        _recommendIntroDismissed.value = dismissed
        prefs.edit().putBoolean(KEY_RECOMMEND_INTRO_DISMISSED, dismissed).apply()
    }

    fun setSearchChineseOnlyByDefault(enabled: Boolean) {
        _searchChineseOnlyByDefault.value = enabled
        prefs.edit().putBoolean(KEY_SEARCH_CHINESE_ONLY_DEFAULT, enabled).apply()
    }

    fun setRecommendRefreshPromptEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_RECOMMEND_REFRESH_PROMPT_ENABLED, enabled).apply()
        _recommendRefreshPromptEnabled.value = enabled
    }

    /**
     * Locally remembered favorite gids (favorited in this or a previous
     * session), stored as a JSON array under `known_favorited_gids`. Missing,
     * wrong-typed or corrupt values decode as an empty set. Used by the
     * recommendation feed to keep excluding (or, with includeFavorited,
     * allowing) known favorites across restarts.
     */
    fun knownFavoritedGids(): Set<Long> {
        val raw = runCatching { prefs.getString(KEY_KNOWN_FAVORITED_GIDS, null) }.getOrNull()
            ?: return emptySet()
        return runCatching {
            json.decodeFromString<List<Long>>(raw).toSet()
        }.getOrDefault(emptySet())
    }

    /**
     * Persists [gids] (sorted for stable storage). An empty set removes the
     * key so a fresh install and a cleared state look identical.
     */
    fun setKnownFavoritedGids(gids: Set<Long>) {
        if (gids.isEmpty()) {
            prefs.edit().remove(KEY_KNOWN_FAVORITED_GIDS).apply()
            return
        }
        val encoded = runCatching {
            json.encodeToString<List<Long>>(gids.sorted())
        }.getOrNull() ?: return
        prefs.edit().putString(KEY_KNOWN_FAVORITED_GIDS, encoded).apply()
    }

    fun setDisplayName(name: String?) {
        prefs.edit().apply {
            if (name.isNullOrBlank()) remove(KEY_DISPLAY_NAME) else putString(KEY_DISPLAY_NAME, name)
        }.apply()
        _displayName.value = name
    }

    fun setCookiePayload(payload: String) {
        prefs.edit().putString(KEY_COOKIE_PAYLOAD, payload).apply()
    }

    fun getCookiePayload(): String? = prefs.getString(KEY_COOKIE_PAYLOAD, null)

    fun addSearchHistory(criteria: SearchCriteria) {
        val label = criteria.searchSummary()
        synchronized(this) {
            val current = _searchHistory.value
            val filtered = current.filterNot { it.criteria == criteria }
            val entry = SearchHistoryEntry(
                id = UUID.randomUUID().toString(),
                criteria = criteria,
                label = label,
                createdAt = System.currentTimeMillis(),
            )
            val updated = (listOf(entry) + filtered).take(MAX_SEARCH_HISTORY)
            prefs.edit().putString(KEY_SEARCH_HISTORY, json.encodeToString(updated)).apply()
            _searchHistory.value = updated
        }
    }

    fun removeSearchHistory(id: String) {
        synchronized(this) {
            val updated = _searchHistory.value.filterNot { it.id == id }
            prefs.edit().putString(KEY_SEARCH_HISTORY, json.encodeToString(updated)).apply()
            _searchHistory.value = updated
        }
    }

    fun clearSearchHistory() {
        synchronized(this) {
            prefs.edit().remove(KEY_SEARCH_HISTORY).apply()
            _searchHistory.value = emptyList()
        }
    }

    fun recordReading(entry: ReadingHistoryEntry) {
        synchronized(this) {
            val updated = (listOf(entry) + _readingHistory.value.filterNot { it.gid == entry.gid && it.token == entry.token })
                .take(MAX_READING_HISTORY)
            prefs.edit().putString(KEY_READING_HISTORY, json.encodeToString(updated)).apply()
            _readingHistory.value = updated
        }
    }

    fun removeReadingHistory(gid: Long, token: String) {
        synchronized(this) {
            val updated = _readingHistory.value.filterNot { it.gid == gid && it.token == token }
            prefs.edit().putString(KEY_READING_HISTORY, json.encodeToString(updated)).apply()
            _readingHistory.value = updated
        }
    }

    fun clearReadingHistory() {
        synchronized(this) {
            prefs.edit().remove(KEY_READING_HISTORY).apply()
            _readingHistory.value = emptyList()
        }
    }

    private fun readThemeMode(): ThemeMode =
        prefs.getString(KEY_THEME_MODE, null)
            ?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
            ?: ThemeMode.SYSTEM

    private fun readReaderSettings(): ReaderSettings {
        val stored = prefs.getString(KEY_READER_SETTINGS, null)
            ?.let { runCatching { json.decodeFromString<ReaderSettings>(it) }.getOrNull() }
            ?: ReaderSettings()
        // Older installs stored only mode/direction/keepScreenOn; the missing
        // preloadCount uses the default (10). Always clamp to 0..30.
        return stored.copy(preloadCount = ReaderSettings.clampPreloadCount(stored.preloadCount))
    }

    private fun readRecommendSettings(): RecommendationSettings {
        val defaults = RecommendationSettings()
        return RecommendationSettings(
            enabled = prefs.getBoolean(KEY_RECOMMEND_ENABLED, defaults.enabled),
            chineseOnly = prefs.getBoolean(KEY_RECOMMEND_CHINESE_ONLY, defaults.chineseOnly),
            allowAi = prefs.getBoolean(KEY_RECOMMEND_ALLOW_AI, defaults.allowAi),
            minRating = prefs.getInt(KEY_RECOMMEND_MIN_RATING, defaults.minRating)
                .coerceIn(MIN_RECOMMEND_MIN_RATING, MAX_RECOMMEND_MIN_RATING),
            includeFavorited = prefs.getBoolean(
                KEY_RECOMMEND_INCLUDE_FAVORITED,
                defaults.includeFavorited,
            ),
        )
    }

    private fun readSearchHistory(): List<SearchHistoryEntry> =
        prefs.getString(KEY_SEARCH_HISTORY, null)
            ?.let { runCatching { json.decodeFromString<List<SearchHistoryEntry>>(it) }.getOrNull() }
            ?: emptyList()

    private fun readReadingHistory(): List<ReadingHistoryEntry> =
        prefs.getString(KEY_READING_HISTORY, null)
            ?.let { runCatching { json.decodeFromString<List<ReadingHistoryEntry>>(it) }.getOrNull() }
            ?: emptyList()

    private companion object {
        const val PREFS_NAME = "eh_gallery_prefs"
        const val KEY_THEME_MODE = "theme_mode"
        const val KEY_DYNAMIC_COLOR = "dynamic_color"
        const val KEY_READER_SETTINGS = "reader_settings"
        const val KEY_READER_MODE_PROMPTED = "reader_mode_prompted"
        const val KEY_DETAIL_COPY_HINT_SHOWN = "detail_copy_hint_shown"
        const val KEY_SEARCH_HISTORY = "search_history"
        const val KEY_READING_HISTORY = "reading_history"
        const val KEY_DISPLAY_NAME = "display_name"
        const val KEY_ANNOUNCEMENT_VERSION = "announcement_version"
        const val KEY_COOKIE_PAYLOAD = "cookie_payload_v1"
        const val KEY_RECOMMEND_ENABLED = "recommend_enabled"
        const val KEY_RECOMMEND_CHINESE_ONLY = "recommend_chinese_only"
        const val KEY_RECOMMEND_ALLOW_AI = "recommend_allow_ai"
        const val KEY_RECOMMEND_MIN_RATING = "recommend_min_rating"
        const val KEY_RECOMMEND_INCLUDE_FAVORITED = "recommend_include_favorited"
        const val KEY_RECOMMEND_SAMPLE_SIZE = "recommend_sample_size"
        const val KEY_RECOMMEND_SAMPLING_MODE = "recommend_sampling_mode"
        const val KEY_RECOMMEND_INTRO_DISMISSED = "recommend_intro_dismissed"
        const val KEY_RECOMMEND_REFRESH_PROMPT_ENABLED = "recommend_refresh_prompt_enabled"
        const val KEY_KNOWN_FAVORITED_GIDS = "known_favorited_gids"
        const val KEY_SEARCH_CHINESE_ONLY_DEFAULT = "search_chinese_only_default"
        const val MIN_RECOMMEND_MIN_RATING = 0
        const val MAX_RECOMMEND_MIN_RATING = 5
        const val MAX_SEARCH_HISTORY = 30
        const val MAX_READING_HISTORY = 100
    }
}
