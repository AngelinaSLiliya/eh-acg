package com.ehgallery.app.data.update

/**
 * User-presentable reason used when the latest release requires a newer
 * client than the one running and no intermediate release is eligible.
 */
const val UPDATE_NO_ELIGIBLE_MESSAGE = "当前版本暂无适合的分步升级，请稍后再试。"

/**
 * Pure "version routing" rules.
 *
 * A release may carry `minFromVersionCode` (from `update.json`). Clients whose
 * installed `versionCode` is at least that value may update to the release
 * directly; clients below it must not be offered that release. The updater
 * handles a gated latest release by selecting the highest published release
 * that is both newer than the running app and directly reachable.
 */
object UpdateRouting {
    /** True when the running client is allowed to jump directly to [release]. */
    fun isDirectlyReachable(release: UpdateRelease, currentVersionCode: Int): Boolean =
        release.minFromVersionCode <= currentVersionCode

    /**
     * True when [release] may be offered to a client running
     * [currentVersionName] / [currentVersionCode]: it must be strictly newer
     * (same rules as [VersionCompare.isNewerRelease]) and its
     * `minFromVersionCode` gate must allow the installed versionCode.
     */
    fun isEligibleRelease(
        release: UpdateRelease,
        currentVersionName: String,
        currentVersionCode: Int,
    ): Boolean =
        isDirectlyReachable(release, currentVersionCode) &&
            VersionCompare.isNewerRelease(release, currentVersionName, currentVersionCode)

    /**
     * Orders two releases by version: a positive `versionCode` is
     * authoritative; when both candidates lack one, semantic `versionName`
     * ordering decides. A candidate that carries a positive `versionCode`
     * ranks above one with an unknown (`0`) code.
     */
    fun compareReleaseVersions(a: UpdateRelease, b: UpdateRelease): Int {
        val leftCode = a.versionCode
        val rightCode = b.versionCode
        return when {
            leftCode > 0 && rightCode > 0 -> leftCode.compareTo(rightCode)
            leftCode > 0 -> 1
            rightCode > 0 -> -1
            else -> VersionCompare.compare(a.versionName, b.versionName)
        }
    }

    /**
     * Selects the highest release that is newer than the running app and
     * directly reachable, or null when no candidate qualifies. Candidates are
     * expected to have been validated (published, usable APK and checksum);
     * this function only applies the gate and version rules.
     */
    fun selectEligibleRelease(
        candidates: List<UpdateRelease>,
        currentVersionName: String,
        currentVersionCode: Int,
    ): UpdateRelease? {
        var best: UpdateRelease? = null
        for (candidate in candidates) {
            if (!isEligibleRelease(candidate, currentVersionName, currentVersionCode)) continue
            val currentBest = best
            if (currentBest == null || compareReleaseVersions(candidate, currentBest) > 0) {
                best = candidate
            }
        }
        return best
    }
}
