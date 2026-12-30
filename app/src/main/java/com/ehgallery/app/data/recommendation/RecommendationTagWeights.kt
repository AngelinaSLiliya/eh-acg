package com.ehgallery.app.data.recommendation

import java.util.Locale

/**
 * Namespace weights for the recommendation engine.
 *
 * This is the single source of truth for how much a tag's namespace
 * contributes to profile weights, seed ranking, item vectors (cosine /
 * weighted Jaccard), hub selection and matched-tag ordering. The value is
 * multiplied by local IDF in [TagWeightModel.weight], so every path that uses
 * a tag weight applies the same namespace ordering.
 *
 * The values are relative to a neutral content tag (female / male / mixed /
 * location / other = 1.0):
 *  - work / series tags (`parody:blue archive`, `parody:azur lane`, ...) are
 *    boosted to [PARODY] so recommendations lean toward "same work/series";
 *  - character tags are slightly boosted ([CHARACTER]);
 *  - artist / group (circle) tags are reduced to [ARTIST] / [GROUP] so one
 *    author or circle cannot dominate the feed, while still counting;
 *  - cosplayer tags are reduced slightly ([COSPLAYER]);
 *  - content tags stay neutral at [CONTENT];
 *  - ignored namespaces (language / reclass / temp) are 0.0, and
 *    `other:ai generated` is excluded separately by [TagPriors.isAiTag].
 */
object RecommendationTagWeights {
    /** Work / series namespace (`parody:`), e.g. blue archive, azur lane. */
    const val PARODY = 1.5

    /** Character tags: slightly above the content baseline. */
    const val CHARACTER = 1.1

    /** Neutral content baseline (female / male / mixed / location / other). */
    const val CONTENT = 1.0

    /** Cosplayer tags: creator-like, slightly reduced. */
    const val COSPLAYER = 0.7

    /** Author tags: reduced but never removed. */
    const val ARTIST = 0.8

    /** Circle / group tags: reduced but never removed. */
    const val GROUP = 0.7

    /** `circle:` is accepted as an alias of `group:` for callers that use it. */
    const val CIRCLE = 0.7

    /** Unknown namespaces are treated as neutral content. */
    const val DEFAULT_NAMESPACE_WEIGHT = 1.0

    /** Namespaces whose tags describe the work / series itself. */
    val WORK_SERIES_NAMESPACES: Set<String> = setOf("parody")

    /** Namespaces whose tags describe a creator (person or circle). */
    val CREATOR_NAMESPACES: Set<String> = setOf("artist", "group", "circle", "cosplayer")

    /**
     * Explicit namespace table. Any namespace not listed uses
     * [DEFAULT_NAMESPACE_WEIGHT].
     */
    val NAMESPACE_WEIGHTS: Map<String, Double> = mapOf(
        "parody" to PARODY,
        "character" to CHARACTER,
        "female" to CONTENT,
        "male" to CONTENT,
        "mixed" to CONTENT,
        "location" to CONTENT,
        "other" to CONTENT,
        "cosplayer" to COSPLAYER,
        "artist" to ARTIST,
        "group" to GROUP,
        "circle" to CIRCLE,
        "language" to 0.0,
        "reclass" to 0.0,
        "temp" to 0.0,
    )

    private fun normalize(namespace: String): String = namespace.trim().lowercase(Locale.ROOT)

    /** Effective namespace weight; `circle` is treated as an alias of group. */
    fun namespaceWeight(namespace: String): Double =
        NAMESPACE_WEIGHTS[normalize(namespace)] ?: DEFAULT_NAMESPACE_WEIGHT

    /** Effective namespace weight of a `ns:name` full tag name. */
    fun weightFor(fullName: String): Double =
        namespaceWeight(fullName.substringBefore(':', ""))

    fun isWorkSeriesNamespace(namespace: String): Boolean =
        normalize(namespace) in WORK_SERIES_NAMESPACES

    fun isCreatorNamespace(namespace: String): Boolean =
        normalize(namespace) in CREATOR_NAMESPACES
}
