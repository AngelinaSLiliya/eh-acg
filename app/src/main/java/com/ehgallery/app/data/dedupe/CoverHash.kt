package com.ehgallery.app.data.dedupe

/**
 * Pure-JVM perceptual cover hash computation.
 *
 * - dHash: downscale to 9x8 luminance, compare each pixel with its right
 *   neighbour (left > right => 1), 8 rows x 8 comparisons = 64 bits.
 * - aHash: downscale to 8x8 luminance, compare each pixel with the mean
 *   (pixel > mean => 1), 64 bits.
 *
 * Downscaling is a box (area-average) filter so thumbnails of different sizes
 * (e.g. 250x353) produce stable hashes. Alpha is composited over white first.
 * Images smaller than 9x8, empty arrays and mismatched sizes return null
 * ("no hash" => never merge).
 *
 * Android callers can use [CoverHashBitmap.fromBitmap] (a thin wrapper that
 * only calls Bitmap.getPixels) or feed `Bitmap.getPixels` output into
 * [fromArgb] directly.
 */
object CoverHash {
    /** dHash needs 9 columns; both hashes need at least 8 rows. */
    const val MIN_WIDTH = 9
    const val MIN_HEIGHT = 8

    private const val DHASH_WIDTH = 9
    private const val DHASH_HEIGHT = 8
    private const val AHASH_WIDTH = 8
    private const val AHASH_HEIGHT = 8

    /**
     * Computes the hash from ARGB pixels (Android `Color` ints / `Bitmap.getPixels`).
     * [argb] must hold at least `width * height` pixels; extra entries are ignored.
     */
    fun fromArgb(argb: IntArray, width: Int, height: Int): DedupeCoverHash? {
        if (!validSize(width, height, argb.size)) return null
        val count = width * height
        val luminance = IntArray(count)
        for (i in 0 until count) {
            val pixel = argb[i]
            val alpha = (pixel ushr 24) and 0xFF
            val red = (pixel ushr 16) and 0xFF
            val green = (pixel ushr 8) and 0xFF
            val blue = pixel and 0xFF
            val r: Int
            val g: Int
            val b: Int
            if (alpha == 255) {
                r = red
                g = green
                b = blue
            } else {
                // Composite translucent pixels over white; thumbnails normally
                // have alpha 255, but transparent placeholders must not hash as black.
                val inv = 255 - alpha
                r = (red * alpha + 255 * inv + 127) / 255
                g = (green * alpha + 255 * inv + 127) / 255
                b = (blue * alpha + 255 * inv + 127) / 255
            }
            luminance[i] = (299 * r + 587 * g + 114 * b + 500) / 1000
        }
        return fromLuminance(luminance, width, height)
    }

    /**
     * Computes the hash from a row-major luminance array (0..255, values are
     * clamped). Same size requirements as [fromArgb].
     */
    fun fromLuminance(luminance: IntArray, width: Int, height: Int): DedupeCoverHash? {
        if (!validSize(width, height, luminance.size)) return null
        val count = width * height
        val safe = IntArray(count) { luminance[it].coerceIn(0, 255) }

        val d = downscale(safe, width, height, DHASH_WIDTH, DHASH_HEIGHT)
        var dHash = 0L
        for (row in 0 until DHASH_HEIGHT) {
            val base = row * DHASH_WIDTH
            for (col in 0 until DHASH_WIDTH - 1) {
                if (d[base + col] > d[base + col + 1]) {
                    dHash = dHash or (1L shl (row * 8 + col))
                }
            }
        }

        val a = downscale(safe, width, height, AHASH_WIDTH, AHASH_HEIGHT)
        var sum = 0L
        for (value in a) sum += value
        val mean = sum.toDouble() / a.size
        var aHash = 0L
        for (i in a.indices) {
            if (a[i] > mean) aHash = aHash or (1L shl i)
        }

        return DedupeCoverHash(dHash = dHash, aHash = aHash)
    }

    private fun validSize(width: Int, height: Int, pixelCount: Int): Boolean {
        if (width < MIN_WIDTH || height < MIN_HEIGHT) return false
        val required = width.toLong() * height.toLong()
        return required in 1L..pixelCount.toLong()
    }

    /**
     * Box-filter downscale: every target cell averages the source pixels whose
     * coordinates fall into that cell. Works for both up- and down-scaling
     * relative to the source (the minimum source size is 9x8, so the 9x8 and
     * 8x8 grids never need to invent pixels).
     */
    private fun downscale(
        luminance: IntArray,
        width: Int,
        height: Int,
        targetWidth: Int,
        targetHeight: Int,
    ): IntArray {
        val out = IntArray(targetWidth * targetHeight)
        for (ty in 0 until targetHeight) {
            val y0 = ty * height / targetHeight
            val y1 = maxOf(y0 + 1, (ty + 1) * height / targetHeight).coerceAtMost(height)
            for (tx in 0 until targetWidth) {
                val x0 = tx * width / targetWidth
                val x1 = maxOf(x0 + 1, (tx + 1) * width / targetWidth).coerceAtMost(width)
                var sum = 0L
                var count = 0
                for (y in y0 until y1) {
                    val row = y * width
                    for (x in x0 until x1) {
                        sum += luminance[row + x]
                        count++
                    }
                }
                out[ty * targetWidth + tx] = if (count == 0) 0 else (sum / count).toInt()
            }
        }
        return out
    }
}
