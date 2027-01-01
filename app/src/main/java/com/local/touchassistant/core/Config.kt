package com.local.touchassistant.core

import com.local.touchassistant.action.ActionId
import com.local.touchassistant.overlay.BallGlyph
import org.json.JSONArray
import org.json.JSONObject

enum class PanelKind { ACTIONS, FAVORITES }

enum class ScreenshotMode { SHARE, SAVE }

/**
 * 面板开合走哪条缓动曲线。开源项目里最常见的四种，默认第一种（Material 3 的强调曲线：
 * 弹出用"减速"、收起用"加速"，两头都不生硬）：
 *  - STANDARD：弹出 cubic-bezier(0.05,0.7,0.1,1)、收起 (0.3,0,0.8,0.15)，Material 官方推荐；
 *  - LINEAR：匀速，机械但可预期，调参时最好判断；
 *  - EASE_IN_OUT：慢入慢出（(0.42,0,0.58,1)），最"温和"的一种；
 *  - DECELERATE：快入慢停（(0,0,0.2,1)），一出现就有速度、慢慢停住，iOS 弹层那种手感。
 */
enum class PanelAnimCurve(val label: String) {
    STANDARD("标准 · Material 强调"),
    LINEAR("线性 · 匀速"),
    EASE_IN_OUT("慢入慢出"),
    DECELERATE("快入慢停"),
}

/**
 * 全部可配置项的唯一数据源。不可变对象，改配置走 [Config.copy]，避免原版那种 40 多个 static 字段
 * 到处手工同步的问题。
 */
data class Config(
    val enabled: Boolean = true,
    val ballSizeDp: Int = 48,
    val panelSizeDp: Int = 200,
    /** 悬浮球固定是圆形，图标样式决定球面长什么样 */
    val glyph: BallGlyph = BallGlyph.RINGS,
    /** 用户导入的图标文件（SVG / PNG / JPG），存在应用私有目录里；配合 [glyph] = CUSTOM 使用 */
    val customGlyphPath: String? = null,
    /** 球底色：0 表示跟随图标样式自带的颜色，否则用它覆盖 */
    val ballColor: Int = 0,
    val dimWhenIdle: Boolean = true,
    /** 闲置时的球体不透明度（0-255，可调；原来写死 170，用户没法改） */
    val idleAlpha: Int = 170,
    /** 闲置后如果球贴在左右边缘，就只留一半在屏幕里（iOS 悬浮球那种） */
    val halfHideOnIdle: Boolean = true,
    /** 多久没操作算闲置 */
    val halfHideDelayMs: Int = 2400,
    val panelColor: Int = 0xFF1C1C1E.toInt(),
    val iconColor: Int = 0xFFFFFFFF.toInt(),
    val accentColor: Int = 0xFF4C8DFF.toInt(),
    val animMs: Int = 240,
    /** 开合动画曲线（见 [PanelAnimCurve]） */
    val panelAnimCurve: PanelAnimCurve = PanelAnimCurve.STANDARD,
    val singleTap: ActionId = ActionId.OPEN_MENU,
    /**
     * 单击先只弹一个小按钮（画的就是 [singleTap] 的动作图标），再点这个小按钮才真正执行 ——
     * 默认开。目的是让"误触一下球"不会直接把面板顶出来；关掉就退回幂等的一次点击直接执行。
     * 小按钮出现期间点击仍然照常记入双击/长按判定。
     */
    val tapShowsMiniButton: Boolean = true,
    val doubleTap: ActionId = ActionId.NONE,
    val longPress: ActionId = ActionId.NONE,
    /** 四个方向的滑动（默认都不绑；绑了就是"快速滑一下触发动作，球回原位不吸附"） */
    val swipeUp: ActionId = ActionId.NONE,
    val swipeDown: ActionId = ActionId.NONE,
    val swipeLeft: ActionId = ActionId.NONE,
    val swipeRight: ActionId = ActionId.NONE,
    val menu: List<ActionId> = DEFAULT_MENU,
    /** 9 个收藏位，存包名；下标 4 保留给"返回"，不参与收藏 */
    val favorites: List<String> = List(9) { "" },
    val collapseBeforeAction: Boolean = true,
    val keepAlive: Boolean = false,
    /** 开机/应用更新后自动把常驻守护拉起来（GKD 那种自启） */
    val startOnBoot: Boolean = true,
    /** 从桌面/抽屉里隐藏图标（关掉 launcher alias），恢复入口是常驻通知 */
    val hideLauncherIcon: Boolean = false,
    /** 无障碍被系统关掉后，用 Shizuku 自动写回 enabled_accessibility_services */
    val autoRecoverAccessibility: Boolean = true,
    val screenshotMode: ScreenshotMode = ScreenshotMode.SHARE,
    /**
     * 给悬浮层打 FLAG_SECURE：系统截图 / 长截图 / 录屏都拍不到它。
     * 代价是部分 ROM 连截屏本身都会失败（AOSP 33 实测 adb screencap 报错），所以默认关闭。
     */
    val secureFromCapture: Boolean = false,
    /** 检测到系统截图/长截图时临时把球撤掉（比 FLAG_SECURE 干净，截图不会出现黑块） */
    val hideOnScreenshot: Boolean = false,
    /** 撤掉多久再回来 */
    val screenshotHideMs: Int = 8000,
    /** takeScreenshot 不可用时是否退回系统截屏（会弹系统截图界面，且可能把球拍进去） */
    val screenshotFallbackToSystem: Boolean = false,
    /** 全屏（状态栏被隐藏）时自动隐藏悬浮球 */
    val autoHideFullscreen: Boolean = false,
    /** 这些应用在前台时自动隐藏悬浮球 */
    val hideInApps: List<String> = emptyList(),
    /** 被隐藏后，从屏幕左右边缘向内滑动可以把球唤回来（手势导航下会被返回手势抢走） */
    val summonByEdge: Boolean = true,
    /** 被隐藏后，双击音量上键把球唤回来（全屏游戏里也管用） */
    val summonByVolumeKeys: Boolean = true,
    /** 悬浮球位置，0~1 的比例，跟着屏幕尺寸走 */
    val ballX: Float = 1f,
    val ballY: Float = 0.33f
) {

    fun sanitized(): Config {
        val fixedMenu = when {
            menu.size == 9 -> menu
            menu.size > 9 -> menu.take(9)
            else -> menu + List(9 - menu.size) { ActionId.NONE }
        }
        val fixedFav = when {
            favorites.size == 9 -> favorites
            favorites.size > 9 -> favorites.take(9)
            else -> favorites + List(9 - favorites.size) { "" }
        }
        return copy(
            ballSizeDp = ballSizeDp.coerceIn(36, 72),
            panelSizeDp = panelSizeDp.coerceIn(120, 300),
            animMs = animMs.coerceIn(0, 600),
            halfHideDelayMs = halfHideDelayMs.coerceIn(800, 8000),
            menu = fixedMenu,
            favorites = fixedFav.mapIndexed { i, s -> if (i == 4) "" else s },
            hideInApps = hideInApps.distinct().filter { it.isNotEmpty() },
            ballX = ballX.coerceIn(0f, 1f),
            ballY = ballY.coerceIn(0f, 1f)
        )
    }

    fun actionAt(panel: PanelKind, index: Int): ActionId = when (panel) {
        PanelKind.ACTIONS -> menu.getOrElse(index) { ActionId.NONE }
        PanelKind.FAVORITES -> if (index == 4) ActionId.BACK else ActionId.NONE
    }

    fun favoritePackageAt(index: Int): String? =
        favorites.getOrNull(index)?.takeIf { it.isNotEmpty() }

    fun isCellEmpty(panel: PanelKind, index: Int): Boolean = when (panel) {
        PanelKind.ACTIONS -> menu.getOrNull(index) == null || menu[index] == ActionId.NONE
        PanelKind.FAVORITES -> index != 4 && favoritePackageAt(index) == null
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("enabled", enabled)
        put("ballSizeDp", ballSizeDp)
        put("panelSizeDp", panelSizeDp)
        put("glyph", glyph.name)
        put("customGlyphPath", customGlyphPath ?: "")
        put("ballColor", ballColor)
        put("dimWhenIdle", dimWhenIdle)
        put("idleAlpha", idleAlpha)
        put("halfHideOnIdle", halfHideOnIdle)
        put("halfHideDelayMs", halfHideDelayMs)
        put("panelColor", panelColor)
        put("iconColor", iconColor)
        put("accentColor", accentColor)
        put("animMs", animMs)
        put("panelAnimCurve", panelAnimCurve.name)
        put("singleTap", singleTap.name)
        put("tapShowsMiniButton", tapShowsMiniButton)
        put("doubleTap", doubleTap.name)
        put("longPress", longPress.name)
        put("swipeUp", swipeUp.name)
        put("swipeDown", swipeDown.name)
        put("swipeLeft", swipeLeft.name)
        put("swipeRight", swipeRight.name)
        put("menu", JSONArray(menu.map { it.name }))
        put("favorites", JSONArray(favorites))
        put("collapseBeforeAction", collapseBeforeAction)
        put("keepAlive", keepAlive)
        put("startOnBoot", startOnBoot)
        put("hideLauncherIcon", hideLauncherIcon)
        put("autoRecoverAccessibility", autoRecoverAccessibility)
        put("screenshotMode", screenshotMode.name)
        put("secureFromCapture", secureFromCapture)
        put("hideOnScreenshot", hideOnScreenshot)
        put("screenshotHideMs", screenshotHideMs)
        put("screenshotFallbackToSystem", screenshotFallbackToSystem)
        put("autoHideFullscreen", autoHideFullscreen)
        put("hideInApps", JSONArray(hideInApps))
        put("summonByEdge", summonByEdge)
        put("summonByVolumeKeys", summonByVolumeKeys)
        put("ballX", ballX.toDouble())
        put("ballY", ballY.toDouble())
    }

    companion object {
        val DEFAULT_MENU: List<ActionId> = listOf(
            ActionId.VOLUME_PANEL, ActionId.SCREENSHOT, ActionId.FAVORITES_PANEL,
            ActionId.LOCK_SCREEN, ActionId.NONE, ActionId.BRIGHTNESS,
            ActionId.BACK, ActionId.HOME, ActionId.RECENTS
        )

        fun fromJson(o: JSONObject): Config {
            fun action(key: String, fallback: ActionId) =
                runCatching { ActionId.valueOf(o.optString(key, fallback.name)) }.getOrDefault(fallback)

            fun list(key: String): List<String> {
                val arr = o.optJSONArray(key) ?: return emptyList()
                return (0 until arr.length()).map { arr.optString(it, "") }
            }

            val menuNames = list("menu")
            return Config(
                enabled = o.optBoolean("enabled", true),
                ballSizeDp = o.optInt("ballSizeDp", 48),
                panelSizeDp = o.optInt("panelSizeDp", 200),
                glyph = BallGlyph.of(o.optString("glyph", BallGlyph.RINGS.name)),
                customGlyphPath = o.optString("customGlyphPath", "").ifEmpty { null },
                ballColor = o.optInt("ballColor", 0),
                dimWhenIdle = o.optBoolean("dimWhenIdle", true),
                idleAlpha = o.optInt("idleAlpha", 170).coerceIn(30, 255),
                halfHideOnIdle = o.optBoolean("halfHideOnIdle", true),
                halfHideDelayMs = o.optInt("halfHideDelayMs", 2400),
                panelColor = o.optInt("panelColor", 0xFF1C1C1E.toInt()),
                iconColor = o.optInt("iconColor", 0xFFFFFFFF.toInt()),
                accentColor = o.optInt("accentColor", 0xFF4C8DFF.toInt()),
                animMs = o.optInt("animMs", 240),
                panelAnimCurve = runCatching {
                    PanelAnimCurve.valueOf(o.optString("panelAnimCurve", "STANDARD"))
                }.getOrDefault(PanelAnimCurve.STANDARD),
                singleTap = action("singleTap", ActionId.OPEN_MENU),
                tapShowsMiniButton = o.optBoolean("tapShowsMiniButton", true),
                doubleTap = action("doubleTap", ActionId.NONE),
                longPress = action("longPress", ActionId.NONE),
                swipeUp = action("swipeUp", ActionId.NONE),
                swipeDown = action("swipeDown", ActionId.NONE),
                swipeLeft = action("swipeLeft", ActionId.NONE),
                swipeRight = action("swipeRight", ActionId.NONE),
                menu = if (menuNames.isEmpty()) DEFAULT_MENU else menuNames.map {
                    runCatching { ActionId.valueOf(it) }.getOrDefault(ActionId.NONE)
                },
                favorites = list("favorites"),
                collapseBeforeAction = o.optBoolean("collapseBeforeAction", true),
                keepAlive = o.optBoolean("keepAlive", false),
                startOnBoot = o.optBoolean("startOnBoot", true),
                hideLauncherIcon = o.optBoolean("hideLauncherIcon", false),
                autoRecoverAccessibility = o.optBoolean("autoRecoverAccessibility", true),
                screenshotMode = runCatching { ScreenshotMode.valueOf(o.optString("screenshotMode", "SHARE")) }
                    .getOrDefault(ScreenshotMode.SHARE),
                secureFromCapture = o.optBoolean("secureFromCapture", false),
                hideOnScreenshot = o.optBoolean("hideOnScreenshot", false),
                screenshotHideMs = o.optInt("screenshotHideMs", 8000),
                screenshotFallbackToSystem = o.optBoolean("screenshotFallbackToSystem", false),
                autoHideFullscreen = o.optBoolean("autoHideFullscreen", false),
                hideInApps = list("hideInApps"),
                summonByEdge = o.optBoolean("summonByEdge", true),
                summonByVolumeKeys = o.optBoolean("summonByVolumeKeys", true),
                ballX = o.optDouble("ballX", 1.0).toFloat(),
                ballY = o.optDouble("ballY", 0.33).toFloat()
            ).sanitized()
        }
    }
}
