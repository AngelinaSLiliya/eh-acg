package com.ehgallery.app.ui.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ehgallery.app.data.dedupe.DedupeGalleryMeta
import com.ehgallery.app.data.dedupe.DedupeGroupInfo
import com.ehgallery.app.data.dedupe.DedupeStoreSnapshot

/**
 * "Other versions" panel for a deduplicated work group (1.2.0).
 *
 * Shows every known version of the work (even those not currently in the
 * list), lets the user open any version, and exposes the manual controls
 * required by the conservative dedupe spec: split one version out of the
 * group, merge the group into another known group, block/unblock the whole
 * group, and restore automatic grouping.
 */
@Composable
fun DedupeGroupDialog(
    group: DedupeGroupInfo,
    snapshot: DedupeStoreSnapshot,
    onOpenVersion: (gid: Long, token: String) -> Unit,
    onSplit: (gid: Long) -> Unit,
    onMerge: (gidA: Long, gidB: Long) -> Unit,
    onBlock: (groupId: String, blocked: Boolean) -> Unit,
    onRestoreAuto: (gid: Long) -> Unit,
    onDismiss: () -> Unit,
) {
    var merging by remember { mutableStateOf(false) }
    val blocked = group.id in snapshot.blockedGroupIds
    val members = group.memberGids
    val otherGroups = snapshot.groups.values
        .map { it.toInfo() }
        .filter { it.id != group.id && it.memberGids.none { gid -> gid in members } }
        .sortedBy { it.memberGids.firstOrNull() ?: 0L }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (merging) "合并到其他作品" else "其他版本（${members.size}）",
                style = MaterialTheme.typography.titleMedium,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (merging) {
                    if (otherGroups.isEmpty()) {
                        Text(
                            text = "当前列表里没有其他已发现的作品组可合并。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    otherGroups.forEach { other ->
                        val otherMeta = snapshot.metaFor(other.memberGids.firstOrNull() ?: 0L)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = otherMeta?.title?.takeIf { it.isNotBlank() }
                                        ?: "GID ${other.memberGids.firstOrNull() ?: 0L}",
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "含 ${other.memberGids.size} 个版本 · GID ${other.memberGids.firstOrNull() ?: 0L}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            TextButton(onClick = {
                                val a = members.firstOrNull() ?: return@TextButton
                                val b = other.memberGids.firstOrNull() ?: return@TextButton
                                merging = false
                                onMerge(a, b)
                            }) {
                                Text("合并")
                            }
                        }
                    }
                } else {
                    members.forEach { gid ->
                        val meta: DedupeGalleryMeta? = snapshot.metaFor(gid)
                        val isRepresentative = gid == group.representativeGid
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = meta?.title?.takeIf { it.isNotBlank() } ?: "GID $gid",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = if (isRepresentative) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val info = buildString {
                                    append("GID ").append(gid)
                                    if (meta != null) {
                                        if (meta.pages > 0) append(" · ").append(meta.pages).append(" 页")
                                        val language = meta.language
                                        if (!language.isNullOrBlank()) append(" · ").append(language)
                                        if (meta.rating > 0) append(" · ").append(meta.rating)
                                    }
                                    if (isRepresentative) append(" · 当前代表")
                                }
                                Text(
                                    text = info,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                TextButton(onClick = {
                                    val token = meta?.token.orEmpty()
                                    onOpenVersion(gid, token)
                                }) {
                                    Text("打开")
                                }
                                if (members.size > 1) {
                                    TextButton(onClick = { onSplit(gid) }) {
                                        Text("拆分")
                                    }
                                }
                            }
                        }
                    }
                    Text(
                        text = if (group.manual) {
                            "此组由手动调整；自动判定不会覆盖。"
                        } else {
                            "同组由版本链/标题/作者/分类/页数/封面哈希综合判定；可手动拆分或整组屏蔽。"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            if (merging) {
                TextButton(onClick = { merging = false }) { Text("返回") }
            } else {
                TextButton(onClick = {
                    members.firstOrNull()?.let(onRestoreAuto)
                }) { Text("恢复自动分组") }
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (!merging) {
                    TextButton(onClick = { merging = true }) { Text("合并到…") }
                    TextButton(onClick = { onBlock(group.id, !blocked) }) {
                        Text(if (blocked) "取消屏蔽" else "屏蔽整组")
                    }
                }
                TextButton(onClick = onDismiss) { Text("关闭") }
            }
        },
    )
}
