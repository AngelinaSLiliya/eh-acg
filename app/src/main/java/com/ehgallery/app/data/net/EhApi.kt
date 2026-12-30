package com.ehgallery.app.data.net

import com.ehgallery.app.core.toUserMessage
import com.ehgallery.app.data.model.ConnectionDiagnostic
import com.ehgallery.app.data.model.DiagnosticIssue
import com.ehgallery.app.data.model.EhFeedPage
import com.ehgallery.app.data.model.EhToplistType
import com.ehgallery.app.data.model.FavoriteEditor
import com.ehgallery.app.data.model.FavoritesPage
import com.ehgallery.app.data.model.GalleryDetail
import com.ehgallery.app.data.model.GalleryPage
import com.ehgallery.app.data.model.GalleryPageRef
import com.ehgallery.app.data.model.SearchCriteria
import com.ehgallery.app.data.model.SearchPage
import com.ehgallery.app.data.model.UserProfile
import com.ehgallery.app.data.parser.EhFeedParser
import com.ehgallery.app.data.parser.FavoriteEditorParser
import com.ehgallery.app.data.parser.FavoritesParser
import com.ehgallery.app.data.parser.GalleryDetailParser
import com.ehgallery.app.data.parser.GalleryPageParser
import com.ehgallery.app.data.parser.LoginParser
import com.ehgallery.app.data.parser.ProfileParser
import com.ehgallery.app.data.parser.SearchParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * All network operations against e-hentai.org. Requests go through the system
 * network (VPN/proxy); there is deliberately no in-app proxy configuration.
 */
class EhApi(
    private val client: OkHttpClient,
    private val cookieStore: CookieStore,
    private val throttle: SearchThrottle = SearchThrottle(),
) {
    suspend fun search(criteria: SearchCriteria): SearchPage {
        val url = EhUrls.search(criteria)
        throttle.awaitSlot()
        return parseSearch(fetchText(getRequest(url, EhUrls.HOME)))
    }

    suspend fun searchNext(nextUrl: String): SearchPage {
        val url = EhUrls.listPageUrl(nextUrl) ?: throw EhException.Validation("无效的翻页地址。")
        throttle.awaitSlot()
        return parseSearch(fetchText(getRequest(url, EhUrls.HOME)))
    }

    private fun parseSearch(body: String): SearchPage = SearchParser.parse(body)

    /**
     * Official Popular feed (guest-accessible, no pagination). Uses the shared
     * search throttle like every other list request; compact layout is forced
     * by [EhUrls.popular]. Parse failures surface as [EhException.Parse] and
     * site error/rate-limit pages as their dedicated [EhException] types.
     */
    suspend fun popular(): EhFeedPage {
        val url = EhUrls.popular()
        throttle.awaitSlot()
        return EhFeedParser.parsePopular(fetchText(getRequest(url, EhUrls.HOME)))
    }

    /**
     * One zero-based page of an official gallery toplist (guest-accessible).
     * The next page index is parsed from the site's own pagination links, not
     * guessed from the number of rows. Negative page indices are rejected
     * before any request is made.
     */
    suspend fun toplist(type: EhToplistType, page: Int = 0): EhFeedPage {
        if (page < 0) throw EhException.Validation("无效的排行榜页码。")
        val url = EhUrls.toplist(type, page)
        throttle.awaitSlot()
        return EhFeedParser.parseToplist(
            fetchText(getRequest(url, EhUrls.HOME)),
            currentPage = page,
        )
    }

    suspend fun galleryDetail(gid: Long, token: String): GalleryDetail {
        val url = EhUrls.galleryDetail(gid, token)
        val body = fetchText(getRequest(url, EhUrls.HOME))
        return GalleryDetailParser.parse(body, gid, token)
    }

    /**
     * Fetches one 20-page preview chunk of a gallery (`?p=chunk`). The first
     * chunk is normally already parsed from [galleryDetail]; readers request
     * only the chunks they actually need.
     */
    suspend fun galleryPreviewChunk(gid: Long, token: String, chunk: Int): List<GalleryPageRef> {
        if (chunk < 0) throw EhException.Validation("无效的预览分块。")
        val url = EhUrls.galleryDetail(gid, token, chunk)
        val body = fetchText(getRequest(url, EhUrls.HOME))
        return GalleryDetailParser.parse(body, gid, token).previewPages
    }

    suspend fun galleryPage(gid: Long, token: String, ref: GalleryPageRef): GalleryPage {
        val url = EhUrls.galleryPage(gid, ref.index, ref.token)
        val body = fetchText(getRequest(url, EhUrls.galleryUrl(gid, token)))
        return GalleryPageParser.parse(body, gid, ref.index)
    }

    /**
     * Downloads the raw bytes of a reader image (the signed URL comes from
     * [galleryPage]). Kept separate from Coil so offline downloads preserve
     * animated GIF/WebP bytes and can be resumed page by page.
     */
    suspend fun galleryImage(urlString: String): ByteArray {
        val url = urlString.toHttpUrlOrNull()
            ?: throw EhException.Parse("图片地址无效，请重试。")
        val request = Request.Builder()
            .url(url)
            .header("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8")
            .get()
            .build()
        val response = try {
            client.newCall(request).await()
        } catch (e: IOException) {
            throw EhException.Network(e)
        }
        response.use { resp ->
            if (resp.code == 429) throw EhException.Http(429)
            if (!resp.isSuccessful) throw EhException.Http(resp.code)
            val contentType = resp.header("Content-Type").orEmpty().lowercase()
            if (contentType.startsWith("text/html")) {
                throw EhException.Parse("图片地址返回了网页，可能链接已失效；请重试。")
            }
            val body = resp.body ?: throw EhException.Parse("图片响应为空，请重试。")
            val length = body.contentLength()
            if (length > MAX_IMAGE_BYTES) throw EhException.Parse("图片文件过大，已跳过下载。")
            val bytes = body.bytes()
            if (bytes.isEmpty()) throw EhException.Parse("图片响应为空，请重试。")
            if (bytes.size > MAX_IMAGE_BYTES) throw EhException.Parse("图片文件过大，已跳过下载。")
            if (looksLikeHtml(bytes)) {
                throw EhException.Parse("图片地址返回了网页，可能链接已失效；请重试。")
            }
            return bytes
        }
    }

    private fun looksLikeHtml(bytes: ByteArray): Boolean {
        val prefix = bytes.take(64).toByteArray().toString(Charsets.ISO_8859_1)
            .trimStart()
            .lowercase()
        return prefix.startsWith("<!doctype html") ||
            prefix.startsWith("<html") ||
            prefix.startsWith("<head") ||
            prefix.startsWith("<body")
    }

    /**
     * Regular favorites list. Runs inside an exclusive cookie section so that
     * a recommendation sampling walk holding temporary `sl`/`fs` overrides
     * cannot change the ordering/layout seen by the user's favorites screen
     * (and the 3s throttle slot is consumed inside that section, keeping the
     * pacing intact). URL behavior is unchanged.
     */
    suspend fun favorites(category: Int?, keyword: String): FavoritesPage =
        cookieStore.withTemporaryCookies(emptyMap()) {
            throttle.awaitSlot()
            val url = EhUrls.favorites(category, keyword)
            parseFavorites(fetchText(getRequest(url, EhUrls.HOME)))
        }

    suspend fun favoritesNext(nextUrl: String): FavoritesPage {
        val url = EhUrls.listPageUrl(nextUrl) ?: throw EhException.Validation("无效的收藏翻页地址。")
        return cookieStore.withTemporaryCookies(emptyMap()) {
            throttle.awaitSlot()
            parseFavorites(fetchText(getRequest(url, EhUrls.HOME)))
        }
    }

    private fun parseFavorites(body: String): FavoritesPage = FavoritesParser.parse(body)

    /**
     * First favorites page for recommendation sampling: favorites ordered by
     * favorited time, across all folders, with `inline_set=fs_f`.
     *
     * The caller ([com.ehgallery.app.data.EhRepository.generateRecommendations])
     * must hold temporary `sl=dm_0` (compact) and `fs=f` cookie overrides for
     * the whole sampling walk; this method only performs the request and parse.
     * Unverified against a real (logged-in) account.
     */
    suspend fun recommendationFavorites(): FavoritesPage {
        throttle.awaitSlot()
        val url = EhUrls.recommendationFavorites()
        return parseRecommendationFavorites(fetchText(getRequest(url, EhUrls.HOME)))
    }

    /**
     * Follows the `#unext` cursor of a recommendation favorites page. The URL
     * is validated to be an e-hentai.org `/favorites.php` URL and is requested
     * as-is (no forced `inline_set=dm_l`); the temporary `sl`/`fs` cookies held
     * by the caller keep the compact layout and favorited-time order.
     */
    suspend fun recommendationFavoritesNext(nextUrl: String): FavoritesPage {
        val url = EhUrls.recommendationFavoritesNext(nextUrl)
            ?: throw EhException.Validation("无效的收藏翻页地址。")
        throttle.awaitSlot()
        return parseRecommendationFavorites(fetchText(getRequest(url, EhUrls.HOME)))
    }

    private fun parseRecommendationFavorites(body: String): FavoritesPage =
        FavoritesParser.parseForRecommendation(body)

    /**
     * Reads the favorite popup form for a gallery. The site pre-fills the note
     * and selected folder when the gallery is already favorited. Returns null
     * if the popup does not have a recognizable form; callers then fall back to
     * the metadata parsed from the gallery page.
     */
    suspend fun favoriteEditor(gid: Long, token: String): FavoriteEditor? {
        val url = EhUrls.addFavoritePopup(gid, token)
        val body = fetchText(getRequest(url, EhUrls.galleryUrl(gid, token)))
        return parseFavoriteEditor(body)
    }

    internal fun parseFavoriteEditor(body: String): FavoriteEditor? {
        return FavoriteEditorParser.parse(body)
    }

    suspend fun saveFavorite(gid: Long, token: String, category: Int?, note: String) {
        if (category != null && category !in 0..9) {
            throw EhException.Validation("无效的收藏分类。")
        }
        if (note.toByteArray(Charsets.UTF_8).size > MAX_FAVORITE_NOTE_BYTES) {
            throw EhException.Validation("备注过长：最多 $MAX_FAVORITE_NOTE_BYTES 字节（约 66 个汉字）。")
        }
        val url = EhUrls.addFavoritePopup(gid, token)
        val form = FormBody.Builder()
            .add("favcat", if (category == null) "favdel" else category.toString())
            .add("favnote", if (category == null) "" else note)
            .add("submit", "Apply Changes")
            .add("update", "1")
            .build()
        val request = Request.Builder()
            .url(url)
            .header("Referer", url.toString())
            .header("Origin", EhUrls.HOST.trimEnd('/'))
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .post(form)
            .build()
        val response = try {
            client.newCall(request).await()
        } catch (e: IOException) {
            throw EhException.Network(e)
        }
        response.use { resp ->
            val body = resp.body?.string().orEmpty()
            throwIfCloudflare(resp.code, body, resp.header("cf-mitigated"))
            if (isLoginWall(resp.request.url, body)) throw EhException.NotLoggedIn
            if (!resp.isSuccessful) throw EhException.Http(resp.code)
        }
    }

    suspend fun signIn(username: String, password: String): String? {
        val form = FormBody.Builder()
            .add("referer", EhUrls.SIGN_IN_FORM_REFERER)
            .add("b", "")
            .add("bt", "")
            .add("UserName", username)
            .add("PassWord", password)
            .add("CookieDate", "1")
            .build()
        val request = Request.Builder()
            .url(EhUrls.SIGN_IN_POST)
            .header("Referer", EhUrls.SIGN_IN_FORM_REFERER)
            .header("Origin", "https://forums.e-hentai.org")
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .post(form)
            .build()
        val response = try {
            client.newCall(request).await()
        } catch (e: IOException) {
            throw EhException.Network(e)
        }
        response.use { resp ->
            val body = resp.body?.string().orEmpty()
            throwIfCloudflare(resp.code, body, resp.header("cf-mitigated"))
            if (resp.code == 429) throw EhException.Http(429)
            LoginParser.parseError(body)?.let { error ->
                throw EhAuthException(errorMessage(error))
            }
            val name = LoginParser.parseDisplayName(body)
            cookieStore.promoteAuthCookiesToGalleryDomain()
            if (!cookieStore.hasSignedIn()) {
                if (resp.code >= 400) throw EhException.Http(resp.code)
                throw EhAuthException("登录失败：账号或密码可能有误，或站点要求人机验证。请尝试“网页登录”。")
            }
            return name?.takeIf { it.isNotBlank() }
        }
    }

    /** Makes a best-effort request to the gallery host so it can set session cookies. */
    suspend fun warmUpGallerySession() {
        runCatching { fetchText(getRequest(EhUrls.HOME.toHttpUrl(), EhUrls.HOME)) }
            .onFailure { if (it is CancellationException) throw it }
        // uconfig can set additional session cookies such as igneous; failure
        // here must never block an otherwise successful login.
        runCatching { fetchText(getRequest("https://e-hentai.org/uconfig.php".toHttpUrl(), EhUrls.HOME)) }
            .onFailure { if (it is CancellationException) throw it }
    }

    /**
     * Best-effort forum display name / avatar lookup (1.1.2).
     *
     * Primary path: forums index -> `#userlinks` showuser link -> profile page
     * (https only; forums.e-hentai.org or an EhUrls site host).
     *
     * Fallback path: when the primary path fails for any non-cancellation
     * reason (forums DOM change, missing link, blocked/challenged page, bad
     * host, parse failure, network error), read the numeric `ipb_member_id`
     * cookie and request only the fixed
     * `https://forums.e-hentai.org/index.php?showuser=<uid>` page. The cookie
     * value is validated as ASCII digits and is never logged.
     *
     * [CancellationException] always propagates; every other failure returns
     * null so login/profile refresh never blocks on this lookup.
     */
    suspend fun fetchProfile(): UserProfile? {
        val primary = try {
            fetchProfileFromForumsIndex()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // Forums DOM/Cloudflare/network problems: try the UID fallback below.
            null
        }
        if (primary != null) return primary
        return try {
            fetchProfileByMemberId()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    /** Existing forums index -> `#userlinks` showuser link -> profile page path. */
    private suspend fun fetchProfileFromForumsIndex(): UserProfile? {
        val forumsUrl = EhUrls.FORUMS.toHttpUrl()
        val forumsHtml = fetchText(getRequest(forumsUrl, EhUrls.HOME))
        val profileUrl = ProfileParser.parseProfileUrl(forumsHtml) ?: return null
        val profileHttpUrl = profileUrl.toHttpUrlOrNull() ?: return null
        val host = profileHttpUrl.host
        if (profileHttpUrl.scheme != "https" || (host != "forums.e-hentai.org" && !EhUrls.isSiteHost(host))) {
            return null
        }
        val profileHtml = fetchText(getRequest(profileHttpUrl, EhUrls.FORUMS))
        return ProfileParser.parseProfile(profileHtml, profileUrl)
    }

    /**
     * Direct UID fallback. Requests only the fixed forums
     * `index.php?showuser=<uid>` URL, where `<uid>` is the numeric
     * `ipb_member_id` from the gallery or forums cookie. Missing/invalid cookie
     * values return null without any request. Cookie values are never logged.
     */
    private suspend fun fetchProfileByMemberId(): UserProfile? {
        val uid = memberIdForProfile() ?: return null
        val url = profileUrlForMemberId(uid)
        val profileHtml = fetchText(getRequest(url, EhUrls.FORUMS))
        return ProfileParser.parseProfile(profileHtml, url.toString())
    }

    /** Reads `ipb_member_id` from the gallery cookie first, then the forums cookie. */
    private fun memberIdForProfile(): String? =
        memberIdForProfileUrl(cookieStore.cookieValue(EhUrls.HOME.toHttpUrl(), CookieStore.KEY_MEMBER_ID))
            ?: memberIdForProfileUrl(
                cookieStore.cookieValue(EhUrls.FORUMS.toHttpUrl(), CookieStore.KEY_MEMBER_ID),
            )

    /**
     * One-shot connection check used by Settings. It fetches the e-hentai.org
     * home page (respecting the 3-second search throttle) and then probes the
     * first cover URL. Transient failures (DNS/connect/timeout/TLS/5xx) are
     * retried once after a short pause so a VPN tunnel that is still settling
     * does not immediately look like an outage; site policy answers
     * (Cloudflare, 403, 429, rate-limit pages) are never retried. The failure
     * is classified via [DiagnosticClassifier] so the UI can explain it.
     */
    suspend fun diagnose(): ConnectionDiagnostic {
        var attempt = 0
        var siteRetried = false
        while (true) {
            attempt++
            try {
                throttle.awaitSlot()
                val homeHtml = fetchText(getRequest(EhUrls.HOME.toHttpUrl(), EhUrls.HOME))
                val page = SearchParser.parse(homeHtml)
                val coverUrl = page.items.firstOrNull { it.thumbUrl.isNotBlank() }?.thumbUrl
                if (coverUrl == null) {
                    return ConnectionDiagnostic(
                        siteReachable = true,
                        siteDetail = "e-hentai.org 首页可访问，但未解析到封面地址。" + retryNote(siteRetried),
                        siteRetried = siteRetried,
                    )
                }
                val (ok, detail, issue) = probeImage(coverUrl)
                return ConnectionDiagnostic(
                    siteReachable = true,
                    siteDetail = "e-hentai.org 首页可访问，解析到 ${page.items.size} 个画廊。" + retryNote(siteRetried),
                    coverUrl = coverUrl,
                    coverReachable = ok,
                    coverDetail = detail,
                    coverIssue = issue,
                    siteRetried = siteRetried,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                val issue = DiagnosticClassifier.siteIssue(e)
                if (attempt == 1 && DiagnosticClassifier.isTransient(issue)) {
                    siteRetried = true
                    // Give a just-connected / just-switched VPN a moment; the
                    // next attempt also waits for its 3-second search slot.
                    delay(RETRY_DELAY_MS)
                    continue
                }
                return ConnectionDiagnostic(
                    siteReachable = false,
                    siteDetail = "站点请求失败：${e.toUserMessage()}" + retryNote(siteRetried),
                    siteIssue = issue,
                    siteRetried = siteRetried,
                )
            }
        }
    }

    private fun retryNote(retried: Boolean): String =
        if (retried) "（首次请求失败，已自动重试 1 次）" else ""

    /**
     * Probes a cover URL. Returns (reachable, detail, issue); issue is null for
     * a valid image. Transient failures are retried once.
     */
    private suspend fun probeImage(urlString: String): Triple<Boolean, String, DiagnosticIssue?> {
        val url = urlString.toHttpUrlOrNull()
            ?: return Triple(false, "封面地址无效。", DiagnosticIssue.PARSE_ERROR)
        var attempt = 0
        while (true) {
            attempt++
            val result: Triple<Boolean, String, DiagnosticIssue?> = try {
                val request = Request.Builder()
                    .url(url)
                    .header("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8")
                    .build()
                val response = client.newCall(request).await()
                response.use { resp ->
                    val contentType = resp.header("Content-Type")
                    val issue = DiagnosticClassifier.coverResponseIssue(resp.code, contentType)
                    Triple(
                        issue == null,
                        "HTTP ${resp.code}，${contentType ?: "未知类型"}",
                        issue,
                    )
                }
            } catch (e: IOException) {
                Triple(false, "封面请求失败：${e.toUserMessage()}", DiagnosticClassifier.coverIssue(e))
            }
            if (!(attempt == 1 && DiagnosticClassifier.isTransient(result.third))) return result
            delay(COVER_RETRY_DELAY_MS)
        }
    }

    private fun getRequest(url: HttpUrl, referer: String?): Request =
        Request.Builder()
            .url(url)
            .apply { if (referer != null) header("Referer", referer) }
            .get()
            .build()

    private suspend fun fetchText(request: Request): String {
        val response = try {
            client.newCall(request).await()
        } catch (e: IOException) {
            throw EhException.Network(e)
        }
        response.use { resp ->
            val body = resp.body?.string().orEmpty()
            throwIfCloudflare(resp.code, body, resp.header("cf-mitigated"))
            if (resp.code == 429) throw EhException.Http(429)
            if (isLoginWall(resp.request.url, body)) throw EhException.NotLoggedIn
            if (!resp.isSuccessful) throw EhException.Http(resp.code)
            return body
        }
    }

    private fun throwIfCloudflare(code: Int, body: String, cfMitigated: String?) {
        if (cfMitigated.equals("challenge", ignoreCase = true)) throw EhException.Cloudflare
        if (code != 403 && code != 503) return
        val lower = body.lowercase()
        if (lower.contains("just a moment") ||
            lower.contains("cf-chl") ||
            lower.contains("challenge-platform") ||
            lower.contains("cf-turnstile") ||
            lower.contains("cf-mitigated") ||
            lower.contains("attention required")
        ) {
            throw EhException.Cloudflare
        }
    }

    private fun isLoginWall(finalUrl: HttpUrl, body: String): Boolean {
        if (finalUrl.encodedPath.contains("bounce_login")) return true
        return body.contains("This page requires you to log on") && body.contains("ipb_login_form")
    }

    private fun errorMessage(raw: String): String =
        "登录失败：$raw（请检查账号密码；如被要求验证，请改用“网页登录”）"

    private suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { runCatching { cancel() } }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (!continuation.isCancelled) continuation.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                if (continuation.isCancelled) {
                    response.close()
                } else {
                    continuation.resume(response)
                }
            }
        })
    }

    companion object {
        const val MAX_FAVORITE_NOTE_BYTES = 200
        private const val MAX_IMAGE_BYTES = 96L * 1024L * 1024L
        private const val RETRY_DELAY_MS = 1_200L
        private const val COVER_RETRY_DELAY_MS = 800L
    }
}

/**
 * Validates the raw `ipb_member_id` cookie value for the profile fallback URL.
 * Only a non-empty run of ASCII digits is accepted (surrounding whitespace is
 * ignored); anything else — blank, signed, letters, embedded spaces or
 * non-ASCII digits — returns null. The value is never logged.
 */
internal fun memberIdForProfileUrl(raw: String?): String? {
    val value = raw?.trim().orEmpty()
    if (value.isEmpty()) return null
    return value.takeIf { candidate -> candidate.all { it in '0'..'9' } }
}

/**
 * Builds the only URL used by the UID profile fallback:
 * `https://forums.e-hentai.org/index.php?showuser=<uid>`. [memberId] must have
 * been validated by [memberIdForProfileUrl] (pure ASCII digits).
 */
internal fun profileUrlForMemberId(memberId: String): HttpUrl =
    "${EhUrls.FORUMS}index.php".toHttpUrl()
        .newBuilder()
        .addQueryParameter("showuser", memberId)
        .build()
