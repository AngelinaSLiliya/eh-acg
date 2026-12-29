package com.ehgallery.app.data.net

import com.ehgallery.app.data.local.AppPreferences
import com.ehgallery.app.data.local.CookieCipher
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

/**
 * Persistent CookieJar. The serialized cookie list is encrypted before it is
 * handed to [AppPreferences]. All cookies (including "session" ones returned by
 * the site) are persisted so that login survives an app restart.
 */
class CookieStore(
    private val prefs: AppPreferences,
    private val cipher: CookieCipher,
) : CookieJar {
    private val lock = Any()
    private val cookies = LinkedHashMap<String, Cookie>()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val overrideMutex = Mutex()

    /**
     * Cookies temporarily injected by [withTemporaryCookies], keyed by name.
     * Guarded by [lock]. While a scope is active these values win in
     * [loadForRequest]; Set-Cookie headers with the same names are ignored and
     * the temporary values are never persisted.
     */
    private var activeOverrides: Map<String, Cookie> = emptyMap()

    init {
        load()
        synchronized(lock) {
            if (addBaseCookiesLocked()) persistLocked()
        }
    }

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        synchronized(lock) {
            var changed = false
            for (cookie in cookies) {
                // During a temporary override scope the injected value is
                // authoritative; ignore the site's Set-Cookie for the same name
                // (e.g. the redirect that applies inline_set=fs_f writes fs=f).
                if (cookie.name in activeOverrides) continue
                val key = cookieKey(cookie)
                if (cookie.expiresAt <= System.currentTimeMillis()) {
                    if (this.cookies.remove(key) != null) changed = true
                } else {
                    val old = this.cookies.put(key, cookie)
                    if (old != cookie) changed = true
                }
            }
            if (changed) persistLocked()
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            val overrides = activeOverrides
            val accepted = cookies.values.filter {
                it.expiresAt > now && it.matches(url) && it.name !in overrides
            } + overrides.values.filter { it.matches(url) }
            return accepted.sortedByDescending { it.path.length }
        }
    }

    /**
     * Runs [block] with the given cookies temporarily overriding existing
     * cookies of the same name on the gallery domain.
     *
     * Used by recommendation sampling to request the favorites list sorted by
     * favorited time (`fs=f`) in compact layout (`sl=dm_0`) without permanently
     * changing the account's saved sort/layout:
     * - existing cookies with those names are snapshotted and removed in memory;
     * - the overrides are sent on every request for the whole scope (including
     *   redirects and subsequent pages) and are never written to persistence;
     * - any Set-Cookie for those names during the scope is ignored;
     * - the snapshot is restored and persisted in `finally`, even on failure or
     *   cancellation.
     *
     * Scopes are serialized by a mutex. Other e-hentai.org requests issued
     * concurrently during the scope would still see the temporary values, but
     * `sl`/`fs` only affect favorites pages and [EhApi.favorites] /
     * [EhApi.favoritesNext] run inside the same mutex via an empty override
     * map, so the user's favorites screen is never served with the sampling
     * values. With an empty [overrides] map the block simply runs while
     * holding the mutex (an exclusive cookie-access section).
     */
    suspend fun <T> withTemporaryCookies(
        overrides: Map<String, String>,
        block: suspend () -> T,
    ): T = overrideMutex.withLock {
        if (overrides.isEmpty()) return@withLock block()
        val names = overrides.keys
        val galleryUrl = GALLERY_URL
        val snapshot: List<Cookie> = synchronized(lock) {
            val existing = cookies.values.filter { it.name in names && it.matches(galleryUrl) }
            val iterator = cookies.entries.iterator()
            while (iterator.hasNext()) {
                val cookie = iterator.next().value
                if (cookie.name in names && cookie.matches(galleryUrl)) iterator.remove()
            }
            val installed = HashMap<String, Cookie>()
            for ((name, value) in overrides) {
                val cookie = runCatching {
                    Cookie.Builder()
                        .name(name)
                        .value(value)
                        .domain(DOMAIN)
                        .path("/")
                        .expiresAt(Long.MAX_VALUE)
                        .secure()
                        .httpOnly()
                        .build()
                }.getOrNull() ?: continue
                cookies[cookieKey(cookie)] = cookie
                installed[name] = cookie
            }
            activeOverrides = installed
            existing
        }
        try {
            block()
        } finally {
            synchronized(lock) {
                activeOverrides = emptyMap()
                val iterator = cookies.entries.iterator()
                while (iterator.hasNext()) {
                    val cookie = iterator.next().value
                    if (cookie.name in names && cookie.matches(galleryUrl)) iterator.remove()
                }
                for (cookie in snapshot) cookies[cookieKey(cookie)] = cookie
                persistLocked()
            }
        }
    }

    fun hasSignedIn(): Boolean {
        val url = GALLERY_URL
        synchronized(lock) {
            val names = cookies.values
                .filter { it.expiresAt > System.currentTimeMillis() && it.matches(url) }
                .map { it.name }
                .toSet()
            return KEY_MEMBER_ID in names && KEY_PASS_HASH in names
        }
    }

    fun cookieValue(url: HttpUrl, name: String): String? = synchronized(lock) {
        val now = System.currentTimeMillis()
        cookies.values.firstOrNull { it.name == name && it.expiresAt > now && it.matches(url) }?.value
    }

    /**
     * Copies the two authentication cookies (and igneous, if present) to the
     * e-hentai.org parent domain. Some login responses set them only for
     * forums.e-hentai.org; gallery requests need them on e-hentai.org.
     */
    fun promoteAuthCookiesToGalleryDomain() {
        synchronized(lock) {
            val forumUrl = FORUM_URL
            val names = listOf(KEY_MEMBER_ID, KEY_PASS_HASH, KEY_IGNEOUS, KEY_IPB_SESSION)
            var changed = false
            for (name in names) {
                val source = cookies.values.firstOrNull {
                    it.name == name && it.expiresAt > System.currentTimeMillis() && it.matches(forumUrl)
                } ?: continue
                val promoted = Cookie.Builder()
                    .name(source.name)
                    .value(source.value)
                    .domain("e-hentai.org")
                    .path("/")
                    .expiresAt(Long.MAX_VALUE)
                    .secure()
                    .httpOnly()
                    .build()
                val key = cookieKey(promoted)
                if (cookies[key] != promoted) {
                    cookies[key] = promoted
                    changed = true
                }
            }
            if (changed) persistLocked()
        }
    }

    /**
     * Imports cookies read from Android's WebView CookieManager. The cookie
     * strings are "name=value; name2=value2" headers. Cookies are attached to
     * the e-hentai.org parent domain so they cover both the forums and galleries.
     */
    fun importWebViewCookies(vararg cookieHeaders: String?) {
        synchronized(lock) {
            for (header in cookieHeaders) {
                if (header.isNullOrBlank()) continue
                for (part in header.split(';')) {
                    val trimmed = part.trim()
                    val split = trimmed.indexOf('=')
                    if (split <= 0) continue
                    val name = trimmed.substring(0, split).trim()
                    val value = trimmed.substring(split + 1).trim()
                    if (name.isEmpty()) continue
                    if (name in activeOverrides) continue
                    val cookie = runCatching {
                        Cookie.Builder()
                            .name(name)
                            .value(value)
                            .domain("e-hentai.org")
                            .path("/")
                            .expiresAt(Long.MAX_VALUE)
                            .secure()
                            .httpOnly()
                            .build()
                    }.getOrNull() ?: continue
                    cookies[cookieKey(cookie)] = cookie
                }
            }
            persistLocked()
        }
    }

    fun clear() {
        synchronized(lock) {
            cookies.clear()
            addBaseCookiesLocked()
            // Keep an in-flight temporary override scope functional until the
            // scope's finally block restores the snapshot.
            for (cookie in activeOverrides.values) cookies[cookieKey(cookie)] = cookie
            persistLocked()
        }
    }

    private fun load() {
        val payload = prefs.getCookiePayload() ?: return
        if (payload.isBlank()) return
        val decoded = cipher.decrypt(payload)
        if (decoded == null) {
            // Device key changed or data corrupted. Drop it and require a fresh login.
            prefs.setCookiePayload("")
            return
        }
        val stored = runCatching { json.decodeFromString<List<StoredCookie>>(decoded) }.getOrNull() ?: return
        val now = System.currentTimeMillis()
        for (item in stored) {
            if (item.expiresAt in 1 until now) continue
            val cookie = runCatching {
                val builder = Cookie.Builder()
                    .name(item.name)
                    .value(item.value)
                    .path(item.path)
                    .expiresAt(item.expiresAt)
                if (item.hostOnly) builder.hostOnlyDomain(item.domain) else builder.domain(item.domain)
                if (item.secure) builder.secure()
                if (item.httpOnly) builder.httpOnly()
                builder.build()
            }.getOrNull() ?: continue
            cookies[cookieKey(cookie)] = cookie
        }
    }

    private fun persistLocked() {
        val overrides = activeOverrides
        val stored = cookies.values.filter { it.name !in overrides }.map {
            StoredCookie(
                name = it.name,
                value = it.value,
                expiresAt = it.expiresAt,
                domain = it.domain,
                path = it.path,
                secure = it.secure,
                httpOnly = it.httpOnly,
                hostOnly = it.hostOnly,
            )
        }
        val plain = json.encodeToString(stored)
        // Keystore failures on unusual devices must not crash the app. In that
        // case cookies stay in memory for this session; no plaintext fallback.
        val encrypted = runCatching { cipher.encrypt(plain) }.getOrNull() ?: return
        prefs.setCookiePayload(encrypted)
    }

    /**
     * The site stores "do not show content warning" in this cookie. EhViewer
     * sets the same preference. The app no longer blocks startup with an age
     * prompt (the 18+ notice lives in Settings → About), so this cookie is what
     * keeps the site's own content-warning interstitial out of the way.
     */
    private fun addBaseCookiesLocked(): Boolean {
        val nw = Cookie.Builder()
            .name("nw")
            .value("1")
            .domain("e-hentai.org")
            .path("/")
            .expiresAt(Long.MAX_VALUE)
            .secure()
            .build()
        val key = cookieKey(nw)
        if (cookies[key] != null) return false
        cookies[key] = nw
        return true
    }

    private fun cookieKey(cookie: Cookie): String =
        "${cookie.domain}|${cookie.path}|${cookie.name}"

    @Serializable
    private data class StoredCookie(
        val name: String,
        val value: String,
        val expiresAt: Long,
        val domain: String,
        val path: String,
        val secure: Boolean,
        val httpOnly: Boolean,
        val hostOnly: Boolean,
    )

    companion object {
        const val DOMAIN = "e-hentai.org"
        const val KEY_MEMBER_ID = "ipb_member_id"
        const val KEY_PASS_HASH = "ipb_pass_hash"
        const val KEY_IGNEOUS = "igneous"
        const val KEY_IPB_SESSION = "ips4_ipsession"
        const val KEY_CF_CLEARANCE = "cf_clearance"

        val GALLERY_URL: HttpUrl = "https://e-hentai.org/".toHttpUrl()
        val FORUM_URL: HttpUrl = "https://forums.e-hentai.org/".toHttpUrl()
        val IMAGE_HOST_URL: HttpUrl = "https://ehgt.org/".toHttpUrl()
    }
}
