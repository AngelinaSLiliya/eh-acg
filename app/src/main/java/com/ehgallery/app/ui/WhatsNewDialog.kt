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
import androidx.compose.material.icons.outlined.Feedback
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
        icon = Icons.Outlined.Person,
        title = "详情页重做",
        detail = "小封面 + 标题（最多 3 行，可展开/收起；长按可选择文字，顶栏一键复制并带小引导）；团队、作者、上传者可分别点进主页；收藏移到顶栏下载旁；评分只显示分数；标签平铺并收紧间距；缩略图横向条可展开为网格并点击跳页；相似推荐按作品标题（含系列/标签上下文）去重；回顶部按钮。",
    ),
    WhatsNewItem(
        icon = Icons.Outlined.Update,
        title = "下载与阅读器",
        detail = "下载移到顶栏：点击后才弹确认框显示预计大小，页面不再显示大小；阅读器菜单新增缩略图浏览（自适应网格、当前页高亮、点击跳页）；首次进入弹窗选择左右翻页/上下滚动（设置 → 阅读可重选）；阅读菜单改为单选圆点与开关。",
    ),
    WhatsNewItem(
        icon = Icons.Outlined.Search,
        title = "首页返回清筛选",
        detail = "首页搜索或筛选后按系统返回键，会先清空条件回到首页，而不是直接退出；再按一次才退出。",
    ),
    WhatsNewItem(
        icon = Icons.Outlined.FavoriteBorder,
        title = "推荐更偏作品大 tag",
        detail = "适度降低作者/团体标签权重（artist ×0.8、group/circle ×0.7），提高作品/系列大 tag：parody ×1.5（如蔚蓝档案、碧蓝航线）与 character ×1.1，内容标签保持中性 ×1.0；旧推荐缓存自动失效重算。",
    ),
    WhatsNewItem(
        icon = Icons.Outlined.FilterList,
        title = "去重与缩略图修复",
        detail = "双语副标题别名不再阻断合并；标题缺失左括号的拼写问题可保守修复（如 Junjou Communication）；缩略图按站点雪碧图切片裁切显示，不再错位或空白。",
    ),
    WhatsNewItem(
        icon = Icons.Outlined.AutoAwesome,
        title = "莫奈取色",
        detail = "Android 12+ 可在 设置 → 外观 手动开启“莫奈取色（跟随壁纸）”，默认关闭；关闭时保持 EH Acg 默认暖橙配色。",
    ),
    WhatsNewItem(
        icon = Icons.Outlined.Feedback,
        title = "GitHub Issues 反馈",
        detail = "设置 → 反馈与建议：仅提供 Bug 反馈与功能建议两个 GitHub Issue 模板；可复制本机诊断摘要（版本、设备/系统、连接诊断状态，不含 Cookie/账号/历史），应用不会自动上传任何内容。",
    ),
    WhatsNewItem(
        icon = Icons.Outlined.Settings,
        title = "小米长截图兼容",
        detail = "针对 Android 12+ 的小米 / Redmi / Poco（MIUI / HyperOS）系统长截图做了兼容（仅小米设备启用），在列表、设置、详情与纵向阅读页可尝试系统“截长屏”。",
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
