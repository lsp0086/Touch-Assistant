package com.local.touchassistant

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 开机 / 应用更新后跑一遍自启流程（详细步骤见 BootHelper.runBootFlow）。
 *
 * 历史坑：旧版这里直接调用 KeepAliveService.start()，Android 14 起后台启动 specialUse 前台服务会抛
 * ForegroundServiceStartNotAllowedException，异常把后面的无障碍自愈整段带走，
 * 表现就是"开机自启完全没反应"。现在每一步都单独兜住，任何一步失败都不影响后面。
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED &&
            action != "android.intent.action.QUICKBOOT_POWERON" &&
            action != "com.htc.intent.action.QUICKBOOT_POWERON"
        ) return

        runCatching { BootHelper.runBootFlow(context) }
    }
}
