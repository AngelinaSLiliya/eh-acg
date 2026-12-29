package com.ehgallery.app.ui.search

import com.ehgallery.app.data.model.RecommendationSettings
import com.ehgallery.app.data.recommendation.RecommendationBatch
import com.ehgallery.app.data.recommendation.RecommendationTag
import com.ehgallery.app.data.recommendation.RecommendedGallery
import com.ehgallery.app.data.recommendation.NotInterestedEntry

/**
 * Pure, Compose-free recommendation home logic. Kept separate from the
 * composables so rotation, rating filtering and cache decisions can be covered
 * by plain JVM unit tests.
 */

/** How the root Search tab's default (criteria.isDefault) content is rendered. */
enum class RecommendationMode {
    /** Switch off: short intro card + the ordinary default gallery feed. */
    DISABLED,

    /** Switch on and signed in: the recommendation feed owns the home content. */
    ACTIVE,

    /**
     * Switch on but not signed in, or generation answered NotLoggedIn/NoFavorites:
     * fall back to the ordinary default gallery feed (no login/empty-favorites
     * guidance page).
     */
    FALLBACK,
}

/** The parts of the recommendation configuration that require a new candidate pool. */
data class RecommendationQuery(
    val chineseOnly: Boolean,
    val allowAi: Boolean,
    val includeFavorited: Boolean = false,
) {
    companion object {
        fun of(settings: RecommendationSettings) = RecommendationQuery(
            chineseOnly = settings.chineseOnly,
            allowAi = settings.allowAi,
            includeFavorited = settings.includeFavorited,
        )
    }
}

/**
 * Recommendation-related inputs the home content reacts to. [minRating] is a
 * local-only filter; [query] (chineseOnly/allowAi/includeFavorited) decides
 * whether the cached candidate pool can still be used. The 1.2 sample is fixed
 * at the newest 30 favorites, so there is no sample-size/sampling-mode input.
 */
data class RecommendationInputs(
    val enabled: Boolean,
    val chineseOnly: Boolean,
    val allowAi: Boolean,
    val includeFavorited: Boolean,
    val minRating: Int,
    val loggedIn: Boolean,
) {
    val query: RecommendationQuery
        get() = RecommendationQuery(
            chineseOnly = chineseOnly,
            allowAi = allowAi,
            includeFavorited = includeFavorited,
        )

    companion object {
        fun of(settings: RecommendationSettings, loggedIn: Boolean) = RecommendationInputs(
            enabled = settings.enabled,
            chineseOnly = settings.chineseOnly,
            allowAi = settings.allowAi,
            includeFavorited = settings.includeFavorited,
            minRating = settings.minRating,
            loggedIn = loggedIn,
        )
    }
}

/** UI state of the recommendation home content (only shown while mode == ACTIVE). */
data class RecommendationUiState(
    val mode: RecommendationMode = RecommendationMode.DISABLED,
    /**
     * True only when mode == FALLBACK because recommendations need a signed-in
     * account (master switch on but signed out / session expired). False for the
     * NoFavorites fallback, DISABLED and ACTIVE states. Drives the login prompt
     * card above the default feed on the home page.
     */
    val needsLogin: Boolean = false,
    /**
     * True only when recommendations are enabled and signed in, but there are
     * neither favorites nor local tag preferences (1.2 cold start). The home
     * shows a short prompt to set tag preferences above the default feed.
     */
    val needsPreferences: Boolean = false,
    /** Generating the first candidate pool; no batch to show yet. */
    val loading: Boolean = false,
    /** Generating in the background while an existing batch stays on screen. */
    val refreshing: Boolean = false,
    val batch: RecommendationBatch? = null,
    /** Manual rating filter currently applied locally (0 = off). */
    val minRating: Int = 0,
    /** Offset of the page currently shown, in the alias-free eligible pool. */
    val rotationOffset: Int = 0,
    /** Number of candidates left after exclusions and the rating filter. */
    val eligibleCount: Int = 0,
    /** Candidates left after excluding read/favorited gids (before rating filter). */
    val afterExclusionCount: Int = 0,
    /** Kept for older call sites; equals [eligibleCount] now that tag filtering is gone. */
    val afterRatingCount: Int = 0,
    /** The up-to-30 candidates of the current rotation page. */
    val displayedItems: List<RecommendedGallery> = emptyList(),
    val canRotate: Boolean = false,
    /** Generation failed and there is no usable batch; show error + retry. */
    val errorMessage: String? = null,
    /** A manual/automatic refresh failed but the old batch is still displayed. */
    val cacheNotice: String? = null,
    /** Chinese names for the high-frequency tags, keyed by tag.fullName. */
    val tagTranslations: Map<String, String> = emptyMap(),
    /** The most recent "not interested" entry, kept so it can be undone. */
    val lastNotInterested: NotInterestedEntry? = null,
) {
    /**
     * Generation was cancelled (still active, no batch, not loading and no
     * error). The UI offers a "generate again" action for this idle state.
     */
    val cancelled: Boolean
        get() = mode == RecommendationMode.ACTIVE &&
            batch == null &&
            !loading &&
            errorMessage == null
}

const val RECOMMENDATION_PAGE_SIZE: Int = 30
const val RECOMMENDATION_TOP_TAG_LIMIT: Int = 10
const val RECOMMENDATION_CACHE_TTL_MS: Long = 24L * 60L * 60L * 1000L

/**
 * Minimum interval between two user-triggered network recommendation refreshes
 * (manual refresh / regenerate / retry). A second trigger inside this window asks
 * for confirmation first, because each generation reads favorites pages and
 * searches multiple tags and can trip the site's temporary ban protection.
 */
const val RECOMMENDATION_REFRESH_COOLDOWN_MS: Long = 180_000L

/**
 * One page of the eligible recommendation candidates.
 *
 * [eligibleCount] is counted after the read/favorite exclusion and the local
 * rating filter. [afterExclusionCount] is the count after the exclusion only.
 * The defaults keep manual constructions / older call sites compatible.
 */
data class RecommendationPage(
    val eligibleCount: Int,
    val offset: Int,
    val items: List<RecommendedGallery>,
    val canRotate: Boolean,
    val afterExclusionCount: Int = eligibleCount,
    val afterRatingCount: Int = eligibleCount,
)

/**
 * A cached batch is reusable only when it was generated by the 1.2 algorithm and
 * for the same chineseOnly / allowAi / includeFavorited switches. minRating never
 * participates: it is applied locally without regenerating.
 */
fun isRecommendationCacheCompatible(
    batch: RecommendationBatch?,
    settings: RecommendationSettings,
): Boolean = batch != null &&
    batch.algorithmVersion >= 2 &&
    batch.chineseOnly == settings.chineseOnly &&
    batch.allowAi == settings.allowAi &&
    batch.includeFavorited == settings.includeFavorited

/** True once the batch is at least [ttlMillis] old (fixed 24h automatic refresh). */
fun isRecommendationCacheStale(
    batch: RecommendationBatch,
    nowMillis: Long,
    ttlMillis: Long = RECOMMENDATION_CACHE_TTL_MS,
): Boolean = nowMillis - batch.generatedAt >= ttlMillis

/**
 * Local rating filter. minRating <= 0 disables it entirely (0-star list entries
 * stay visible); once enabled (3 or 4), an approximate 0-star rating is hidden
 * together with everything below the threshold.
 */
fun recommendationRatingEligible(rating: Double, minRating: Int): Boolean =
    minRating <= 0 || rating >= minRating

/**
 * Computes the page shown for the current local filter and rotation offset.
 * Candidates whose gid (or any member of its group) is in [excludedGids] are
 * removed first, then the local rating filter is applied, and only then are
 * counting / paging / offset normalization done. The offset always lands on a
 * page boundary and wraps around the eligible pool; when the eligible pool fits
 * in a single page the offset is 0 and rotation is disabled.
 *
 * 1.2.0 removed the home-page high-frequency tag filter: [eligibleCount] is
 * counted after exclusions and the rating filter only.
 */
fun recommendationPage(
    batch: RecommendationBatch?,
    minRating: Int,
    requestedOffset: Int,
    pageSize: Int = RECOMMENDATION_PAGE_SIZE,
    excludedGids: Set<Long> = emptySet(),
): RecommendationPage {
    val safePageSize = pageSize.coerceAtLeast(1)
    val afterExclusion = batch?.items.orEmpty()
        .filter { item -> !recommendationGroupExcluded(item, excludedGids) }
    val eligible = afterExclusion
        .filter { recommendationRatingEligible(it.gallery.rating, minRating) }
    val pageCount = if (eligible.isEmpty()) 0 else (eligible.size + safePageSize - 1) / safePageSize
    val offset = if (pageCount <= 1) {
        0
    } else {
        ((requestedOffset.coerceAtLeast(0) / safePageSize) % pageCount) * safePageSize
    }
    return RecommendationPage(
        eligibleCount = eligible.size,
        offset = offset,
        items = if (eligible.isEmpty()) emptyList() else eligible.drop(offset).take(safePageSize),
        canRotate = pageCount > 1,
        afterExclusionCount = afterExclusion.size,
        afterRatingCount = eligible.size,
    )
}

/**
 * True when this candidate or any known member of its work group is excluded.
 * Group-level exclusion is what makes "already read / favorited / not
 * interested" hide the whole work rather than one language version.
 */
fun recommendationGroupExcluded(item: RecommendedGallery, excludedGids: Set<Long>): Boolean {
    if (item.gallery.gid in excludedGids) return true
    return item.groupMemberGids.any { it in excludedGids }
}

/** Why the recommendation page is empty, in priority order. */
enum class RecommendationEmptyReason {
    /** The generated pool itself has no candidates. */
    POOL_EMPTY,

    /** All candidates were excluded locally as already read / favorited. */
    ALL_EXCLUDED,

    /** Candidates remain after exclusions, but the rating filter removed all. */
    RATING_FILTERED,
}

/**
 * Picks the true empty-state reason for an empty recommendation page. Priority:
 * empty pool -> every candidate excluded as read/favorited -> rating filter
 * removed the rest. Returns null only for an inconsistent input where all counts
 * are positive — an empty page cannot occur in that state.
 */
fun recommendationEmptyReason(
    totalCount: Int,
    afterExclusionCount: Int,
    afterRatingCount: Int,
): RecommendationEmptyReason? = when {
    totalCount <= 0 -> RecommendationEmptyReason.POOL_EMPTY
    afterExclusionCount <= 0 -> RecommendationEmptyReason.ALL_EXCLUDED
    afterRatingCount <= 0 -> RecommendationEmptyReason.RATING_FILTERED
    else -> null
}

/**
 * Next page offset for "换一批". Pure local rotation: no network, no settings
 * or cache changes. Wraps back to the first page after the last one.
 */
fun nextRecommendationOffset(
    currentOffset: Int,
    eligibleCount: Int,
    pageSize: Int = RECOMMENDATION_PAGE_SIZE,
): Int {
    if (eligibleCount <= 0 || pageSize <= 0) return 0
    val pageCount = (eligibleCount + pageSize - 1) / pageSize
    if (pageCount <= 1) return 0
    val pageIndex = (currentOffset.coerceAtLeast(0) / pageSize) % pageCount
    return ((pageIndex + 1) % pageCount) * pageSize
}

/**
 * Stable identity of one cached batch (including the switches and algorithm
 * version), used for the automatic-refresh attempt mark.
 */
fun recommendationCacheKey(batch: RecommendationBatch): String =
    buildString {
        append(batch.generatedAt)
        append(':').append(batch.chineseOnly)
        append(':').append(batch.allowAi)
        append(':').append(batch.includeFavorited)
        append(':').append(batch.algorithmVersion)
        append(':').append(batch.profileVersion)
    }

/**
 * gids hidden from the recommendation page of [batch].
 *
 * - [batch] == null: nothing is known about the pool, so read + known-favorited
 *   gids are hidden.
 * - `includeFavorited == false` (default): read + known-favorited gids are hidden.
 * - `includeFavorited == true`: favorited galleries are allowed even when read —
 *   a read gid is hidden only if it is neither in the batch's favorite pool nor
 *   currently known as favorited. Read-not-favorited galleries stay hidden, and
 *   known-favorited galleries are never hidden by this rule.
 */
fun recommendationExcludedGids(
    batch: RecommendationBatch?,
    readingGids: Set<Long>,
    knownFavoritedGids: Set<Long>,
): Set<Long> {
    if (batch == null) return readingGids + knownFavoritedGids
    return if (batch.includeFavorited) {
        readingGids - (batch.favoritePoolGids.toSet() + knownFavoritedGids)
    } else {
        readingGids + knownFavoritedGids
    }
}

/**
 * Guard for the automatic 24h refresh, shared by the home-entry path and the
 * resume path: the cache must be stale (>= 24h), no refresh may already be
 * running, and this exact cache identity must not have been attempted yet.
 * The attempt mark is reset on a fresh home entry and on a manual refresh, so
 * a cache is refreshed automatically at most once per home entry and a failing
 * cache is never retried in an automatic loop.
 */
fun shouldStartStaleRecommendationRefresh(
    batch: RecommendationBatch?,
    nowMillis: Long,
    refreshing: Boolean,
    autoRefreshAttemptedKey: String?,
    ttlMillis: Long = RECOMMENDATION_CACHE_TTL_MS,
): Boolean = batch != null &&
    !refreshing &&
    isRecommendationCacheStale(batch, nowMillis, ttlMillis) &&
    autoRefreshAttemptedKey != recommendationCacheKey(batch)

/**
 * Header summary: "基于最近 N 部收藏" (1.2 fixes the sample at the newest 30);
 * then the high-frequency tag count matching what the header displays (the
 * first [RECOMMENDATION_TOP_TAG_LIMIT] tags). With includeFavorited the batch
 * may contain already-favorited galleries, so " · 可含已收藏" is appended.
 */
fun recommendationSummary(batch: RecommendationBatch): String = buildString {
    append("基于最近 ${batch.sampleCount} 部收藏")
    append(" · ${minOf(batch.topTags.size, RECOMMENDATION_TOP_TAG_LIMIT)} 个标签")
    if (batch.includeFavorited) append(" · 可含已收藏")
}

/**
 * Local display name of a high-frequency tag: its Chinese translation when the
 * bundled index knows it, otherwise the English tag name.
 */
fun recommendationTagLabel(tag: RecommendationTag, translations: Map<String, String>): String =
    translations[tag.fullName]?.takeIf { it.isNotBlank() }
        ?: tag.name.ifBlank { tag.fullName }

/** Frequency label such as "11/30" (times the tag appears in the sampled favorites). */
fun recommendationTagCount(tag: RecommendationTag, sampleCount: Int): String =
    if (sampleCount > 0) "${tag.count}/$sampleCount" else tag.count.toString()
