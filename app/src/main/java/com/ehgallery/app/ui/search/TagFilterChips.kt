package com.ehgallery.app.ui.search

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ehgallery.app.data.recommendation.RecommendationTag

/**
 * Shared high-frequency tag filter chips, used by both the recommendation
 * header card ([RecommendationFeed.kt]) and the inline panel under the compact
 * search bar.
 *
 * Scheme B: while any filter is active, clicking ANY chip clears the filter;
 * otherwise clicking a chip selects it. Visuals per the 1.1.2 design:
 * - unselected: page/background colour (`surfaceContainerLow`) + outline border,
 *   no check icon;
 * - selected (filter active): blue/cyan-blue `secondaryContainer` fill + border +
 *   Check icon + contrasting `onSecondaryContainer` text.
 * Chips wrap with 6dp horizontal and 3dp vertical spacing. Selection is local
 * and not persisted; the caller resets it when a new batch arrives.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RecommendationTagFilterFlow(
    tags: List<RecommendationTag>,
    translations: Map<String, String>,
    sampleCount: Int,
    tagFilter: String?,
    onToggleTag: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val filterActive = !tagFilter.isNullOrBlank()
    val unselectedContent = MaterialTheme.colorScheme.onSurface
    val selectedContent = MaterialTheme.colorScheme.onSecondaryContainer
    val chipColors = FilterChipDefaults.filterChipColors(
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        labelColor = unselectedContent,
        selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
        selectedLabelColor = selectedContent,
    )
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        tags.forEach { tag ->
            val selected = tag.fullName == tagFilter
            val contentColor = if (selected) selectedContent else unselectedContent
            FilterChip(
                selected = selected,
                onClick = { onToggleTag(tag.fullName) },
                modifier = Modifier.semantics {
                    // Scheme B: any tag click clears an active filter, including
                    // an unselected chip, so the state description reflects that.
                    stateDescription = when {
                        selected -> "已筛选，点任意标签取消"
                        filterActive -> "未选中，点此标签会取消筛选"
                        else -> "未选中，点标签筛选"
                    }
                },
                label = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = recommendationTagLabel(tag, translations),
                            style = MaterialTheme.typography.labelMedium,
                            color = contentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 170.dp),
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = recommendationTagCount(tag, sampleCount),
                            style = MaterialTheme.typography.labelSmall,
                            color = contentColor.copy(alpha = 0.72f),
                            maxLines = 1,
                        )
                    }
                },
                leadingIcon = if (selected) {
                    {
                        Icon(
                            imageVector = Icons.Outlined.Check,
                            contentDescription = null,
                            tint = selectedContent,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                } else {
                    null
                },
                colors = chipColors,
                border = BorderStroke(
                    1.dp,
                    if (selected) {
                        MaterialTheme.colorScheme.secondary
                    } else {
                        MaterialTheme.colorScheme.outlineVariant
                    },
                ),
            )
        }
    }
}
