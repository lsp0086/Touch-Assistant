package com.local.touchassistant

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import com.local.touchassistant.core.ConfigStore
import com.local.touchassistant.core.ShizukuBridge

/**
 * 开机自启这一套东西的统一入口。
 *
 * 先把话说清楚：**无障碍服务没有任何 API 能被应用自己打开**，而悬浮球就是无障碍服务里的 overlay。
 * 所以"开机后球在不在"，最终取决于两件事：
 *   1. 系统记着「无障碍服务是开着的」——这是系统自己负责重启的，应用只能检测；
 *   2. 国产 ROM 的「自启动 / 后台弹出」白名单放行了本应用——这个只能人工去系统设置里勾，
 *      代码里能做的就是：把用户直接送到那个页面 + 把状态查清楚告诉他问题卡在哪一步。
 *
 * 这里做的是：开机（或升级）后把常驻守护拉起来、能自愈就用 Shizuku 把无障碍写回去，
 * 并给设置页提供一份"到底卡在哪一环"的诊断。
 */
object BootHelper {

    const val PREF = "boot_health"
    private const val KEY_LAST_BOOT_FLOW = "last_boot_flow_at"
    private const val KEY_LAST_RESULT = "last_boot_flow_result"

    /** 与 BootReceiver 完全一致的流程，设置页的"立即测试"也走这里 */
    fun runBootFlow(context: Context): String {
        val steps = StringBuilder()
        val cfg = ConfigStore.get(context).current

        // 1) 桌面入口状态对齐（升级/重启后包管理器的组件状态是持久化的，按配置再刷一次）
        runCatching { LauncherIcon.apply(context, cfg.hideLauncherIcon) }
            .onFailure { steps.append("图标状态: 失败 ") }

        if (!cfg.startOnBoot) {
            steps.append("已关闭「开机自启」，跳过")
            record(context, steps.toString())
            return steps.toString()
        }

        // 2) 常驻守护。Android 14 起后台启动 specialUse 的前台服务会被拒，所以要兜住异常，
        //    否则这一行抛出就会把后面的无障碍自愈一起带走（旧版"开机自启完全没效果"就是这个原因）
        val started = runCatching { KeepAliveService.start(context) }.isSuccess
        steps.append(if (started) "常驻守护: 已拉起; " else "常驻守护: 启动被系统拒绝; ")

        // 3) 无障碍自愈（需要 Shizuku）
        val component = context.packageName + "/" + FloatingService::class.java.name
        if (cfg.autoRecoverAccessibility) {
            val enabled = accessibilityEnabled(context)
            if (!enabled && ShizukuBridge.ready()) {
                val ok = runCatching { ShizukuBridge.reenableAccessibility(context, component) }.getOrDefault(false)
                steps.append(if (ok) "无障碍: 已用 Shizuku 写回; " else "无障碍: Shizuku 写回失败; ")
            } else {
                steps.append("无障碍: " + if (enabled) "本已开启; " else "未开启且 Shizuku 不可用; ")
            }
        }
        record(context, steps.toString())
        return steps.toString()
    }

    private fun record(context: Context, result: String) {
        runCatching {
            context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                .putLong(KEY_LAST_BOOT_FLOW, System.currentTimeMillis())
                .putString(KEY_LAST_RESULT, result)
                .apply()
        }
    }

    fun lastRun(context: Context): Pair<Long, String> {
        val p = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        return p.getLong(KEY_LAST_BOOT_FLOW, 0L) to (p.getString(KEY_LAST_RESULT, "") ?: "")
    }

    fun accessibilityEnabled(context: Context): Boolean {
        val pkg = context.packageName
        val raw = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        }.getOrNull().orEmpty()
        val on = runCatching {
            Settings.Secure.getInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED)
        }.getOrDefault(0) == 1
        // 系统里存的可能是全名 com.x/com.x.FloatingService，也可能是缩写 com.x/.FloatingService，
        // 直接字符串相等会漏判（旧版就是这样，明明开着却报"未开启"）
        val listed = raw.split(':').any { e ->
            val t = e.trim()
            t.startsWith("$pkg/") && t.endsWith(".FloatingService")
        }
        return on && listed
    }

    fun batteryOptimizationIgnored(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    /** 开机多久了（用来判断"这次开机到底有没有走过自启流程"） */
    fun uptimeText(): String {
        val ms = SystemClock.elapsedRealtime()
        val m = ms / 60000
        return if (m < 60) "开机 ${m} 分钟" else "开机 ${m / 60} 小时 ${m % 60} 分钟"
    }

    fun deviceText(): String = (Build.MANUFACTURER + " " + Build.MODEL).trim()

    /**
     * 各家的「自启动 / 后台启动」管理页。ROM 改来改去，找不到就退到应用详情页，
     * 让用户从"应用信息"里自己找（大多数 ROM 都在这页的右上角菜单里）。
     */
    private val AUTOSTART_PAGES = listOf(
        ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
        ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
        ComponentName("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"),
        ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
        ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"),
        ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
        ComponentName("com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
        ComponentName("com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity"),
        ComponentName("com.meizu.safe", "com.meizu.safe.permission.SmartBGActivity"),
        ComponentName("com.oneplus.security", "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity")
    )

    /** 打开 ROM 的自启动管理页；找不到就打开本应用的应用详情页 */
    fun openAutostartSettings(context: Context) {
        for (page in AUTOSTART_PAGES) {
            val intent = Intent().setComponent(page).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(intent) }.isSuccess) return
        }
        openAppDetails(context)
    }

    fun openAppDetails(context: Context) {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null)
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    fun openAccessibilitySettings(context: Context) {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }
}
