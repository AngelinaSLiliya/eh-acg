package com.ehgallery.app.data.dedupe

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Non-2xx response from a gdata endpoint. 429/403 are thrown directly, never hidden by the fallback. */
class GdataHttpException(
    val code: Int,
    val url: String,
    val bodySnippet: String? = null,
    /** Numeric `Retry-After` header in seconds, when the server sent one. */
    val retryAfterSeconds: Long? = null,
) : IOException("gdata HTTP $code from $url")

/** Root-level `"error"` in a gdata JSON body (e.g. server-side rejection). */
class GdataApiException(val apiError: String) : IOException("gdata API error: $apiError")

/** Outcome of one gdata call, including which endpoint answered. */
data class GdataFetchResult(
    val metas: List<DedupeGalleryMeta>,
    val endpoint: String = GdataClient.PRIMARY_URL,
    val usedFallback: Boolean = false,
    /** Per-entry errors that were skipped (invalid token, empty token, ...). */
    val parseErrors: List<String> = emptyList(),
)

/**
 * Minimal gdata client.
 *
 * - POST `https://api.e-hentai.org/api.php`; falls back once to
 *   `https://e-hentai.org/api.php` only when the primary is unreachable
 *   (IOException) or answers 404/405.
 * - 429/403 (and every other non-2xx) are thrown immediately as
 *   [GdataHttpException] so the queue/circuit breaker can classify them.
 * - Never retries and never throttles: the global [DedupeQueue] owns the
 *   >= 5s spacing, batching and retry policy.
 * - The API answers JSON with `Content-Type: text/html`; content type is
 *   ignored and the body is parsed as JSON.
 *
 * The default client has `retryOnConnectionFailure(false)` and no cookie jar.
 * Callers may inject the app's shared OkHttpClient; gdata works for guests and
 * logged-in clients alike.
 */
class GdataClient(
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val primaryUrl: String = PRIMARY_URL,
    private val fallbackUrl: String = FALLBACK_URL,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /**
     * Fetches metadata for at most [DEDUPE_MAX_BATCH_SIZE] `(gid, token)` pairs.
     * Blank tokens and non-positive gids are dropped; duplicate gids keep the
     * first token. A root-level gdata error becomes [GdataApiException].
     */
    suspend fun fetch(pairs: List<Pair<Long, String>>): List<DedupeGalleryMeta> =
        fetchDetailed(pairs).metas

    suspend fun fetchDetailed(pairs: List<Pair<Long, String>>): GdataFetchResult {
        require(pairs.size <= DEDUPE_MAX_BATCH_SIZE) {
            "gdata batch must contain at most $DEDUPE_MAX_BATCH_SIZE pairs (was ${pairs.size})"
        }
        val clean = LinkedHashMap<Long, String>()
        for ((gid, token) in pairs) {
            if (gid <= 0L) continue
            val trimmed = token.trim()
            if (trimmed.isEmpty()) continue
            clean.putIfAbsent(gid, trimmed)
        }
        if (clean.isEmpty()) {
            return GdataFetchResult(emptyList(), primaryUrl, usedFallback = false)
        }
        val payload = encodeRequest(clean)

        var primaryFailure: Throwable? = null
        val primaryBody: String? = try {
            post(primaryUrl, payload)
        } catch (e: GdataHttpException) {
            if (e.code == 404 || e.code == 405) {
                primaryFailure = e
                null
            } else {
                throw e
            }
        } catch (e: IOException) {
            primaryFailure = e
            null
        }

        if (primaryBody != null) {
            val (metas, errors) = parseBody(primaryBody)
            return GdataFetchResult(
                metas = metas,
                endpoint = primaryUrl,
                usedFallback = false,
                parseErrors = errors,
            )
        }

        // Fall back exactly once. If the fallback fails, its exception is the
        // one the caller sees; the primary failure is attached for debugging.
        val fallbackBody: String = try {
            post(fallbackUrl, payload)
        } catch (e: IOException) {
            primaryFailure?.let { cause -> if (cause !== e) runCatching { e.addSuppressed(cause) } }
            throw e
        }
        val (metas, errors) = parseBody(fallbackBody)
        return GdataFetchResult(
            metas = metas,
            endpoint = fallbackUrl,
            usedFallback = true,
            parseErrors = errors,
        )
    }

    private fun parseBody(body: String): Pair<List<DedupeGalleryMeta>, List<String>> {
        val result = GdataParser.parseResult(body, fetchedAt = now())
        val rootError = result.rootError
        if (!rootError.isNullOrBlank()) throw GdataApiException(rootError)
        return result.metas to result.errors
    }

    private fun encodeRequest(pairs: Map<Long, String>): String {
        val gidlist = buildJsonArray {
            for ((gid, token) in pairs) {
                add(
                    buildJsonArray {
                        add(gid)
                        add(token)
                    },
                )
            }
        }
        val root = buildJsonObject {
            put("method", "gdata")
            put("gidlist", gidlist)
            put("namespace", 1)
        }
        return root.toString()
    }

    private suspend fun post(url: String, payload: String): String = withContext(Dispatchers.IO) {
        ensureActive()
        val request = Request.Builder()
            .url(url)
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .build()
        httpClient.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw GdataHttpException(
                    code = response.code,
                    url = url,
                    bodySnippet = body.take(300).ifBlank { null },
                    retryAfterSeconds = response.header("Retry-After")
                        ?.trim()
                        ?.toLongOrNull()
                        ?.takeIf { it >= 0L },
                )
            }
            body
        }
    }

    companion object {
        const val PRIMARY_URL = "https://api.e-hentai.org/api.php"
        const val FALLBACK_URL = "https://e-hentai.org/api.php"
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        /**
         * Default client: no cookies, no retries, browser-like UA header per
         * request, conservative timeouts. The queue is the only throttle.
         */
        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .retryOnConnectionFailure(false)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .callTimeout(60, TimeUnit.SECONDS)
            .build()
    }
}
