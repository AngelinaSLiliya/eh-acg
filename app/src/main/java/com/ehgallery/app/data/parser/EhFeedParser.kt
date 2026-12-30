package com.ehgallery.app.data.parser

import com.ehgallery.app.data.model.EhFeedPage
import com.ehgallery.app.data.model.GalleryItem
import com.ehgallery.app.data.net.EhException
import com.ehgallery.app.data.net.EhUrls
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

/**
 * Parser for the official Popular (`/popular`) and Toplists (`/toplist.php`)
 * pages in their compact layout.
 *
 * Both pages use the same `table.itg.gltc` rows as the compact search results,
 * so gallery-row extraction is delegated to [GalleryListParser]. Toplist rows
 * add a leading rank/score `<td>` and the pager lives in `table.ptt` /
 * `table.ptb`; neither affects row extraction. Popular has no pager, so its
 * [EhFeedPage.nextPage] is always null.
 */
object EhFeedParser {
    /**
     * Parses `/popular` (guest-accessible, no pagination). Site error pages,
     * login walls and rate-limit interstitials are reported by
     * [ParserUtils.detectError]; a page that is not a recognizable gallery list
     * throws [EhException.Parse].
     */
    fun parsePopular(html: String): EhFeedPage {
        val document = Jsoup.parse(html, EhUrls.HOST)
        ParserUtils.detectError(html)
        return EhFeedPage(
            items = parseItems(document, "热门"),
            nextPage = null,
        )
    }

    /**
     * Parses one toplist page.
     *
     * @param currentPage the zero-based page that was requested. It is only
     * used to choose the next page from the site's pagination links (the
     * smallest `p` greater than [currentPage]); the rows themselves are parsed
     * regardless. A missing next link yields `nextPage = null`.
     */
    fun parseToplist(html: String, currentPage: Int): EhFeedPage {
        require(currentPage >= 0) { "currentPage must be >= 0" }
        val document = Jsoup.parse(html, EhUrls.HOST)
        ParserUtils.detectError(html)
        return EhFeedPage(
            items = parseItems(document, "排行榜"),
            nextPage = nextToplistPage(document, currentPage),
        )
    }

    private fun parseItems(document: Document, feedLabel: String): List<GalleryItem> {
        val items = GalleryListParser.parse(document)
        if (items.isNotEmpty()) return items
        // A page that still links to galleries but whose rows we could not read
        // is a layout change, not an empty feed.
        if (GalleryListParser.hasUnsupportedLayout(document)) {
            throw EhException.Parse(
                "当前${feedLabel}列表布局暂时无法解析，请重试；如果仍然失败，可能是站点已改版。",
            )
        }
        if (document.selectFirst("table.itg") == null) {
            throw EhException.Parse("无法解析${feedLabel}页面")
        }
        // A well-formed list table with no gallery rows is a valid empty page
        // (out-of-range toplist page or temporarily empty list); the UI decides
        // how to present it.
        return emptyList()
    }

    /**
     * Finds the zero-based next page from the site's pager links: anchors in
     * `table.ptt` / `table.ptb` that point at `/toplist.php` and carry a `p`
     * query parameter. The smallest `p` greater than [currentPage] wins; links
     * without `p` (the current first page), links to earlier/current pages and
     * foreign or non-toplist links are ignored. This uses the pagination links
     * only — it never guesses from how many rows the page contains.
     */
    internal fun nextToplistPage(document: Document, currentPage: Int): Int? {
        var next: Int? = null
        for (anchor in document.select(TOPLIST_PAGER_LINKS)) {
            val href = anchor.absUrl("href").ifEmpty { anchor.attr("href") }
            val url = href.toHttpUrlOrNull() ?: continue
            if (!EhUrls.isSiteHost(url.host) || url.encodedPath != TOPLIST_PATH) continue
            val page = url.queryParameter("p")?.toIntOrNull() ?: continue
            if (page <= currentPage) continue
            val currentNext = next
            if (currentNext == null || page < currentNext) next = page
        }
        return next
    }

    private const val TOPLIST_PATH = "/toplist.php"
    private const val TOPLIST_PAGER_LINKS = "table.ptt a[href], table.ptb a[href]"
}
