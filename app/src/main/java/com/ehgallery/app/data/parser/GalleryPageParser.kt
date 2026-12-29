package com.ehgallery.app.data.parser

import com.ehgallery.app.data.model.GalleryPage
import com.ehgallery.app.data.net.EhException
import com.ehgallery.app.data.net.EhUrls
import org.jsoup.Jsoup
import java.util.Locale

object GalleryPageParser {
    private val widthPattern = Regex("""width\s*:\s*(\d+)px""", RegexOption.IGNORE_CASE)
    private val heightPattern = Regex("""height\s*:\s*(\d+)px""", RegexOption.IGNORE_CASE)

    fun parse(html: String, expectedGid: Long, pageIndex: Int): GalleryPage {
        ParserUtils.detectError(html)
        val document = Jsoup.parse(html, EhUrls.HOST)
        val img = document.selectFirst("img#img")
            ?: throw EhException.Parse("无法解析阅读页图片地址")
        val rawSrc = img.attr("src").trim()
        if (rawSrc.isEmpty() || rawSrc.startsWith("data:", ignoreCase = true) || rawSrc.contains("blank.gif")) {
            throw EhException.Parse("阅读页未返回图片地址，可能该页暂时不可用")
        }
        val imageUrl = when {
            rawSrc.startsWith("//") -> "https:$rawSrc"
            rawSrc.startsWith("http://") -> rawSrc.replaceFirst("http://", "https://")
            rawSrc.startsWith("http") -> rawSrc
            else -> EhUrls.HOST.trimEnd('/') + "/" + rawSrc.trimStart('/')
        }
        val style = img.attr("style")
        // The live page currently uses `height:1816px;width:1280px`, while older
        // captures used the opposite order; parse each dimension independently.
        val width = widthPattern.find(style)?.groupValues?.get(1)?.toIntOrNull()
        val height = heightPattern.find(style)?.groupValues?.get(1)?.toIntOrNull()
        return GalleryPage(
            index = pageIndex,
            imageUrl = imageUrl,
            width = width,
            height = height,
        )
    }
}
