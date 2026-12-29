package com.ehgallery.app.data.recommendation

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * File-backed cache for the last generated recommendation batch.
 *
 * Stored as plain JSON at `filesDir/recommendation_cache.json` (app-private).
 * The batch only holds gallery metadata, tags and scores derived from the
 * favorites; it contains no favorite notes, credentials or account identifiers.
 * Writes go to a temp file in the same directory first and are then moved into
 * place, so a crash mid-write cannot leave a half-written cache. A missing,
 * empty or corrupt file simply behaves as "no cache" (null).
 *
 * Pure Kotlin (java.io only) so it can be unit tested on the JVM. Thread-safe
 * for concurrent reads/writes/clears.
 *
 * 1.2: the batch records [RecommendationBatch.algorithmVersion] and
 * [RecommendationBatch.groupingVersion]. [isCompatible] reports whether a
 * decoded batch was produced by the current engine and grouping contract; old
 * 1.1.x caches decode with legacy defaults (algorithmVersion = 1,
 * groupingVersion = 0) and are therefore incompatible, so the UI / repository
 * regenerates once instead of rendering stale 1.1 rankings. Schema additions
 * are additive with defaults; unknown old fields (`sampleSize`,
 * `samplingMode`) are ignored by `ignoreUnknownKeys`.
 */
class RecommendationCache(private val file: File) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val lock = Any()

    /** Returns the cached batch, or null when missing/corrupt/unreadable. */
    fun load(): RecommendationBatch? = synchronized(lock) {
        if (!file.isFile) return null
        return runCatching {
            val text = file.readText(Charsets.UTF_8)
            if (text.isBlank()) return null
            json.decodeFromString<RecommendationBatch>(text)
        }.getOrNull()
    }

    /**
     * True when [batch] was produced by the current algorithm and grouping
     * version. Settings compatibility (chineseOnly / allowAi / includeFavorited)
     * and the 24h TTL stay with the UI/repository.
     */
    fun isCompatible(batch: RecommendationBatch): Boolean =
        batch.algorithmVersion == RecommendationEngine.ALGORITHM_VERSION &&
            batch.groupingVersion == RecommendationEngine.GROUPING_VERSION

    /**
     * Convenience for the repository/UI: returns the cached batch only when it
     * is compatible with the current engine (see [isCompatible]); otherwise
     * null. A stale 1.1.x cache is left on disk until the next [save]/[clear].
     */
    fun loadCompatible(): RecommendationBatch? {
        val batch = load() ?: return null
        return if (isCompatible(batch)) batch else null
    }

    /** Atomically writes [batch]; returns false on I/O failure (never throws). */
    fun save(batch: RecommendationBatch): Boolean = synchronized(lock) {
        return runCatching {
            val parent = file.parentFile
            if (parent != null && !parent.exists()) parent.mkdirs()
            val tmp = File(parent, "${file.name}.tmp")
            tmp.writeText(json.encodeToString(batch.withoutFavoriteNotes()), Charsets.UTF_8)
            if (!replaceFile(tmp, file)) error("Unable to replace recommendation cache")
        }.isSuccess
    }

    /** Removes the cache file and any leftover temp file. Never throws. */
    fun clear() {
        synchronized(lock) {
            runCatching { if (file.exists()) file.delete() }
            runCatching {
                val tmp = File(file.parentFile, "${file.name}.tmp")
                if (tmp.exists()) tmp.delete()
            }
        }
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
        // same delete-then-rename pattern used by the download store.
        runCatching { if (target.exists()) target.delete() }
        if (tmp.renameTo(target)) return true
        val copied = runCatching { tmp.copyTo(target, overwrite = true) }.isSuccess
        runCatching { if (tmp.exists()) tmp.delete() }
        return copied
    }

    /**
     * Favorite notes are private annotations and are never needed to render the
     * recommendation feed, so they are stripped before anything is written to
     * disk (search results normally have none, but never rely on that).
     */
    private fun RecommendationBatch.withoutFavoriteNotes(): RecommendationBatch {
        if (items.none { it.gallery.favoriteNote != null }) return this
        return copy(
            items = items.map { item ->
                if (item.gallery.favoriteNote == null) {
                    item
                } else {
                    item.copy(gallery = item.gallery.copy(favoriteNote = null))
                }
            },
        )
    }
}
