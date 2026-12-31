package com.ehgallery.app.data.download

import com.ehgallery.app.data.model.GalleryDetail
import com.ehgallery.app.data.model.GalleryPage
import com.ehgallery.app.data.model.GalleryPageRef
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class LocalImportTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun jpeg(seed: Int): ByteArray =
        byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), seed.toByte()) +
            ByteArray(16) { (seed + it).toByte() }

    private fun writeFile(file: File, bytes: ByteArray) {
        file.parentFile?.mkdirs()
        file.writeBytes(bytes)
    }

    private class FileTree : ImportTree {
        override fun children(directoryId: String): List<ImportEntry> =
            File(directoryId).listFiles().orEmpty().map { file ->
                ImportEntry(
                    id = file.absolutePath,
                    name = file.name,
                    isDirectory = file.isDirectory,
                    size = if (file.isFile) file.length() else -1L,
                    mime = if (file.isDirectory) "vnd.android.document/directory" else "image/jpeg",
                )
            }

        override fun open(documentId: String): InputStream = FileInputStream(documentId)

        override fun displayName(documentId: String): String = File(documentId).name
    }

    private fun buildZip(file: File, entries: List<Pair<String, ByteArray>>) {
        file.parentFile?.mkdirs()
        ZipOutputStream(FileOutputStream(file)).use { zip ->
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }

    @Test
    fun parsesFolderNameComicInfoSpiderInfoAndNaturalOrder() {
        val folder = LocalImportRules.parseFolderName("1234567-[Circle] Sample & Title")
        assertEquals(1234567L, folder?.first)
        assertEquals("[Circle] Sample & Title", folder?.second)
        assertNull(LocalImportRules.parseFolderName("2024-10-01"))
        assertNull(LocalImportRules.parseFolderName("Generic Folder"))

        val comic = LocalImportRules.parseComicInfo(
            """
            <ComicInfo>
              <Series>Sample &amp; Title</Series>
              <Title>Fallback Title</Title>
              <Web>https://e-hentai.org/g/1234567/abc123def/</Web>
            </ComicInfo>
            """.trimIndent(),
        )
        assertEquals("Sample & Title", comic?.title)
        assertEquals(1234567L, comic?.gid)
        assertEquals("abc123def", comic?.token)

        val fallbackTitle = LocalImportRules.parseComicInfo(
            "<ComicInfo><Title>Only Title</Title><Web>https://exhentai.org/g/42/tok42/</Web></ComicInfo>",
        )
        assertEquals("Only Title", fallbackTitle?.title)
        assertEquals(42L, fallbackTitle?.gid)
        assertEquals("tok42", fallbackTitle?.token)

        val v2 = LocalImportRules.parseSpiderInfo("VERSION2\n00000000\n7654321\ntok123\n1\n20\n20\n30\n")
        assertEquals(7654321L, v2?.gid)
        assertEquals("tok123", v2?.token)
        val v1 = LocalImportRules.parseSpiderInfo("00000000\n7654321\ntok123\n1\n20\n30\n")
        assertEquals(7654321L, v1?.gid)
        assertEquals("tok123", v1?.token)
        assertNull(LocalImportRules.parseSpiderInfo("\u0000\u0001binary"))

        assertEquals(
            listOf("1.jpg", "2.jpg", "10.jpg", "page-00002.jpg", "page-00010.jpg"),
            LocalImportRules.sortedNatural(
                listOf("10.jpg", "page-00010.jpg", "2.jpg", "page-00002.jpg", "1.jpg"),
            ),
        )
        assertEquals(listOf("00000001.jpg", "00000002.jpg", "00000010.jpg"), LocalImportRules.sortedNatural(
            listOf("00000010.jpg", "00000002.jpg", "00000001.jpg"),
        ))
    }

    @Test
    fun looseImageTitleUsesCommonPrefixAndFallsBackSafely() {
        assertEquals("Holiday", LocalImportRules.deriveLooseTitle(listOf("Holiday 003.jpg", "Holiday 001.jpg", "Holiday 002.jpg")))
        assertEquals("Cover", LocalImportRules.deriveLooseTitle(listOf("Cover.png")))
        assertEquals("本地导入", LocalImportRules.deriveLooseTitle(listOf("001.jpg", "002.jpg")))
        assertEquals("本地导入", LocalImportRules.deriveLooseTitle(listOf("123.jpg")))
        assertEquals("My_Book", LocalImportRules.deriveLooseTitle(listOf("My_Book_01.webp", "My_Book_02.webp")))
        assertEquals("title", LocalImportRules.stripArchiveExtension(" title.cbz "))
    }

    @Test
    fun syntheticGidIsStableNegativeAndDistinct() {
        val a = LocalImportRules.syntheticGid("eh:1:token")
        val b = LocalImportRules.syntheticGid("eh:2:token")
        assertEquals(a, LocalImportRules.syntheticGid("eh:1:token"))
        assertNotEquals(a, b)
        assertTrue(a < 0L)
        assertTrue(b < 0L)
    }

    @Test
    fun scanTreeFindsEhViewerLabelAndGenericGalleriesWithoutMetadataFiles() = runBlocking {
        val root = temp.newFolder("library")
        val ehv = File(root, "1234567-[Circle] Sample & Title").apply { mkdirs() }
        writeFile(File(ehv, "00000010.jpg"), jpeg(10))
        writeFile(File(ehv, "00000002.jpg"), jpeg(2))
        writeFile(File(ehv, "00000001.jpg"), jpeg(1))
        writeFile(File(ehv, ".hidden.jpg"), jpeg(98))
        writeFile(File(ehv, "._00000004.jpg"), jpeg(97))
        writeFile(File(ehv, "notes.txt"), "not a page".toByteArray())
        writeFile(File(ehv, ".ehviewer"), "VERSION2\n00000000\n1234567\ntok123\n1\n20\n20\n30\n".toByteArray())
        writeFile(
            File(ehv, "ComicInfo.xml"),
            "<ComicInfo><Series>Sample &amp; Title</Series><Web>https://e-hentai.org/g/1234567/abc123def/</Web></ComicInfo>".toByteArray(),
        )
        writeFile(File(ehv, "nested/00000003.jpg"), jpeg(3))

        val generic = File(root, "Generic Folder").apply { mkdirs() }
        writeFile(File(generic, "10.jpg"), jpeg(110))
        writeFile(File(generic, "2.jpg"), jpeg(12))
        writeFile(File(generic, "1.jpg"), jpeg(11))

        val label = File(root, "Label").apply { mkdirs() }
        val nested = File(label, "98765-Nested Gallery").apply { mkdirs() }
        writeFile(File(nested, "01.png"), jpeg(21))
        writeFile(File(nested, "02.png"), jpeg(22))
        writeFile(File(root, ".thumbnails/00000001.jpg"), jpeg(99))

        val candidates = scanTreeCandidates(FileTree(), root.absolutePath)
        assertEquals(3, candidates.size)

        val ehvCandidate = candidates.first { it.title == "Sample & Title" }
        assertEquals("eh:1234567:abc123def", ehvCandidate.importKey)
        assertEquals(3, ehvCandidate.pageCount)

        val genericCandidate = candidates.first { it.title == "Generic Folder" }
        assertTrue(genericCandidate.importKey.startsWith("local:"))
        assertEquals(3, genericCandidate.pageCount)

        val nestedCandidate = candidates.first { it.title == "Nested Gallery" }
        assertEquals("gid:98765:2", nestedCandidate.importKey)
        assertEquals(2, nestedCandidate.pageCount)
    }

    @Test
    fun runnerCopiesTreeGalleryAndSkipsDuplicateOnReimport() = runBlocking {
        val root = temp.newFolder("copy-library")
        val gallery = File(root, "1234567-[Circle] Sample & Title").apply { mkdirs() }
        writeFile(File(gallery, "00000010.jpg"), jpeg(10))
        writeFile(File(gallery, "00000002.jpg"), jpeg(2))
        writeFile(File(gallery, "00000001.jpg"), jpeg(1))
        writeFile(File(gallery, "ComicInfo.xml"), "<ComicInfo><Series>Sample Title</Series></ComicInfo>".toByteArray())
        val candidates = scanTreeCandidates(FileTree(), root.absolutePath)
        assertEquals(1, candidates.size)

        val storeRoot = temp.newFolder("store")
        val store = DownloadStore(storeRoot)
        val imported = ArrayList<DownloadMeta>()
        val runner = LocalImportRunner(store) { imported += it }
        val summary = runner.importAll(candidates)
        assertEquals(ImportSummary(imported = 1), summary)
        assertEquals(1, imported.size)
        val meta = store.meta(imported.single().gid, imported.single().token)
        assertNotNull(meta)
        assertTrue(meta!!.imported)
        assertEquals("Sample Title", meta.title)
        assertEquals("local-import", meta.token)
        assertTrue(meta.gid < 0L)
        assertEquals("gid:1234567:3", meta.importKey)
        assertEquals(3, meta.pageFiles.size)
        assertArrayEquals(jpeg(1), File(store.localImagePath(meta.gid, meta.token, 0)!!).readBytes())
        assertArrayEquals(jpeg(2), File(store.localImagePath(meta.gid, meta.token, 1)!!).readBytes())
        assertArrayEquals(jpeg(10), File(store.localImagePath(meta.gid, meta.token, 2)!!).readBytes())

        val reloaded = DownloadStore(storeRoot)
        val loaded = reloaded.meta(meta.gid, meta.token)
        assertTrue(loaded?.imported == true)
        assertEquals("Sample Title", loaded?.title)

        val second = LocalImportRunner(reloaded).importAll(scanTreeCandidates(FileTree(), root.absolutePath))
        assertEquals(ImportSummary(skipped = 1), second)
        assertEquals(1, reloaded.allMetas().size)
        assertFalse(reloaded.allMetas().any { it.title != "Sample Title" })
    }

    @Test
    fun looseImageCandidateCopiesInNaturalOrder() = runBlocking {
        val dir = temp.newFolder("loose")
        val file3 = File(dir, "Holiday 003.jpg").also { writeFile(it, jpeg(33)) }
        val file1 = File(dir, "Holiday 001.jpg").also { writeFile(it, jpeg(31)) }
        val file2 = File(dir, "Holiday 002.jpg").also { writeFile(it, jpeg(32)) }
        val files = listOf(file3, file1, file2).sortedWith { a, b -> LocalImportRules.naturalCompare(a.name, b.name) }
        val title = LocalImportRules.deriveLooseTitle(files.map { it.name })
        val names = files.map { it.name }
        val candidate = ListImportCandidate(
            title = title,
            importKey = LocalImportRules.buildImportKey(null, null, title, names, files.map { it.length() }),
            pages = files.map { file ->
                ImportPageSpec(file.absolutePath, file.name, file.length()) { FileInputStream(file) }
            },
        )
        val store = DownloadStore(temp.newFolder("loose-store"))
        val summary = LocalImportRunner(store).importAll(listOf(candidate))
        assertEquals(ImportSummary(imported = 1), summary)
        val meta = store.allMetas().single()
        assertEquals("Holiday", meta.title)
        assertEquals(3, meta.pageFiles.size)
        assertArrayEquals(file1.readBytes(), File(store.localImagePath(meta.gid, meta.token, 0)!!).readBytes())
        assertArrayEquals(file2.readBytes(), File(store.localImagePath(meta.gid, meta.token, 1)!!).readBytes())
        assertArrayEquals(file3.readBytes(), File(store.localImagePath(meta.gid, meta.token, 2)!!).readBytes())
    }

    @Test
    fun downloadManagerPublishesImportedStateWithLocalCover() = runBlocking {
        val root = temp.newFolder("state-library")
        val gallery = File(root, "55555-State Gallery").apply { mkdirs() }
        writeFile(File(gallery, "00000001.jpg"), jpeg(51))
        writeFile(File(gallery, "00000002.jpg"), jpeg(52))
        val store = DownloadStore(temp.newFolder("state-store"))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val manager = DownloadManager(
                store = store,
                scope = scope,
                detailProvider = { _, _ -> throw IllegalStateException("must not use network for imports") },
                pageProvider = { _, _, _: GalleryPageRef -> throw IllegalStateException("must not use network") },
                imageProvider = { throw IllegalStateException("must not use network") },
                previewChunkProvider = { _, _, _ -> emptyList() },
            )
            val summary = LocalImportRunner(store, manager::registerImported)
                .importAll(scanTreeCandidates(FileTree(), root.absolutePath))
            assertEquals(ImportSummary(imported = 1), summary)
            val meta = store.allMetas().single()
            val state = manager.state(meta.gid, meta.token)
            assertTrue(state.imported)
            assertEquals(DownloadStatus.COMPLETED, state.status)
            assertEquals("State Gallery", state.title)
            assertEquals(2, state.downloadedPages)
            assertEquals(2, state.totalPages)
            assertNotNull(state.localCoverPath)
            assertTrue(File(state.localCoverPath!!).exists())
            assertFalse(state.isActive)
            // Imported entries are local-only: starting a download must be a no-op.
            manager.start(meta.gid, meta.token, state.title, state.totalPages)
            assertEquals(DownloadStatus.COMPLETED, manager.state(meta.gid, meta.token).status)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun zipCandidateReadsComicInfoAndExtractsInNaturalOrder() = runBlocking {
        val zip = File(temp.newFolder("zips"), "ignored.cbz")
        buildZip(
            zip,
            listOf(
                "00000002.jpg" to jpeg(2),
                "ComicInfo.xml" to "<ComicInfo><Series>ZIP &amp; Gallery</Series><Web>https://e-hentai.org/g/1234567/zipTok/</Web></ComicInfo>".toByteArray(),
                "00000010.jpg" to jpeg(10),
                "00000001.jpg" to jpeg(1),
                ".thumbnails/00000003.jpg" to jpeg(3),
                "__MACOSX/00000004.jpg" to jpeg(4),
                ".ehviewer" to "VERSION2\n00000000\n1234567\nunused\n1\n20\n20\n30\n".toByteArray(),
                "notes.txt" to "ignore".toByteArray(),
            ),
        )
        val candidate = buildZipCandidate({ FileInputStream(zip) }, "ignored.cbz")
        assertEquals("ZIP & Gallery", candidate.title)
        assertEquals("eh:1234567:zipTok", candidate.importKey)
        assertEquals(3, candidate.pageCount)
        val store = DownloadStore(temp.newFolder("zip-store"))
        val summary = LocalImportRunner(store).importAll(listOf(candidate))
        assertEquals(ImportSummary(imported = 1), summary)
        val meta = store.allMetas().single()
        assertArrayEquals(jpeg(1), File(store.localImagePath(meta.gid, meta.token, 0)!!).readBytes())
        assertArrayEquals(jpeg(2), File(store.localImagePath(meta.gid, meta.token, 1)!!).readBytes())
        assertArrayEquals(jpeg(10), File(store.localImagePath(meta.gid, meta.token, 2)!!).readBytes())
    }

    @Test
    fun zipCandidateUsesSpiderInfoAndArchiveTitleWhenComicInfoIsAbsent() = runBlocking {
        val zip = File(temp.newFolder("zips2"), "654321-Fallback Archive.cbz")
        buildZip(
            zip,
            listOf(
                "page2.png" to jpeg(42),
                "page1.png" to jpeg(41),
                ".ehviewer" to "VERSION2\n00000000\n654321\nspiderTok\n1\n20\n20\n2\n".toByteArray(),
            ),
        )
        val candidate = buildZipCandidate({ FileInputStream(zip) }, zip.name)
        assertEquals("Fallback Archive", candidate.title)
        assertEquals("eh:654321:spiderTok", candidate.importKey)
        val store = DownloadStore(temp.newFolder("zip-store2"))
        val summary = LocalImportRunner(store).importAll(listOf(candidate))
        assertEquals(ImportSummary(imported = 1), summary)
        val meta = store.allMetas().single()
        assertArrayEquals(jpeg(41), File(store.localImagePath(meta.gid, meta.token, 0)!!).readBytes())
        assertArrayEquals(jpeg(42), File(store.localImagePath(meta.gid, meta.token, 1)!!).readBytes())
    }

    @Test
    fun zipWithBackslashEntryNamesAndHiddenDirectoriesIsHandled() = runBlocking {
        val zip = File(temp.newFolder("zips-backslash"), "Backslash Archive.cbz")
        buildZip(
            zip,
            listOf(
                "gallery\\00000002.jpg" to jpeg(62),
                "gallery\\00000001.jpg" to jpeg(61),
                "gallery\\.thumbnails\\00000003.jpg" to jpeg(63),
                "gallery\\.hidden\\00000004.jpg" to jpeg(64),
            ),
        )
        val candidate = buildZipCandidate({ FileInputStream(zip) }, zip.name)
        assertEquals("Backslash Archive", candidate.title)
        assertEquals(2, candidate.pageCount)
        val store = DownloadStore(temp.newFolder("zip-backslash-store"))
        val summary = LocalImportRunner(store).importAll(listOf(candidate))
        assertEquals(ImportSummary(imported = 1), summary)
        val meta = store.allMetas().single()
        assertArrayEquals(jpeg(61), File(store.localImagePath(meta.gid, meta.token, 0)!!).readBytes())
        assertArrayEquals(jpeg(62), File(store.localImagePath(meta.gid, meta.token, 1)!!).readBytes())
    }

    @Test
    fun sameNamedArchivesWithDifferentPageSizesGetDistinctImportKeys() {
        val dirA = temp.newFolder("same-name-a")
        val dirB = temp.newFolder("same-name-b")
        val zipA = File(dirA, "gallery.cbz")
        val zipB = File(dirB, "gallery.cbz")
        buildZip(zipA, listOf("001.jpg" to jpeg(1)))
        buildZip(zipB, listOf("001.jpg" to jpeg(2).plus(ByteArray(40) { 9 })))
        val candidateA = buildZipCandidate({ FileInputStream(zipA) }, zipA.name)
        val candidateB = buildZipCandidate({ FileInputStream(zipB) }, zipB.name)
        assertEquals("gallery", candidateA.title)
        assertEquals("gallery", candidateB.title)
        assertNotEquals(candidateA.importKey, candidateB.importKey)
    }

    @Test
    fun deletingImportedGalleryAllowsImmediateReimportWithSameRunner() = runBlocking {
        val root = temp.newFolder("reimport-library")
        val gallery = File(root, "33333-Reimport Gallery").apply { mkdirs() }
        writeFile(File(gallery, "00000001.jpg"), jpeg(71))
        val store = DownloadStore(temp.newFolder("reimport-store"))
        val runner = LocalImportRunner(store)
        val candidates = scanTreeCandidates(FileTree(), root.absolutePath)
        assertEquals(ImportSummary(imported = 1), runner.importAll(candidates))
        val meta = store.allMetas().single()
        store.delete(meta.gid, meta.token)
        assertTrue(store.allMetas().isEmpty())
        // Same runner instance: it must not keep the deleted key in a stale cache.
        assertEquals(ImportSummary(imported = 1), runner.importAll(candidates))
        assertEquals(1, store.allMetas().size)
    }

    @Test
    fun brokenCandidateIsCleanedUpAndDoesNotBlockNextGallery() = runBlocking {
        val root = temp.newFolder("broken-library")
        val good = File(root, "22222-Good").apply { mkdirs() }
        writeFile(File(good, "00000001.jpg"), jpeg(5))
        val candidates = scanTreeCandidates(FileTree(), root.absolutePath)
        assertEquals(1, candidates.size)

        val store = DownloadStore(temp.newFolder("broken-store"))
        val badCandidate = ListImportCandidate(
            title = "Broken",
            importKey = "local:broken",
            pages = listOf(ImportPageSpec("missing-file", "1.jpg") { throw IOException("boom") }),
        )
        val summary = LocalImportRunner(store).importAll(listOf(badCandidate) + candidates)
        // The good folder still gets imported even though the injected candidate failed first.
        assertEquals(1, summary.imported)
        assertEquals(1, summary.failed)
        assertTrue(store.allMetas().none { it.title == "Broken" })
        assertNotNull(store.allMetas().firstOrNull { it.title == "Good" })
    }

    @Test
    fun summaryMessagesAreUserReadable() {
        assertEquals(
            "导入完成：已导入 2 本，跳过 1 本（已存在）",
            LocalImportRules.importSummaryMessage(ImportSummary(imported = 2, skipped = 1)),
        )
        assertEquals(
            "导入完成：已导入 1 本，失败 1 个；失败项可重新选择后重试",
            LocalImportRules.importSummaryMessage(ImportSummary(imported = 1, failed = 1)),
        )
        assertEquals(
            "已取消导入：已导入 1 本",
            LocalImportRules.importSummaryMessage(ImportSummary(imported = 1, cancelled = true)),
        )
        assertEquals(
            "导入失败：没有权限",
            LocalImportRules.importSummaryMessage(ImportSummary(error = "没有权限")),
        )
        assertEquals(
            "没有找到可导入的图片（请选择包含图片的文件夹或压缩包）",
            LocalImportRules.importSummaryMessage(ImportSummary()),
        )
    }

    private fun assertNotEquals(a: Any?, b: Any?) {
        assertFalse("expected values to differ: $a", a == b)
    }
}
