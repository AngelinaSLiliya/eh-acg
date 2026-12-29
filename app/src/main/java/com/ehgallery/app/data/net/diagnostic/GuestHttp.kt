package com.ehgallery.app.data.net.diagnostic

import com.ehgallery.app.data.net.EhHttp
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.CookieJar
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Factory for the **strictly guest** HTTP client used by the four-target
 * network diagnostic.
 *
 * Guarantees:
 *  - `cookieJar(CookieJar.NO_COOKIES)`: OkHttp never stores or sends a cookie
 *    for this client, and there is no CookieStore parameter at all;
 *  - a fresh [Dispatcher] and [ConnectionPool] per client, so it shares no
 *    connection state with the signed-in [com.ehgallery.app.data.net.EhApi]
 *    client or with the image loader;
 *  - only `User-Agent` and `Accept-Language` are injected (plus a default
 *    `Accept` when the request has none). Any `Cookie` or `Authorization`
 *    header that a caller accidentally attaches is stripped, so credentials
 *    can never leak through a diagnostic request;
 *  - short timeouts suitable for a startup check, configurable per call;
 *  - `retryOnConnectionFailure(false)`: retries are explicit (the probe
 *    retries transient failures once in manual mode and never in startup mode)
 *    and are reflected in `TargetResult.retried`.
 *
 * The `Referer: https://e-hentai.org/` header is **not** added globally; only
 * the ehgt.org / *.hath.network probes set it (see [REFERER]).
 */
object GuestHttp {
    /** Mirrors [EhHttp.USER_AGENT] (a compile-time constant, so no runtime coupling). */
    const val USER_AGENT: String = EhHttp.USER_AGENT

    const val ACCEPT_LANGUAGE: String = "zh-CN,zh;q=0.9,en;q=0.8"

    /** Referer sent with ehgt.org / *.hath.network image probes. */
    const val REFERER: String = "https://e-hentai.org/"

    const val ACCEPT_HTML: String =
        "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"

    const val ACCEPT_IMAGE: String =
        "image/avif,image/webp,image/apng,image/*,*/*;q=0.8"

    const val DEFAULT_CONNECT_TIMEOUT_MS: Long = 5_000L
    const val DEFAULT_READ_TIMEOUT_MS: Long = 8_000L
    const val DEFAULT_WRITE_TIMEOUT_MS: Long = 8_000L
    const val DEFAULT_CALL_TIMEOUT_MS: Long = 10_000L

    /**
     * Creates a brand-new guest client.
     *
     * @param connectTimeoutMs TCP/TLS connect timeout.
     * @param readTimeoutMs socket read timeout.
     * @param callTimeoutMs overall timeout for one HTTP call (including
     *   connect, redirects and reading the body). Defaults to 10 s so a
     *   startup check can never exceed its overall 10 s budget because of one
     *   request.
     * @param writeTimeoutMs socket write timeout.
     */
    fun createClient(
        connectTimeoutMs: Long = DEFAULT_CONNECT_TIMEOUT_MS,
        readTimeoutMs: Long = DEFAULT_READ_TIMEOUT_MS,
        callTimeoutMs: Long = DEFAULT_CALL_TIMEOUT_MS,
        writeTimeoutMs: Long = DEFAULT_WRITE_TIMEOUT_MS,
    ): OkHttpClient {
        val dispatcher = Dispatcher().apply {
            maxRequests = 16
            maxRequestsPerHost = 4
        }
        return OkHttpClient.Builder()
            .cookieJar(CookieJar.NO_COOKIES)
            .dispatcher(dispatcher)
            .connectionPool(ConnectionPool(4, 30, TimeUnit.SECONDS))
            .connectTimeout(connectTimeoutMs, TimeUnit.MILLISECONDS)
            .readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS)
            .writeTimeout(writeTimeoutMs, TimeUnit.MILLISECONDS)
            .callTimeout(callTimeoutMs, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(false)
            .followRedirects(true)
            .followSslRedirects(true)
            .addInterceptor { chain ->
                val original = chain.request()
                val builder = original.newBuilder()
                    // Defence in depth: this client must never carry credentials,
                    // even if a future caller mistakenly attaches them.
                    .removeHeader("Cookie")
                    .removeHeader("Authorization")
                    .header("User-Agent", USER_AGENT)
                    .header("Accept-Language", ACCEPT_LANGUAGE)
                if (original.header("Accept") == null) {
                    builder.header("Accept", ACCEPT_HTML)
                }
                chain.proceed(builder.build())
            }
            .build()
    }

    /**
     * Guest client for a **manual** diagnostic: slightly longer timeouts
     * (connect 8 s, read 12 s, call 15 s) while keeping the same zero-cookie
     * guarantees. The probe still retries transient failures once in manual
     * mode and is still bounded by its own overall timeout.
     */
    fun createManualClient(): OkHttpClient = createClient(
        connectTimeoutMs = 8_000L,
        readTimeoutMs = 12_000L,
        callTimeoutMs = 15_000L,
        writeTimeoutMs = 10_000L,
    )
}

/**
 * Suspends until the call completes. Cancelling the coroutine cancels the
 * underlying OkHttp call, which is what makes the diagnostic's overall hard
 * timeout effective.
 */
suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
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

/** Convenience for building a guest GET; the interceptor supplies UA/Accept-Language. */
fun guestGetRequest(
    url: okhttp3.HttpUrl,
    referer: String? = null,
    accept: String? = null,
): Request {
    val builder = Request.Builder().url(url).get()
    if (referer != null) builder.header("Referer", referer)
    if (accept != null) builder.header("Accept", accept)
    return builder.build()
}
