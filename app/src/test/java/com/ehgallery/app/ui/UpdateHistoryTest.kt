package com.ehgallery.app.ui

import com.ehgallery.app.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM checks for the current update-history content and its accordion rules.
 * No Android/Robolectric dependency is needed here.
 */
class UpdateHistoryTest {
    @Test
    fun firstEntryIsTheCurrent131ReleaseWithSummaryAndNotes() {
        val first = UpdateHistory.entries.first()
        assertEquals("1.3.1", first.version)
        assertTrue("1.3.1 summary must be present for the What's New dialog", first.summary.isNotEmpty())
        assertTrue("1.3.1 detailed notes must be present for 历史版本", first.notes.isNotEmpty())
        assertTrue(first.summary.none { it.isBlank() })
        assertTrue(first.notes.none { it.isBlank() })
    }

    @Test
    fun entriesAreNewestFirstAndOlderReleasesKeepNotesWithoutDialogSummary() {
        assertEquals(
            listOf("1.3.1", "1.3.0", "1.2.2", "1.2.1", "1.2.0", "1.1.2", "1.1", "1.0.7", "1.0.1 – 1.0.6", "1.0.0"),
            UpdateHistory.entries.map { it.version },
        )
        assertEquals("1.3.0", UpdateHistory.entries[1].version)
        UpdateHistory.entries.drop(1).forEach { entry ->
            assertTrue("${entry.version} must keep its detailed notes", entry.notes.isNotEmpty())
            assertTrue("${entry.version} is not the current dialog release", entry.summary.isEmpty())
        }
    }

    @Test
    fun releaseContentCoversThe131HighlightsAndKeeps130Content() {
        val entry = UpdateHistory.entries.first()
        val summary = entry.summary.joinToString("\n")
        val notes = entry.notes.joinToString("\n")
        listOf(
            "本地下载", "EHV", "散图", "ZIP/CBZ", "⭐", "社区建议", "Issue #1", "版本分流", "本地导入",
        ).forEach { keyword ->
            assertTrue("1.3.1 summary should mention $keyword", summary.contains(keyword))
        }
        listOf(
            "本地下载", "EHV", "散图", "ZIP / CBZ", "ComicInfo.xml", "minFromVersionCode",
            "⭐", "GitHub Issues", "复制", "离线阅读", "不访问", "重复导入",
        ).forEach { keyword ->
            assertTrue("1.3.1 notes should mention $keyword", notes.contains(keyword))
        }

        val v130 = UpdateHistory.entries.first { it.version == "1.3.0" }
        val notes130 = v130.notes.joinToString("\n")
        listOf(
            "主页", "EH热门", "EH排行", "Popular", "Toplists", "10 条", "回顶部",
            "刷新提醒", "以后不再提示", "心形", "折叠", "当前版本", "历史版本", "关于与其他",
        ).forEach { keyword ->
            assertTrue("1.3.0 notes should mention $keyword", notes130.contains(keyword))
        }
    }

    @Test
    fun summaryStaysConciseWhileNotesStayDetailed() {
        val entry = UpdateHistory.entries.first()
        val summaryChars = entry.summary.sumOf { it.length }
        val notesChars = entry.notes.sumOf { it.length }
        assertTrue("summary should not copy the long-form notes", summaryChars < notesChars)
        assertTrue("summary should fit in a compact dialog", entry.summary.size <= 8)
        assertTrue("summary should be more than a single sentence", entry.summary.size >= 3)
    }

    @Test
    fun currentVersionStripsTheDebugSuffixFromBuildConfig() {
        assertEquals("1.3.1", UpdateHistory.currentVersion())
        assertEquals("1.3.1", UpdateHistory.currentVersion("1.3.1-debug"))
        assertEquals("1.3.1", UpdateHistory.currentVersion("1.3.1"))
        assertEquals(
            BuildConfig.VERSION_NAME.substringBefore("-debug"),
            UpdateHistory.currentVersion(),
        )
    }

    @Test
    fun currentEntryResolvesTheInstalledVersionAndFallsBackForAheadVersions() {
        assertEquals("1.3.1", UpdateHistory.currentEntry().version)
        assertEquals("1.3.1", UpdateHistory.currentEntry("1.3.1-debug").version)
        assertEquals("1.3.1", UpdateHistory.currentEntry("1.3.2-debug").version)
        assertFalse(UpdateHistory.currentEntry().notes.isEmpty())
    }

    @Test
    fun initialExpandedVersionDefaultsToCurrentAndHonoursARequestedTarget() {
        assertEquals("1.3.1", UpdateHistory.initialExpandedVersionFor("1.3.1"))
        assertEquals("1.3.0", UpdateHistory.initialExpandedVersionFor("1.3.1", "1.3.0"))
        assertEquals("1.3.1", UpdateHistory.initialExpandedVersionFor("1.3.1", "1.3.1"))
        // Unknown targets fall back to the current release instead of expanding nothing.
        assertEquals("1.3.1", UpdateHistory.initialExpandedVersionFor("1.3.1", "9.9.9"))
        // A version that is not in the bundled history collapses everything.
        assertNull(UpdateHistory.initialExpandedVersionFor("9.9.9"))
    }

    @Test
    fun accordionToggleKeepsAtMostOneEntryExpanded() {
        assertEquals("1.3.0", UpdateHistory.toggleExpandedVersion(null, "1.3.0"))
        assertEquals("1.2.2", UpdateHistory.toggleExpandedVersion("1.3.0", "1.2.2"))
        assertEquals("1.1.2", UpdateHistory.toggleExpandedVersion("1.2.2", "1.1.2"))
        assertNull(UpdateHistory.toggleExpandedVersion("1.1.2", "1.1.2"))
    }
}
