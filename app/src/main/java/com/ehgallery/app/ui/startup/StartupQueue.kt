package com.ehgallery.app.ui.startup

import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import com.ehgallery.app.data.model.DiagnosticIssue
import com.ehgallery.app.data.net.diagnostic.NetworkDiagnostic
import com.ehgallery.app.data.net.diagnostic.NetworkTarget
import com.ehgallery.app.data.net.diagnostic.TargetResult
import com.ehgallery.app.data.net.diagnostic.TargetStatus
import com.ehgallery.app.data.update.UpdateState
import java.util.Locale

/** How long the launch splash stays on screen before it fades out. */
const val SPLASH_DURATION_MS: Long = 2_000L

/** Fade-out duration of the splash overlay once [SPLASH_DURATION_MS] elapsed. */
const val SPLASH_FADE_OUT_MS: Int = 200

/** The "network problem" dialog closes itself after this long. */
const val NETWORK_DIALOG_AUTO_DISMISS_MS: Long = 10_000L

/** Maximum number of characters of release notes shown in the update prompt. */
const val UPDATE_NOTES_MAX_CHARS: Int = 400

/**
 * Stages of the single startup dialog queue (1.2.0), in display order:
 * network problem → update → version announcement → done.
 *
 * The current stage is persisted by name (rememberSaveable) so rotating the
 * device never replays a splash or a dialog the user already dismissed.
 */
enum class StartupStage {
    NETWORK,
    UPDATE,
    ANNOUNCEMENT,
    DONE,
}

/**
 * Identifies the update dialog implied by [state], or null when [state] has no
 * dialog of its own.
 *
 * The identifier is remembered when the user dismisses a dialog whose state
 * outlives the dismissal (for example "稍后" on [UpdateState.ReadyToInstall],
 * which [com.ehgallery.app.data.update.UpdateManager.dismiss] deliberately
 * keeps so the downloaded package is not lost). Without it the same state
 * would immediately re-open the same dialog.
 */
fun updateDialogKey(state: UpdateState): String? = when (state) {
    is UpdateState.Available -> "available:${state.release.versionName}"
    is UpdateState.Downloading -> "downloading:${state.release.versionName}"
    is UpdateState.ReadyToInstall -> "ready:${state.release.versionName}:${state.apkPath}"
    is UpdateState.NeedsInstallPermission -> "permission:${state.release.versionName}:${state.apkPath}"
    is UpdateState.Installing -> "installing:${state.release.versionName}:${state.apkPath}"
    else -> null
}

/** Short user-facing impact of an unhealthy target, shown in the startup dialog. */
fun networkTargetImpact(target: NetworkTarget): String = when (target) {
    NetworkTarget.SITE -> "浏览与搜索不可用"
    NetworkTarget.FORUMS -> "网页登录不可用"
    NetworkTarget.EHGT -> "封面不可用"
    NetworkTarget.HATH -> "阅读图可能无法加载"
}

/** Chinese label for a target status in the startup dialog. */
fun targetStatusLabel(status: TargetStatus): String = when (status) {
    TargetStatus.OK -> "正常"
    TargetStatus.WARN -> "警告"
    TargetStatus.FAIL -> "失败"
    TargetStatus.SKIPPED -> "未测试"
}

/** Release version without a leading `v` / debug suffix, for display only. */
fun releaseDisplayVersion(versionName: String): String =
    versionName.trim().removePrefix("v").removePrefix("V").substringBefore("-debug")

/** Human-readable byte size ("0 B", "512 KB", "12.3 MB", "1.02 GB"). */
fun formatByteSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = 1024.0
    val mb = kb * 1024.0
    val gb = mb * 1024.0
    return when {
        bytes >= gb -> String.format(Locale.US, "%.2f GB", bytes / gb)
        bytes >= mb -> String.format(Locale.US, "%.1f MB", bytes / mb)
        bytes >= kb -> String.format(Locale.US, "%.0f KB", bytes / kb)
        else -> "$bytes B"
    }
}

/** Trims release notes to [maxChars] characters, appending an ellipsis when cut. */
fun truncateNotes(notes: String, maxChars: Int = UPDATE_NOTES_MAX_CHARS): String {
    val trimmed = notes.trim()
    if (trimmed.isEmpty() || trimmed.length <= maxChars) return trimmed
    return trimmed.take(maxChars).trimEnd() + "…"
}

/**
 * Saves the startup [NetworkDiagnostic] across rotation / process death so the
 * network check never has to run again just because the device was rotated
 * while its result was on screen (or while the result was being awaited).
 *
 * A null diagnostic is stored as an empty list. Every row is written as a flat
 * sequence of strings; unknown enum names are skipped defensively on restore.
 */
val NetworkDiagnosticSaver: Saver<NetworkDiagnostic?, Any> = listSaver(
    save = { diagnostic ->
        if (diagnostic == null) {
            emptyList()
        } else {
            buildList {
                add(diagnostic.checkedAt.toString())
                add(if (diagnostic.startup) "1" else "0")
                add(if (diagnostic.timedOut) "1" else "0")
                add(diagnostic.targets.size.toString())
                diagnostic.targets.forEach { row ->
                    add(row.target.name)
                    add(row.status.name)
                    add(row.detail)
                    add(row.issue?.name ?: "")
                    add(if (row.retried) "1" else "0")
                    add(row.durationMs.toString())
                    add(row.hostShown ?: "")
                }
            }
        }
    },
    restore = { saved ->
        if (saved.isEmpty()) return@listSaver null
        var index = 0
        fun next(): String = saved.getOrElse(index++) { "" }
        val checkedAt = next().toLongOrNull() ?: 0L
        val startup = next() == "1"
        val timedOut = next() == "1"
        val rowCount = next().toIntOrNull()?.coerceAtLeast(0) ?: 0
        val targets = buildList {
            repeat(rowCount) {
                val targetName = next()
                val statusName = next()
                val detail = next()
                val issueName = next()
                val retried = next() == "1"
                val durationMs = next().toLongOrNull() ?: 0L
                val hostShown = next()
                val target = NetworkTarget.entries.firstOrNull { it.name == targetName }
                val status = TargetStatus.entries.firstOrNull { it.name == statusName }
                if (target != null && status != null) {
                    add(
                        TargetResult(
                            target = target,
                            status = status,
                            detail = detail,
                            issue = DiagnosticIssue.entries.firstOrNull { it.name == issueName },
                            retried = retried,
                            durationMs = durationMs,
                            hostShown = hostShown.ifEmpty { null },
                        ),
                    )
                }
            }
        }
        NetworkDiagnostic(
            targets = targets,
            checkedAt = checkedAt,
            startup = startup,
            timedOut = timedOut,
        )
    },
)
