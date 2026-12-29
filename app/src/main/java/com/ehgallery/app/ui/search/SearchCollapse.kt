package com.ehgallery.app.ui.search

/**
 * Pure follow-finger collapse math for the root Search header. Kept Compose-free
 * so the scroll consumption and settle target can be covered by JVM tests.
 */

/** Duration (ms) of the header expand / release-settle tween animations. */
const val COLLAPSE_ANIMATION_DURATION_MS: Int = 220

/** Fraction at/above which a released header settles to collapsed (1), else expanded (0). */
const val COLLAPSE_SETTLE_THRESHOLD: Float = 0.5f

/** Result of consuming a user drag for the collapsing header. */
data class CollapseScrollResult(
    /** New collapse fraction in 0..1 (0 = full header, 1 = 48dp compact bar). */
    val fraction: Float,
    /** Vertical scroll consumed by the header, with the same sign as the drag. */
    val consumedPx: Float,
)

/**
 * Consumes part of a user drag to change the header collapse fraction; any
 * remainder is left for the content list (it is returned unconsumed).
 *
 * Nested-scroll delta convention (same as the rest of the app): [availableY] < 0
 * means the finger moved up / the content scrolls down towards later items, so
 * the header collapses (fraction increases). [availableY] > 0 pulls the content
 * back up and expands the header (fraction decreases). Only the range still
 * available on the header is consumed: at fraction 0 an upward drag consumes
 * nothing, at fraction 1 a collapsing drag consumes nothing.
 *
 * This must only be called for real user input (UserInput/Drag), never for
 * fling/SideEffect/programmatic scrolling.
 */
fun collapseFractionAfterScroll(
    currentFraction: Float,
    availableY: Float,
    rangePx: Float,
): CollapseScrollResult {
    val fraction = currentFraction.coerceIn(0f, 1f)
    if (rangePx <= 0f || availableY == 0f) return CollapseScrollResult(fraction, 0f)
    return if (availableY < 0f) {
        val remaining = (1f - fraction) * rangePx
        val consumed = -minOf(-availableY, remaining)
        CollapseScrollResult(
            fraction = (fraction - consumed / rangePx).coerceIn(0f, 1f),
            consumedPx = consumed,
        )
    } else {
        val used = fraction * rangePx
        val consumed = minOf(availableY, used)
        CollapseScrollResult(
            fraction = (fraction - consumed / rangePx).coerceIn(0f, 1f),
            consumedPx = consumed,
        )
    }
}

/**
 * Nearest endpoint for a partially collapsed header: at or above [threshold]
 * (0.5 by default) settles to collapsed (1), below it settles to expanded (0).
 */
fun collapseSettleTarget(
    fraction: Float,
    threshold: Float = COLLAPSE_SETTLE_THRESHOLD,
): Float = if (fraction >= threshold) 1f else 0f
