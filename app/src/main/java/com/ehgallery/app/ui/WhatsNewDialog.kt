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
        title = "合并重复重做",
        detail = "搜索与推荐流统一采用更严格的合并：版本链、主标题与附加信息、作者/社团、分类、页数与已加载缩略图的封面哈希全部参与判定；宁严勿松，不会为了多折叠而误合并。支持查看“其他版本”、手动拆分/合并/整组屏蔽与总开关；屏内已出现的重复只加版本角标，下次刷新再合并，页尾显示“已折叠 N 项”和“加载下一页”。",
    ),
    WhatsNewItem(
        icon = Icons.Outlined.AutoAwesome,
        title = "个性化推荐重做",
        detail = "推荐以标签为核心，结合站点评分、分类与浏览/收藏/阅读反馈，使用标签共现与本地语料排序；每条推荐显示主要命中标签，点“不感兴趣”立即隐藏整组并重排，可撤销。支持设置本地标签偏好，或登录后手动只读导入 My Tags。首页不再显示标签筛选；设置保留四个推荐开关，移除样本数量与抽选方式。",
    ),
    WhatsNewItem(
        icon = Icons.Outlined.FavoriteBorder,
        title = "收藏 Tab 修复",
        detail = "从“收藏 → 画廊 → 标签”再点底部“收藏”Tab，会直接回到收藏列表根页，不再停留在旧的标签页。",
    ),
    WhatsNewItem(
        icon = Icons.Outlined.AccountCircle,
        title = "登录后收藏同步",
        detail = "登录成功后会立即刷新收藏，不再需要重启应用；退出登录、切换账号与登录态变化同样会正确更新。",
    ),
    WhatsNewItem(
        icon = Icons.Outlined.Update,
        title = "开屏与启动网络检查",
        detail = "新增约 2 秒开屏（图标与版本号）。启动时自动做网络检查：正常不打扰；异常弹出“网络连接异常”，10 秒自动关闭或手动关闭，点“查看诊断详情”直接打开网络诊断并显示本次结果，不重复检查。",
    ),
    WhatsNewItem(
        icon = Icons.Outlined.History,
        title = "返回位置与手动刷新",
        detail = "新搜索、切换筛选/排序、登录状态切换回到顶部；从画廊返回搜索/推荐/收藏页保持原位置，收藏页静默刷新；手动刷新回到顶部。",
    ),
    WhatsNewItem(
        icon = Icons.Outlined.Settings,
        title = "网络诊断重做",
        detail = "固定检查 e-hentai.org、forums.e-hentai.org、ehgt.org 与真实 *.hath.network 节点，全部使用严格零 Cookie 的游客身份，避免使用账号反复探测；四项结果、原因与解决建议在 设置 → 网络与连接诊断 中查看。",
    ),
    WhatsNewItem(
        icon = Icons.Outlined.Download,
        title = "GitHub 发布与更新",
        detail = "项目发布到 GitHub（AngelinaSLiliya/eh-acg）。启动时自动检查更新，设置 → 关于与更新 可手动检查、下载并安装；自动下载默认关闭，下载后校验 SHA-256、包名与签名，再由系统安装器确认安装（不能静默安装）。1.1.2 需手动安装一次 1.2.0。",
    ),
    WhatsNewItem(
        icon = Icons.Outlined.FavoriteBorder,
        title = "下载本地与从头观看",
        detail = "下载相关标题与按钮统一为“下载本地/本地下载”，删除下载介绍与解释性尾句，保留进度、大小与错误；“从头观看”始终显示，保留“阅读/继续阅读”为主按钮与“离线阅读”说法。",
    ),
    WhatsNewItem(
        icon = Icons.Outlined.History,
        title = "底部栏“历史与下载”",
        detail = "底部导航栏的“历史”改名为“历史与下载”，与页面内的阅读记录/下载两段保持一致。",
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
