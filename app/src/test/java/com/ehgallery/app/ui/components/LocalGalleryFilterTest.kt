package com.ehgallery.app.ui.components

import com.ehgallery.app.data.model.GalleryCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalGalleryFilterTest {
    @Test
    fun blankQueryMatchesEverything() {
        assertTrue(LocalGalleryFilter.matches("", null, ""))
        assertTrue(LocalGalleryFilter.matches("Some title", GalleryCategory.MANGA, "   "))
        assertTrue(LocalGalleryFilter.matches("", null, "\t\n"))
    }

    @Test
    fun matchesTitleIgnoringCaseAndSurroundingWhitespace() {
        assertTrue(LocalGalleryFilter.matches("Fate/Grand Order", null, "fate/grand"))
        assertTrue(LocalGalleryFilter.matches("Fate/Grand Order", GalleryCategory.MANGA, "  GRAND ORDER  "))
        assertFalse(LocalGalleryFilter.matches("Fate/Grand Order", null, "fgo"))
    }

    @Test
    fun matchesCategoryLabelIgnoringCaseAndWhitespace() {
        assertTrue(LocalGalleryFilter.matches("Some title", GalleryCategory.DOUJINSHI, "同人志"))
        assertTrue(LocalGalleryFilter.matches("Some title", GalleryCategory.DOUJINSHI, " 同人 "))
        assertTrue(LocalGalleryFilter.matches("Some title", GalleryCategory.ARTIST_CG, "画师 cg"))
        assertTrue(LocalGalleryFilter.matches("Some title", GalleryCategory.ARTIST_CG, "CG"))
    }

    @Test
    fun nullCategoryNeverMatchesNonBlankQuery() {
        assertFalse(LocalGalleryFilter.matches("Some title", null, "同人志"))
        assertTrue(LocalGalleryFilter.matches("同人志合集", null, "同人志"))
    }

    @Test
    fun unrelatedQueryDoesNotMatch() {
        assertFalse(LocalGalleryFilter.matches("Some title", GalleryCategory.MANGA, "uploader"))
        assertFalse(LocalGalleryFilter.matches("Some title", GalleryCategory.MANGA, "备注"))
        assertFalse(LocalGalleryFilter.matches("Some title", GalleryCategory.MANGA, "123456"))
    }

    @Test
    fun filterKeepsOrderAndUsesTitleOrCategory() {
        data class Row(val title: String, val category: GalleryCategory?)
        val rows = listOf(
            Row("Fate", GalleryCategory.MANGA),
            Row("Other", GalleryCategory.DOUJINSHI),
            Row("Another", null),
            Row("同人志合集", null),
        )

        assertSame(rows, LocalGalleryFilter.filter(rows, "  ", { it.title }, { it.category }))
        assertEquals(
            listOf(rows[0]),
            LocalGalleryFilter.filter(rows, "fate", { it.title }, { it.category }),
        )
        assertEquals(
            listOf(rows[1], rows[3]),
            LocalGalleryFilter.filter(rows, "同人", { it.title }, { it.category }),
        )
        assertEquals(
            listOf(rows[0]),
            LocalGalleryFilter.filter(rows, "漫画", { it.title }, { it.category }),
        )
        assertTrue(LocalGalleryFilter.filter(rows, "nothing", { it.title }, { it.category }).isEmpty())
    }
}
