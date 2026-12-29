package com.ehgallery.app.data.net.diagnostic

import com.ehgallery.app.data.model.DiagnosticIssue
import com.ehgallery.app.data.net.DiagnosticClassifier
import com.ehgallery.app.data.parser.SearchParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/**
 * Four-target, strictly guest network diagnostic (1.2.0).
 *
 * Targets: e-hentai.org, forums.e-hentai.org, ehgt.org and a real
 * `*.hath.network` node discovered from a gallery page. Every request goes
 * through a client with `CookieJar.NO_COOKIES` and no access to the app's
 * CookieStore/auth state, so running a diagnostic can never leak the login
 * cookie or look like account activity to the site.
 *
 * Startup mode (default when [startup] is true) uses short timeouts, never
 * retries and enforces a 10 s hard limit; manual mode retries transient
 * failures once and allows a longer limit.
 */
class DiagnosticProbe(
    private val client: OkHttpClient = GuestHttp.createClient(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val cache: HathDiscoveryCache = InMemoryHathDiscoveryCache(),
    private val startup: Boolean = false,
    private val siteBaseUrl: String = "https://e-hentai.org/",
    private val forumsBaseUrl: String = "https://forums.e-hentai.org/",
    private val ehgtBaseUrl: String = "https://ehgt.org/",
    private val retryDelayMs: Long = 400L,
    private val overallTimeoutMs: Long = if (startup) STARTUP_TIMEOUT_MS else MANUAL_TIMEOUT_MS,
    /** Test seam: rewrites a discovered H@H sprite URL (production keeps it as is). */
    private val hathUrlRewrite: (String) -> String = { it },
) {
    private data class Outcome(
        val status: TargetStatus,
        val detail: String,
        val issue: DiagnosticIssue? = null,
        val hostShown: String? = null,
        val transient: Boolean = false,
    )

    private data class SiteProbe(
        val result: TargetResult,
        val html: String?,
    )

    private val homeUrl: String get() = siteBaseUrl
    private val forumsUrl: String get() = forumsBaseUrl

    suspend fun diagnose(): NetworkDiagnostic {
        val finished = withTimeoutOrNull(overallTimeoutMs) { runAll() }
        if (finished != null) {
            return NetworkDiagnostic(
                targets = finished,
                checkedAt = clock(),
                startup = startup,
            )
        }
        // Hard time limit: return a complete row set marked as timed out. The
        // startup prompt is abandoned (hasStartupProblem() == false when timedOut).
        val rows = NetworkTarget.entries.map { target ->
            TargetResult(
                target = target,
                status = TargetStatus.SKIPPED,
                detail = "诊断超时，未完成该目标",
                issue = DiagnosticIssue.TIMEOUT,
            )
        }
        return NetworkDiagnostic(
            targets = rows,
            checkedAt = clock(),
            startup = startup,
            timedOut = true,
        )
    }

    private suspend fun runAll(): List<TargetResult> = coroutineScope {
        val startedAt = clock()
        val siteDeferred = async { probeSite() }
        val forumsDeferred = async { probeForums() }
        val site = siteDeferred.await()
        val forums = forumsDeferred.await()
        val html = site.html
        val ehgtDeferred = async { probeEhgt(html) }
        val hathDeferred = async { probeHath(html) }
        val ehgt = ehgtDeferred.await()
        val hath = hathDeferred.await()
        listOf(site.result, forums, ehgt, hath).map { row ->
            if (row.durationMs > 0L) row else row.copy(durationMs = (clock() - startedAt).coerceAtLeast(0L))
        }
    }

    // ---------------------------------------------------------------------
    // e-hentai.org
    // ---------------------------------------------------------------------

    private suspend fun probeSite(): SiteProbe {
        val startedAt = clock()
        var retried = false
        var attempt = 0
        while (true) {
            attempt++
            var html: String? = null
            val outcome: Outcome = try {
                val response = client.newCall(guestGetRequest(homeUrl.toHttpUrl(), accept = GuestHttp.ACCEPT_HTML)).await()
                response.use { resp ->
                    val code = resp.code
                    val body = resp.body?.string().orEmpty()
                    val cfMitigated = resp.header("cf-mitigated")
                    when {
                        isCloudflare(code, body, cfMitigated) -> Outcome(
                            TargetStatus.WARN,
                            "Cloudflare 验证挑战（HTTP $code），站点可达但页面被拦截",
                            DiagnosticIssue.CLOUDFLARE,
                        )
                        code == 429 || looksRateLimited(body) -> Outcome(
                            TargetStatus.WARN,
                            "站点限流（HTTP $code），请稍后再试",
                            DiagnosticIssue.RATE_LIMITED_PAGE,
                        )
                        code in 200..299 -> {
                            val parsed = runCatching { SearchParser.parse(body) }.getOrNull()
                            val count = parsed?.items?.size ?: 0
                            if (count > 0) {
                                html = body
                                Outcome(TargetStatus.OK, "HTTP $code，解析到 $count 个画廊")
                            } else {
                                Outcome(
                                    TargetStatus.FAIL,
                                    "HTTP $code，但未解析到画廊列表（页面可能被拦截或结构变化）",
                                    DiagnosticIssue.PARSE_ERROR,
                                )
                            }
                        }
                        code in 500..599 -> Outcome(
                            TargetStatus.FAIL,
                            "站点服务器错误（HTTP $code）",
                            DiagnosticIssue.HTTP_5XX,
                        )
                        else -> Outcome(
                            TargetStatus.FAIL,
                            "站点请求失败（HTTP $code）",
                            DiagnosticClassifier.httpIssue(code),
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                ioOutcome("站点请求失败", e)
            }
            if (!startup && attempt == 1 && outcome.transient) {
                retried = true
                delay(retryDelayMs)
                continue
            }
            return SiteProbe(
                result = targetResult(NetworkTarget.SITE, outcome, retried, startedAt),
                html = html,
            )
        }
    }

    // ---------------------------------------------------------------------
    // forums.e-hentai.org
    // ---------------------------------------------------------------------

    private suspend fun probeForums(): TargetResult {
        val startedAt = clock()
        var retried = false
        var attempt = 0
        while (true) {
            attempt++
            val outcome: Outcome = try {
                val response = client.newCall(guestGetRequest(forumsUrl.toHttpUrl(), accept = GuestHttp.ACCEPT_HTML)).await()
                response.use { resp ->
                    val code = resp.code
                    val body = resp.body?.string().orEmpty()
                    val cfMitigated = resp.header("cf-mitigated")
                    when {
                        isCloudflare(code, body, cfMitigated) -> Outcome(
                            TargetStatus.WARN,
                            "Cloudflare 验证挑战（HTTP $code）；游客访问被挑战，不代表论坛不可用",
                            DiagnosticIssue.CLOUDFLARE,
                        )
                        code == 429 || looksRateLimited(body) -> Outcome(
                            TargetStatus.WARN,
                            "论坛限流（HTTP $code）",
                            DiagnosticIssue.RATE_LIMITED_PAGE,
                        )
                        code in 200..299 -> Outcome(TargetStatus.OK, "HTTP $code，论坛游客页可访问")
                        code in 500..599 -> Outcome(
                            TargetStatus.FAIL,
                            "论坛服务器错误（HTTP $code）",
                            DiagnosticIssue.HTTP_5XX,
                        )
                        else -> Outcome(
                            TargetStatus.WARN,
                            "论坛返回 HTTP $code",
                            DiagnosticClassifier.httpIssue(code),
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                ioOutcome("论坛请求失败", e)
            }
            if (!startup && attempt == 1 && outcome.transient) {
                retried = true
                delay(retryDelayMs)
                continue
            }
            return targetResult(NetworkTarget.FORUMS, outcome, retried, startedAt)
        }
    }

    // ---------------------------------------------------------------------
    // ehgt.org
    // ---------------------------------------------------------------------

    private suspend fun probeEhgt(html: String?): TargetResult {
        val startedAt = clock()
        val now = clock()
        val coverUrl = extractEhgtCover(html) ?: cache.get()?.freshEhgtUrl(now)
        if (coverUrl == null) {
            // Last resort: only the domain root is reachable; make clear that no
            // actual cover was verified.
            val rootOutcome = retryable("封面探测") { probeImage(ehgtBaseUrl, expectImage = false) }
            val outcome = when (rootOutcome.outcome.status) {
                TargetStatus.OK -> Outcome(
                    TargetStatus.WARN,
                    "未解析到封面地址；仅 ehgt.org 根路径可访问（未验证封面）",
                    DiagnosticIssue.PARSE_ERROR,
                    hostShown = hostOf(ehgtBaseUrl),
                )
                else -> rootOutcome.outcome.copy(hostShown = hostOf(ehgtBaseUrl))
            }
            return targetResult(NetworkTarget.EHGT, outcome, rootOutcome.retried, startedAt, hostOf(ehgtBaseUrl))
        }
        val result = retryable("封面探测") { probeImage(coverUrl, expectImage = true) }
        val outcome = result.outcome
        if (outcome.status == TargetStatus.OK) {
            val previous = cache.get()
            cache.put(
                (previous ?: CachedHath()).copy(
                    ehgtUrl = coverUrl,
                    ehgtCachedAt = now,
                ),
            )
        }
        val host = hostOf(coverUrl)
        return targetResult(NetworkTarget.EHGT, outcome, result.retried, startedAt, host)
    }

    // ---------------------------------------------------------------------
    // *.hath.network
    // ---------------------------------------------------------------------

    private suspend fun probeHath(html: String?): TargetResult {
        val startedAt = clock()
        val now = clock()
        val cached = cache.get()?.freshSprite(now)
        val spriteUrl = (cached?.spriteUrl ?: discoverHathSprite(html))?.let(hathUrlRewrite)
        if (spriteUrl.isNullOrBlank()) {
            return TargetResult(
                target = NetworkTarget.HATH,
                status = TargetStatus.SKIPPED,
                detail = "未发现真实 H@H 子域，未测试",
                durationMs = (clock() - startedAt).coerceAtLeast(0L),
            )
        }
        val host = hostOf(spriteUrl)
        val result = retryable("H@H 节点探测") { probeImage(spriteUrl, expectImage = true) }
        val outcome = result.outcome
        if (outcome.status == TargetStatus.OK) {
            val previous = cache.get()
            cache.put(
                (previous ?: CachedHath()).copy(
                    spriteUrl = spriteUrl,
                    host = host,
                    cachedAt = now,
                ),
            )
        }
        val adjusted = if (outcome.status == TargetStatus.OK) {
            outcome.copy(hostShown = host)
        } else {
            outcome.copy(hostShown = host)
        }
        return targetResult(NetworkTarget.HATH, adjusted, result.retried, startedAt, host)
    }

    private suspend fun discoverHathSprite(html: String?): String? {
        val galleryLinks = extractGalleryLinks(html).take(MAX_GALLERY_CANDIDATES)
        for ((gid, token) in galleryLinks) {
            val detailUrl = resolveGalleryUrl(gid, token) ?: continue
            try {
                val response = client.newCall(guestGetRequest(detailUrl.toHttpUrl(), accept = GuestHttp.ACCEPT_HTML)).await()
                response.use { resp ->
                    if (!resp.isSuccessful) return@use
                    val body = resp.body?.string().orEmpty()
                    HATH_SPRITE.find(body)?.value?.let { return it }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                // Try the next candidate gallery.
            }
        }
        return null
    }

    private fun resolveGalleryUrl(gid: String, token: String): String? {
        val base = siteBaseUrl.trimEnd('/')
        return "$base/g/$gid/$token/"
    }

    // ---------------------------------------------------------------------
    // Shared helpers
    // ---------------------------------------------------------------------

    private class RetryResult(
        val outcome: Outcome,
        val retried: Boolean,
        val retriedFlag: Boolean = retried,
    )

    private suspend fun retryable(label: String, block: suspend () -> Outcome): RetryResult {
        var attempt = 0
        var retried = false
        while (true) {
            attempt++
            val outcome = block()
            if (!startup && attempt == 1 && outcome.transient) {
                retried = true
                delay(retryDelayMs)
                continue
            }
            return RetryResult(outcome = outcome, retried = retried)
        }
    }

    /**
     * HEAD first; on 405/501 (or a non-image answer) fall back to a ranged GET
     * reading only the first bytes. Accepts 200/206 with an image content type; some H@H
     * nodes ignore Range and answer 200, which is fine.
     */
    private suspend fun probeImage(urlString: String, expectImage: Boolean): Outcome {
        val url = urlString.toHttpUrlOrNull() ?: return Outcome(
            TargetStatus.FAIL,
            "地址无效",
            DiagnosticIssue.PARSE_ERROR,
        )
        val headRequest = Request.Builder()
            .url(url)
            .head()
            .header("Referer", GuestHttp.REFERER)
            .header("Accept", GuestHttp.ACCEPT_IMAGE)
            .header("Accept-Encoding", "identity")
            .build()
        var headStatus: Int? = null
        var headContentType: String? = null
        try {
            val response = client.newCall(headRequest).await()
            response.use { resp ->
                headStatus = resp.code
                headContentType = resp.header("Content-Type")
                if (resp.code in 200..299 && (!expectImage || isImage(headContentType))) {
                    return Outcome(TargetStatus.OK, "HTTP ${resp.code}，${headContentType ?: "image"}")
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            return ioOutcome("节点请求失败", e)
        }

        if (headStatus == 403 || headStatus == 404) {
            return Outcome(
                TargetStatus.WARN,
                "节点返回 HTTP $headStatus（可能为单节点限制或防盗链）",
                if (headStatus == 404) DiagnosticIssue.HTTP_OTHER else DiagnosticIssue.HTTP_403,
                transient = false,
            )
        }

        val getRequest = Request.Builder()
            .url(url)
            .header("Referer", GuestHttp.REFERER)
            .header("Accept", GuestHttp.ACCEPT_IMAGE)
            .header("Accept-Encoding", "identity")
            .header("Range", "bytes=0-1023")
            .get()
            .build()
        return try {
            val response = client.newCall(getRequest).await()
            response.use { resp ->
                val code = resp.code
                val contentType = resp.header("Content-Type")
                if (code in 200..299 && (!expectImage || isImage(contentType))) {
                    // Read a small prefix only, then close the stream: a H@H
                    // node may ignore Range and answer 200 with the whole image.
                    val sink = ByteArray(1024)
                    runCatching { resp.body?.byteStream()?.read(sink) }
                    Outcome(TargetStatus.OK, "HTTP $code，${contentType ?: "image"}")
                } else {
                    Outcome(
                        TargetStatus.WARN,
                        "图片不可用（HTTP $code，${contentType ?: "未知类型"}）",
                        DiagnosticClassifier.coverResponseIssue(code, contentType),
                        transient = code in 500..599,
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            ioOutcome("节点请求失败", e)
        }
    }

    private fun isImage(contentType: String?): Boolean =
        contentType?.startsWith("image/", ignoreCase = true) == true

    private fun ioOutcome(prefix: String, e: IOException): Outcome {
        val issue = DiagnosticClassifier.coverIssue(e)
        return Outcome(
            TargetStatus.FAIL,
            "$prefix：${e.message ?: issue.name}",
            issue,
            transient = DiagnosticClassifier.isTransient(issue),
        )
    }

    private fun targetResult(
        target: NetworkTarget,
        outcome: Outcome,
        retried: Boolean,
        startedAt: Long,
        hostShown: String? = outcome.hostShown,
    ): TargetResult = TargetResult(
        target = target,
        status = outcome.status,
        detail = outcome.detail + if (retried) "（首次请求失败，已自动重试 1 次）" else "",
        issue = outcome.issue,
        retried = retried,
        durationMs = (clock() - startedAt).coerceAtLeast(0L),
        hostShown = hostShown,
    )

    private fun isCloudflare(code: Int, body: String, cfMitigated: String?): Boolean {
        if (cfMitigated.equals("challenge", ignoreCase = true)) return true
        if (code != 403 && code != 503) return false
        val lower = body.lowercase()
        return lower.contains("just a moment") ||
            lower.contains("cf-chl") ||
            lower.contains("challenge-platform") ||
            lower.contains("cf-turnstile") ||
            lower.contains("attention required")
    }

    private fun looksRateLimited(body: String): Boolean {
        if (body.isEmpty()) return false
        val lower = body.lowercase()
        return lower.contains("temporarily banned") ||
            lower.contains("opening pages too fast") ||
            lower.contains("you are opening pages too fast") ||
            lower.contains("too many requests")
    }

    private fun hostOf(urlString: String): String? =
        urlString.toHttpUrlOrNull()?.let { url ->
            val defaultPort = (url.scheme == "http" && url.port == 80) ||
                (url.scheme == "https" && url.port == 443)
            if (defaultPort) url.host else "${url.host}:${url.port}"
        }

    companion object {
        const val STARTUP_TIMEOUT_MS: Long = 10_000L
        const val MANUAL_TIMEOUT_MS: Long = 30_000L
        private const val MAX_GALLERY_CANDIDATES: Int = 2

        private val GALLERY_LINK = Regex("""/g/(\d+)/([0-9a-f]{8,})/""")
        private val DATA_SRC = Regex("""data-src=["'](https?://[^"']+)["']""")
        private val HATH_SPRITE = Regex("""https://[a-z0-9.-]+\.hath\.network(?::\d+)?/[^"'\s<>]+""")

        internal fun extractGalleryLinks(html: String?): List<Pair<String, String>> {
            if (html.isNullOrBlank()) return emptyList()
            return GALLERY_LINK.findAll(html)
                .map { it.groupValues[1] to it.groupValues[2] }
                .distinct()
                .toList()
        }

        internal fun extractEhgtCover(html: String?): String? {
            if (html.isNullOrBlank()) return null
            return DATA_SRC.find(html)?.groupValues?.get(1)
        }
    }
}
