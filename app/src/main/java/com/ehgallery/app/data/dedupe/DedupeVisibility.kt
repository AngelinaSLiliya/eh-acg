package com.ehgallery.app.data.dedupe

import com.ehgallery.app.data.model.GalleryItem

/**
 * One display row after dedupe planning. [item] is the original list item
 * (never replaced or reordered by the planner). [versionCount] is the total
 * number of known group members (>= 1); [hasPendingMerge] is true when the row
 * is an ever-visible duplicate that is deliberately kept this round and will
 * be merged on the next refresh.
 */
data class DedupeDisplayItem<T>(
    val item: T,
    val gid: Long,
    val groupId: String?,
    val versionCount: Int,
    val hasPendingMerge: Boolean,
) {
    val isMultiVersion: Boolean get() = versionCount > 1
}

/**
 * Result of [DedupeVisibilityPlanner.plan].
 *
 * [hiddenCount] is the footer "已折叠 N 项" number: duplicate rows removed now
 * plus group members hidden now. Rows kept with [DedupeDisplayItem.hasPendingMerge]
 * are NOT included in [hiddenCount] (they disappear on the next refresh).
 * [pendingMergeCount] counts those kept-pending rows for diagnostics/UI.
 */
data class DedupeDisplayPlan<T>(
    val items: List<DedupeDisplayItem<T>>,
    val hiddenCount: Int = 0,
    val pendingMergeCount: Int = 0,
    val duplicateRowCount: Int = 0,
) {
    /** Alias used by some UI code: the rows to render. */
    val displayItems: List<DedupeDisplayItem<T>> get() = items

    val visibleCount: Int get() = items.size
    val hasHidden: Boolean get() = hiddenCount > 0
    val hasPendingMerge: Boolean get() = pendingMergeCount > 0
}

/**
 * Pure async-folding planner (user-confirmed rule ④).
 *
 * Rules:
 * - Exact duplicate gids (same gid appears more than once) are ALWAYS removed
 *   and counted (first occurrence wins).
 * - For a multi-member group:
 *   - [mergeEverVisible] = true (the "next refresh" pass): keep only the
 *     representative (or the first loaded member if the representative is not
 *     loaded); everything else is hidden and counted.
 *   - otherwise, if any LOADED member of the group is in [everVisibleGids]:
 *     keep all loaded ever-visible members in their original order, each with
 *     versionCount = total group size and hasPendingMerge = true; hide the
 *     other loaded members and count them.
 *   - otherwise (no loaded member has ever been visible): keep only the
 *     representative (fallback: first loaded member), versionCount = total
 *     group size, hasPendingMerge = false; hide the rest and count them.
 * - Ungrouped items and single-member groups pass through with
 *   versionCount = 1. A single-member group keeps its groupId; ungrouped items
 *   have groupId = null.
 *
 * The caller is responsible for adding the currently on-screen gids to
 * [everVisibleGids] BEFORE calling [plan] (everVisible = ever entered the
 * screen, not just currently visible). An ever-visible gid that is not loaded
 * in [items] cannot be kept, so the group falls back to the "none visible"
 * branch instead of dropping the whole group.
 *
 * The planner never triggers load-more and never mutates [items].
 */
object DedupeVisibilityPlanner {
    fun plan(
        items: List<GalleryItem>,
        groupsByGid: Map<Long, DedupeGroupInfo>,
        everVisibleGids: Set<Long>,
        mergeEverVisible: Boolean = false,
    ): DedupeDisplayPlan<GalleryItem> {
        if (items.isEmpty()) return DedupeDisplayPlan(emptyList())

        // 1. exact duplicate gid rows: always removed (first occurrence wins).
        val seenGids = HashSet<Long>(items.size)
        val uniqueItems = ArrayList<GalleryItem>(items.size)
        var duplicateRows = 0
        for (item in items) {
            if (seenGids.add(item.gid)) uniqueItems += item else duplicateRows++
        }

        // 2. collect loaded members of multi-member groups.
        val loadedByGroup = LinkedHashMap<String, MutableList<GalleryItem>>()
        val infoById = HashMap<String, DedupeGroupInfo>()
        for (item in uniqueItems) {
            val info = groupsByGid[item.gid] ?: continue
            if (info.memberGids.size <= 1) continue
            loadedByGroup.getOrPut(info.id) { ArrayList() }.add(item)
            infoById[info.id] = info
        }

        data class Keep(val groupId: String, val versionCount: Int, val pending: Boolean)

        val keep = HashMap<Long, Keep>()
        var hiddenCount = duplicateRows
        var pendingMergeCount = 0

        for ((groupId, loaded) in loadedByGroup) {
            val info = infoById.getValue(groupId)
            val versionCount = maxOf(info.memberGids.size, loaded.size, 1)
            val loadedGids = loaded.mapTo(HashSet(loaded.size)) { it.gid }
            val representativeGid = if (info.representativeGid in loadedGids) {
                info.representativeGid
            } else {
                loaded.first().gid
            }
            val everVisibleLoaded = loaded.filter { it.gid in everVisibleGids }

            if (mergeEverVisible) {
                // Refresh pass: merge everything to the representative.
                keep[representativeGid] = Keep(groupId, versionCount, pending = false)
                hiddenCount += loaded.size - 1
            } else if (everVisibleLoaded.isNotEmpty()) {
                // On-screen / already-seen duplicates: keep the cards, add badge.
                for (item in everVisibleLoaded) {
                    keep[item.gid] = Keep(groupId, versionCount, pending = true)
                    pendingMergeCount++
                }
                hiddenCount += loaded.size - everVisibleLoaded.size
            } else {
                // Never seen: fold to the representative (fallback: first loaded).
                keep[representativeGid] = Keep(groupId, versionCount, pending = false)
                hiddenCount += loaded.size - 1
            }
        }

        // 3. emit in original order.
        val out = ArrayList<DedupeDisplayItem<GalleryItem>>(uniqueItems.size)
        for (item in uniqueItems) {
            val kept = keep[item.gid]
            if (kept != null) {
                out += DedupeDisplayItem(
                    item = item,
                    gid = item.gid,
                    groupId = kept.groupId,
                    versionCount = kept.versionCount,
                    hasPendingMerge = kept.pending,
                )
                continue
            }
            val info = groupsByGid[item.gid]
            if (info != null && info.memberGids.size > 1) {
                // Hidden group member; already counted in hiddenCount.
                continue
            }
            // Ungrouped or single-member group: pass through untouched.
            out += DedupeDisplayItem(
                item = item,
                gid = item.gid,
                groupId = info?.id,
                versionCount = 1,
                hasPendingMerge = false,
            )
        }

        return DedupeDisplayPlan(
            items = out,
            hiddenCount = hiddenCount,
            pendingMergeCount = pendingMergeCount,
            duplicateRowCount = duplicateRows,
        )
    }
}
