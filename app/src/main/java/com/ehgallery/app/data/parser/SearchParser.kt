package com.ehgallery.app.data.parser

import com.ehgallery.app.data.model.SearchPage
import com.ehgallery.app.data.net.EhException
import com.ehgallery.app.data.net.EhUrls
import org.jsoup.Jsoup

object SearchParser {
    fun parse(html: String): SearchPage {
        val document = Jsoup.parse(html, EhUrls.HOST)
        ParserUtils.detectError(html)

        val items = GalleryListParser.parse(document)
        val searchText = document.selectFirst(".searchtext")?.text()
        val warnText = document.selectFirst(".searchwarn")?.text()?.trim()?.takeIf { it.isNotEmpty() }
        val total = ParserUtils.totalCountFromSearchText(searchText)
        val nextUrl = document.selectFirst("a#unext[href]")?.attr("href")
            ?.let { EhUrls.listPageUrl(it) }
            ?.toString()

        if (items.isEmpty() && GalleryListParser.hasUnsupportedLayout(document)) {
            throw EhException.Parse("当前列表布局暂时无法解析，请重试；如果仍然失败，可能是站点已改版。")
        }
        val isNoHits = html.contains("No hits found", ignoreCase = true) ||
            html.contains("No unfiltered results", ignoreCase = true)
        if (total == null && items.isEmpty() && !isNoHits && document.selectFirst("table.itg") == null) {
            throw EhException.Parse("无法解析搜索结果页面")
        }

        return SearchPage(
            items = items,
            nextUrl = nextUrl,
            totalCount = total ?: if (isNoHits) 0 else null,
            notice = warnText,
        )
    }
}
