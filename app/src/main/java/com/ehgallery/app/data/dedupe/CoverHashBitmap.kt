package com.ehgallery.app.data.dedupe

import android.graphics.Bitmap

/**
 * Minimal Android wrapper around the pure-JVM [CoverHash].
 *
 * Kept in its own file so the core dedupe logic never touches `android.*` and
 * stays testable on the JVM. No image is downloaded or decoded here: callers
 * pass a thumbnail Bitmap that Coil has already loaded/cached. Images smaller
 * than 9x8 return null (no hash => no merge).
 */
object CoverHashBitmap {
    /** Computes the cover hash from a decoded thumbnail Bitmap, or null if it is too small. */
    fun fromBitmap(bitmap: Bitmap): DedupeCoverHash? {
        val width = bitmap.width
        val height = bitmap.height
        if (width < CoverHash.MIN_WIDTH || height < CoverHash.MIN_HEIGHT) return null
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        return CoverHash.fromArgb(pixels, width, height)
    }
}
