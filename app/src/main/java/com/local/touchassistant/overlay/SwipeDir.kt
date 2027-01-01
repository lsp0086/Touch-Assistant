package com.local.touchassistant.overlay

/** 从球上快速划出去的方向（手指的移动方向） */
enum class SwipeDir {
    UP,
    DOWN,
    LEFT,
    RIGHT;

    val label: String
        get() = when (this) {
            UP -> "上滑"
            DOWN -> "下滑"
            LEFT -> "左滑"
            RIGHT -> "右滑"
        }
}
