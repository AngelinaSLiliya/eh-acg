package com.ehgallery.app.data.dedupe

import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException

/**
 * Thrown by [NetworkPauseGate] instead of sending a request while the site is
 * paused (rate limit / temporary ban). It is an [IOException] so existing
 * error mapping keeps working; callers that want the countdown can catch this
 * type and read [reason] / [untilMs]. No network request is made.
 */
class PauseException(
    val reason: String = "",
    val untilMs: Long = 0L,
) : IOException(
    when {
        reason.isNotBlank() -> "Network paused: $reason"
        untilMs > 0L -> "Network paused until $untilMs"
        else -> "Network paused"
    },
)

/**
 * OkHttp interceptor that fails fast while the site is paused.
 *
 * Only site hosts are gated:
 * - `e-hentai.org` and every subdomain (`forums.e-hentai.org`,
 *   `api.e-hentai.org`, ...)
 * - `ehgt.org` and every subdomain
 * - `hath.network` and every subdomain (`*.hath.network`)
 *
 * Everything else is untouched: `api.github.com` (update checks), other
 * GitHub hosts, arbitrary image/CDN hosts, localhost, ...
 *
 * Add this interceptor BEFORE the app's header interceptor (and before Coil's
 * shared client sees the request) so a paused state never reaches the network.
 * [pauseState] returns `(untilMs, reason)`; when `now() < untilMs` the gate
 * throws [PauseException] without calling `chain.proceed`. `untilMs <= 0`
 * means not paused.
 */
class NetworkPauseGate(
    private val pauseState: () -> Pair<Long, String>,
    private val now: () -> Long = System::currentTimeMillis,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (isSiteHost(request.url.host)) {
            val (untilMs, reason) = pauseState()
            if (untilMs > 0L && now() < untilMs) {
                throw PauseException(reason = reason, untilMs = untilMs)
            }
        }
        return chain.proceed(request)
    }

    companion object {
        /** Apex domains whose subdomains are site traffic and must respect the pause. */
        val SITE_DOMAINS: List<String> = listOf("e-hentai.org", "ehgt.org", "hath.network")

        /**
         * Pure host predicate. Case-insensitive; a trailing dot is ignored.
         * `not-e-hentai.org`, `e-hentai.org.evil.com`, `exhentai.org` and
         * `api.github.com` are all false.
         */
        fun isSiteHost(host: String?): Boolean {
            val normalized = host?.trim()?.trimEnd('.')?.lowercase() ?: return false
            if (normalized.isEmpty()) return false
            return SITE_DOMAINS.any { domain ->
                normalized == domain || normalized.endsWith(".$domain")
            }
        }

        fun isSiteUrl(url: HttpUrl?): Boolean = url != null && isSiteHost(url.host)

        /** Alias for [isSiteUrl] for call sites that phrase it as "should the gate run?". */
        fun shouldGate(url: HttpUrl?): Boolean = isSiteUrl(url)
    }
}

/**
 * Helper around the pause fields persisted in [DedupeStore] (`pauseUntilMs`,
 * `pauseReason`). All state lives in the store, so it survives restarts and is
 * shared by the OkHttp gate, the queue pause gate and the UI countdown.
 *
 * `pause(untilMs, reason)` stores an absolute deadline; `pauseFor(durationMs,
 * reason)` is a convenience relative to [now]. `isPaused()` / `remainingMs()`
 * compare against [now]. `gate()` builds a [NetworkPauseGate] wired to this
 * controller's store and clock.
 */
class NetworkPauseController(
    private val store: DedupeStore,
    private val now: () -> Long = System::currentTimeMillis,
) {
    fun isPaused(): Boolean {
        val until = store.pauseUntil()
        return until > 0L && now() < until
    }

    /** Milliseconds until the pause ends; 0 when not paused. */
    fun remainingMs(): Long {
        val until = store.pauseUntil()
        return if (until <= 0L) 0L else (until - now()).coerceAtLeast(0L)
    }

    /** `(untilMs, reason)` suitable for [NetworkPauseGate]'s `pauseState` lambda. */
    fun pauseState(): Pair<Long, String> = store.pauseState()

    /** Persists an absolute pause deadline and reason. */
    fun pause(untilMs: Long, reason: String): Boolean = store.setPaused(untilMs, reason)

    /** Persists a pause ending [durationMs] from now (negative durations end immediately). */
    fun pauseFor(durationMs: Long, reason: String): Boolean =
        store.setPaused(now() + durationMs.coerceAtLeast(0L), reason)

    fun clear(): Boolean = store.clearPause()

    /** Gate wired to the persisted pause state and this controller's clock. */
    fun gate(): NetworkPauseGate = NetworkPauseGate(
        pauseState = { pauseState() },
        now = now,
    )
}
