package com.ehgallery.app.data.feedback

import com.ehgallery.app.data.net.diagnostic.NetworkDiagnostic
import com.ehgallery.app.data.update.UPDATE_DEFAULT_OWNER
import com.ehgallery.app.data.update.UPDATE_DEFAULT_REPO

/**
 * 1.2.2 feedback channel: GitHub Issues only (Bug / feature request).
 *
 * Pure helpers so URLs and the optional diagnostic summary can be unit-tested
 * without Android. The summary is generated locally and only copied to the
 * clipboard when the user taps "复制诊断信息"; it never contains cookies,
 * account names, reading history, gallery titles/URLs or target host names.
 */
object FeedbackInfo {
    const val TEMPLATE_BUG = "bug_report.yml"
    const val TEMPLATE_FEATURE = "feature_request.yml"

    private const val GITHUB_WEB_BASE = "https://github.com"

    /** Direct "new issue" URL that opens the selected GitHub Issue Form. */
    fun issueUrl(template: String): String =
        "$GITHUB_WEB_BASE/$UPDATE_DEFAULT_OWNER/$UPDATE_DEFAULT_REPO/issues/new?template=$template"

    /** GitHub Issues list for this repository. */
    fun issuesUrl(): String =
        "$GITHUB_WEB_BASE/$UPDATE_DEFAULT_OWNER/$UPDATE_DEFAULT_REPO/issues"

    /**
     * Builds a compact, privacy-safe diagnostic summary that can be pasted into
     * an issue. Only app build info, device/system labels and per-target
     * status/duration/issue class are included. Free-form target details and
     * probed host names are deliberately omitted, as are cookies/accounts.
     */
    fun diagnosticSummary(
        appVersion: String,
        versionCode: Int,
        buildType: String,
        androidLabel: String,
        deviceLabel: String,
        diagnostic: NetworkDiagnostic?,
    ): String = buildString {
        appendLine("EH Acg 诊断信息")
        appendLine("版本: $appVersion ($versionCode, $buildType)")
        appendLine("设备: ${deviceLabel.ifBlank { "未知" }}")
        appendLine("系统: ${androidLabel.ifBlank { "未知" }}")
        if (diagnostic == null) {
            appendLine("最近一次连接诊断: 尚未运行")
        } else {
            append("最近一次连接诊断:")
            if (diagnostic.timedOut) append(" （整体超时）")
            appendLine()
            for (target in diagnostic.targets) {
                val extras = buildList {
                    if (target.durationMs > 0) add("${target.durationMs}ms")
                    if (target.retried) add("已重试")
                    target.issue?.let { add(it.name) }
                }
                append("- ${target.target.label}: ${target.status.name}")
                if (extras.isNotEmpty()) append(" (${extras.joinToString(", ")})")
                appendLine()
            }
        }
    }.trimEnd()
}
