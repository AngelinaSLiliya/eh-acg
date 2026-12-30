package com.ehgallery.app.data.parser

import com.ehgallery.app.data.model.FavoriteState
import com.ehgallery.app.data.model.GalleryCategory
import com.ehgallery.app.data.model.GalleryDetail
import com.ehgallery.app.data.model.GalleryPageRef
import com.ehgallery.app.data.net.EhException
import com.ehgallery.app.data.net.EhUrls
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

object GalleryDetailParser {
    private val gidPattern = Regex("""var\s+gid\s*=\s*(\d+)\s*;""")
    private val tokenPattern = Regex("""var\s+token\s*=\s*"([0-9a-fA-F]+)"\s*;""")
    private val coverPattern = Regex("""url\(\s*['"]?([^'")]+)['"]?\s*\)""")
    private val pageLinkPattern = Regex("""/s/([0-9a-fA-F]+)/(\d+)-(\d+)""")
    private val favoriteSlotPattern = Regex("""fav\.png\)[^"]*?background-position:\s*0px\s+-(\d+)px""")
    private val ratingPattern = Regex("""([0-9]+(?:\.[0-9]+)?)""")

    fun parse(html: String, fallbackGid: Long, fallbackToken: String): GalleryDetail {
        ParserUtils.detectError(html)
        val document = Jsoup.parse(html, EhUrls.HOST)
        val gid = gidPattern.find(html)?.groupValues?.get(1)?.toLongOrNull() ?: fallbackGid
        val token = tokenPattern.find(html)?.groupValues?.get(1)?.lowercase() ?: fallbackToken
        if (gid <= 0 || token.isBlank()) throw EhException.Parse("无法解析画廊标识")

        val title = ParserUtils.clean(document.getElementById("gn")?.text())
        if (title.isEmpty()) throw EhException.Parse("无法解析画廊标题")
        val titleJpn = ParserUtils.clean(document.getElementById("gj")?.text())

        val categoryText = ParserUtils.clean(
            document.selectFirst("#gdc .cn")?.text()
                ?: document.selectFirst("#gdc .cs")?.text()
                ?: document.selectFirst("#gdc")?.text(),
        )
        val category = categoryText.takeIf { it.isNotEmpty() }?.let { GalleryCategory.fromSiteLabel(it) }

        val uploader = ParserUtils.clean(
            document.selectFirst("#gdn a[href*=/uploader/]")?.text()
                ?: document.getElementById("gdn")?.text(),
        )

        var posted = ""
        var language = ""
        var fileSize = ""
        var pages = 0
        var favoriteCount: Int? = null
        for (row in document.select("#gdd tr")) {
            val key = ParserUtils.clean(row.selectFirst(".gdt1")?.text())
            val valueCell = row.selectFirst(".gdt2") ?: continue
            val value = ParserUtils.clean(valueCell.ownText().ifEmpty { valueCell.text() })
            when {
                key.startsWith("Posted", ignoreCase = true) -> posted = value
                key.startsWith("Language", ignoreCase = true) -> language = value
                key.startsWith("File Size", ignoreCase = true) -> fileSize = value
                key.startsWith("Length", ignoreCase = true) -> {
                    pages = ParserUtils.extractDigits(value) ?: 0
                }
                key.startsWith("Favorited", ignoreCase = true) -> {
                    favoriteCount = when (value.lowercase()) {
                        "never" -> 0
                        "once" -> 1
                        else -> ParserUtils.extractDigits(value) ?: 0
                    }
                }
            }
        }

        val rating = parseRating(document)
        val ratingCount = ParserUtils.parseCount(document.getElementById("rating_count")?.text())

        val favoriteLink = document.selectFirst("#gdf #favoritelink")
            ?: document.selectFirst("#favoritelink")
            ?: document.selectFirst("#gdf a")
        val favoriteLinkText = ParserUtils.clean(favoriteLink?.text() ?: document.getElementById("gdf")?.text())
        val isFavorited = favoriteLinkText.isNotEmpty() && !favoriteLinkText.equals("Add to Favorites", ignoreCase = true)
        val favoriteSlot = favoriteSlotPattern.find(html)?.groupValues?.get(1)?.toIntOrNull()?.let {
            ((it - 2) / 19).takeIf { slot -> slot in 0..9 }
        }
        val favorite = FavoriteState(
            favorited = isFavorited,
            category = if (isFavorited) favoriteSlot else null,
            note = "",
        )

        val tags = parseTags(document)
        val thumbUrl = parseCover(document, html)
        val previewPages = parsePreviewPages(document, gid)

        return GalleryDetail(
            gid = gid,
            token = token,
            title = title,
            titleJpn = titleJpn,
            category = category,
            uploader = uploader,
            posted = posted,
            language = language,
            fileSize = fileSize,
            pages = pages,
            rating = rating,
            ratingCount = ratingCount,
            favoriteCount = favoriteCount,
            thumbUrl = thumbUrl,
            tags = tags,
            description = null,
            previewPages = previewPages,
            favorite = favorite,
            favoriteName = favoriteLinkText.takeIf { isFavorited },
        )
    }

    private fun parseRating(document: Document): Double {
        val label = ParserUtils.clean(document.getElementById("rating_label")?.text())
        if (label.isEmpty() || label.contains("Not Yet Rated", ignoreCase = true)) return 0.0
        return ratingPattern.find(label)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
    }

    private fun parseCover(document: Document, html: String): String {
        val style = document.selectFirst("#gd1 div[style]")?.attr("style")
            ?: document.selectFirst("#gd1 [style]")?.attr("style")
        val fromStyle = style?.let { coverPattern.find(it)?.groupValues?.get(1) }
        val raw = fromStyle?.trim()
            ?: document.selectFirst("meta[property=og:image]")?.attr("content")?.trim()
            ?: document.selectFirst("#gd1 img")?.attr("src")?.trim()
        return when {
            raw.isNullOrEmpty() -> ""
            raw.startsWith("//") -> "https:$raw"
            raw.startsWith("http://") -> raw.replaceFirst("http://", "https://")
            else -> raw
        }
    }

    private fun parseTags(document: Document): List<com.ehgallery.app.data.model.GalleryTag> {
        val result = ArrayList<com.ehgallery.app.data.model.GalleryTag>()
        for (row in document.select("#taglist tr")) {
            val namespace = ParserUtils.clean(row.selectFirst("td.tc")?.text()).removeSuffix(":").trim()
            if (namespace.isEmpty()) continue
            val cell = row.select("td").getOrNull(1) ?: continue
            for (tagElement in cell.children()) {
                val isTag = tagElement.classNames().any {
                    it == "gt" || it == "gtl" || it == "gtw" || it == "gtu" || it == "gtd"
                }
                if (!isTag) continue
                val rawName = tagElement.selectFirst("a")?.text() ?: tagElement.text()
                val name = ParserUtils.clean(rawName.substringBefore('|'))
                if (name.isNotEmpty()) {
                    result += com.ehgallery.app.data.model.GalleryTag(namespace = namespace, name = name)
                }
            }
        }
        return result
    }

    private fun parsePreviewPages(document: Document, gid: Long): List<GalleryPageRef> {
        val result = LinkedHashMap<Int, GalleryPageRef>()
        for (link in document.select("#gdt a[href]")) {
            val match = pageLinkPattern.find(link.attr("href")) ?: continue
            val linkGid = match.groupValues[2].toLongOrNull() ?: continue
            if (linkGid != gid) continue
            val pageNumber = match.groupValues[3].toIntOrNull() ?: continue
            if (pageNumber < 1) continue
            val thumb = parsePreviewThumb(link)
            result[pageNumber - 1] = GalleryPageRef(
                index = pageNumber - 1,
                token = match.groupValues[1].lowercase(),
                thumbUrl = thumb.url,
                thumbWidth = thumb.width,
                thumbHeight = thumb.height,
                thumbOffsetX = thumb.offsetX,
                thumbOffsetY = thumb.offsetY,
            )
        }
        return result.values.sortedBy { it.index }
    }

    /**
     * 1.2.2: the detail page's `#gdt` entries carry their preview thumbnail as
     * an inline `background:url(...)` on the inner div (classic layout) or as
     * an `<img src/data-src>` (newer layout). Both are extracted here so the
     * detail thumbnail strip and the reader's thumbnail browser can show the
     * site-provided previews without downloading full page images.
     */
    private data class PreviewThumb(
        val url: String = "",
        val width: Int = 0,
        val height: Int = 0,
        val offsetX: Int = 0,
        val offsetY: Int = 0,
    )

    private fun parsePreviewThumb(link: Element): PreviewThumb {
        val style = link.selectFirst("div[style]")?.attr("style").orEmpty()
        if (style.isNotEmpty()) {
            val match = Regex("url\\(\\s*['\"]?([^'\")]+)['\"]?\\s*\\)").find(style)
            val url = match?.groupValues?.getOrNull(1)?.trim().orEmpty()
            if (url.isNotEmpty()) {
                val width = Regex("width\\s*:\\s*(\\d+)px").find(style)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
                val height = Regex("height\\s*:\\s*(\\d+)px").find(style)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
                // `background:... url(...) -200px 0 no-repeat` (the y offset may
                // omit the `px` unit, e.g. `-0px 0`).
                val pos = Regex("url\\([^)]*\\)\\s+(-?\\d+)(?:px)?\\s+(-?\\d+)(?:px)?").find(style)
                val offsetX = pos?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { kotlin.math.abs(it) } ?: 0
                val offsetY = pos?.groupValues?.getOrNull(2)?.toIntOrNull()?.let { kotlin.math.abs(it) } ?: 0
                return PreviewThumb(url = url, width = width, height = height, offsetX = offsetX, offsetY = offsetY)
            }
        }
        val img = link.selectFirst("img") ?: return PreviewThumb()
        val url = img.attr("data-src").ifBlank { img.attr("src") }.trim()
        return PreviewThumb(url = url)
    }
}
