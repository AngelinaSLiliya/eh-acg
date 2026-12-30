package com.ehgallery.app.data.feedback

import com.ehgallery.app.data.model.DiagnosticIssue
import com.ehgallery.app.data.net.diagnostic.NetworkDiagnostic
import com.ehgallery.app.data.net.diagnostic.NetworkTarget
import com.ehgallery.app.data.net.diagnostic.TargetResult
import com.ehgallery.app.data.net.diagnostic.TargetStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.2.2 feedback channel: GitHub Issue URLs and privacy-safe diagnostic summary. */
class FeedbackInfoTest {
    @Test
    fun issueUrlsPointAtThePublicRepositoryIssueForms() {
        assertEquals(
            "https://github.com/AngelinaSLiliya/eh-acg/issues/new?template=bug_report.yml",
            FeedbackInfo.issueUrl(FeedbackInfo.TEMPLATE_BUG),
        )
        assertEquals(
            "https://github.com/AngelinaSLiliya/eh-acg/issues/new?template=feature_request.yml",
            FeedbackInfo.issueUrl(FeedbackInfo.TEMPLATE_FEATURE),
        )
        assertEquals(
            "https://github.com/AngelinaSLiliya/eh-acg/issues",
            FeedbackInfo.issuesUrl(),
        )
    }

    @Test
    fun summaryWithoutDiagnosticStillIncludesBuildAndDeviceInfo() {
        val summary = FeedbackInfo.diagnosticSummary(
            appVersion = "1.2.2",
            versionCode = 15,
            buildType = "release",
            androidLabel = "Android 15 (SDK 35)",
            deviceLabel = "Xiaomi 23127PN0CC",
            diagnostic = null,
        )
        assertTrue(summary.contains("版本: 1.2.2 (15, release)"))
        assertTrue(summary.contains("设备: Xiaomi 23127PN0CC"))
        assertTrue(summary.contains("系统: Android 15 (SDK 35)"))
        assertTrue(summary.contains("最近一次连接诊断: 尚未运行"))
    }

    @Test
    fun summaryIncludesStatusesButExcludesDetailsHostsCookiesAndAccounts() {
        val diagnostic = NetworkDiagnostic(
            checkedAt = 1700000000000L,
            targets = listOf(
                TargetResult(
                    target = NetworkTarget.SITE,
                    status = TargetStatus.OK,
                    detail = "HTTP 200 from secret-cookie=abc123",
                    durationMs = 850L,
                ),
                TargetResult(
                    target = NetworkTarget.FORUMS,
                    status = TargetStatus.WARN,
                    detail = "Cloudflare challenge at https://forums.e-hentai.org/secret-token",
                    issue = DiagnosticIssue.CLOUDFLARE,
                    retried = true,
                    durationMs = 2100L,
                ),
                TargetResult(
                    target = NetworkTarget.EHGT,
                    status = TargetStatus.SKIPPED,
                    detail = "skipped",
                ),
            ),
        )
        val summary = FeedbackInfo.diagnosticSummary(
            appVersion = "1.2.2-debug",
            versionCode = 15,
            buildType = "debug",
            androidLabel = "Android 14 (SDK 34)",
            deviceLabel = "Pixel 7",
            diagnostic = diagnostic,
        )
        assertTrue(summary.contains("- e-hentai.org: OK (850ms)"))
        assertTrue(summary.contains("- forums.e-hentai.org: WARN (2100ms, 已重试, CLOUDFLARE)"))
        assertTrue(summary.contains("- ehgt.org: SKIPPED"))
        // Free-form details and host names must never leak into the summary.
        assertFalse(summary.contains("secret-cookie"))
        assertFalse(summary.contains("secret-token"))
        assertFalse(summary.contains("forums.e-hentai.org/secret"))
        assertFalse(summary.contains("host"))
        // No account/cookie/history concepts.
        assertFalse(summary.contains("Cookie", ignoreCase = true))
        assertFalse(summary.contains("账号"))
        assertFalse(summary.contains("历史"))
    }

    @Test
    fun timedOutDiagnosticIsMarked() {
        val diagnostic = NetworkDiagnostic(
            checkedAt = 1L,
            timedOut = true,
            targets = listOf(
                TargetResult(
                    target = NetworkTarget.SITE,
                    status = TargetStatus.FAIL,
                    detail = "timeout",
                    issue = DiagnosticIssue.TIMEOUT,
                ),
            ),
        )
        val summary = FeedbackInfo.diagnosticSummary(
            appVersion = "1.2.2",
            versionCode = 15,
            buildType = "release",
            androidLabel = "Android 15 (SDK 35)",
            deviceLabel = "Xiaomi",
            diagnostic = diagnostic,
        )
        assertTrue(summary.contains("最近一次连接诊断: （整体超时）"))
        assertTrue(summary.contains("- e-hentai.org: FAIL (TIMEOUT)"))
    }
}
