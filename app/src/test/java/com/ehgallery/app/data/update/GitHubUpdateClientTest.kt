package com.ehgallery.app.data.update

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.ServerSocket

class GitHubUpdateClientTest {
    private lateinit var server: MockWebServer
    private val shaA = "a".repeat(64)

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun config(apiBaseUrl: String = server.url("/").toString()) = UpdateConfig(
        owner = "AngelinaSLiliya",
        repo = "eh-acg",
        apiBaseUrl = apiBaseUrl,
    )

    private fun client(clock: () -> Long = System::currentTimeMillis) =
        GitHubUpdateClient(userAgentVersion = "1.2.0", clock = clock)

    /** Enqueues a 200 release JSON whose asset URLs point at this MockWebServer. */
    private fun enqueueRelease(
        tag: String = "v1.2.0",
        body: String = "Release notes body",
        draft: Boolean = false,
        prerelease: Boolean = false,
        assets: List<String>,
        etag: String? = "\"etag-1\"",
    ) {
        val base = server.url("/downloads/").toString()
        val assetsJson = assets.joinToString(",") { name ->
            val size = if (name.endsWith(".apk")) 1024L else 128L
            """{"name":"$name","size":$size,"browser_download_url":"$base$name"}"""
        }
        val json = """{"tag_name":"$tag","name":"EH Acg","body":"$body","draft":$draft,"prerelease":$prerelease,"html_url":"https://github.com/AngelinaSLiliya/eh-acg/releases/tag/$tag","published_at":"2026-12-29T12:00:00Z","assets":[$assetsJson]}"""
        val response = MockResponse().setResponseCode(200).setBody(json)
        if (etag != null) response.setHeader("ETag", etag)
        server.enqueue(response)
    }

    @Test
    fun fetchesLatestReleaseParsesUpdateJsonAndSendsExpectedHeaders() = runBlocking {
        val apkName = "EH-Acg-1.2.0-release.apk"
        enqueueRelease(assets = listOf("update.json", apkName, "SHA256SUMS.txt"))
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"versionName":"1.2.0","versionCode":13,"tag":"v1.2.0","apkAsset":"$apkName","sha256":"${shaA.uppercase()}","size":12345,"notes":"manifest notes"}""",
            ),
        )

        val result = client().fetchLatest(config())

        assertTrue(result is GitHubReleaseResult.Update)
        val update = result as GitHubReleaseResult.Update
        assertEquals("\"etag-1\"", update.etag)
        val release = update.release
        assertEquals("1.2.0", release.versionName)
        assertEquals(13, release.versionCode)
        assertEquals("v1.2.0", release.tag)
        assertEquals(apkName, release.apkAsset)
        assertEquals(shaA, release.sha256)
        assertEquals(12345L, release.size)
        assertEquals("manifest notes", release.notes)
        assertEquals(
            "https://github.com/AngelinaSLiliya/eh-acg/releases/tag/v1.2.0",
            release.htmlUrl,
        )
        assertEquals("2026-12-29T12:00:00Z", release.publishedAt)
        assertEquals(server.url("/downloads/$apkName").toString(), release.downloadUrl)
        // update.json carried a valid sha256, so SHA256SUMS.txt is not fetched.
        assertEquals(2, server.requestCount)

        val latest = server.takeRequest()
        assertEquals("GET", latest.method)
        assertEquals("/repos/AngelinaSLiliya/eh-acg/releases/latest", latest.path)
        assertEquals("EH-Acg/1.2.0", latest.getHeader("User-Agent"))
        assertEquals("application/vnd.github+json", latest.getHeader("Accept"))
        assertEquals("2022-11-28", latest.getHeader("X-GitHub-Api-Version"))
        assertNull(latest.getHeader("If-None-Match"))
        assertNull(latest.getHeader("Authorization"))
        assertNull(latest.getHeader("Cookie"))
        assertNull(latest.getHeader("Referer"))

        val manifest = server.takeRequest()
        assertEquals("/downloads/update.json", manifest.path)
        assertEquals("EH-Acg/1.2.0", manifest.getHeader("User-Agent"))
        assertNull(manifest.getHeader("Cookie"))
        assertNull(manifest.getHeader("Authorization"))
        assertNull(manifest.getHeader("Referer"))
    }

    @Test
    fun sendsIfNoneMatchAndHandlesNotModified() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(304).setHeader("ETag", "\"etag-2\""))
        val result = client().fetchLatest(config(), etag = "\"etag-1\"")
        assertTrue(result is GitHubReleaseResult.UpToDate)
        assertEquals("\"etag-2\"", (result as GitHubReleaseResult.UpToDate).etag)
        val request = server.takeRequest()
        assertEquals("\"etag-1\"", request.getHeader("If-None-Match"))
    }

    @Test
    fun notModifiedWithoutEtagKeepsPreviousEtag() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(304))
        val result = client().fetchLatest(config(), etag = "\"etag-1\"")
        assertTrue(result is GitHubReleaseResult.UpToDate)
        assertEquals("\"etag-1\"", (result as GitHubReleaseResult.UpToDate).etag)
    }

    @Test
    fun rateLimited403UsesRetryAfterSeconds() = runBlocking {
        val now = 1_000_000L
        server.enqueue(
            MockResponse().setResponseCode(403)
                .setHeader("Retry-After", "30")
                .setHeader("X-RateLimit-Remaining", "0"),
        )
        val result = client(clock = { now }).fetchLatest(config())
        assertTrue(result is GitHubReleaseResult.RateLimited)
        assertEquals(30_000L, (result as GitHubReleaseResult.RateLimited).retryAfterMs)
    }

    @Test
    fun rateLimited429UsesRateLimitResetWhenRemainingIsZero() = runBlocking {
        val now = 1_000_000L
        server.enqueue(
            MockResponse().setResponseCode(429)
                .setHeader("X-RateLimit-Remaining", "0")
                .setHeader("X-RateLimit-Reset", ((now + 120_000L) / 1000L).toString()),
        )
        val result = client(clock = { now }).fetchLatest(config())
        assertTrue(result is GitHubReleaseResult.RateLimited)
        assertEquals(120_000L, (result as GitHubReleaseResult.RateLimited).retryAfterMs)
    }

    @Test
    fun rateLimitedFallsBackToDefaultBackoffWithoutHeaders() = runBlocking {
        val now = 1_000_000L
        server.enqueue(MockResponse().setResponseCode(403).setBody("""{"message":"forbidden"}"""))
        val result = client(clock = { now }).fetchLatest(config())
        assertTrue(result is GitHubReleaseResult.RateLimited)
        assertEquals(
            RateLimitHeaders.DEFAULT_BACKOFF_MS,
            (result as GitHubReleaseResult.RateLimited).retryAfterMs,
        )
    }

    @Test
    fun notFoundOn404() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(404).setBody("""{"message":"Not Found"}"""),
        )
        val result = client().fetchLatest(config())
        assertTrue(result is GitHubReleaseResult.NotFound)
        assertEquals("未找到可用发布。", (result as GitHubReleaseResult.NotFound).message)
    }

    @Test
    fun networkFailureReturnsNetworkErrorWithoutThrowing() = runBlocking {
        val unusedPort = ServerSocket(0).use { it.localPort }
        val result = client().fetchLatest(
            config(apiBaseUrl = "http://127.0.0.1:$unusedPort"),
        )
        assertTrue(result is GitHubReleaseResult.NetworkError)
        val error = result as GitHubReleaseResult.NetworkError
        assertTrue(error.message.contains("GitHub"))
        assertNotNull(error.cause)
    }

    @Test
    fun serverErrorReturnsNetworkError() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(500).setBody("oops"))
        val result = client().fetchLatest(config())
        assertTrue(result is GitHubReleaseResult.NetworkError)
        assertTrue((result as GitHubReleaseResult.NetworkError).message.contains("500"))
    }

    @Test
    fun malformedReleaseJsonReturnsNetworkError() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("not-json"))
        val result = client().fetchLatest(config())
        assertTrue(result is GitHubReleaseResult.NetworkError)
        assertTrue((result as GitHubReleaseResult.NetworkError).message.contains("解析"))
    }

    @Test
    fun draftAndPrereleaseReleasesAreNotOffered() = runBlocking {
        enqueueRelease(draft = true, assets = listOf("EH-Acg-1.2.0-release.apk"))
        enqueueRelease(prerelease = true, assets = listOf("EH-Acg-1.2.0-release.apk"))
        val draftResult = client().fetchLatest(config())
        val preResult = client().fetchLatest(config())
        assertTrue(draftResult is GitHubReleaseResult.NotFound)
        assertTrue(preResult is GitHubReleaseResult.NotFound)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun fallsBackToReleaseApkAndSha256SumsWithoutUpdateJson() = runBlocking {
        val apkName = "EH-Acg-1.2.0-release.apk"
        enqueueRelease(
            tag = "v1.2.0",
            body = "Body notes",
            assets = listOf("EH-Acg-1.2.0-debug.apk", apkName, "SHA256SUMS.txt"),
        )
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                "${"c".repeat(64)}  EH-Acg-1.2.0-debug.apk\n$shaA  ./$apkName\n",
            ),
        )

        val result = client().fetchLatest(config())

        assertTrue(result is GitHubReleaseResult.Update)
        val release = (result as GitHubReleaseResult.Update).release
        assertEquals("1.2.0", release.versionName)
        assertEquals(0, release.versionCode)
        assertEquals("v1.2.0", release.tag)
        assertEquals(apkName, release.apkAsset)
        assertEquals(shaA, release.sha256)
        assertEquals("Body notes", release.notes)
        assertEquals(1024L, release.size)
        assertEquals(2, server.requestCount)
        assertEquals("/repos/AngelinaSLiliya/eh-acg/releases/latest", server.takeRequest().path)
        assertEquals("/downloads/SHA256SUMS.txt", server.takeRequest().path)
    }

    @Test
    fun updateJsonWithoutShaFallsBackToSha256Sums() = runBlocking {
        val apkName = "EH-Acg-1.2.0-release.apk"
        enqueueRelease(assets = listOf("update.json", apkName, "SHA256SUMS.txt"))
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"versionName":"1.2.0","versionCode":13,"tag":"v1.2.0","apkAsset":"$apkName","sha256":"","size":0,"notes":"manifest notes"}""",
            ),
        )
        server.enqueue(
            MockResponse().setResponseCode(200).setBody("$shaA  $apkName\n"),
        )

        val result = client().fetchLatest(config())

        assertTrue(result is GitHubReleaseResult.Update)
        val release = (result as GitHubReleaseResult.Update).release
        assertEquals(shaA, release.sha256)
        assertEquals(13, release.versionCode)
        assertEquals("manifest notes", release.notes)
        // manifest size 0 -> falls back to the GitHub asset size
        assertEquals(1024L, release.size)
        assertEquals(3, server.requestCount)
    }

    @Test
    fun updateJsonFetchFailureFallsBackToSumsAndReleaseMetadata() = runBlocking {
        val apkName = "EH-Acg-1.2.0-release.apk"
        enqueueRelease(
            tag = "v1.2.0",
            body = "Body notes",
            assets = listOf("update.json", apkName, "SHA256SUMS.txt"),
        )
        server.enqueue(MockResponse().setResponseCode(500)) // update.json fetch fails
        server.enqueue(MockResponse().setResponseCode(200).setBody("$shaA  $apkName\n"))

        val result = client().fetchLatest(config())

        assertTrue(result is GitHubReleaseResult.Update)
        val release = (result as GitHubReleaseResult.Update).release
        assertEquals("1.2.0", release.versionName)
        assertEquals(0, release.versionCode)
        assertEquals(shaA, release.sha256)
        assertEquals("Body notes", release.notes)
        assertEquals(3, server.requestCount)
    }

    @Test
    fun releaseWithoutApkAssetIsNotFound() = runBlocking {
        enqueueRelease(assets = listOf("SHA256SUMS.txt"))
        val result = client().fetchLatest(config())
        assertTrue(result is GitHubReleaseResult.NotFound)
        assertEquals(
            "发布中未找到可安装的 APK 文件。",
            (result as GitHubReleaseResult.NotFound).message,
        )
        assertEquals(1, server.requestCount)
    }
}
