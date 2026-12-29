package com.ehgallery.app.data.recommendation

import com.ehgallery.app.data.model.GalleryTag
import java.util.Locale
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Pure-Kotlin tag math for the 1.2 recommendation engine: normalization, static
 * priors, local-corpus TF-IDF, weighted Jaccard / cosine and tag co-occurrence.
 *
 * No Android, network or persistence; everything here is deterministic and
 * unit-testable on the JVM.
 *
 * ## Why local IDF?
 * E-Hentai offers no tag document-frequency export and crawling the whole site
 * is out of scope, so the "IDF" part is computed from a **local** corpus
 * (favorites + local feedback + optional cached metadata). It is blended with a
 * static namespace/generic-tag prior and fades in as the corpus grows, so cold
 * start behaves like the old namespace weighting while larger corpora get real
 * local rarity down-weighting. This is an approximation, not global IDF.
 */

/** Normalization + static namespace / generic-tag priors. */
object TagPriors {
    const val AI_NAMESPACE = "other"
    const val AI_NAME = "ai generated"
    const val CHINESE_NAMESPACE = "language"
    const val CHINESE_NAME = "chinese"

    /** Namespaces ignored completely by vectors, profile and seeds. */
    val IGNORED_NAMESPACES: Set<String> = setOf("language", "reclass", "temp")

    /** High-specificity namespaces: never treated as generic. */
    val HIGH_SPECIFICITY_NAMESPACES: Set<String> = setOf(
        "artist", "parody", "character", "group", "cosplayer",
    )

    private const val DEFAULT_NAMESPACE_WEIGHT = 0.35

    /**
     * Static namespace prior. Mirrors the 1.1 specificity ordering (artist /
     * parody > character > group / cosplayer > female / male / mixed / location
     * / other) so behavior is familiar, but it is applied as a prior instead of
     * being the whole scoring model.
     */
    private val NAMESPACE_WEIGHTS: Map<String, Double> = mapOf(
        "artist" to 1.0,
        "parody" to 1.0,
        "character" to 0.9,
        "group" to 0.8,
        "cosplayer" to 0.8,
        "female" to 0.45,
        "male" to 0.45,
        "mixed" to 0.40,
        "location" to 0.40,
        "other" to 0.40,
        "language" to 0.0,
        "reclass" to 0.0,
        "temp" to 0.0,
    )

    /**
     * Extra prior penalty for generic tags (everything outside the
     * high-specificity namespaces). Combined with the namespace weight this
     * makes e.g. `female:big breasts` worth 0.45 * 0.6 = 0.27 versus 1.0 for
     * `artist:koizumi`, so common body/attribute tags never dominate an
     * artist/parody/character match.
     */
    const val GENERIC_TAG_FACTOR = 0.6

    private val WHITESPACE = Regex("\\s+")

    fun normalizeNamespace(raw: String): String = raw.trim().lowercase(Locale.ROOT)

    fun normalizeName(raw: String): String =
        raw.trim().replace(WHITESPACE, " ").lowercase(Locale.ROOT)

    /**
     * Normalizes a `namespace:name` string (lowercase, collapsed whitespace).
     * A value without a namespace gets the `other` namespace so it is still
     * usable as a tag key. Returns null for blank input.
     */
    fun normalizeFullName(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val colon = trimmed.indexOf(':')
        val namespace: String
        val name: String
        if (colon > 0) {
            namespace = normalizeNamespace(trimmed.substring(0, colon))
            name = normalizeName(trimmed.substring(colon + 1))
        } else {
            namespace = "other"
            name = normalizeName(trimmed)
        }
        if (namespace.isEmpty() || name.isEmpty()) return null
        return "$namespace:$name"
    }

    /** Normalizes a [GalleryTag] to a `ns:name` string; null when blank. */
    fun normalizeTag(tag: GalleryTag): String? {
        val namespace = normalizeNamespace(tag.namespace)
        val name = normalizeName(tag.name)
        if (name.isEmpty()) return null
        return if (namespace.isEmpty()) "other:$name" else "$namespace:$name"
    }

    fun namespaceOf(fullName: String): String = fullName.substringBefore(':', "")

    fun nameOf(fullName: String): String = fullName.substringAfter(':', fullName)

    /** `language`, `reclass`, `temp` never participate in vectors or profile. */
    fun isIgnoredTag(fullName: String): Boolean = namespaceOf(fullName) in IGNORED_NAMESPACES

    /** `other:ai generated` (only meaningful on a normalized fullName). */
    fun isAiTag(fullName: String): Boolean = fullName == "$AI_NAMESPACE:$AI_NAME"

    /** `language:chinese` (only meaningful on a normalized fullName). */
    fun isChineseTag(fullName: String): Boolean = fullName == "$CHINESE_NAMESPACE:$CHINESE_NAME"

    fun isHighSpecificity(namespace: String): Boolean =
        normalizeNamespace(namespace) in HIGH_SPECIFICITY_NAMESPACES

    fun namespaceWeight(namespace: String): Double =
        NAMESPACE_WEIGHTS[normalizeNamespace(namespace)] ?: DEFAULT_NAMESPACE_WEIGHT

    /** Generic = not in a high-specificity namespace. */
    fun isGenericTag(fullName: String): Boolean = !isHighSpecificity(namespaceOf(fullName))

    fun genericFactor(fullName: String): Double =
        if (isGenericTag(fullName)) GENERIC_TAG_FACTOR else 1.0

    /** Static prior weight of a normalized tag: namespace weight x generic factor. */
    fun staticWeight(fullName: String): Double =
        namespaceWeight(namespaceOf(fullName)) * genericFactor(fullName)

    /** Normalizes and de-duplicates a raw tag list, dropping ignored/AI tags. */
    fun cleanTagNames(tags: Collection<String>): List<String> {
        val out = LinkedHashSet<String>()
        for (raw in tags) {
            val fullName = normalizeFullName(raw) ?: continue
            if (isIgnoredTag(fullName) || isAiTag(fullName)) continue
            out += fullName
        }
        return out.toList()
    }
}

/**
 * Local-corpus TF-IDF blended with the static prior.
 *
 * For a tag `t`:
 * ```
 * idf_local(t) = ln((N + 1) / (df(t) + 1)) + 1
 * idf(t)       = 1 + blend * (idf_local(t) - 1)
 * blend        = clamp(N / 20, 0, 1)
 * weight(t)    = idf(t) * staticWeight(t)
 * ```
 * Unseen tags use `df = 1` (smoothed) so they are not over-estimated. With
 * N < 20 the model smoothly falls back toward the static prior; with N >= 20 it
 * is pure local IDF times the static prior. This is a local approximation of
 * global IDF (no site-wide corpus is fetched).
 */
class TagWeightModel private constructor(
    /** Number of documents (galleries) in the local corpus. */
    val documentCount: Int,
    /** Document frequency of every tag seen in the local corpus. */
    val documentFrequency: Map<String, Int>,
    private val idfBlend: Double,
) {
    /** IDF assigned to tags that do not appear in the local corpus. */
    val defaultIdf: Double
        get() = blend(rawIdf(df = 1))

    fun idf(fullName: String): Double {
        if (documentCount <= 0) return 1.0
        val df = documentFrequency[fullName] ?: 0
        return blend(rawIdf(df))
    }

    /** `idf(t) * staticWeight(t)`; the per-tag weight used in every vector. */
    fun weight(fullName: String): Double = idf(fullName) * TagPriors.staticWeight(fullName)

    private fun rawIdf(df: Int): Double {
        val n = documentCount.toDouble()
        return ln((n + 1.0) / (df.coerceAtLeast(1).toDouble() + 1.0)) + 1.0
    }

    private fun blend(raw: Double): Double = 1.0 + idfBlend * (raw - 1.0)

    /**
     * Un-normalized term weights of [tags] (ignored namespaces and the AI tag
     * are skipped, duplicates are de-duplicated, tf is 1 per tag).
     */
    fun terms(tags: Collection<String>): Map<String, Double> {
        val terms = LinkedHashMap<String, Double>()
        for (tag in tags) {
            if (tag.isEmpty() || TagPriors.isIgnoredTag(tag) || TagPriors.isAiTag(tag)) continue
            if (tag in terms) continue
            val weight = weight(tag)
            if (weight > 0.0) terms[tag] = weight
        }
        return terms
    }

    /** L2-normalized tag vector of [tags]; empty for no usable tags. */
    fun vector(tags: Collection<String>): Map<String, Double> {
        val terms = terms(tags)
        if (terms.isEmpty()) return emptyMap()
        var sumSquares = 0.0
        for (value in terms.values) sumSquares += value * value
        val norm = sqrt(sumSquares)
        if (norm <= 0.0) return emptyMap()
        return terms.mapValues { it.value / norm }
    }

    companion object {
        /** Corpus size from which local IDF is used at full strength. */
        const val FULL_LOCAL_CORPUS = 20

        val EMPTY: TagWeightModel = TagWeightModel(0, emptyMap(), 0.0)

        /**
         * Builds a model from [documents] (one collection of tag fullNames per
         * gallery). Ignored namespaces and the AI tag are left out of df.
         */
        fun build(documents: List<Collection<String>>): TagWeightModel {
            if (documents.isEmpty()) return EMPTY
            val df = HashMap<String, Int>()
            for (document in documents) {
                val unique = HashSet<String>()
                for (tag in document) {
                    if (tag.isEmpty() || TagPriors.isIgnoredTag(tag) || TagPriors.isAiTag(tag)) continue
                    unique += tag
                }
                for (tag in unique) df[tag] = (df[tag] ?: 0) + 1
            }
            val blend = (documents.size.toDouble() / FULL_LOCAL_CORPUS.toDouble()).coerceIn(0.0, 1.0)
            return TagWeightModel(documents.size, df, blend)
        }
    }
}

/** Cosine / (weighted) Jaccard helpers. All results are clamped to 0.0..1.0. */
object TagSimilarity {
    /**
     * Cosine similarity of two (usually L2-normalized) weight maps. Returns 0
     * when either side is empty or has zero norm; never negative.
     */
    fun cosine(a: Map<String, Double>, b: Map<String, Double>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val small: Map<String, Double>
        val large: Map<String, Double>
        if (a.size <= b.size) {
            small = a
            large = b
        } else {
            small = b
            large = a
        }
        var dot = 0.0
        for ((key, value) in small) {
            val other = large[key] ?: continue
            dot += value * other
        }
        if (dot <= 0.0) return 0.0
        var normA = 0.0
        for (value in a.values) normA += value * value
        var normB = 0.0
        for (value in b.values) normB += value * value
        if (normA <= 0.0 || normB <= 0.0) return 0.0
        return (dot / (sqrt(normA) * sqrt(normB))).coerceIn(0.0, 1.0)
    }

    /**
     * Weighted Jaccard: `sum(min(a,b)) / sum(max(a,b))` over the union of keys.
     * Works best on vectors normalized to a comparable scale (e.g. L2 = 1);
     * both empty maps give 0.
     */
    fun weightedJaccard(a: Map<String, Double>, b: Map<String, Double>): Double {
        if (a.isEmpty() && b.isEmpty()) return 0.0
        var minSum = 0.0
        var maxSum = 0.0
        for (key in a.keys) {
            val av = (a[key] ?: 0.0).coerceAtLeast(0.0)
            val bv = (b[key] ?: 0.0).coerceAtLeast(0.0)
            minSum += minOf(av, bv)
            maxSum += maxOf(av, bv)
        }
        for ((key, value) in b) {
            if (key in a) continue
            val bv = value.coerceAtLeast(0.0)
            maxSum += bv
        }
        if (maxSum <= 0.0) return 0.0
        return (minSum / maxSum).coerceIn(0.0, 1.0)
    }

    /** Plain (unweighted) Jaccard of two tag sets; both empty gives 0. */
    fun jaccard(a: Set<String>, b: Set<String>): Double {
        if (a.isEmpty() && b.isEmpty()) return 0.0
        var intersection = 0
        for (tag in a) if (tag in b) intersection++
        val union = a.size + b.size - intersection
        if (union <= 0) return 0.0
        return (intersection.toDouble() / union.toDouble()).coerceIn(0.0, 1.0)
    }
}

/** A candidate hub tag and the evidence behind its selection. */
data class HubTag(
    val fullName: String,
    /** `sum over seeds of P(hub | seed) * idf(hub) * genericFactor(hub)`. */
    val score: Double,
    /** Total co-occurrence count with the seeds. */
    val cooccurrence: Int,
    /** Number of corpus documents containing the hub tag. */
    val support: Int,
)

/**
 * Local tag co-occurrence model built from the same corpus as the IDF model.
 *
 * Hub selection starts from the profile's seed tags and picks tags that
 * co-occur with them often (`P(hub | seed)`), are rare enough (IDF) and are not
 * generic. Hubs can be used in two ways:
 * 1. as extra search seeds in the repository (budgeted, <= 2), and
 * 2. as a local feature: candidates carrying a hub tag get a small score bonus
 *    and the hub appears in `matchedTags` (0 extra requests).
 */
class CooccurrenceModel private constructor(
    private val support: Map<String, Int>,
    private val pairs: Map<String, Map<String, Int>>,
    val documentCount: Int,
) {
    val isEmpty: Boolean get() = pairs.isEmpty()

    /** Number of corpus documents containing [tag]. */
    fun support(tag: String): Int = support[tag] ?: 0

    /** Number of corpus documents containing both [a] and [b] (0 for a == b). */
    fun cooccurrence(a: String, b: String): Int = pairs[a]?.get(b) ?: 0

    /** `P(hub | seed) = C[seed, hub] / support(seed)`; 0 when seed is unknown. */
    fun conditionalProbability(hub: String, seed: String): Double {
        val seedSupport = support[seed] ?: return 0.0
        if (seedSupport <= 0) return 0.0
        return cooccurrence(seed, hub).toDouble() / seedSupport.toDouble()
    }

    /**
     * Selects at most [limit] hub tags for [seeds].
     *
     * A hub must co-occur with at least one seed in at least
     * [MIN_HUB_COOCCURRENCE] documents, be supported by at least
     * [MIN_HUB_SUPPORT] documents, not be a seed, not be in [excludeTags]
     * (profile tags, hidden tags, negative tags), not be ignored/AI and not be
     * generic. Results are sorted by score desc, then fullName asc.
     */
    fun hubCandidates(
        seeds: List<String>,
        idf: (String) -> Double = { 1.0 },
        excludeTags: Set<String> = emptySet(),
        limit: Int = 2,
    ): List<HubTag> {
        if (seeds.isEmpty() || limit <= 0 || documentCount < MIN_HUB_CORPUS) return emptyList()
        val seedSet = seeds.toSet()
        val scores = HashMap<String, Double>()
        val evidence = HashMap<String, Int>()
        for (seed in seedSet) {
            val neighbors = pairs[seed] ?: continue
            val seedSupport = support[seed] ?: continue
            if (seedSupport <= 0) continue
            for ((hub, count) in neighbors) {
                if (count < MIN_HUB_COOCCURRENCE) continue
                if (hub == seed || hub in seedSet || hub in excludeTags) continue
                if (TagPriors.isIgnoredTag(hub) || TagPriors.isAiTag(hub)) continue
                if (TagPriors.isGenericTag(hub)) continue
                if ((support[hub] ?: 0) < MIN_HUB_SUPPORT) continue
                val probability = count.toDouble() / seedSupport.toDouble()
                val contribution = probability * idf(hub) * TagPriors.genericFactor(hub)
                scores[hub] = (scores[hub] ?: 0.0) + contribution
                evidence[hub] = (evidence[hub] ?: 0) + count
            }
        }
        if (scores.isEmpty()) return emptyList()
        return scores.entries
            .sortedWith(
                compareByDescending<Map.Entry<String, Double>> { it.value }
                    .thenBy { it.key },
            )
            .take(limit)
            .map { entry ->
                HubTag(
                    fullName = entry.key,
                    score = entry.value,
                    cooccurrence = evidence.getValue(entry.key),
                    support = support[entry.key] ?: 0,
                )
            }
    }

    companion object {
        /** A hub needs at least this many co-occurrences with the seeds. */
        const val MIN_HUB_COOCCURRENCE = 2

        /** A hub must appear in at least this many corpus documents. */
        const val MIN_HUB_SUPPORT = 2

        /** Below this corpus size co-occurrence is too sparse to trust hubs. */
        const val MIN_HUB_CORPUS = 4

        val EMPTY: CooccurrenceModel = CooccurrenceModel(emptyMap(), emptyMap(), 0)

        /**
         * Builds the co-occurrence model from [documents] (one tag collection
         * per gallery). Ignored namespaces and the AI tag are skipped; pairs
         * are counted once per document and stored symmetrically.
         */
        fun build(documents: List<Collection<String>>): CooccurrenceModel {
            if (documents.isEmpty()) return EMPTY
            val support = HashMap<String, Int>()
            val pairs = HashMap<String, HashMap<String, Int>>()
            for (document in documents) {
                val unique = LinkedHashSet<String>()
                for (tag in document) {
                    if (tag.isEmpty() || TagPriors.isIgnoredTag(tag) || TagPriors.isAiTag(tag)) continue
                    unique += tag
                }
                if (unique.isEmpty()) continue
                for (tag in unique) support[tag] = (support[tag] ?: 0) + 1
                val list = unique.toList()
                for (i in list.indices) {
                    for (j in i + 1 until list.size) {
                        val a = list[i]
                        val b = list[j]
                        pairs.getOrPut(a) { HashMap() }.let { it[b] = (it[b] ?: 0) + 1 }
                        pairs.getOrPut(b) { HashMap() }.let { it[a] = (it[a] ?: 0) + 1 }
                    }
                }
            }
            return CooccurrenceModel(support, pairs, documents.size)
        }
    }
}
