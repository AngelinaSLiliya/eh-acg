package com.ehgallery.app.data.download

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipInputStream

/** A child entry returned by an [ImportTree] provider (SAF or a unit-test file tree). */
data class ImportEntry(
    val id: String,
    val name: String,
    val isDirectory: Boolean,
    val size: Long = -1L,
    val mime: String = "",
)

/** Minimal directory-tree abstraction over Android's Storage Access Framework. */
interface ImportTree {
    fun children(directoryId: String): List<ImportEntry>
    fun open(documentId: String): InputStream
    fun displayName(documentId: String): String
}

data class ImportProgress(
    val processed: Int = 0,
    val imported: Int = 0,
    val skipped: Int = 0,
    val failed: Int = 0,
    val currentTitle: String = "",
    val currentPage: Int = 0,
    val currentPages: Int = 0,
)

data class ImportSummary(
    val imported: Int = 0,
    val skipped: Int = 0,
    val failed: Int = 0,
    val cancelled: Boolean = false,
    val error: String? = null,
    val failedTitles: List<String> = emptyList(),
)

data class ComicInfoMetadata(
    val title: String?,
    val gid: Long?,
    val token: String?,
)

data class SpiderInfoMetadata(
    val gid: Long?,
    val token: String?,
)

/** One loose image selected through the system document picker. */
class ImportPageSpec(
    val id: String,
    val name: String,
    val size: Long = -1L,
    private val opener: () -> InputStream?,
) {
    fun open(): InputStream = opener() ?: throw IOException("无法读取 $name")
}

interface ImportCandidate {
    val title: String
    val importKey: String
    val pageCount: Int

    /**
     * Copies every page into the store, returning zero-based page index -> stored
     * file name. Implementations must not leave partial pages behind on failure;
     * [LocalImportRunner] also deletes the gallery directory on any error.
     */
    suspend fun importPages(
        store: DownloadStore,
        gid: Long,
        token: String,
        onPage: (copied: Int, total: Int) -> Unit,
    ): Map<Int, String>
}

class TreeImportCandidate(
    override val title: String,
    override val importKey: String,
    private val pages: List<ImportEntry>,
    private val tree: ImportTree,
) : ImportCandidate {
    override val pageCount: Int get() = pages.size

    override suspend fun importPages(
        store: DownloadStore,
        gid: Long,
        token: String,
        onPage: (copied: Int, total: Int) -> Unit,
    ): Map<Int, String> {
        val saved = LinkedHashMap<Int, String>()
        for ((index, page) in pages.withIndex()) {
            currentCoroutineContext().ensureActive()
            val bytes = tree.open(page.id).use { input ->
                readBytesLimited(input, LocalImportRules.MAX_PAGE_BYTES)
            }
            if (bytes.isEmpty()) throw IOException("第 ${index + 1} 页为空：${page.name}")
            saved[index] = store.writePage(
                gid = gid,
                token = token,
                index = index,
                bytes = bytes,
                extension = imageExtension(bytes, page.name),
            )
            onPage(index + 1, pages.size)
        }
        return saved
    }
}

class ListImportCandidate(
    override val title: String,
    override val importKey: String,
    private val pages: List<ImportPageSpec>,
) : ImportCandidate {
    override val pageCount: Int get() = pages.size

    override suspend fun importPages(
        store: DownloadStore,
        gid: Long,
        token: String,
        onPage: (copied: Int, total: Int) -> Unit,
    ): Map<Int, String> {
        val saved = LinkedHashMap<Int, String>()
        for ((index, page) in pages.withIndex()) {
            currentCoroutineContext().ensureActive()
            val bytes = page.open().use { input ->
                readBytesLimited(input, LocalImportRules.MAX_PAGE_BYTES)
            }
            if (bytes.isEmpty()) throw IOException("第 ${index + 1} 页为空：${page.name}")
            saved[index] = store.writePage(
                gid = gid,
                token = token,
                index = index,
                bytes = bytes,
                extension = imageExtension(bytes, page.name),
            )
            onPage(index + 1, pages.size)
        }
        return saved
    }
}

class ZipImportCandidate(
    override val title: String,
    override val importKey: String,
    private val pageEntryNames: List<String>,
    private val openArchive: () -> InputStream,
) : ImportCandidate {
    override val pageCount: Int get() = pageEntryNames.size

    override suspend fun importPages(
        store: DownloadStore,
        gid: Long,
        token: String,
        onPage: (copied: Int, total: Int) -> Unit,
    ): Map<Int, String> {
        val wanted = HashMap<String, Int>()
        pageEntryNames.forEachIndexed { index, name -> wanted.putIfAbsent(name, index) }
        val saved = LinkedHashMap<Int, String>()
        ZipInputStream(BufferedInputStream(openArchive())).use { zip ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) continue
                val name = entry.name.replace('\\', '/')
                val index = wanted[name] ?: continue
                if (saved.containsKey(index)) continue
                val bytes = readBytesLimited(zip, LocalImportRules.MAX_PAGE_BYTES, closeInput = false)
                if (bytes.isEmpty()) throw IOException("压缩包中的图片为空：$name")
                saved[index] = store.writePage(
                    gid = gid,
                    token = token,
                    index = index,
                    bytes = bytes,
                    extension = imageExtension(bytes, name),
                )
                onPage(saved.size, pageEntryNames.size)
            }
        }
        if (saved.size != pageEntryNames.size) {
            throw IOException("压缩包内容不完整（读取到 ${saved.size}/${pageEntryNames.size} 页）")
        }
        return saved
    }
}

/**
 * Pure naming / metadata / ordering rules shared by all import sources. Kept
 * free of Android APIs so it can be unit-tested on the JVM.
 */
object LocalImportRules {
    const val MAX_PAGE_BYTES: Long = 64L * 1024 * 1024
    const val MAX_META_BYTES: Long = 512L * 1024
    const val IMPORT_TOKEN: String = "local-import"

    private val IMAGE_EXTENSIONS = setOf(
        "jpg", "jpeg", "png", "gif", "webp", "bmp", "avif", "heic", "heif",
    )
    private val IGNORED_DIRS = setOf(
        "thumbnails", "thumbnail", "thumbs", "trash", "cache", "__macosx",
    )
    private val FOLDER_WITH_ID = Regex("^\\s*(\\d{5,})\\s*[-_ ]+\\s*(.+?)\\s*$")
    private val WEB_GALLERY = Regex(
        "https?://(?:e-hentai|exhentai)\\.org/g/(\\d+)/([A-Za-z0-9_-]+)",
        RegexOption.IGNORE_CASE,
    )
    private val TOKEN_PATTERN = Regex("[A-Za-z0-9_-]{2,128}")

    fun isSupportedImageName(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext in IMAGE_EXTENSIONS
    }

    fun isIgnoredDirectory(name: String): Boolean {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return true
        if (trimmed.startsWith(".")) return true
        return trimmed.lowercase(Locale.ROOT) in IGNORED_DIRS
    }

    fun isIgnoredZipEntry(name: String): Boolean {
        val parts = name.replace('\\', '/').split('/').filter { it.isNotEmpty() }
        if (parts.isEmpty()) return true
        if (parts.dropLast(1).any { isIgnoredDirectory(it) }) return true
        val base = parts.last()
        return base.isEmpty() || base.startsWith(".")
    }

    /** Natural compare: digit runs compare numerically, other text case-insensitively. */
    fun naturalCompare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            val ca = a[i]
            val cb = b[j]
            if (ca.isDigit() && cb.isDigit()) {
                var ei = i
                while (ei < a.length && a[ei].isDigit()) ei++
                var ej = j
                while (ej < b.length && b[ej].isDigit()) ej++
                val na = a.substring(i, ei).trimStart('0').ifEmpty { "0" }
                val nb = b.substring(j, ej).trimStart('0').ifEmpty { "0" }
                if (na.length != nb.length) return na.length.compareTo(nb.length)
                val cmp = na.compareTo(nb)
                if (cmp != 0) return cmp
                i = ei
                j = ej
            } else {
                val cmp = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                if (cmp != 0) return cmp
                i++
                j++
            }
        }
        return (a.length - i).compareTo(b.length - j)
    }

    fun sortedNatural(names: List<String>): List<String> =
        names.sortedWith { left, right -> naturalCompare(left, right) }

    /** Extracts a numeric gallery id and title from an EhViewer-style folder name. */
    fun parseFolderName(folderName: String): Pair<Long, String>? {
        val match = FOLDER_WITH_ID.matchEntire(folderName.trim()) ?: return null
        val gid = match.groupValues[1].toLongOrNull() ?: return null
        val title = cleanTitle(match.groupValues[2])
        return gid to title
    }

    fun cleanTitle(raw: String): String =
        raw.replace(Regex("\\s+"), " ").trim().take(240)

    fun parseComicInfo(xml: String): ComicInfoMetadata? {
        if (xml.isBlank()) return null
        val series = xmlTag(xml, "Series")?.takeIf { it.isNotBlank() }
        val title = xmlTag(xml, "Title")?.takeIf { it.isNotBlank() }
        val web = xmlTag(xml, "Web") ?: xmlTag(xml, "Url") ?: xmlTag(xml, "URL")
        val webMatch = web?.let { WEB_GALLERY.find(it) }
        val gid = webMatch?.groupValues?.get(1)?.toLongOrNull()
        val token = webMatch?.groupValues?.get(2)?.takeIf { it.isNotBlank() }
        val picked = series ?: title
        if (picked.isNullOrBlank() && gid == null && token == null) return null
        return ComicInfoMetadata(title = picked?.let(::cleanTitle)?.takeIf { it.isNotBlank() }, gid = gid, token = token)
    }

    /**
     * Tolerant reader for EhViewer's textual `.ehviewer` SpiderInfo (V1/V2).
     * Binary/CBOR variants and corrupt files simply return null.
     */
    fun parseSpiderInfo(text: String): SpiderInfoMetadata? {
        if (text.isBlank() || text.any { it == '\u0000' || it == '\uFFFD' }) return null
        val lines = text.replace("\r\n", "\n").replace('\r', '\n')
            .lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return null
        val marker = lines.firstOrNull()?.uppercase(Locale.ROOT)
        val offset = when {
            marker == "VERSION2" || marker == "VERSION1" -> 1
            lines.firstOrNull()?.matches(Regex("[0-9a-fA-F]{1,8}")) == true -> 0
            else -> return null
        }
        val gid = lines.getOrNull(offset + 1)?.toLongOrNull()?.takeIf { it > 0 } ?: return null
        val token = lines.getOrNull(offset + 2)?.trim()?.takeIf { TOKEN_PATTERN.matches(it) }
        return SpiderInfoMetadata(gid = gid, token = token)
    }

    /** Title for a loose multi-image selection, derived from the common file-name prefix. */
    fun deriveLooseTitle(files: List<String>): String {
        val bases = files.map { it.substringAfterLast('/').substringBeforeLast('.', it).trim() }
            .filter { it.isNotEmpty() }
        if (bases.isEmpty()) return "本地导入"
        if (bases.size == 1) {
            val single = cleanTitle(bases[0])
            return single.takeIf { it.isNotBlank() && !it.all(Char::isDigit) } ?: "本地导入"
        }
        var prefix = bases.first()
        for (base in bases.drop(1)) {
            var end = 0
            val limit = minOf(prefix.length, base.length)
            while (end < limit && prefix[end] == base[end]) end++
            prefix = prefix.substring(0, end)
            if (prefix.isEmpty()) break
        }
        val trimmed = prefix.trimEnd { it.isDigit() || it == ' ' || it == '-' || it == '_' || it == '.' || it == '·' }
        return cleanTitle(trimmed).takeIf { it.length >= 2 } ?: "本地导入"
    }

    fun stripArchiveExtension(name: String): String {
        val trimmed = name.trim()
        for (ext in listOf(".zip", ".cbz")) {
            if (trimmed.endsWith(ext, ignoreCase = true)) return trimmed.dropLast(ext.length).trim()
        }
        return trimmed
    }

    fun buildImportKey(
        gid: Long?,
        token: String?,
        title: String,
        pageNames: List<String>,
        pageSizes: List<Long> = emptyList(),
        contentFingerprint: String = "",
    ): String {
        val explicit = when {
            gid != null && gid > 0 && !token.isNullOrBlank() ->
                "eh:$gid:${token.trim()}"
            gid != null && gid > 0 ->
                "gid:$gid:${pageNames.size}"
            else -> null
        }
        if (explicit != null) return explicit
        val material = buildString {
            append(title.trim()).append('\n')
            append(pageNames.joinToString("\n")).append('\n')
            append(pageSizes.joinToString(","))
            if (contentFingerprint.isNotBlank()) append('\n').append(contentFingerprint)
        }
        return "local:" + sha256Hex(material.toByteArray(Charsets.UTF_8))
    }

    /** Stable negative synthetic gid for a local-only import (never a real gallery id). */
    fun syntheticGid(importKey: String): Long {
        val digest = MessageDigest.getInstance("SHA-256").digest(importKey.toByteArray(Charsets.UTF_8))
        var value = 0L
        for (i in 0 until 8) value = (value shl 8) or (digest[i].toLong() and 0xFFL)
        val positive = value and Long.MAX_VALUE
        return -positive.coerceAtLeast(1L)
    }

    fun importSummaryMessage(summary: ImportSummary): String {
        summary.error?.takeIf { it.isNotBlank() }?.let { return "导入失败：$it" }
        if (summary.cancelled) {
            val parts = buildList {
                if (summary.imported > 0) add("已导入 ${summary.imported} 本")
                if (summary.skipped > 0) add("跳过 ${summary.skipped} 本")
                if (summary.failed > 0) add("失败 ${summary.failed} 个")
            }
            return if (parts.isEmpty()) "已取消导入" else "已取消导入：${parts.joinToString("，")}"
        }
        if (summary.imported + summary.skipped + summary.failed == 0) {
            return "没有找到可导入的图片（请选择包含图片的文件夹或压缩包）"
        }
        val parts = buildList {
            if (summary.imported > 0) add("已导入 ${summary.imported} 本")
            if (summary.skipped > 0) add("跳过 ${summary.skipped} 本（已存在）")
            if (summary.failed > 0) add("失败 ${summary.failed} 个")
        }
        val base = "导入完成：${parts.joinToString("，")}"
        return if (summary.failed > 0) "$base；失败项可重新选择后重试" else base
    }

    private fun xmlTag(xml: String, tag: String): String? {
        val regex = Regex(
            "<(?:[A-Za-z0-9_]+:)?$tag(?:\\s[^>]*)?>(.*?)</(?:[A-Za-z0-9_]+:)?$tag\\s*>",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )
        val raw = regex.find(xml)?.groupValues?.get(1) ?: return null
        return cleanXmlText(raw)
    }

    private fun cleanXmlText(raw: String): String {
        val noCdata = raw.replace("<![CDATA[", "").replace("]]>", "")
        val noTags = noCdata.replace(Regex("<[^>]+>"), " ")
        return unescapeXml(noTags).replace(Regex("\\s+"), " ").trim()
    }

    private fun unescapeXml(value: String): String {
        var out = value
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&#39;", "'")
        val numeric = Regex("&#(x?[0-9a-fA-F]+);")
        out = numeric.replace(out) { match ->
            val raw = match.groupValues[1]
            val code = if (raw.startsWith("x", ignoreCase = true)) raw.drop(1).toIntOrNull(16) else raw.toIntOrNull()
            if (code != null && Character.isValidCodePoint(code)) {
                String(Character.toChars(code))
            } else {
                match.value
            }
        }
        return out.replace("&amp;", "&")
    }
}

/** Reads at most [maxBytes] from [input]; optionally leaves the stream open (for zip entries). */
internal fun readBytesLimited(
    input: InputStream,
    maxBytes: Long,
    closeInput: Boolean = true,
): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    try {
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (read == 0) continue
            total += read
            if (total > maxBytes) throw IOException("文件超过大小限制（${maxBytes / (1024 * 1024)} MB）")
            out.write(buffer, 0, read)
        }
    } finally {
        if (closeInput) runCatching { input.close() }
    }
    return out.toByteArray()
}

/**
 * Scans a selected tree for gallery folders. A folder that directly contains
 * supported images is one gallery (nested folders below a gallery are ignored);
 * folders containing no direct images are traversed as library/label directories.
 */
suspend fun scanTreeCandidates(
    tree: ImportTree,
    rootId: String,
    maxDepth: Int = 6,
): List<ImportCandidate> {
    val out = ArrayList<ImportCandidate>()
    val rootName = runCatching { tree.displayName(rootId) }.getOrNull().orEmpty()
    scanTreeFolder(tree, rootId, rootName.ifBlank { "本地导入" }, 0, maxDepth, out)
    return out
}

private suspend fun scanTreeFolder(
    tree: ImportTree,
    folderId: String,
    folderName: String,
    depth: Int,
    maxDepth: Int,
    out: MutableList<ImportCandidate>,
) {
    currentCoroutineContext().ensureActive()
    val children = try {
        tree.children(folderId)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        if (depth == 0) throw e
        return
    }
    val sortedChildren = children.sortedWith { a, b -> LocalImportRules.naturalCompare(a.name, b.name) }
    val images = sortedChildren.filter {
        !it.isDirectory && !it.name.startsWith(".") && it.size != 0L &&
            LocalImportRules.isSupportedImageName(it.name)
    }
    if (images.isNotEmpty()) {
        val comic = sortedChildren.firstOrNull {
            !it.isDirectory && it.name.equals("ComicInfo.xml", ignoreCase = true)
        }?.let { entry ->
            readTreeMeta(tree, entry.id, LocalImportRules.MAX_META_BYTES)?.let(LocalImportRules::parseComicInfo)
        }
        val spider = sortedChildren.firstOrNull {
            !it.isDirectory && it.name == ".ehviewer"
        }?.let { entry ->
            readTreeMeta(tree, entry.id, 64L * 1024)?.let(LocalImportRules::parseSpiderInfo)
        }
        val nameInfo = LocalImportRules.parseFolderName(folderName)
        val gid = comic?.gid ?: spider?.gid ?: nameInfo?.first
        val token = comic?.token ?: spider?.token
        val title = comic?.title?.takeIf { it.isNotBlank() }
            ?: nameInfo?.second?.takeIf { it.isNotBlank() }
            ?: LocalImportRules.cleanTitle(folderName).ifBlank { "本地导入" }
        val pageNames = images.map { it.name }
        val pageSizes = images.map { it.size }
        out += TreeImportCandidate(
            title = title,
            importKey = LocalImportRules.buildImportKey(gid, token, title, pageNames, pageSizes),
            pages = images,
            tree = tree,
        )
        return
    }
    if (depth >= maxDepth) return
    for (child in sortedChildren) {
        if (!child.isDirectory || LocalImportRules.isIgnoredDirectory(child.name)) continue
        scanTreeFolder(tree, child.id, child.name, depth + 1, maxDepth, out)
    }
}

private fun readTreeMeta(tree: ImportTree, id: String, maxBytes: Long): String? =
    runCatching {
        tree.open(id).use { input -> readBytesLimited(input, maxBytes) }
            .toString(Charsets.UTF_8)
    }.getOrNull()

/**
 * Inspects a ZIP/CBZ archive (without extracting it) and builds an import
 * candidate. Only the first image per entry name is used; comic metadata inside
 * the archive (ComicInfo.xml / textual .ehviewer) is preferred for naming.
 */
fun buildZipCandidate(
    openArchive: () -> InputStream,
    fallbackFileName: String,
): ZipImportCandidate {
    val fallbackBase = LocalImportRules.stripArchiveExtension(fallbackFileName).ifBlank { "本地导入" }
    val fallbackInfo = LocalImportRules.parseFolderName(fallbackBase)
    val imageEntries = LinkedHashMap<String, Long>()
    var comic: ComicInfoMetadata? = null
    var spider: SpiderInfoMetadata? = null
    ZipInputStream(BufferedInputStream(openArchive())).use { zip ->
        while (true) {
            val entry = zip.nextEntry ?: break
            if (entry.isDirectory) continue
            val name = entry.name.replace('\\', '/')
            val base = name.substringAfterLast('/')
            when {
                base.equals("ComicInfo.xml", ignoreCase = true) -> {
                    val text = runCatching {
                        readBytesLimited(zip, LocalImportRules.MAX_META_BYTES, closeInput = false)
                            .toString(Charsets.UTF_8)
                    }.getOrNull()
                    if (text != null) comic = LocalImportRules.parseComicInfo(text)
                }
                base == ".ehviewer" -> {
                    val text = runCatching {
                        readBytesLimited(zip, 64L * 1024, closeInput = false).toString(Charsets.UTF_8)
                    }.getOrNull()
                    if (text != null) spider = LocalImportRules.parseSpiderInfo(text)
                }
                else -> {
                    if (!LocalImportRules.isIgnoredZipEntry(name) &&
                        LocalImportRules.isSupportedImageName(base)
                    ) {
                        imageEntries.putIfAbsent(name, entry.size)
                    }
                }
            }
        }
    }
    if (imageEntries.isEmpty()) throw IOException("压缩包中没有可导入的图片")
    val names = LocalImportRules.sortedNatural(imageEntries.keys.toList())
    val sizes = names.map { imageEntries[it] ?: -1L }
    val gid = comic?.gid ?: spider?.gid ?: fallbackInfo?.first
    val token = comic?.token ?: spider?.token
    val title = comic?.title?.takeIf { it.isNotBlank() }
        ?: fallbackInfo?.second?.takeIf { it.isNotBlank() }
        ?: fallbackBase
    // ZIP streams often report size = -1 (data descriptors), so a generic
    // archive without a gallery id also fingerprints its first page. This
    // keeps same-named archives with different content from looking duplicate.
    val contentFingerprint = if (gid == null || gid <= 0) {
        runCatching { zipFirstPageFingerprint(openArchive, names.first()) }.getOrDefault("")
    } else {
        ""
    }
    return ZipImportCandidate(
        title = title,
        importKey = LocalImportRules.buildImportKey(gid, token, title, names, sizes, contentFingerprint),
        pageEntryNames = names,
        openArchive = openArchive,
    )
}

private fun zipFirstPageFingerprint(openArchive: () -> InputStream, firstName: String): String {
    ZipInputStream(BufferedInputStream(openArchive())).use { zip ->
        while (true) {
            val entry = zip.nextEntry ?: break
            if (entry.isDirectory) continue
            if (entry.name.replace('\\', '/') != firstName) continue
            val bytes = readBytesLimited(zip, LocalImportRules.MAX_PAGE_BYTES, closeInput = false)
            return sha256Hex(bytes)
        }
    }
    return ""
}

/**
 * Writes candidates into [DownloadStore], avoiding duplicates and cleaning up
 * partially-copied galleries on cancellation/failure. Imported items use a
 * stable negative synthetic gid so they can never be mistaken for E-Hentai ids.
 */
class LocalImportRunner(
    private val store: DownloadStore,
    private val onImported: (DownloadMeta) -> Unit = {},
) {
    private val knownKeys = HashSet<String>()

    suspend fun importAll(
        candidates: List<ImportCandidate>,
        onProgress: (ImportProgress) -> Unit = {},
    ): ImportSummary {
        var imported = 0
        var skipped = 0
        var failed = 0
        val failedTitles = ArrayList<String>()
        // Rebuild from the store on every import so deleting an imported gallery
        // (or clearing all downloads) immediately allows re-importing it.
        knownKeys.clear()
        knownKeys.addAll(
            store.allMetas()
                .asSequence()
                .filter { it.imported && it.importKey.isNotBlank() }
                .map { it.importKey },
        )
        for ((index, candidate) in candidates.withIndex()) {
            currentCoroutineContext().ensureActive()
            onProgress(
                ImportProgress(
                    processed = index,
                    imported = imported,
                    skipped = skipped,
                    failed = failed,
                    currentTitle = candidate.title,
                    currentPage = 0,
                    currentPages = candidate.pageCount,
                ),
            )
            val key = candidate.importKey
            if (key.isBlank()) {
                failed++
                if (failedTitles.size < 10) failedTitles += candidate.title.ifBlank { "未命名导入" }
                onProgress(ImportProgress(index + 1, imported, skipped, failed, candidate.title))
                continue
            }
            if (!knownKeys.add(key)) {
                skipped++
                onProgress(ImportProgress(index + 1, imported, skipped, failed, candidate.title))
                continue
            }
            val gid = LocalImportRules.syntheticGid(key)
            val token = LocalImportRules.IMPORT_TOKEN
            if (store.meta(gid, token) != null) {
                skipped++
                onProgress(ImportProgress(index + 1, imported, skipped, failed, candidate.title))
                continue
            }
            try {
                val pageFiles = candidate.importPages(store, gid, token) { copied, total ->
                    onProgress(
                        ImportProgress(
                            processed = index,
                            imported = imported,
                            skipped = skipped,
                            failed = failed,
                            currentTitle = candidate.title,
                            currentPage = copied,
                            currentPages = total,
                        ),
                    )
                }
                if (pageFiles.isEmpty()) throw IOException("没有可导入的图片")
                val meta = DownloadMeta(
                    gid = gid,
                    token = token,
                    title = candidate.title,
                    category = null,
                    totalPages = pageFiles.size,
                    pageFiles = pageFiles,
                    imported = true,
                    importKey = key,
                    updatedAt = System.currentTimeMillis(),
                )
                store.saveMeta(meta)
                imported++
                onImported(store.meta(gid, token) ?: meta)
            } catch (e: CancellationException) {
                store.delete(gid, token)
                knownKeys.remove(key)
                throw e
            } catch (e: Throwable) {
                store.delete(gid, token)
                knownKeys.remove(key)
                failed++
                if (failedTitles.size < 10) failedTitles += candidate.title.ifBlank { "未命名导入" }
            }
            onProgress(
                ImportProgress(
                    processed = index + 1,
                    imported = imported,
                    skipped = skipped,
                    failed = failed,
                    currentTitle = candidate.title,
                ),
            )
        }
        return ImportSummary(
            imported = imported,
            skipped = skipped,
            failed = failed,
            failedTitles = failedTitles,
        )
    }
}

private fun sha256Hex(bytes: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
    val chars = "0123456789abcdef"
    return buildString(digest.size * 2) {
        for (b in digest) {
            val v = b.toInt() and 0xFF
            append(chars[v ushr 4])
            append(chars[v and 0x0F])
        }
    }
}
