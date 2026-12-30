package com.ehgallery.app.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ehgallery.app.BuildConfig
import com.ehgallery.app.data.feedback.FeedbackInfo
import com.ehgallery.app.data.net.diagnostic.NetworkDiagnostic

/**
 * 1.2.2 feedback page: GitHub Issues only, with exactly two issue forms
 * (Bug / feature request). No email, no backend, no automatic upload. The
 * optional diagnostic summary is generated locally and copied on demand.
 */
@Composable
internal fun FeedbackSection(diagnostics: NetworkDiagnostic?) {
    val context = LocalContext.current
    val summary = remember(diagnostics) {
        val deviceLabel = listOf(Build.MANUFACTURER, Build.MODEL)
            .filter { !it.isNullOrBlank() }
            .joinToString(" ")
            .trim()
        FeedbackInfo.diagnosticSummary(
            appVersion = BuildConfig.VERSION_NAME,
            versionCode = BuildConfig.VERSION_CODE,
            buildType = if (BuildConfig.DEBUG) "debug" else "release",
            androidLabel = "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})",
            deviceLabel = deviceLabel,
            diagnostic = diagnostics,
        )
    }
    val openUrl: (String) -> Unit = { url ->
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }.onFailure {
            Toast.makeText(
                context,
                "无法打开浏览器，请手动访问 GitHub：$url",
                Toast.LENGTH_LONG,
            ).show()
        }
    }
    val copySummary: () -> Unit = {
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        val ok = clipboard != null && runCatching {
            clipboard.setPrimaryClip(ClipData.newPlainText("EH Acg 诊断信息", summary))
        }.isSuccess
        Toast.makeText(
            context,
            if (ok) "诊断信息已复制，可粘贴到 Issue 中" else "复制失败，请手动选择文本复制",
            Toast.LENGTH_SHORT,
        ).show()
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        SettingsSection(title = "通过 GitHub Issues 反馈", icon = Icons.Outlined.Public) {
            Text(
                text = "这里只提供 Bug 反馈与功能建议两个入口，统一在 GitHub Issues 提交（需要 GitHub 账号）。应用不会自动上传任何内容，是否附带诊断信息由你决定。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            FeedbackIssueCard(
                icon = Icons.Outlined.BugReport,
                title = "报告 Bug",
                detail = "闪退、显示异常、功能不符合预期等；请按模板填写复现步骤与期望结果。",
                onClick = { openUrl(FeedbackInfo.issueUrl(FeedbackInfo.TEMPLATE_BUG)) },
            )
            Spacer(Modifier.height(10.dp))
            FeedbackIssueCard(
                icon = Icons.Outlined.Lightbulb,
                title = "功能建议",
                detail = "新的功能或体验改进；请说明使用场景与期望效果。",
                onClick = { openUrl(FeedbackInfo.issueUrl(FeedbackInfo.TEMPLATE_FEATURE)) },
            )
            Spacer(Modifier.height(8.dp))
            TextButton(
                onClick = { openUrl(FeedbackInfo.issuesUrl()) },
                contentPadding = PaddingValues(horizontal = 2.dp, vertical = 4.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.OpenInNew,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text("查看已有反馈（GitHub Issues）")
            }
        }
        Spacer(Modifier.height(20.dp))
        SettingsSection(title = "诊断信息（可选）", icon = Icons.Outlined.ContentCopy) {
            Text(
                text = "以下内容只在本机生成，不会自动发送。复制后可粘贴到 Issue 的「诊断信息」栏；仅含版本、设备/系统与最近一次连接诊断的状态摘要，不含 Cookie、账号、浏览历史或图库内容。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                SelectionContainer {
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(12.dp).fillMaxWidth(),
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            OutlinedButton(
                onClick = copySummary,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.ContentCopy,
                    contentDescription = null,
                    modifier = Modifier.size(17.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text("复制诊断信息")
            }
            Spacer(Modifier.height(8.dp))
            HintRow(
                icon = Icons.Outlined.Security,
                text = "请勿在 Issue 中附带账号密码、Cookie、登录态或带 token 的图库链接；截图与日志请先自行打码。",
            )
        }
    }
}

/** One large tappable card: bug report or feature request. */
@Composable
private fun FeedbackIssueCard(
    icon: ImageVector,
    title: String,
    detail: String,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(40.dp),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(21.dp),
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(8.dp))
            Icon(
                imageVector = Icons.Outlined.OpenInNew,
                contentDescription = "在浏览器中打开 GitHub Issue 模板",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
