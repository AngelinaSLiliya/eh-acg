package com.ehgallery.app.data.net.diagnostic

import java.util.concurrent.atomic.AtomicReference

/**
 * Endpoint URLs remembered between diagnostic runs so a repeated check can skip
 * the expensive discovery requests.
 *
 * Two independent pieces are cached, both with a 24 h TTL:
 *  - the last **successfully probed** H@H sprite URL ([spriteUrl], [host],
 *    [cachedAt]) — using it avoids fetching a gallery detail page;
 *  - the last **successfully probed** ehgt.org cover URL ([ehgtUrl],
 *    [ehgtCachedAt]) — used only when the home page is unavailable or no
 *    longer exposes a cover.
 *
 * All fields have defaults so a cache implementation can store just the parts
 * it knows. The probe treats a missing/blank field, a non-positive timestamp
 * or an entry older than [HathDiscoveryCache.TTL_MS] as "not cached".
 */
data class CachedHath(
    val spriteUrl: String? = null,
    val host: String? = null,
    val cachedAt: Long = 0L,
    val ehgtUrl: String? = null,
    val ehgtCachedAt: Long = 0L,
) {
    /** Returns this entry when the sprite URL is present and still fresh. */
    fun freshSprite(now: Long, ttlMs: Long = HathDiscoveryCache.TTL_MS): CachedHath? =
        if (!spriteUrl.isNullOrBlank() && cachedAt > 0L && now - cachedAt in 0L..ttlMs) this else null

    /** Returns the cached ehgt.org cover URL when it is still fresh. */
    fun freshEhgtUrl(now: Long, ttlMs: Long = HathDiscoveryCache.TTL_MS): String? =
        ehgtUrl?.takeIf { it.isNotBlank() && ehgtCachedAt > 0L && now - ehgtCachedAt in 0L..ttlMs }
}

/**
 * Tiny persistence seam for the diagnostic endpoints.
 *
 * The default implementation is [InMemoryHathDiscoveryCache]. The app can
 * provide a SharedPreferences-backed implementation (serialize [CachedHath] to
 * JSON or to individual keys); the probe only calls [get] and [put] and never
 * touches cookies, auth state or the login store.
 */
interface HathDiscoveryCache {
    fun get(): CachedHath?

    fun put(value: CachedHath)

    companion object {
        /** 24 hours, as specified by the 1.2 diagnostic plan. */
        const val TTL_MS: Long = 24L * 60L * 60L * 1000L
    }
}

/**
 * Thread-safe in-memory cache. Useful for tests and for a single app process
 * where persistence across restarts is not required. Callers may replace the
 * stored value atomically with [put] (the probe does a synchronized
 * read-modify-write so the sprite and ehgt halves do not overwrite each other).
 */
class InMemoryHathDiscoveryCache : HathDiscoveryCache {
    private val ref = AtomicReference<CachedHath?>(null)

    override fun get(): CachedHath? = ref.get()

    override fun put(value: CachedHath) {
        ref.set(value)
    }

    fun clear() {
        ref.set(null)
    }
}
