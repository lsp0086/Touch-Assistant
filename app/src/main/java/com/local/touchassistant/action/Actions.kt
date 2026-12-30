package com.local.touchassistant.action

import android.accessibilityservice.AccessibilityService
import android.app.NotificationManager
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.ViewConfiguration
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import com.local.touchassistant.core.Config
import com.local.touchassistant.core.ShizukuBridge
import com.local.touchassistant.ui.SettingsActivity

/**
 * 动作执行器。所有需要前置权限的动作都在这里统一降级成「打开对应系统设置页 + 提示」，
 * 不再像原版那样散落在 33 个 if 分支里各写一遍。
 */
object Actions {

    private const val PREF_STATE = "runtime_state"
    private const val KEY_BRIGHTNESS_PREV = "brightness_prev"

    private val main = Handler(Looper.getMainLooper())
    private var torchOn = false

    fun run(service: AccessibilityService, cfg: Config, id: ActionId) {
        try {
            when (id) {
                ActionId.NONE, ActionId.OPEN_MENU, ActionId.FAVORITES_PANEL -> Unit

                ActionId.HOME -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                ActionId.BACK -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                ActionId.RECENTS -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
                ActionId.NOTIFICATIONS ->
                    service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
                ActionId.QUICK_SETTINGS ->
                    service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS)
                ActionId.POWER_MENU ->
                    service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_POWER_DIALOG)
                ActionId.LOCK_SCREEN ->
                    service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
                ActionId.SPLIT_SCREEN ->
                    service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN)

                ActionId.PREVIOUS_APP -> {
                    service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
                    main.postDelayed({
                        service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
                    }, (ViewConfiguration.getDoubleTapTimeout() * 0.8f).toLong())
                }

                ActionId.SCREENSHOT -> ScreenShotter.capture(service, cfg.screenshotMode)

                ActionId.KEYBOARD_SWITCH -> {
                    val imm = service.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                    imm?.showInputMethodPicker()
                }

                ActionId.SYNC_TOGGLE -> toggleSync(service)
                ActionId.AUTO_ROTATE -> toggleAutoRotate(service)
                ActionId.BRIGHTNESS -> toggleBrightness(service)
                ActionId.RING_MODE -> cycleRingerMode(service)
                ActionId.FLASHLIGHT -> toggleTorch(service)

                ActionId.WIFI -> {
                    val script = "v=\$(settings get global wifi_on); " +
                        "if [ \"\$v\" = \"1\" ]; then svc wifi disable; echo off; else svc wifi enable; echo on; fi"
                    if (!shizukuSwitch(service, script, "Wi-Fi 已打开", "Wi-Fi 已关闭")) {
                        openPanel(service, Settings.Panel.ACTION_WIFI, Settings.ACTION_WIFI_SETTINGS)
                    }
                }
                ActionId.AIRPLANE -> {
                    val script = "v=\$(settings get global airplane_mode_on); " +
                        "if [ \"\$v\" = \"1\" ]; then cmd connectivity airplane-mode disable; echo off; " +
                        "else cmd connectivity airplane-mode enable; echo on; fi"
                    if (!shizukuSwitch(service, script, "飞行模式已打开", "飞行模式已关闭")) {
                        openPanel(
                            service, Settings.Panel.ACTION_INTERNET_CONNECTIVITY,
                            Settings.ACTION_AIRPLANE_MODE_SETTINGS
                        )
                    }
                }
                ActionId.MOBILE_DATA -> {
                    val script = "v=\$(settings get global mobile_data); " +
                        "if [ \"\$v\" = \"1\" ]; then svc data disable; echo off; else svc data enable; echo on; fi"
                    if (!shizukuSwitch(service, script, "移动数据已打开", "移动数据已关闭")) {
                        openPanel(
                            service, Settings.Panel.ACTION_INTERNET_CONNECTIVITY,
                            Settings.ACTION_DATA_ROAMING_SETTINGS
                        )
                    }
                }
                ActionId.NIGHT_MODE -> {
                    val script = "v=\$(cmd uimode night); case \"\$v\" in *yes*) cmd uimode night no; echo off;; " +
                        "*) cmd uimode night yes; echo on;; esac"
                    if (!shizukuSwitch(service, script, "已切到深色", "已切到浅色")) {
                        toast(service, "夜间模式需要 Shizuku（可用快捷设置里的深色主题）")
                    }
                }
                ActionId.CLEAN_BG -> {
                    if (!shizukuSwitch(service, "am kill-all", "已清理后台", "已清理后台")) {
                        toast(service, "清理后台需要 Shizuku")
                    }
                }
                ActionId.FORCE_STOP -> forceStopForeground(service)
                ActionId.LOCATION -> open(service, Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                ActionId.BLUETOOTH -> open(service, Intent(Settings.ACTION_BLUETOOTH_SETTINGS))

                ActionId.OPEN_APP -> open(service, Intent(service, SettingsActivity::class.java))

                ActionId.VOLUME_PANEL -> withAudio(service) {
                    it.adjustStreamVolume(
                        AudioManager.STREAM_MUSIC, AudioManager.ADJUST_SAME, AudioManager.FLAG_SHOW_UI
                    )
                }
                ActionId.VOLUME_UP -> withAudio(service) {
                    it.adjustStreamVolume(
                        AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI
                    )
                }
                ActionId.VOLUME_DOWN -> withAudio(service) {
                    it.adjustStreamVolume(
                        AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI
                    )
                }
                ActionId.MUTE -> withAudio(service) {
                    it.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, 0)
                }
            }
        } catch (t: Throwable) {
            toast(service, "执行失败：${t.javaClass.simpleName}")
        }
    }

    // ---- Shizuku 直连动作 ----

    /** 有 Shizuku 就直接跑脚本（脚本自己读状态、切状态并回显 on/off），返回 false 表示走不了这条路 */
    private fun shizukuSwitch(
        service: AccessibilityService,
        script: String,
        whenOn: String,
        whenOff: String
    ): Boolean {
        if (!ShizukuBridge.ready()) return false
        ShizukuBridge.shellAsync(script) { r ->
            main.post {
                when {
                    !r.ok -> toast(service, "Shizuku 执行失败，可稍后重试")
                    r.out.contains("off") -> toast(service, whenOff)
                    r.out.contains("on") -> toast(service, whenOn)
                    else -> toast(service, whenOn)
                }
            }
        }
        return true
    }

    private fun forceStopForeground(service: AccessibilityService) {
        val pkg = runCatching { service.rootInActiveWindow?.packageName?.toString() }.getOrNull()
        if (pkg.isNullOrBlank()) {
            toast(service, "拿不到当前应用")
            return
        }
        if (pkg == service.packageName) {
            toast(service, "不能强停自己")
            return
        }
        if (!ShizukuBridge.ready()) {
            toast(service, "强停应用需要 Shizuku")
            return
        }
        ShizukuBridge.shellAsync("am force-stop '$pkg'") { r ->
            main.post { toast(service, if (r.ok) "已强停 $pkg" else "强停失败") }
        }
    }

    // ---- 单独动作实现 ----

    private fun toggleSync(service: AccessibilityService) {
        val now = ContentResolver.getMasterSyncAutomatically()
        ContentResolver.setMasterSyncAutomatically(!now)
        toast(service, if (now) "同步已关闭" else "同步已开启")
    }

    private fun toggleAutoRotate(service: AccessibilityService) {
        if (!Settings.System.canWrite(service)) {
            requestWriteSettings(service)
            return
        }
        val cr = service.contentResolver
        val cur = Settings.System.getInt(cr, Settings.System.ACCELEROMETER_ROTATION, 0)
        val next = if (cur == 1) 0 else 1
        Settings.System.putInt(cr, Settings.System.ACCELEROMETER_ROTATION, next)
        toast(service, if (next == 1) "自动旋转已开启" else "自动旋转已关闭")
    }

    private fun toggleBrightness(service: AccessibilityService) {
        if (!Settings.System.canWrite(service)) {
            requestWriteSettings(service)
            return
        }
        val cr = service.contentResolver
        val prefs = service.getSharedPreferences(PREF_STATE, Context.MODE_PRIVATE)
        val current = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, 128)
        if (current >= 250) {
            val prev = prefs.getInt(KEY_BRIGHTNESS_PREV, 128).coerceIn(0, 255)
            Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, prev)
            toast(service, "亮度已还原")
        } else {
            // 记忆值落盘，进程被杀也不会丢（原版只存在内存里）
            prefs.edit().putInt(KEY_BRIGHTNESS_PREV, current).apply()
            Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, 255)
            toast(service, "已调到最高亮度")
        }
    }

    private fun cycleRingerMode(service: AccessibilityService) {
        val nm = service.getSystemService(NotificationManager::class.java)
        if (!nm.isNotificationPolicyAccessGranted) {
            open(service, Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            toast(service, "请先授予「勿扰访问权限」")
            return
        }
        val am = service.getSystemService(AudioManager::class.java) ?: return
        val next = when (am.ringerMode) {
            AudioManager.RINGER_MODE_NORMAL -> AudioManager.RINGER_MODE_VIBRATE
            AudioManager.RINGER_MODE_VIBRATE -> AudioManager.RINGER_MODE_SILENT
            else -> AudioManager.RINGER_MODE_NORMAL
        }
        am.ringerMode = next
        val label = when (next) {
            AudioManager.RINGER_MODE_NORMAL -> "响铃"
            AudioManager.RINGER_MODE_VIBRATE -> "振动"
            else -> "静音"
        }
        toast(service, "已切到$label")
    }

    private fun toggleTorch(service: AccessibilityService) {
        val cm = service.getSystemService(CameraManager::class.java) ?: return
        val id = cm.cameraIdList.firstOrNull { camId ->
            runCatching {
                cm.getCameraCharacteristics(camId)
                    .get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE)
            }.getOrNull() == true
        } ?: run {
            toast(service, "设备没有闪光灯")
            return
        }
        val target = !torchOn
        runCatching {
            cm.setTorchMode(id, target)
            torchOn = target
        }.onFailure { toast(service, "手电筒被占用") }
    }

    private fun withAudio(service: AccessibilityService, block: (AudioManager) -> Unit) {
        val am = service.getSystemService(AudioManager::class.java)
        if (am == null) {
            toast(service, "拿不到 AudioManager")
            return
        }
        block(am)
    }

    private fun requestWriteSettings(service: AccessibilityService) {
        open(
            service,
            Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, android.net.Uri.parse("package:" + service.packageName))
        )
        toast(service, "请允许「修改系统设置」")
    }

    private fun openPanel(service: AccessibilityService, panelAction: String, fallback: String) {
        val ok = open(service, Intent(panelAction).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        if (!ok) open(service, Intent(fallback))
    }

    private fun open(service: AccessibilityService, intent: Intent): Boolean {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            service.startActivity(intent)
            true
        }.getOrElse {
            toast(service, "无法打开该系统页面")
            false
        }
    }

    fun toast(context: Context, text: String) {
        runCatching { Toast.makeText(context, text, Toast.LENGTH_SHORT).show() }
    }
}
