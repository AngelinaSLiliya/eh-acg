package com.ehgallery.app.data.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateRoutingTest {
    private val shaA = "a".repeat(64)

    private fun release(
        versionName: String,
        versionCode: Int = 0,
        minFromVersionCode: Int = 0,
    ) = UpdateRelease(
        versionName = versionName,
        versionCode = versionCode,
        tag = "v$versionName",
        apkAsset = "EH-Acg-$versionName-release.apk",
        sha256 = shaA,
        downloadUrl = "https://example.invalid/EH-Acg-$versionName-release.apk",
        minFromVersionCode = minFromVersionCode,
    )

    @Test
    fun manifestParsesMinFromVersionCodeAndDefaultsMissingFieldToZero() {
        val gated = UpdateJsonParser.parse(
            """{"versionName":"1.3.2","versionCode":18,"minFromVersionCode":17}""",
        )
        assertNotNull(gated)
        assertEquals(17, gated!!.minFromVersionCode)
        assertEquals(18, gated.versionCode)

        val legacy = UpdateJsonParser.parse(
            """{"versionName":"1.3.1","versionCode":17}""",
        )
        assertNotNull(legacy)
        assertEquals(0, legacy!!.minFromVersionCode)

        // A manifest that is otherwise valid may carry only the gate.
        val gateOnly = UpdateJsonParser.parse("""{"versionCode":19,"minFromVersionCode":18}""")
        assertNotNull(gateOnly)
        assertEquals(18, gateOnly!!.minFromVersionCode)
    }

    @Test
    fun legacyCachedReleaseJsonWithoutGateDecodesAsUnrestricted() {
        val legacyJson = """{"versionName":"1.3.1","versionCode":17,"tag":"v1.3.1","apkAsset":"EH-Acg-1.3.1-release.apk","sha256":"$shaA","size":1234,"notes":"","htmlUrl":"","publishedAt":"","downloadUrl":"https://example.invalid/app.apk"}"""

        val cached = UpdateReleaseCodec.decode(legacyJson)

        assertNotNull(cached)
        assertEquals(0, cached!!.minFromVersionCode)
        assertTrue(UpdateRouting.isDirectlyReachable(cached, currentVersionCode = 17))
        assertTrue(UpdateRouting.isEligibleRelease(cached, "1.3.0", 16))
    }

    @Test
    fun codecRoundTripsGateAndEncodesItExplicitly() {
        val gated = release("1.3.2", versionCode = 18, minFromVersionCode = 17)

        val encoded = UpdateReleaseCodec.encode(gated)

        assertTrue(encoded.contains("\"minFromVersionCode\":17"))
        assertEquals(gated, UpdateReleaseCodec.decode(encoded))
    }

    @Test
    fun gateAllowsCurrentCodeEqualToMinimumAndBlocksCodeBelowIt() {
        val gate17 = release("1.3.2", versionCode = 18, minFromVersionCode = 17)
        assertTrue(UpdateRouting.isDirectlyReachable(gate17, currentVersionCode = 17))
        assertTrue(UpdateRouting.isEligibleRelease(gate17, "1.3.1", 17))
        assertFalse(UpdateRouting.isDirectlyReachable(gate17, currentVersionCode = 16))
        assertFalse(UpdateRouting.isEligibleRelease(gate17, "1.3.0", 16))

        val gate18 = release("1.3.3", versionCode = 19, minFromVersionCode = 18)
        assertTrue(UpdateRouting.isDirectlyReachable(gate18, currentVersionCode = 18))
        assertTrue(UpdateRouting.isEligibleRelease(gate18, "1.3.2", 18))
        assertFalse(UpdateRouting.isDirectlyReachable(gate18, currentVersionCode = 17))
        assertFalse(UpdateRouting.isEligibleRelease(gate18, "1.3.2", 17))
    }

    @Test
    fun unrestrictedGateZeroAndNegativeGateNeverBlock() {
        val unrestricted = release("1.3.2", versionCode = 18, minFromVersionCode = 0)
        assertTrue(UpdateRouting.isDirectlyReachable(unrestricted, currentVersionCode = 0))
        assertTrue(UpdateRouting.isEligibleRelease(unrestricted, "1.3.1", 17))

        val negative = release("1.3.2", versionCode = 18, minFromVersionCode = -1)
        assertTrue(UpdateRouting.isDirectlyReachable(negative, currentVersionCode = 0))
    }

    @Test
    fun latestGatedReleaseSelectsHighestEligibleIntermediate() {
        val candidates = listOf(
            release("1.3.3", versionCode = 19, minFromVersionCode = 18), // gated
            release("1.3.2", versionCode = 18, minFromVersionCode = 17), // eligible
            release("1.3.1", versionCode = 17, minFromVersionCode = 0), // not newer
            release("1.3.0", versionCode = 16, minFromVersionCode = 0), // older
        )

        val selected = UpdateRouting.selectEligibleRelease(
            candidates = candidates,
            currentVersionName = "1.3.1",
            currentVersionCode = 17,
        )

        assertNotNull(selected)
        assertEquals("1.3.2", selected!!.versionName)
        assertEquals(18, selected.versionCode)
        assertEquals(17, selected.minFromVersionCode)
    }

    @Test
    fun selectsHighestAmongSeveralLegalCandidatesRegardlessOfListOrder() {
        val candidates = listOf(
            release("1.3.2", versionCode = 18, minFromVersionCode = 17),
            release("1.3.4", versionCode = 20, minFromVersionCode = 17),
            release("1.3.3", versionCode = 19, minFromVersionCode = 17),
        )

        val selected = UpdateRouting.selectEligibleRelease(
            candidates = candidates,
            currentVersionName = "1.3.1",
            currentVersionCode = 17,
        )

        assertEquals("1.3.4", selected?.versionName)
        assertEquals(20, selected?.versionCode)
    }

    @Test
    fun noLegalCandidateReturnsNullSoLatestIsNeverSelected() {
        val candidates = listOf(
            release("1.3.3", versionCode = 19, minFromVersionCode = 18),
            release("1.3.2", versionCode = 18, minFromVersionCode = 18),
            release("1.3.1", versionCode = 17, minFromVersionCode = 0),
            release("1.2.2", versionCode = 16, minFromVersionCode = 0),
        )

        assertNull(
            UpdateRouting.selectEligibleRelease(
                candidates = candidates,
                currentVersionName = "1.3.1",
                currentVersionCode = 17,
            ),
        )
        assertNull(
            UpdateRouting.selectEligibleRelease(
                candidates = emptyList(),
                currentVersionName = "1.3.1",
                currentVersionCode = 17,
            ),
        )
    }

    @Test
    fun notNewerReleasesAreNeverSelectedEvenWhenUnrestricted() {
        val candidates = listOf(
            release("1.3.1", versionCode = 17, minFromVersionCode = 0),
            release("1.2.2", versionCode = 16, minFromVersionCode = 0),
        )
        assertNull(
            UpdateRouting.selectEligibleRelease(
                candidates = candidates,
                currentVersionName = "1.3.1",
                currentVersionCode = 17,
            ),
        )
    }

    @Test
    fun versionCodeIsPreferredOverVersionNameWhenCodeIsPresent() {
        val newerCodeOlderName = release("1.0.0", versionCode = 18)
        val olderCodeNewerName = release("9.9.9", versionCode = 17)
        assertTrue(
            UpdateRouting.compareReleaseVersions(newerCodeOlderName, olderCodeNewerName) > 0,
        )

        // A candidate with a known versionCode outranks one with no versionCode.
        val knownCode = release("1.0.0", versionCode = 18)
        val unknownCode = release("9.9.9", versionCode = 0)
        assertTrue(UpdateRouting.compareReleaseVersions(knownCode, unknownCode) > 0)
        assertTrue(UpdateRouting.compareReleaseVersions(unknownCode, knownCode) < 0)
    }

    @Test
    fun semanticVersionOrderingIsUsedWhenBothVersionCodesAreMissing() {
        val lower = release("1.3.2", versionCode = 0, minFromVersionCode = 17)
        val higher = release("1.3.10", versionCode = 0, minFromVersionCode = 17)
        val equal = release("1.3.2.0", versionCode = 0, minFromVersionCode = 17)

        assertTrue(UpdateRouting.compareReleaseVersions(higher, lower) > 0)
        assertTrue(UpdateRouting.compareReleaseVersions(lower, higher) < 0)
        assertEquals(0, UpdateRouting.compareReleaseVersions(equal, lower))

        val selected = UpdateRouting.selectEligibleRelease(
            candidates = listOf(lower, higher),
            currentVersionName = "1.3.1",
            currentVersionCode = 17,
        )
        assertEquals("1.3.10", selected?.versionName)
        assertEquals(0, selected?.versionCode)
    }

    @Test
    fun configBuildsReleaseListUrlForRouting() {
        assertEquals(
            "https://api.github.com/repos/AngelinaSLiliya/eh-acg/releases?per_page=30",
            UpdateConfig().releasesUrl,
        )
        assertEquals(
            "http://127.0.0.1:8080/repos/owner/repo/releases?per_page=30",
            UpdateConfig(owner = "owner", repo = "repo", apiBaseUrl = "http://127.0.0.1:8080/").releasesUrl,
        )
        // The existing latest URL is unchanged.
        assertEquals(
            "https://api.github.com/repos/AngelinaSLiliya/eh-acg/releases/latest",
            UpdateConfig().releasesLatestUrl,
        )
    }
}
