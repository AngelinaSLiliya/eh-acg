package com.ehgallery.app.data.update

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GitHubUpdateClientRoutingTest {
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

    private fun config() = UpdateConfig(
        owner = "AngelinaSLiliya",
        repo = "eh-acg",
        apiBaseUrl = server.url("/").toString(),
    )

    private fun client(clock: () -> Long = System::currentTimeMillis) =
        GitHubUpdateClient(userAgentVersion = "1.3.1", clock = clock)

    /**
     * GitHub release JSON for a list element. Asset URLs are scoped by tag so
     * each candidate's `update.json` has a distinct path.
     */
    private fun releaseJson(
        tag: String,
        assets: List<String> = listOf("update.json", "EH-Acg-${tag.removePrefix("v")}-release.apk"),
        draft: Boolean = false,
        prerelease: Boolean = false,
    ): String {
        val base = server.url("/downloads/$tag/").toString()
        val assetsJson = assets.joinToString(",") { name ->
            val size = if (name.endsWith(".apk")) 1024L else 128L
            """{"name":"$name","size":$size,"browser_download_url":"$base$name"}"""
        }
        return """{"tag_name":"$tag","name":"EH Acg $tag","body":"Body $tag","draft":$draft,"prerelease":$prerelease,"html_url":"https://github.com/AngelinaSLiliya/eh-acg/releases/tag/$tag","published_at":"2026-12-29T12:00:00Z","assets":[$assetsJson]}"""
    }

    private fun enqueueList(vararg releases: String, etag: String? = null) {
        val response = MockResponse().setResponseCode(200)
            .setBody(releases.joinToString(",", prefix = "[", postfix = "]"))
        if (etag != null) response.setHeader("ETag", etag)
        server.enqueue(response)
    }

    /**
     * Enqueues a 200 `update.json` body. A null [minFromVersionCode] omits the
     * field entirely (legacy manifest).
     */
    private fun enqueueManifest(
        versionName: String,
        versionCode: Int,
        minFromVersionCode: Int? = 0,
        apkAsset: String = "EH-Acg-$versionName-release.apk",
        sha: String = shaA,
    ) {
        val gate = if (minFromVersionCode == null) "" else ""","minFromVersionCode":$minFromVersionCode"""
        val manifest = """{"versionName":"$versionName","versionCode":$versionCode,"tag":"v$versionName","apkAsset":"$apkAsset","sha256":"$sha","size":2048,"notes":"Manifest $versionName"$gate}"""
        server.enqueue(MockResponse().setResponseCode(200).setBody(manifest))
    }

    @Test
    fun selectsHighestEligibleIntermediateAndSendsExpectedListRequest() = runBlocking {
        enqueueList(
            releaseJson("v1.3.3"),
            releaseJson("v1.3.2"),
            releaseJson("v1.3.1"),
            etag = "\"list-etag\"",
        )
        // Every published candidate's update.json is read, in list order.
        enqueueManifest("1.3.3", versionCode = 19, minFromVersionCode = 18)
        enqueueManifest("1.3.2", versionCode = 18, minFromVersionCode = 17)
        enqueueManifest("1.3.1", versionCode = 17, minFromVersionCode = 0)

        val result = client().fetchEligibleRelease(
            config = config(),
            currentVersionCode = 17,
            currentVersionName = "1.3.1",
        )

        assertTrue(result is GitHubReleaseResult.Update)
        val update = result as GitHubReleaseResult.Update
        val selected = update.release
        assertEquals("1.3.2", selected.versionName)
        assertEquals(18, selected.versionCode)
        assertEquals(17, selected.minFromVersionCode)
        assertEquals("v1.3.2", selected.tag)
        assertEquals("EH-Acg-1.3.2-release.apk", selected.apkAsset)
        assertEquals(shaA, selected.sha256)
        assertEquals("Manifest 1.3.2", selected.notes)
        assertEquals(2048L, selected.size)
        assertEquals(
            server.url("/downloads/v1.3.2/EH-Acg-1.3.2-release.apk").toString(),
            selected.downloadUrl,
        )
        // The list response's ETag is exposed as-is; the manager does not store it.
        assertEquals("\"list-etag\"", update.etag)

        assertEquals(4, server.requestCount)
        val list = server.takeRequest()
        assertEquals("GET", list.method)
        assertEquals("/repos/AngelinaSLiliya/eh-acg/releases?per_page=30", list.path)
        assertEquals("EH-Acg/1.3.1", list.getHeader("User-Agent"))
        assertEquals("application/vnd.github+json", list.getHeader("Accept"))
        assertEquals("2022-11-28", list.getHeader("X-GitHub-Api-Version"))
        assertNull(list.getHeader("If-None-Match"))
        assertNull(list.getHeader("Authorization"))
        assertNull(list.getHeader("Cookie"))
        assertNull(list.getHeader("Referer"))
        assertEquals("/downloads/v1.3.3/update.json", server.takeRequest().path)
        assertEquals("/downloads/v1.3.2/update.json", server.takeRequest().path)
        assertEquals("/downloads/v1.3.1/update.json", server.takeRequest().path)
    }

    @Test
    fun skipsDraftPrereleaseMissingApkMissingChecksumMissingManifestAndMalformedCandidates() =
        runBlocking {
            enqueueList(
                releaseJson("v2.0.0", draft = true),
                releaseJson("v1.3.9", prerelease = true),
                releaseJson("v1.3.8", assets = listOf("update.json")), // no APK
                releaseJson("v1.3.7"), // manifest has no checksum, no SHA256SUMS
                releaseJson("v1.3.6", assets = listOf("EH-Acg-1.3.6-release.apk")), // no update.json
                releaseJson("v1.3.5"), // malformed update.json
                releaseJson("v1.3.4"), // highest valid candidate
                releaseJson("v1.3.2"), // lower valid candidate
            )
            // Draft/prerelease are skipped before any asset is fetched.
            enqueueManifest("1.3.8", versionCode = 20, minFromVersionCode = 17)
            enqueueManifest("1.3.7", versionCode = 20, minFromVersionCode = 17, sha = "")
            server.enqueue(MockResponse().setResponseCode(200).setBody("not-json"))
            enqueueManifest("1.3.4", versionCode = 21, minFromVersionCode = 17)
            enqueueManifest("1.3.2", versionCode = 18, minFromVersionCode = 17)

            val result = client().fetchEligibleRelease(
                config = config(),
                currentVersionCode = 17,
                currentVersionName = "1.3.1",
            )

            assertTrue(result is GitHubReleaseResult.Update)
            val selected = (result as GitHubReleaseResult.Update).release
            assertEquals("1.3.4", selected.versionName)
            assertEquals(21, selected.versionCode)
            assertEquals(17, selected.minFromVersionCode)

            // list + manifests for 1.3.8, 1.3.7, 1.3.5, 1.3.4, 1.3.2.
            assertEquals(6, server.requestCount)
            assertEquals(
                "/repos/AngelinaSLiliya/eh-acg/releases?per_page=30",
                server.takeRequest().path,
            )
            assertEquals("/downloads/v1.3.8/update.json", server.takeRequest().path)
            assertEquals("/downloads/v1.3.7/update.json", server.takeRequest().path)
            assertEquals("/downloads/v1.3.5/update.json", server.takeRequest().path)
            assertEquals("/downloads/v1.3.4/update.json", server.takeRequest().path)
            assertEquals("/downloads/v1.3.2/update.json", server.takeRequest().path)
        }

    @Test
    fun routingCandidateFallsBackToSha256SumsAndDefaultsMissingGateToZero() = runBlocking {
        enqueueList(
            releaseJson(
                tag = "v1.3.2",
                assets = listOf("update.json", "EH-Acg-1.3.2-release.apk", "SHA256SUMS.txt"),
            ),
        )
        enqueueManifest("1.3.2", versionCode = 18, minFromVersionCode = null, sha = "")
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setBody("$shaA  EH-Acg-1.3.2-release.apk\n"),
        )

        val result = client().fetchEligibleRelease(
            config = config(),
            currentVersionCode = 17,
            currentVersionName = "1.3.1",
        )

        assertTrue(result is GitHubReleaseResult.Update)
        val selected = (result as GitHubReleaseResult.Update).release
        assertEquals("1.3.2", selected.versionName)
        assertEquals(18, selected.versionCode)
        assertEquals(0, selected.minFromVersionCode)
        assertEquals(shaA, selected.sha256)
        assertEquals(3, server.requestCount)
        assertEquals(
            "/repos/AngelinaSLiliya/eh-acg/releases?per_page=30",
            server.takeRequest().path,
        )
        assertEquals("/downloads/v1.3.2/update.json", server.takeRequest().path)
        assertEquals("/downloads/v1.3.2/SHA256SUMS.txt", server.takeRequest().path)
    }

    @Test
    fun returnsNotFoundWhenOnlyGatedOrNotNewerCandidatesExist() = runBlocking {
        enqueueList(
            releaseJson("v1.3.3"),
            releaseJson("v1.3.2"),
            releaseJson("v1.3.1"),
        )
        enqueueManifest("1.3.3", versionCode = 19, minFromVersionCode = 18)
        enqueueManifest("1.3.2", versionCode = 18, minFromVersionCode = 18)
        enqueueManifest("1.3.1", versionCode = 17, minFromVersionCode = 0)

        val result = client().fetchEligibleRelease(
            config = config(),
            currentVersionCode = 17,
            currentVersionName = "1.3.1",
        )

        assertTrue(result is GitHubReleaseResult.NotFound)
        assertEquals(
            UPDATE_NO_ELIGIBLE_MESSAGE,
            (result as GitHubReleaseResult.NotFound).message,
        )
        assertEquals(4, server.requestCount)
    }

    @Test
    fun emptyReleaseListIsNoEligibleNotFound() = runBlocking {
        enqueueList()

        val result = client().fetchEligibleRelease(
            config = config(),
            currentVersionCode = 17,
            currentVersionName = "1.3.1",
        )

        assertTrue(result is GitHubReleaseResult.NotFound)
        assertEquals(
            UPDATE_NO_ELIGIBLE_MESSAGE,
            (result as GitHubReleaseResult.NotFound).message,
        )
        assertEquals(1, server.requestCount)
    }

    @Test
    fun listRateLimitReturnsRateLimitedWithRetryAfter() = runBlocking {
        val now = 1_000_000L
        server.enqueue(
            MockResponse().setResponseCode(403)
                .setHeader("Retry-After", "30")
                .setHeader("X-RateLimit-Remaining", "0"),
        )

        val result = client(clock = { now }).fetchEligibleRelease(
            config = config(),
            currentVersionCode = 17,
            currentVersionName = "1.3.1",
        )

        assertTrue(result is GitHubReleaseResult.RateLimited)
        assertEquals(30_000L, (result as GitHubReleaseResult.RateLimited).retryAfterMs)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun list404ReturnsNoEligibleNotFound() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(404).setBody("""{"message":"Not Found"}"""),
        )

        val result = client().fetchEligibleRelease(
            config = config(),
            currentVersionCode = 17,
            currentVersionName = "1.3.1",
        )

        assertTrue(result is GitHubReleaseResult.NotFound)
        assertEquals(
            UPDATE_NO_ELIGIBLE_MESSAGE,
            (result as GitHubReleaseResult.NotFound).message,
        )
    }

    @Test
    fun listServerErrorAndMalformedJsonReturnNetworkError() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(500).setBody("oops"))
        val serverError = client().fetchEligibleRelease(config(), 17, "1.3.1")
        assertTrue(serverError is GitHubReleaseResult.NetworkError)
        assertTrue((serverError as GitHubReleaseResult.NetworkError).message.contains("500"))

        server.enqueue(MockResponse().setResponseCode(200).setBody("not-json"))
        val malformed = client().fetchEligibleRelease(config(), 17, "1.3.1")
        assertTrue(malformed is GitHubReleaseResult.NetworkError)
        assertTrue((malformed as GitHubReleaseResult.NetworkError).message.contains("解析"))

        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"not":"a list"}"""))
        val wrongShape = client().fetchEligibleRelease(config(), 17, "1.3.1")
        assertTrue(wrongShape is GitHubReleaseResult.NetworkError)
        assertTrue((wrongShape as GitHubReleaseResult.NetworkError).message.contains("解析"))
        assertEquals(3, server.requestCount)
    }

    @Test
    fun fetchLatestReadsMinFromVersionCodeFromManifest() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setHeader("ETag", "\"etag-1\"")
                .setBody(releaseJson("v1.3.3")),
        )
        enqueueManifest("1.3.3", versionCode = 19, minFromVersionCode = 18)

        val result = client().fetchLatest(config())

        assertTrue(result is GitHubReleaseResult.Update)
        val update = result as GitHubReleaseResult.Update
        assertEquals("1.3.3", update.release.versionName)
        assertEquals(19, update.release.versionCode)
        assertEquals(18, update.release.minFromVersionCode)
        assertEquals("\"etag-1\"", update.etag)
        assertEquals(2, server.requestCount)
        assertEquals("/repos/AngelinaSLiliya/eh-acg/releases/latest", server.takeRequest().path)
        assertEquals("/downloads/v1.3.3/update.json", server.takeRequest().path)
    }
}
