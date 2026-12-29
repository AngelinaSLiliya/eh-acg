package com.ehgallery.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ehgallery.app.data.model.GalleryItem

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GalleryListCard(
    item: GalleryItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(22.dp)
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
    ) {
        val clickModifier = if (onLongClick != null) {
            Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick)
        } else {
            Modifier.combinedClickable(onClick = onClick)
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .then(clickModifier)
                .padding(10.dp),
        ) {
            CoverImage(
                url = item.thumbUrl,
                contentDescription = item.title,
                modifier = Modifier.width(104.dp).height(146.dp),
                shape = RoundedCornerShape(16.dp),
            )
            Spacer(Modifier.width(14.dp))
            Column(
                modifier = Modifier.weight(1f).height(146.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CategoryBadge(item.category)
                    if (item.uploader.isNotBlank()) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = item.uploader,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RatingLabel(item.rating)
                    if (item.rating > 0.0 && item.pages > 0) MetaDot()
                    if (item.pages > 0) {
                        Text(
                            text = "${item.pages} 页",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                    if (item.favoriteCount != null && (item.rating > 0.0 || item.pages > 0)) {
                        MetaDot()
                    }
                    if (item.favoriteCount != null) {
                        Text(
                            text = "♥ ${compactCount(item.favoriteCount)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                    if (item.rating <= 0.0 && item.pages <= 0 && item.favoriteCount == null) {
                        Text(
                            text = "暂无评分",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GalleryGridCard(
    item: GalleryItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(20.dp)
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
    ) {
        val clickModifier = if (onLongClick != null) {
            Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick)
        } else {
            Modifier.combinedClickable(onClick = onClick)
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .then(clickModifier),
        ) {
            CoverImage(
                url = item.thumbUrl,
                contentDescription = item.title,
                modifier = Modifier.fillMaxWidth().aspectRatio(0.74f),
                shape = RoundedCornerShape(0.dp),
            )
            Column(Modifier.padding(horizontal = 11.dp, vertical = 10.dp)) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    minLines = 2,
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    CategoryBadge(item.category)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RatingLabel(item.rating)
                        if (item.pages > 0) {
                            MetaDot()
                            Text(
                                text = "${item.pages}p",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

fun compactCount(value: Int): String = when {
    value >= 1_000_000 -> {
        val v = value / 1_000_000.0
        if (v >= 10) "${v.toInt()}M" else String.format(java.util.Locale.US, "%.1fM", v)
    }
    value >= 10_000 -> "${value / 1000}k"
    value >= 1000 -> String.format(java.util.Locale.US, "%.1fk", value / 1000.0)
    else -> value.toString()
}

