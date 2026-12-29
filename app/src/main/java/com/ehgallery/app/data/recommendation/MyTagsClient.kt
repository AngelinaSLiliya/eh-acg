package com.ehgallery.app.data.recommendation

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.Locale
import java.util.concurrent.CancellationException

/**
 * Read-only client for E-Hentai's `/mytags` page.
 *
 * - Uses the **caller-supplied** [OkHttpClient]. EhRepository passes its normal
 *   logged-in client (the one backed by the app's CookieStore), so this class
 *   never reads cookies itself and the strict zero-cookie diagnostic client is
 *   never involved.
 * - Sends a single `GET https://e-hentai.org/mytags` (never POST, never writes
 *   anything to the site, never schedules background refreshes). The caller
 *   triggers it manually from the UI and should run [fetch] on an IO dispatcher.
 * - The page HTML is parsed in memory and never logged or persisted; only the
 *   resulting tag preferences are returned.
 * - Failure modes map to [MyTagsImportResult]: a redirect to the login page or
 *   a login page body -> [MyTagsImportResult.NotLoggedIn]; non-2xx, Cloudflare,
 *   unknown DOM or I/O errors -> [MyTagsImportResult.Failure] with a short
 *   Chinese message. Callers fall back to local tag preferences.
 *
 * [endpoint] is injectable so tests can point at a local MockWebServer.
 */
class MyTagsClient(
    private val client: OkHttpClient,
    private val endpoint: HttpUrl = DEFAULT_ENDPOINT,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** Performs the single blocking GET + parse. Never throws for I/O failures. */
    fun fetch(): MyTagsImportResult {
        return try {
            val request = Request.Builder()
                .url(endpoint)
                .get()
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Cache-Control", "no-cache")
                .build()
            client.newCall(request).execute().use { response ->
                if (redirectedToLogin(response)) return MyTagsImportResult.NotLoggedIn
                if (!response.isSuccessful) {
                    return MyTagsImportResult.Failure(
                        "My Tags 请求失败（HTTP ${response.code}），请稍后重试或手动设置标签偏好。",
                    )
                }
                val body = response.body?.string().orEmpty()
                if (body.length > MAX_HTML_CHARS) {
                    return MyTagsImportResult.Failure("My Tags 页面异常（内容过大），请稍后重试或手动设置标签偏好。")
                }
                val result = MyTagsParser.parse(body, clock())
                if (result is MyTagsImportResult.Failure && MyTagsParser.isLoginPage(body)) {
                    return MyTagsImportResult.NotLoggedIn
                }
                result
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            MyTagsImportResult.Failure("无法连接 E-Hentai，请检查网络后重试或手动设置标签偏好。")
        } catch (e: RuntimeException) {
            MyTagsImportResult.Failure("My Tags 导入失败，请稍后重试或手动设置标签偏好。")
        }
    }

    /** True when the response (or any redirect hop) ended on a login page. */
    private fun redirectedToLogin(response: Response): Boolean {
        var current: Response? = response
        while (current != null) {
            val url = current.request.url.toString().lowercase(Locale.ROOT)
            if (url.contains("bounce_login") || url.contains("act=login") || url.contains("/login.php")) {
                return true
            }
            current = current.priorResponse
        }
        return false
    }

    companion object {
        val DEFAULT_ENDPOINT: HttpUrl = "https://e-hentai.org/mytags".toHttpUrl()

        /** Hard cap on the in-memory HTML size (the page is parsed, never stored). */
        const val MAX_HTML_CHARS = 2_000_000
    }
}
