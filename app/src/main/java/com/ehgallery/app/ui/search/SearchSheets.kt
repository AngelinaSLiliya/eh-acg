package com.ehgallery.app.ui.search

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ehgallery.app.data.model.GalleryCategory
import com.ehgallery.app.data.model.SearchCriteria
import com.ehgallery.app.data.model.SearchHistoryEntry
import com.ehgallery.app.data.model.SearchLanguage
import com.ehgallery.app.data.net.SearchQueryBuilder
import com.ehgallery.app.ui.components.categoryAccent

private fun splitTags(text: String): List<String> =
    text.split(',', '，', ';', '；', '\n').map { it.trim() }.filter { it.isNotEmpty() }

private fun parsePageInput(raw: String): Pair<Int?, String?> {
    val text = raw.trim()
    if (text.isEmpty()) return null to null
    val value = text.toIntOrNull()
    if (value == null || value !in 0..9999) return null to "页数需为 0–9999 的整数。"
    return value to null
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SearchFilterSheet(
    keyword: String,
    initial: SearchCriteria,
    onDismiss: () -> Unit,
    onApply: (SearchCriteria) -> Unit,
    defaultChineseOnly: Boolean = false,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var title by remember(initial) { mutableStateOf(initial.title) }
    var artist by remember(initial) { mutableStateOf(initial.artist) }
    var tagsText by remember(initial) { mutableStateOf(initial.tags.joinToString(", ")) }
    var language by remember(initial) { mutableStateOf(initial.language) }
    var categories by remember(initial) { mutableStateOf(initial.categories) }
    var minRating by remember(initial) { mutableStateOf(initial.minRating) }
    var pagesFromText by remember(initial) { mutableStateOf(initial.pagesFrom?.toString().orEmpty()) }
    var pagesToText by remember(initial) { mutableStateOf(initial.pagesTo?.toString().orEmpty()) }

    val (pagesFrom, pagesFromError) = parsePageInput(pagesFromText)
    val (pagesTo, pagesToError) = parsePageInput(pagesToText)
    val draft = SearchCriteria(
        keyword = keyword.trim(),
        title = title.trim(),
        artist = artist.trim(),
        // 1.2.1: keep the uploader homepage scope when applying filters.
        uploader = initial.uploader,
        tags = splitTags(tagsText),
        language = language,
        categories = categories,
        minRating = minRating,
        pagesFrom = pagesFrom,
        pagesTo = pagesTo,
    )
    val validationError = pagesFromError ?: pagesToError ?: SearchQueryBuilder.validate(draft)
    val searchLength = SearchQueryBuilder.composeSearchText(draft).length
    val chipColors = FilterChipDefaults.filterChipColors(
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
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
                        text = "筛选",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "关键词在搜索框输入，这里设置更精确的条件",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Outlined.Close, contentDescription = "关闭筛选")
                }
            }
            Spacer(Modifier.height(6.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(top = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (initial.uploader.isNotBlank()) {
                    Text(
                        text = "当前范围：上传者 · ${initial.uploader}（筛选只在该上传者的作品内生效）",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                FilterTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = "标题包含",
                    placeholder = "例如：animator skill",
                    imeAction = ImeAction.Next,
                )
                FilterTextField(
                    value = artist,
                    onValueChange = { artist = it },
                    label = "作者",
                    placeholder = "例如：koizumi",
                    imeAction = ImeAction.Next,
                )
                FilterTextField(
                    value = tagsText,
                    onValueChange = { tagsText = it },
                    label = "标签",
                    placeholder = "例如：big breasts, female:stockings",
                    imeAction = ImeAction.Next,
                    singleLine = false,
                    supporting = "多个标签用逗号分隔；带上命名空间更精确（如 female:、artist:）。最多 5 个；排除词请写在搜索框（如 -yaoi）。",
                )

                FilterSectionLabel("语言")
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SearchLanguage.entries.forEach { item ->
                        FilterChip(
                            selected = language == item,
                            onClick = { language = item },
                            label = { Text(item.label) },
                            colors = chipColors,
                        )
                    }
                }
                if (defaultChineseOnly && language == SearchLanguage.ANY) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "已开启“搜索默认仅中文”：语言选“不限”时仍会自动加中文筛选；如需搜索全部语言，可在 设置 → 搜索 关闭。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                FilterSectionLabel("类型")
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = categories.isEmpty(),
                        onClick = { categories = emptySet() },
                        label = { Text("全部") },
                        colors = chipColors,
                    )
                    GalleryCategory.entries.forEach { category ->
                        val selected = category in categories
                        FilterChip(
                            selected = selected,
                            onClick = {
                                val next = if (selected) categories - category else categories + category
                                categories = if (next.size >= GalleryCategory.entries.size) emptySet() else next
                            },
                            label = { Text(category.label) },
                            leadingIcon = {
                                Box(
                                    Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(categoryAccent(category)),
                                )
                            },
                            colors = chipColors,
                        )
                    }
                }

                FilterSectionLabel("最低评分")
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(0, 2, 3, 4, 5).forEach { value ->
                        FilterChip(
                            selected = minRating == value,
                            onClick = { minRating = value },
                            label = { Text(if (value == 0) "不限" else "$value 星以上") },
                            colors = chipColors,
                        )
                    }
                }

                FilterSectionLabel("页数范围")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedTextField(
                        value = pagesFromText,
                        onValueChange = { pagesFromText = it.filter(Char::isDigit).take(4) },
                        modifier = Modifier.weight(1f),
                        label = { Text("最少页数") },
                        placeholder = { Text("不限") },
                        singleLine = true,
                        isError = pagesFromError != null,
                        shape = RoundedCornerShape(14.dp),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                            imeAction = ImeAction.Next,
                        ),
                    )
                    OutlinedTextField(
                        value = pagesToText,
                        onValueChange = { pagesToText = it.filter(Char::isDigit).take(4) },
                        modifier = Modifier.weight(1f),
                        label = { Text("最多页数") },
                        placeholder = { Text("不限") },
                        singleLine = true,
                        isError = pagesToError != null,
                        shape = RoundedCornerShape(14.dp),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                            imeAction = ImeAction.Done,
                        ),
                    )
                }
                Text(
                    text = "过窄的页数范围可能匹配不到画廊；宽泛范围更容易得到结果。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "搜索串 $searchLength / ${SearchQueryBuilder.MAX_QUERY_LENGTH} 字符",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (searchLength > SearchQueryBuilder.MAX_QUERY_LENGTH) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
                if (validationError != null) {
                    Text(
                        text = validationError,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        title = ""
                        artist = ""
                        tagsText = ""
                        language = SearchLanguage.ANY
                        categories = emptySet()
                        minRating = 0
                        pagesFromText = ""
                        pagesToText = ""
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Text("重置筛选")
                }
                Button(
                    onClick = { onApply(draft) },
                    enabled = validationError == null,
                    modifier = Modifier.weight(1.4f),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Text("应用筛选")
                }
            }
        }
    }
}

@Composable
private fun FilterSectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurface,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun FilterTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String,
    imeAction: ImeAction,
    singleLine: Boolean = true,
    supporting: String? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
        placeholder = { Text(placeholder) },
        singleLine = singleLine,
        minLines = if (singleLine) 1 else 2,
        maxLines = if (singleLine) 1 else 4,
        shape = RoundedCornerShape(14.dp),
        supportingText = supporting?.let { { Text(it) } },
        keyboardOptions = KeyboardOptions(imeAction = imeAction),
    )
}

/**
 * Inline search history shown directly under the search box while it is
 * focused and empty. The panel scrolls within a bounded height so up to 30
 * entries never push the rest of the page away. Clearing asks for confirmation
 * in an AlertDialog hoisted by SearchRoute (so it survives the panel hiding
 * when the field loses focus).
 */
@Composable
fun SearchHistoryPanel(
    history: List<SearchHistoryEntry>,
    onSelect: (SearchHistoryEntry) -> Unit,
    onDelete: (String) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
        ),
        shadowElevation = 3.dp,
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 4.dp, top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Outlined.History,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(17.dp),
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    text = "搜索历史",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onClear) {
                    Text("清空", style = MaterialTheme.typography.labelMedium)
                }
            }
            if (history.isEmpty()) {
                Text(
                    text = "暂无搜索历史",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                )
            } else {
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp),
                    verticalArrangement = Arrangement.spacedBy(0.dp),
                ) {
                    items(history, key = { it.id }) { entry ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(entry) }
                                .padding(start = 12.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.History,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = entry.label,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = { onDelete(entry.id) }) {
                                Icon(
                                    imageVector = Icons.Outlined.Delete,
                                    contentDescription = "删除这条搜索记录",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
