package com.ehgallery.app.data.net

import com.ehgallery.app.data.model.EhFeedFilter
import com.ehgallery.app.data.model.EhFeedPage
import com.ehgallery.app.data.model.EhToplistType
import com.ehgallery.app.data.model.GalleryItem
import com.ehgallery.app.data.model.GalleryTag
import com.ehgallery.app.data.model.matchesChineseFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure model tests: toplist enum values, feed defaults and the Chinese filter. */
class EhFeedModelsTest {
    @Test
    fun toplistTypesUseTheOfficialTlValuesAndLabels() {
        // Only these four gallery time windows exist on the site; no weekly list.
        assertEquals(
            listOf(
                EhToplistType.DAY to 15,
                EhToplistType.MONTH to 13,
                EhToplistType.YEAR to 12,
                EhToplistType.ALL_TIME to 11,
            ),
            EhToplistType.entries.map { it to it.tl },
        )
        assertEquals(listOf("日榜", "月榜", "年榜", "总榜"), EhToplistType.entries.map { it.label })
    }

    @Test
    fun feedPageDefaultsAreAnEmptyFeedWithNoNextPage() {
        val page = EhFeedPage()
        assertTrue(page.items.isEmpty())
        assertNull(page.nextPage)
    }

    @Test
    fun chineseFilterMatchesOnlyTheLanguageChineseTag() {
        // language:chinese -> true, alone or alongside other tags.
        assertTrue(item(GalleryTag("language", "chinese")).matchesChineseFilter())
        assertTrue(
            item(GalleryTag("language", "english"), GalleryTag("language", "chinese"))
                .matchesChineseFilter(),
        )
        // Namespace and name are compared case-insensitively.
        assertTrue(item(GalleryTag("Language", "Chinese")).matchesChineseFilter())
        assertTrue(item(GalleryTag("LANGUAGE", "CHINESE")).matchesChineseFilter())
        // The named object form agrees with the extension.
        assertTrue(EhFeedFilter.isChinese(item(GalleryTag("language", "chinese"))))

        // English only -> false.
        assertFalse(item(GalleryTag("language", "english")).matchesChineseFilter())
        // language:translated without language:chinese -> false.
        assertFalse(
            item(GalleryTag("language", "english"), GalleryTag("language", "translated"))
                .matchesChineseFilter(),
        )
        assertFalse(item(GalleryTag("language", "translated")).matchesChineseFilter())
        // The name must be exactly "chinese" in the language namespace.
        assertFalse(item(GalleryTag("other", "chinese")).matchesChineseFilter())
        assertFalse(item(GalleryTag("language", "chinese simplified")).matchesChineseFilter())
        // No tags (e.g. thumbnail layout) -> false.
        assertFalse(item().matchesChineseFilter())
        assertFalse(EhFeedFilter.isChinese(item()))
    }

    private fun item(vararg tags: GalleryTag) = GalleryItem(
        gid = 1L,
        token = "0123456789",
        title = "filter test",
        tags = tags.toList(),
    )
}
