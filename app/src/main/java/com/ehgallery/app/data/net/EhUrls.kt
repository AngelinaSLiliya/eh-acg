package com.ehgallery.app.data.net

import com.ehgallery.app.data.model.EhToplistType
import com.ehgallery.app.data.model.SearchCriteria
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

object EhUrls {
    const val DOMAIN = "e-hentai.org"
    const val HOST = "https://e-hentai.org/"
    const val FORUMS = "https://forums.e-hentai.org/"
    /**
     * The forums login page is the best WebView entry point: Cloudflare's
     * challenge can be completed there before credentials are posted. The
     * bounce_login.php form on the gallery host is only a fallback.
     */
    const val SIGN_IN_PAGE = "https://forums.e-hentai.org/index.php?act=Login&CODE=00"
    const val SIGN_IN_BOUNCE = "https://e-hentai.org/bounce_login.php"
    const val SIGN_IN_POST = "https://forums.e-hentai.org/index.php?act=Login&CODE=01"
    const val SIGN_IN_FORM_REFERER = "https://forums.e-hentai.org/index.php?act=Login&CODE=00"
    const val SIGN_IN_WEB = "https://forums.e-hentai.org/index.php?act=Login&CODE=00"
    const val REGISTER = "https://forums.e-hentai.org/index.php?act=Reg&CODE=00"
    const val HOME = "https://e-hentai.org/"
    const val FAVORITES = "https://e-hentai.org/favorites.php"
    const val COMPACT_LAYOUT = "dm_l"

    fun search(criteria: SearchCriteria): HttpUrl {
        val query = SearchQueryBuilder.build(criteria)
        val builder = HOST.toHttpUrl().newBuilder()
            .addQueryParameter("inline_set", COMPACT_LAYOUT)
        if (query.searchText.isNotEmpty()) builder.addQueryParameter("f_search", query.searchText)
        query.categoriesMask?.let { builder.addQueryParameter("f_cats", it.toString()) }
        if (query.useAdvancedSearch) {
            builder.addQueryParameter("advsearch", "1")
            if (query.minRating in 2..5) {
                builder.addQueryParameter("f_sr", "on")
                builder.addQueryParameter("f_srdd", query.minRating.toString())
            }
            if (query.pagesFrom != null || query.pagesTo != null) {
                builder.addQueryParameter("f_sp", "on")
                builder.addQueryParameter("f_spf", query.pagesFrom?.toString() ?: "")
                builder.addQueryParameter("f_spt", query.pagesTo?.toString() ?: "")
            }
        }
        return builder.build()
    }

    /**
     * Official Popular feed (`/popular`). Guest-accessible, with no pagination.
     * The compact layout is forced by `inline_set=dm_l` (the page's own layout
     * selector uses the same `dm_` parameter).
     */
    fun popular(): HttpUrl =
        "${HOST}popular".toHttpUrl().newBuilder()
            .addQueryParameter("inline_set", COMPACT_LAYOUT)
            .build()

    /**
     * Official gallery toplist page. [page] is zero-based: the first page omits
     * `p`, matching the site's own page-1 links, and page 1 is `p=1`.
     *
     * Toplists are always rendered compact and have no layout selector (and
     * their pager links carry no `inline_set`), so no layout parameter is
     * added; the generated URL matches the site's pagination links.
     */
    fun toplist(type: EhToplistType, page: Int = 0): HttpUrl {
        val builder = "${HOST}toplist.php".toHttpUrl().newBuilder()
            .addQueryParameter("tl", type.tl.toString())
        if (page > 0) builder.addQueryParameter("p", page.toString())
        return builder.build()
    }

    fun favorites(category: Int?, keyword: String): HttpUrl {
        val builder = FAVORITES.toHttpUrl().newBuilder()
            .addQueryParameter("inline_set", COMPACT_LAYOUT)
        when {
            category == null -> builder.addQueryParameter("favcat", "all")
            category in 0..9 -> builder.addQueryParameter("favcat", category.toString())
        }
        if (keyword.isNotBlank()) {
            builder.addQueryParameter("f_search", keyword.trim())
            // Search names, tags and favorite notes, mirroring the site's
            // favorites search switches. Unknown/obsolete switches are ignored.
            builder.addQueryParameter("sn", "on")
            builder.addQueryParameter("st", "on")
            builder.addQueryParameter("sf", "on")
        }
        return builder.build()
    }

    /**
     * First favorites page for recommendation sampling, ordered by favorited
     * time (newest first) across all favorite folders.
     *
     * The site handles `inline_set=fs_f` with a redirect that persists `fs=f`
     * in a cookie; it does not make a list compact by itself, so the caller
     * must also hold `sl=dm_0` (the raw cookie value behind `inline_set=dm_l`)
     * for the whole sampling walk. Both cookies are temporary overrides owned
     * by the repository and are restored afterwards. Unverified against a real
     * account (needs login); see docs/real-account-checklist.md.
     */
    fun recommendationFavorites(): HttpUrl =
        FAVORITES.toHttpUrl().newBuilder()
            .addQueryParameter("favcat", "all")
            .addQueryParameter("inline_set", "fs_f")
            .build()

    /**
     * Normalizes the `#unext` cursor of a favorites page for recommendation
     * sampling. Unlike [listPageUrl], this deliberately does not force
     * `inline_set=dm_l` (that could override the temporary `fs=f` ordering);
     * the compact layout is held in the `sl` cookie instead. Only HTTPS
     * e-hentai.org URLs pointing at `/favorites.php` are accepted.
     */
    fun recommendationFavoritesNext(raw: String): HttpUrl? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val scheme = Regex("^([A-Za-z][A-Za-z0-9+.-]*):").find(trimmed)?.groupValues?.get(1)?.lowercase()
        if (scheme != null && scheme != "http" && scheme != "https") return null
        val absolute = trimmed.let { value ->
            when {
                value.startsWith("https://") -> value
                value.startsWith("http://") -> value.replaceFirst("http://", "https://")
                value.startsWith("//") -> "https:$value"
                value.startsWith("/") -> HOST.trimEnd('/') + value
                else -> HOST + value
            }
        }
        val url = absolute.toHttpUrlOrNull() ?: return null
        if (url.scheme != "https" || !isSiteHost(url.host)) return null
        if (url.encodedPath != "/favorites.php") return null
        return url
    }

    /**
     * Normalizes a "next"/"prev" URL returned by the site. Only e-hentai.org
     * URLs are accepted, and compact-layout is forced so the parser always sees
     * the same markup regardless of the account's saved site layout.
     */
    fun listPageUrl(raw: String): HttpUrl? {
        val trimmed = raw.trim()
        val scheme = Regex("^([A-Za-z][A-Za-z0-9+.-]*):").find(trimmed)?.groupValues?.get(1)?.lowercase()
        if (scheme != null && scheme != "http" && scheme != "https") return null
        val absolute = trimmed.let { value ->
            when {
                value.startsWith("https://") -> value
                value.startsWith("http://") -> value.replaceFirst("http://", "https://")
                value.startsWith("//") -> "https:$value"
                value.startsWith("/") -> HOST.trimEnd('/') + value
                else -> HOST + value
            }
        }
        val url = absolute.toHttpUrlOrNull() ?: return null
        if (url.scheme != "https" || !isSiteHost(url.host)) return null
        if (url.encodedPath == "/" || url.encodedPath == "/favorites.php") {
            return withCompactLayout(url)
        }
        return url
    }

    fun withCompactLayout(url: HttpUrl): HttpUrl =
        url.newBuilder().setQueryParameter("inline_set", COMPACT_LAYOUT).build()

    fun isSiteHost(host: String): Boolean =
        host == DOMAIN || host == "www.$DOMAIN"

    fun galleryDetail(gid: Long, token: String, previewChunk: Int? = null): HttpUrl {
        val builder = "$HOST/g/$gid/$token/".toHttpUrl().newBuilder()
        if (previewChunk != null && previewChunk > 0) builder.addQueryParameter("p", previewChunk.toString())
        return builder.build()
    }

    fun galleryPage(gid: Long, pageIndex: Int, pageToken: String): HttpUrl =
        "${HOST}s/$pageToken/$gid-${pageIndex + 1}".toHttpUrl()

    fun galleryUrl(gid: Long, token: String): String = "${HOST}g/$gid/$token/"

    fun addFavoritePopup(gid: Long, token: String): HttpUrl =
        "${HOST}gallerypopups.php?gid=$gid&t=$token&act=addfav".toHttpUrl()

    fun tagSearch(tag: String): HttpUrl =
        "${HOST}tag/${tag.replace(" ", "_")}".toHttpUrl()
}
