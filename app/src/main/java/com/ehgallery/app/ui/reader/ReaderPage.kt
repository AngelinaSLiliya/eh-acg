package com.ehgallery.app.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.SubcomposeAsyncImage
import coil.compose.SubcomposeAsyncImageContent
import coil.request.ImageRequest
import com.ehgallery.app.data.model.GalleryPage
import java.io.File
import kotlin.math.roundToInt

private val ReaderAmber = Color(0xFFFFC66D)
private val ReaderMuted = Color(0xFFB9B2A7)
internal const val READER_MAX_SCALE = 4f
internal const val READER_DOUBLE_TAP_SCALE = 2.2f
private const val READER_VERTICAL_PLACEHOLDER_RATIO = 0.72f

/**
 * One page slot used by both the horizontal pager and the vertical list.
 * It owns the page-data loading/error UI and delegates image gestures to
 * [ZoomablePageImage].
 */
@Composable
fun ReaderPageItem(
    index: Int,
    state: PageUiState?,
    vertical: Boolean,
    enableTapZones: Boolean,
    onRetry: () -> Unit,
    onTapFraction: (Float) -> Unit,
    onToggleChrome: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when (state) {
        is PageUiState.Ready -> ZoomablePageImage(
            model = state.localPath?.let { File(it) } ?: state.page.imageUrl,
            pageIndex = index,
            vertical = vertical,
            enableTapZones = enableTapZones,
            onRetry = onRetry,
            onTapFraction = onTapFraction,
            onToggleChrome = onToggleChrome,
            modifier = modifier,
        )
        is PageUiState.Error -> ReaderPageMessage(
            index = index,
            vertical = vertical,
            title = "第 ${index + 1} 页加载失败",
            message = state.message,
            onRetry = onRetry,
            onToggleChrome = onToggleChrome,
            modifier = modifier,
        )
        else -> ReaderPageLoading(
            index = index,
            vertical = vertical,
            onToggleChrome = onToggleChrome,
            modifier = modifier,
        )
    }
}

@Composable
private fun ReaderPageLoading(
    index: Int,
    vertical: Boolean,
    onToggleChrome: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val container = if (vertical) {
        Modifier
            .fillMaxWidth()
            .aspectRatio(READER_VERTICAL_PLACEHOLDER_RATIO)
            .then(modifier)
    } else {
        Modifier
            .fillMaxSize()
            .then(modifier)
    }
    Box(
        modifier = container
            .background(Color.Black)
            .pointerInput(Unit) { detectTapGestures(onTap = { onToggleChrome() }) },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(
                color = ReaderAmber,
                strokeWidth = 2.5.dp,
                modifier = Modifier.size(28.dp),
            )
            Text(
                text = "正在获取第 ${index + 1} 页…",
                color = ReaderMuted,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 12.dp),
            )
        }
    }
}

@Composable
private fun ReaderPageMessage(
    index: Int,
    vertical: Boolean,
    title: String,
    message: String,
    onRetry: () -> Unit,
    onToggleChrome: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val container = if (vertical) {
        Modifier
            .fillMaxWidth()
            .then(modifier)
    } else {
        Modifier
            .fillMaxSize()
            .then(modifier)
    }
    Box(
        modifier = container
            .background(Color.Black)
            .pointerInput(Unit) { detectTapGestures(onTap = { onToggleChrome() }) },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 32.dp, vertical = 48.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                imageVector = Icons.Outlined.ErrorOutline,
                contentDescription = null,
                tint = ReaderAmber,
                modifier = Modifier.size(36.dp),
            )
            Text(
                text = title,
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 14.dp),
            )
            Text(
                text = message,
                color = ReaderMuted,
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 6.dp),
            )
            Button(
                onClick = onRetry,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = ReaderAmber,
                    contentColor = Color(0xFF22170C),
                ),
                modifier = Modifier.padding(top = 18.dp),
            ) {
                Text("重试", fontWeight = FontWeight.SemiBold)
            }
            Text(
                text = "第 ${index + 1} 页",
                color = Color.White.copy(alpha = 0.35f),
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(top = 14.dp),
            )
        }
    }
}

/**
 * Image + zoom/pan/double-tap/tap-zone handling for one page.
 *
 * Single-finger drags are deliberately NOT consumed at 1x, so the surrounding
 * HorizontalPager / LazyColumn receives them. Once zoomed (or when a second
 * pointer is down) this component consumes the events and pans instead.
 */
@Composable
private fun ZoomablePageImage(
    model: Any,
    pageIndex: Int,
    vertical: Boolean,
    enableTapZones: Boolean,
    onRetry: () -> Unit,
    onTapFraction: (Float) -> Unit,
    onToggleChrome: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var scale by remember(pageIndex) { mutableFloatStateOf(1f) }
    var offset by remember(pageIndex) { mutableStateOf(Offset.Zero) }
    var containerSize by remember(pageIndex) { mutableStateOf(IntSize.Zero) }

    val rootModifier = if (vertical) {
        Modifier.fillMaxWidth().then(modifier)
    } else {
        Modifier.fillMaxSize().then(modifier)
    }

    Box(
        modifier = rootModifier
            .background(Color.Black)
            .clipToBounds()
            .onSizeChanged { containerSize = it }
            .pointerInput(pageIndex) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val pressedCount = event.changes.count { it.pressed }
                        if (pressedCount > 1 || scale > 1.005f) {
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            val newScale = (scale * zoomChange).coerceIn(1f, READER_MAX_SCALE)
                            if (newScale <= 1.005f) {
                                scale = 1f
                                offset = Offset.Zero
                            } else {
                                scale = newScale
                                val maxX = containerSize.width * (newScale - 1f) / 2f
                                val maxY = containerSize.height * (newScale - 1f) / 2f
                                offset = Offset(
                                    x = (offset.x + panChange.x).coerceIn(-maxX, maxX),
                                    y = (offset.y + panChange.y).coerceIn(-maxY, maxY),
                                )
                            }
                            event.changes.forEach { change ->
                                if (change.pressed) change.consume()
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            .pointerInput(pageIndex) {
                detectTapGestures(
                    onDoubleTap = {
                        if (scale > 1.005f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            scale = READER_DOUBLE_TAP_SCALE
                            offset = Offset.Zero
                        }
                    },
                    onTap = { position ->
                        if (scale > 1.005f) {
                            onToggleChrome()
                        } else if (enableTapZones && size.width > 0) {
                            onTapFraction((position.x / size.width.toFloat()).coerceIn(0f, 1f))
                        } else {
                            onToggleChrome()
                        }
                    },
                )
            },
    ) {
        val imageSizeModifier = if (vertical) Modifier.fillMaxWidth() else Modifier.fillMaxSize()
        val placeholderModifier = if (vertical) {
            Modifier
                .fillMaxWidth()
                .aspectRatio(READER_VERTICAL_PLACEHOLDER_RATIO)
        } else {
            Modifier.fillMaxSize()
        }
        SubcomposeAsyncImage(
            model = ImageRequest.Builder(LocalContext.current)
                .data(model)
                .crossfade(false)
                .build(),
            contentDescription = "第 ${pageIndex + 1} 页",
            contentScale = if (vertical) ContentScale.FillWidth else ContentScale.Fit,
            modifier = imageSizeModifier.graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
            },
            loading = {
                Box(
                    modifier = placeholderModifier.background(Color.Black),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(
                        color = ReaderAmber,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(28.dp),
                    )
                }
            },
            error = {
                Box(
                    modifier = placeholderModifier.background(Color.Black),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Outlined.ErrorOutline,
                            contentDescription = null,
                            tint = ReaderAmber,
                            modifier = Modifier.size(32.dp),
                        )
                        Text(
                            text = "图片加载失败",
                            color = Color.White,
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(top = 10.dp),
                        )
                        Text(
                            text = "可能是网络或图床节点问题",
                            color = ReaderMuted,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                        Button(
                            onClick = onRetry,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ReaderAmber,
                                contentColor = Color(0xFF22170C),
                            ),
                            modifier = Modifier.padding(top = 14.dp),
                        ) {
                            Text("重试", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            },
            success = {
                SubcomposeAsyncImageContent()
            },
        )
    }
}

// ---------------------------------------------------------------------------
// 1.0.7 vertical mode: GLOBAL zoom.
//
// Instead of zooming each image independently, VerticalReader applies one
// shared zoom factor to every page: page boxes are laid out wider and taller by
// `zoom`, and the shared horizontal pan offset shifts the enlarged artwork
// inside each box. The LazyColumn keeps handling the vertical scrolling, so
// scrolling moves through the enlarged content; pinching/double-tapping zooms
// the whole reading view. (Horizontal paged mode keeps ZoomablePageImage's
// single-page zoom above.)
// ---------------------------------------------------------------------------

@Composable
fun ReaderVerticalPageItem(
    index: Int,
    state: PageUiState?,
    zoom: Float,
    panXPx: Float,
    viewportWidthPx: Int,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val viewportWidth = with(density) { viewportWidthPx.toDp() }
    val placeholderHeight = viewportWidth * zoom * READER_VERTICAL_PLACEHOLDER_RATIO
    when (state) {
        is PageUiState.Ready -> VerticalPageImage(
            index = index,
            page = state.page,
            localPath = state.localPath,
            zoom = zoom,
            panXPx = panXPx,
            viewportWidth = viewportWidth,
            onRetry = onRetry,
            modifier = modifier,
        )
        is PageUiState.Error -> VerticalPageMessage(
            title = "第 ${index + 1} 页加载失败",
            message = state.message,
            height = placeholderHeight,
            onRetry = onRetry,
            modifier = modifier,
        )
        else -> VerticalPageLoading(
            index = index,
            height = placeholderHeight,
            modifier = modifier,
        )
    }
}

@Composable
private fun VerticalPageLoading(
    index: Int,
    height: Dp,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(
                color = ReaderAmber,
                strokeWidth = 2.5.dp,
                modifier = Modifier.size(28.dp),
            )
            Text(
                text = "正在获取第 ${index + 1} 页…",
                color = ReaderMuted,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 12.dp),
            )
        }
    }
}

@Composable
private fun VerticalPageMessage(
    title: String,
    message: String,
    height: Dp,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 32.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                imageVector = Icons.Outlined.ErrorOutline,
                contentDescription = null,
                tint = ReaderAmber,
                modifier = Modifier.size(34.dp),
            )
            Text(
                text = title,
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 12.dp),
            )
            Text(
                text = message,
                color = ReaderMuted,
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 6.dp),
            )
            Button(
                onClick = onRetry,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = ReaderAmber,
                    contentColor = Color(0xFF22170C),
                ),
                modifier = Modifier.padding(top = 16.dp),
            ) {
                Text("重试", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/**
 * One page of the vertical list, laid out at `viewportWidth * zoom` wide and
 * proportionally taller, shifted horizontally by the shared [panXPx]. Loading /
 * error placeholders stay aligned to the visible viewport regardless of pan.
 */
@Composable
private fun VerticalPageImage(
    index: Int,
    page: GalleryPage,
    localPath: String?,
    zoom: Float,
    panXPx: Float,
    viewportWidth: Dp,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ratio = page.height?.takeIf { it > 0 }?.let { h ->
        page.width?.takeIf { it > 0 }?.let { w -> h.toFloat() / w }
    }
    val contentWidth = viewportWidth * zoom
    // Final item height when the page dimensions are known (from the reader
    // page's style width/height); otherwise the placeholder ratio is used until
    // the image reports its intrinsic size.
    val expectedHeight = contentWidth * (ratio ?: READER_VERTICAL_PLACEHOLDER_RATIO)
    Box(modifier = modifier.fillMaxWidth()) {
        SubcomposeAsyncImage(
            model = ImageRequest.Builder(LocalContext.current)
                .data(localPath?.let { File(it) } ?: page.imageUrl)
                .crossfade(false)
                .build(),
            contentDescription = "第 ${index + 1} 页",
            contentScale = ContentScale.FillWidth,
            modifier = Modifier
                .requiredWidth(contentWidth)
                .graphicsLayer { translationX = panXPx },
            loading = {
                // The loading slot is as wide as the zoomed image; give it the
                // viewport width and shift it back by the pan offset so the
                // spinner stays centered on screen at any zoom.
                Box(
                    modifier = Modifier
                        .requiredWidth(viewportWidth)
                        .height(expectedHeight)
                        .graphicsLayer { translationX = -panXPx }
                        .background(Color.Black),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(
                        color = ReaderAmber,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(28.dp),
                    )
                }
            },
            error = {
                Box(
                    modifier = Modifier
                        .requiredWidth(viewportWidth)
                        .height(expectedHeight)
                        .graphicsLayer { translationX = -panXPx }
                        .background(Color.Black),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Outlined.ErrorOutline,
                            contentDescription = null,
                            tint = ReaderAmber,
                            modifier = Modifier.size(32.dp),
                        )
                        Text(
                            text = "图片加载失败",
                            color = Color.White,
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(top = 10.dp),
                        )
                        Text(
                            text = "可能是网络或图床节点问题",
                            color = ReaderMuted,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                        Button(
                            onClick = onRetry,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ReaderAmber,
                                contentColor = Color(0xFF22170C),
                            ),
                            modifier = Modifier.padding(top = 14.dp),
                        ) {
                            Text("重试", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            },
            success = {
                SubcomposeAsyncImageContent()
            },
        )
    }
}
