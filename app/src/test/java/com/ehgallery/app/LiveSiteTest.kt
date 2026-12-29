package com.ehgallery.app

import com.ehgallery.app.data.model.GalleryCategory
import com.ehgallery.app.data.model.SearchCriteria
import com.ehgallery.app.data.net.EhHttp
import com.ehgallery.app.data.net.EhUrls
import com.ehgallery.app.data.parser.GalleryDetailParser
import com.ehgallery.app.data.parser.GalleryPageParser
import com.ehgallery.app.data.parser.SearchParser
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

/**
 * Opt-in live checks against e-hentai.org. These are skipped in normal builds
 * because they need network access and must respect the site's 3-second search
 * throttle. Run with EH_LIVE_TEST=1 and either direct internet access or a
 * working system proxy:
 *
 *   EH_LIVE_TEST=1 ./gradlew :app:testDebugUnitTest --tests '*LiveSiteTest'
 *
 * By default the tests connect directly. To go through a local HTTP proxy set
 * LIVE_PROXY_HOST / LIVE_PROXY_PORT (for example LIVE_PROXY_HOST=127.0.0.1
 * LIVE_PROXY_PORT=7890); set LIVE_PROXY_HOST=none to force a direct connection.
 * Only public, non-H pages are requested; nothing is written to the site.
 */
class LiveSiteTest {
    private val proxyHost = System.getenv("LIVE_PROXY_HOST").orEmpty()
    private val proxyPort = (System.getenv("LIVE_PROXY_PORT") ?: "8080").toInt()
    private val useProxy = proxyHost.isNotBlank() && !proxyHost.equals("none", ignoreCase = true)

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .apply {
                if (useProxy) {
                    proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress(proxyHost, proxyPort)))
                }
            }
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(40, TimeUnit.SECONDS)
            .callTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    @Before
    fun requireOptIn() {
        assumeTrue("Set EH_LIVE_TEST=1 to run live site checks", System.getenv("EH_LIVE_TEST") == "1")
    }

    @Test
    fun liveHomeFeedParses() {
        sleepBetweenSearches()
        val page = SearchParser.parse(get(EhUrls.search(SearchCriteria())))
        assertTrue("expected the home feed to contain galleries", page.items.isNotEmpty())
        assertNotNull("expected a next cursor on the home feed", page.nextUrl)
        assertNotNull("expected a result count on the home feed", page.totalCount)
        assertTrue(page.items.all { it.gid > 0 && it.token.isNotBlank() && it.title.isNotBlank() })
        assertTrue(page.items.any { it.thumbUrl.startsWith("https://") })
    }

    @Test
    fun liveSearchCompactNextPageAndAdvancedFilters() {
        sleepBetweenSearches()
        val basic = SearchCriteria(
            keyword = "Test",
            categories = setOf(GalleryCategory.NON_H),
        )
        val first = SearchParser.parse(get(EhUrls.search(basic)))
        assertTrue("expected a non-empty live search result", first.items.isNotEmpty())
        assertTrue(first.items.all { it.category == GalleryCategory.NON_H })
        assertNotNull("expected a result count", first.totalCount)
        assertNotNull("expected a next cursor", first.nextUrl)
        assertTrue(first.items.first().title.isNotBlank())
        assertTrue(first.items.first().thumbUrl.startsWith("https://"))
        assertTrue(first.items.first().pages > 0)
        assertTrue(first.items.first().rating > 0.0)

        sleepBetweenSearches()
        val second = SearchParser.parse(get(EhUrls.listPageUrl(first.nextUrl!!)!!))
        assertTrue("expected second page items", second.items.isNotEmpty())
        assertTrue(second.nextUrl == null || second.nextUrl != first.nextUrl)
        assertFalse(second.items.first().galleryKey == first.items.first().galleryKey)

        sleepBetweenSearches()
        val advanced = basic.copy(minRating = 4, pagesFrom = 20, pagesTo = 60)
        val filtered = SearchParser.parse(get(EhUrls.search(advanced)))
        assertTrue("expected results for advanced filters", filtered.items.isNotEmpty())
        assertTrue(filtered.items.all { it.pages in 20..60 })
        assertTrue(filtered.items.all { it.rating >= 3.5 })
    }

    @Test
    fun liveTagSearchFindsGalleriesForATag() {
        sleepBetweenSearches()
        // This is the query the gallery detail tag chip produces: the tag's
        // fullName as a single tag criterion. "artist:koizumi" is a tag on the
        // public Non-H gallery used by the detail test above; restrict the
        // live check to Non-H so it only reads safe pages.
        val criteria = SearchCriteria(
            tags = listOf("artist:koizumi"),
            categories = setOf(GalleryCategory.NON_H),
        )
        val page = SearchParser.parse(get(EhUrls.search(criteria)))
        assertTrue("expected results for artist:koizumi (Non-H)", page.items.isNotEmpty())
        assertTrue(page.items.all { it.category == GalleryCategory.NON_H })
        assertTrue(page.items.all { it.gid > 0 && it.token.isNotBlank() && it.title.isNotBlank() })
        assertNotNull("expected a result count for the tag search", page.totalCount)
    }

    @Test
    fun liveGalleryDetailAndReaderImage() {
        val gid = 4038697L
        val token = "248e8cb40d"
        val detail = GalleryDetailParser.parse(get(EhUrls.galleryDetail(gid, token)), gid, token)
        assertEquals(gid, detail.gid)
        assertEquals(token, detail.token)
        assertTrue(detail.title.isNotBlank())
        assertTrue(detail.tags.isNotEmpty())
        assertTrue(detail.pages > 0)
        assertTrue(detail.previewPages.isNotEmpty())

        val pageRef = detail.previewPages.first()
        val page = GalleryPageParser.parse(
            get(EhUrls.galleryPage(gid, pageRef.index, pageRef.token)),
            gid,
            pageRef.index,
        )
        assertTrue("image should be on a H@H host or ehgt", page.imageUrl.startsWith("https://"))
        assertTrue(page.imageUrl.contains(".hath.network") || page.imageUrl.contains("ehgt.org"))
        assertTrue(page.width != null && page.width!! > 0)
        assertTrue(page.height != null && page.height!! > 0)

        val imageRequest = Request.Builder()
            .url(page.imageUrl)
            .header("User-Agent", EhHttp.USER_AGENT)
            .header("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8")
            .header("Referer", EhUrls.HOME)
            .build()
        client.newCall(imageRequest).execute().use { response ->
            assertTrue("image request status=${response.code}", response.isSuccessful)
            assertTrue(
                "image content type=${response.header("Content-Type")}",
                response.header("Content-Type")?.startsWith("image/") == true,
            )
        }
    }

    @Test
    fun liveSecondPreviewChunkForLargeGallery() {
        val gid = 3956756L
        val token = "db9d2281eb"
        val html = get(EhUrls.galleryDetail(gid, token, 1))
        val detail = GalleryDetailParser.parse(html, gid, token)
        assertTrue(detail.pages > 20)
        assertTrue(detail.previewPages.isNotEmpty())
        assertTrue(
            "second chunk should contain pages 21+, first=${detail.previewPages.firstOrNull()?.index}",
            detail.previewPages.first().index >= 20,
        )
    }

    private fun get(url: HttpUrl): String {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", EhHttp.USER_AGENT)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("Referer", EhUrls.HOME)
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            assertEquals("HTTP ${response.code} for ${url.redact()}", 200, response.code)
            return response.body?.string().orEmpty()
        }
    }

    private fun sleepBetweenSearches() {
        Thread.sleep(3_300L)
    }
}
