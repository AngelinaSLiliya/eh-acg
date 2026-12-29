package com.ehgallery.app.data.recommendation

import com.ehgallery.app.data.model.GalleryCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FeedbackStoreTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun file(): File = File(temporaryFolder.root, "feedback.json")

    @Test
    fun recordsViewsFavoritesAndReadingProgress() {
        val store = FeedbackStore(file(), clock = { 1_000L })
        store.activateAccount("acc1")
        store.recordDetailView(1L, tags = listOf("artist:koizumi", "language:chinese"), category = GalleryCategory.DOUJINSHI, rating = 4.5, at = 1_000L)
        store.recordFavorite(1L, favorited = true, tags = listOf("artist:koizumi"), category = GalleryCategory.DOUJINSHI, rating = 4.5, at = 2_000L)
        store.recordReadingProgress(1L, page = 5, total = 10, tags = listOf("artist:koizumi"), at = 3_000L)
        val snapshot = store.snapshot()
        val feedback = snapshot.gallery(1L)
        assertNotNull(feedback)
        assertEquals(1, feedback!!.viewDays)
        assertTrue(feedback.favorite)
        assertEquals(2_000L, feedback.favoritedAt)
        assertEquals(5, feedback.lastReadPage)
        assertEquals(10, feedback.lastReadTotal)
        assertTrue(feedback.maxProgress > 0.5)
        assertTrue(snapshot.profileVersion >= 3L)
    }

    @Test
    fun tagPreferencesLikeHideAndRemove() {
        val store = FeedbackStore(file())
        store.activateAccount("acc1")
        val like = store.setTagPreference("artist:koizumi", TagPreferenceState.LIKE)
        assertNotNull(like)
        assertEquals(TagPreferenceState.LIKE, store.tagPreference("artist:koizumi")?.state)
        val hide = store.setTagPreference("female:big breasts", TagPreferenceState.HIDE)
        assertNotNull(hide)
        assertEquals(TagPreferenceState.HIDE, store.tagPreference("female:big breasts")?.state)
        // Ignored/AI tags are rejected.
        assertNull(store.setTagPreference("language:chinese", TagPreferenceState.LIKE))
        assertNull(store.setTagPreference("other:ai generated", TagPreferenceState.LIKE))
        assertTrue(store.removeTagPreference("artist:koizumi"))
        assertNull(store.tagPreference("artist:koizumi"))
    }

    @Test
    fun notInterestedHidesWholeGroupAndCanBeUndone() {
        val store = FeedbackStore(file())
        store.activateAccount("acc1")
        val entry = store.recordNotInterested(
            gid = 10L,
            groupKey = "g:1",
            memberGids = listOf(10L, 11L, 12L),
            tags = listOf("parody:blue archive", "artist:koizumi", "language:chinese"),
        )
        assertTrue(store.isNotInterested(10L, "g:1"))
        assertEquals(setOf(10L, 11L, 12L), store.snapshot().notInterestedGids())
        // language:* is not kept as a negative tag.
        assertFalse(entry.tags.contains("language:chinese"))
        assertTrue(store.undoNotInterested(entry))
        assertFalse(store.isNotInterested(10L, "g:1"))
        assertTrue(store.snapshot().notInterestedGids().isEmpty())
    }

    @Test
    fun importMyTagsReplacesOnlyPreviousImports() {
        val store = FeedbackStore(file())
        store.activateAccount("acc1")
        store.setTagPreference("artist:local", TagPreferenceState.LIKE)
        val imported = listOf(
            TagPreference("artist:koizumi", TagPreferenceState.LIKE, 2.0, TagPreferenceSource.MY_TAGS),
            TagPreference("female:big breasts", TagPreferenceState.HIDE, -2.0, TagPreferenceSource.MY_TAGS),
        )
        assertEquals(2, store.importMyTags(imported))
        assertEquals(TagPreferenceState.LIKE, store.tagPreference("artist:koizumi")?.state)
        assertEquals(TagPreferenceSource.MY_TAGS, store.tagPreference("artist:koizumi")?.source)
        assertEquals(TagPreferenceSource.LOCAL, store.tagPreference("artist:local")?.source)
        // Re-import with a smaller set drops old MY_TAGS entries, keeps local ones.
        assertEquals(1, store.importMyTags(listOf(TagPreference("parody:blue archive", TagPreferenceState.LIKE, 2.0, TagPreferenceSource.MY_TAGS))))
        assertNull(store.tagPreference("artist:koizumi"))
        assertNotNull(store.tagPreference("artist:local"))
        assertNotNull(store.tagPreference("parody:blue archive"))
    }

    @Test
    fun snapshotSurvivesRestartAndAccountsAreIsolated() {
        val first = FeedbackStore(file(), clock = { 100L })
        first.activateAccount("acc1")
        first.recordDetailView(1L, tags = listOf("artist:koizumi"), at = 100L)
        first.setTagPreference("artist:koizumi", TagPreferenceState.LIKE)

        val reloaded = FeedbackStore(file())
        reloaded.activateAccount("acc1")
        assertEquals(1L, reloaded.snapshot().gallery(1L)?.gid)
        assertNotNull(reloaded.tagPreference("artist:koizumi"))

        // Switching account wipes the previous account's local feedback.
        reloaded.activateAccount("acc2")
        assertNull(reloaded.snapshot().gallery(1L))
        assertTrue(reloaded.snapshot().tagPreferences.isEmpty())
    }

    @Test
    fun clearWipesEverything() {
        val store = FeedbackStore(file())
        store.activateAccount("acc1")
        store.recordDetailView(1L, tags = listOf("artist:koizumi"), at = 1L)
        store.setTagPreference("artist:koizumi", TagPreferenceState.LIKE)
        store.clear()
        assertTrue(store.snapshot().galleries.isEmpty())
        assertTrue(store.snapshot().tagPreferences.isEmpty())
    }
}
