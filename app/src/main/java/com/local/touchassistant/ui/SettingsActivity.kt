package com.local.touchassistant.ui

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.PowerManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import com.local.touchassistant.BootHelper
import com.local.touchassistant.KeepAliveService
import com.local.touchassistant.LauncherIcon
import com.local.touchassistant.core.Config
import com.local.touchassistant.core.ConfigStore
import com.local.touchassistant.core.PanelAnimCurve
import com.local.touchassistant.core.ScreenshotMode
import com.local.touchassistant.core.ShizukuBridge
import com.local.touchassistant.overlay.BallGlyph
import rikka.shizuku.Shizuku
import android.widget.Toast

/**
 * 设置页：整屏用代码拼装，没有 XML、没有 ViewPager、没有 Fragment。
 * 所有改动都写进同一个 [ConfigStore]，悬浮层自己订阅变化后重排。
 */
class SettingsActivity : AppCompatActivity() {

    private val REQ_SHIZUKU = 4242
    private val REQ_GLYPH = 4243

    private lateinit var store: ConfigStore
    private lateinit var container: LinearLayout
    private var currentCard: LinearLayout? = null
    private val refreshers = mutableListOf<() -> Unit>()

    /** 分页：页名 → 这一页的所有 View（页标题 + 卡片），切页就是整组显隐 */
    private val pages = LinkedHashMap<String, MutableList<android.view.View>>()
    private val tabViews = LinkedHashMap<String, TextView>()
    private lateinit var contentScroll: ScrollView
    private var currentTab: String? = null

    private val shizukuListener = Shizuku.OnRequestPermissionResultListener { code, result ->
        if (code == REQ_SHIZUKU) {
            Toast.makeText(
                this,
                if (result == PackageManager.PERMISSION_GRANTED) "Shizuku 已授权" else "Shizuku 授权被拒绝",
                Toast.LENGTH_SHORT
            ).show()
            refreshAll()
        }
    }

    /** Shizuku 服务起来/挂掉时立刻刷新状态，不用杀进程重进 */
    private val binderReceived = Shizuku.OnBinderReceivedListener { refreshAll() }
    private val binderDead = Shizuku.OnBinderDeadListener { refreshAll() }

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private val MP = ViewGroup.LayoutParams.MATCH_PARENT
    private val WC = ViewGroup.LayoutParams.WRAP_CONTENT

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = ConfigStore.get(this)

        container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG_COLOR)
            setPadding(dp(16), dp(4), dp(16), dp(48))
        }
        val scroll = ScrollView(this).apply {
            setBackgroundColor(BG_COLOR)
            isFillViewport = true
            id = android.view.View.generateViewId()
        }
        contentScroll = scroll
        scroll.addView(container, ViewGroup.LayoutParams(MP, WC))

        // 设置项已经多到一屏放不下：顶部固定一条横向分页（Tab），每页只显示相关卡片，
        // 页面本身仍然是一个 ScrollView，所以某一页（比如 9 格菜单）长了也能滚
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG_COLOR)
        }
        root.addView(headerBar(), LinearLayout.LayoutParams(MP, WC))
        root.addView(tabBar(), LinearLayout.LayoutParams(MP, WC))
        root.addView(scroll, LinearLayout.LayoutParams(MP, 0, 1f))
        setContentView(root)

        runCatching { Shizuku.addRequestPermissionResultListener(shizukuListener) }
        runCatching { Shizuku.addBinderReceivedListenerSticky(binderReceived, mainHandler) }
        runCatching { Shizuku.addBinderDeadListener(binderDead, mainHandler) }

        buildSections()
        buildTabs()
        refreshAll()
    }

    override fun onResume() {
        super.onResume()
        refreshAll()
    }

    // ---------------- 结构 ----------------

    private fun buildSections() {
        addCard("权限", "权限") {
            clickRow("无障碍服务", { if (isAccessibilityOn()) "已开启" else "未开启 · 点这里去开启" }) {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
            clickRow("通知权限", { if (notificationsAllowed()) "已允许" else "未允许 · 点这里授权" }) {
                requestNotificationPermission()
            }
        }

        addCard("悬浮球", "悬浮球") {
            switchRow("显示悬浮球", get = { store.current.enabled }, set = { v ->
                store.update { it.copy(enabled = v) }
            })
            clickRow("单击", { store.current.singleTap.title }) {
                Pickers.action(this@SettingsActivity, store.current.singleTap) { id ->
                    applyPick({ "单击已设为「${store.current.singleTap.title}」" }) { it.copy(singleTap = id) }
                }
            }
            clickRow("双击", { store.current.doubleTap.title }) {
                Pickers.action(this@SettingsActivity, store.current.doubleTap) { id ->
                    applyPick({ "双击已设为「${store.current.doubleTap.title}」" }) { it.copy(doubleTap = id) }
                }
            }
            clickRow("长按", { store.current.longPress.title }) {
                Pickers.action(this@SettingsActivity, store.current.longPress) { id ->
                    applyPick({ "长按已设为「${store.current.longPress.title}」" }) { it.copy(longPress = id) }
                }
            }
            switchRow(
                "单击先弹小按钮",
                sub = "第一下只在球旁边弹出一个小快捷按钮，点它才展开面板；这一下照样计入单击/双击/长按",
                get = { store.current.tapShowsMiniButton },
                set = { v -> store.update { it.copy(tapShowsMiniButton = v) } }
            )
            clickRow("上滑", { store.current.swipeUp.title }) {
                Pickers.action(this@SettingsActivity, store.current.swipeUp) { id ->
                    applyPick({ "上滑已设为「${store.current.swipeUp.title}」" }) { it.copy(swipeUp = id) }
                }
            }
            clickRow("下滑", { store.current.swipeDown.title }) {
                Pickers.action(this@SettingsActivity, store.current.swipeDown) { id ->
                    applyPick({ "下滑已设为「${store.current.swipeDown.title}」" }) { it.copy(swipeDown = id) }
                }
            }
            clickRow("左滑", { store.current.swipeLeft.title }) {
                Pickers.action(this@SettingsActivity, store.current.swipeLeft) { id ->
                    applyPick({ "左滑已设为「${store.current.swipeLeft.title}」" }) { it.copy(swipeLeft = id) }
                }
            }
            clickRow("右滑", { store.current.swipeRight.title }) {
                Pickers.action(this@SettingsActivity, store.current.swipeRight) { id ->
                    applyPick({ "右滑已设为「${store.current.swipeRight.title}」" }) { it.copy(swipeRight = id) }
                }
            }
            seekRow("球的大小", 36, 72, 2, " dp", get = { store.current.ballSizeDp }) { v ->
                store.update { it.copy(ballSizeDp = v) }
            }
        }

        addCard("菜单", "菜单") {
            seekRow("面板大小", 140, 300, 10, " dp", get = { store.current.panelSizeDp }) { v ->
                store.update { it.copy(panelSizeDp = v) }
            }
            clickRow("开合动画曲线", { store.current.panelAnimCurve.label }) {
                val curves = PanelAnimCurve.entries
                Pickers.choice(
                    this@SettingsActivity,
                    "开合动画曲线",
                    curves.map { it.label },
                    curves.indexOf(store.current.panelAnimCurve)
                ) { which ->
                    val picked = curves[which]
                    applyPick({ "开合曲线已设为「${picked.label}」" }) { it.copy(panelAnimCurve = picked) }
                }
            }
            for (i in 0 until 9) {
                if (i == 4) {
                    clickRow("第 5 格（中心）", { "收起菜单 · 固定" }, onClick = null)
                } else {
                    clickRow("第 ${i + 1} 格", { store.current.menu.getOrElse(i) { com.local.touchassistant.action.ActionId.NONE }.title }) {
                        Pickers.action(
                            this@SettingsActivity,
                            store.current.menu.getOrElse(i) { com.local.touchassistant.action.ActionId.NONE }
                        ) { id ->
                            applyPick({ "第 ${i + 1} 格已设为「${store.current.menu.getOrElse(i) { com.local.touchassistant.action.ActionId.NONE }.title}」" }) { cfg ->
                                val list = cfg.menu.toMutableList()
                                list[i] = id
                                cfg.copy(menu = list)
                            }
                        }
                    }
                }
            }
            switchRow(
                "执行动作后自动收起",
                sub = "关闭时面板会保持展开，方便连续操作",
                get = { store.current.collapseBeforeAction },
                set = { v -> store.update { it.copy(collapseBeforeAction = v) } }
            )
        }

        addCard("收藏应用（第 5 格固定为返回）", "收藏") {
            for (i in 0 until 9) {
                if (i == 4) continue
                clickRow("收藏位 ${i + 1}", { Pickers.quickLabel(this@SettingsActivity, store.current.favorites.getOrNull(i)) }) {
                    Pickers.app(this@SettingsActivity, store.current.favorites.getOrNull(i)) { pkg ->
                        applyPick({ "收藏位 ${i + 1} 已设为「${Pickers.quickLabel(this@SettingsActivity, pkg)}」" }) { cfg ->
                            val list = cfg.favorites.toMutableList()
                            list[i] = pkg ?: ""
                            cfg.copy(favorites = list)
                        }
                    }
                }
            }
        }

        addCard("外观", "外观") {
            clickRow("图标", { store.current.glyph.label }) {
                Pickers.glyph(
                    this@SettingsActivity,
                    store.current.glyph,
                    store.current.customGlyphPath
                ) { g ->
                    applyPick({ "图标已换成「${store.current.glyph.label}」" }) { it.copy(glyph = g) }
                }
            }
            clickRow("导入自定义图标", {
                if (store.current.customGlyphPath == null) "支持 SVG / PNG / JPG · 点这里选文件"
                else "已导入 · 点这里换一个"
            }) { pickGlyphFile() }
            if (store.current.customGlyphPath != null) {
                clickRow("移除自定义图标", { "当前用的是导入的图标" }) {
                    applyPickRebuild({ "已移除自定义图标，回到内置图标" }) {
                        it.copy(glyph = BallGlyph.RINGS, customGlyphPath = null)
                    }
                    com.local.touchassistant.core.CustomGlyph.clear()
                }
            }
            clickRow("球底色", {
                if (store.current.ballColor == 0) "跟随图标（${colorLabel(store.current.glyph.baseColor)}）"
                else colorLabel(store.current.ballColor)
            }) {
                Pickers.color(
                    this@SettingsActivity,
                    if (store.current.ballColor == 0) store.current.glyph.baseColor else store.current.ballColor
                ) { c ->
                    applyPickRebuild({ "球底色已改为 ${colorLabel(store.current.ballColor)}" }) { it.copy(ballColor = c) }
                }
            }
            if (store.current.ballColor != 0) {
                clickRow("球底色恢复跟随图标", { "当前为自定义色" }) {
                    applyPickRebuild({ "球底色已恢复跟随图标" }) { it.copy(ballColor = 0) }
                }
            }
            clickRow("面板底色", { colorLabel(store.current.panelColor) }) {
                Pickers.color(this@SettingsActivity, store.current.panelColor) { c ->
                    applyPick({ "面板底色已改为 ${colorLabel(store.current.panelColor)}" }) { it.copy(panelColor = c) }
                }
            }
            clickRow("图标颜色", { colorLabel(store.current.iconColor) }) {
                Pickers.color(this@SettingsActivity, store.current.iconColor) { c ->
                    applyPick({ "图标颜色已改为 ${colorLabel(store.current.iconColor)}" }) { it.copy(iconColor = c) }
                }
            }
            clickRow("强调色", { colorLabel(store.current.accentColor) }) {
                Pickers.color(this@SettingsActivity, store.current.accentColor) { c ->
                    applyPick({ "强调色已改为 ${colorLabel(store.current.accentColor)}" }) { it.copy(accentColor = c) }
                }
            }
            switchRow("闲置时半透明", get = { store.current.dimWhenIdle }, set = { v ->
                store.update { it.copy(dimWhenIdle = v) }
            })
            seekRow("闲置不透明度", 30, 255, 5, " /255", get = { store.current.idleAlpha }) { v ->
                store.update { it.copy(idleAlpha = v) }
            }
            switchRow("闲置后贴边藏一半", get = { store.current.halfHideOnIdle }, set = { v ->
                store.update { it.copy(halfHideOnIdle = v) }
            })
            seekRow("隐藏延迟", 800, 8000, 200, " ms", get = { store.current.halfHideDelayMs }) { v ->
                store.update { it.copy(halfHideDelayMs = v) }
            }
            seekRow("动画时长", 0, 600, 20, " ms", get = { store.current.animMs }) { v ->
                store.update { it.copy(animMs = v) }
            }
        }

        addCard("位置", "外观") {
            // 左右不用选：松手后一律吸附到离得近的那一边（就近吸附），
            // 原来的「停靠边缘 靠左/靠右」和拖动后的吸附是两套规则，互相打架，直接删掉
            seekRow("垂直位置", 5, 95, 5, " %", get = { (store.current.ballY * 100).toInt() }) { v ->
                store.update { it.copy(ballY = v / 100f) }
            }
        }

        addCard("截图", "截图") {
            clickRow("截图后", { if (store.current.screenshotMode == ScreenshotMode.SHARE) "直接分享出去" else "只保存到相册" }) {
                applyPick({
                    when (store.current.screenshotMode) {
                        ScreenshotMode.SHARE -> "截图后会直接分享"
                        else -> "截图只保存到相册"
                    }
                }) {
                    it.copy(
                        screenshotMode = if (it.screenshotMode == ScreenshotMode.SHARE) ScreenshotMode.SAVE
                        else ScreenshotMode.SHARE
                    )
                }
            }
            switchRow(
                "系统截图时隐身",
                sub = "给悬浮层加不可截屏标记，系统的截图 / 长截图 / 录屏都拍不到它；但部分机型会因此连截屏本身都失败，遇到就关掉",
                get = { store.current.secureFromCapture },
                set = { v -> store.update { it.copy(secureFromCapture = v) } }
            )
            switchRow(
                "截图 / 长截图时自动藏球",
                sub = "检测到系统存了一张截图，就把球撤掉一会儿再回来。长截图是「先截一张、再进编辑界面拼接」，" +
                    "拼接时球已经不在了，所以长截图是干净的；比「系统截图时隐身」干净得多（不会出黑块）。" +
                    "需要允许读取相册里的截图。",
                get = { store.current.hideOnScreenshot },
                set = { v ->
                    store.update { it.copy(hideOnScreenshot = v) }
                    if (v) ensureImagePermission()
                }
            )
            seekRow("藏球时长", 2000, 20000, 1000, " ms", get = { store.current.screenshotHideMs }) { v ->
                store.update { it.copy(screenshotHideMs = v) }
            }
            switchRow(
                "截图失败时退回系统截图",
                sub = "会弹出系统截图预览界面，也可能把球拍进去，所以默认关闭",
                get = { store.current.screenshotFallbackToSystem },
                set = { v -> store.update { it.copy(screenshotFallbackToSystem = v) } }
            )
        }

        addCard("自动隐藏（全屏游戏防误触）", "自动隐藏") {
            switchRow(
                "全屏时自动隐藏",
                sub = "状态栏被隐藏（全屏游戏 / 全屏视频）时把球收起来",
                get = { store.current.autoHideFullscreen },
                set = { v -> store.update { it.copy(autoHideFullscreen = v) } }
            )
            switchRow(
                "边缘滑动唤出",
                sub = "隐藏后从屏幕左右边缘向内滑一下即可唤回；有通知权限时还会留一条可点的通知",
                get = { store.current.summonByEdge },
                set = { v -> store.update { it.copy(summonByEdge = v) } }
            )
            switchRow(
                "双击音量上键唤出",
                sub = "手势导航时边缘滑动容易被系统返回抢走，这条更稳；音量键本身照常生效",
                get = { store.current.summonByVolumeKeys },
                set = { v -> store.update { it.copy(summonByVolumeKeys = v) } }
            )
            for (pkg in store.current.hideInApps) {
                clickRow(Pickers.quickLabel(this@SettingsActivity, pkg), { "点一下可更换或移除" }) {
                    appOptions(pkg)
                }
            }
            if (store.current.hideInApps.isEmpty()) {
                textRow("下面可以加一批「这些应用在前台时自动隐藏」的名单，游戏一般加在这里。")
            }
            button("添加隐藏应用") {
                Pickers.app(this@SettingsActivity, null) { pkg ->
                    if (pkg != null) {
                        store.update { it.copy(hideInApps = it.hideInApps + pkg) }
                        recreateRows()
                        Toast.makeText(this@SettingsActivity, "已加入隐藏名单：${Pickers.quickLabel(this@SettingsActivity, pkg)}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        addCard("Shizuku（进阶，可选）", "高级") {
            clickRow("Shizuku 状态", { shizukuStatus() }) { onShizukuTap() }
            clickRow("诊断信息", { ShizukuBridge.diagnose(this) }) {
                Toast.makeText(this, ShizukuBridge.diagnose(this), Toast.LENGTH_LONG).show()
            }
            textRow(
                "授权后可以：直接开关 Wi-Fi / 移动数据 / 飞行模式 / 夜间模式、清理后台、强停当前应用，" +
                    "并在无障碍被系统关掉时自动恢复。不授权也能正常用，只是这些动作退回系统面板。"
            )
        }

        addCard("高级", "高级") {
            switchRow(
                "常驻通知保活",
                sub = "前台常驻通知 + 每 20s 自检无障碍是否还挂着，掉线会提示（能自愈就自愈）",
                get = { store.current.keepAlive },
                set = { v ->
                    store.update { it.copy(keepAlive = v) }
                    if (v) KeepAliveService.start(this@SettingsActivity)
                    else KeepAliveService.stop(this@SettingsActivity)
                }
            )
            switchRow(
                "无障碍自愈（需要 Shizuku）",
                sub = "无障碍服务被系统或省电策略关掉后，用 Shizuku 自动写回并重绑，不用手动去设置里点",
                get = { store.current.autoRecoverAccessibility },
                set = { v -> store.update { it.copy(autoRecoverAccessibility = v) } }
            )
            clickRow("忽略电池优化", { if (batteryIgnored()) "已忽略" else "未忽略 · 点这里设置" }) {
                requestIgnoreBattery()
            }
            button("立即自检一次") {
                KeepAliveService.start(this@SettingsActivity)
                Toast.makeText(this, "已触发一次自检", Toast.LENGTH_SHORT).show()
            }
            button("恢复默认设置") { confirmReset() }
        }

        addCard("开机自启", "高级") {
            switchRow(
                "开机自启",
                sub = "开机或应用更新后跑一遍自启流程：拉起常驻守护，Shizuku 可用时顺手把无障碍写回去",
                get = { store.current.startOnBoot },
                set = { v -> store.update { it.copy(startOnBoot = v) } }
            )
            clickRow("自启动检查", value = { bootSummary() }, onClick = { showBootDialog() })
            clickRow(
                "去系统里放行自启动",
                value = { "小米 / OPPO / vivo / 华为 / 荣耀的「自启动」页（找不到就退到应用信息页）" },
                onClick = { BootHelper.openAutostartSettings(this@SettingsActivity) }
            )
            textRow(
                "说清楚一件事：悬浮球长在无障碍服务里，而 Android 没有任何接口能让应用自己打开无障碍。" +
                    "系统记着它是开着的，开机后就会自己绑回来，这一步不需要我们做；" +
                    "国产 ROM 额外还会拦「自启动 / 后台弹出」，那个必须你去系统设置里手动放行一次，" +
                    "之后每次开机才会真的起来。"
            )
        }

        addCard("后台与入口", "高级") {
            textRow(
                "「后台任务里隐藏」已经固定生效：本应用不会出现在最近任务列表里（excludeFromRecents），" +
                    "切后台就干净消失，不需要开关。"
            )
            switchRow(
                "隐藏桌面图标（会把自己藏起来）",
                sub = "开了之后桌面和抽屉里都没有它了。找回方式：常驻通知点一下，或 系统设置 → 应用 → Touch Assistant → 打开",
                get = { store.current.hideLauncherIcon },
                set = { v -> setHideLauncherIcon(v) }
            )
            clickRow(
                "进不去的时候从这里回来",
                value = { "打开系统「应用信息」页，右上角还能直接启动本应用" },
                onClick = { BootHelper.openAppDetails(this@SettingsActivity) }
            )
        }

        addCard("说明", "说明") {
            textRow("悬浮层走无障碍 overlay 窗口，不需要「显示在其他应用上层」权限；服务不读取屏幕内容，只提供全局操作与截图能力。")
        }
    }

    // ---------------- 自启动 / 桌面入口 ----------------

    private fun bootSummary(): String {
        val (at, _) = BootHelper.lastRun(this)
        val acc = if (BootHelper.accessibilityEnabled(this)) "无障碍在跑" else "无障碍没开"
        val last = if (at == 0L) "还没跑过自启流程" else "上次自启流程 " + android.text.format.DateFormat
            .format("MM-dd HH:mm", at).toString()
        return "$acc · $last"
    }

    private fun showBootDialog() {
        val (at, result) = BootHelper.lastRun(this)
        val sb = StringBuilder()
        sb.append("机型：").append(BootHelper.deviceText()).append('\n')
        sb.append("系统：Android ").append(Build.VERSION.RELEASE)
            .append("（API ").append(Build.VERSION.SDK_INT).append("）\n")
        sb.append("本次").append(BootHelper.uptimeText()).append('\n')
        sb.append("无障碍服务：")
            .append(if (BootHelper.accessibilityEnabled(this)) "已开启（球应该在屏幕上）" else "未开启（球不可能出现）")
            .append('\n')
        sb.append("电池优化豁免：")
            .append(if (BootHelper.batteryOptimizationIgnored(this)) "已豁免" else "未豁免（部分 ROM 会冻结后台）")
            .append('\n')
        sb.append("自启流程上次执行：")
            .append(if (at == 0L) "从未执行（说明开机广播没进来，或开关是关的）"
            else android.text.format.DateFormat.format("MM-dd HH:mm:ss", at))
            .append('\n')
        if (result.isNotEmpty()) sb.append("上次结果：").append(result).append('\n')
        sb.append("\n常见卡点按顺序排：①「开机自启」开关是关的 → ②系统「自启动管理」没放行本应用 → ")
        sb.append("③系统把无障碍服务关了（设置 → 无障碍 里重新打开）→ ④后台被冻结（关掉电池优化）。")

        AlertDialog.Builder(this)
            .setTitle("自启动检查")
            .setMessage(sb.toString())
            .setPositiveButton("去放行自启动") { _, _ -> BootHelper.openAutostartSettings(this) }
            .setNeutralButton("现在跑一次") { _, _ ->
                val r = runCatching { BootHelper.runBootFlow(this) }.getOrDefault("执行失败")
                Toast.makeText(this, r, Toast.LENGTH_LONG).show()
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun setHideLauncherIcon(hide: Boolean) {
        if (!hide) {
            store.update { it.copy(hideLauncherIcon = false) }
            LauncherIcon.apply(this, false)
            Toast.makeText(this, "桌面图标已恢复", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("真的要从桌面藏起来？")
            .setMessage(
                "藏起来之后桌面和抽屉里都没有入口了。找回方式只有两个：\n" +
                    "· 点下面的常驻通知（会自动打开设置页）\n" +
                    "· 系统设置 → 应用 → Touch Assistant → 打开\n\n" +
                    "如果你只是不想让它在最近任务里出现，那个已经默认生效了，不用动这里。"
            )
            .setPositiveButton("藏起来") { _, _ ->
                store.update { it.copy(hideLauncherIcon = true) }
                LauncherIcon.apply(this, true)
                // 藏起来的同时把常驻通知拉起来，保证还有一个能点回来的入口
                runCatching { KeepAliveService.start(this) }
                Toast.makeText(this, "已隐藏，点常驻通知可以回来", Toast.LENGTH_LONG).show()
            }
            .setNegativeButton("算了", null)
            .show()
    }

    // ---------------- 自定义图标导入 ----------------

    private fun pickGlyphFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(
                Intent.EXTRA_MIME_TYPES,
                arrayOf("image/svg+xml", "image/*", "text/xml", "application/xml", "application/octet-stream")
            )
        }
        runCatching { startActivityForResult(intent, REQ_GLYPH) }
            .onFailure {
                Toast.makeText(this, "这台设备没有文件选择器", Toast.LENGTH_SHORT).show()
            }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_GLYPH) return
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return

        // 不管原来是什么格式，都复制进应用私有目录：重启后不依赖临时授权的 URI
        val name = runCatching {
            contentResolver.query(uri, null, null, null, null)?.use { c ->
                val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
            }
        }.getOrNull()
        val ext = name?.substringAfterLast('.', "")?.lowercase()?.takeIf { it.isNotEmpty() } ?: "bin"
        val target = java.io.File(filesDir, "glyph_custom.$ext")

        val ok = runCatching {
            contentResolver.openInputStream(uri)?.use { ins ->
                target.outputStream().use { out -> ins.copyTo(out) }
            } != null
        }.getOrDefault(false)
        if (!ok) {
            Toast.makeText(this, "读取这个文件失败", Toast.LENGTH_SHORT).show()
            return
        }

        com.local.touchassistant.core.CustomGlyph.clear()
        val bmp = com.local.touchassistant.core.CustomGlyph.load(target.absolutePath)
        if (bmp == null) {
            Toast.makeText(this, "这个文件不是有效的 SVG / 图片", Toast.LENGTH_LONG).show()
            runCatching { target.delete() }
            return
        }

        store.update { it.copy(glyph = BallGlyph.CUSTOM, customGlyphPath = target.absolutePath) }
        refreshRows()
        Toast.makeText(this, "已导入图标（${bmp.width}×${bmp.height}）", Toast.LENGTH_SHORT).show()
    }

    /** 行内容依赖条件（比如"有自定义图标才显示移除"），结构变了得重建整页 */
    private fun refreshRows() {
        val keep = currentTab
        container.removeAllViews()
        refreshers.clear()
        pages.clear()
        currentTab = null
        buildSections()
        // 重建后停在同一页，否则改一个色值就把人弹回第一页
        buildTabs(keep)
        refreshAll()
    }

    // ---------------- Shizuku / 常驻 ----------------

    private fun shizukuStatus(): String = when {
        !ShizukuBridge.installed(this) -> "未安装 · 点这里了解"
        !ShizukuBridge.alive() -> "未运行 · 先打开 Shizuku"
        !ShizukuBridge.permissionGranted() -> "未授权 · 点这里授权"
        else -> "已就绪 · 系统开关直连可用"
    }

    private fun onShizukuTap() {
        android.util.Log.i("TAShizuku", "tap: " + ShizukuBridge.diagnose(this))
        when {
            !ShizukuBridge.installed(this) -> {
                runCatching {
                    startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/"))
                    )
                }
                Toast.makeText(this, "需要先安装 Shizuku（应用商店或官网）", Toast.LENGTH_LONG).show()
            }
            !ShizukuBridge.alive() -> {
                val ok = ShizukuBridge.launch(this)
                if (!ok) Toast.makeText(this, "请先打开 Shizuku 并启动服务", Toast.LENGTH_SHORT).show()
            }
            !ShizukuBridge.permissionGranted() -> {
                val ok = ShizukuBridge.requestPermission(this, REQ_SHIZUKU)
                android.util.Log.i("TAShizuku", "requestPermission -> $ok")
                // 弹不出授权页（部分 ROM 拦后台启动）时，退回到打开 Shizuku 让用户手动授权
                if (!ok) ShizukuBridge.launch(this)
            }
            else -> Toast.makeText(this, "Shizuku 已就绪", Toast.LENGTH_SHORT).show()
        }
    }

    private fun batteryIgnored(): Boolean = runCatching {
        val pm = getSystemService(PowerManager::class.java)
        pm.isIgnoringBatteryOptimizations(packageName)
    }.getOrDefault(false)

    private fun requestIgnoreBattery() {
        val direct = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:$packageName")
        )
        val fallback = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        val ok = runCatching { startActivity(direct); true }.getOrElse {
            runCatching { startActivity(fallback); true }.getOrDefault(false)
        }
        if (!ok) Toast.makeText(this, "这台设备不支持直接跳转", Toast.LENGTH_SHORT).show()
        refreshAll()
    }

    private fun addHeader() {
        container.addView(TextView(this).apply {
            text = "Touch Assistant"
            textSize = 26f
            setTextColor(TEXT_COLOR)
            setTypeface(typeface, Typeface.BOLD)
        })
        container.addView(TextView(this).apply {
            text = "单窗口悬浮球 · 九宫格 · ${com.local.touchassistant.action.ActionId.entries.count { it != com.local.touchassistant.action.ActionId.NONE }} 个系统动作"
            textSize = 13f
            setTextColor(SUB_COLOR)
            setPadding(0, dp(6), 0, dp(4))
        })
    }

    private fun addCard(title: String, page: String = "其它", block: () -> Unit) {
        val group = pages.getOrPut(page) { mutableListOf() }
        val label = TextView(this).apply {
            text = title
            textSize = 13f
            setTextColor(SUB_COLOR)
            setPadding(dp(6), dp(14), dp(6), dp(8))
        }
        group += label
        container.addView(label)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedFill(Color.WHITE, 18)
            setPadding(dp(16), dp(6), dp(16), dp(6))
        }
        currentCard = card
        block()
        currentCard = null
        container.addView(card, LinearLayout.LayoutParams(MP, WC))
        group += card
    }

    // ---------------- 顶部横向分页 ----------------

    private fun headerBar(): android.view.View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG_COLOR)
            setPadding(dp(16), dp(18), dp(16), dp(6))
        }
        bar.addView(TextView(this).apply {
            text = "Touch Assistant"
            textSize = 22f
            setTextColor(TEXT_COLOR)
            setTypeface(typeface, Typeface.BOLD)
        })
        bar.addView(TextView(this).apply {
            text = "球 + 独立面板窗口 · 九宫格 · ${com.local.touchassistant.action.ActionId.entries.count { it != com.local.touchassistant.action.ActionId.NONE }} 个系统动作"
            textSize = 12f
            setTextColor(SUB_COLOR)
            setPadding(0, dp(4), 0, 0)
        })
        return bar
    }

    private fun tabBar(): android.view.View {
        val scroll = android.widget.HorizontalScrollView(this).apply {
            setBackgroundColor(BG_COLOR)
            isHorizontalScrollBarEnabled = false
            setPadding(dp(10), dp(6), dp(10), dp(10))
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        scroll.addView(row, ViewGroup.LayoutParams(WC, WC))
        tabRow = row
        return scroll
    }

    private var tabRow: LinearLayout? = null

    private fun buildTabs(prefer: String? = null) {
        val row = tabRow ?: return
        row.removeAllViews()
        tabViews.clear()
        for (name in pages.keys) {
            val chip = TextView(this).apply {
                text = name
                textSize = 12.5f
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(7), dp(12), dp(7))
                isClickable = true
                setOnClickListener { showTab(name) }
            }
            tabViews[name] = chip
            row.addView(chip, LinearLayout.LayoutParams(WC, WC).apply { setMargins(0, 0, dp(6), 0) })
        }
        showTab(prefer?.takeIf { pages.containsKey(it) } ?: pages.keys.firstOrNull() ?: "权限")
    }

    private fun showTab(name: String) {
        if (currentTab == name) return
        currentTab = name
        pages.forEach { (key, views) ->
            val visible = key == name
            views.forEach { it.visibility = if (visible) android.view.View.VISIBLE else android.view.View.GONE }
        }
        // 选中态：实心强调色药丸，未选中：浅灰药丸
        tabViews.forEach { (key, chip) ->
            val on = key == name
            chip.setTextColor(if (on) Color.WHITE else TEXT_COLOR)
            chip.background = roundedFill(if (on) ACCENT_COLOR else 0xFFEDEDF0.toInt(), 15)
        }
        tabViews[name]?.let { chip ->
            val bar = chip.parent?.parent as? android.widget.HorizontalScrollView
            bar?.post {
                val left = chip.left - (bar.width - chip.width) / 2
                bar.smoothScrollTo(left.coerceAtLeast(0), 0)
            }
        }
        contentScroll.scrollTo(0, 0)
        // 兜底：GONE 之后如果这一页有需要重新测量的行（滑杆），刷一遍数值
        refreshAll()
    }

    private fun addRow(view: android.view.View) {
        currentCard?.addView(view, LinearLayout.LayoutParams(MP, WC))
    }

    // ---------------- 行组件 ----------------

    private fun clickRow(title: String, value: () -> String, onClick: (() -> Unit)?) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(13), 0, dp(13))
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(this).apply {
            text = title
            textSize = 15f
            setTextColor(TEXT_COLOR)
        })
        val valueView = TextView(this).apply {
            textSize = 13f
            setTextColor(SUB_COLOR)
            setPadding(0, dp(2), 0, 0)
        }
        texts.addView(valueView)
        row.addView(texts, LinearLayout.LayoutParams(0, WC, 1f))
        if (onClick != null) {
            // 右侧一个「›」：让人一眼看出这行是能点开选东西的（原来整行光秃秃，点了才知道）
            row.addView(TextView(this).apply {
                text = "›"
                textSize = 20f
                setTextColor(0xFFB0B0B8.toInt())
                setPadding(dp(8), 0, 0, 0)
            })
            row.isClickable = true
            row.setOnClickListener { onClick() }
        }
        addRow(row)
        refreshers += { valueView.text = value() }
    }

    private fun textRow(text: String) {
        addRow(TextView(this).apply {
            this.text = text
            textSize = 13f
            setTextColor(SUB_COLOR)
            setPadding(0, dp(12), 0, dp(12))
            setLineSpacing(dp(3).toFloat(), 1f)
        })
    }

    private fun switchRow(title: String, sub: String? = null, get: () -> Boolean, set: (Boolean) -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(9), 0, dp(9))
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(this).apply {
            text = title
            textSize = 15f
            setTextColor(TEXT_COLOR)
        })
        if (sub != null) {
            texts.addView(TextView(this).apply {
                text = sub
                textSize = 12f
                setTextColor(SUB_COLOR)
                setPadding(0, dp(3), 0, 0)
            })
        }
        val toggle = ToggleSwitch(this)
        toggle.isOn = get()
        row.addView(texts, LinearLayout.LayoutParams(0, WC, 1f))
        row.addView(toggle)
        toggle.onToggle = { checked ->
            if (get() != checked) set(checked)
        }
        addRow(row)
        refreshers += {
            val target = get()
            if (toggle.isOn != target) toggle.isOn = target
        }
    }

    private fun seekRow(
        title: String,
        min: Int,
        max: Int,
        step: Int,
        unit: String,
        get: () -> Int,
        onChange: (Int) -> Unit
    ) {
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(12), 0, dp(6))
        }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val valueView = TextView(this).apply { textSize = 13f; setTextColor(SUB_COLOR) }
        head.addView(TextView(this).apply {
            text = title
            textSize = 15f
            setTextColor(TEXT_COLOR)
        }, LinearLayout.LayoutParams(0, WC, 1f))
        head.addView(valueView)

        val steps = ((max - min) / step).coerceAtLeast(1)
        val bar = SeekBar(this).apply { this.max = steps }
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val v = (min + progress * step).coerceIn(min, max)
                valueView.text = "$v$unit"
                onChange(v)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
            // 松手时给一句反馈：滑杆本身没有"已保存"的观感，尤其是改了看不见的项（隐藏延迟）
            override fun onStopTrackingTouch(seekBar: SeekBar) {
                val v = (min + seekBar.progress * step).coerceIn(min, max)
                runCatching {
                    Toast.makeText(this@SettingsActivity, "$title 已设为 $v$unit", Toast.LENGTH_SHORT).show()
                }
            }
        })
        wrapper.addView(head)
        wrapper.addView(bar)
        addRow(wrapper)
        refreshers += {
            val v = get()
            valueView.text = "$v$unit"
            val progress = ((v - min) / step).coerceIn(0, steps)
            if (bar.progress != progress) bar.progress = progress
        }
    }

    private fun button(text: String, onClick: () -> Unit) {
        addRow(TextView(this).apply {
            this.text = text
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(ACCENT_COLOR)
            setPadding(0, dp(16), 0, dp(16))
            isClickable = true
            setOnClickListener { onClick() }
        })
    }

    private fun refreshAll() {
        refreshers.forEach { runCatching { it() } }
    }

    /**
     * 选完立刻生效 + 刷新整页数值 + 给一句 toast。
     * 原来改完只是写进配置，行上的文字要等下次进页面才变，用户看到的就是"改了没反应、也没提示"。
     */
    private fun applyPick(msg: () -> String, block: (com.local.touchassistant.core.Config) -> com.local.touchassistant.core.Config) {
        store.update(block)
        refreshAll()
        runCatching { Toast.makeText(this, msg(), Toast.LENGTH_SHORT).show() }
    }

    /** 同上，但这次改动会改变页面结构（例如"移除自定义图标"这类条件行），需要整页重建 */
    private fun applyPickRebuild(
        msg: () -> String,
        block: (com.local.touchassistant.core.Config) -> com.local.touchassistant.core.Config
    ) {
        store.update(block)
        refreshRows()
        runCatching { Toast.makeText(this, msg(), Toast.LENGTH_SHORT).show() }
    }

    // ---------------- 具体交互 ----------------

    /** 隐藏名单里某一项的「更换 / 移除」 */
    private fun appOptions(pkg: String) {
        AlertDialog.Builder(this)
            .setTitle(Pickers.quickLabel(this, pkg))
            .setItems(arrayOf("更换应用", "从名单移除")) { _, which ->
                when (which) {
                    0 -> Pickers.app(this, pkg) { newPkg ->
                        if (newPkg != null) {
                            store.update { cfg ->
                                cfg.copy(hideInApps = cfg.hideInApps.map { if (it == pkg) newPkg else it })
                            }
                            recreateRows()
                        }
                    }
                    else -> {
                        store.update { cfg -> cfg.copy(hideInApps = cfg.hideInApps - pkg) }
                        recreateRows()
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /** 隐藏名单的行是动态的，增删之后重建整页 */
    private fun recreateRows() {
        container.removeAllViews()
        refreshers.clear()
        currentCard = null
        buildSections()
        buildTabs()
        refreshAll()
    }

    override fun onDestroy() {
        runCatching { Shizuku.removeRequestPermissionResultListener(shizukuListener) }
        runCatching { Shizuku.removeBinderReceivedListener(binderReceived) }
        runCatching { Shizuku.removeBinderDeadListener(binderDead) }
        super.onDestroy()
    }

    private fun confirmReset() {
        AlertDialog.Builder(this)
            .setTitle("恢复默认设置")
            .setMessage("会清空所有动作、收藏应用和外观设置。")
            .setPositiveButton("恢复") { _, _ ->
                store.update { _ -> Config() }
                refreshAll()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun colorLabel(color: Int): String =
        String.format("#%06X", 0xFFFFFF and color)

    private fun isAccessibilityOn(): Boolean {
        val am = getSystemService(AccessibilityManager::class.java)
        return runCatching {
            am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                .any { it.resolveInfo?.serviceInfo?.packageName == packageName }
        }.getOrDefault(false)
    }

    private fun notificationsAllowed(): Boolean =
        if (Build.VERSION.SDK_INT >= 33) {
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else {
            NotificationManagerCompat.from(this).areNotificationsEnabled()
        }

    private fun imagePermission(): String =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES
        else Manifest.permission.READ_EXTERNAL_STORAGE

    private fun hasImagePermission(): Boolean =
        checkSelfPermission(imagePermission()) == PackageManager.PERMISSION_GRANTED

    private fun ensureImagePermission() {
        if (hasImagePermission()) return
        runCatching { requestPermissions(arrayOf(imagePermission()), REQ_IMAGES) }
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            if (!notificationsAllowed()) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFICATION)
            } else {
                openNotificationSettings()
            }
        } else {
            openNotificationSettings()
        }
    }

    private fun openNotificationSettings() {
        startActivity(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        )
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        when (requestCode) {
            REQ_NOTIFICATION -> refreshAll()
            REQ_IMAGES -> {
                refreshAll()
                val ok = hasImagePermission()
                Toast.makeText(
                    this,
                    if (ok) "已允许读取截图，自动藏球生效" else "没给相册权限，自动藏球不会生效",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    companion object {
        private const val REQ_NOTIFICATION = 1001
        private const val REQ_IMAGES = 1002
    }
}
