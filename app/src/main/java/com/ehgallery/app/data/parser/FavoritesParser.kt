package com.ehgallery.app.data.parser

import com.ehgallery.app.data.model.FavoriteCategory
import com.ehgallery.app.data.model.FavoritesPage
import com.ehgallery.app.data.net.EhException
import com.ehgallery.app.data.net.EhUrls
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

object FavoritesParser {
    fun parse(html: String): FavoritesPage = parse(html) { EhUrls.listPageUrl(it)?.toString() }

    /**
     * Recommendation-sampling variant. The caller keeps temporary `sl=dm_0`
     * (compact) and `fs=f` (favorited-time order) cookies for the whole walk,
     * so the `#unext` cursor must be followed as the site returned it: adding
     * `inline_set=dm_l` here could interfere with the held sort setting.
     * Only scheme/host/path are validated (see [EhUrls.recommendationFavoritesNext]).
     */
    internal fun parseForRecommendation(html: String): FavoritesPage =
        parse(html) { EhUrls.recommendationFavoritesNext(it)?.toString() }

    private fun parse(html: String, nextUrlNormalizer: (String) -> String?): FavoritesPage {
        val document = Jsoup.parse(html, EhUrls.HOST)
        ParserUtils.detectError(html)
        if (document.selectFirst("table.itg") == null && document.selectFirst(".ido") == null) {
            throw EhException.Parse("无法解析收藏页面")
        }
        val items = GalleryListParser.parse(document)
        if (items.isEmpty() && GalleryListParser.hasUnsupportedLayout(document)) {
            throw EhException.Parse("当前收藏列表布局暂时无法解析，请重试；如果仍然失败，可能是站点已改版。")
        }
        val categories = parseCategories(document)
        val nextUrl = document.selectFirst("a#unext[href]")?.attr("href")
            ?.let(nextUrlNormalizer)
        val total = ParserUtils.totalCountFromSearchText(document.selectFirst(".searchtext")?.text())
        val notice = document.selectFirst(".searchwarn")?.text()?.trim()?.takeIf { it.isNotEmpty() }
        return FavoritesPage(
            categories = categories,
            items = items,
            nextUrl = nextUrl,
            totalCount = total,
            notice = notice,
        )
    }

    private fun parseCategories(document: Document): List<FavoriteCategory> {
        val fp = document.select(".ido .fp")
        if (fp.size < 10) return emptyList()
        val result = ArrayList<FavoriteCategory>(10)
        for (i in 0 until 10) {
            val element = fp[i]
            val count = ParserUtils.parseCount(element.child(0).text()) ?: 0
            val name = ParserUtils.clean(element.child(2).text()).ifEmpty { "收藏夹 ${i + 1}" }
            result += FavoriteCategory(index = i, name = name, count = count)
        }
        return result
    }
}
