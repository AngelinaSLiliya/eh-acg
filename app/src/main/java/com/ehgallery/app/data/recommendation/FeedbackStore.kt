package com.ehgallery.app.data.recommendation

import com.ehgallery.app.data.model.GalleryCategory
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.math.abs
import kotlin.math.min

/**
 * Local feedback store for the 1.2 recommendation engine.
 *
 * Persisted as plain JSON at `filesDir/feedback.json` (app-private), written
 * atomically (temp file + replace) and readable on the JVM for unit tests. It
 * holds **only** local, non-secret data:
 * - aggregated per-gid behavior: detail views, favorite events, reading
 *   progress, and a small normalized tag/category/rating snapshot used to map
 *   behavior onto tag space (no titles, notes, cookies or account secrets);
 * - "not interested" entries (gid + group key + known member gids + non-generic
 *   tags + timestamp), which can be undone;
 * - local tag preferences (LIKE / HIDE / weight), including entries imported
 *   read-only from My Tags;
 * - a monotonically increasing [profileVersion] used for recommendation cache
 *   compatibility.
 *
 * ## Account isolation
 * The caller passes an opaque account key (EhRepository derives it from the
 * logged-in account, e.g. `ipb_member_id`) via [activateAccount]. The key is
 * stored inside the file: a snapshot written for another account is never
 * applied. Switching accounts or logging out via [activateAccount] / [clear]
 * wipes all feedback (including tag preferences) and bumps [profileVersion], so
 * nothing leaks across accounts. The file never contains the key in plain
 * account-identifying form beyond the caller-provided opaque string.
 *
 * All public methods are thread-safe. [clock] is injectable for tests.
 */
class FeedbackStore(
    private val file: File,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val lock = Any()

    private var initialized = false
    private var loaded = false
    private var accountKeyValue: String = ""
    private var profileVersionValue: Long = 0L
    private var galleries: LinkedHashMap<Long, GalleryFeedback> = LinkedHashMap()
    private var notInterested: MutableList<NotInterestedEntry> = ArrayList()
    private var tagPreferences: LinkedHashMap<String, TagPreference> = LinkedHashMap()

    /** Current account namespace (empty before [activateAccount]). */
    val accountKey: String
        get() = synchronized(lock) {
            ensureLoaded()
            accountKeyValue
        }

    // ---------------------------------------------------------------------
    // Account lifecycle
    // ---------------------------------------------------------------------

    /**
     * Activates the store for [accountKey].
     *
     * - First call (process start): loads `feedback.json` only when it belongs
     *   to the same account; a file written for another account is discarded.
     * - Same account: no-op (data stays).
     * - Different account (switch / login as someone else): wipes all in-memory
     *   and on-disk feedback and bumps [profileVersion] so an old cached batch
     *   can never be shown for the new account.
     *
     * Call this whenever the login state is known; call [clear] on logout.
     */
    fun activateAccount(accountKey: String) = synchronized(lock) {
        val key = accountKey.trim()
        if (!initialized) {
            initialized = true
            accountKeyValue = key
            ensureLoaded()
            return
        }
        if (key == accountKeyValue) {
            ensureLoaded()
            return
        }
        wipeInternal()
        accountKeyValue = key
        loaded = true
    }

    /**
     * Clears all local recommendation feedback (galleries, not-interested
     * entries, tag preferences), deletes the file and bumps [profileVersion].
     * Used on logout and when switching accounts. Keeps the current account
     * namespace until the next [activateAccount].
     */
    fun clear() = synchronized(lock) {
        ensureLoaded()
        wipeInternal()
    }

    /** Clears only local tag preferences; history and not-interested entries stay. */
    fun clearTagPreferences() = synchronized(lock) {
        ensureLoaded()
        if (tagPreferences.isEmpty()) return
        tagPreferences.clear()
        profileVersionValue += 1
        persist(clock())
    }

    /** True when the current account has no feedback, preferences or dismissals. */
    fun isEmpty(): Boolean = synchronized(lock) {
        ensureLoaded()
        galleries.isEmpty() && notInterested.isEmpty() && tagPreferences.isEmpty()
    }

    /** Current profile version (increments on every mutation and clear). */
    fun profileVersion(): Long = synchronized(lock) {
        ensureLoaded()
        profileVersionValue
    }

    // ---------------------------------------------------------------------
    // Snapshot
    // ---------------------------------------------------------------------

    /**
     * Returns a consistent copy of the current account's feedback. Expired
     * not-interested entries (older than [NOT_INTERESTED_TTL_MS]) are pruned
     * from memory here; the file is rewritten on the next mutation.
     */
    fun snapshot(): FeedbackSnapshot = synchronized(lock) {
        ensureLoaded()
        prune(clock())
        buildSnapshot(updatedAt = clock())
    }

    // ---------------------------------------------------------------------
    // Behavior events
    // ---------------------------------------------------------------------

    /**
     * Records a detail-page open. [viewDays] saturates per day (UTC) and is
     * capped at [MAX_STORED_VIEW_DAYS]; the profile uses at most 3 days.
     */
    fun recordDetailView(
        gid: Long,
        tags: List<String> = emptyList(),
        category: GalleryCategory? = null,
        rating: Double? = null,
        at: Long = clock(),
    ): GalleryFeedback = synchronized(lock) {
        ensureLoaded()
        val existing = galleries[gid] ?: GalleryFeedback(gid = gid)
        val sameDay = existing.viewedAt != null && sameUtcDay(existing.viewedAt, at)
        val viewDays = if (sameDay) {
            existing.viewDays
        } else {
            min(existing.viewDays + 1, MAX_STORED_VIEW_DAYS)
        }
        val updated = existing.copy(
            viewedAt = maxOf(existing.viewedAt ?: 0L, at),
            viewDays = viewDays,
            tags = if (tags.isNotEmpty()) cleanTags(tags) else existing.tags,
            category = category ?: existing.category,
            rating = rating ?: existing.rating,
        )
        galleries[gid] = updated
        prune(at)
        profileVersionValue += 1
        persist(at)
        updated
    }

    /**
     * Records a favorite / unfavorite event. `favorited = true` sets the
     * favorite state and [GalleryFeedback.favoritedAt]; `false` clears them but
     * keeps the event count. A non-empty [tags] snapshot replaces the stored one.
     */
    fun recordFavorite(
        gid: Long,
        favorited: Boolean,
        tags: List<String> = emptyList(),
        category: GalleryCategory? = null,
        rating: Double? = null,
        at: Long = clock(),
    ): GalleryFeedback = synchronized(lock) {
        ensureLoaded()
        val existing = galleries[gid] ?: GalleryFeedback(gid = gid)
        val updated = if (favorited) {
            existing.copy(
                favorite = true,
                favoritedAt = at,
                favoriteEvents = existing.favoriteEvents + 1,
                tags = if (tags.isNotEmpty()) cleanTags(tags) else existing.tags,
                category = category ?: existing.category,
                rating = rating ?: existing.rating,
            )
        } else {
            existing.copy(
                favorite = false,
                favoritedAt = null,
                favoriteEvents = existing.favoriteEvents + 1,
                tags = if (tags.isNotEmpty()) cleanTags(tags) else existing.tags,
                category = category ?: existing.category,
                rating = rating ?: existing.rating,
            )
        }
        galleries[gid] = updated
        prune(at)
        profileVersionValue += 1
        persist(at)
        updated
    }

    /**
     * Records reading progress for [gid]. [page] is the zero-based current page
     * and [total] the page count. Progress is `(page + 1) / total`; reaching the
     * last page sets [GalleryFeedback.completedAt] once. [maxProgress] only
     * ever grows.
     */
    fun recordReadingProgress(
        gid: Long,
        page: Int,
        total: Int,
        tags: List<String> = emptyList(),
        category: GalleryCategory? = null,
        rating: Double? = null,
        at: Long = clock(),
    ): GalleryFeedback = synchronized(lock) {
        ensureLoaded()
        val existing = galleries[gid] ?: GalleryFeedback(gid = gid)
        val safeTotal = total.coerceAtLeast(0)
        val safePage = page.coerceAtLeast(0)
        val progress = if (safeTotal > 0) {
            ((safePage + 1).toDouble() / safeTotal.toDouble()).coerceIn(0.0, 1.0)
        } else {
            0.0
        }
        val reachedEnd = safeTotal > 0 && safePage + 1 >= safeTotal
        val updated = existing.copy(
            lastReadAt = maxOf(existing.lastReadAt ?: 0L, at),
            lastReadPage = safePage,
            lastReadTotal = safeTotal,
            maxProgress = maxOf(existing.maxProgress, progress),
            completedAt = existing.completedAt ?: if (reachedEnd) at else null,
            tags = if (tags.isNotEmpty()) cleanTags(tags) else existing.tags,
            category = category ?: existing.category,
            rating = rating ?: existing.rating,
        )
        galleries[gid] = updated
        prune(at)
        profileVersionValue += 1
        persist(at)
        updated
    }

    // ---------------------------------------------------------------------
    // Not interested
    // ---------------------------------------------------------------------

    /**
     * Records "not interested" for the whole group of [gid].
     *
     * [groupKey] should be the group key from the batch (`RecommendedGallery.groupKey`);
     * [memberGids] should contain every known member gid of the group (the UI /
     * repository has the batch's `groupMemberGids`), so the entire group is
     * hidden now and excluded on the next generation. [tags] are the gallery's
     * normalized tags; the engine down-weights only the non-generic ones.
     *
     * Re-dismissing a gid or any group member replaces the previous entry.
     * Returns the stored entry so the caller can undo it (Snackbar).
     */
    fun recordNotInterested(
        gid: Long,
        groupKey: String = "",
        memberGids: List<Long> = emptyList(),
        tags: List<String> = emptyList(),
        at: Long = clock(),
    ): NotInterestedEntry = synchronized(lock) {
        ensureLoaded()
        val entry = NotInterestedEntry(
            gid = gid,
            groupKey = groupKey.trim(),
            memberGids = (memberGids + gid).distinct().sorted(),
            tags = cleanTags(tags).filter { !TagPriors.isIgnoredTag(it) },
            createdAt = at,
        )
        val entryGids = entry.allGids
        notInterested.removeAll { old ->
            old.gid == entry.gid ||
                old.effectiveGroupKey == entry.effectiveGroupKey ||
                old.allGids.any { it in entryGids }
        }
        notInterested += entry
        prune(at)
        profileVersionValue += 1
        persist(at)
        entry
    }

    /**
     * Undoes exactly the dismissal returned by [recordNotInterested]. Returns
     * true when an entry was removed.
     */
    fun undoNotInterested(entry: NotInterestedEntry): Boolean = synchronized(lock) {
        ensureLoaded()
        val removed = notInterested.removeAll { old ->
            old.gid == entry.gid &&
                old.effectiveGroupKey == entry.effectiveGroupKey &&
                old.createdAt == entry.createdAt
        }
        if (removed) {
            profileVersionValue += 1
            persist(clock())
        }
        removed
    }

    /**
     * Undoes dismissals for [gid] (any entry hiding it as a member) and/or the
     * group with [groupKey]. Returns true when at least one entry was removed.
     */
    fun undoNotInterested(gid: Long, groupKey: String = ""): Boolean = synchronized(lock) {
        ensureLoaded()
        val key = groupKey.trim()
        val removed = notInterested.removeAll { old ->
            old.gid == gid ||
                gid in old.allGids ||
                (key.isNotEmpty() && old.effectiveGroupKey == key)
        }
        if (removed) {
            profileVersionValue += 1
            persist(clock())
        }
        removed
    }

    /** True when [gid] (or its [groupKey]) is currently marked not interested. */
    fun isNotInterested(gid: Long, groupKey: String = ""): Boolean = synchronized(lock) {
        ensureLoaded()
        val key = groupKey.trim()
        notInterested.any { entry ->
            gid in entry.allGids || (key.isNotEmpty() && entry.effectiveGroupKey == key)
        }
    }

    /** Current not-interested entries in insertion order. */
    fun notInterestedEntries(): List<NotInterestedEntry> = synchronized(lock) {
        ensureLoaded()
        prune(clock())
        notInterested.toList()
    }

    // ---------------------------------------------------------------------
    // Tag preferences
    // ---------------------------------------------------------------------

    /**
     * Sets (or clears, with [TagPreferenceState.NORMAL]) a local tag preference.
     *
     * [weight] is optional; LIKE defaults to +2.0, HIDE to -2.0 and the absolute
     * value is clamped to 0.5..3.0. NORMAL removes the preference and returns
     * null. Ignored namespaces (`language`, `reclass`, `temp`) and the AI tag
     * are rejected (return null) because they never take part in scoring.
     */
    fun setTagPreference(
        fullName: String,
        state: TagPreferenceState,
        weight: Double? = null,
        source: TagPreferenceSource = TagPreferenceSource.LOCAL,
        at: Long = clock(),
    ): TagPreference? = synchronized(lock) {
        ensureLoaded()
        val normalized = TagPriors.normalizeFullName(fullName) ?: return null
        if (TagPriors.isIgnoredTag(normalized) || TagPriors.isAiTag(normalized)) return null
        if (state == TagPreferenceState.NORMAL) {
            val removed = tagPreferences.remove(normalized)
            if (removed != null) {
                profileVersionValue += 1
                persist(at)
            }
            return null
        }
        val preference = TagPreference(
            fullName = normalized,
            state = state,
            weight = effectivePreferenceWeight(state, weight),
            source = source,
            updatedAt = at,
        )
        tagPreferences[normalized] = preference
        prune(at)
        profileVersionValue += 1
        persist(at)
        preference
    }

    /** Removes a tag preference; true when one existed. */
    fun removeTagPreference(fullName: String): Boolean = synchronized(lock) {
        ensureLoaded()
        val normalized = TagPriors.normalizeFullName(fullName) ?: return false
        val removed = tagPreferences.remove(normalized)
        if (removed != null) {
            profileVersionValue += 1
            persist(clock())
        }
        removed != null
    }

    /** One preference by full name, or null. */
    fun tagPreference(fullName: String): TagPreference? = synchronized(lock) {
        ensureLoaded()
        val normalized = TagPriors.normalizeFullName(fullName) ?: return null
        tagPreferences[normalized]
    }

    /** All tag preferences, sorted by fullName. */
    fun tagPreferences(): List<TagPreference> = synchronized(lock) {
        ensureLoaded()
        tagPreferences.values.sortedBy { it.fullName }
    }

    /** Alias kept for callers that think in terms of exporting weights. */
    fun exportTagPreferences(): List<TagPreference> = tagPreferences()

    /**
     * Applies a read-only My Tags import.
     *
     * All previous [TagPreferenceSource.MY_TAGS] entries are dropped first, so a
     * re-import mirrors the site's current state. Locally-defined preferences
     * ([TagPreferenceSource.LOCAL]) are kept unless the import defines the same
     * tag, in which case the imported value overwrites it. Returns the number of
     * imported preferences. Invalid / ignored / AI tags are skipped.
     */
    fun importMyTags(
        preferences: List<TagPreference>,
        at: Long = clock(),
    ): Int = synchronized(lock) {
        ensureLoaded()
        val iterator = tagPreferences.entries.iterator()
        while (iterator.hasNext()) {
            if (iterator.next().value.source == TagPreferenceSource.MY_TAGS) iterator.remove()
        }
        var imported = 0
        for (preference in preferences) {
            val normalized = TagPriors.normalizeFullName(preference.fullName) ?: continue
            if (TagPriors.isIgnoredTag(normalized) || TagPriors.isAiTag(normalized)) continue
            if (preference.state == TagPreferenceState.NORMAL) continue
            tagPreferences[normalized] = TagPreference(
                fullName = normalized,
                state = preference.state,
                weight = effectivePreferenceWeight(preference.state, preference.weight),
                source = TagPreferenceSource.MY_TAGS,
                updatedAt = at,
            )
            imported++
        }
        prune(at)
        profileVersionValue += 1
        persist(at)
        imported
    }

    // ---------------------------------------------------------------------
    // Internals
    // ---------------------------------------------------------------------

    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        if (!file.isFile) return
        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
        if (text.isNullOrBlank()) return
        val snapshot = runCatching {
            json.decodeFromString<FeedbackSnapshot>(text)
        }.getOrNull() ?: return
        if (snapshot.accountKey != accountKeyValue) {
            // Stale file from another account (or an unattributed legacy file):
            // never apply it, and remove it so it cannot be picked up later.
            deleteFiles()
            return
        }
        galleries = LinkedHashMap<Long, GalleryFeedback>().apply {
            for (gallery in snapshot.galleries) put(gallery.gid, gallery)
        }
        notInterested = snapshot.notInterested.toMutableList()
        tagPreferences = LinkedHashMap<String, TagPreference>().apply {
            for (preference in snapshot.tagPreferences) put(preference.fullName, preference)
        }
        profileVersionValue = maxOf(profileVersionValue, snapshot.profileVersion)
        prune(clock())
    }

    private fun wipeInternal() {
        galleries.clear()
        notInterested.clear()
        tagPreferences.clear()
        profileVersionValue += 1
        deleteFiles()
    }

    private fun buildSnapshot(updatedAt: Long): FeedbackSnapshot = FeedbackSnapshot(
        accountKey = accountKeyValue,
        profileVersion = profileVersionValue,
        galleries = galleries.values.toList(),
        notInterested = notInterested.toList(),
        tagPreferences = tagPreferences.values.toList(),
        updatedAt = updatedAt,
    )

    private fun persist(updatedAt: Long) {
        val snapshot = buildSnapshot(updatedAt)
        runCatching {
            val parent = file.parentFile
            if (parent != null && !parent.exists()) parent.mkdirs()
            val tmp = File(parent, "${file.name}.tmp")
            tmp.writeText(json.encodeToString(snapshot), Charsets.UTF_8)
            if (!replaceFile(tmp, file)) error("Unable to replace feedback store")
        }
    }

    private fun deleteFiles() {
        runCatching { if (file.exists()) file.delete() }
        runCatching {
            val tmp = File(file.parentFile, "${file.name}.tmp")
            if (tmp.exists()) tmp.delete()
        }
    }

    /** Drops expired / excess entries so the file cannot grow without bound. */
    private fun prune(now: Long) {
        if (notInterested.isNotEmpty()) {
            notInterested.removeAll { now - it.createdAt > NOT_INTERESTED_TTL_MS }
            if (notInterested.size > MAX_NOT_INTERESTED) {
                notInterested = notInterested
                    .sortedBy { it.createdAt }
                    .takeLast(MAX_NOT_INTERESTED)
                    .toMutableList()
            }
        }
        if (galleries.size > MAX_GALLERIES) {
            val keep = galleries.values
                .sortedByDescending { it.lastActivityAt }
                .take(MAX_GALLERIES)
            galleries = LinkedHashMap<Long, GalleryFeedback>().apply {
                for (gallery in keep) put(gallery.gid, gallery)
            }
        }
        if (tagPreferences.size > MAX_TAG_PREFERENCES) {
            val keep = tagPreferences.values
                .sortedByDescending { it.updatedAt }
                .take(MAX_TAG_PREFERENCES)
            tagPreferences = LinkedHashMap<String, TagPreference>().apply {
                for (preference in keep) put(preference.fullName, preference)
            }
        }
    }

    /**
     * Normalizes a tag snapshot for storage: lowercase `ns:name`, de-duplicated,
     * `reclass`/`temp` and the AI tag dropped. `language:*` is kept because the
     * profile uses it for the language affinity; scoring ignores it.
     */
    private fun cleanTags(tags: List<String>): List<String> {
        val out = LinkedHashSet<String>()
        for (raw in tags) {
            val fullName = TagPriors.normalizeFullName(raw) ?: continue
            if (fullName.startsWith("reclass:") || fullName.startsWith("temp:")) continue
            if (TagPriors.isAiTag(fullName)) continue
            out += fullName
        }
        return out.toList()
    }

    private fun effectivePreferenceWeight(state: TagPreferenceState, weight: Double?): Double =
        when (state) {
            TagPreferenceState.LIKE -> {
                val raw = weight?.takeIf { it != 0.0 }?.let { abs(it) } ?: DEFAULT_LIKE_WEIGHT
                raw.coerceIn(MIN_PREFERENCE_WEIGHT, MAX_PREFERENCE_WEIGHT)
            }
            TagPreferenceState.HIDE -> {
                val raw = weight?.takeIf { it != 0.0 }?.let { abs(it) } ?: DEFAULT_HIDE_WEIGHT
                -raw.coerceIn(MIN_PREFERENCE_WEIGHT, MAX_PREFERENCE_WEIGHT)
            }
            TagPreferenceState.NORMAL -> 0.0
        }

    private fun sameUtcDay(a: Long, b: Long): Boolean =
        Math.floorDiv(a, DAY_MS) == Math.floorDiv(b, DAY_MS)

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
        // same delete-then-rename pattern used by the download store.
        runCatching { if (target.exists()) target.delete() }
        if (tmp.renameTo(target)) return true
        val copied = runCatching { tmp.copyTo(target, overwrite = true) }.isSuccess
        runCatching { if (tmp.exists()) tmp.delete() }
        return copied
    }

    companion object {
        const val MAX_GALLERIES = 3000
        const val MAX_NOT_INTERESTED = 500
        const val MAX_TAG_PREFERENCES = 500
        const val MAX_STORED_VIEW_DAYS = 10
        const val NOT_INTERESTED_TTL_MS = 180L * 24L * 3600L * 1000L
        const val MIN_PREFERENCE_WEIGHT = 0.5
        const val MAX_PREFERENCE_WEIGHT = 3.0
        const val DEFAULT_LIKE_WEIGHT = 2.0
        const val DEFAULT_HIDE_WEIGHT = 2.0
        private const val DAY_MS = 24L * 3600L * 1000L
    }
}
