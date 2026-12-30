package com.ehgallery.app.ui.gallery

import com.ehgallery.app.data.EhRepository
import com.ehgallery.app.data.model.FavoriteCategory
import com.ehgallery.app.data.model.FavoriteEditor
import com.ehgallery.app.data.model.FavoriteState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 1.3.0 card favorite sheet: pure prefill/fallback logic mirrored from the
 * gallery detail sheet. No Android or Compose runtime is required here.
 */
class CardFavoriteHostTest {
    private val categories = listOf(
        FavoriteCategory(0, "默认", 12),
        FavoriteCategory(1, "喜欢", 3),
        FavoriteCategory(2, "待看", 0),
    )

    private val remoteCategories = listOf(
        FavoriteCategory(0, "远端收藏夹 1", 0),
        FavoriteCategory(1, "远端收藏夹 2", 0),
    )

    @Test
    fun editorPrefillsCategoryNoteAndFavoritedState() {
        val prefill = resolveCardFavoritePrefill(
            editor = FavoriteEditor(
                state = FavoriteState(favorited = true, category = 2, note = "画风很好"),
                categories = categories,
            ),
            repoCategories = listOf(FavoriteCategory(9, "缓存", 0)),
            remoteCategories = remoteCategories,
            knownFavoritedGids = emptySet(),
            gid = 100L,
            fallbackNote = "列表备注",
        )

        assertEquals(categories, prefill.categories)
        assertEquals(2, prefill.selectedCategory)
        assertEquals("画风很好", prefill.note)
        assertEquals("画风很好".toByteArray(Charsets.UTF_8).size, prefill.noteBytes)
        assertTrue(prefill.currentlyFavorited)
        assertFalse(prefill.editorMissing)
    }

    @Test
    fun editorNoteIsAuthoritativeOverListNote() {
        val prefill = resolveCardFavoritePrefill(
            editor = FavoriteEditor(
                state = FavoriteState(favorited = true, category = 1, note = ""),
                categories = categories,
            ),
            repoCategories = emptyList(),
            remoteCategories = null,
            knownFavoritedGids = setOf(100L),
            gid = 100L,
            fallbackNote = "旧列表备注",
        )

        assertEquals("", prefill.note)
        assertEquals(0, prefill.noteBytes)
        assertEquals(1, prefill.selectedCategory)
        assertFalse(prefill.editorMissing)
    }

    @Test
    fun missingEditorUsesRepoCategoriesAndWarnsForKnownFavorite() {
        val prefill = resolveCardFavoritePrefill(
            editor = null,
            repoCategories = categories,
            remoteCategories = remoteCategories,
            knownFavoritedGids = setOf(7L),
            gid = 7L,
            fallbackNote = "旧备注",
        )

        assertEquals(categories, prefill.categories)
        assertNull(prefill.selectedCategory)
        assertEquals("旧备注", prefill.note)
        assertEquals("旧备注".toByteArray(Charsets.UTF_8).size, prefill.noteBytes)
        assertTrue(prefill.currentlyFavorited)
        assertTrue(prefill.editorMissing)
    }

    @Test
    fun missingEditorFallsBackToRemoteCategoriesWhenRepoCacheIsEmpty() {
        val prefill = resolveCardFavoritePrefill(
            editor = null,
            repoCategories = emptyList(),
            remoteCategories = remoteCategories,
            knownFavoritedGids = emptySet(),
            gid = 7L,
        )

        assertEquals(remoteCategories, prefill.categories)
        assertNull(prefill.selectedCategory)
        assertEquals("", prefill.note)
        assertEquals(0, prefill.noteBytes)
        assertFalse(prefill.currentlyFavorited)
        assertFalse(prefill.editorMissing)
    }

    @Test
    fun allCategorySourcesEmptyFallsBackToDefaultTen() {
        val prefill = resolveCardFavoritePrefill(
            editor = null,
            repoCategories = emptyList(),
            remoteCategories = emptyList(),
            knownFavoritedGids = emptySet(),
            gid = 7L,
        )

        val defaults = EhRepository.defaultFavoriteCategories()
        assertEquals(defaults, prefill.categories)
        assertEquals(10, prefill.categories.size)
        assertEquals(0, prefill.categories.first().index)
        assertEquals(9, prefill.categories.last().index)
        assertNull(prefill.selectedCategory)
        assertFalse(prefill.currentlyFavorited)
        assertFalse(prefill.editorMissing)
    }

    @Test
    fun favoritedEditorWithoutCategoryWarnsAboutOverwrite() {
        val prefill = resolveCardFavoritePrefill(
            editor = FavoriteEditor(
                state = FavoriteState(favorited = true, category = null, note = ""),
                categories = categories,
            ),
            repoCategories = emptyList(),
            remoteCategories = null,
            knownFavoritedGids = emptySet(),
            gid = 7L,
        )

        assertTrue(prefill.currentlyFavorited)
        assertNull(prefill.selectedCategory)
        assertTrue(prefill.editorMissing)
    }

    @Test
    fun knownFavoriteWinsWhenEditorReportsNotFavorited() {
        val prefill = resolveCardFavoritePrefill(
            editor = FavoriteEditor(
                state = FavoriteState(favorited = false, category = null, note = ""),
                categories = categories,
            ),
            repoCategories = emptyList(),
            remoteCategories = null,
            knownFavoritedGids = setOf(42L),
            gid = 42L,
        )

        assertTrue(prefill.currentlyFavorited)
        assertTrue(prefill.editorMissing)
        assertNull(prefill.selectedCategory)
    }

    @Test
    fun categoryOutsideCategoryListIsNotSelectedButNotMissingEditor() {
        val prefill = resolveCardFavoritePrefill(
            editor = FavoriteEditor(
                state = FavoriteState(favorited = true, category = 99, note = "备注"),
                categories = categories,
            ),
            repoCategories = emptyList(),
            remoteCategories = null,
            knownFavoritedGids = emptySet(),
            gid = 7L,
        )

        assertNull(prefill.selectedCategory)
        assertTrue(prefill.currentlyFavorited)
        assertFalse(prefill.editorMissing)
    }

    @Test
    fun noteByteCountMatchesSiteUtf8Limit() {
        assertEquals(3, favoriteNoteUtf8Bytes("abc"))
        assertEquals(6, favoriteNoteUtf8Bytes("中文"))
        assertEquals(4, favoriteNoteUtf8Bytes("\uD83D\uDE00"))
        assertEquals(200, favoriteNoteUtf8Bytes("a".repeat(200)))
        assertTrue(favoriteNoteUtf8Bytes("a".repeat(201)) > FAVORITE_NOTE_MAX_BYTES)
        assertTrue(favoriteNoteUtf8Bytes("汉".repeat(67)) > FAVORITE_NOTE_MAX_BYTES)
        assertFalse(favoriteNoteUtf8Bytes("汉".repeat(66)) > FAVORITE_NOTE_MAX_BYTES)
    }
}
