package com.ehgallery.app.ui.components

import android.graphics.Bitmap
import coil.size.Size
import coil.transform.Transformation

/**
 * 1.2.2: crops one thumbnail out of an E-Hentai preview sprite sheet.
 *
 * The gallery detail `#gdt` entries use
 * `background:url(sprite.webp) -Xpx 0; width:200px; height:278px`, so every page
 * of a 20-page chunk shares the same sprite URL with a different X offset.
 * Loading that URL directly would show the whole strip; this transformation
 * crops the page's slice. For standalone images (width/height == 0) it is a
 * no-op. Requests must use [Size.ORIGINAL] so CSS pixel offsets match the
 * decoded bitmap pixels.
 */
class ThumbCropTransformation(
    private val offsetX: Int,
    private val offsetY: Int,
    private val width: Int,
    private val height: Int,
) : Transformation {
    override val cacheKey: String = "eh-thumb-crop:$offsetX:$offsetY:$width:$height"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        if (width <= 0 || height <= 0) return input
        // Strict bounds check: if the decoded bitmap is smaller than the CSS
        // geometry promises (or offsets point outside it), return the full
        // image instead of a degenerate 1px crop. This keeps a standalone or
        // mis-parsed image visible and avoids an invisible slice.
        if (offsetX < 0 || offsetY < 0) return input
        if (offsetX >= input.width || offsetY >= input.height) return input
        if (offsetX + width > input.width || offsetY + height > input.height) return input
        if (offsetX == 0 && offsetY == 0 && width == input.width && height == input.height) return input
        return Bitmap.createBitmap(input, offsetX, offsetY, width, height)
    }
}
