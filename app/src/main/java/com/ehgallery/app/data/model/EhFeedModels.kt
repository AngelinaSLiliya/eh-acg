package com.ehgallery.app.data.model

/**
 * Official gallery toplists available on E-Hentai (`/toplist.php?tl=<tl>`).
 *
 * The site only exposes these four gallery time windows; there is no weekly
 * toplist. [tl] values mirror EhPanda's `ToplistsType.categoryIndex`.
 */
enum class EhToplistType(val label: String, val tl: Int) {
    /** Yesterday's galleries (`tl=15`). */
    DAY("日榜", 15),

    /** Galleries from the past month (`tl=13`). */
    MONTH("月榜", 13),

    /** Galleries from the past year (`tl=12`). */
    YEAR("年榜", 12),

    /** All-time galleries (`tl=11`). */
    ALL_TIME("总榜", 11),
}

/**
 * One page of the official Popular or Toplists feed.
 *
 * @property items galleries in page order. Toplist rows also carry the site's
 * rank/score column, which is not represented in [GalleryItem].
 * @property nextPage zero-based index of the next toplist page, or `null` on
 * the last page and for the Popular feed (which has no pagination). The value
 * is derived from the site's own pagination links, never from a row count.
 */
data class EhFeedPage(
    val items: List<GalleryItem> = emptyList(),
    val nextPage: Int? = null,
)

/**
 * True when the compact-row tags of this gallery contain `language:chinese`
 * (namespace and name compared case-insensitively).
 *
 * This mirrors the site's language tag only: the title, the site's `Chinese`
 * category label, and `language:translated` do not count, so a translated
 * gallery without `language:chinese` returns false. An empty tag list (for
 * example the classic thumbnail layout) also returns false.
 */
fun GalleryItem.matchesChineseFilter(): Boolean =
    tags.any { tag ->
        tag.namespace.equals(LANGUAGE_NAMESPACE, ignoreCase = true) &&
            tag.name.equals(CHINESE_TAG_NAME, ignoreCase = true)
    }

/**
 * Named form of [matchesChineseFilter] for callers that prefer an explicit
 * filter object. Both forms are pure functions over the parsed item.
 */
object EhFeedFilter {
    fun isChinese(item: GalleryItem): Boolean = item.matchesChineseFilter()
}

private const val LANGUAGE_NAMESPACE = "language"
private const val CHINESE_TAG_NAME = "chinese"
