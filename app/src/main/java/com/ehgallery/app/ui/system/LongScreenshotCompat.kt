package com.ehgallery.app.ui.system

import android.content.Context
import android.os.Build
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity

/**
 * 放在 Compose 宿主下方的透明代理 View，用于兼容 MIUI / HyperOS 长截图。
 *
 * MIUI 的 `LongScreenshotUtils$ContentPort.canScrollVertically` 会对
 * `AndroidComposeView` 直接返回 false，导致系统只截一屏。代理始终报告可纵向
 * 滚动，并把 MIUI 直接派发给它的假触摸转发给真正的 Compose 宿主；同时把拖动
 * 距离写入自身的 `scrollY`，让系统能感知滚动进度。
 */
internal class LongScreenshotScrollProxyView(context: Context) : View(context) {
    /** 接收转发事件的真实 Compose 宿主。 */
    var touchTarget: View? = null

    private val drag = LongScreenshotDragAccumulator()
    private var dragging = false
    private val idleResetRunnable = Runnable {
        if (!dragging) {
            drag.reset()
            syncScrollOffset()
        }
    }

    init {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        isFocusable = false
        isClickable = false
        contentDescription = null
    }

    /**
     * MIUI 的 findScrollView 会查询向下是否可滚（direction = 1）；到达 60,000px
     * 安全上限后返回 false，给系统一个明确的“到底”信号。空闲 4 秒后代理会重置
     * 累计值，下一次长截图重新从 0 开始。direction = -1 仅在已经滚动过时返回 true。
     */
    override fun canScrollVertically(direction: Int): Boolean = when {
        direction > 0 -> !drag.isAtEnd
        direction < 0 -> drag.scrollY > 0
        else -> false
    }

    private fun syncScrollOffset() {
        scrollTo(0, drag.scrollY)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            handleTouch(event)
            return deliver(event)
        } else {
            // View 状态（dragging、drag、Handler 回调、scrollTo）只能在主线程
            // 更新；先拷贝事件，再切回主线程同时处理状态与转发。
            val copy = MotionEvent.obtain(event)
            val posted = post {
                try {
                    handleTouch(copy)
                    deliver(copy)
                } finally {
                    copy.recycle()
                }
            }
            if (!posted) {
                copy.recycle()
            }
            return posted
        }
    }

    /** Must run on the main thread (View state + Handler callbacks). */
    private fun handleTouch(event: MotionEvent) {
        val nowMs = SystemClock.uptimeMillis()
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                removeCallbacks(idleResetRunnable)
                dragging = true
                drag.onDown(event.y, nowMs)
                Log.d(TAG, "proxy DOWN y=${event.y} rawY=${event.rawY} height=${height}")
            }
            MotionEvent.ACTION_MOVE -> drag.onMove(event.y, nowMs)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
                drag.onEnd(nowMs)
                removeCallbacks(idleResetRunnable)
                postDelayed(idleResetRunnable, LongScreenshotDragAccumulator.IDLE_RESET_MS)
                Log.d(TAG, "proxy UP/CANCEL y=${event.y} rawY=${event.rawY} scrollY=${drag.scrollY}")
            }
        }
    }

    private fun deliver(event: MotionEvent): Boolean {
        syncScrollOffset()
        val target = touchTarget ?: return false
        forwardToTarget(target, event)
        return true
    }

    private fun forwardToTarget(target: View, event: MotionEvent) {
        // 事件坐标相对代理，转发前换算成相对宿主左上角的坐标。
        val offsetX = (left - target.left).toFloat()
        // MIUI 的假触摸从屏幕底部开始；直接转发会命中 App 的底部导航栏，
        // 导致内容不滚动。把转发坐标整体上移约 140dp（不超过宿主高度 1/4），
        // 使触摸落在可滚动内容区域；拖拽位移（MOVE 之间的 delta）保持不变。
        val shiftY = minOf(
            (140f * resources.displayMetrics.density).toInt(),
            (target.height / 4).coerceAtLeast(0),
        ).toFloat()
        val offsetY = (top - target.top).toFloat() - shiftY
        event.offsetLocation(offsetX, offsetY)
        try {
            target.dispatchTouchEvent(event)
        } finally {
            event.offsetLocation(-offsetX, -offsetY)
        }
    }

    private companion object {
        const val TAG = "EH-Acg/LongScreenshot"
    }
}

/**
 * 在 MIUI / HyperOS 上安装长截图兼容代理；其他系统不做任何事。
 *
 * 代理位于 `android.R.id.content` 的第 0 个子 View，即 Compose 宿主下方。
 * 重复调用是幂等的。
 */
internal fun ComponentActivity.installLongScreenshotProxy() {
    if (!isMiuiFamilySystem()) return
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return

    val content = findViewById<ViewGroup>(android.R.id.content) ?: return
    if (content.getChildAt(0) is LongScreenshotScrollProxyView) return

    var host: View? = null
    for (index in content.childCount - 1 downTo 0) {
        val child = content.getChildAt(index)
        if (child !is LongScreenshotScrollProxyView) {
            host = child
            break
        }
    }
    val target = host ?: return

    val proxy = LongScreenshotScrollProxyView(this).apply {
        touchTarget = target
    }
    content.addView(
        proxy,
        0,
        ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        ),
    )
    Log.i("EH-Acg/LongScreenshot", "long screenshot proxy installed host=${target.javaClass.name}")
}

/**
 * 判断当前系统是否属于小米 MIUI / HyperOS 家族。
 *
 * 优先读取 MIUI 专有系统属性；反射不可用时退回厂商与品牌名判断。
 */
internal fun isMiuiFamilySystem(): Boolean {
    // 1.2.2 hardening: official Build fields first (reliable on HyperOS 3),
    // MIUI system properties as a fallback for MIUI ports on non-Xiaomi hardware.
    val manufacturerAndBrand = (Build.MANUFACTURER + " " + Build.BRAND).lowercase()
    if (manufacturerAndBrand.contains("xiaomi") ||
        manufacturerAndBrand.contains("redmi") ||
        manufacturerAndBrand.contains("poco")
    ) {
        return true
    }
    val miuiProperties = listOf(
        "ro.miui.ui.version.name",
        "ro.miui.ui.version.code",
        "ro.mi.os.version.name",
        "ro.mi.os.version.code",
    )
    val hasMiuiProperty = miuiProperties.any { key ->
        val value = runCatching {
            val systemProperties = Class.forName("android.os.SystemProperties")
            val getter = systemProperties.getMethod("get", String::class.java)
            getter.invoke(null, key) as? String
        }.getOrNull()
        value != null && value.isNotBlank()
    }
    if (hasMiuiProperty) return true
    return false
}
