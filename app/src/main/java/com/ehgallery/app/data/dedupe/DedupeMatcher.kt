package com.ehgallery.app.data.dedupe

import kotlin.math.abs

/**
 * Pure identity predicates shared by [DedupeMatcher] and [DedupeGrouper].
 * None of these functions look at cover hashes or the store; they only compare
 * two [DedupeGalleryMeta] objects (plus optional title signatures).
 */
object DedupeIdentity {
    /** Normalised `artist:*` names (delegates to the meta helper). */
    fun artistNames(meta: DedupeGalleryMeta): Set<String> = meta.artistNames

    /** Normalised `group:*` names. */
    fun groupNames(meta: DedupeGalleryMeta): Set<String> = meta.groupNames

    /** Artist names plus group names (used for title-bracket deletion only). */
    fun authorNames(meta: DedupeGalleryMeta): Set<String> = meta.authorNames

    /**
     * Author/group rule: `(both artist sets non-empty and intersect) OR
     * (both group sets non-empty and intersect)`. If either side has neither
     * artist nor group tags, they never match. All other tags are ignored.
     */
    fun authorsMatch(a: DedupeGalleryMeta, b: DedupeGalleryMeta): Boolean {
        val aArtists = a.artistNames
        val bArtists = b.artistNames
        val aGroups = a.groupNames
        val bGroups = b.groupNames
        if (aArtists.isEmpty() && aGroups.isEmpty()) return false
        if (bArtists.isEmpty() && bGroups.isEmpty()) return false
        val artistMatch = aArtists.isNotEmpty() && bArtists.isNotEmpty() && aArtists.intersect(bArtists).isNotEmpty()
        val groupMatch = aGroups.isNotEmpty() && bGroups.isNotEmpty() && aGroups.intersect(bGroups).isNotEmpty()
        return artistMatch || groupMatch
    }

    fun normalizeCategory(category: String): String =
        category.trim().lowercase().replace(Regex("\\s+"), " ")

    fun categoriesMatch(a: DedupeGalleryMeta, b: DedupeGalleryMeta): Boolean =
        normalizeCategory(a.category) == normalizeCategory(b.category)

    /**
     * Pairwise page rule: `abs(a - b) <= 3` AND `abs(a - b) <= min(a, b) * 0.15`.
     * Uses exact integer arithmetic (`diff * 100 <= min * 15`). Missing (<=0)
     * pages never pass.
     */
    fun pagesCompatible(aPages: Int, bPages: Int): Boolean {
        if (aPages <= 0 || bPages <= 0) return false
        val diff = abs(aPages.toLong() - bPages.toLong())
        if (diff > DEDUPE_PAGE_DIFF_ABS.toLong()) return false
        val minPages = minOf(aPages, bPages).toLong()
        return diff * 100L <= minPages * 15L
    }

    /**
     * Group-level page guard: `max - min <= 3` AND `<= 15% of min`.
     * This is what stops Nekozoku 52/55/57 from being merged into one group via
     * the 55 bridge (52 and 57 differ by 5).
     */
    fun pagesGroupCompatible(pages: Collection<Int>): Boolean {
        if (pages.isEmpty()) return true
        if (pages.any { it <= 0 }) return false
        val maxPages = pages.max()
        val minPages = pages.min()
        val diff = (maxPages - minPages).toLong()
        if (diff > DEDUPE_PAGE_DIFF_ABS.toLong()) return false
        return diff * 100L <= minPages.toLong() * 15L
    }

    /** Cover hash is a necessary condition: both present and dHash/aHash within 10/10. */
    fun coverHashesMatch(aHash: DedupeCoverHash?, bHash: DedupeCoverHash?): Boolean =
        DedupeCoverHash.isMatch(aHash, bHash)

    fun titleSignature(meta: DedupeGalleryMeta): DedupeTitleSignature =
        DedupeTitleParser.parse(meta.title, meta)

    fun titleMatches(a: DedupeTitleSignature, b: DedupeTitleSignature): Boolean = a.sameAs(b)

    fun issueDetail(a: DedupeTitleSignature, b: DedupeTitleSignature): String =
        "numbers=${a.numbers.sorted()} vs ${b.numbers.sorted()}, " +
            "range=${a.isRange}/${b.isRange}, collection=${a.isCollection}/${b.isCollection}, " +
            "markers=${a.markers.sorted()} vs ${b.markers.sorted()}"

    fun titleDetail(a: DedupeTitleSignature, b: DedupeTitleSignature): String =
        if (a.mainTitle != b.mainTitle) {
            "main title '${a.mainTitle}' vs '${b.mainTitle}'"
        } else {
            "extras ${a.extras} vs ${b.extras}"
        }
}

/**
 * Conservative §4.2 matcher.
 *
 * [match] follows the exact §4.5 order: same gid, same chain, missing
 * metadata, expunged, missing author, missing pages, uncertain title,
 * issue/collection mismatch, author mismatch, category mismatch, title/extra
 * mismatch, page mismatch, missing cover, cover mismatch, matched.
 *
 * Cover hashes are mandatory for a non-chain match (no "title OR cover" path).
 * [joinGroup] adds the group-level page guard and requires the candidate to
 * pass against every member (strict first-fit; never against the
 * representative only).
 */
object DedupeMatcher {
    /** Convenience overload: look the two cover hashes up by gid. */
    fun match(
        a: DedupeGalleryMeta?,
        b: DedupeGalleryMeta?,
        hashes: Map<Long, DedupeCoverHash>,
    ): DedupeMatchResult = match(a, b, hashes[a?.gid], hashes[b?.gid])

    fun match(
        a: DedupeGalleryMeta?,
        b: DedupeGalleryMeta?,
        aHash: DedupeCoverHash?,
        bHash: DedupeCoverHash?,
    ): DedupeMatchResult = match(a, b, aHash, bHash, emptyMap())

    /**
     * [titleSignatures] is an optional gid -> signature cache. When absent the
     * titles are parsed on demand. Callers must build the cache from the same
     * metas they pass here.
     */
    fun match(
        a: DedupeGalleryMeta?,
        b: DedupeGalleryMeta?,
        aHash: DedupeCoverHash?,
        bHash: DedupeCoverHash?,
        titleSignatures: Map<Long, DedupeTitleSignature>,
    ): DedupeMatchResult {
        if (a == null || b == null) {
            return DedupeMatchResult.rejected(DedupeMatchReason.MISSING_METADATA, "missing gdata metadata")
        }
        // 1. same gid
        if (a.gid == b.gid) {
            return DedupeMatchResult.matched(DedupeMatchReason.SAME_GID, "gid ${a.gid}")
        }
        // 2. same version chain (direct merge, skips pages/cover/title)
        if (a.chainKey == b.chainKey) {
            return DedupeMatchResult.matched(DedupeMatchReason.SAME_CHAIN, "chain ${a.chainKey}")
        }
        // 3. metadata / expunged / author / pages
        if (a.expunged || b.expunged) {
            return DedupeMatchResult.rejected(
                DedupeMatchReason.EXPUNGED,
                "expunged: ${a.gid}=${a.expunged}, ${b.gid}=${b.expunged}",
            )
        }
        if (a.title.isBlank() || b.title.isBlank()) {
            return DedupeMatchResult.rejected(DedupeMatchReason.MISSING_METADATA, "blank title")
        }
        if (!a.hasAuthor || !b.hasAuthor) {
            return DedupeMatchResult.rejected(
                DedupeMatchReason.MISSING_AUTHOR,
                "author tags missing: ${a.gid}=${a.hasAuthor}, ${b.gid}=${b.hasAuthor}",
            )
        }
        if (a.pages <= 0 || b.pages <= 0) {
            return DedupeMatchResult.rejected(
                DedupeMatchReason.MISSING_PAGES,
                "pages: ${a.gid}=${a.pages}, ${b.gid}=${b.pages}",
            )
        }
        // 4. title certainty and issue/collection/extra markers
        val aSig = titleSignatures[a.gid] ?: DedupeTitleParser.parse(a.title, a)
        val bSig = titleSignatures[b.gid] ?: DedupeTitleParser.parse(b.title, b)
        if (!aSig.comparable || !bSig.comparable) {
            return DedupeMatchResult.rejected(
                DedupeMatchReason.TITLE_UNCERTAIN,
                "title uncertain: ${a.gid}=${aSig.certain}, ${b.gid}=${bSig.certain}",
            )
        }
        if (aSig.issues != bSig.issues) {
            return DedupeMatchResult.rejected(
                DedupeMatchReason.ISSUE_MISMATCH,
                DedupeIdentity.issueDetail(aSig, bSig),
            )
        }
        // 5. author/group identity
        if (!DedupeIdentity.authorsMatch(a, b)) {
            return DedupeMatchResult.rejected(
                DedupeMatchReason.AUTHOR_MISMATCH,
                "artist/group: ${a.artistNames + a.groupNames} vs ${b.artistNames + b.groupNames}",
            )
        }
        // 6. category
        if (!DedupeIdentity.categoriesMatch(a, b)) {
            return DedupeMatchResult.rejected(
                DedupeMatchReason.CATEGORY_MISMATCH,
                "category '${a.category}' vs '${b.category}'",
            )
        }
        // 7. main title + extra bracket information
        if (aSig.mainTitle != bSig.mainTitle || aSig.extras != bSig.extras) {
            return DedupeMatchResult.rejected(
                DedupeMatchReason.TITLE_MISMATCH,
                DedupeIdentity.titleDetail(aSig, bSig),
            )
        }
        // 8. pages (pairwise)
        if (!DedupeIdentity.pagesCompatible(a.pages, b.pages)) {
            return DedupeMatchResult.rejected(
                DedupeMatchReason.PAGES_MISMATCH,
                "pages ${a.pages} vs ${b.pages}",
            )
        }
        // 9. cover hash is mandatory
        if (aHash == null || bHash == null) {
            return DedupeMatchResult.rejected(
                DedupeMatchReason.MISSING_COVER,
                "cover hash missing: ${a.gid}=${aHash != null}, ${b.gid}=${bHash != null}",
            )
        }
        val dDistance = aHash.dHashDistance(bHash)
        val aDistance = aHash.aHashDistance(bHash)
        if (dDistance > DEDUPE_COVER_DHASH_MAX || aDistance > DEDUPE_COVER_AHASH_MAX) {
            return DedupeMatchResult.rejected(
                DedupeMatchReason.COVER_MISMATCH,
                "dHash=$dDistance (max $DEDUPE_COVER_DHASH_MAX), aHash=$aDistance (max $DEDUPE_COVER_AHASH_MAX)",
            )
        }
        // 10. all conditions satisfied
        return DedupeMatchResult.matched(DedupeMatchReason.MATCHED, "all conditions satisfied")
    }

    /**
     * Tries to add [candidate] to a group.
     *
     * - Same gid as a member -> SAME_GID (the grouper already deduplicates rows).
     * - Same chain key as any member -> SAME_CHAIN, directly merged regardless
     *   of pages/cover/title (a new revision of an existing chain).
     * - Otherwise [match] must pass against EVERY member (not just the
     *   representative), and the resulting group page range must satisfy the
     *   group guard (`max - min <= 3` and `<= 15%`).
     */
    fun joinGroup(
        candidate: DedupeGalleryMeta,
        members: List<DedupeGalleryMeta>,
        hashes: Map<Long, DedupeCoverHash>,
        titleSignatures: Map<Long, DedupeTitleSignature> = emptyMap(),
    ): DedupeMatchResult {
        if (members.isEmpty()) {
            return DedupeMatchResult.matched(DedupeMatchReason.MATCHED, "new group")
        }
        if (members.any { it.gid == candidate.gid }) {
            return DedupeMatchResult.matched(DedupeMatchReason.SAME_GID, "gid ${candidate.gid}")
        }
        val chainMember = members.firstOrNull { it.chainKey == candidate.chainKey }
        if (chainMember != null) {
            return DedupeMatchResult.matched(
                DedupeMatchReason.SAME_CHAIN,
                "chain ${candidate.chainKey} with gid ${chainMember.gid}",
            )
        }
        val candidateHash = hashes[candidate.gid]
        for (member in members) {
            val result = match(
                a = candidate,
                b = member,
                aHash = candidateHash,
                bHash = hashes[member.gid],
                titleSignatures = titleSignatures,
            )
            if (!result.matched) {
                return result.copy(detail = "vs gid ${member.gid}: ${result.detail}")
            }
        }
        val allPages = ArrayList<Int>(members.size + 1)
        for (member in members) allPages += member.pages
        allPages += candidate.pages
        if (!DedupeIdentity.pagesGroupCompatible(allPages)) {
            return DedupeMatchResult.rejected(
                DedupeMatchReason.PAGES_MISMATCH,
                "group pages ${allPages.minOrNull()}..${allPages.maxOrNull()} exceed group guard",
            )
        }
        return DedupeMatchResult.matched(
            DedupeMatchReason.MATCHED,
            "matched ${members.size} member(s)",
        )
    }
}
