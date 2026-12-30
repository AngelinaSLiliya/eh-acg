package com.ehgallery.app.ui.startup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ehgallery.app.BuildConfig
import com.ehgallery.app.data.net.diagnostic.NetworkDiagnostic
import com.ehgallery.app.data.net.diagnostic.TargetStatus
import com.ehgallery.app.data.update.UpdateRelease
import com.ehgallery.app.data.update.UpdateState
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * Startup dialog shown when the automatic guest network check found a real
 * problem (see [NetworkDiagnostic.hasStartupProblem]). It lists every row of
 * [NetworkDiagnostic.startupProblems] with its label, detail and user impact.
 *
 * The dialog closes itself after [NETWORK_DIALOG_AUTO_DISMISS_MS]; pressing any
 * button, back or tapping outside cancels that timer because the composable
 * leaves the composition and its [LaunchedEffect] is cancelled.
 */
@Composable
fun NetworkProblemDialog(
    diagnostic: NetworkDiagnostic,
    onViewDetails: () -> Unit,
    onDismiss: () -> Unit,
) {
    val problems = remember(diagnostic) { diagnostic.startupProblems() }
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    LaunchedEffect(Unit) {
        delay(NETWORK_DIALOG_AUTO_DISMISS_MS)
        currentOnDismiss()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(24.dp),
        title = {
            Column {
                Text(
                    text = "网络连接异常",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "启动时的网络检查发现问题，可能影响部分功能",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                problems.forEach { row ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = row.target.label,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = targetStatusLabel(row.status),
                                style = MaterialTheme.typography.labelMedium,
                                color = if (row.status == TargetStatus.FAIL) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.tertiary
                                },
                            )
                        }
                        Text(
                            text = row.detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = "影响：${networkTargetImpact(row.target)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
                Text(
                    text = "10 秒后自动关闭；可在“设置 → 网络与连接诊断”查看完整结果。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onViewDetails,
                shape = RoundedCornerShape(14.dp),
            ) {
                Text("查看诊断详情")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭")
            }
        },
    )
}

/**
 * "发现新版本" prompt for [UpdateState.Available]. Shows the short update
 * summary (release notes truncated to [UPDATE_NOTES_MAX_CHARS] characters),
 * the APK size when known and the verification/install hint. The long
 * "更新来源" explanation is only kept as a one-line source in 设置 → 关于与其他 → 检查更新.
 */
@Composable
fun UpdateAvailableDialog(
    release: UpdateRelease,
    onDownload: () -> Unit,
    onLater: () -> Unit,
    onIgnore: () -> Unit,
) {
    val version = remember(release) { releaseDisplayVersion(release.versionName) }
    val notes = remember(release) { truncateNotes(release.notes) }
    val sizeText = remember(release) {
        if (release.size > 0L) formatByteSize(release.size) else ""
    }
    val currentVersion = remember { BuildConfig.VERSION_NAME.substringBefore("-debug") }
    AlertDialog(
        onDismissRequest = onLater,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(24.dp),
        title = {
            Column {
                Text(
                    text = "发现新版本 v$version",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "当前版本 v$currentVersion · 更新内容",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = notes.ifEmpty { "本次更新包含问题修复与体验优化。" },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (sizeText.isNotEmpty()) {
                    Text(
                        text = "安装包大小：$sizeText",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = "下载后将校验 SHA-256 与签名，再由系统安装器确认安装。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onDownload,
                shape = RoundedCornerShape(14.dp),
            ) {
                Text("下载并更新")
            }
        },
        dismissButton = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onLater) {
                    Text("稍后")
                }
                TextButton(onClick = onIgnore) {
                    Text("忽略此版本")
                }
            }
        },
    )
}

/**
 * Download progress for [UpdateState.Downloading]: percentage, downloaded /
 * total bytes and a "取消" button. Back / outside taps are ignored so the
 * download is only cancelled on purpose.
 */
@Composable
fun UpdateDownloadingDialog(
    state: UpdateState.Downloading,
    onCancel: () -> Unit,
) {
    val version = remember(state.release) { releaseDisplayVersion(state.release.versionName) }
    val progress = state.progress
    val totalBytes = if (state.totalBytes > 0L) state.totalBytes else state.release.size
    val percentText = progress?.let { "${(it * 100f).roundToInt()}%" }
    val bytesText = buildString {
        append("已下载 ${formatByteSize(state.bytesRead)}")
        if (totalBytes > 0L) append(" / ${formatByteSize(totalBytes)}")
    }
    AlertDialog(
        onDismissRequest = {},
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text(
                text = "正在下载更新 v$version",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (progress != null) {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    )
                }
                Text(
                    text = listOfNotNull(percentText, bytesText).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "下载完成后会校验安装包，再交给系统安装器；可随时取消。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onCancel) {
                Text("取消")
            }
        },
    )
}

/**
 * "下载完成" prompt for [UpdateState.ReadyToInstall]. "安装" hands the verified
 * package to the system installer; "稍后" hides the prompt but keeps the
 * downloaded package available for the settings page.
 */
@Composable
fun UpdateReadyDialog(
    release: UpdateRelease,
    onInstall: () -> Unit,
    onLater: () -> Unit,
) {
    val version = remember(release) { releaseDisplayVersion(release.versionName) }
    AlertDialog(
        onDismissRequest = onLater,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text(
                text = "下载完成",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "v$version 安装包已下载并通过校验，可以安装。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "点击“安装”后将打开系统安装器，请按系统提示确认；应用无法静默安装。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onInstall,
                shape = RoundedCornerShape(14.dp),
            ) {
                Text("安装")
            }
        },
        dismissButton = {
            TextButton(onClick = onLater) {
                Text("稍后")
            }
        },
    )
}

/**
 * Prompt for [UpdateState.NeedsInstallPermission]: the manager already opened
 * the system "install unknown apps" screen. Returning to the app triggers
 * [com.ehgallery.app.data.update.UpdateManager.onResumeAfterInstallPermission];
 * "去授权" re-opens the system screen if the user closed it by accident.
 */
@Composable
fun UpdateInstallPermissionDialog(
    release: UpdateRelease,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    val version = remember(release) { releaseDisplayVersion(release.versionName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text(
                text = "需要安装权限",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "v$version 安装包已下载并通过校验，但系统尚未允许 EH Acg 安装应用。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "已打开系统“安装未知应用”设置：请允许 EH Acg 安装应用后返回，应用会自动继续安装；若未授权，可点“去授权”重新打开设置。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onOpenSettings,
                shape = RoundedCornerShape(14.dp),
            ) {
                Text("去授权")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭")
            }
        },
    )
}

/**
 * Prompt for [UpdateState.Installing]: the system package installer is on top.
 * The state returns to [UpdateState.ReadyToInstall] when the app resumes and
 * the install was cancelled, so the user can try again.
 */
@Composable
fun UpdateInstallingDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text(
                text = "等待系统安装",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        },
        text = {
            Text(
                text = "系统安装器已打开，请按系统提示确认安装。若取消安装并返回应用，可再次尝试。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                shape = RoundedCornerShape(14.dp),
            ) {
                Text("知道了")
            }
        },
    )
}
