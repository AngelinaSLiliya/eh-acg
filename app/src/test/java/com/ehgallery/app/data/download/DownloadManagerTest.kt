package com.ehgallery.app.data.download

import com.ehgallery.app.data.model.GalleryCategory
import com.ehgallery.app.data.model.GalleryDetail
import com.ehgallery.app.data.model.GalleryPage
import com.ehgallery.app.data.model.GalleryPageRef
import com.ehgallery.app.data.net.EhException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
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
import java.io.IOException

class DownloadManagerTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun galleryDetail(pages: Int) = GalleryDetail(
        gid = 42L,
        token = "tok",
        title = "Download Test",
        category = GalleryCategory.NON_H,
        pages = pages,
        thumbUrl = "https://img.test/thumb.jpg",
        previewPages = (0 until pages).map { GalleryPageRef(index = it, token = "p$it") },
    )

    private fun jpeg(seed: Int): ByteArray =
        byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), seed.toByte()) +
            ByteArray(32) { seed.toByte() }

    private suspend fun awaitState(
        manager: DownloadManager,
        timeoutMs: Long = 10_000L,
    ): GalleryDownloadState = withTimeout(timeoutMs) {
        var state = manager.state(42L, "tok")
        while (state.isActive) {
            delay(10)
            state = manager.state(42L, "tok")
        }
        state
    }

    private fun manager(
        store: DownloadStore,
        pageProvider: suspend (Long, String, GalleryPageRef) -> GalleryPage,
        imageProvider: suspend (String) -> ByteArray,
        pages: Int = 3,
    ) = DownloadManager(
        store = store,
        scope = scope,
        detailProvider = { _, _ -> galleryDetail(pages) },
        pageProvider = pageProvider,
        imageProvider = imageProvider,
        previewChunkProvider = { _, _, _ -> emptyList() },
        retryDelayMs = 1L,
        pageIntervalMs = 1L,
    )

    private fun defaultPageProvider(): suspend (Long, String, GalleryPageRef) -> GalleryPage =
        { _, _, ref -> GalleryPage(index = ref.index, imageUrl = "https://img.test/${ref.index}.jpg") }

    @Test
    fun downloadsAllPagesToLocalFiles() = runBlocking {
        val store = DownloadStore(temp.newFolder("all"))
        val mgr = manager(store, defaultPageProvider(), { url ->
            jpeg(url.substringAfterLast('/').substringBefore('.').toInt())
        })
        mgr.start(42L, "tok", "Download Test", 3)
        val state = awaitState(mgr)
        assertEquals(DownloadStatus.COMPLETED, state.status)
        assertEquals(3, state.downloadedPages)
        assertEquals(3, state.totalPages)
        assertEquals(0, state.failedPages)
        assertTrue(state.bytes > 0L)
        assertNull(state.error)
        assertEquals("https://img.test/thumb.jpg", state.thumbUrl)
        assertTrue(state.updatedAt > 0L)
        for (index in 0..2) {
            val path = mgr.localImagePath(42L, "tok", index)
            assertNotNull("page $index should exist locally", path)
            assertTrue(path!!.endsWith(".jpg"))
            assertArrayEquals(jpeg(index), File(path).readBytes())
        }
        val meta = mgr.meta(42L, "tok")
        assertEquals("Download Test", meta?.title)
        assertEquals(3, meta?.pageFiles?.size)
        assertEquals("https://img.test/thumb.jpg", meta?.thumbUrl)
        assertTrue((meta?.updatedAt ?: 0L) > 0L)
    }

    @Test
    fun cancelKeepsFinishedPagesAndResumeSkipsThem() = runBlocking {
        val store = DownloadStore(temp.newFolder("cancel"))
        val gate = CompletableDeferred<Unit>()
        var blockSecond = true
        val mgr = manager(
            store = store,
            pageProvider = { _, _, ref ->
                if (ref.index == 1 && blockSecond) gate.await()
                GalleryPage(index = ref.index, imageUrl = "https://img.test/${ref.index}.jpg")
            },
            imageProvider = { jpeg(0) },
        )
        mgr.start(42L, "tok", "Download Test", 3)
        withTimeout(5_000L) {
            while (mgr.state(42L, "tok").downloadedPages < 1) delay(10)
        }
        mgr.cancel(42L, "tok")
        val cancelled = awaitState(mgr)
        assertEquals(DownloadStatus.PARTIAL, cancelled.status)
        assertEquals(1, cancelled.downloadedPages)
        assertEquals("https://img.test/thumb.jpg", cancelled.thumbUrl)
        assertTrue(cancelled.updatedAt > 0L)
        assertNotNull(mgr.localImagePath(42L, "tok", 0))
        assertNull(mgr.localImagePath(42L, "tok", 1))

        blockSecond = false
        mgr.start(42L, "tok", "Download Test", 3)
        val resumed = awaitState(mgr)
        assertEquals(DownloadStatus.COMPLETED, resumed.status)
        assertEquals(3, resumed.downloadedPages)
        assertEquals(0, resumed.failedPages)
        assertNull(resumed.error)
        assertEquals("https://img.test/thumb.jpg", resumed.thumbUrl)
        assertTrue(resumed.updatedAt > 0L)
    }

    @Test
    fun failedPageIsReportedAndRetriedWhenContinuing() = runBlocking {
        val store = DownloadStore(temp.newFolder("retry"))
        var failIndex = 1
        val mgr = manager(
            store = store,
            pageProvider = { _, _, ref ->
                if (ref.index == failIndex) throw EhException.Network(IOException("boom"))
                GalleryPage(index = ref.index, imageUrl = "https://img.test/${ref.index}.jpg")
            },
            imageProvider = { jpeg(0) },
        )
        mgr.start(42L, "tok", "Download Test", 3)
        val first = awaitState(mgr)
        assertEquals(DownloadStatus.PARTIAL, first.status)
        assertEquals(2, first.downloadedPages)
        assertEquals(1, first.failedPages)
        assertNotNull(first.error)
        assertNull(mgr.localImagePath(42L, "tok", 1))

        failIndex = -1
        mgr.start(42L, "tok", "Download Test", 3)
        val second = awaitState(mgr)
        assertEquals(DownloadStatus.COMPLETED, second.status)
        assertEquals(3, second.downloadedPages)
        assertEquals(0, second.failedPages)
        assertNull(second.error)
        assertEquals("https://img.test/thumb.jpg", second.thumbUrl)
    }

    @Test
    fun deleteRemovesFilesAndState() = runBlocking {
        val store = DownloadStore(temp.newFolder("delete"))
        val root = temp.root
        val mgr = manager(store, defaultPageProvider(), { jpeg(0) })
        mgr.start(42L, "tok", "Download Test", 2)
        assertEquals(DownloadStatus.COMPLETED, awaitState(mgr).status)
        mgr.delete(42L, "tok")
        val state = mgr.state(42L, "tok")
        assertFalse(state.hasDownload)
        assertFalse(state.isActive)
        assertNull(mgr.localImagePath(42L, "tok", 0))
        assertTrue(store.allMetas().isEmpty())
        assertFalse(File(root, "delete/42_tok").exists())
    }

    @Test
    fun thumbUrlAndUpdatedAtAreRestoredFromMetaAndRefreshedWhileDownloading() = runBlocking {
        val store = DownloadStore(temp.newFolder("thumb"))
        val firstPage = store.writePage(42L, "tok", 0, jpeg(0), "jpg")
        store.saveMeta(
            DownloadMeta(
                gid = 42L,
                token = "tok",
                title = "Seeded",
                thumbUrl = "https://img.test/old-thumb.jpg",
                totalPages = 3,
                pageFiles = mapOf(0 to firstPage),
            ),
        )
        val seededAt = store.meta(42L, "tok")?.updatedAt ?: 0L
        assertTrue(seededAt > 0L)

        val detailGate = CompletableDeferred<Unit>()
        val mgr = DownloadManager(
            store = store,
            scope = scope,
            detailProvider = { _, _ ->
                detailGate.await()
                galleryDetail(3)
            },
            pageProvider = defaultPageProvider(),
            imageProvider = { jpeg(0) },
            previewChunkProvider = { _, _, _ -> emptyList() },
            retryDelayMs = 1L,
            pageIntervalMs = 1L,
        )

        // Initial states are rebuilt from meta.json: cover, timestamp and partial progress.
        val restored = mgr.state(42L, "tok")
        assertEquals(DownloadStatus.PARTIAL, restored.status)
        assertEquals(1, restored.downloadedPages)
        assertEquals("https://img.test/old-thumb.jpg", restored.thumbUrl)
        assertEquals(seededAt, restored.updatedAt)

        // Starting keeps the remembered cover until the detail response arrives.
        mgr.start(42L, "tok", "Download Test", 3)
        val started = mgr.state(42L, "tok")
        assertEquals(DownloadStatus.DOWNLOADING, started.status)
        assertEquals("https://img.test/old-thumb.jpg", started.thumbUrl)
        assertTrue(started.updatedAt > 0L)

        // The detail's cover replaces it, and the final state carries a fresh timestamp.
        detailGate.complete(Unit)
        val done = awaitState(mgr)
        assertEquals(DownloadStatus.COMPLETED, done.status)
        assertEquals(3, done.downloadedPages)
        assertEquals("https://img.test/thumb.jpg", done.thumbUrl)
        assertTrue(done.updatedAt > 0L)
        assertEquals("https://img.test/thumb.jpg", mgr.meta(42L, "tok")?.thumbUrl)
    }

    @Test
    fun detailFailureBeforeMetaKeepsErrorStateAndCanBeRetried() = runBlocking {
        val store = DownloadStore(temp.newFolder("detail-fail"))
        var failDetail = true
        val mgr = DownloadManager(
            store = store,
            scope = scope,
            detailProvider = { _, _ ->
                if (failDetail) throw EhException.Network(IOException("offline"))
                galleryDetail(3)
            },
            pageProvider = defaultPageProvider(),
            imageProvider = { jpeg(0) },
            previewChunkProvider = { _, _, _ -> emptyList() },
            retryDelayMs = 1L,
            pageIntervalMs = 1L,
        )

        // The first attempt fails while fetching the detail, before meta.json exists.
        mgr.start(42L, "tok", "Download Test", 3)
        val failed = awaitState(mgr)
        assertNull(mgr.meta(42L, "tok"))
        assertFalse(failed.isActive)
        assertFalse(failed.hasDownload)
        assertEquals(DownloadStatus.IDLE, failed.status)
        assertEquals("Download Test", failed.title)
        assertEquals(3, failed.totalPages)
        assertEquals(0, failed.downloadedPages)
        assertEquals(0, failed.failedPages)
        assertEquals(0L, failed.bytes)
        assertEquals("", failed.thumbUrl)
        assertNotNull(failed.error)
        assertTrue(failed.error!!.isNotBlank())
        assertTrue(failed.updatedAt > 0L)

        // The retained entry can be retried (History passes title/totalPages back).
        // The state is published just before the job leaves the active map, so
        // retry until the new job is accepted.
        failDetail = false
        withTimeout(5_000L) {
            while (true) {
                val before = mgr.state(42L, "tok")
                mgr.start(42L, "tok", failed.title, failed.totalPages)
                // An accepted retry replaces the failed state with a fresh
                // instance (downloading, possibly already completed); a rejected
                // one leaves the same instance in place while the old job ends.
                if (mgr.state(42L, "tok") !== before) break
                delay(10)
            }
        }
        val done = awaitState(mgr)
        assertEquals(DownloadStatus.COMPLETED, done.status)
        assertEquals(3, done.downloadedPages)
        assertEquals(0, done.failedPages)
        assertNull(done.error)
        assertEquals("https://img.test/thumb.jpg", done.thumbUrl)
        assertTrue(done.updatedAt > 0L)
        assertNotNull(mgr.localImagePath(42L, "tok", 0))
    }

    @Test
    fun failedStateBeforeMetaCanBeDeleted() = runBlocking {
        val store = DownloadStore(temp.newFolder("detail-fail-delete"))
        val mgr = DownloadManager(
            store = store,
            scope = scope,
            detailProvider = { _, _ -> throw EhException.Network(IOException("offline")) },
            pageProvider = defaultPageProvider(),
            imageProvider = { jpeg(0) },
            previewChunkProvider = { _, _, _ -> emptyList() },
            retryDelayMs = 1L,
            pageIntervalMs = 1L,
        )
        mgr.start(42L, "tok", "Download Test", 3)
        val failed = awaitState(mgr)
        assertEquals(DownloadStatus.IDLE, failed.status)
        assertNotNull(failed.error)
        assertNull(mgr.meta(42L, "tok"))

        mgr.delete(42L, "tok")
        val afterDelete = mgr.state(42L, "tok")
        assertFalse(afterDelete.isActive)
        assertFalse(afterDelete.hasDownload)
        assertNull(afterDelete.error)
        assertNull(mgr.meta(42L, "tok"))
        assertTrue(store.allMetas().isEmpty())
    }
}
