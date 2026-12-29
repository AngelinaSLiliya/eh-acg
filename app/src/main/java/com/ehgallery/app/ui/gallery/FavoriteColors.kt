package com.ehgallery.app.ui.gallery

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.ehgallery.app.ui.theme.LocalIsDarkTheme

/**
 * Site favorite-slot colors. Slot 0 is the site's dark slot; it gets a lighter
 * tone in dark mode so the dot stays visible.
 */
@Composable
fun favoriteSlotColor(slot: Int): Color {
    val dark = LocalIsDarkTheme.current
    return when (slot) {
        0 -> if (dark) Color(0xFFB8B0A4) else Color(0xFF3B3833)
        1 -> Color(0xFFE5534B)
        2 -> Color(0xFFF09A3D)
        3 -> Color(0xFFD9C93D)
        4 -> Color(0xFF3C9B53)
        5 -> Color(0xFF8FD95A)
        6 -> Color(0xFF56B5F0)
        7 -> Color(0xFF4F73E8)
        8 -> Color(0xFF9A6BD0)
        9 -> Color(0xFFE08BD8)
        else -> Color(0xFF8A8378)
    }
}

