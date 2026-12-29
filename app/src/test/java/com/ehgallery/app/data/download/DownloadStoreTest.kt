package com.ehgallery.app.data.download

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DownloadStoreTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun imageExtensionDetectsFormatsAndFallsBackToUrlSuffix() {
        assertEquals("gif", imageExtension(byteArrayOf(0x47, 0x49, 0x46, 0x38, 0x39, 0x61), "https://x/y.bin"))
        assertEquals(
            "png",
            imageExtension(
                byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A),
                "https://x/y.bin",
            ),
        )
        assertEquals(
            "jpg",
            imageExtension(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())),
        )
        assertEquals("webp", imageExtension("RIFF1234WEBP".toByteArray()))
        // Unknown magic falls back to the URL suffix (and normalizes jpeg -> jpg).
        assertEquals("jpg", imageExtension(byteArrayOf(1, 2, 3), "https://img.test/a/b.JPEG?token=1"))
        assertEquals("img", imageExtension(byteArrayOf(1, 2, 3), "https://img.test/a"))
    }

    @Test
    fun savedPagesRoundTripAndSurviveReload() {
        val root = temp.newFolder("downloads")
        val store = DownloadStore(root)
        val gifBytes = "GIF89a-fake".toByteArray() + ByteArray(16) { 7 }
        val file = store.writePage(7L, "abc123", 0, gifBytes, "gif")
        assertEquals("page-00000.gif", file)
        store.saveMeta(
            DownloadMeta(
                gid = 7L,
                token = "abc123",
                title = "Test Gallery",
                thumbUrl = "https://img.test/thumb.jpg",
                totalPages = 1,
                pageFiles = mapOf(0 to file),
            ),
        )
        val path = store.localImagePath(7L, "abc123", 0)
        assertNotNull(path)
        assertArrayEquals(gifBytes, File(path!!).readBytes())
        assertEquals("Test Gallery", store.meta(7L, "abc123")?.title)
        assertEquals("https://img.test/thumb.jpg", store.meta(7L, "abc123")?.thumbUrl)
        assertTrue((store.meta(7L, "abc123")?.updatedAt ?: 0L) > 0L)
        assertNull(store.localImagePath(7L, "abc123", 1))

        // A fresh store instance reads the same pages back from disk (app restart/resume).
        val reloaded = DownloadStore(root)
        val meta = reloaded.meta(7L, "abc123")
        assertEquals("Test Gallery", meta?.title)
        assertEquals("https://img.test/thumb.jpg", meta?.thumbUrl)
        assertTrue((meta?.updatedAt ?: 0L) > 0L)
        assertEquals(1, meta?.pageFiles?.size)
        assertNotNull(reloaded.localImagePath(7L, "abc123", 0))
        assertTrue(reloaded.dirSize(7L, "abc123") >= gifBytes.size.toLong())
    }

    @Test
    fun reloadDropsMissingFilesAndDeleteRemovesEverything() {
        val root = temp.newFolder("downloads2")
        val store = DownloadStore(root)
        val f0 = store.writePage(8L, "tok", 0, byteArrayOf(1, 2, 3), "img")
        val f1 = store.writePage(8L, "tok", 1, byteArrayOf(4, 5, 6), "img")
        store.saveMeta(
            DownloadMeta(
                gid = 8L,
                token = "tok",
                title = "Keep",
                totalPages = 3,
                pageFiles = mapOf(0 to f0, 1 to f1, 2 to "page-00002.img"),
            ),
        )
        // Page 2 was never written / was deleted on disk; it must not count as downloaded.
        val reloaded = DownloadStore(root)
        assertEquals(setOf(0, 1), reloaded.meta(8L, "tok")?.pageFiles?.keys)
        assertTrue(reloaded.delete(8L, "tok"))
        assertNull(reloaded.meta(8L, "tok"))
        assertTrue(reloaded.allMetas().isEmpty())
        assertNull(reloaded.localImagePath(8L, "tok", 0))
    }

    @Test
    fun deleteAllClearsEveryGallery() {
        val root = temp.newFolder("downloads3")
        val store = DownloadStore(root)
        listOf(1L to "a", 2L to "b").forEach { (gid, token) ->
            val name = store.writePage(gid, token, 0, byteArrayOf(1), "png")
            store.saveMeta(
                DownloadMeta(gid = gid, token = token, totalPages = 1, pageFiles = mapOf(0 to name)),
            )
        }
        assertEquals(2, store.allMetas().size)
        store.deleteAll()
        assertTrue(store.allMetas().isEmpty())
        assertNull(store.localImagePath(1L, "a", 0))
        assertTrue(DownloadStore(root).allMetas().isEmpty())
    }

    @Test
    fun writePageReplacesAnOlderFileForTheSamePage() {
        val root = temp.newFolder("downloads4")
        val store = DownloadStore(root)
        store.writePage(9L, "t", 0, byteArrayOf(1), "img")
        val file = store.writePage(9L, "t", 0, "GIF89a".toByteArray(), "gif")
        assertEquals("page-00000.gif", file)
        val pages = File(root, "9_t/pages").listFiles()!!.map { it.name }
        assertEquals(listOf("page-00000.gif"), pages)
    }
}
