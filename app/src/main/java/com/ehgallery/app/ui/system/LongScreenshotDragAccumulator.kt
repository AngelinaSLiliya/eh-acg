package com.ehgallery.app.ui.system

import kotlin.math.roundToInt

/**
 * 累计系统长截图假触摸产生的纵向拖动位移。
 *
 * MIUI 会把长截图的合成触摸直接派发给代理 View。代理用本类把每次拖动换算成
 * 向下滚动的像素数，再通过 `View.scrollTo` 写入自身的 `scrollY`，让系统能够
 * 感知已经滚动了多少内容。
 *
 * 状态机只处理单指纵向位移，不依赖 Android，可直接用 JVM 单测验证。
 * 1.2.2 加固：
 * - 累计值使用 Float 保留分数像素（0.5px 的连续 MOVE 不再被 toInt 丢掉），
 *   对外 [scrollY] 再四舍五入并限制在 0..[maxScrollPx]（向下拖不会产生负值）；
 * - 方法同步，允许 MIUI 在后台线程调用；
 * - 新增 [reset]，供代理在空闲一段时间后重置会话（不只在触顶时重置）；
 * - 忽略 NaN / Infinity 坐标。
 */
internal class LongScreenshotDragAccumulator(
    private val maxScrollPx: Int = DEFAULT_MAX_SCROLL_PX,
) {
    private var total = 0f
    private var lastY = Float.NaN
    private var lastEventMs = 0L

    /** 当前累计滚动偏移（像素，0..[maxScrollPx]）。 */
    @get:Synchronized
    val scrollY: Int
        get() = total.roundToInt().coerceIn(0, maxScrollPx)

    /** 是否已经到达本次采集的安全上限。 */
    @get:Synchronized
    val isAtEnd: Boolean
        get() = total >= maxScrollPx

    /**
     * 记录一次触摸的起点。
     *
     * 如果上一次会话已经触顶，且距离最后一个事件已达到 [SESSION_GAP_MS]，
     * 说明系统开始了新一轮长截图，此时清零累计值。
     */
    @Synchronized
    fun onDown(y: Float, nowMs: Long) {
        if (!y.isFinite()) return
        if (total >= maxScrollPx && nowMs - lastEventMs >= SESSION_GAP_MS) {
            total = 0f
        }
        lastY = y
        lastEventMs = nowMs
    }

    /**
     * 处理一次触摸移动：向上拖（y 减小）时把 `lastY - y` 累加到总位移。
     * 没有先收到 [onDown] 的孤立 MOVE 会被忽略；累计值限制在 0..[maxScrollPx]。
     */
    @Synchronized
    fun onMove(y: Float, nowMs: Long) {
        if (!y.isFinite() || lastY.isNaN()) return
        total = (total + (lastY - y)).coerceIn(0f, maxScrollPx.toFloat())
        lastY = y
        lastEventMs = nowMs
    }

    /**
     * 结束一次触摸：重置起点，使后续孤立 MOVE 被忽略，但保留累计值，
     * 让系统在拼接截图期间仍能读取 [scrollY]。
     */
    @Synchronized
    fun onEnd(nowMs: Long) {
        lastY = Float.NaN
        lastEventMs = nowMs
    }

    /** 空闲重置：清零累计位移与拖动状态，供下一次长截图重新计数。 */
    @Synchronized
    fun reset() {
        total = 0f
        lastY = Float.NaN
        lastEventMs = 0L
    }

    companion object {
        /** 单次长截图会话最多累计的滚动像素。 */
        const val DEFAULT_MAX_SCROLL_PX = 60_000

        /** 触顶后，距最后一个事件达到该间隔才视为开始新一轮会话。 */
        const val SESSION_GAP_MS = 1500L

        /** 代理在最后一次触摸结束后等待这么久再空闲重置（下一轮长截图从 0 开始）。 */
        const val IDLE_RESET_MS = 4000L
    }
}
