package com.ehgallery.app.data.model

import kotlinx.serialization.Serializable

data class AuthState(
    val isLoggedIn: Boolean = false,
    val displayName: String? = null,
)

@Serializable
enum class ThemeMode(val label: String) {
    SYSTEM("跟随系统"),
    LIGHT("浅色"),
    DARK("深色"),
}

@Serializable
enum class ReaderMode(val label: String) {
    PAGED("横向翻页"),
    VERTICAL("纵向滚动"),
}

@Serializable
enum class ReadingDirection(val label: String) {
    LTR("从左到右"),
    RTL("从右到左"),
}

@Serializable
data class ReaderSettings(
    val mode: ReaderMode = ReaderMode.PAGED,
    val direction: ReadingDirection = ReadingDirection.LTR,
    val keepScreenOn: Boolean = true,
    /**
     * How many following pages to preload (page data + image), 0..30.
     * 0 disables preloading; default 10. Persisted with the other reader settings.
     */
    val preloadCount: Int = DEFAULT_PRELOAD_COUNT,
) {
    companion object {
        const val MIN_PRELOAD_COUNT = 0
        const val MAX_PRELOAD_COUNT = 30
        const val DEFAULT_PRELOAD_COUNT = 10

        fun clampPreloadCount(value: Int): Int =
            value.coerceIn(MIN_PRELOAD_COUNT, MAX_PRELOAD_COUNT)
    }
}

/**
 * Preferences for the recommendation feed (1.1 / 1.1.1).
 *
 * Defaults: off, all languages, AI-generated content allowed, no rating floor.
 * [minRating] is a UI-side filter on candidate ratings (0 = no filter; the
 * recommendations screen offers 3 or 4 stars); AppPreferences clamps it to 0..5.
 * 1.2.0 keeps the four switches (enabled, chineseOnly, allowAi, includeFavorited)
 * and fixes the profile sample at the newest 30 favorites: the old sample-size
 * slider and sampling-mode selector are gone.
 */
@Serializable
data class RecommendationSettings(
    val enabled: Boolean = false,
    val chineseOnly: Boolean = false,
    val allowAi: Boolean = true,
    val minRating: Int = 0,
    val includeFavorited: Boolean = false,
) {
    companion object {
        const val DEFAULT_SAMPLE_SIZE = 30
    }
}

/**
 * Gallery category bits match the bit positions used by the site's category filter.
 * The site's `f_cats` parameter is the complement of the categories the user wants to see.
 */
@Serializable
enum class GalleryCategory(val bit: Int, val label: String, val siteLabel: String) {
    DOUJINSHI(2, "同人志", "Doujinshi"),
    MANGA(4, "漫画", "Manga"),
    ARTIST_CG(8, "画师 CG", "Artist CG"),
    GAME_CG(16, "游戏 CG", "Game CG"),
    WESTERN(512, "欧美", "Western"),
    NON_H(256, "非 H", "Non-H"),
    IMAGE_SET(32, "图集", "Image Set"),
    COSPLAY(64, "Cosplay", "Cosplay"),
    ASIAN_PORN(128, "亚洲", "Asian Porn"),
    MISC(1, "杂项", "Misc");

    companion object {
        const val ALL_BITS: Int = 0x3FF

        private val bySiteLabel = entries.associateBy { normalize(it.siteLabel) }

        fun fromSiteLabel(label: String): GalleryCategory? = bySiteLabel[normalize(label)]

        private fun normalize(value: String): String =
            value.lowercase().filter { it.isLetterOrDigit() }
    }
}

@Serializable
enum class SearchLanguage(val label: String, val value: String) {
    ANY("不限", ""),
    CHINESE("中文", "chinese"),
    JAPANESE("日文", "japanese"),
    ENGLISH("英文", "english"),
    KOREAN("韩文", "korean"),
    OTHER("其他语言", "other"),
}

@Serializable
data class SearchCriteria(
    val keyword: String = "",
    val title: String = "",
    val artist: String = "",
    /**
     * 1.2.1: uploader profile scope (empty = any uploader). Set by the
     * "上传者主页" page opened from a gallery's uploader chip; searches on that
     * page stay scoped to this uploader. Serialized history entries written
     * before this field existed decode with the empty default.
     */
    val uploader: String = "",
    val tags: List<String> = emptyList(),
    val language: SearchLanguage = SearchLanguage.ANY,
    /** Empty means every category. Otherwise only these categories are shown. */
    val categories: Set<GalleryCategory> = emptySet(),
    /** 0 means any rating, otherwise 2..5 stars. */
    val minRating: Int = 0,
    val pagesFrom: Int? = null,
    val pagesTo: Int? = null,
) {
    val hasAnyText: Boolean
        get() = keyword.isNotBlank() || title.isNotBlank() || artist.isNotBlank() ||
            uploader.isNotBlank() || tags.isNotEmpty()

    val isDefault: Boolean
        get() = this == SearchCriteria()

    /** Number of non-keyword filters that are active; used for the filter badge. */
    val activeFilterCount: Int
        get() = listOf(
            title.isNotBlank(),
            artist.isNotBlank(),
            tags.isNotEmpty(),
            language != SearchLanguage.ANY,
            categories.isNotEmpty(),
            minRating > 0,
            pagesFrom != null || pagesTo != null,
        ).count { it }

    fun searchSummary(): String {
        val parts = buildList {
            if (keyword.isNotBlank()) add(keyword.trim())
            if (uploader.isNotBlank()) add("上传者：${uploader.trim()}")
            if (title.isNotBlank()) add("标题：${title.trim()}")
            if (artist.isNotBlank()) add("作者：${artist.trim()}")
            if (tags.isNotEmpty()) add("标签：${tags.joinToString("、")}")
            if (language != SearchLanguage.ANY) add("语言：${language.label}")
            if (categories.isNotEmpty()) add("类型：${categories.joinToString("、") { it.label }}")
            if (minRating > 0) add("评分：${minRating} 星以上")
            if (pagesFrom != null || pagesTo != null) {
                add("页数：${pagesFrom ?: "不限"}–${pagesTo ?: "不限"}")
            }
        }
        return parts.joinToString(" · ").ifBlank { "全部画廊" }
    }
}

@Serializable
data class SearchHistoryEntry(
    val id: String,
    val criteria: SearchCriteria,
    val label: String,
    val createdAt: Long,
)

@Serializable
data class ReadingHistoryEntry(
    val gid: Long,
    val token: String,
    val title: String,
    val thumbUrl: String,
    val category: GalleryCategory? = null,
    /** Zero-based page index. */
    val page: Int,
    val totalPages: Int,
    val updatedAt: Long,
) {
    val progress: Float
        get() = if (totalPages <= 0) 0f else ((page + 1).toFloat() / totalPages).coerceIn(0f, 1f)
}

@Serializable
data class GalleryItem(
    val gid: Long,
    val token: String,
    val title: String,
    val category: GalleryCategory? = null,
    val uploader: String = "",
    val pages: Int = 0,
    val rating: Double = 0.0,
    val thumbUrl: String = "",
    val favoriteCount: Int? = null,
    val favoriteNote: String? = null,
    /**
     * Hidden tag list parsed from a compact list row (1.1). Empty for the
     * classic thumbnail fallback (no tags in that markup) and for older
     * cached/serialized items that predate this field.
     */
    val tags: List<GalleryTag> = emptyList(),
) {
    val galleryKey: String get() = "$gid/$token"
}

@Serializable
data class GalleryTag(
    val namespace: String,
    val name: String,
) {
    val fullName: String get() = if (namespace.isBlank()) name else "$namespace:$name"
}

/**
 * A translated E-Hentai tag used by the search box's Chinese tag suggestions
 * (EhTagTranslation). [translation] is the Chinese name; [fullName] is the
 * `namespace:name` form accepted by [SearchCriteria.tags].
 */
data class TagSuggestion(
    val namespace: String,
    val name: String,
    val translation: String,
    val namespaceLabel: String = "",
) {
    val fullName: String get() = "$namespace:$name"
}

@Serializable
data class FavoriteState(
    val favorited: Boolean = false,
    val category: Int? = null,
    val note: String = "",
)

@Serializable
data class GalleryPageRef(
    val index: Int,
    val token: String,
    /**
     * 1.2.2: preview thumbnail URL parsed from the gallery detail page's
     * `#gdt` block (inline background url or img src). Empty when the page
     * HTML did not expose one (older cached details, offline entries).
     */
    val thumbUrl: String = "",
    /**
     * 1.2.2: preview thumbnails may be slices of a sprite sheet (the detail
     * page's `#gdt` uses `background:url(...) -Xpx Ypx`). These CSS-pixel
     * values describe the slice; 0 means a standalone image / unknown.
     */
    val thumbWidth: Int = 0,
    val thumbHeight: Int = 0,
    val thumbOffsetX: Int = 0,
    val thumbOffsetY: Int = 0,
)

@Serializable
data class GalleryDetail(
    val gid: Long,
    val token: String,
    val title: String,
    val titleJpn: String = "",
    val category: GalleryCategory? = null,
    val uploader: String = "",
    val posted: String = "",
    val language: String = "",
    val fileSize: String = "",
    val pages: Int = 0,
    val rating: Double = 0.0,
    val ratingCount: Int? = null,
    val favoriteCount: Int? = null,
    val thumbUrl: String = "",
    val tags: List<GalleryTag> = emptyList(),
    val description: String? = null,
    val previewPages: List<GalleryPageRef> = emptyList(),
    val favorite: FavoriteState? = null,
    val favoriteName: String? = null,
) {
    val galleryKey: String get() = "$gid/$token"
}

@Serializable
data class GalleryPage(
    val index: Int,
    val imageUrl: String,
    val originalUrl: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    val pageCount: Int? = null,
)

@Serializable
data class SearchPage(
    val items: List<GalleryItem> = emptyList(),
    val nextUrl: String? = null,
    val totalCount: Int? = null,
    val notice: String? = null,
)

@Serializable
data class FavoriteCategory(
    val index: Int,
    val name: String,
    val count: Int = 0,
)

@Serializable
data class FavoritesPage(
    val categories: List<FavoriteCategory> = emptyList(),
    val items: List<GalleryItem> = emptyList(),
    val nextUrl: String? = null,
    val totalCount: Int? = null,
    val notice: String? = null,
)

data class UserProfile(
    val displayName: String,
    val avatarUrl: String? = null,
)

data class FavoriteEditor(
    val state: FavoriteState = FavoriteState(),
    val categories: List<FavoriteCategory> = emptyList(),
)

/**
 * Why a diagnostic step failed. The settings screen turns this into an
 * explanation plus concrete fixes, so "unreachable" is no longer a catch-all
 * for network failures, Cloudflare challenges, throttling and parse problems.
 */
enum class DiagnosticIssue {
    /** The host name could not be resolved (VPN DNS / Private DNS). */
    DNS,

    /** Connect or read timed out (slow node, tunnel still settling). */
    TIMEOUT,

    /** Could not open a connection at all (app traffic not routed / node down). */
    CONNECT,

    /** TLS handshake or certificate check failed (clock / intercepting VPN). */
    TLS,

    /** Connection reset or other transport error mid-request. */
    NETWORK,

    /** Cloudflare returned a human-verification challenge. */
    CLOUDFLARE,

    /** The site redirected to its login page instead of returning content. */
    LOGIN_REQUIRED,

    /** The site or Cloudflare rejected the request with HTTP 401/403. */
    HTTP_403,

    /** The site answered HTTP 429 (too many requests). */
    HTTP_429,

    /** The site answered HTTP 5xx. */
    HTTP_5XX,

    /** Any other unexpected HTTP status (e.g. 404). */
    HTTP_OTHER,

    /** HTTP 200 but a "too fast / temporarily banned" interstitial instead of content. */
    RATE_LIMITED_PAGE,

    /** A page was returned but it is not the expected gallery list / image. */
    PARSE_ERROR,

    /** A 2xx response whose content type is not an image (cover probe only). */
    NOT_IMAGE,

    /** The site returned its own error message. */
    SITE_MESSAGE,

    /** Not classified. */
    UNKNOWN,
}

/** Plain-language explanation of a [DiagnosticIssue] and how to fix it. */
data class DiagnosticAdvice(
    val meaning: String,
    val solutions: List<String>,
)

data class ConnectionDiagnostic(
    val siteReachable: Boolean,
    val siteDetail: String,
    /** Set when [siteReachable] is false; drives the meaning/fix card. */
    val siteIssue: DiagnosticIssue? = null,
    val coverUrl: String? = null,
    val coverReachable: Boolean = false,
    val coverDetail: String = "",
    /** Set when the cover probe ran and failed; drives the meaning/fix card. */
    val coverIssue: DiagnosticIssue? = null,
    /** True when the site request failed once and was retried automatically. */
    val siteRetried: Boolean = false,
)
