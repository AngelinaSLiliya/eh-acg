package com.ehgallery.app.data.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionCompareTest {
    private fun release(
        versionName: String,
        versionCode: Int = 0,
    ) = UpdateRelease(
        versionName = versionName,
        versionCode = versionCode,
        tag = "v$versionName",
        apkAsset = "EH-Acg-$versionName-release.apk",
        downloadUrl = "https://example.invalid/app.apk",
    )

    @Test
    fun normalizeStripsLeadingVAndDebugSuffixButKeepsPrerelease() {
        assertEquals("1.2.0", VersionCompare.normalizeVersionName("v1.2.0"))
        assertEquals("1.2.0", VersionCompare.normalizeVersionName("V1.2.0"))
        assertEquals("1.2.0", VersionCompare.normalizeVersionName("1.2.0-debug"))
        assertEquals("1.2.0", VersionCompare.normalizeVersionName("v1.2.0-debug"))
        assertEquals("1.2.0-beta", VersionCompare.normalizeVersionName("1.2.0-beta"))
        assertEquals("1.2.0-beta", VersionCompare.normalizeVersionName("v1.2.0-beta-debug"))
        assertEquals("version", VersionCompare.normalizeVersionName("version"))
        assertEquals("", VersionCompare.normalizeVersionName("   "))
    }

    @Test
    fun semanticOrderingHandlesMissingSegmentsAndLargeNumbers() {
        assertTrue(VersionCompare.compare("1.2.0", "1.1.2") > 0)
        assertTrue(VersionCompare.compare("1.1.2", "1.2.0") < 0)
        assertEquals(0, VersionCompare.compare("1.2", "1.2.0"))
        assertEquals(0, VersionCompare.compare("v1.2.0", "1.2.0"))
        assertTrue(VersionCompare.compare("1.10.0", "1.9.9") > 0)
        assertTrue(VersionCompare.compare("2.0.0", "1.99.99") > 0)
        assertTrue(VersionCompare.compare("1.2.0.1", "1.2.0") > 0)
        assertTrue(VersionCompare.compare("1.2.1", "1.2") > 0)
    }

    @Test
    fun prereleaseSortsBeforeReleaseAndFollowsSemverIdentifiers() {
        assertTrue(VersionCompare.compare("1.2.0-beta", "1.2.0") < 0)
        assertTrue(VersionCompare.compare("1.2.0", "1.2.0-beta") > 0)
        assertTrue(VersionCompare.compare("1.2.0-beta.2", "1.2.0-beta") > 0)
        assertTrue(VersionCompare.compare("1.2.0-beta.1", "1.2.0-beta.2") < 0)
        assertTrue(VersionCompare.compare("1.2.0-alpha", "1.2.0-beta") < 0)
        assertTrue(VersionCompare.compare("1.2.0-rc.1", "1.2.0-beta.9") > 0)
        assertTrue(VersionCompare.compare("1.2.0-1", "1.2.0-alpha") < 0)
        assertTrue(VersionCompare.compare("1.2.0-alpha.1", "1.2.0-alpha") > 0)
        // Build metadata is ignored for ordering.
        assertEquals(0, VersionCompare.compare("1.2.0+build.5", "1.2.0+build.9"))
    }

    @Test
    fun debugBuildVersionNamesCompareEqualToRelease() {
        assertFalse(VersionCompare.isNewer("1.2.0", "1.2.0-debug"))
        assertFalse(VersionCompare.isNewer("1.2.0-debug", "1.2.0"))
        assertTrue(VersionCompare.isNewer("1.2.1", "1.2.0-debug"))
        assertTrue(VersionCompare.isNewer("v1.2.1", "1.2.0-debug"))
    }

    @Test
    fun unparseableVersionsFallBackToStringComparison() {
        assertTrue(VersionCompare.compare("abc", "abb") > 0)
        assertEquals(0, VersionCompare.compare("ABC", "abc"))
        assertNull(VersionCompare.parse("not-a-version"))
        assertNull(VersionCompare.parse(""))
        assertNotNull(VersionCompare.parse("1.2.0-beta.1"))
    }

    @Test
    fun versionCodeIsAuthoritativeWhenPresent() {
        // versionCode says newer even if the versionName looks older (publish mistake).
        assertTrue(
            VersionCompare.isNewerRelease(
                release("1.1.0", versionCode = 13),
                currentVersionName = "1.1.2",
                currentVersionCode = 12,
            ),
        )
        // versionCode not bumped => not an update even with a higher versionName.
        assertFalse(
            VersionCompare.isNewerRelease(
                release("9.9.9", versionCode = 12),
                currentVersionName = "1.1.2",
                currentVersionCode = 12,
            ),
        )
        assertFalse(
            VersionCompare.isNewerRelease(
                release("1.2.0", versionCode = 13),
                currentVersionName = "1.2.0",
                currentVersionCode = 13,
            ),
        )
        assertTrue(
            VersionCompare.isNewerRelease(
                release("1.2.0", versionCode = 13),
                currentVersionName = "1.1.2",
                currentVersionCode = 12,
            ),
        )
    }

    @Test
    fun versionNameIsUsedWhenNoVersionCodeIsAvailable() {
        assertTrue(
            VersionCompare.isNewerRelease(
                release("1.2.1", versionCode = 0),
                currentVersionName = "1.2.0",
                currentVersionCode = 13,
            ),
        )
        assertFalse(
            VersionCompare.isNewerRelease(
                release("1.2.0", versionCode = 0),
                currentVersionName = "1.2.0-debug",
                currentVersionCode = 13,
            ),
        )
        assertFalse(
            VersionCompare.isNewerRelease(
                release("1.1.2", versionCode = 0),
                currentVersionName = "1.2.0",
                currentVersionCode = 13,
            ),
        )
    }

    @Test
    fun userAgentNormalizesVersionName() {
        assertEquals("EH-Acg/1.2.0", GitHubUpdateClient.buildUserAgent("1.2.0"))
        assertEquals("EH-Acg/1.2.0", GitHubUpdateClient.buildUserAgent("v1.2.0-debug"))
        assertEquals("EH-Acg/0", GitHubUpdateClient.buildUserAgent(""))
    }

    @Test
    fun defaultConfigTargetsConfirmedPublicRepo() {
        val config = UpdateConfig()
        assertEquals("AngelinaSLiliya", config.owner)
        assertEquals("eh-acg", config.repo)
        assertTrue(config.enabled)
        assertTrue(config.isConfigured)
        assertEquals(
            "https://api.github.com/repos/AngelinaSLiliya/eh-acg/releases/latest",
            config.releasesLatestUrl,
        )
        assertFalse(UpdateConfig(owner = "YOUR_OWNER", repo = "eh-acg").isConfigured)
        assertFalse(UpdateConfig(owner = "AngelinaSLiliya", repo = "").isConfigured)
        assertFalse(UpdateConfig(owner = "AngelinaSLiliya", repo = "eh-acg", enabled = false).enabled)
    }
}
