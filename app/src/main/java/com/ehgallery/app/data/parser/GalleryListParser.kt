package com.ehgallery.app.data.parser

import com.ehgallery.app.data.model.GalleryCategory
import com.ehgallery.app.data.model.GalleryItem
import com.ehgallery.app.data.model.GalleryTag
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.util.Locale

/**
 * Parser for the compact ("dm_l") gallery list used by both search results and
 * favorites. The compact layout is enforced with `inline_set=dm_l` so we do not
 * depend on the account's saved site layout.
 */
object GalleryListParser {
    private val galleryHref = Regex("""/g/(\d+)/([0-9a-fA-F]+)""")
    private val ratingPx = Regex("""(\d+)px""")
    private val pagesPattern = Regex("""(\d[\d,]*)\s+pages?""", RegexOption.IGNORE_CASE)

    fun parse(document: Document): List<GalleryItem> {
        val table = document.selectFirst("table.itg.gltc")
            ?: document.selectFirst("table.itg")
        if (table != null) {
            val rows = table.select("tr")
            val result = ArrayList<GalleryItem>(rows.size)
            for (row in rows) {
                parseRow(row)?.let(result::add)
            }
            if (result.isNotEmpty()) return result.distinctBy { it.gid to it.token }
        }
        // Fallback for the classic thumbnail grid (sl=dm_1). The app normally
        // forces the compact layout, but an imported site-layout cookie or a
        // future change should not silently produce an empty list.
        val gridRows = document.select(".itg .gl1t, .gl1t")
        if (gridRows.isNotEmpty()) {
            val gridResult = ArrayList<GalleryItem>(gridRows.size)
            for (row in gridRows) {
                parseThumbnailRow(row)?.let(gridResult::add)
            }
            if (gridResult.isNotEmpty()) return gridResult.distinctBy { it.gid to it.token }
        }
        return emptyList()
    }

    /** True when the page looks like a gallery list but in a layout we do not know. */
    fun hasUnsupportedLayout(document: Document): Boolean =
        document.selectFirst(".itg a[href*=/g/]") != null

    private fun parseRow(row: Element): GalleryItem? {
        val titleLink = row.selectFirst("td.gl3c a[href*=/g/]")
            ?: row.selectFirst("a[href*=/g/]")
            ?: return null
        val hrefMatch = galleryHref.find(titleLink.attr("href")) ?: return null
        val gid = hrefMatch.groupValues[1].toLongOrNull() ?: return null
        val token = hrefMatch.groupValues[2].lowercase(Locale.US)
        if (token.isEmpty()) return null

        val title = ParserUtils.clean(
            row.selectFirst("td.gl3c .glink")?.text()
                ?: row.selectFirst(".glink")?.text()
                ?: titleLink.text(),
        ).ifEmpty { "未命名画廊" }

        val categoryText = ParserUtils.clean(
            row.selectFirst("td.gl1c .cn")?.text()
                ?: row.selectFirst("td.gl1c .cs")?.text()
                ?: row.selectFirst("td.glcat .cn")?.text()
                ?: row.selectFirst("td.glcat .cs")?.text(),
        )
        val category = categoryText.takeIf { it.isNotEmpty() }?.let { GalleryCategory.fromSiteLabel(it) }

        // Thumbnail: compact rows lazily load with data-src; other rows may
        // already have a real src. Never use the 1x1 data: placeholder.
        val thumbContainer = row.selectFirst(".glthumb") ?: row.selectFirst("td.gl2c")
        val img = thumbContainer?.selectFirst("img[data-src]") ?: thumbContainer?.selectFirst("img")
        val thumbUrl = imageUrlFrom(img)

        val infoCell = row.selectFirst("td.gl4c") ?: row.selectFirst(".glhide")
        val uploader = ParserUtils.clean(
            infoCell?.selectFirst("a[href*=/uploader/]")?.text()
                ?: row.selectFirst("a[href*=/uploader/]")?.text(),
        )

        val pagesText = infoCell?.text() ?: row.text()
        val pages = pagesPattern.find(pagesText)?.groupValues?.get(1)?.replace(",", "")?.toIntOrNull() ?: 0

        val rating = row.selectFirst(".ir")?.attr("style")?.let(::parseRating) ?: 0.0
        val favoriteNote = row.selectFirst(".glfnote")?.let { ParserUtils.clean(it.text()) }?.takeIf { it.isNotEmpty() }
        val tags = parseTags(row)

        return GalleryItem(
            gid = gid,
            token = token,
            title = title,
            category = category,
            uploader = uploader,
            pages = pages,
            rating = rating,
            thumbUrl = thumbUrl,
            favoriteNote = favoriteNote,
            tags = tags,
        )
    }

    /**
     * Compact rows hide their tag list in `.gt` (and, depending on the layout
     * variant, `.gtl` / `.gtw` / `.gtu` / `.gtd`) elements. Each element carries
     * `title="namespace:tag"`, e.g. `parody:blue archive`, `other:ai generated`
     * or `language:chinese`. The visible text may use abbreviated namespaces
     * (`m:crossdressing`), so the title attribute is authoritative; when it is
     * missing the text is split on the first colon and known abbreviations are
     * expanded. Tags are de-duplicated by normalized `namespace:name` in
     * document order.
     */
    private fun parseTags(row: Element): List<GalleryTag> {
        val elements = row.select(TAG_SELECTOR)
        if (elements.isEmpty()) return emptyList()
        val result = ArrayList<GalleryTag>(elements.size)
        val seen = HashSet<String>()
        for (element in elements) {
            val tag = parseTagElement(element) ?: continue
            if (seen.add(tag.fullName)) result += tag
        }
        return result
    }

    private fun parseTagElement(element: Element): GalleryTag? {
        val title = ParserUtils.clean(element.attr("title"))
        val raw = title.ifEmpty { ParserUtils.clean(element.text()) }
        if (raw.isEmpty()) return null
        val colon = raw.indexOf(':')
        if (colon > 0) {
            val namespace = normalizeTagNamespace(raw.substring(0, colon))
            val name = normalizeTagName(raw.substring(colon + 1))
            if (namespace.isNotEmpty() && name.isNotEmpty()) return GalleryTag(namespace, name)
        }
        val name = normalizeTagName(raw)
        if (name.isEmpty()) return null
        // No namespace available (title missing and text has no "ns:"):
        // keep the bare tag name rather than guessing a namespace.
        return GalleryTag(namespace = "", name = name)
    }

    private fun normalizeTagNamespace(raw: String): String {
        val namespace = raw.trim().lowercase(Locale.ROOT)
        return TAG_NAMESPACE_ALIASES[namespace] ?: namespace
    }

    private fun normalizeTagName(raw: String): String =
        raw.trim().replace(Regex("\\s+"), " ").lowercase(Locale.ROOT)

    private fun parseThumbnailRow(row: Element): GalleryItem? {
        val titleLink = row.selectFirst("a[href*=/g/]") ?: return null
        val hrefMatch = galleryHref.find(titleLink.attr("href")) ?: return null
        val gid = hrefMatch.groupValues[1].toLongOrNull() ?: return null
        val token = hrefMatch.groupValues[2].lowercase(Locale.US)
        val title = ParserUtils.clean(
            row.selectFirst(".gl4t")?.text()
                ?: row.selectFirst(".glink")?.text()
                ?: row.selectFirst("img[alt]")?.attr("alt")
                ?: titleLink.text(),
        ).ifEmpty { "未命名画廊" }
        val categoryText = ParserUtils.clean(
            row.selectFirst(".cs")?.text() ?: row.selectFirst(".cn")?.text(),
        )
        val category = categoryText.takeIf { it.isNotEmpty() }?.let { GalleryCategory.fromSiteLabel(it) }
        val img = row.selectFirst(".gl3t img") ?: row.selectFirst("img[data-src]") ?: row.selectFirst("img")
        val pagesText = (row.selectFirst(".gl5t") ?: row).text()
        val pages = pagesPattern.find(pagesText)?.groupValues?.get(1)?.replace(",", "")?.toIntOrNull() ?: 0
        val rating = row.selectFirst(".ir")?.attr("style")?.let(::parseRating) ?: 0.0
        val favoriteNote = row.selectFirst(".glfnote")?.let { ParserUtils.clean(it.text()) }?.takeIf { it.isNotEmpty() }
        return GalleryItem(
            gid = gid,
            token = token,
            title = title,
            category = category,
            uploader = "",
            pages = pages,
            rating = rating,
            thumbUrl = imageUrlFrom(img),
            favoriteNote = favoriteNote,
        )
    }

    private fun imageUrlFrom(img: Element?): String {
        if (img == null) return ""
        val lazy = img.attr("data-src").trim()
        if (lazy.isNotEmpty() && !lazy.startsWith("data:", ignoreCase = true)) {
            return absoluteImageUrl(lazy)
        }
        val src = img.attr("src").trim()
        if (src.isEmpty() || src.startsWith("data:", ignoreCase = true)) return ""
        return absoluteImageUrl(src)
    }

    private fun absoluteImageUrl(raw: String): String = when {
        raw.startsWith("//") -> "https:$raw"
        raw.startsWith("http://") -> raw.replaceFirst("http://", "https://")
        else -> raw
    }

    /**
     * The compact list encodes a star rating in the sprite position of `.ir`,
     * e.g. `background-position:0px -21px` (4.5 stars) or `-16px -1px` (4).
     * This mirrors EhViewer's parser. Gallery detail shows the precise value.
     */
    internal fun parseRating(style: String): Double {
        val nums = ratingPx.findAll(style).take(2).mapNotNull { it.groupValues[1].toIntOrNull() }.toList()
        if (nums.size < 2) return 0.0
        val x = nums[0]
        val y = nums[1]
        val whole = (x / 16).coerceAtLeast(0)
        var rating: Double = (5 - whole).toDouble()
        if (y == 21) rating -= 0.5
        return rating.coerceIn(0.0, 5.0)
    }

    private const val TAG_SELECTOR = ".gt, .gtl, .gtw, .gtu, .gtd"

    /** Long-form names for the one-letter/abbreviated namespaces shown in list text. */
    private val TAG_NAMESPACE_ALIASES = mapOf(
        "a" to "artist",
        "c" to "character",
        "char" to "character",
        "cos" to "cosplayer",
        "f" to "female",
        "g" to "group",
        "circle" to "group",
        "l" to "language",
        "lang" to "language",
        "loc" to "location",
        "m" to "male",
        "o" to "other",
        "p" to "parody",
        "series" to "parody",
        "r" to "reclass",
        "x" to "mixed",
    )
}
