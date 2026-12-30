package com.local.touchassistant

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * 桌面图标开关：桌面入口做成 activity-alias（.ui.Launcher），
 * 关掉 alias 就等于「隐身」——应用从桌面/抽屉里消失，但进程、悬浮球、通知都还在。
 * 想恢复：点常驻通知（它的点按就是打开设置页）。
 */
object LauncherIcon {

    private const val ALIAS = "com.local.touchassistant.ui.Launcher"

    fun apply(context: Context, hidden: Boolean) {
        val state = if (hidden) PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        else PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        runCatching {
            context.packageManager.setComponentEnabledSetting(
                ComponentName(context.packageName, ALIAS), state, PackageManager.DONT_KILL_APP
            )
        }
    }
}
