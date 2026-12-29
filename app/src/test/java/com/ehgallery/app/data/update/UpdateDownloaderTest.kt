package com.ehgallery.app.data.update

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.TimeUnit

class UpdateDownloaderTest {
    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun release(
        url: String,
        bytes: ByteArray,
        assetName: String = "EH-Acg-1.2.0-release.apk",
        sha: String? = Sha256.hex(bytes),
        size: Long = bytes.size.toLong(),
    ) = UpdateRelease(
        versionName = "1.2.0",
        versionCode = 13,
        tag = "v1.2.0",
        apkAsset = assetName,
        sha256 = sha,
        size = size,
        notes = "notes",
        htmlUrl = "https://github.com/AngelinaSLiliya/eh-acg/releases/tag/v1.2.0",
        publishedAt = "2026-12-29T12:00:00Z",
        downloadUrl = url,
    )

    private fun downloader(dir: File) =
        HttpUpdateDownloader(downloadDir = dir, userAgentVersion = "1.2.0")

    @Test
    fun downloadsStreamsVerifiesSha256AndCleansOldPackages() = runBlocking {
        val bytes = ByteArray(300_000) { (it * 7 + 3).toByte() }
        val dir = temp.newFolder("updates")
        val oldApk = File(dir, "old-release.apk").apply { writeBytes(ByteArray(10)) }
        val oldPart = File(dir, "stale.apk.part").apply { writeBytes(ByteArray(5)) }
        val assetName = "EH-Acg-1.2.0-release.apk"
        val url = server.url("/downloads/$assetName").toString()
        server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(bytes)))
        val progress = mutableListOf<Pair<Long, Long>>()

        val result = downloader(dir).download(release(url, bytes)) { read, total ->
            progress += read to total
        }

        assertTrue(result is UpdateDownloadResult.Success)
        val success = result as UpdateDownloadResult.Success
        assertArrayEquals(bytes, success.file.readBytes())
        assertEquals(bytes.size.toLong(), success.bytes)
        assertEquals(Sha256.hex(bytes), success.sha256)
        assertEquals(assetName, success.file.name)
        assertEquals(dir.absolutePath, success.file.parentFile?.absolutePath)
        assertTrue(progress.isNotEmpty())
        assertEquals(0L, progress.first().first)
        assertEquals(bytes.size.toLong(), progress.last().first)
        assertEquals(bytes.size.toLong(), progress.last().second)
        assertTrue(progress.any { it.first > 0L && it.first < bytes.size.toLong() })
        assertFalse(oldApk.exists())
        assertFalse(oldPart.exists())
        assertFalse(File(dir, "$assetName.part").exists())
        assertEquals(setOf(assetName), dir.listFiles().orEmpty().map { it.name }.toSet())

        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/downloads/$assetName", request.path)
        assertEquals("EH-Acg/1.2.0", request.getHeader("User-Agent"))
        assertNull(request.getHeader("Cookie"))
        assertNull(request.getHeader("Authorization"))
        assertNull(request.getHeader("Referer"))
    }

    @Test
    fun checksumMismatchDeletesFileAndFails() = runBlocking {
        val bytes = ByteArray(10_000) { it.toByte() }
        val dir = temp.newFolder("mismatch")
        val assetName = "EH-Acg-1.2.0-release.apk"
        server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(bytes)))
        val result = downloader(dir).download(
            release(
                url = server.url("/downloads/$assetName").toString(),
                bytes = bytes,
                sha = "0".repeat(64),
            ),
        )
        assertTrue(result is UpdateDownloadResult.Failure)
        val failure = result as UpdateDownloadResult.Failure
        assertEquals(UpdateErrorKind.CHECKSUM_MISMATCH, failure.kind)
        assertTrue(failure.message.contains("SHA-256"))
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun missingChecksumIsRefusedWithoutAnyRequest() = runBlocking {
        val dir = temp.newFolder("missing-sha")
        val bytes = byteArrayOf(1, 2, 3, 4)
        val result = downloader(dir).download(
            release(
                url = server.url("/downloads/app.apk").toString(),
                bytes = bytes,
                sha = null,
            ),
        )
        assertTrue(result is UpdateDownloadResult.Failure)
        assertEquals(UpdateErrorKind.CHECKSUM_MISSING, (result as UpdateDownloadResult.Failure).kind)
        assertEquals(0, server.requestCount)
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun invalidChecksumFormatIsRefused() = runBlocking {
        val dir = temp.newFolder("bad-sha")
        val bytes = byteArrayOf(1, 2, 3, 4)
        val result = downloader(dir).download(
            release(
                url = server.url("/downloads/app.apk").toString(),
                bytes = bytes,
                sha = "not-a-sha256",
            ),
        )
        assertTrue(result is UpdateDownloadResult.Failure)
        assertEquals(UpdateErrorKind.CHECKSUM_MISSING, (result as UpdateDownloadResult.Failure).kind)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun sizeMismatchDeletesFile() = runBlocking {
        val bytes = ByteArray(5_000) { it.toByte() }
        val dir = temp.newFolder("size-mismatch")
        val assetName = "EH-Acg-1.2.0-release.apk"
        server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(bytes)))
        val result = downloader(dir).download(
            release(
                url = server.url("/downloads/$assetName").toString(),
                bytes = bytes,
                size = bytes.size + 1L,
            ),
        )
        assertTrue(result is UpdateDownloadResult.Failure)
        assertEquals(UpdateErrorKind.SIZE_MISMATCH, (result as UpdateDownloadResult.Failure).kind)
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun safeFilenamePreventsTraversal() = runBlocking {
        val bytes = "fake-apk".toByteArray()
        val dir = temp.newFolder("traversal")
        val oldApk = File(dir, "old.apk").apply { writeBytes(byteArrayOf(1)) }
        val url = server.url("/downloads/app.apk").toString()
        server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(bytes)))

        val result = downloader(dir).download(
            release(url = url, bytes = bytes, assetName = "../../evil name.apk"),
        )

        assertTrue(result is UpdateDownloadResult.Success)
        val success = result as UpdateDownloadResult.Success
        assertEquals("evil_name.apk", success.file.name)
        assertEquals(dir.absolutePath, success.file.parentFile?.absolutePath)
        assertFalse(oldApk.exists())
        assertFalse(File(dir.parentFile, "evil name.apk").exists())
    }

    @Test
    fun httpErrorFailsWithoutLeavingFiles() = runBlocking {
        val dir = temp.newFolder("http-error")
        val bytes = byteArrayOf(1, 2, 3)
        server.enqueue(MockResponse().setResponseCode(500))
        val result = downloader(dir).download(
            release(url = server.url("/downloads/app.apk").toString(), bytes = bytes),
        )
        assertTrue(result is UpdateDownloadResult.Failure)
        val failure = result as UpdateDownloadResult.Failure
        assertEquals(UpdateErrorKind.DOWNLOAD_FAILED, failure.kind)
        assertTrue(failure.message.contains("500"))
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun cancellingDuringDownloadRemovesPartialFile() = runBlocking {
        val bytes = ByteArray(256_000) { (it % 251).toByte() }
        val dir = temp.newFolder("cancel")
        val assetName = "EH-Acg-1.2.0-release.apk"
        val url = server.url("/downloads/$assetName").toString()
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setBody(Buffer().write(bytes))
                .throttleBody(16 * 1024, 100, TimeUnit.MILLISECONDS),
        )
        val firstProgress = CompletableDeferred<Long>()
        var outcome: Result<UpdateDownloadResult>? = null
        val job = launch(Dispatchers.Default) {
            outcome = runCatching {
                downloader(dir).download(release(url, bytes)) { read, _ ->
                    if (read > 0L) firstProgress.complete(read)
                }
            }
        }
        withTimeout(5_000L) { firstProgress.await() }
        job.cancelAndJoin()

        assertTrue(outcome?.isFailure == true)
        assertTrue(outcome?.exceptionOrNull() is CancellationException)
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun cleanupOldDownloadsKeepsGivenFileAndUnrelatedFiles() {
        val dir = temp.newFolder("cleanup")
        val keep = File(dir, "keep.apk").apply { writeBytes(byteArrayOf(1)) }
        val oldApk = File(dir, "old.apk").apply { writeBytes(byteArrayOf(2)) }
        val part = File(dir, "old.apk.part").apply { writeBytes(byteArrayOf(3)) }
        val other = File(dir, "notes.txt").apply { writeText("keep me") }
        downloader(dir).cleanupOldDownloads(keep = keep)
        assertTrue(keep.exists())
        assertFalse(oldApk.exists())
        assertFalse(part.exists())
        assertTrue(other.exists())
    }
}
