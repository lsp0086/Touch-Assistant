package com.local.touchassistant

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import com.local.touchassistant.core.Config
import com.local.touchassistant.core.ConfigStore
import com.local.touchassistant.core.ScreenshotWatcher
import com.local.touchassistant.overlay.OverlayHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * 无障碍服务：托住悬浮层、提供 performGlobalAction / 截图能力、在配置变化时重排窗口，
 * 另外负责「全屏或名单应用里自动隐藏悬浮球」的判断。
 */
class FloatingService : AccessibilityService() {

    private var host: OverlayHost? = null
    private var scope: CoroutineScope? = null
    private var lastConfig: Config? = null
    private var lastHideEval = 0L
    /** 上一次算出来的"是否全屏"，用来识别"这次是新进全屏" */
    private var lastFullscreen = false
    /** 系统截图/长截图监听（可选，默认关） */
    private var shotWatcher: ScreenshotWatcher? = null
    /** 只记包名，不读任何界面内容 */
    private var foregroundPackage: String? = null
    /** 用户刚手动唤出过球：本次前台应用不变期间不再自动隐藏 */
    private var manualOverride = false
    private val main = Handler(Looper.getMainLooper())

    /** 系统栏的显隐是渐进的，隐藏/恢复后再补一次判断，避免停在错误状态 */
    private val recheck = Runnable {
        lastHideEval = 0L
        evaluateAutoHide()
    }

    private val summonReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == OverlayHost.ACTION_SUMMON) host?.showBall()
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        // 允许接收按键事件（只用来识别"音量键双击唤出"，按键本身照常透传）
        runCatching {
            serviceInfo = serviceInfo.apply {
                flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
            }
        }
        val h = OverlayHost(this)
        host = h
        val store = ConfigStore.get(this)
        lastConfig = store.current
        // 桌面入口状态按配置对齐一次：升级/迁移后即使包管理器里还留着 DISABLED，这里也会把它 enable 回来
        runCatching { LauncherIcon.apply(this, store.current.hideLauncherIcon) }
        h.onManualSummon = { manualOverride = true }
        if (store.current.enabled) h.attach()
        runCatching {
            val filter = IntentFilter(OverlayHost.ACTION_SUMMON)
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(summonReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(summonReceiver, filter)
            }
        }

        // 常驻守护：前台通知 + 20s 自检，掉线可自愈
        if (store.current.keepAlive) KeepAliveService.start(this)

        // 服务刚起来时不会有窗口事件，主动判一次（比如服务是在游戏里被重新启用的）
        main.postDelayed(recheck, 600)

        scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob()).also { s ->
            s.launch {
                store.state.collectLatest { cfg -> applyConfig(cfg) }
            }
        }
    }

    private fun applyConfig(cfg: Config) {
        val h = host ?: return
        val prev = lastConfig
        lastConfig = cfg

        if (!cfg.enabled) {
            if (h.isAttached() || h.isHidden()) h.detach()
            return
        }
        if (!h.isAttached() && !h.isHidden()) h.attach()
        if (!h.isAttached() && !h.isHidden()) return

        val geometryChanged = prev == null ||
            prev.ballSizeDp != cfg.ballSizeDp ||
            prev.panelSizeDp != cfg.panelSizeDp ||
            prev.glyph != cfg.glyph
        // 早前漏了这两项：设置页拖「垂直位置 / 停靠边缘」只写进配置，球一动不动
        val positionChanged = prev != null &&
            (prev.ballX != cfg.ballX || prev.ballY != cfg.ballY)
        val idleTimingChanged = prev != null &&
            (prev.halfHideDelayMs != cfg.halfHideDelayMs || prev.halfHideOnIdle != cfg.halfHideOnIdle)
        when {
            geometryChanged -> h.refresh()
            positionChanged -> h.moveToConfigPosition()
            prev != null && prev.favorites != cfg.favorites -> {
                h.clearIconCache()
                h.invalidate()
            }
            else -> h.invalidate()
        }
        // 「隐藏延迟」改完要按新值重新计时，否则得等下一次摸球才生效
        if (idleTimingChanged) h.rescheduleIdle(cfg.halfHideOnIdle)

        syncShotWatcher(cfg)

        if (prev != null &&
            (prev.hideInApps != cfg.hideInApps ||
                prev.autoHideFullscreen != cfg.autoHideFullscreen ||
                prev.summonByEdge != cfg.summonByEdge)
        ) {
            evaluateAutoHide()
        }
    }

    /**
     * 截图监听：配置打开就注册（关闭就注销）。
     * 触发后把球临时撤掉几秒 —— 长截图是"先截一张、再进编辑界面拼接"，拼接时球已经不在了。
     */
    private fun syncShotWatcher(cfg: Config) {
        val want = cfg.hideOnScreenshot
        if (want && shotWatcher == null) {
            shotWatcher = ScreenshotWatcher(this) {
                val c = lastConfig ?: return@ScreenshotWatcher
                host?.hideTemporarily(c.screenshotHideMs.toLong())
            }.also { it.start() }
        } else if (!want && shotWatcher != null) {
            shotWatcher?.stop()
            shotWatcher = null
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val e = event ?: return
        // 只关心"换了窗口/换了前台应用"，不读取任何界面内容
        if (e.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            e.eventType != AccessibilityEvent.TYPE_WINDOWS_CHANGED
        ) {
            return
        }
        // 只有"换了界面/换了应用"才更新前台包名。TYPE_WINDOWS_CHANGED 里带的是**刚加进来的那个窗口**
        // 的包名（输入法、搜索浮层、系统对话框、游戏的悬浮广告都会来一发），拿它当"前台"会让
        // 隐藏判定在 hide/show 之间来回抖 —— 球刚藏起来就被放回去，看着就是"隐藏没生效"。
        if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            e.packageName?.toString()?.let {
                if (it != packageName) {
                    if (it != foregroundPackage) manualOverride = false
                    foregroundPackage = it
                }
            }
        }
        val cfg = lastConfig ?: return
        if (!cfg.autoHideFullscreen && cfg.hideInApps.isEmpty()) return
        evaluateAutoHide()
    }

    /**
     * 自动隐藏判断：名单里的应用在前台，或系统栏消失（全屏游戏/全屏视频）时把球摘掉。
     * 事件风暴用 350ms 去抖，避免每个窗口变化都来回摘挂一遍。
     */
    private fun evaluateAutoHide() {
        val h = host ?: return
        val cfg = ConfigStore.get(this).current
        if (!cfg.autoHideFullscreen && cfg.hideInApps.isEmpty()) {
            h.setAutoHidden(false)
            return
        }
        val now = SystemClock.uptimeMillis()
        if (now - lastHideEval < 350) return
        lastHideEval = now

        val fg = foregroundPackage ?: runCatching { rootInActiveWindow?.packageName?.toString() }.getOrNull()
        val inList = fg != null && fg != packageName && cfg.hideInApps.contains(fg)
        val fullscreen = cfg.autoHideFullscreen && !hasSystemBars()
        // 「手动唤出」只保证"当前这个界面里别再自动消失"。可一旦这次是真的**新进入**全屏
        // （系统栏从有到无），说明场景变了，手动唤出的豁免必须作废 —— 否则用户在游戏里用音量键
        // 叫出过一次球，之后整局游戏都不会再自动隐藏，看起来就是"全屏隐藏坏了"。
        if (fullscreen && !lastFullscreen) manualOverride = false
        lastFullscreen = fullscreen
        // 留着这一行：真机上"全屏没隐藏"只能靠它判断是判定没触发还是判定为 false
        android.util.Log.d("TAHIDE", "fg=$fg inList=$inList fullscreen=$fullscreen hidden=${h.isHidden()}")
        if (manualOverride) return
        h.setAutoHidden(inList || fullscreen)
        main.removeCallbacks(recheck)
        main.postDelayed(recheck, 1400)
    }

    /**
     * 状态栏/导航栏还都在 → 不是全屏。
     *
     * 不能只看"`windows` 里有没有 TYPE_SYSTEM"：进入全屏后，这个系统窗口在很多 ROM 上仍然留在列表里，
     * 只是高度变 0 —— 老写法于是永远判成"有系统栏"，全屏自动隐藏怎么都不触发。
     * 这里改成**只有真占着高度（> 1dp）才算系统栏**。
     */
    private fun hasSystemBars(): Boolean = runCatching {
        val minH = resources.displayMetrics.density.coerceAtLeast(1f)
        val r = android.graphics.Rect()
        windows.any { w ->
            if (w.type != AccessibilityWindowInfo.TYPE_SYSTEM) return@any false
            w.getBoundsInScreen(r)
            r.height() > minH
        }
    }.getOrDefault(true)


    /** 音量键双击唤出：手势导航时边缘滑动会被系统返回手势吃掉，这条路径不依赖任何屏幕边缘 */
    private var lastVolumeDownAt = 0L

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val cfg = lastConfig ?: return false
        if (!cfg.summonByVolumeKeys) return false
        val h = host ?: return false
        if (!h.isHidden()) return false
        if (event.keyCode != KeyEvent.KEYCODE_VOLUME_UP) return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            val now = SystemClock.uptimeMillis()
            if (now - lastVolumeDownAt < 600) {
                lastVolumeDownAt = 0L
                h.showBall()
            } else {
                lastVolumeDownAt = now
            }
        }
        // 不消费按键，音量调节照旧
        return false
    }

    override fun onInterrupt() = Unit

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        host?.refresh()
        evaluateAutoHide()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        shutdown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        shutdown()
        super.onDestroy()
    }

    private fun shutdown() {
        main.removeCallbacksAndMessages(null)
        scope?.cancel()
        scope = null
        runCatching { shotWatcher?.stop() }
        shotWatcher = null
        runCatching { unregisterReceiver(summonReceiver) }
        host?.detach()
        host = null
    }
}
