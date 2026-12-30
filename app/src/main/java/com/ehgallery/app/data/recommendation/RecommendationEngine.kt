package com.ehgallery.app.data.recommendation

import com.ehgallery.app.data.model.FavoritesPage
import com.ehgallery.app.data.model.GalleryCategory
import com.ehgallery.app.data.model.GalleryItem
import com.ehgallery.app.data.model.GalleryTag
import com.ehgallery.app.data.model.RecommendationSettings
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sqrt

/**
 * The taste profile derived from recent favorites, local feedback and local tag
 * preferences.
 *
 * [tags] is the positive profile sorted by weight desc, count desc, fullName
 * asc. [seeds] is the subset selected for candidate searches (<= 5, in the same
 * order). [hubTags] are <= 2 non-generic hub tags that can be used directly as
 * extra search seeds (budget: seeds <= 5 + hub <= 2) or as a local feature.
 * [favoriteGids] are the sampled favorites' gids; together with the caller's
 * `allFavoriteGids` they form the favorite pool used by [RecommendationEngine.buildBatch]
 * for exclusion (or inclusion when `includeFavorited` is on).
 *
 * The remaining fields carry what [RecommendationEngine.buildBatch] needs to
 * score candidates without any network access: the local TF-IDF model and
 * co-occurrence model built from the same corpus, the negative tag counts from
 * "not interested", hidden tags from tag preferences, which tags came from
 * favorites vs. preferences (for [RecommendedGallery.primaryReason]), the
 * category / Chinese-language affinity and the feedback profile version.
 */
data class TasteProfile(
    val sampleCount: Int,
    val tags: List<RecommendationTag>,
    val seeds: List<RecommendationTag>,
    val favoriteGids: Set<Long>,
    /** <= [RecommendationEngine.MAX_HUB_TAGS] non-generic hub tags, usable as search seeds. */
    val hubTags: List<String> = emptyList(),
    /** Non-generic "not interested" tags -> capped dismissal count. */
    val negativeTags: Map<String, Double> = emptyMap(),
    /** Tags the user explicitly hid (`HIDE` tag preferences); candidates carrying them are dropped. */
    val hiddenTags: Set<String> = emptySet(),
    /** Tags that appear on positive feedback items (favorites / reads / views). */
    val favoriteTags: Set<String> = emptySet(),
    /** Tags that come from `LIKE` local tag preferences. */
    val preferenceTags: Set<String> = emptySet(),
    val profileVersion: Long = 0L,
    /** Local TF-IDF x static-prior model used for item vectors. */
    val weightModel: TagWeightModel = TagWeightModel.EMPTY,
    /** Local co-occurrence model the hubs were selected from. */
    val cooccurrence: CooccurrenceModel = CooccurrenceModel.EMPTY,
    /** Weighted category distribution of positive feedback (sums to <= 1). */
    val categoryShares: Map<GalleryCategory, Double> = emptyMap(),
    /** Share of positive feedback carrying a language tag that is Chinese, 0..1. */
    val chineseShare: Double = 0.0,
    /** Number of positive feedback items (favorites + read/view/favorite feedback). */
    val positiveSignalCount: Int = 0,
) {
    val isEmpty: Boolean get() = tags.isEmpty() && hubTags.isEmpty()
}

/**
 * The favorites pages read for sampling: [favorites] is the newest
 * [RecommendationEngine.SAMPLE_LIMIT] favorites, while [allReadGids] covers the
 * whole read pool (up to [FavoriteSampler.MAX_PAGES] pages) so the engine can
 * exclude favorites unless `includeFavorited` is on.
 */
data class FavoriteSample(
    val favorites: List<GalleryItem>,
    val allReadGids: Set<Long>,
    val pagesRead: Int,
)

/**
 * External gid -> group mapping for group-aware recommendation.
 *
 * The engine does not depend on the dedupe package: EhRepository adapts the
 * dedupe store's groups into this interface (e.g. [MapRecommendationGrouping]).
 * A `null` / blank group key means "this gid is its own group" (`gid:<gid>`).
 *
 * [representativeGid] is optional: when the grouping has a preferred
 * representative (for example the dedupe version chain's current/latest
 * version), the engine uses it if it is an eligible member of the group;
 * otherwise the highest-scoring eligible member becomes the representative.
 */
fun interface RecommendationGrouping {
    fun groupKey(gid: Long): String?

    /** Preferred representative gid for the group containing [gid], or null. */
    fun representativeGid(gid: Long): Long? = null
}

/** No grouping: every gid is its own group. */
object NoGrouping : RecommendationGrouping {
    override fun groupKey(gid: Long): String? = null
}

/**
 * Map-backed grouping. [gidToGroup] maps a gid to a numeric group id (the
 * dedupe store's group id); `null` means ungrouped. [representativeByGroup]
 * optionally maps a group id to its preferred representative gid.
 *
 * Because Kotlin's `Map` is covariant in its value type, both
 * `Map<Long, Long>` and `Map<Long, Long?>` can be passed directly.
 */
class MapRecommendationGrouping(
    private val gidToGroup: Map<Long, Long?>,
    private val representativeByGroup: Map<Long, Long> = emptyMap(),
) : RecommendationGrouping {
    override fun groupKey(gid: Long): String? = gidToGroup[gid]?.let { "g:$it" }

    override fun representativeGid(gid: Long): Long? {
        val group = gidToGroup[gid] ?: return null
        return representativeByGroup[group]
    }
}

/**
 * Group-level rotation for "换一批": 30 groups per page. [items] is the batch's
 * complete ranked group pool ([RecommendedGallery] list, one entry per group).
 *
 * The offset counts groups (not raw candidates). [nextOffset] advances by one
 * page and wraps to 0 once the next page would start past the end, so the last
 * page may be shorter than [PAGE_SIZE] (same behavior as the 1.1 rotation).
 */
object RecommendationRotation {
    const val PAGE_SIZE = RecommendationEngine.PAGE_SIZE

    /** Normalizes [offset] into `0 until total`; 0 for an empty pool. */
    fun normalizeOffset(offset: Int, total: Int): Int =
        if (total <= 0) 0 else ((offset % total) + total) % total

    /** Returns the groups of the page starting at [offset]. */
    fun page(
        items: List<RecommendedGallery>,
        offset: Int,
        pageSize: Int = PAGE_SIZE,
    ): List<RecommendedGallery> {
        if (items.isEmpty() || pageSize <= 0) return emptyList()
        val start = normalizeOffset(offset, items.size)
        val end = min(items.size, start + pageSize)
        return items.subList(start, end)
    }

    /** Offset of the next page, or 0 when the current page is the last one. */
    fun nextOffset(
        items: List<RecommendedGallery>,
        offset: Int,
        pageSize: Int = PAGE_SIZE,
    ): Int {
        if (items.isEmpty() || pageSize <= 0) return 0
        val start = normalizeOffset(offset, items.size)
        val next = start + pageSize
        return if (next >= items.size) 0 else next
    }
}

/**
 * Pure-Kotlin 1.2 recommendation algorithm: no Android, no network and no
 * persistence, so every rule can be unit tested directly and **generation makes
 * zero new requests** beyond the candidate searches the repository performs.
 *
 * Pipeline:
 * 1. [buildProfile] turns recent favorites (fixed newest 30, time decay), local
 *    feedback (detail views, favorites, reading progress) and local tag
 *    preferences into a positive tag profile. It builds a local-corpus TF-IDF
 *    model (local IDF blended with the static namespace/generic-tag prior; no
 *    site-wide corpus) and a tag co-occurrence model, selects <= 5 seeds and
 *    <= 2 hub tags, and folds "not interested" tags and hidden tags into the
 *    profile as negative weights. With no favorites but local tag preferences it
 *    still produces a cold-start profile.
 * 2. The repository searches each seed (and optionally each hub tag) and passes
 *    the results to [buildBatch] together with the gid -> group mapping. That
 *    function filters (language, AI, hidden tags, read/favorite/not-interested
 *    groups, `includeFavorited` semantics), scores every candidate with a blend
 *    of cosine + weighted Jaccard + hub feature + site-rating quality prior +
 *    category/language affinity + explore bonus - negative-tag penalty, keeps
 *    one representative per group and returns the complete ranked group pool
 *    (<= [MAX_ITEMS]).
 * 3. [rerank] re-sorts the existing pool locally after "not interested" (or its
 *    undo) with the updated feedback snapshot — zero requests.
 *
 * `RecommendationSettings.minRating` and `.enabled` are UI concerns and are not
 * used here; candidates are never pre-filtered by rating server-side. Only
 * `chineseOnly`, `allowAi` and `includeFavorited` affect this engine.
 *
 * The score is a weighted sum (constants below), roughly 0..0.9:
 * `0.30 * cosine + 0.25 * weightedJaccard + 0.10 * hubFeature + 0.15 * quality
 *  + 0.05 * tasteAffinity + 0.05 * exploreBonus - 0.35 * negativePenalty`.
 * `matchedTags` contains only tags that actually contributed (profile overlap or
 * hub feature), strongest first.
 */
object RecommendationEngine {
    /**
     * Bumped whenever scoring/filtering semantics change; invalidates old
     * caches. v3 applies [RecommendationTagWeights]: parody boosted, content
     * neutral, artist/group/circle reduced. v4 tunes the relative weights
     * (parody 1.5, artist 0.8, group/circle 0.7) so old caches recompute.
     */
    const val ALGORITHM_VERSION = 4

    /** Bumped whenever the grouping contract changes; invalidates old caches. */
    const val GROUPING_VERSION = 1

    /** Fixed number of recent favorites used for the profile (newest first). */
    const val SAMPLE_LIMIT = 30

    /** Maximum number of profile tags returned in `topTags` (weight order). */
    const val TOP_TAGS_LIMIT = 12

    /** Maximum number of seed tags searched. */
    const val MAX_SEEDS = 5

    /** At most this many seeds may come from one namespace before relaxing. */
    const val MAX_SEEDS_PER_NAMESPACE = 2

    /** Maximum number of hub tags selected for one run (search seeds <= 2). */
    const val MAX_HUB_TAGS = 2

    /** Maximum size of the ranked group pool stored in a batch. */
    const val MAX_ITEMS = 120

    /** Maximum number of contributing tags stored in `matchedTags`. */
    const val MATCHED_TAGS_LIMIT = 5

    /** Groups per "换一批" page. */
    const val PAGE_SIZE = 30

    /** High-specificity namespaces; never penalized as generic. */
    val HIGH_SPECIFICITY_NAMESPACES: Set<String> = TagPriors.HIGH_SPECIFICITY_NAMESPACES

    /** Work / series namespaces (`parody`), boosted and preferred as seeds. */
    val WORK_SERIES_NAMESPACES: Set<String> = RecommendationTagWeights.WORK_SERIES_NAMESPACES

    /** Creator namespaces (artist / group / circle / cosplayer), reduced in weight. */
    val CREATOR_NAMESPACES: Set<String> = RecommendationTagWeights.CREATOR_NAMESPACES

    /** Namespaces ignored completely by profile counting and seed selection. */
    val IGNORED_NAMESPACES: Set<String> = TagPriors.IGNORED_NAMESPACES

    // --- Score blend (see class KDoc) ------------------------------------
    const val W_COSINE = 0.30
    const val W_JACCARD = 0.25
    const val W_HUB = 0.10
    const val W_QUALITY = 0.15
    const val W_TASTE = 0.05
    const val W_EXPLORE = 0.05
    const val W_NEGATIVE = 0.35
    const val TASTE_CATEGORY_SHARE = 0.7
    const val TASTE_LANGUAGE_SHARE = 0.3

    /** Scale making hub tags visible in `matchedTags` next to profile tags. */
    const val HUB_MATCHED_CONTRIBUTION = 3.0

    // --- Feedback weights (see docs/1.2-recommendation-plan.md §4.1) ----
    const val FAVORITE_WEIGHT = 3.0
    const val READ_COMPLETE_WEIGHT = 1.5
    const val READ_PROGRESS_WEIGHT = 1.0
    const val READ_PARTIAL_WEIGHT = 0.3
    const val READ_PARTIAL_THRESHOLD = 0.2
    const val READ_PROGRESS_THRESHOLD = 0.5
    const val VIEW_WEIGHT = 0.2
    const val MAX_VIEW_DAYS = 3
    const val TAG_PREFERENCE_WEIGHT_SCALE = 1.0
    const val NOT_INTERESTED_PROFILE_UNIT = 1.0
    const val NOT_INTERESTED_TAG_CAP = 3.0
    const val RERANK_NEGATIVE_WEIGHT = 0.35

    /** Favorites decay with tau = 60 days; views/reads with tau = 30 days. */
    const val FAVORITE_DECAY_TAU_MS = 60L * 24L * 3600L * 1000L
    const val ENGAGEMENT_DECAY_TAU_MS = 30L * 24L * 3600L * 1000L

    /**
     * Without real favorite timestamps (the favorites list only carries order),
     * each older sampled favorite is assumed to be this much older than the
     * previous one; this is only used when FeedbackStore has no favoritedAt.
     */
    const val ASSUMED_FAVORITE_SPACING_MS = 2L * 24L * 3600L * 1000L

    // --- Quality / explore priors ----------------------------------------
    const val PRIOR_RATING = 3.5
    const val PRIOR_RATING_COUNT = 50.0
    const val UNRATED_QUALITY_FACTOR = 0.7
    const val EXPLORE_MIN_RATING = 4.0
    const val EXPLORE_MAX_FAVORITES = 50

    // --- Reason labels (short Chinese, shown by the UI as-is or ignored) --
    const val REASON_FAVORITE = "收藏相似"
    const val REASON_PREFERENCE = "标签偏好"
    const val REASON_HUB = "枢纽标签"
    const val REASON_QUALITY = "高评分"
    const val REASON_EXPLORE = "探索推荐"

    private const val EPSILON = 1e-9
    private const val DAY_MS = 24L * 3600L * 1000L

    // ---------------------------------------------------------------------
    // Tag normalization helpers (kept from 1.1 for existing callers/tests)
    // ---------------------------------------------------------------------

    private fun normalizeNamespace(raw: String): String = TagPriors.normalizeNamespace(raw)

    private fun normalizeName(raw: String): String = TagPriors.normalizeName(raw)

    /**
     * Returns a normalized copy of [tag]: trimmed, whitespace-collapsed,
     * lowercased namespace and name. Null when the name is blank.
     */
    fun normalizeTag(tag: GalleryTag): GalleryTag? {
        val namespace = normalizeNamespace(tag.namespace)
        val name = normalizeName(tag.name)
        if (name.isEmpty()) return null
        return GalleryTag(namespace = namespace, name = name)
    }

    /** `other:ai generated` (case-insensitive, whitespace-normalized). */
    fun isAiTag(tag: GalleryTag): Boolean = isAiTag(tag.namespace, tag.name)

    fun isAiTag(namespace: String, name: String): Boolean =
        normalizeNamespace(namespace) == TagPriors.AI_NAMESPACE &&
            normalizeName(name) == TagPriors.AI_NAME

    /** `language:chinese` (case-insensitive). */
    fun isChineseTag(tag: GalleryTag): Boolean =
        normalizeNamespace(tag.namespace) == TagPriors.CHINESE_NAMESPACE &&
            normalizeName(tag.name) == TagPriors.CHINESE_NAME

    /** `other:ai generated` on a `ns:name` string (normalized defensively). */
    fun isAiTag(fullName: String): Boolean =
        TagPriors.isAiTag(TagPriors.normalizeFullName(fullName) ?: fullName)

    /** `language:chinese` on a `ns:name` string (normalized defensively). */
    fun isChineseTag(fullName: String): Boolean =
        TagPriors.isChineseTag(TagPriors.normalizeFullName(fullName) ?: fullName)

    fun namespaceWeight(namespace: String): Double = TagPriors.namespaceWeight(namespace)

    fun isHighSpecificityNamespace(namespace: String): Boolean =
        TagPriors.isHighSpecificity(namespace)

    /**
     * Normalizes a gallery's tags to distinct `ns:name` strings. Keeps
     * `language:*` (needed for `chineseOnly` and the language affinity) and the
     * AI tag (needed for the `allowAi` switch); scoring itself ignores both.
     */
    fun normalizedTagNames(tags: List<GalleryTag>): List<String> {
        val out = LinkedHashSet<String>()
        for (raw in tags) {
            val tag = normalizeTag(raw) ?: continue
            val normalized = TagPriors.normalizeTag(tag) ?: continue
            out += normalized
        }
        return out.toList()
    }

    // ---------------------------------------------------------------------
    // 1. Profile
    // ---------------------------------------------------------------------

    /**
     * Builds the taste profile.
     *
     * Positive signals:
     * - the first [sampleLimit] [favorites] (newest first; the repository passes
     *   the fixed newest 30): weight [FAVORITE_WEIGHT] x time decay (tau = 60
     *   days). The favorite timestamp comes from [FeedbackSnapshot] when known,
     *   otherwise the position in the newest-first list is mapped to an
     *   approximate age ([ASSUMED_FAVORITE_SPACING_MS] per entry);
     * - other local feedback in [feedback] (favorite events, reading progress
     *   and detail views) for galleries not in the sample: favorite weight x
     *   decay, or read weight ([READ_COMPLETE_WEIGHT] when completed,
     *   [READ_PROGRESS_WEIGHT] at >= 50%, [READ_PARTIAL_WEIGHT] at >= 20%) x
     *   decay (tau = 30 days), plus [VIEW_WEIGHT] per distinct view day (at most
     *   [MAX_VIEW_DAYS]) x decay. Same-gid signals saturate with `max(favorite,
     *   read) + view`, so one gallery cannot dominate through repeated views;
     * - local tag preferences: `LIKE` adds `weight x TAG_PREFERENCE_WEIGHT_SCALE
     *   x tagWeight` to the profile (so a cold start with no favorites still
     *   has seeds). `HIDE` subtracts and excludes candidates in [buildBatch].
     *
     * Negative signals: non-generic tags from "not interested" entries subtract
     * `count x NOT_INTERESTED_PROFILE_UNIT x tagWeight`; hidden preferences
     * subtract their weight. Dismissed galleries never contribute positively.
     *
     * Corpus / weights: the local corpus is the positive signals' tag sets plus
     * [extraCorpus] (the repository may pass cached metadata / candidate tags;
     * no network). Local IDF is blended with the static prior (see
     * [TagWeightModel]); tags outside the corpus get the smoothed default IDF.
     * Co-occurrence and hubs are built from the same corpus.
     *
     * Seeds: [selectSeeds] over the positive profile tags, excluding ignored/AI,
     * hidden and "not interested" tags; work/series (`parody`) tags are
     * guaranteed one slot when eligible, then high-specificity preferred. Hubs:
     * [CooccurrenceModel.hubCandidates] from the seeds, excluding all profile
     * tags / hidden / negative tags, non-generic, <= [MAX_HUB_TAGS].
     *
     * Returns an empty profile (no tags, no seeds) when there are neither
     * favorites/feedback nor usable preferences; [buildBatch] then returns null.
     */
    fun buildProfile(
        favorites: List<GalleryItem> = emptyList(),
        sampleLimit: Int = SAMPLE_LIMIT,
        feedback: FeedbackSnapshot? = null,
        now: Long = System.currentTimeMillis(),
        extraCorpus: List<Collection<String>> = emptyList(),
    ): TasteProfile {
        val sample = favorites.take(sampleLimit.coerceAtLeast(0))
        val snapshot = feedback ?: FeedbackSnapshot.EMPTY
        val favoriteGids = sample.mapTo(LinkedHashSet()) { it.gid }
        val dismissedGids = snapshot.notInterested.flatMapTo(HashSet()) { it.allGids }
        val preferences = snapshot.tagPreferences
        val hiddenTags = preferences.asSequence()
            .filter { it.state == TagPreferenceState.HIDE }
            .map { it.fullName }
            .toCollection(LinkedHashSet())
        val likedPreferences = preferences.filter {
            it.state == TagPreferenceState.LIKE && it.weight > 0.0
        }
        val preferenceTags = likedPreferences.mapTo(LinkedHashSet()) { it.fullName }
        val feedbackByGid = snapshot.galleries.associateBy { it.gid }

        // 1) Positive signals (favorites first, then other feedback).
        val signals = ArrayList<PositiveSignal>()
        val seenGids = HashSet<Long>()
        for ((index, gallery) in sample.withIndex()) {
            if (gallery.gid in dismissedGids) continue
            val tags = normalizedTagNames(gallery.tags)
            if (tags.isEmpty()) continue
            val local = feedbackByGid[gallery.gid]
            val favoriteAt = local?.favoritedAt ?: (now - index * ASSUMED_FAVORITE_SPACING_MS)
            val favoriteWeight = FAVORITE_WEIGHT * decay(now - favoriteAt, FAVORITE_DECAY_TAU_MS)
            val readScore = local?.let {
                readWeight(it) * decay(now - (it.lastReadAt ?: now), ENGAGEMENT_DECAY_TAU_MS)
            } ?: 0.0
            val viewScore = local?.let { viewWeight(it, now) } ?: 0.0
            val weight = maxOf(favoriteWeight, readScore) + viewScore
            if (weight <= 0.0) continue
            signals += PositiveSignal(
                gid = gallery.gid,
                tags = tags,
                category = gallery.category ?: local?.category,
                weight = weight,
            )
            seenGids += gallery.gid
        }
        for (gallery in snapshot.galleries) {
            if (gallery.gid in seenGids || gallery.gid in dismissedGids) continue
            val tags = gallery.tags
            if (tags.isEmpty()) continue
            val favoriteWeight = if (gallery.favorite) {
                FAVORITE_WEIGHT * decay(
                    now - (gallery.favoritedAt ?: now),
                    FAVORITE_DECAY_TAU_MS,
                )
            } else {
                0.0
            }
            val readScore = readWeight(gallery) *
                decay(now - (gallery.lastReadAt ?: now), ENGAGEMENT_DECAY_TAU_MS)
            val viewScore = viewWeight(gallery, now)
            val weight = maxOf(favoriteWeight, readScore) + viewScore
            if (weight <= 0.0) continue
            signals += PositiveSignal(
                gid = gallery.gid,
                tags = tags,
                category = gallery.category,
                weight = weight,
            )
            seenGids += gallery.gid
        }

        // 2) Local corpus + TF-IDF / co-occurrence models.
        val documents = ArrayList<Collection<String>>(signals.size + extraCorpus.size)
        for (signal in signals) {
            val cleaned = TagPriors.cleanTagNames(signal.tags)
            if (cleaned.isNotEmpty()) documents += cleaned
        }
        for (document in extraCorpus) {
            val cleaned = TagPriors.cleanTagNames(document)
            if (cleaned.isNotEmpty()) documents += cleaned
        }
        val weightModel = TagWeightModel.build(documents)
        val cooccurrence = CooccurrenceModel.build(documents)

        // 3) Positive profile weights.
        val rawWeights = HashMap<String, Double>()
        val counts = HashMap<String, Int>()
        val favoriteTags = LinkedHashSet<String>()
        for (signal in signals) {
            for (tag in signal.tags) {
                if (TagPriors.isIgnoredTag(tag) || TagPriors.isAiTag(tag)) continue
                val tagWeight = weightModel.weight(tag)
                if (tagWeight <= 0.0) continue
                rawWeights[tag] = (rawWeights[tag] ?: 0.0) + signal.weight * tagWeight
                counts[tag] = (counts[tag] ?: 0) + 1
                favoriteTags += tag
            }
        }
        for (preference in likedPreferences) {
            val tag = preference.fullName
            val tagWeight = weightModel.weight(tag)
            if (tagWeight <= 0.0) continue
            rawWeights[tag] = (rawWeights[tag] ?: 0.0) +
                preference.weight * TAG_PREFERENCE_WEIGHT_SCALE * tagWeight
        }

        // 4) Negative weights: "not interested" tags + hidden preferences.
        val negativeTags = negativeTagCounts(snapshot.notInterested)
        for ((tag, count) in negativeTags) {
            val tagWeight = weightModel.weight(tag)
            if (tagWeight <= 0.0) continue
            rawWeights[tag] = (rawWeights[tag] ?: 0.0) - count * NOT_INTERESTED_PROFILE_UNIT * tagWeight
        }
        for (preference in preferences) {
            if (preference.state != TagPreferenceState.HIDE) continue
            val tag = preference.fullName
            val tagWeight = weightModel.weight(tag)
            if (tagWeight <= 0.0) continue
            rawWeights[tag] = (rawWeights[tag] ?: 0.0) - abs(preference.weight) * tagWeight
        }

        val tags = rawWeights.entries
            .asSequence()
            .filter { it.value > EPSILON }
            .map { (fullName, weight) ->
                RecommendationTag(
                    namespace = TagPriors.namespaceOf(fullName),
                    name = TagPriors.nameOf(fullName),
                    count = counts[fullName] ?: 0,
                    weight = weight,
                )
            }
            .sortedWith(
                compareByDescending<RecommendationTag> { it.weight }
                    .thenByDescending { it.count }
                    .thenBy { it.fullName },
            )
            .toList()

        val excludedFromSeeds = LinkedHashSet<String>(hiddenTags).apply { addAll(negativeTags.keys) }
        val seeds = selectSeeds(tags, sample.size, excludedFromSeeds)
        val hubTags = if (seeds.isEmpty() || cooccurrence.isEmpty) {
            emptyList()
        } else {
            val excludeHubTags = tags.mapTo(LinkedHashSet()) { it.fullName }.apply {
                addAll(hiddenTags)
                addAll(negativeTags.keys)
            }
            cooccurrence.hubCandidates(
                seeds = seeds.map { it.fullName },
                idf = { weightModel.idf(it) },
                excludeTags = excludeHubTags,
                limit = MAX_HUB_TAGS,
            ).map { it.fullName }
        }

        // 5) Category / language affinity from positive signals.
        val categoryWeights = HashMap<GalleryCategory, Double>()
        var categoryTotal = 0.0
        var languageTotal = 0.0
        var chineseWeight = 0.0
        for (signal in signals) {
            val category = signal.category
            if (category != null) {
                categoryWeights[category] = (categoryWeights[category] ?: 0.0) + signal.weight
                categoryTotal += signal.weight
            }
            val hasLanguage = signal.tags.any { TagPriors.namespaceOf(it) == TagPriors.CHINESE_NAMESPACE }
            if (hasLanguage) {
                languageTotal += signal.weight
                if (signal.tags.any { TagPriors.isChineseTag(it) }) chineseWeight += signal.weight
            }
        }
        val categoryShares = if (categoryTotal > 0.0) {
            categoryWeights.mapValues { it.value / categoryTotal }
        } else {
            emptyMap()
        }
        val chineseShare = if (languageTotal > 0.0) {
            (chineseWeight / languageTotal).coerceIn(0.0, 1.0)
        } else {
            0.0
        }

        return TasteProfile(
            sampleCount = sample.size,
            tags = tags,
            seeds = seeds,
            favoriteGids = favoriteGids,
            hubTags = hubTags,
            negativeTags = negativeTags,
            hiddenTags = hiddenTags,
            favoriteTags = favoriteTags,
            preferenceTags = preferenceTags,
            profileVersion = snapshot.profileVersion,
            weightModel = weightModel,
            cooccurrence = cooccurrence,
            categoryShares = categoryShares,
            chineseShare = chineseShare,
            positiveSignalCount = signals.size,
        )
    }

    /**
     * Cold-start convenience: builds a profile from local tag preferences only
     * (no favorites, no feedback). Equivalent to
     * `buildProfile(favorites = emptyList(), feedback = FeedbackSnapshot(tagPreferences = preferences), now = now)`.
     */
    fun emptyProfileWithPreferences(
        preferences: List<TagPreference>,
        now: Long = System.currentTimeMillis(),
    ): TasteProfile = buildProfile(
        favorites = emptyList(),
        feedback = FeedbackSnapshot(tagPreferences = preferences),
        now = now,
    )

    /**
     * Selects the recall seeds from [tags]:
     * - only positive-weight tags in non-ignored namespaces that are not the AI
     *   tag and not in [excludedTags] (hidden / "not interested" tags);
     * - weight desc, count desc, fullName asc (order of [tags] is re-sorted);
     * - at most [MAX_SEEDS_PER_NAMESPACE] per namespace, at most [MAX_SEEDS]
     *   total; when any eligible work/series (`parody`) tag exists at least one
     *   is included, replacing the weakest non-work/series seed if all slots are
     *   full; then, when any eligible high-specificity tag exists, at least one
     *   is included (replacing the weakest generic seed if all slots are full);
     * - when fewer than [MAX_SEEDS] seeds were found, the per-namespace cap is
     *   relaxed over the remaining eligible tags (still never language/reclass/
     *   temp/AI/excluded, still at most [MAX_SEEDS]).
     *
     * [sampleCount] is kept for source compatibility with 1.1 callers and is not
     * used: the 1.2 engine no longer requires a tag to repeat across favorites
     * (local IDF already down-weights noisy one-offs).
     */
    fun selectSeeds(
        tags: List<RecommendationTag>,
        @Suppress("UNUSED_PARAMETER") sampleCount: Int = SAMPLE_LIMIT,
        excludedTags: Set<String> = emptySet(),
    ): List<RecommendationTag> {
        val eligible = tags.filter {
            it.weight > 0.0 &&
                it.namespace !in IGNORED_NAMESPACES &&
                !isAiTag(it.namespace, it.name) &&
                it.fullName !in excludedTags
        }.sortedWith(
            compareByDescending<RecommendationTag> { it.weight }
                .thenByDescending { it.count }
                .thenBy { it.fullName },
        )
        if (eligible.isEmpty()) return emptyList()

        val selected = LinkedHashSet<String>()
        val perNamespace = HashMap<String, Int>()
        fun add(tag: RecommendationTag) {
            if (selected.add(tag.fullName)) {
                perNamespace[tag.namespace] = (perNamespace[tag.namespace] ?: 0) + 1
            }
        }

        // Pass 1: respect the per-namespace cap.
        for (tag in eligible) {
            if (selected.size >= MAX_SEEDS) break
            if ((perNamespace[tag.namespace] ?: 0) >= MAX_SEEDS_PER_NAMESPACE) continue
            add(tag)
        }

        // Prefer at least one work/series (parody) seed: this is the strongest
        // signal for "same work/series" recommendations. If the slots are full,
        // replace the weakest selected non-work/series seed.
        val workSeries = eligible.filter { it.namespace in WORK_SERIES_NAMESPACES }
        val hasWorkSeriesSeed = selected.any { name ->
            workSeries.any { it.fullName == name }
        }
        if (workSeries.isNotEmpty() && !hasWorkSeriesSeed) {
            val preferred = workSeries.first()
            if (selected.size < MAX_SEEDS) {
                add(preferred)
            } else {
                val victim = eligible.lastOrNull {
                    it.fullName in selected && it.namespace !in WORK_SERIES_NAMESPACES
                }
                if (victim != null) {
                    selected.remove(victim.fullName)
                    perNamespace[victim.namespace] =
                        ((perNamespace[victim.namespace] ?: 1) - 1).coerceAtLeast(0)
                    add(preferred)
                }
            }
        }

        // Try to include at least one high-specificity seed when one is eligible.
        val highSpecificity = eligible.filter { it.namespace in HIGH_SPECIFICITY_NAMESPACES }
        val hasHighSpecificitySeed = selected.any { name ->
            highSpecificity.any { it.fullName == name }
        }
        if (highSpecificity.isNotEmpty() && !hasHighSpecificitySeed) {
            val preferred = highSpecificity.first()
            if (selected.size < MAX_SEEDS) {
                add(preferred)
            } else {
                val victim = eligible.lastOrNull {
                    it.fullName in selected && it.namespace !in HIGH_SPECIFICITY_NAMESPACES
                }
                if (victim != null) {
                    selected.remove(victim.fullName)
                    perNamespace[victim.namespace] =
                        ((perNamespace[victim.namespace] ?: 1) - 1).coerceAtLeast(0)
                    add(preferred)
                }
            }
        }

        // Pass 2: relax the per-namespace cap if fewer than MAX_SEEDS were found.
        if (selected.size < MAX_SEEDS) {
            for (tag in eligible) {
                if (selected.size >= MAX_SEEDS) break
                if (tag.fullName in selected) continue
                add(tag)
            }
        }

        // Return in profile order (weight desc, count desc, fullName asc).
        return eligible.filter { it.fullName in selected }
    }

    // ---------------------------------------------------------------------
    // 2. Candidate scoring
    // ---------------------------------------------------------------------

    /**
     * Filters, groups, scores and ranks the seed search results. Pure and
     * network-free.
     *
     * Grouping ([grouping], default [NoGrouping]):
     * - every raw candidate is mapped to a group key (`"g:<id>"` from the
     *   external map, or `"gid:<gid>"` when ungrouped);
     * - a group is removed as a whole when any known member gid is excluded or
     *   not interested. Excluded gids follow the 1.1 rules:
     *   `includeFavorited = true` -> `readingGids - favoritePool`;
     *   `includeFavorited = false` -> `favoritePool + readingGids + extraExcludeGids`,
     *   where `favoritePool = profile.favoriteGids + allFavoriteGids`. A group
     *   with one member in `excludedGids` is excluded entirely;
     * - within a group, members failing the hard filters are dropped:
     *   `chineseOnly` requires `language:chinese`; `!allowAi` drops galleries
     *   carrying `other:ai generated`; galleries carrying a `HIDE` tag
     *   preference are dropped. A group with no eligible member is removed;
     * - the representative is the grouping's preferred representative when it
     *   is an eligible member, otherwise the highest-scoring eligible member
     *   (tie: rating desc, gid asc);
     * - `matchedTags` / `seedTags` are the union across the group (the
     *   representative's matched tags first, then other members by score);
     *   `hubTags` is the hub subset of `matchedTags`; `groupMemberGids` is every
     *   known member gid (candidates + dismissed members of the same group);
     * - the group score is the representative's score. Groups are sorted by
     *   score desc, representative rating desc, gid asc, groupKey asc and
     *   truncated to [MAX_ITEMS].
     *
     * Scoring (see the class KDoc for the weights): every candidate with at
     * least one contributing tag or a usable quality/taste signal is kept —
     * unlike 1.1 there is **no** "must match a profile tag" drop, so untagged or
     * weakly tagged candidates can still appear as quality/explore items with an
     * empty `matchedTags` and `primaryReason` "高评分"/"探索推荐". Candidates are
     * de-duplicated by gid across seeds and accumulate seed provenance.
     *
     * Returns null when the profile has no usable tags / seeds and no hubs (the
     * caller reports "no usable tags"); otherwise always returns a batch — an
     * empty `items` list is a valid "nothing matched / everything filtered"
     * result.
     */
    fun buildBatch(
        profile: TasteProfile,
        candidatesBySeed: Map<String, List<GalleryItem>>,
        readingGids: Set<Long>,
        settings: RecommendationSettings,
        generatedAt: Long = System.currentTimeMillis(),
        extraExcludeGids: Set<Long> = emptySet(),
        allFavoriteGids: Set<Long> = emptySet(),
        feedback: FeedbackSnapshot? = null,
        grouping: RecommendationGrouping = NoGrouping,
    ): RecommendationBatch? {
        if (profile.tags.isEmpty()) return null
        val seedNames = profile.seeds.map { it.fullName }
        if (seedNames.isEmpty() && profile.hubTags.isEmpty()) return null

        val snapshot = feedback ?: FeedbackSnapshot.EMPTY
        val profileVersion = if (feedback != null) feedback.profileVersion else profile.profileVersion
        val favoritePool = profile.favoriteGids + allFavoriteGids
        val excludedGids: Set<Long> = if (settings.includeFavorited) {
            // Already-favorited galleries may be pushed even when read; read
            // galleries that are not favorites stay excluded.
            readingGids - favoritePool
        } else {
            // 1.1 behavior: every known favorite, every read gallery and the
            // caller's extra exclusions are removed from the candidates.
            favoritePool + readingGids + extraExcludeGids
        }

        val dismissedEntries = snapshot.notInterested
        val dismissedGids = dismissedEntries.flatMapTo(HashSet()) { it.allGids }
        val dismissedGroupKeys = dismissedEntries.mapTo(HashSet()) { it.effectiveGroupKey }
        val hiddenTags = LinkedHashSet<String>(profile.hiddenTags)
        val negativeCounts: Map<String, Double> = if (feedback != null) {
            for (preference in feedback.tagPreferences) {
                if (preference.state == TagPreferenceState.HIDE) hiddenTags += preference.fullName
            }
            negativeTagCounts(feedback.notInterested)
        } else {
            profile.negativeTags
        }

        // Raw candidates, de-duplicated by gid, accumulating seed provenance.
        val raw = LinkedHashMap<Long, RawCandidate>()
        for ((seed, galleries) in candidatesBySeed) {
            if (seed.isBlank()) continue
            for (gallery in galleries) {
                val existing = raw[gallery.gid]
                if (existing == null) {
                    raw[gallery.gid] = RawCandidate(
                        gallery = gallery,
                        tags = normalizedTagNames(gallery.tags),
                        seedTags = listOf(seed),
                    )
                } else if (seed !in existing.seedTags) {
                    raw[gallery.gid] = existing.copy(seedTags = existing.seedTags + seed)
                }
            }
        }

        // Groups over the raw candidate pool.
        val groups = LinkedHashMap<String, MutableList<RawCandidate>>()
        for (candidate in raw.values) {
            groups.getOrPut(groupKeyFor(candidate.gallery.gid, grouping)) { ArrayList() } += candidate
        }

        val profileVector = buildProfileVector(profile)
        val profileWeightByTag = profile.tags.associate { it.fullName to it.weight }
        val hubSet = LinkedHashSet(profile.hubTags)

        val scoredGroups = ArrayList<ScoredGroup>()
        var excludedGroupCount = 0
        for ((groupKey, members) in groups) {
            val candidateGids = members.mapTo(LinkedHashSet()) { it.gallery.gid }
            val knownMemberGids = LinkedHashSet(candidateGids)
            for (entry in dismissedEntries) {
                if (entry.effectiveGroupKey == groupKey || entry.allGids.any { it in candidateGids }) {
                    knownMemberGids.addAll(entry.allGids)
                }
            }
            val excluded = groupKey in dismissedGroupKeys ||
                knownMemberGids.any { it in excludedGids || it in dismissedGids }
            if (excluded) {
                excludedGroupCount++
                continue
            }
            val eligible = members.filter { candidate ->
                (settings.allowAi || candidate.tags.none { isAiTag(it) }) &&
                    (!settings.chineseOnly || candidate.tags.any { isChineseTag(it) }) &&
                    candidate.tags.none { it in hiddenTags }
            }
            if (eligible.isEmpty()) {
                excludedGroupCount++
                continue
            }

            val scoredMembers = eligible.map { candidate ->
                scoreCandidate(
                    candidate = candidate,
                    profile = profile,
                    profileVector = profileVector,
                    profileWeightByTag = profileWeightByTag,
                    hubTags = hubSet,
                    negativeCounts = negativeCounts,
                    favoriteTags = profile.favoriteTags,
                    preferenceTags = profile.preferenceTags,
                    weightModel = profile.weightModel,
                )
            }

            // Representative: grouping preference (if eligible), else top score.
            var representative: ScoredMember? = null
            for (candidate in eligible) {
                val preferredGid = grouping.representativeGid(candidate.gallery.gid) ?: continue
                representative = scoredMembers.firstOrNull { it.raw.gallery.gid == preferredGid }
                if (representative != null) break
            }
            if (representative == null) {
                representative = scoredMembers.sortedWith(
                    compareByDescending<ScoredMember> { it.score }
                        .thenByDescending { it.raw.gallery.rating }
                        .thenBy { it.raw.gallery.gid },
                ).first()
            }
            val rep = representative

            // Union explainability / provenance tags across the group.
            val orderedForUnion = ArrayList<ScoredMember>(scoredMembers.size)
            orderedForUnion += rep
            orderedForUnion += scoredMembers.filter { it !== rep }.sortedByDescending { it.score }
            val matchedUnion = LinkedHashSet<String>()
            for (member in orderedForUnion) matchedUnion += member.matchedTags
            val matched = matchedUnion.take(MATCHED_TAGS_LIMIT)
            val seedUnion = LinkedHashSet<String>()
            for (member in members) seedUnion += member.seedTags
            val hubUnion = matched.filter { it in hubSet }

            scoredGroups += ScoredGroup(
                groupKey = groupKey,
                score = rep.score,
                representative = rep,
                matchedTags = matched,
                seedTags = seedUnion.toList(),
                hubTags = hubUnion,
                memberGids = knownMemberGids.sorted(),
                primaryReason = rep.primaryReason,
            )
        }

        val ranked = scoredGroups.sortedWith(
            compareByDescending<ScoredGroup> { it.score }
                .thenByDescending { it.representative.raw.gallery.rating }
                .thenBy { it.representative.raw.gallery.gid }
                .thenBy { it.groupKey },
        ).take(MAX_ITEMS)

        return RecommendationBatch(
            generatedAt = generatedAt,
            sampleCount = profile.sampleCount,
            topTags = profile.tags.take(TOP_TAGS_LIMIT),
            seedTags = seedNames,
            items = ranked.map { group ->
                RecommendedGallery(
                    gallery = group.representative.raw.gallery,
                    score = group.score,
                    matchedTags = group.matchedTags,
                    seedTags = group.seedTags,
                    groupKey = group.groupKey,
                    groupMemberGids = group.memberGids,
                    groupCount = group.memberGids.size,
                    primaryReason = group.primaryReason,
                    hubTags = group.hubTags,
                )
            },
            chineseOnly = settings.chineseOnly,
            allowAi = settings.allowAi,
            includeFavorited = settings.includeFavorited,
            favoritePoolGids = favoritePool.sorted(),
            algorithmVersion = ALGORITHM_VERSION,
            groupingVersion = GROUPING_VERSION,
            profileVersion = profileVersion,
            groupCount = ranked.size,
            excludedGroupCount = excludedGroupCount,
            hubTags = profile.hubTags,
        )
    }

    // ---------------------------------------------------------------------
    // 3. Local re-rank for "not interested" / undo (0 requests)
    // ---------------------------------------------------------------------

    /**
     * Re-ranks the existing batch pool after "not interested" (or its undo)
     * without any network request.
     *
     * - Items whose group is dismissed in [feedback] or whose group members
     *   intersect [excludedGids] (blocked groups, hidden groups, read/favorite
     *   live exclusions — all member gids, passed by the caller) are dropped;
     *   items carrying a `HIDE` tag preference are dropped as well.
     * - Remaining items keep their base score minus
     *   [RERANK_NEGATIVE_WEIGHT] x negative overlap, where the overlap is the
     *   share of the gallery's static tag weight carried by non-generic
     *   "not interested" tags (capped dismissal count, so repeated dismissals
     *   of the same tag hit harder).
     * - Sorted by adjusted score desc, rating desc, gid asc, groupKey asc, and
     *   truncated to [limit].
     *
     * The batch itself is never mutated, so undoing the dismissal and calling
     * this again with the updated snapshot restores the previous order/score.
     */
    fun rerank(
        batch: RecommendationBatch,
        feedback: FeedbackSnapshot,
        excludedGids: Set<Long> = emptySet(),
        limit: Int = MAX_ITEMS,
    ): List<RecommendedGallery> {
        val dismissedGids = feedback.notInterested.flatMapTo(HashSet()) { it.allGids }
        val dismissedGroupKeys = feedback.notInterested.mapTo(HashSet()) { it.effectiveGroupKey }
        val negativeCounts = negativeTagCounts(feedback.notInterested)
        val hiddenTags = feedback.tagPreferences.asSequence()
            .filter { it.state == TagPreferenceState.HIDE }
            .map { it.fullName }
            .toCollection(HashSet())

        val result = ArrayList<RecommendedGallery>(batch.items.size)
        for (item in batch.items) {
            val memberGids = if (item.groupMemberGids.isNotEmpty()) {
                item.groupMemberGids
            } else {
                listOf(item.gallery.gid)
            }
            val groupKey = item.groupKey.ifBlank { "gid:${item.gallery.gid}" }
            if (groupKey in dismissedGroupKeys) continue
            if (memberGids.any { it in dismissedGids || it in excludedGids }) continue
            val tags = normalizedTagNames(item.gallery.tags)
            if (hiddenTags.isNotEmpty() && tags.any { it in hiddenTags }) continue
            val penalty = negativeOverlap(tags, negativeCounts)
            val adjusted = item.score - RERANK_NEGATIVE_WEIGHT * penalty
            result += item.copy(score = adjusted)
        }
        return result.sortedWith(
            compareByDescending<RecommendedGallery> { it.score }
                .thenByDescending { it.gallery.rating }
                .thenBy { it.gallery.gid }
                .thenBy { it.groupKey },
        ).take(limit)
    }

    // ---------------------------------------------------------------------
    // Public scoring helpers (pure; used by tests and the UI for explanation)
    // ---------------------------------------------------------------------

    /**
     * Site-rating quality prior in 0..1.
     *
     * With a known favorite/rating count it uses Bayesian smoothing
     * `(rating * count + 3.5 * 50) / (count + 50)` so one 5-star gallery cannot
     * beat a well-rated popular one; without a count the raw rating is mapped
     * linearly and discounted by [UNRATED_QUALITY_FACTOR]. Unrated (<= 0) is 0.
     * Site rating is only a quality prior — it is never a user rating.
     */
    fun qualityPrior(rating: Double, favoriteCount: Int?): Double {
        if (rating <= 0.0) return 0.0
        val count = (favoriteCount ?: 0).coerceAtLeast(0)
        return if (count > 0) {
            val smoothed = (rating * count + PRIOR_RATING * PRIOR_RATING_COUNT) /
                (count.toDouble() + PRIOR_RATING_COUNT)
            (smoothed / 5.0).coerceIn(0.0, 1.0)
        } else {
            ((rating / 5.0) * UNRATED_QUALITY_FACTOR).coerceIn(0.0, 1.0)
        }
    }

    /**
     * Small explore bonus (0 or 1) for high-rated, low-exposure galleries:
     * rating >= [EXPLORE_MIN_RATING] and fewer than [EXPLORE_MAX_FAVORITES]
     * favorites (or unknown count). Keeps a few fresh high-quality items in the
     * pool without adding requests.
     */
    fun exploreBonus(rating: Double, favoriteCount: Int?): Double {
        if (rating < EXPLORE_MIN_RATING) return 0.0
        val count = favoriteCount ?: 0
        return if (count < EXPLORE_MAX_FAVORITES) 1.0 else 0.0
    }

    /** Exponential time decay `exp(-max(0, age) / tau)`; 1.0 for age 0. */
    fun decay(ageMs: Long, tauMs: Long): Double {
        if (tauMs <= 0L) return 0.0
        val age = ageMs.coerceAtLeast(0L).toDouble()
        return exp(-age / tauMs.toDouble()).coerceIn(0.0, 1.0)
    }

    /**
     * Negative tag counts from "not interested" entries: non-generic,
     * non-ignored, non-AI tags only, each capped at [NOT_INTERESTED_TAG_CAP]
     * so repeated dismissals of the same tag get stronger but never ban it.
     */
    fun negativeTagCounts(entries: List<NotInterestedEntry>): Map<String, Double> {
        if (entries.isEmpty()) return emptyMap()
        val counts = HashMap<String, Double>()
        for (entry in entries) {
            for (raw in entry.tags) {
                val tag = TagPriors.normalizeFullName(raw) ?: continue
                if (TagPriors.isIgnoredTag(tag) || TagPriors.isAiTag(tag) || TagPriors.isGenericTag(tag)) continue
                counts[tag] = min(NOT_INTERESTED_TAG_CAP, (counts[tag] ?: 0.0) + 1.0)
            }
        }
        return counts
    }

    // ---------------------------------------------------------------------
    // Internals
    // ---------------------------------------------------------------------

    private data class PositiveSignal(
        val gid: Long,
        val tags: List<String>,
        val category: GalleryCategory?,
        val weight: Double,
    )

    private data class RawCandidate(
        val gallery: GalleryItem,
        val tags: List<String>,
        val seedTags: List<String>,
    )

    private data class ScoredMember(
        val raw: RawCandidate,
        val score: Double,
        val matchedTags: List<String>,
        val hubTags: List<String>,
        val primaryReason: String,
    )

    private data class ScoredGroup(
        val groupKey: String,
        val score: Double,
        val representative: ScoredMember,
        val matchedTags: List<String>,
        val seedTags: List<String>,
        val hubTags: List<String>,
        val memberGids: List<Long>,
        val primaryReason: String,
    )

    private fun groupKeyFor(gid: Long, grouping: RecommendationGrouping): String =
        grouping.groupKey(gid)?.trim()?.takeIf { it.isNotEmpty() } ?: "gid:$gid"

    private fun readWeight(gallery: GalleryFeedback): Double {
        val progress = gallery.maxProgress.coerceIn(0.0, 1.0)
        return when {
            gallery.completedAt != null || progress >= 1.0 - EPSILON -> READ_COMPLETE_WEIGHT
            progress >= READ_PROGRESS_THRESHOLD -> READ_PROGRESS_WEIGHT
            progress >= READ_PARTIAL_THRESHOLD -> READ_PARTIAL_WEIGHT
            else -> 0.0
        }
    }

    private fun viewWeight(gallery: GalleryFeedback, now: Long): Double {
        if (gallery.viewDays <= 0) return 0.0
        val days = min(gallery.viewDays, MAX_VIEW_DAYS)
        val age = now - (gallery.viewedAt ?: now)
        return days * VIEW_WEIGHT * decay(age, ENGAGEMENT_DECAY_TAU_MS)
    }

    private fun buildProfileVector(profile: TasteProfile): Map<String, Double> {
        if (profile.tags.isEmpty()) return emptyMap()
        val terms = LinkedHashMap<String, Double>()
        for (tag in profile.tags) {
            if (tag.weight <= 0.0) continue
            if (TagPriors.isIgnoredTag(tag.fullName) || TagPriors.isAiTag(tag.fullName)) continue
            terms[tag.fullName] = tag.weight
        }
        if (terms.isEmpty()) return emptyMap()
        var sumSquares = 0.0
        for (value in terms.values) sumSquares += value * value
        val norm = sqrt(sumSquares)
        if (norm <= 0.0) return emptyMap()
        return terms.mapValues { it.value / norm }
    }

    private fun scoreCandidate(
        candidate: RawCandidate,
        profile: TasteProfile,
        profileVector: Map<String, Double>,
        profileWeightByTag: Map<String, Double>,
        hubTags: Set<String>,
        negativeCounts: Map<String, Double>,
        favoriteTags: Set<String>,
        preferenceTags: Set<String>,
        weightModel: TagWeightModel,
    ): ScoredMember {
        val tags = candidate.tags
        val itemVector = weightModel.vector(tags)
        val cosine = TagSimilarity.cosine(profileVector, itemVector)
        val jaccard = TagSimilarity.weightedJaccard(profileVector, itemVector)
        val hubFeature = hubFeature(tags, hubTags, weightModel)
        val quality = qualityPrior(candidate.gallery.rating, candidate.gallery.favoriteCount)
        val categoryAffinity = candidate.gallery.category?.let { profile.categoryShares[it] } ?: 0.0
        val languageAffinity = if (tags.any { TagPriors.isChineseTag(it) }) profile.chineseShare else 0.0
        val taste = TASTE_CATEGORY_SHARE * categoryAffinity + TASTE_LANGUAGE_SHARE * languageAffinity
        val explore = exploreBonus(candidate.gallery.rating, candidate.gallery.favoriteCount)
        val negative = negativeOverlap(tags, negativeCounts)
        val score = W_COSINE * cosine +
            W_JACCARD * jaccard +
            W_HUB * hubFeature +
            W_QUALITY * quality +
            W_TASTE * taste +
            W_EXPLORE * explore -
            W_NEGATIVE * negative

        // Explainability: only tags that actually moved the score contribute.
        val contributions = LinkedHashMap<String, Double>()
        for (tag in tags) {
            val tagWeight = weightModel.weight(tag)
            if (tagWeight <= 0.0) continue
            var contribution = 0.0
            val profileWeight = profileWeightByTag[tag]
            if (profileWeight != null && profileWeight > 0.0) {
                contribution += profileWeight * tagWeight
            }
            if (tag in hubTags) contribution += HUB_MATCHED_CONTRIBUTION * tagWeight
            if (contribution > 0.0) contributions[tag] = contribution
        }
        val matched = contributions.entries
            .sortedWith(
                compareByDescending<Map.Entry<String, Double>> { it.value }
                    .thenBy { it.key },
            )
            .take(MATCHED_TAGS_LIMIT)
            .map { it.key }
        val matchedHubs = matched.filter { it in hubTags }
        val reason = primaryReason(matched, favoriteTags, preferenceTags, hubTags, quality, explore)
        return ScoredMember(
            raw = candidate,
            score = score,
            matchedTags = matched,
            hubTags = matchedHubs,
            primaryReason = reason,
        )
    }

    private fun hubFeature(
        tags: List<String>,
        hubTags: Set<String>,
        weightModel: TagWeightModel,
    ): Double {
        if (hubTags.isEmpty()) return 0.0
        var hubWeight = 0.0
        var totalWeight = 0.0
        var matched = false
        for (tag in tags) {
            if (TagPriors.isIgnoredTag(tag) || TagPriors.isAiTag(tag)) continue
            val weight = weightModel.weight(tag)
            if (weight <= 0.0) continue
            totalWeight += weight
            if (tag in hubTags) {
                hubWeight += weight
                matched = true
            }
        }
        if (!matched || totalWeight <= 0.0) return 0.0
        return (hubWeight / totalWeight).coerceIn(0.0, 1.0)
    }

    private fun negativeOverlap(tags: List<String>, negativeCounts: Map<String, Double>): Double {
        if (negativeCounts.isEmpty()) return 0.0
        var negativeWeight = 0.0
        var totalWeight = 0.0
        for (tag in tags) {
            if (TagPriors.isIgnoredTag(tag) || TagPriors.isAiTag(tag)) continue
            val staticWeight = TagPriors.staticWeight(tag)
            if (staticWeight <= 0.0) continue
            totalWeight += staticWeight
            val count = negativeCounts[tag] ?: 0.0
            if (count > 0.0) negativeWeight += count * staticWeight
        }
        if (totalWeight <= 0.0) return 0.0
        return (negativeWeight / totalWeight).coerceIn(0.0, 1.0)
    }

    private fun primaryReason(
        matched: List<String>,
        favoriteTags: Set<String>,
        preferenceTags: Set<String>,
        hubTags: Set<String>,
        quality: Double,
        explore: Double,
    ): String {
        for (tag in matched) {
            if (tag in favoriteTags) return REASON_FAVORITE
            if (tag in preferenceTags) return REASON_PREFERENCE
            if (tag in hubTags) return REASON_HUB
        }
        return when {
            explore > 0.0 -> REASON_EXPLORE
            quality > 0.0 -> REASON_QUALITY
            else -> REASON_EXPLORE
        }
    }
}

/**
 * Pure helpers for walking the favorites list during recommendation sampling.
 * The repository does the requests; this decides how many pages to read and
 * which entries form the sample.
 *
 * 1.2 uses a fixed recent sample: the newest [SAMPLE_LIMIT] (30) favorites, read
 * from at most [MAX_PAGES] (2) favorites pages. The sample size slider and the
 * random sampling mode were removed, so there is no pool target / mode here.
 */
object FavoriteSampler {
    const val SAMPLE_LIMIT = RecommendationEngine.SAMPLE_LIMIT

    /** At most this many favorites pages are read per generation (30 items). */
    const val MAX_PAGES = 2

    /**
     * Number of distinct gids across all supplied [pages]. The repository
     * passes the pages read so far (never more than [MAX_PAGES]) to decide
     * whether the sample has reached [SAMPLE_LIMIT] before reading another page.
     */
    fun uniqueCount(pages: List<FavoritesPage>): Int {
        val seen = HashSet<Long>()
        for (page in pages) {
            for (item in page.items) seen.add(item.gid)
        }
        return seen.size
    }

    /**
     * Whether another favorites page should be read: only when fewer than
     * [targetSize] distinct items have been read and the site provided a next
     * cursor. [targetSize] defaults to the fixed [SAMPLE_LIMIT] (30).
     */
    fun shouldReadNextPage(
        itemsRead: Int,
        hasNextPage: Boolean,
        targetSize: Int = SAMPLE_LIMIT,
    ): Boolean = itemsRead < targetSize && hasNextPage

    /**
     * Builds the sampling pool from [pages] (in order, at most [MAX_PAGES],
     * de-duplicated by gid) and selects the newest [sampleLimit] entries.
     * Every entry read on those pages is reported in [FavoriteSample.allReadGids]
     * (the whole pool, not just the sampled subset) so non-sampled favorites can
     * be excluded / treated as favorites.
     */
    fun sample(
        pages: List<FavoritesPage>,
        sampleLimit: Int = SAMPLE_LIMIT,
    ): FavoriteSample {
        val readPages = pages.take(MAX_PAGES)
        val pool = mergedUnique(readPages)
        return FavoriteSample(
            favorites = pool.take(sampleLimit.coerceAtLeast(0)),
            allReadGids = pool.mapTo(LinkedHashSet()) { it.gid },
            pagesRead = readPages.size,
        )
    }

    /** Merges at most [MAX_PAGES] pages, keeping the first occurrence of each gid. */
    private fun mergedUnique(pages: List<FavoritesPage>): List<GalleryItem> {
        val seen = HashSet<Long>()
        val all = ArrayList<GalleryItem>()
        for (page in pages.take(MAX_PAGES)) {
            for (item in page.items) {
                if (seen.add(item.gid)) all += item
            }
        }
        return all
    }
}
