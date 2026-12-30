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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ehgallery.app.data.model.GalleryItem

/**
 * 画廊卡片心形收藏按钮的状态与动作，由 `CardFavoriteProvider` 通过
 * [LocalCardFavoriteActions] 提供。为 null 时卡片保持原样（不显示心形），
 * 因此现有调用方不需要任何改动。
 */
@Immutable
data class CardFavoriteActions(
    /** 已知已收藏的画廊 gid（来自 `EhRepository.knownFavoritedGids`）。 */
    val favoritedGids: Set<Long>,
    /** 点击某张卡片的心形；实现方负责未登录跳转与打开收藏面板。 */
    val onFavoriteClick: (GalleryItem) -> Unit,
)

/**
 * 卡片收藏动作的 CompositionLocal。默认 null：没有 Provider 的页面不显示心形。
 * 使用 `compositionLocalOf` 而非 `staticCompositionLocalOf`，这样收藏集合变化时
 * 只重组读取了它的卡片，而不会让 Provider 下的整棵页面树（NavHost）全部重组。
 */
val LocalCardFavoriteActions = compositionLocalOf<CardFavoriteActions?> { null }

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GalleryListCard(
    item: GalleryItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(22.dp)
    val favoriteActions = LocalCardFavoriteActions.current
    val isFavorited = favoriteActions?.favoritedGids?.contains(item.gid) == true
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
                    // 元信息占据心形左侧的剩余宽度；没有 Provider 时等价于原来的整行布局。
                    Row(
                        modifier = Modifier.weight(1f),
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
                                overflow = TextOverflow.Ellipsis,
                                // 极窄屏幕上优先保留右下角心形；收藏数过长时省略而不是盖住心形。
                                modifier = Modifier.weight(1f, fill = false),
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
                    if (favoriteActions != null) {
                        Spacer(Modifier.width(2.dp))
                        CardFavoriteButton(
                            favorited = isFavorited,
                            onClick = { favoriteActions.onFavoriteClick(item) },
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
    val favoriteActions = LocalCardFavoriteActions.current
    val isFavorited = favoriteActions?.favoritedGids?.contains(item.gid) == true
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
                ) {
                    CategoryBadge(item.category)
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.End,
                    ) {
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
                    if (favoriteActions != null) {
                        Spacer(Modifier.width(2.dp))
                        CardFavoriteButton(
                            favorited = isFavorited,
                            onClick = { favoriteActions.onFavoriteClick(item) },
                            buttonSize = 36.dp,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 卡片右下角的收藏心形。独立于卡片点击：心形自身是 IconButton，会消费点击事件，
 * 不会触发外层的 combinedClickable。已收藏时显示实心主色心形，否则显示空心心形。
 */
@Composable
private fun CardFavoriteButton(
    favorited: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    buttonSize: Dp = 40.dp,
) {
    val tint = if (favorited) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    IconButton(
        onClick = onClick,
        modifier = modifier.size(buttonSize),
    ) {
        Icon(
            imageVector = if (favorited) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder,
            contentDescription = if (favorited) "已收藏，点击管理收藏" else "收藏",
            tint = tint,
            modifier = Modifier.size(24.dp),
        )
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
