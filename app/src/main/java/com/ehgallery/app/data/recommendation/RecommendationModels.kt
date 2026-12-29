package com.ehgallery.app.data.recommendation

import com.ehgallery.app.data.model.GalleryCategory
import com.ehgallery.app.data.model.GalleryItem
import kotlinx.serialization.Serializable

/**
 * One tag of the computed taste profile.
 *
 * [fullName] is the normalized `namespace:name` string used as the key for
 * seeds, matched tags and translations. [weight] is the profile weight
 * (positive feedback weight x local TF-IDF x static namespace/generic prior,
 * minus tag-preference and "not interested" suppression). [count] is the number
 * of positive feedback items (favorites, reads, ...) that carried the tag; tags
 * that only come from a local tag preference have count 0.
 */
@Serializable
data class RecommendationTag(
    val namespace: String,
    val name: String,
    val count: Int,
    val weight: Double,
) {
    val fullName: String get() = "$namespace:$name"
}

/**
 * A candidate gallery together with why it was recommended.
 *
 * [matchedTags] is the explainability payload: the tags that **actually
 * contributed** to this gallery's score (profile overlap and hub feature),
 * strongest contribution first, capped at
 * [RecommendationEngine.MATCHED_TAGS_LIMIT]. It is not the full tag list and
 * never contains tags that only appear on the gallery without contributing.
 *
 * The group fields are additive (defaults keep 1.1.x caches decodable):
 * - [groupKey] is the stable key of the deduplicated group, or `""` for legacy
 *   items. New batches always set it (`"g:<id>"` or `"gid:<gid>"`).
 * - [groupMemberGids] lists every known member gid of the group (sorted,
 *   includes the representative and any known non-candidate members).
 * - [groupCount] is `groupMemberGids.size`; 0 for legacy items.
 * - [primaryReason] is a short Chinese label for the dominant signal
 *   ("收藏相似" / "标签偏好" / "枢纽标签" / "高评分" / "探索推荐").
 * - [hubTags] is the subset of [matchedTags] that are hub tags.
 */
@Serializable
data class RecommendedGallery(
    val gallery: GalleryItem,
    /** Blended score in roughly 0..0.9; higher is a closer / better match. */
    val score: Double,
    /** Contributing tag fullNames (`"ns:name"`), strongest contribution first. */
    val matchedTags: List<String>,
    /** Seed tag fullNames whose search surfaced this gallery. */
    val seedTags: List<String> = emptyList(),
    /** Stable group key; empty for legacy 1.1.x caches. */
    val groupKey: String = "",
    /** Every known member gid of this group (sorted, includes the representative). */
    val groupMemberGids: List<Long> = emptyList(),
    /** Number of known members in the group; 0 for legacy caches. */
    val groupCount: Int = 0,
    /** Short Chinese label for the dominant reason behind this recommendation. */
    val primaryReason: String = "",
    /** Hub tags on this gallery that actually contributed (subset of matchedTags). */
    val hubTags: List<String> = emptyList(),
)

/**
 * One generated recommendation batch.
 *
 * [items] is the complete ranked **group** pool (up to
 * [RecommendationEngine.MAX_ITEMS] groups): one representative per deduplicated
 * group, ordered by score. The UI rotates 30 groups per page with
 * [RecommendationRotation] (by group, never by raw candidate) and applies the
 * manual rating filter from `gallery.rating` itself. The raw candidate pool is
 * not stored; [items] is what "换一批" and "不感兴趣" operate on.
 *
 * Versioning fields (all with legacy defaults so old 1.1.x JSON still decodes;
 * unknown old fields such as `sampleSize`/`samplingMode` are ignored):
 * - [algorithmVersion]: 1 = legacy 1.1.x cache, 2 = 1.2 TF-IDF/hub/group engine.
 * - [groupingVersion]: 0 = legacy ungrouped cache, 1 = group-aware 1.2 batch.
 * - [profileVersion]: FeedbackStore profile version at generation time; the UI
 *   compares it with the live store to know the profile moved on.
 * - [groupCount]: number of distinct groups in [items].
 * - [excludedGroupCount]: number of distinct candidate groups removed by the
 *   exclusion filters (read / favorite / not-interested / extra / all members
 *   filtered out by language or AI or hidden-tag preferences).
 * - [hubTags]: hub tags selected for this run (searched by the repository
 *   and/or used as a local feature).
 */
@Serializable
data class RecommendationBatch(
    val generatedAt: Long,
    val sampleCount: Int,
    /** Most important profile tags (up to [RecommendationEngine.TOP_TAGS_LIMIT]). */
    val topTags: List<RecommendationTag>,
    /** The seed tag fullNames used for the candidate searches (<= 5). */
    val seedTags: List<String>,
    val items: List<RecommendedGallery>,
    val chineseOnly: Boolean,
    val allowAi: Boolean,
    /** Whether already-favorited galleries were allowed in the candidate pool. */
    val includeFavorited: Boolean = false,
    /**
     * All favorite gids that formed the sampling pool (sorted), used by the UI
     * for live exclusion unless [includeFavorited] is true. Older caches have no
     * pool information and default to an empty list.
     */
    val favoritePoolGids: List<Long> = emptyList(),
    /** 1 = legacy 1.1.x cache; 2 = 1.2 recommendation engine. */
    val algorithmVersion: Int = LEGACY_ALGORITHM_VERSION,
    /** 0 = legacy ungrouped cache; 1 = group-aware 1.2 batch. */
    val groupingVersion: Int = LEGACY_GROUPING_VERSION,
    /** FeedbackStore profile version at generation time (0 when unknown). */
    val profileVersion: Long = 0L,
    /** Number of distinct groups represented in [items]. */
    val groupCount: Int = 0,
    /** Number of distinct candidate groups removed by the exclusion filters. */
    val excludedGroupCount: Int = 0,
    /** Hub tags selected for this run (<= 2, non-generic). */
    val hubTags: List<String> = emptyList(),
) {
    companion object {
        const val LEGACY_ALGORITHM_VERSION = 1
        const val LEGACY_GROUPING_VERSION = 0
    }
}

/**
 * Outcome of [com.ehgallery.app.data.EhRepository.generateRecommendations].
 *
 * [NoFavorites] is kept for the old "no favorites" UI path; [NoProfile] is the
 * 1.2 cold-start case where there are neither favorites nor local tag
 * preferences (nothing to build a profile from). The repository decides which
 * one to return.
 */
sealed interface RecommendationResult {
    data class Success(val batch: RecommendationBatch) : RecommendationResult
    data object NotLoggedIn : RecommendationResult
    data object NoFavorites : RecommendationResult
    data object NoProfile : RecommendationResult
    data class Failure(val message: String) : RecommendationResult
}

// ---------------------------------------------------------------------------
// Local tag preferences (cold start + optional My Tags import)
// ---------------------------------------------------------------------------

/** Tri-state local tag preference: like, neutral (removed) or hide. */
@Serializable
enum class TagPreferenceState {
    LIKE,
    NORMAL,
    HIDE,
}

/** Where a preference came from: set locally or imported read-only from My Tags. */
@Serializable
enum class TagPreferenceSource {
    LOCAL,
    MY_TAGS,
}

/**
 * A single local tag preference.
 *
 * [weight] is the signed effective weight used by scoring: positive for
 * [TagPreferenceState.LIKE] (default +2.0), negative for
 * [TagPreferenceState.HIDE] (default -2.0), clamped to [-3.0, 3.0]. A HIDE
 * preference removes candidates carrying the tag and pushes the tag down in the
 * profile; a LIKE preference adds the tag to the profile (cold start uses only
 * these). [source] distinguishes locally chosen tags from a read-only My Tags
 * import so a re-import can replace the previous import without touching
 * locally chosen tags.
 */
@Serializable
data class TagPreference(
    val fullName: String,
    val state: TagPreferenceState = TagPreferenceState.NORMAL,
    val weight: Double = 0.0,
    val source: TagPreferenceSource = TagPreferenceSource.LOCAL,
    val updatedAt: Long = 0L,
) {
    val namespace: String get() = fullName.substringBefore(':', "")
    val name: String get() = fullName.substringAfter(':', fullName)
}

/** Outcome of a My Tags fetch/parse (read-only import; never writes to the site). */
sealed interface MyTagsImportResult {
    /**
     * [preferences] are ready to hand to [FeedbackStore.importMyTags].
     * [watchedCount] counts LIKE entries, [hiddenCount] HIDE entries and
     * [weightedCount] entries that carried an explicit non-zero weight.
     */
    data class Success(
        val preferences: List<TagPreference>,
        val watchedCount: Int = 0,
        val hiddenCount: Int = 0,
        val weightedCount: Int = 0,
    ) : MyTagsImportResult

    /** The request ended on a login page (not logged in / cookies expired). */
    data object NotLoggedIn : MyTagsImportResult

    /** Network error, non-2xx response, Cloudflare challenge or unknown DOM. */
    data class Failure(val message: String) : MyTagsImportResult
}

// ---------------------------------------------------------------------------
// Local feedback snapshot (FeedbackStore persistence model)
// ---------------------------------------------------------------------------

/**
 * Aggregated local feedback for one gallery. Only the gid, normalized tag
 * snapshot, category/rating and timestamps are stored — never titles, notes,
 * cookies or other account secrets.
 */
@Serializable
data class GalleryFeedback(
    val gid: Long,
    /** Last detail-page open. */
    val viewedAt: Long? = null,
    /** Number of distinct days the detail page was opened (capped, saturated). */
    val viewDays: Int = 0,
    /** Last time the gallery became a favorite; null when not favorited. */
    val favoritedAt: Long? = null,
    /** Current favorite state (local knowledge). */
    val favorite: Boolean = false,
    /** Total favorite/unfavorite events seen. */
    val favoriteEvents: Int = 0,
    val lastReadAt: Long? = null,
    val lastReadPage: Int = 0,
    val lastReadTotal: Int = 0,
    /** Highest reading progress seen, 0.0..1.0. */
    val maxProgress: Double = 0.0,
    /** First time the last page was reached. */
    val completedAt: Long? = null,
    /** Normalized `ns:name` snapshot used to map behavior onto tag space. */
    val tags: List<String> = emptyList(),
    val category: GalleryCategory? = null,
    /** Site rating snapshot (quality prior only; never a user rating). */
    val rating: Double? = null,
) {
    val lastActivityAt: Long
        get() = maxOf(
            viewedAt ?: 0L,
            favoritedAt ?: 0L,
            lastReadAt ?: 0L,
            completedAt ?: 0L,
        )
}

/**
 * One "not interested" dismissal. The whole [memberGids] group is hidden from
 * the current pool and from later generations; the non-generic [tags] of the
 * dismissed gallery get a negative weight for the remaining candidates.
 */
@Serializable
data class NotInterestedEntry(
    val gid: Long,
    /** Group key at dismissal time; empty when the group was unknown. */
    val groupKey: String = "",
    /** Every known group member gid at dismissal time (includes [gid], sorted). */
    val memberGids: List<Long> = emptyList(),
    /** Normalized non-generic tags used for down-weighting. */
    val tags: List<String> = emptyList(),
    val createdAt: Long = 0L,
) {
    /** Group key used for matching; falls back to a gid-only key. */
    val effectiveGroupKey: String get() = groupKey.ifBlank { "gid:$gid" }

    /** All gids hidden by this entry. */
    val allGids: Set<Long> get() = (memberGids + gid).toSet()
}

/**
 * Complete local feedback state for one account. Persisted atomically as plain
 * JSON at `filesDir/feedback.json`; [accountKey] is stored inside the file so a
 * snapshot written for another account can never be applied (see
 * [FeedbackStore.activateAccount]).
 */
@Serializable
data class FeedbackSnapshot(
    val schemaVersion: Int = SCHEMA_VERSION,
    /** Opaque account namespace chosen by the caller (e.g. the ipb_member_id). */
    val accountKey: String = "",
    /** Monotonically increasing profile version; bumps on every mutation/clear. */
    val profileVersion: Long = 0L,
    val galleries: List<GalleryFeedback> = emptyList(),
    val notInterested: List<NotInterestedEntry> = emptyList(),
    val tagPreferences: List<TagPreference> = emptyList(),
    val updatedAt: Long = 0L,
) {
    fun gallery(gid: Long): GalleryFeedback? = galleries.firstOrNull { it.gid == gid }

    fun notInterestedGids(): Set<Long> = notInterested.flatMapTo(HashSet()) { it.allGids }

    fun dismissedGroupKeys(): Set<String> = notInterested.mapTo(HashSet()) { it.effectiveGroupKey }

    fun tagPreferenceMap(): Map<String, TagPreference> =
        tagPreferences.associateBy { it.fullName }

    companion object {
        const val SCHEMA_VERSION = 1
        val EMPTY: FeedbackSnapshot = FeedbackSnapshot()
    }
}
