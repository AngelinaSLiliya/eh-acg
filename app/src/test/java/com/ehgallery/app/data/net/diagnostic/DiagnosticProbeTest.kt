package com.ehgallery.app.data.net.diagnostic

import com.ehgallery.app.data.model.DiagnosticIssue
import com.ehgallery.app.data.net.EhHttp
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DiagnosticProbeTest {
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

    private fun baseUrl(): String = server.url("/").toString()

    private fun imageResponse(bytes: ByteArray = ByteArray(4096) { it.toByte() }): MockResponse =
        MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "image/webp")
            .setBody(Buffer().write(bytes))

    private fun imageHeadResponse(): MockResponse = MockResponse().setResponseCode(200).setHeader("Content-Type", "image/webp")

    private fun homeHtml(): String {
        val base = baseUrl().trimEnd('/')
        return """
            <html><body>
            <table class="itg gltc"><tr>
              <td class="gl3c"><a href="/g/4439763/1403718b73/"><span class="glink">Sample</span></a></td>
              <td class="gl2c"><img data-src="$base/cover.webp"></td>
            </tr></table>
            </body></html>
        """.trimIndent()
    }

    private fun detailHtml(): String = """
        <html><body>
        <a href="https://abc.hath.network/c2/xyz/4439763-0.webp">sprite</a>
        </body></html>
    """.trimIndent()

    private fun probe(
        startup: Boolean = true,
        cache: HathDiscoveryCache = InMemoryHathDiscoveryCache(),
        rewrite: (String) -> String = { it.replace("https://abc.hath.network", baseUrl().trimEnd('/')) },
        timeoutMs: Long = 5000L,
    ) = DiagnosticProbe(
        client = GuestHttp.createClient(),
        startup = startup,
        siteBaseUrl = baseUrl(),
        forumsBaseUrl = baseUrl(),
        ehgtBaseUrl = baseUrl(),
        retryDelayMs = 10L,
        overallTimeoutMs = timeoutMs,
        cache = cache,
        hathUrlRewrite = rewrite,
    )

    private fun happyDispatcher(): Dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            val path = request.path.orEmpty()
            return when {
                request.method == "HEAD" && (path.startsWith("/cover") || path.startsWith("/c2/")) -> imageHeadResponse()
                path.startsWith("/g/") -> MockResponse().setResponseCode(200).setBody(detailHtml())
                path == "/" -> MockResponse().setResponseCode(200).setBody(homeHtml())
                path.startsWith("/cover") || path.startsWith("/c2/") -> imageResponse()
                else -> MockResponse().setResponseCode(404)
            }
        }
    }

    @Test
    fun allFourTargetsSucceedAndHathHostIsDiscovered() = runBlocking {
        server.dispatcher = happyDispatcher()
        val cache = InMemoryHathDiscoveryCache()
        val result = probe(cache = cache).diagnose()

        assertEquals(NetworkTarget.entries, result.targets.map { it.target })
        result.targets.forEach { row ->
            assertEquals("${row.target}: ${row.detail}", TargetStatus.OK, row.status)
        }
        assertNotNull(result.targets.first { it.target == NetworkTarget.HATH }.hostShown)
        assertFalse(result.hasStartupProblem())
        assertNotNull(cache.get()?.spriteUrl)
        assertNotNull(cache.get()?.ehgtUrl)
    }

    @Test
    fun guestRequestsNeverCarryCookiesOrAuthorization() = runBlocking {
        server.dispatcher = happyDispatcher()
        probe().diagnose()
        val requests = ArrayList<RecordedRequest>()
        while (true) requests += server.takeRequest(100, java.util.concurrent.TimeUnit.MILLISECONDS) ?: break
        assertTrue(requests.isNotEmpty())
        requests.forEach { request ->
            assertNull("Cookie must never be sent: ${request.path}", request.getHeader("Cookie"))
            assertNull("Authorization must never be sent", request.getHeader("Authorization"))
            assertEquals(EhHttp.USER_AGENT, request.getHeader("User-Agent"))
        }
    }

    @Test
    fun forumsCloudflareChallengeIsOnlyAWarn() = runBlocking {
        server.dispatcher = happyDispatcher()
        // Use a dedicated server for forums to return a Cloudflare challenge.
        val forums = MockWebServer()
        forums.start()
        try {
            forums.enqueue(
                MockResponse()
                    .setResponseCode(403)
                    .setHeader("cf-mitigated", "challenge")
                    .setBody("<html><title>Just a moment...</title></html>"),
            )
            val result = DiagnosticProbe(
                client = GuestHttp.createClient(),
                startup = true,
                siteBaseUrl = baseUrl(),
                forumsBaseUrl = forums.url("/").toString(),
                ehgtBaseUrl = baseUrl(),
                retryDelayMs = 10L,
                overallTimeoutMs = 5000L,
                cache = InMemoryHathDiscoveryCache(),
                hathUrlRewrite = { it.replace("https://abc.hath.network", baseUrl().trimEnd('/')) },
            ).diagnose()
            val forumsRow = result.targets.first { it.target == NetworkTarget.FORUMS }
            assertEquals(TargetStatus.WARN, forumsRow.status)
            assertEquals(DiagnosticIssue.CLOUDFLARE, forumsRow.issue)
            assertFalse(result.hasStartupProblem())
        } finally {
            forums.shutdown()
        }
    }

    @Test
    fun siteRateLimitedPageIsAWarnAndTriggersTheStartupPrompt() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/" -> MockResponse()
                    .setResponseCode(429)
                    .setBody("You are opening pages too fast")
                else -> MockResponse().setResponseCode(404)
            }
        }
        val result = probe().diagnose()
        val site = result.targets.first { it.target == NetworkTarget.SITE }
        assertEquals(TargetStatus.WARN, site.status)
        assertEquals(DiagnosticIssue.RATE_LIMITED_PAGE, site.issue)
        assertTrue(result.hasStartupProblem())
        assertTrue(result.startupProblems().any { it.target == NetworkTarget.SITE })
    }

    @Test
    fun noDiscoveredHathNodeIsSkippedAndDoesNotPrompt() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    request.method == "HEAD" && path.startsWith("/cover") -> imageHeadResponse()
                    path.startsWith("/g/") -> MockResponse().setResponseCode(200).setBody("<html>no sprite here</html>")
                    path == "/" -> MockResponse().setResponseCode(200).setBody(homeHtml())
                    path.startsWith("/cover") -> imageResponse()
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        val result = probe().diagnose()
        val hath = result.targets.first { it.target == NetworkTarget.HATH }
        assertEquals(TargetStatus.SKIPPED, hath.status)
        assertFalse(result.hasStartupProblem())
    }

    @Test
    fun singleNodeForbiddenIsWarnAndDoesNotPrompt() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    request.method == "HEAD" && path.startsWith("/cover") -> imageHeadResponse()
                    request.method == "HEAD" && path.startsWith("/c2/") -> MockResponse().setResponseCode(403)
                    path.startsWith("/g/") -> MockResponse().setResponseCode(200).setBody(detailHtml())
                    path == "/" -> MockResponse().setResponseCode(200).setBody(homeHtml())
                    path.startsWith("/cover") -> imageResponse()
                    path.startsWith("/c2/") -> MockResponse().setResponseCode(403)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        val result = probe().diagnose()
        val hath = result.targets.first { it.target == NetworkTarget.HATH }
        assertEquals(TargetStatus.WARN, hath.status)
        assertFalse(result.hasStartupProblem())
    }

    @Test
    fun secondRunUsesCachedSpriteWithoutFetchingTheGalleryDetailAgain() = runBlocking {
        server.dispatcher = happyDispatcher()
        val cache = InMemoryHathDiscoveryCache()
        probe(cache = cache).diagnose()
        // Drain requests of the first run.
        while (server.takeRequest(50, java.util.concurrent.TimeUnit.MILLISECONDS) != null) Unit
        probe(cache = cache).diagnose()
        val secondRunPaths = ArrayList<String>()
        while (true) {
            val request = server.takeRequest(100, java.util.concurrent.TimeUnit.MILLISECONDS) ?: break
            secondRunPaths += request.path.orEmpty()
        }
        assertTrue(secondRunPaths.none { it.startsWith("/g/") })
    }

    @Test
    fun startupTimeoutAbandonsThePrompt() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                Thread.sleep(400)
                return MockResponse().setResponseCode(200).setBody("<html></html>")
            }
        }
        val result = probe(timeoutMs = 100L).diagnose()
        assertTrue(result.timedOut)
        assertFalse(result.hasStartupProblem())
        assertTrue(result.startupProblems().isEmpty())
        assertEquals(NetworkTarget.entries.size, result.targets.size)
    }

    @Test
    fun hasStartupProblemTruthTable() {
        fun row(target: NetworkTarget, status: TargetStatus) = TargetResult(target, status, "")
        assertTrue(NetworkDiagnostic.startupProblem(listOf(row(NetworkTarget.SITE, TargetStatus.WARN))))
        assertTrue(NetworkDiagnostic.startupProblem(listOf(row(NetworkTarget.SITE, TargetStatus.FAIL))))
        assertFalse(NetworkDiagnostic.startupProblem(listOf(row(NetworkTarget.SITE, TargetStatus.OK))))
        assertTrue(NetworkDiagnostic.startupProblem(listOf(row(NetworkTarget.FORUMS, TargetStatus.FAIL))))
        assertFalse(NetworkDiagnostic.startupProblem(listOf(row(NetworkTarget.FORUMS, TargetStatus.WARN))))
        assertTrue(NetworkDiagnostic.startupProblem(listOf(row(NetworkTarget.EHGT, TargetStatus.FAIL))))
        assertFalse(NetworkDiagnostic.startupProblem(listOf(row(NetworkTarget.EHGT, TargetStatus.WARN))))
        assertTrue(NetworkDiagnostic.startupProblem(listOf(row(NetworkTarget.HATH, TargetStatus.FAIL))))
        assertFalse(NetworkDiagnostic.startupProblem(listOf(row(NetworkTarget.HATH, TargetStatus.SKIPPED))))
        assertFalse(NetworkDiagnostic.startupProblem(listOf(row(NetworkTarget.HATH, TargetStatus.WARN))))
    }

    @Test
    fun rangeFallbackAcceptsOkResponseWhenHeadIsNotAllowed() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    request.method == "HEAD" && path.startsWith("/cover") -> MockResponse().setResponseCode(405)
                    path == "/" -> MockResponse().setResponseCode(200).setBody(homeHtml())
                    path.startsWith("/cover") -> imageResponse()
                    path.startsWith("/g/") -> MockResponse().setResponseCode(200).setBody("<html></html>")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        val result = probe().diagnose()
        val ehgt = result.targets.first { it.target == NetworkTarget.EHGT }
        assertEquals("${ehgt.detail}", TargetStatus.OK, ehgt.status)
    }

    @Test
    fun homeParseFailureMakesTheSiteFail() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/" -> MockResponse().setResponseCode(200).setBody("<html><body>empty page</body></html>")
                else -> MockResponse().setResponseCode(404)
            }
        }
        val result = probe().diagnose()
        val site = result.targets.first { it.target == NetworkTarget.SITE }
        assertEquals(TargetStatus.FAIL, site.status)
        assertTrue(result.hasStartupProblem())
    }
}
