package com.local.touchassistant.overlay

import android.content.Context
import android.graphics.Rect
import android.view.WindowInsets
import android.view.WindowManager

/** 屏幕几何：一次性从 WindowMetrics 拿到真实边界和安全区，替代原版「10×10 探针窗口」那套偏移测量。 */
data class ScreenInfo(val bounds: Rect, val insets: android.graphics.Insets) {
    val usable: Rect
        get() = Rect(
            bounds.left + insets.left,
            bounds.top + insets.top,
            bounds.right - insets.right,
            bounds.bottom - insets.bottom
        )
}

object ScreenGeometry {
    fun current(context: Context): ScreenInfo {
        val wm = context.getSystemService(WindowManager::class.java)
        val metrics = wm.currentWindowMetrics
        val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
        )
        return ScreenInfo(Rect(metrics.bounds), insets)
    }
}

internal fun lerp(from: Float, to: Float, t: Float): Float = from + (to - from) * t
