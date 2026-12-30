package com.ehgallery.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * Shared one-tap "back to top" floating button used by Home, Search results,
 * Favorites, History and Downloads (detail page keeps its own local copy).
 *
 * Visibility is derived from [LazyListState]: hidden at the very top, shown
 * once the list has scrolled past [thresholdItems] / a small offset. Tapping
 * animates back to item 0 and the button hides itself again.
 */
@Composable
fun BackToTopButton(
    listState: LazyListState,
    modifier: Modifier = Modifier,
    thresholdItems: Int = 3,
) {
    val visible by remember(listState, thresholdItems) {
        derivedStateOf {
            val index = listState.firstVisibleItemIndex
            index > thresholdItems || (index == thresholdItems && listState.firstVisibleItemScrollOffset > 0)
        }
    }
    val scope = rememberCoroutineScope()
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier,
    ) {
        Surface(
            onClick = { scope.launch { listState.animateScrollToItem(0) } },
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer,
            shadowElevation = 6.dp,
            modifier = Modifier.size(46.dp),
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Outlined.ArrowUpward,
                    contentDescription = "回到顶部",
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}
