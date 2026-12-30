package com.ehgallery.app.data.dedupe

import com.ehgallery.app.data.model.GalleryTag
import kotlinx.serialization.Serializable

// ---------------------------------------------------------------------------
// Constants (conservative dedupe specification, docs/1.2-dedupe-plan-conservative.md)
// ---------------------------------------------------------------------------

/** Maximum number of `[gid, token]` pairs in one gdata request. */
const val DEDUPE_MAX_BATCH_SIZE = 25

/** Minimum wall-clock distance between two gdata requests (start to start). */
const val DEDUPE_GDATA_INTERVAL_MS = 5000L

/** Absolute page-count tolerance for the pairwise / group-level guard. */
const val DEDUPE_PAGE_DIFF_ABS = 3

/** Relative page-count tolerance (15% of the smaller page count). */
const val DEDUPE_PAGE_DIFF_RATIO = 0.15

/** dHash Hamming distance ceiling (inclusive) for a cover match. */
const val DEDUPE_COVER_DHASH_MAX = 10

/** aHash Hamming distance ceiling (inclusive) for a cover match. */
const val DEDUPE_COVER_AHASH_MAX = 10

/** Metadata TTL suggestion: 7 days. Stale metadata is still usable. */
const val DEDUPE_METADATA_TTL_MS = 7L * 24L * 60L * 60L * 1000L

/** Version of the on-disk dedupe snapshot JSON layout. */
const val DEDUPE_STORE_SCHEMA_VERSION = 1

/** Version of the grouping algorithm; bump when grouping semantics change. */
/**
 * Bumped whenever the grouping/title rules change:
 * 2 = additional bracket information is no longer embedded in the main-title key
 *     (so the same extra in the first segment or in a `|` subtitle no longer
 *     blocks a merge).
 * 3 = a round-bracket bilingual alias/subtitle group containing a top-level `|`
 *     (e.g. `(Sorairo Encore | 天蓝色的Encore)`) is no longer compared as extra
 *     information. Groups that match a non-author tag, plain `(Series A)`
 *     groups, same-script `(Series A | Series B)` groups and square-bracket
 *     groups are unchanged.
 * 4 = a missing opening `(` before a recognised tag/author/activity/language
 *     name followed by a stray `)` (e.g. `[Author]Blue Archive) [Chinese]`) is
 *     repaired into an implicit round-bracket group, so it is compared as
 *     `(Blue Archive)` instead of making the title uncertain.
 */
const val DEDUPE_GROUPING_VERSION = 4

/** Grouped view of the constants above, for callers that prefer namespacing. */
object DedupeConstants {
    const val MAX_BATCH_SIZE = DEDUPE_MAX_BATCH_SIZE
    const val GDATA_MIN_INTERVAL_MS = DEDUPE_GDATA_INTERVAL_MS
    const val GDATA_INTERVAL_MS = DEDUPE_GDATA_INTERVAL_MS
    const val PAGE_DIFF_ABS = DEDUPE_PAGE_DIFF_ABS
    const val PAGE_DIFF_RATIO = DEDUPE_PAGE_DIFF_RATIO
    const val COVER_DHASH_MAX = DEDUPE_COVER_DHASH_MAX
    const val COVER_AHASH_MAX = DEDUPE_COVER_AHASH_MAX
    const val METADATA_TTL_MS = DEDUPE_METADATA_TTL_MS
    const val STORE_SCHEMA_VERSION = DEDUPE_STORE_SCHEMA_VERSION
    const val GROUPING_VERSION = DEDUPE_GROUPING_VERSION
}

// ---------------------------------------------------------------------------
// gdata metadata
// ---------------------------------------------------------------------------

/**
 * Public gdata metadata for one gallery.
 *
 * `title` / `titleJpn` keep the raw gdata strings (HTML entities such as
 * `&#039;` are NOT decoded here; [DedupeTitleParser] decodes them). All six
 * version-chain fields are nullable because gdata only returns them for
 * galleries that have a parent revision.
 *
 * [chainKey] is `firstGid` when present, otherwise this gallery's own gid.
 */
@Serializable
data class DedupeGalleryMeta(
    val gid: Long,
    val token: String = "",
    val title: String = "",
    val titleJpn: String = "",
    val category: String = "",
    val uploader: String = "",
    /** Unix seconds as returned by gdata. */
    val posted: Long = 0L,
    /** gdata `filecount`; 0 means unknown and never participates in a merge. */
    val pages: Int = 0,
    val rating: Double = 0.0,
    val tags: List<GalleryTag> = emptyList(),
    val thumb: String = "",
    val expunged: Boolean = false,
    val parentGid: Long? = null,
    val parentKey: String? = null,
    val firstGid: Long? = null,
    val firstKey: String? = null,
    val currentGid: Long? = null,
    val currentKey: String? = null,
    /** Local wall-clock millis when this metadata was fetched/stored. */
    val fetchedAt: Long = 0L,
) {
    /** Version-chain key: `first_gid` when present, otherwise own gid. */
    val chainKey: Long get() = firstGid?.takeIf { it > 0L } ?: gid

    /** Normalised `artist:*` tag names. */
    val artistNames: Set<String>
        get() = tags.asSequence()
            .filter { it.namespace.trim().equals("artist", ignoreCase = true) }
            .map { DedupeText.normalize(it.name) }
            .filter { it.isNotEmpty() }
            .toSet()

    /** Normalised `group:*` tag names. */
    val groupNames: Set<String>
        get() = tags.asSequence()
            .filter { it.namespace.trim().equals("group", ignoreCase = true) }
            .map { DedupeText.normalize(it.name) }
            .filter { it.isNotEmpty() }
            .toSet()

    /** Union of [artistNames] and [groupNames]; used for title-bracket deletion only. */
    val authorNames: Set<String> get() = artistNames + groupNames

    val hasAuthor: Boolean get() = artistNames.isNotEmpty() || groupNames.isNotEmpty()

    /** Normalised `language:*` tag names (e.g. "chinese", "english", "translated"). */
    val languageNames: Set<String>
        get() = tags.asSequence()
            .filter { it.namespace.trim().equals("language", ignoreCase = true) }
            .map { DedupeText.normalize(it.name) }
            .filter { it.isNotEmpty() }
            .toSet()

    /** First language tag in gdata order, or null. `translated` is not a language. */
    val language: String? get() = languageNames.firstOrNull()

    /**
     * Chinese preference for the representative picker. Uses the language tag
     * first, then a conservative title marker fallback (`[Chinese]`, `中文`,
     * `汉化`, ...). Never inferred from artist/parody tags.
     */
    val isChinese: Boolean
        get() = languageNames.any { it == "chinese" || it.contains("chinese") || it == "中文" || it == "zh" } ||
            DedupeText.isChineseText(title) ||
            DedupeText.isChineseText(titleJpn)

    /**
     * Uncensored preference for the representative picker. `other:uncensored`
     * / `other:decensored` tags, or the usual title markers.
     */
    val isUncensored: Boolean
        get() = tags.any {
            it.namespace.trim().equals("other", ignoreCase = true) &&
                DedupeText.normalize(it.name).let { n -> n == "uncensored" || n == "decensored" }
        } || DedupeText.isUncensoredText(title) || DedupeText.isUncensoredText(titleJpn)
}

// ---------------------------------------------------------------------------
// Cover hashes
// ---------------------------------------------------------------------------

/**
 * Perceptual cover hash: dHash (9x8 grey, adjacent comparison) and aHash
 * (8x8 grey, mean comparison). Both are 64-bit; distance is the Hamming
 * distance of the XOR. See [CoverHash] for the pure JVM computation.
 */
@Serializable
data class DedupeCoverHash(
    val dHash: Long,
    val aHash: Long,
) {
    fun dHashDistance(other: DedupeCoverHash): Int = hammingDistance(dHash, other.dHash)

    fun aHashDistance(other: DedupeCoverHash): Int = hammingDistance(aHash, other.aHash)

    /** Both distances must be within the thresholds (inclusive). */
    fun matches(
        other: DedupeCoverHash,
        maxDHash: Int = DEDUPE_COVER_DHASH_MAX,
        maxAHash: Int = DEDUPE_COVER_AHASH_MAX,
    ): Boolean = dHashDistance(other) <= maxDHash && aHashDistance(other) <= maxAHash

    companion object {
        fun hammingDistance(a: Long, b: Long): Int = (a xor b).countOneBits()

        /** Cover hash is a necessary condition: null on either side never matches. */
        fun isMatch(
            a: DedupeCoverHash?,
            b: DedupeCoverHash?,
            maxDHash: Int = DEDUPE_COVER_DHASH_MAX,
            maxAHash: Int = DEDUPE_COVER_AHASH_MAX,
        ): Boolean = a != null && b != null && a.matches(b, maxDHash, maxAHash)
    }
}

// ---------------------------------------------------------------------------
// Title signature
// ---------------------------------------------------------------------------

/**
 * Issue/collection/extra markers extracted from every `|`-separated segment.
 * Equality of the whole signature is required for a title match.
 */
data class DedupeIssueSignature(
    /** Sequence numbers / volume numbers / range endpoints (e.g. {2}, {1, 37}). */
    val numbers: Set<Int> = emptySet(),
    /** A numeric range such as `1-37`, `1—37`, `1～37`, `Vol.1-3`. */
    val isRange: Boolean = false,
    /** A bundle/collection such as `1+2`, `合集`, `Complete`, `Omnibus`. */
    val isCollection: Boolean = false,
    /** Markers: "range", "bundle", "collection", "part", "sequel", "extra", "side_story", "after". */
    val markers: Set<String> = emptySet(),
)

/**
 * Result of [DedupeTitleParser.parse].
 *
 * [mainTitle] is the normalised first segment with deleted modifiers removed
 * and kept extra bracket content retained; [extras] is the sorted set of all
 * kept bracket groups across every segment. [certain] is false whenever the
 * parser cannot be sure (unclosed/mismatched brackets, conflicting sequence
 * numbers across segments, empty main title, ...) and a false signature never
 * matches anything.
 */
data class DedupeTitleSignature(
    val mainTitle: String,
    val extras: List<String> = emptyList(),
    val issues: DedupeIssueSignature = DedupeIssueSignature(),
    val certain: Boolean = true,
    val rawTitle: String = "",
) {
    val numbers: Set<Int> get() = issues.numbers
    val isRange: Boolean get() = issues.isRange
    val isCollection: Boolean get() = issues.isCollection
    val markers: Set<String> get() = issues.markers

    val comparable: Boolean get() = certain && mainTitle.isNotEmpty()

    /** Main title + extras + issue signature must all be equal; both certain. */
    fun sameAs(other: DedupeTitleSignature): Boolean =
        comparable && other.comparable &&
            mainTitle == other.mainTitle &&
            extras == other.extras &&
            issues == other.issues
}

// ---------------------------------------------------------------------------
// Match result
// ---------------------------------------------------------------------------

/**
 * Why a pair did (or did not) match, in the conservative §4.5 decision order.
 * The first failing check wins, so a reason is also a compact explanation.
 */
enum class DedupeMatchReason {
    SAME_GID,
    SAME_CHAIN,
    MISSING_METADATA,
    EXPUNGED,
    MISSING_AUTHOR,
    MISSING_PAGES,
    TITLE_UNCERTAIN,
    ISSUE_MISMATCH,
    AUTHOR_MISMATCH,
    CATEGORY_MISMATCH,
    TITLE_MISMATCH,
    PAGES_MISMATCH,
    MISSING_COVER,
    COVER_MISMATCH,
    MATCHED,
}

/**
 * Result of a dedupe decision. [matched] is the authoritative flag; [reason]
 * is for debugging/acceptance ("why did these two merge?"). [detail] is a
 * short human-readable hint, never used for logic.
 */
data class DedupeMatchResult(
    val matched: Boolean,
    val reason: DedupeMatchReason,
    val detail: String = "",
) {
    val isMatch: Boolean get() = matched

    companion object {
        fun matched(reason: DedupeMatchReason, detail: String = ""): DedupeMatchResult =
            DedupeMatchResult(matched = true, reason = reason, detail = detail)

        fun rejected(reason: DedupeMatchReason, detail: String = ""): DedupeMatchResult =
            DedupeMatchResult(matched = false, reason = reason, detail = detail)
    }
}

// ---------------------------------------------------------------------------
// Groups, representative policy, settings
// ---------------------------------------------------------------------------

/**
 * A group of gallery versions. [id] is stable within a store:
 * `auto:<smallest member gid>` for automatic groups and `manual:<key>` for
 * user-created groups. [memberGids] is in discovery order; [representativeGid]
 * is the version to show in a merged list.
 */
data class DedupeGroupInfo(
    val id: String,
    val memberGids: List<Long>,
    val representativeGid: Long,
    val manual: Boolean = false,
) {
    val size: Int get() = memberGids.size
    val isMultiMember: Boolean get() = memberGids.size > 1

    fun contains(gid: Long): Boolean = memberGids.contains(gid)

    companion object {
        const val AUTO_PREFIX = "auto:"
        const val MANUAL_PREFIX = "manual:"

        /** Deterministic auto id: the smallest member gid is stable as newer versions are added. */
        fun autoId(memberGids: Collection<Long>): String =
            AUTO_PREFIX + (memberGids.minOrNull() ?: 0L)

        fun autoIdForGid(gid: Long): String = AUTO_PREFIX + gid

        fun manualId(key: String): String = MANUAL_PREFIX + key
    }
}

/**
 * Two-level representative policy (user-confirmed):
 * inside a chain `current_gid` wins, otherwise newest `posted`, then gid;
 * between chains: Chinese preference > uncensored > rating > pages > posted > gid.
 */
data class DedupeRepresentativePolicy(
    val preferChinese: Boolean = true,
    val preferUncensored: Boolean = true,
)

/**
 * User-facing dedupe switches. Defaults follow the confirmed 1.2 spec:
 * dedupe on, read-group filtering on, Chinese preference on, uncensored
 * preference on. Blocked groups are always filtered and are not a setting.
 */
@Serializable
data class DedupeSettings(
    val enabled: Boolean = true,
    val filterReadGroups: Boolean = true,
    val preferChinese: Boolean = true,
    val preferUncensored: Boolean = true,
    val metadataTtlMs: Long = DEDUPE_METADATA_TTL_MS,
) {
    fun representativePolicy(): DedupeRepresentativePolicy = DedupeRepresentativePolicy(
        preferChinese = preferChinese,
        preferUncensored = preferUncensored,
    )
}

/** Persisted form of [DedupeGroupInfo] (adds bookkeeping fields). */
@Serializable
data class DedupeGroupRecord(
    val id: String = "",
    val memberGids: List<Long> = emptyList(),
    val representativeGid: Long = 0L,
    val manual: Boolean = false,
    val updatedAt: Long = 0L,
    val reasons: List<String> = emptyList(),
) {
    fun toInfo(): DedupeGroupInfo = DedupeGroupInfo(
        id = id,
        memberGids = memberGids,
        representativeGid = representativeGid,
        manual = manual,
    )

    companion object {
        fun from(
            info: DedupeGroupInfo,
            updatedAt: Long = 0L,
            reasons: List<String> = emptyList(),
        ): DedupeGroupRecord = DedupeGroupRecord(
            id = info.id,
            memberGids = info.memberGids,
            representativeGid = info.representativeGid,
            manual = info.manual,
            updatedAt = updatedAt,
            reasons = reasons,
        )
    }
}

/**
 * Audit/annotation record for a user-created group. The manual group itself
 * (manual=true) is the authoritative override; this record only remembers how
 * it was created so the UI can show/undo it. [action] is a free-form label
 * ("manual", "merge", "split", "representative"); grouping logic never reads it.
 */
@Serializable
data class ManualOverride(
    val groupId: String = "",
    val action: String = "manual",
    val memberGids: List<Long> = emptyList(),
    val representativeGid: Long? = null,
    val createdAt: Long = 0L,
    val note: String = "",
) {
    companion object {
        const val ACTION_MANUAL = "manual"
        const val ACTION_MERGE = "merge"
        const val ACTION_SPLIT = "split"
        const val ACTION_REPRESENTATIVE = "representative"
    }
}

// ---------------------------------------------------------------------------
// Store snapshot
// ---------------------------------------------------------------------------

/**
 * Complete on-disk state of the dedupe cache (one atomic JSON file).
 *
 * Map keys are gid strings (or group ids) so the JSON stays a plain object.
 * [memberships] is derived from [groups] by [DedupeStore] and kept for fast
 * lookups / forward compatibility. [blockedGroupIds], [settings], the manual
 * groups and the pause state survive [DedupeStore.clearPublicCache].
 */
@Serializable
data class DedupeStoreSnapshot(
    val schemaVersion: Int = DEDUPE_STORE_SCHEMA_VERSION,
    val groupingVersion: Int = DEDUPE_GROUPING_VERSION,
    val metas: Map<String, DedupeGalleryMeta> = emptyMap(),
    val coverHashes: Map<String, DedupeCoverHash> = emptyMap(),
    val groups: Map<String, DedupeGroupRecord> = emptyMap(),
    val memberships: Map<String, String> = emptyMap(),
    val manualOverrides: Map<String, ManualOverride> = emptyMap(),
    val blockedGroupIds: Set<String> = emptySet(),
    val settings: DedupeSettings = DedupeSettings(),
    val pauseUntilMs: Long = 0L,
    val pauseReason: String = "",
    val updatedAt: Long = 0L,
) {
    fun metaFor(gid: Long): DedupeGalleryMeta? = metas[gid.toString()]

    fun coverFor(gid: Long): DedupeCoverHash? = coverHashes[gid.toString()]

    fun groupFor(gid: Long): DedupeGroupInfo? =
        memberships[gid.toString()]?.let { groups[it] }?.toInfo()

    fun groupsByGid(): Map<Long, DedupeGroupInfo> {
        val out = LinkedHashMap<Long, DedupeGroupInfo>()
        for (record in groups.values) {
            val info = record.toInfo()
            for (gid in info.memberGids) out.putIfAbsent(gid, info)
        }
        return out
    }
}
