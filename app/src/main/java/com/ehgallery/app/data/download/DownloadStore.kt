package com.ehgallery.app.data.download

import com.ehgallery.app.data.model.GalleryCategory
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Metadata for one offline-downloaded gallery.
 *
 * Stored as `meta.json` next to the downloaded page images under
 * `filesDir/downloads/<gid>_<safeToken>/`. Only page files listed in
 * [pageFiles] (and present on disk) are considered downloaded, so an
 * interrupted download can resume from where it stopped.
 */
@Serializable
data class DownloadMeta(
    val gid: Long,
    val token: String,
    val title: String = "",
    val thumbUrl: String = "",
    val category: GalleryCategory? = null,
    val totalPages: Int = 0,
    /** Zero-based page index -> file name inside `pages/`. */
    val pageFiles: Map<Int, String> = emptyMap(),
    val updatedAt: Long = 0L,
    /** True for a local-only import (copy of files selected through SAF). */
    val imported: Boolean = false,
    /** Stable identity used to skip re-importing the same folder/archive/images. */
    val importKey: String = "",
)

enum class DownloadStatus {
    /** No local pages for this gallery. */
    IDLE,

    /** A download job is running right now. */
    DOWNLOADING,

    /** Some pages are on disk, but not all (cancelled, failed or not finished). */
    PARTIAL,

    /** Every page of the gallery is on disk. */
    COMPLETED,
}

/** UI-facing download state for one gallery. Keyed by [downloadKey]. */
data class GalleryDownloadState(
    val gid: Long,
    val token: String,
    val status: DownloadStatus = DownloadStatus.IDLE,
    val title: String = "",
    /**
     * Gallery type remembered from [DownloadMeta.category] / the gallery
     * detail. Used by the downloads page for local title+category search; null
     * for metadata saved before the field existed.
     */
    val category: GalleryCategory? = null,
    val totalPages: Int = 0,
    val downloadedPages: Int = 0,
    val failedPages: Int = 0,
    val bytes: Long = 0L,
    val error: String? = null,
    /** Cover URL remembered from [DownloadMeta.thumbUrl]/the gallery detail. */
    val thumbUrl: String = "",
    /** Millisecond timestamp of the latest state/meta change (used for sorting). */
    val updatedAt: Long = 0L,
    /** True for a local-only import; clicking always opens the offline reader. */
    val imported: Boolean = false,
    /** Local first page used as the download-list cover for imported items. */
    val localCoverPath: String? = null,
) {
    val key: String get() = downloadKey(gid, token)
    val fraction: Float
        get() = if (totalPages <= 0) 0f else (downloadedPages.toFloat() / totalPages).coerceIn(0f, 1f)
    val isActive: Boolean get() = status == DownloadStatus.DOWNLOADING
    val hasDownload: Boolean get() = downloadedPages > 0
    val isComplete: Boolean get() = totalPages > 0 && downloadedPages >= totalPages
    /** Title to show in the downloads list; "本地下载" until metadata arrives. */
    val displayTitle: String get() = title.ifBlank { "本地下载" }
}

fun downloadKey(gid: Long, token: String): String = "$gid/$token"

/**
 * File-backed store for offline page images. Deliberately decoupled from
 * Android [android.content.Context] so it can be unit tested with a temporary
 * directory. All mutating calls are expected to run off the main thread except
 * for the small metadata cache reads used by the reader.
 */
class DownloadStore(private val rootDir: File) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val metas = ConcurrentHashMap<String, DownloadMeta>()

    init {
        loadExisting()
    }

    private fun loadExisting() {
        val dirs = rootDir.listFiles { file -> file.isDirectory } ?: return
        for (dir in dirs) {
            val metaFile = File(dir, META_FILE)
            if (!metaFile.isFile) continue
            val meta = runCatching {
                json.decodeFromString<DownloadMeta>(metaFile.readText())
            }.getOrNull() ?: continue
            // Drop entries whose page files are missing or empty (e.g. deleted
            // by the system or left behind by a crash).
            val valid = meta.pageFiles.filterValues { name ->
                val file = File(File(dir, PAGES_DIR), name)
                file.isFile && file.length() > 0
            }
            val normalized = meta.copy(pageFiles = valid, updatedAt = meta.updatedAt)
            if (normalized.gid != 0L && normalized.token.isNotBlank()) {
                metas[downloadKey(normalized.gid, normalized.token)] = normalized
            }
        }
    }

    fun meta(gid: Long, token: String): DownloadMeta? = metas[downloadKey(gid, token)]

    fun allMetas(): List<DownloadMeta> = metas.values.sortedByDescending { it.updatedAt }

    /** Absolute path of an already-downloaded page image, or null. */
    fun localImagePath(gid: Long, token: String, index: Int): String? {
        val meta = metas[downloadKey(gid, token)] ?: return null
        val name = meta.pageFiles[index] ?: return null
        val file = File(pagesDir(gid, token), name)
        return if (file.isFile && file.length() > 0) file.absolutePath else null
    }

    fun saveMeta(meta: DownloadMeta) {
        val dir = dirFor(meta.gid, meta.token).apply { mkdirs() }
        pagesDir(meta.gid, meta.token).mkdirs()
        val normalized = meta.copy(updatedAt = System.currentTimeMillis())
        val tmp = File(dir, "$META_FILE.tmp")
        tmp.writeText(json.encodeToString(normalized))
        val target = File(dir, META_FILE)
        replaceFile(tmp, target)
        metas[downloadKey(normalized.gid, normalized.token)] = normalized
    }

    /**
     * Writes raw page bytes atomically (temp file then rename) and returns the
     * stored file name. Any older file for the same page index is removed.
     */
    fun writePage(
        gid: Long,
        token: String,
        index: Int,
        bytes: ByteArray,
        extension: String,
    ): String {
        val dir = pagesDir(gid, token).apply { mkdirs() }
        val prefix = "page-" + index.toString().padStart(5, '0') + "."
        val name = prefix + sanitizeExtension(extension)
        val tmp = File(dir, "$name.tmp")
        tmp.writeBytes(bytes)
        val target = File(dir, name)
        // Remove stale files for this page index (e.g. a previous extension),
        // but never the temp file that is about to be renamed.
        dir.listFiles { file ->
            file.isFile &&
                file.name.startsWith(prefix) &&
                file.name != name &&
                !file.name.endsWith(".tmp")
        }
            ?.forEach { it.delete() }
        replaceFile(tmp, target)
        return name
    }

    fun dirSize(gid: Long, token: String): Long {
        val dir = dirFor(gid, token)
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    fun totalBytes(): Long = metas.keys.sumOf { key ->
        val meta = metas[key] ?: return@sumOf 0L
        dirSize(meta.gid, meta.token)
    }

    /** Deletes all files and metadata for one gallery. */
    fun delete(gid: Long, token: String): Boolean {
        metas.remove(downloadKey(gid, token))
        val dir = dirFor(gid, token)
        if (!dir.exists()) return true
        return runCatching { dir.deleteRecursively() }.getOrDefault(false)
    }

    fun deleteAll() {
        metas.clear()
        rootDir.listFiles()?.forEach { runCatching { it.deleteRecursively() } }
    }

    private fun dirFor(gid: Long, token: String): File {
        val safe = token.filter { it.isLetterOrDigit() || it == '_' || it == '-' }
            .take(48)
            .ifEmpty { "t" }
        return File(rootDir, "${gid}_$safe")
    }

    private fun pagesDir(gid: Long, token: String): File = File(dirFor(gid, token), PAGES_DIR)

    private fun replaceFile(tmp: File, target: File) {
        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }

    private fun sanitizeExtension(extension: String): String {
        val clean = extension.lowercase().filter { it.isLetterOrDigit() }.take(5)
        return clean.ifEmpty { "img" }
    }

    companion object {
        private const val META_FILE = "meta.json"
        private const val PAGES_DIR = "pages"
    }
}

/**
 * Detects a suitable file extension for downloaded image bytes. Correct
 * extensions matter for Coil (GIF/animated WebP decoders pick a MIME type from
 * the file name on some Android versions). Falls back to the URL suffix, then
 * to a generic `img` extension.
 */
internal fun imageExtension(bytes: ByteArray, url: String? = null): String {
    fun u(index: Int): Int = if (index < bytes.size) bytes[index].toInt() and 0xFF else -1
    fun startsWith(vararg values: Int): Boolean =
        bytes.size >= values.size && values.indices.all { u(it) == values[it] }

    if (startsWith(0x47, 0x49, 0x46, 0x38)) return "gif" // GIF8
    if (startsWith(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)) return "png"
    if (startsWith(0xFF, 0xD8, 0xFF)) return "jpg"
    if (startsWith(0x52, 0x49, 0x46, 0x46) &&
        u(8) == 0x57 && u(9) == 0x45 && u(10) == 0x42 && u(11) == 0x50
    ) {
        return "webp"
    }
    if (startsWith(0x42, 0x4D)) return "bmp"
    // ISO-BMFF: ....ftyp<brand>
    if (u(4) == 0x66 && u(5) == 0x74 && u(6) == 0x79 && u(7) == 0x70) {
        val brand = buildString {
            for (i in 8..11) {
                val c = u(i)
                if (c in 0x20..0x7E) append(c.toChar())
            }
        }.lowercase()
        if (brand.startsWith("avif") || brand.startsWith("avis")) return "avif"
        if (brand.startsWith("heic") || brand.startsWith("heix") || brand.startsWith("mif1")) return "heic"
    }
    val suffix = url?.substringBefore('?')?.substringBefore('#')
        ?.substringAfterLast('.', "")
        ?.lowercase()
        ?.takeIf { it in setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "avif", "heic") }
    return when (suffix) {
        "jpeg" -> "jpg"
        null -> "img"
        else -> suffix
    }
}
