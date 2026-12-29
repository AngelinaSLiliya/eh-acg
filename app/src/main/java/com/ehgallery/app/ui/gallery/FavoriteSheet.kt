package com.ehgallery.app.ui.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ehgallery.app.data.model.FavoriteCategory
import com.ehgallery.app.ui.components.LoadingState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FavoriteSheet(
    sheet: FavoriteSheetUiState,
    galleryTitle: String,
    onDismiss: () -> Unit,
    onSelectCategory: (Int) -> Unit,
    onNoteChange: (String) -> Unit,
    onSave: () -> Unit,
    onRemove: () -> Unit,
) {
    if (!sheet.visible) return
    val busy = rememberUpdatedState(sheet.busy)
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { !busy.value },
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = if (sheet.currentlyFavorited) "管理收藏" else "收藏到…",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = galleryTitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = onDismiss, enabled = !sheet.busy) {
                    Icon(Icons.Outlined.Close, contentDescription = "关闭收藏面板")
                }
            }
            Spacer(Modifier.height(4.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            if (sheet.loading) {
                LoadingState(label = "正在读取收藏夹…", modifier = Modifier.padding(vertical = 22.dp))
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(top = 12.dp),
                ) {
                    val selectedCategoryName = sheet.selectedCategory?.let { index ->
                        sheet.categories.firstOrNull { it.index == index }?.name ?: "收藏夹 ${index + 1}"
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "选择收藏夹",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = if (selectedCategoryName != null) {
                                "已选：$selectedCategoryName"
                            } else {
                                "请点选一项"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = if (selectedCategoryName != null) {
                                MaterialTheme.colorScheme.secondary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            fontWeight = if (selectedCategoryName != null) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.End,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    // 6dp 行间距放在外层 Column 里，不属于任何一行的点击区域，避免误触相邻收藏夹。
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        sheet.categories.forEach { category ->
                            FavoriteCategoryRow(
                                category = category,
                                selected = sheet.selectedCategory == category.index,
                                enabled = !sheet.busy,
                                onClick = { onSelectCategory(category.index) },
                            )
                        }
                    }
                    if (sheet.categories.isEmpty()) {
                        Text(
                            text = "没有读取到收藏夹，请稍后重试。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = "备注（可选）",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = sheet.note,
                        onValueChange = onNoteChange,
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = {
                            Text(
                                text = "例如：画风、出处、想读的理由…",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        },
                        minLines = 2,
                        maxLines = 4,
                        enabled = !sheet.busy,
                        isError = sheet.noteTooLong,
                        shape = RoundedCornerShape(14.dp),
                        supportingText = {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "站点备注上限 200 字节（UTF-8）",
                                    style = MaterialTheme.typography.labelSmall,
                                )
                                Text(
                                    text = "${sheet.noteBytes} / $FAVORITE_NOTE_MAX_BYTES",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (sheet.noteTooLong) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                        },
                    )
                    if (sheet.editorMissing && sheet.currentlyFavorited) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.75f),
                            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        ) {
                            Text(
                                text = "未能完整读取原收藏信息。保存会覆盖原备注；备注留空将清空原备注。",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            )
                        }
                    }
                    if (sheet.error != null) {
                        Text(
                            text = sheet.error,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                    if (sheet.selectedCategory == null) {
                        Text(
                            text = "请选择一个收藏夹后再保存。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (sheet.currentlyFavorited) {
                        OutlinedButton(
                            onClick = onRemove,
                            enabled = !sheet.busy && !sheet.loading,
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.error,
                            ),
                        ) {
                            if (sheet.removing) {
                                SmallButtonSpinner()
                                Spacer(Modifier.width(6.dp))
                                Text("移除中…")
                            } else {
                                Text("移除收藏")
                            }
                        }
                    }
                    Button(
                        onClick = onSave,
                        enabled = !sheet.busy && !sheet.loading &&
                            sheet.selectedCategory != null && !sheet.noteTooLong,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        if (sheet.saving) {
                            SmallButtonSpinner(color = MaterialTheme.colorScheme.onPrimary)
                            Spacer(Modifier.width(6.dp))
                            Text("保存中…")
                        } else {
                            Text(if (sheet.currentlyFavorited) "保存修改" else "保存收藏")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FavoriteCategoryRow(
    category: FavoriteCategory,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    // 保存/移除进行中整行禁用，只降低内容对比度，底色和描边保持稳定，仍然可读。
    val contentAlpha = if (enabled) 1f else 0.62f
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    val borderColor = if (selected) {
        MaterialTheme.colorScheme.secondary
    } else {
        MaterialTheme.colorScheme.outlineVariant
    }
    val borderWidth = if (selected) 1.5.dp else 1.dp
    val textColor = if (selected) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val countColor = if (selected) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(shape)
            .background(containerColor)
            .border(borderWidth, borderColor, shape)
            .selectable(
                selected = selected,
                enabled = enabled,
                role = Role.RadioButton,
                onClick = onClick,
            ),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(
                selected = selected,
                onClick = null,
                enabled = enabled,
                colors = RadioButtonDefaults.colors(
                    selectedColor = MaterialTheme.colorScheme.secondary,
                    unselectedColor = MaterialTheme.colorScheme.outline,
                    disabledSelectedColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f),
                    disabledUnselectedColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                ),
            )
            Box(
                modifier = Modifier
                    .size(11.dp)
                    .clip(CircleShape)
                    .background(favoriteSlotColor(category.index).copy(alpha = contentAlpha))
                    .border(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f * contentAlpha),
                        shape = CircleShape,
                    ),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = category.name,
                style = MaterialTheme.typography.bodyLarge,
                color = textColor.copy(alpha = contentAlpha),
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (category.count > 0) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = category.count.toString(),
                    style = MaterialTheme.typography.labelMedium,
                    color = countColor.copy(alpha = contentAlpha),
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(
                            if (selected) {
                                MaterialTheme.colorScheme.secondary.copy(alpha = 0.16f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                        )
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
            // 所有行都预留末尾勾选位，选中时不会挤压收藏夹名称的可用宽度。
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier.size(22.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Icon(
                        imageVector = Icons.Outlined.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary.copy(alpha = contentAlpha),
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun SmallButtonSpinner(color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    CircularProgressIndicator(
        color = color,
        strokeWidth = 2.dp,
        modifier = Modifier.size(15.dp),
    )
}
