package com.ehgallery.app.data.dedupe

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * File-backed, thread-safe dedupe store.
 *
 * The whole state is one JSON document ([DedupeStoreSnapshot]) stored at
 * `filesDir/dedupe_store.json` (app-private). Writes go to a temp file in the
 * same directory and are then atomically moved into place, so a crash mid-write
 * cannot leave a half-written store. A missing, empty or corrupt file behaves
 * as an empty cache; a newer `schemaVersion` is also treated as empty (never
 * misinterpret a future layout). Writes use UTF-8 and replace the old file.
 *
 * Pure Kotlin (java.io/java.nio only) so it can be unit tested on the JVM.
 * Every public method synchronizes on one lock. `update(transform)` is the
 * low-level mutation hook: the transform receives the current snapshot and
 * returns the next one; `memberships` is always rebuilt from `groups` (it is
 * derived state), `updatedAt` and `schemaVersion` are set by the store. If the
 * transform throws or the disk write fails, the in-memory state is unchanged
 * and the call returns false.
 *
 * Manual overrides: a group with `manual = true` is authoritative. Auto
 * grouping ([applyAutoGroups]) keeps manual groups and removes their members
 * from incoming auto groups; [putManualGroup] removes its members from every
 * other group (manual or auto). A manual split is represented by creating
 * manual groups for the split-out members; the next [applyAutoGroups] will
 * leave those members alone. [ManualOverride] entries are an audit map keyed
 * by manual group id (action/note are informational only).
 *
 * Cache clearing: [clearPublicCache] removes gdata metadata, cover hashes and
 * auto groups, while keeping manual groups/overrides, settings, blocked group
 * ids and the pause state. [clearEverything] resets the whole store to defaults.
 */
class DedupeStore(
    private val file: File,
    private val now: () -> Long = System::currentTimeMillis,
    private val groupingVersion: Int = DEDUPE_GROUPING_VERSION,
    private val schemaVersion: Int = DEDUPE_STORE_SCHEMA_VERSION,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val lock = Any()
    private var cached: DedupeStoreSnapshot? = null

    // ------------------------------------------------------------------ reads

    /** Current immutable snapshot. Treat the returned object as read-only. */
    fun snapshot(): DedupeStoreSnapshot = synchronized(lock) { currentLocked() }

    fun metaFor(gid: Long): DedupeGalleryMeta? = synchronized(lock) {
        currentLocked().metas[gid.toString()]
    }

    fun coverFor(gid: Long): DedupeCoverHash? = synchronized(lock) {
        currentLocked().coverHashes[gid.toString()]
    }

    fun groupFor(gid: Long): DedupeGroupInfo? = synchronized(lock) {
        val snap = currentLocked()
        val direct = snap.memberships[gid.toString()]?.let { snap.groups[it] }
        if (direct != null) {
            direct.toInfo()
        } else {
            // Fallback for a snapshot whose derived memberships were edited by hand.
            snap.groups.values.firstOrNull { gid in it.memberGids }?.toInfo()
        }
    }

    /** Metadata for the requested gids, in request order; missing gids are skipped. */
    fun metadataFor(gids: Collection<Long>): Map<Long, DedupeGalleryMeta> = synchronized(lock) {
        val snap = currentLocked()
        val out = LinkedHashMap<Long, DedupeGalleryMeta>()
        for (gid in gids) {
            snap.metas[gid.toString()]?.let { out[gid] = it }
        }
        out
    }

    fun groups(): List<DedupeGroupInfo> = synchronized(lock) {
        currentLocked().groups.values.map { it.toInfo() }
    }

    fun groupsById(): Map<String, DedupeGroupInfo> = synchronized(lock) {
        currentLocked().groups.mapValues { it.value.toInfo() }
    }

    /** gid -> group info for every member of every group. */
    fun groupsByGid(): Map<Long, DedupeGroupInfo> = synchronized(lock) {
        currentLocked().groupsByGid()
    }

    fun manualGroups(): List<DedupeGroupInfo> = synchronized(lock) {
        currentLocked().groups.values.filter { it.manual }.map { it.toInfo() }
    }

    fun blockedGroupIds(): Set<String> = synchronized(lock) { currentLocked().blockedGroupIds }

    fun isBlocked(groupId: String): Boolean = synchronized(lock) {
        groupId in currentLocked().blockedGroupIds
    }

    fun settings(): DedupeSettings = synchronized(lock) { currentLocked().settings }

    fun pauseUntil(): Long = synchronized(lock) { currentLocked().pauseUntilMs }

    fun pauseReason(): String = synchronized(lock) { currentLocked().pauseReason }

    fun pauseState(): Pair<Long, String> = synchronized(lock) {
        val snap = currentLocked()
        snap.pauseUntilMs to snap.pauseReason
    }

    /** True when [nowMs] is strictly before the persisted pause deadline. */
    fun isPaused(nowMs: Long = now()): Boolean = synchronized(lock) {
        val snap = currentLocked()
        snap.pauseUntilMs > 0L && nowMs < snap.pauseUntilMs
    }

    fun updatedAt(): Long = synchronized(lock) { currentLocked().updatedAt }

    // ------------------------------------------------------------- mutation

    /**
     * Applies [transform] to the current snapshot and persists the result.
     * Returns false (without changing memory) when the transform throws or the
     * disk write fails. `memberships`, `updatedAt` and `schemaVersion` are
     * maintained by the store.
     */
    fun update(transform: (DedupeStoreSnapshot) -> DedupeStoreSnapshot): Boolean = synchronized(lock) {
        val current = currentLocked()
        val transformed = runCatching { transform(current) }.getOrNull() ?: return false
        val next = normalize(
            transformed.copy(
                updatedAt = now(),
                schemaVersion = schemaVersion,
            ),
        )
        if (!persistLocked(next)) return false
        cached = next
        true
    }

    /**
     * Stores gdata metadata. Each entry gets `fetchedAt = fetchedAt` (or now
     * when the argument is negative). Entries with a non-positive gid or a
     * blank token are ignored. Expunged entries ARE stored (so the queue can
     * treat them as cached and the matcher can refuse them).
     */
    fun putMetadata(entries: Collection<DedupeGalleryMeta>, fetchedAt: Long = -1L): Boolean {
        if (entries.isEmpty()) return true
        val stamp = if (fetchedAt >= 0L) fetchedAt else now()
        val valid = entries.filter { it.gid > 0L && it.token.isNotBlank() }
        if (valid.isEmpty()) return true
        return update { snap ->
            val metas = LinkedHashMap(snap.metas)
            for (entry in valid) {
                metas[entry.gid.toString()] = entry.copy(fetchedAt = stamp)
            }
            snap.copy(metas = metas)
        }
    }

    fun putCoverHash(gid: Long, hash: DedupeCoverHash): Boolean {
        if (gid <= 0L) return false
        return update { snap ->
            snap.copy(coverHashes = snap.coverHashes + (gid.toString() to hash))
        }
    }

    fun putCoverHashes(hashes: Map<Long, DedupeCoverHash>): Boolean {
        val valid = hashes.filterKeys { it > 0L }
        if (valid.isEmpty()) return true
        return update { snap ->
            val keyed = LinkedHashMap(snap.coverHashes)
            for ((gid, hash) in valid) keyed[gid.toString()] = hash
            snap.copy(coverHashes = keyed)
        }
    }

    /**
     * Replaces the automatic groups with [groups].
     *
     * Manual groups and their overrides are preserved. Any gid belonging to a
     * manual group is stripped from the incoming auto groups; auto groups that
     * become empty are dropped. Incoming groups flagged `manual = true` are
     * ignored (use [putManualGroup]). Auto ids are kept when possible, with a
     * deterministic fallback if an id collides. Sets `groupingVersion` to the
     * store's current version.
     */
    fun applyAutoGroups(groups: List<DedupeGroupInfo>): Boolean = update { snap ->
        val manualRecords = snap.groups.values.filter { it.manual }
        val manualIds = manualRecords.map { it.id }.toSet()
        val manualMemberGids = manualRecords.flatMap { it.memberGids }.toSet()

        val autoRecords = ArrayList<DedupeGroupRecord>()
        val usedIds = HashSet<String>()
        val stamp = now()
        for (info in groups) {
            if (info.manual) continue
            val members = info.memberGids.distinct().filter { it > 0L && it !in manualMemberGids }
            if (members.isEmpty()) continue
            val baseId = info.id.ifBlank { DedupeGroupInfo.autoId(members) }
            var id = baseId
            if (id in manualIds || id in usedIds) id = DedupeGroupInfo.autoId(members)
            var suffix = 1
            while (id in manualIds || id in usedIds) {
                id = DedupeGroupInfo.autoId(members) + "#" + suffix
                suffix++
            }
            usedIds += id
            autoRecords += DedupeGroupRecord(
                id = id,
                memberGids = members,
                representativeGid = if (info.representativeGid in members) info.representativeGid else members.first(),
                manual = false,
                updatedAt = stamp,
            )
        }

        val newGroups = LinkedHashMap<String, DedupeGroupRecord>()
        for (record in manualRecords) newGroups[record.id] = record
        for (record in autoRecords) newGroups[record.id] = record
        snap.copy(
            groups = newGroups,
            manualOverrides = snap.manualOverrides.filterKeys { it in manualIds },
            groupingVersion = groupingVersion,
        )
    }

    /** Convenience overload for the result of [DedupeGrouper.group]. */
    fun applyAutoGroups(result: DedupeGroupingResult): Boolean = applyAutoGroups(result.groups)

    /**
     * Creates or replaces a manual group. Members are removed from every other
     * group (manual and auto); groups left empty disappear. The group id is
     * namespaced with `manual:` when not already; a blank id becomes
     * `manual:<smallest gid>`. [action]/[note] are stored in the audit map only.
     */
    fun putManualGroup(
        info: DedupeGroupInfo,
        action: String = ManualOverride.ACTION_MANUAL,
        note: String = "",
    ): Boolean {
        val members = info.memberGids.distinct().filter { it > 0L }
        if (members.isEmpty()) return false
        val memberSet = members.toSet()
        val stamp = now()
        return update { snap ->
            var id = info.id.trim()
            if (id.isEmpty()) id = DedupeGroupInfo.manualId((members.minOrNull() ?: 0L).toString())
            if (!id.startsWith(DedupeGroupInfo.MANUAL_PREFIX)) {
                id = DedupeGroupInfo.MANUAL_PREFIX + id
            }
            val representative = if (info.representativeGid in memberSet) info.representativeGid else members.first()

            val groups = LinkedHashMap<String, DedupeGroupRecord>()
            for ((key, record) in snap.groups) {
                if (key == id) continue
                val remaining = record.memberGids.filterNot { it in memberSet }
                if (remaining.isEmpty()) continue
                val rep = if (record.representativeGid in remaining) record.representativeGid else remaining.first()
                groups[key] = record.copy(
                    memberGids = remaining,
                    representativeGid = rep,
                    updatedAt = stamp,
                )
            }
            groups[id] = DedupeGroupRecord(
                id = id,
                memberGids = members,
                representativeGid = representative,
                manual = true,
                updatedAt = stamp,
            )

            val manualIds = groups.filterValues { it.manual }.keys
            val overrides = LinkedHashMap<String, ManualOverride>()
            for ((key, value) in snap.manualOverrides) {
                if (key in manualIds) overrides[key] = value
            }
            overrides[id] = ManualOverride(
                groupId = id,
                action = action,
                memberGids = members,
                representativeGid = representative,
                createdAt = stamp,
                note = note,
            )
            snap.copy(groups = groups, manualOverrides = overrides)
        }
    }

    /** Removes a manual group (and its audit record); its members become ungrouped until re-grouped. */
    fun removeManualGroup(groupId: String): Boolean = update { snap ->
        val record = snap.groups[groupId]
        if (record == null || !record.manual) {
            snap
        } else {
            snap.copy(
                groups = snap.groups - groupId,
                manualOverrides = snap.manualOverrides - groupId,
            )
        }
    }

    fun setBlocked(groupId: String, blocked: Boolean): Boolean {
        if (groupId.isBlank()) return false
        return update { snap ->
            snap.copy(
                blockedGroupIds = if (blocked) {
                    snap.blockedGroupIds + groupId
                } else {
                    snap.blockedGroupIds - groupId
                },
            )
        }
    }

    fun setSettings(settings: DedupeSettings): Boolean = update { snap ->
        snap.copy(settings = settings)
    }

    fun setPaused(untilMs: Long, reason: String): Boolean = update { snap ->
        snap.copy(pauseUntilMs = untilMs.coerceAtLeast(0L), pauseReason = reason)
    }

    fun clearPause(): Boolean = update { snap ->
        snap.copy(pauseUntilMs = 0L, pauseReason = "")
    }

    /**
     * Clears public caches (gdata metadata, cover hashes, auto groups) while
     * preserving manual groups/overrides, settings, blocked group ids and the
     * pause state.
     */
    fun clearPublicCache(): Boolean = update { snap ->
        val manual = snap.groups.filterValues { it.manual }
        val manualIds = manual.keys
        snap.copy(
            metas = emptyMap(),
            coverHashes = emptyMap(),
            groups = manual,
            manualOverrides = snap.manualOverrides.filterKeys { it in manualIds },
        )
    }

    /** Resets everything to defaults (settings, blocks, pause, manual groups, caches). */
    fun clearEverything(): Boolean = synchronized(lock) {
        val empty = DedupeStoreSnapshot(
            schemaVersion = schemaVersion,
            groupingVersion = groupingVersion,
            updatedAt = now(),
        )
        if (!persistLocked(empty)) return false
        cached = empty
        true
    }

    // ------------------------------------------------------------- internals

    private fun currentLocked(): DedupeStoreSnapshot {
        cached?.let { return it }
        val loaded = loadFromDiskLocked()
        cached = loaded
        return loaded
    }

    private fun emptySnapshotLocked(): DedupeStoreSnapshot = DedupeStoreSnapshot(
        schemaVersion = schemaVersion,
        groupingVersion = groupingVersion,
    )

    private fun loadFromDiskLocked(): DedupeStoreSnapshot {
        if (!file.isFile) return emptySnapshotLocked()
        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
        if (text.isNullOrBlank()) return emptySnapshotLocked()
        val decoded = runCatching { json.decodeFromString<DedupeStoreSnapshot>(text) }.getOrNull()
            ?: return emptySnapshotLocked()
        if (decoded.schemaVersion > schemaVersion) return emptySnapshotLocked()
        return normalize(decoded)
    }

    /**
     * Rebuilds derived state: group ids, representatives, disjoint memberships,
     * and the manual override audit map. Never changes `updatedAt`.
     */
    private fun normalize(snapshot: DedupeStoreSnapshot): DedupeStoreSnapshot {
        val groups = LinkedHashMap<String, DedupeGroupRecord>()
        for ((key, record) in snapshot.groups) {
            val id = key.ifBlank { record.id }
            if (id.isBlank()) continue
            val members = record.memberGids.distinct().filter { it > 0L }
            if (members.isEmpty()) continue
            val representative = if (record.representativeGid in members) {
                record.representativeGid
            } else {
                members.first()
            }
            groups[id] = record.copy(
                id = id,
                memberGids = members,
                representativeGid = representative,
            )
        }

        val overrides = LinkedHashMap<String, ManualOverride>()
        for ((id, record) in groups) {
            if (!record.manual) continue
            val existing = snapshot.manualOverrides[id]
            overrides[id] = if (existing != null) {
                existing.copy(
                    groupId = id,
                    memberGids = record.memberGids,
                    representativeGid = record.representativeGid,
                    createdAt = if (existing.createdAt > 0L) existing.createdAt else record.updatedAt,
                )
            } else {
                ManualOverride(
                    groupId = id,
                    action = ManualOverride.ACTION_MANUAL,
                    memberGids = record.memberGids,
                    representativeGid = record.representativeGid,
                    createdAt = record.updatedAt,
                )
            }
        }

        val memberships = LinkedHashMap<String, String>()
        for ((id, record) in groups) {
            for (gid in record.memberGids) memberships.putIfAbsent(gid.toString(), id)
        }

        return snapshot.copy(
            schemaVersion = schemaVersion,
            groups = groups,
            memberships = memberships,
            manualOverrides = overrides,
        )
    }

    /** Writes [snapshot] to `file` via temp file + atomic replace. Never throws. */
    private fun persistLocked(snapshot: DedupeStoreSnapshot): Boolean {
        return runCatching {
            val parent = file.parentFile
            if (parent != null && !parent.exists()) parent.mkdirs()
            val tmp = File(parent, "${file.name}.tmp")
            tmp.writeText(json.encodeToString(snapshot), Charsets.UTF_8)
            if (!replaceFile(tmp, file)) error("Unable to replace dedupe store")
        }.isSuccess
    }

    /** Returns true when [tmp] was moved/copied onto [target]; never throws. */
    private fun replaceFile(tmp: File, target: File): Boolean {
        val moved = runCatching {
            Files.move(
                tmp.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        }.isSuccess
        if (moved) return true
        // Some filesystems do not support an atomic replace; fall back to the
        // same delete-then-rename pattern used by RecommendationCache.
        runCatching { if (target.exists()) target.delete() }
        if (tmp.renameTo(target)) return true
        val copied = runCatching { tmp.copyTo(target, overwrite = true) }.isSuccess
        runCatching { if (tmp.exists()) tmp.delete() }
        return copied
    }

    companion object {
        /** Default file name inside the app's private files directory. */
        const val DEFAULT_FILE_NAME = "dedupe_store.json"

        /** Creates a store at `<directory>/dedupe_store.json`. */
        fun inDirectory(
            directory: File,
            now: () -> Long = System::currentTimeMillis,
            groupingVersion: Int = DEDUPE_GROUPING_VERSION,
            schemaVersion: Int = DEDUPE_STORE_SCHEMA_VERSION,
        ): DedupeStore = DedupeStore(
            file = File(directory, DEFAULT_FILE_NAME),
            now = now,
            groupingVersion = groupingVersion,
            schemaVersion = schemaVersion,
        )
    }
}
