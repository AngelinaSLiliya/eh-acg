package com.ehgallery.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Update
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.ehgallery.app.BuildConfig

private data class WhatsNewItem(
    val icon: ImageVector,
    val title: String,
    val detail: String,
)

private val whatsNewItems = listOf(
    WhatsNewItem(
        icon = Icons.Outlined.FilterList,
        title = "合并重复修复",
        detail = "标题解析不再把括号附加信息（如 (Blue Archive)）拼进主标题：同一附加信息在首段或“|”副标题中都统一比较，修复 LOVE RECETTE、Houkago Kyouhansha 等作品中/英/韩/日版本漏合并；附加信息不同仍不会合并。",
    ),
    WhatsNewItem(
        icon = Icons.Outlined.Update,
        title = "旧分组自动重算",
        detail = "升级到 1.2.1 后，旧规则算出的自动分组会在后台清除并重新计算（保留人工拆分/合并/屏蔽与设置），无需手动清缓存。",
    ),
    WhatsNewItem(
        icon = Icons.Outlined.Search,
        title = "移除搜索本地排序",
        detail = "搜索结果不再提供本地排序入口：始终按站点顺序显示，加载新页直接追加，不再出现“新页内容被重新排到上方”。",
    ),
    WhatsNewItem(
        icon = Icons.Outlined.AutoAwesome,
        title = "新开屏图标",
        detail = "开屏改用新的插画图标（约 2 秒，显示版本号），启动网络检查与弹窗队列保持不变。",
    ),
    WhatsNewItem(
        icon = Icons.Outlined.Person,
        title = "上传者主页",
        detail = "详情页点击“上传者 · 名字”即可进入上传者主页，只显示该上传者发布的作品；可在其范围内继续关键词、标签、语言、分类等筛选。",
    ),
    WhatsNewItem(
        icon = Icons.Outlined.Settings,
        title = "去重与更新设置",
        detail = "设置 → 推荐 可调整合并重复总开关、推荐中过滤已读作品组、取消全部屏蔽与提前恢复站点请求；设置 → 关于与更新 可检查更新、下载并在系统安装器中安装。",
    ),
)

/** Human-readable version without the debug suffix ("1.1-debug" -> "1.1"). */
private val displayVersion: String
    get() = BuildConfig.VERSION_NAME.substringBefore("-debug")

/**
 * "What's new" dialog shown once on the first launch after installing a new
 * version (see AppPreferences.lastSeenAnnouncementVersion). Dismissing it
 * (button, back or outside tap) records the current version so it never shows
 * again until the next update.
 */
@Composable
fun WhatsNewDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(24.dp),
        title = {
            Column {
                Text(
                    text = "更新公告",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "v$displayVersion · 新功能与优化",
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
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                whatsNewItems.forEach { item ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                        ) {
                            Icon(
                                imageVector = item.icon,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(7.dp).size(19.dp),
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = item.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = item.detail,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                Text(
                    text = "本公告仅在每个版本更新后的首次启动显示一次。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                )
            }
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
