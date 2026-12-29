package com.ehgallery.app.data.dedupe

/**
 * Result of [DedupeGrouper.group].
 *
 * [groups] contains every group, including singletons (so [groupByGid] covers
 * every unique input gid); [duplicateRowCount] counts input rows whose gid had
 * already appeared (those rows are not members). [matchReasons] records why
 * each first-seen gid joined its group (or MATCHED "new group"), for debugging
 * and acceptance reports.
 */
data class DedupeGroupingResult(
    val groups: List<DedupeGroupInfo>,
    val groupByGid: Map<Long, DedupeGroupInfo>,
    val duplicateRowCount: Int,
    val matchReasons: Map<Long, DedupeMatchResult> = emptyMap(),
) {
    fun groupFor(gid: Long): DedupeGroupInfo? = groupByGid[gid]

    val multiMemberGroups: List<DedupeGroupInfo> get() = groups.filter { it.memberGids.size > 1 }

    /** Number of unique gids covered by the grouping (rows minus duplicate rows). */
    val memberCount: Int get() = groupByGid.size
}

/**
 * Strict first-fit grouping.
 *
 * Input order is preserved: for each gallery the groups are tried in creation
 * order, and the gallery joins the FIRST group where [DedupeMatcher.joinGroup]
 * accepts it. [DedupeMatcher.joinGroup] requires the candidate to pass against
 * every member (not only the representative) and enforces the group-level page
 * guard, so chained transitive merges (Nekozoku 52/55/57) cannot happen.
 *
 * Duplicate input gids are counted in [DedupeGroupingResult.duplicateRowCount]
 * and do not create extra members.
 *
 * Representative selection is two-level:
 * - inside one version chain (`chainKey`): prefer a member whose gid is the
 *   chain's `current_gid`; otherwise newest `posted`, then highest gid. Rating
 *   and pages are never used inside a chain.
 * - between chains: Chinese preference (when policy allows) > uncensored
 *   preference > rating > pages > posted > gid, evaluated on each chain's
 *   selected (latest) member; the winning chain's representative is returned.
 */
object DedupeGrouper {
    fun group(
        metas: List<DedupeGalleryMeta>,
        hashes: Map<Long, DedupeCoverHash> = emptyMap(),
        policy: DedupeRepresentativePolicy = DedupeRepresentativePolicy(),
    ): DedupeGroupingResult {
        // Parse every title once; the matcher reuses these signatures for all
        // O(n^2) pair checks.
        val signatures = HashMap<Long, DedupeTitleSignature>(metas.size)
        for (meta in metas) {
            if (!signatures.containsKey(meta.gid)) {
                signatures[meta.gid] = DedupeTitleParser.parse(meta.title, meta)
            }
        }

        val seenGids = HashSet<Long>()
        val groupMembers = ArrayList<MutableList<DedupeGalleryMeta>>()
        val reasons = LinkedHashMap<Long, DedupeMatchResult>()
        var duplicateRows = 0

        for (meta in metas) {
            if (!seenGids.add(meta.gid)) {
                duplicateRows++
                continue
            }
            var joined = false
            for (members in groupMembers) {
                val result = DedupeMatcher.joinGroup(meta, members, hashes, signatures)
                if (result.matched) {
                    members += meta
                    reasons[meta.gid] = result
                    joined = true
                    break
                }
            }
            if (!joined) {
                groupMembers += mutableListOf(meta)
                reasons[meta.gid] = DedupeMatcher.joinGroup(meta, emptyList(), hashes, signatures)
            }
        }

        val groups = ArrayList<DedupeGroupInfo>(groupMembers.size)
        val byGid = LinkedHashMap<Long, DedupeGroupInfo>()
        for (members in groupMembers) {
            val memberGids = members.map { it.gid }
            val info = DedupeGroupInfo(
                id = DedupeGroupInfo.autoId(memberGids),
                memberGids = memberGids,
                representativeGid = chooseRepresentative(members, policy) ?: memberGids.first(),
                manual = false,
            )
            groups += info
            for (gid in info.memberGids) byGid[gid] = info
        }
        return DedupeGroupingResult(
            groups = groups,
            groupByGid = byGid,
            duplicateRowCount = duplicateRows,
            matchReasons = reasons,
        )
    }

    /** Representative gid of [members], or null for an empty list. */
    fun chooseRepresentative(
        members: List<DedupeGalleryMeta>,
        policy: DedupeRepresentativePolicy = DedupeRepresentativePolicy(),
    ): Long? = chooseRepresentativeMeta(members, policy)?.gid

    /** Representative meta of [members], or null for an empty list. */
    fun chooseRepresentativeMeta(
        members: List<DedupeGalleryMeta>,
        policy: DedupeRepresentativePolicy = DedupeRepresentativePolicy(),
    ): DedupeGalleryMeta? {
        if (members.isEmpty()) return null
        val chains = LinkedHashMap<Long, MutableList<DedupeGalleryMeta>>()
        for (meta in members) {
            chains.getOrPut(meta.chainKey) { ArrayList() }.add(meta)
        }
        val chainRepresentatives = chains.values.map { chooseChainRepresentative(it) }
        return chainRepresentatives.maxWithOrNull(chainComparator(policy))
    }

    /**
     * Chain-internal representative: a member whose gid is one of the chain's
     * `current_gid` values, else newest `posted`, then highest gid.
     * Rating/pages/language are deliberately ignored here.
     */
    private fun chooseChainRepresentative(chain: List<DedupeGalleryMeta>): DedupeGalleryMeta {
        val currentTargets = chain.mapNotNull { it.currentGid }.toSet()
        val currentMembers = chain.filter { it.gid in currentTargets }
        val pool = if (currentMembers.isNotEmpty()) currentMembers else chain
        return pool.maxWithOrNull(
            compareBy<DedupeGalleryMeta> { it.posted }.thenBy { it.gid },
        ) ?: chain.first()
    }

    /** Higher is better: Chinese > uncensored > rating > pages > posted > gid. */
    private fun chainComparator(policy: DedupeRepresentativePolicy): Comparator<DedupeGalleryMeta> =
        compareBy<DedupeGalleryMeta> { if (policy.preferChinese && it.isChinese) 1 else 0 }
            .thenBy { if (policy.preferUncensored && it.isUncensored) 1 else 0 }
            .thenBy { it.rating }
            .thenBy { it.pages }
            .thenBy { it.posted }
            .thenBy { it.gid }
}
