package com.local.touchassistant.ui

import android.content.Context
import android.graphics.drawable.GradientDrawable

const val BG_COLOR = 0xFFF4F4F7.toInt()
const val TEXT_COLOR = 0xFF17171A.toInt()
const val SUB_COLOR = 0xFF7C7C86.toInt()
const val ACCENT_COLOR = 0xFF4C8DFF.toInt()

internal fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

internal fun Context.roundedFill(color: Int, radiusDp: Int): GradientDrawable =
    GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(radiusDp).toFloat()
        setColor(color)
    }
