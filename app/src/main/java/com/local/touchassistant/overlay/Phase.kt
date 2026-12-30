package com.local.touchassistant.overlay

import com.local.touchassistant.core.PanelKind

/**
 * 显式阶段机。任何时刻只有 [Phase] 一个字段表示"现在是什么状态"，
 * 动画只是 Collapsed→Opening→Open→Closing→Collapsed 的过渡，中断时直接归一化，
 * 不会像原版 13 个 int 状态那样卡在中间态。
 */
sealed interface Phase {

    val isOpenish: Boolean
        get() = this is Opening || this is Open

    val panelKind: PanelKind?
        get() = when (this) {
            is Opening -> kind
            is Open -> kind
            is Closing -> kind
            else -> null
        }

    data object Collapsed : Phase
    data object Dragging : Phase
    data object Snapping : Phase
    data class Opening(val kind: PanelKind) : Phase
    data class Open(val kind: PanelKind) : Phase
    data class Closing(val kind: PanelKind) : Phase
}
