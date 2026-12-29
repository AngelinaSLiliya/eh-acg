package com.ehgallery.app.ui.reader

import com.ehgallery.app.data.model.ReaderMode
import com.ehgallery.app.data.model.ReaderSettings
import com.ehgallery.app.data.model.ReadingDirection
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ReaderSettingsTest {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Test
    fun preloadCountDefaultsToTenAndIsClampedToZeroThroughThirty() {
        assertEquals(10, ReaderSettings().preloadCount)
        assertEquals(0, ReaderSettings.clampPreloadCount(-5))
        assertEquals(0, ReaderSettings.clampPreloadCount(0))
        assertEquals(15, ReaderSettings.clampPreloadCount(15))
        assertEquals(30, ReaderSettings.clampPreloadCount(30))
        assertEquals(30, ReaderSettings.clampPreloadCount(99))
    }

    @Test
    fun legacyStoredSettingsWithoutPreloadCountDecodeToTheDefault() {
        // 1.0.6 and earlier stored only mode/direction/keepScreenOn.
        val legacy = """{"mode":"VERTICAL","direction":"RTL","keepScreenOn":false}"""
        val decoded = json.decodeFromString<ReaderSettings>(legacy)
        assertEquals(ReaderMode.VERTICAL, decoded.mode)
        assertEquals(ReadingDirection.RTL, decoded.direction)
        assertFalse(decoded.keepScreenOn)
        assertEquals(ReaderSettings.DEFAULT_PRELOAD_COUNT, decoded.preloadCount)
    }

    @Test
    fun preloadCountRoundTripsThroughJson() {
        val encoded = json.encodeToString(ReaderSettings(preloadCount = 25))
        assertEquals(25, json.decodeFromString<ReaderSettings>(encoded).preloadCount)
    }
}
