package com.local.touchassistant.overlay

import android.accessibilityservice.AccessibilityService
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.view.animation.PathInterpolator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import com.local.touchassistant.action.ActionId
import com.local.touchassistant.action.Actions
import com.local.touchassistant.action.ScreenShotter
import com.local.touchassistant.core.Config
import com.local.touchassistant.core.ConfigStore
import com.local.touchassistant.core.PanelAnimCurve
import com.local.touchassistant.core.PanelKind
import com.local.touchassistant.action.Glyphs
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 窗口宿主。一共三个 overlay 窗口，按需增删：
 *  - 球窗：尺寸恒为球的包围盒，只在球上吃触摸，其它区域完全穿透；
 *  - 收起的球：窗口不摘、不改尺寸，只把可见性关掉；
 *  - 展开的面板：另开一个窗口，尺寸恒为面板包围盒（全程不改尺寸，开合只动 alpha/scale）；
 *  - 面板开着时的遮罩：整屏透明、触摸模态，点哪儿都算点空白 —— 下层应用再也收不到这一击。
 *  - 隐藏态：三个窗口全摘掉，只在屏幕左右两侧留一根极窄的感应条用于「滑进来唤出」。
 */
class OverlayHost(private val service: AccessibilityService) : FloatingView.Host {

    private val wm: WindowManager = service.getSystemService(WindowManager::class.java)
    private val store = ConfigStore.get(service)
    private val ballCenter = PointF()
    private var info = ScreenGeometry.current(service)

    private var view: FloatingView? = null
    private var params: WindowManager.LayoutParams? = null

    /**
     * 面板是**独立第二个窗口**（尺寸恒等于面板大小）。
     * 球窗口永远只有一颗球那么大、永远不换尺寸 —— 于是不存在"窗口由大变小"，
     * 也就没有黑帧、没有重新 add 的那一帧闪烁；球在原地不动，展开时只是隐身，
     * 收起时立刻显形。
     */
    private var panelView: FloatingView? = null
    private var panelParams: WindowManager.LayoutParams? = null
    /** 正在播收起动画的那块面板：窗口已经不是 panelView 了，但还没摘掉 */
    private var closingPanel: FloatingView? = null
    /** 遮罩铺上的时刻：之后一小段时间内的按下不算"点空白" */
    private var scrimArmedAt = 0L
    private var panelAnim: ValueAnimator? = null

    /**
     * 面板开着时铺的一层**整屏透明遮罩窗**（不画任何东西，只吃触摸）：
     *  - add 顺序是 球窗 → 遮罩 → 面板，所以遮罩在球上面、面板下面；
     *  - 屏幕任何位置按下都先落在这层上（触摸模态，不像以前 `NOT_TOUCH_MODAL` 那样"既收起又穿透"）；
     *  - 按下就收面板，**整条手势（含 UP）都留在遮罩里**，绝不把这一击交给下面的应用。
     *
     * 以前收面板靠面板窗的 `FLAG_WATCH_OUTSIDE_TOUCH` + `ACTION_OUTSIDE`，问题是那一下触摸
     * 同时也落到了下层 App："点空白处收起面板"顺手把下面的按钮/游戏点了一下，被当成误点、
     * 两次点得近一点还会变成误双击。遮罩就是为这件事加的。
     */
    private var scrimView: View? = null
    private var scrimParams: WindowManager.LayoutParams? = null

    /** 实测出来的「params 坐标 - 实际屏幕坐标」偏差，只在首次布局时测一次 */
    private var originDeltaX = 0f
    private var originDeltaY = 0f
    /** 定位校准已经跑过（每次 attach / refresh 只跑一轮） */
    private var calibratedDone = false
    /** 定位校准重试次数；超过阈值就不再纠缠，直接显形 */
    private var revealTries = 0

    /** 贴边半隐：0 = 整颗可见，1 = 只露一半（-1 左侧 / +1 右侧） */
    private var halfFrac = 0f
    private var edgeSide = -1
    private var halfAnimator: ValueAnimator? = null

    private val iconCache = HashMap<String, Bitmap?>()
    private var snapAnimator: ValueAnimator? = null
    private var attached = false

    /** 窗口是否处于隐藏态（球被整个摘掉，只剩边缘感应条） */
    private var hidden = false
    /** 隐藏是不是自动隐藏（全屏/名单）触发的；自动隐藏不会被"显示出来"的自动判断误清 */
    private var hiddenByAuto = false
    private val edgeStrips = mutableListOf<View>()

    /** 用户手动唤出时通知服务：别再被自动隐藏立刻收回去 */
    var onManualSummon: (() -> Unit)? = null

    private val density: Float get() = service.resources.displayMetrics.density
    private fun dp(v: Int): Float = v * density

    // ---------------- 生命周期 ----------------

    fun attach() {
        if (attached) return
        info = ScreenGeometry.current(service)
        val cfg = store.current
        val ball = dp(cfg.ballSizeDp)
        restorePosition(ball)

        val lp = WindowManager.LayoutParams(
            ball.toInt(), ball.toInt(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            baseFlags(cfg),
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        params = lp

        val v = FloatingView(service, this)
        view = v
        applyLayout()
        // 先不显形：第一帧的窗口坐标在部分 ROM 上会被系统再挤／再挪一次，
        // 直接画出来就会看到球"从屏幕中上区域飞过来"。定位核对通过后再淡入。
        v.alpha = 0f
        runCatching { wm.addView(v, lp) }.onFailure {
            view = null
            params = null
            return
        }
        attached = true
        hidden = false
        revealTries = 0
        calibratedDone = false
        v.postDelayed({ calibrateOnce() }, 80)
        // 兜底：任何情况下 900ms 后都要显形，不能因为校准失败把球弄丢
        v.postDelayed({ revealBall() }, 900)
    }

    fun detach() {
        removePanel()
        setBallShown(true)
        snapAnimator?.cancel()
        halfAnimator?.cancel()
        halfFrac = 0f
        removeEdgeStrips()
        cancelHiddenNotice()
        hidden = false
        hiddenByAuto = false
        val v = view ?: return
        view = null
        attached = false
        runCatching { wm.removeView(v) }
        params = null
    }

    fun isAttached(): Boolean = attached

    fun isHidden(): Boolean = hidden

    /** 配置变化或旋转后调用 */
    fun refresh() {
        info = ScreenGeometry.current(service)
        val cfg = store.current
        val ball = dp(cfg.ballSizeDp)
        // 设置页里改了「停靠边缘 / 垂直位置」时也要跟着走，不能只沿用内存里的旧位置
        restorePosition(ball)
        ballCenter.set(
            ballCenter.x.coerceIn(info.usable.left + ball / 2f, info.usable.right - ball / 2f),
            ballCenter.y.coerceIn(info.usable.top + ball / 2f, info.usable.bottom - ball / 2f)
        )
        resetHalfHide()
        removePanel()
        setBallShown(true)
        view?.resetToCollapsed()
        if (hidden) {
            // 隐藏态下只重摆感应条
            removeEdgeStrips()
            if (cfg.summonByEdge) addEdgeStrips()
            return
        }
        // 旋转 / 分辨率变化后原来那点坐标偏差不一定还成立，归零重量一次
        originDeltaX = 0f
        originDeltaY = 0f
        calibratedDone = false
        applyLayout()
        view?.postDelayed({ calibrateOnce() }, 80)
    }

    // ---------------- 隐藏 / 唤出 ----------------

    /** 手动或自动隐藏：把球整个摘掉，避免它出现在全屏游戏里被误触 */
    fun hideBall(auto: Boolean) {
        if (hidden) {
            hiddenByAuto = hiddenByAuto || auto
            return
        }
        val v = view ?: return
        removePanel()
        setBallShown(true)
        hidden = true
        hiddenByAuto = auto
        view?.resetToCollapsed()
        runCatching { wm.removeView(v) }
        attached = false
        if (store.current.summonByEdge) addEdgeStrips()
        postHiddenNotice()
    }

    fun showBall(manual: Boolean = true) {
        if (tempHidden) {
            tempHidden = false
            uiHandler.removeCallbacks(tempRestore)
        }
        if (!hidden) return
        halfFrac = 0f
        if (manual) onManualSummon?.invoke()
        hidden = false
        hiddenByAuto = false
        removeEdgeStrips()
        cancelHiddenNotice()
        val v = view ?: return
        val lp = params ?: return
        v.visibility = View.VISIBLE
        lp.flags = baseFlags(store.current)
        val ok = runCatching { wm.addView(v, lp) }.isSuccess
        attached = ok
        if (ok) {
            applyLayout()
            revealTries = 0
            v.postDelayed({ calibrateOnce() }, 80)
        }
    }

    /**
     * 截图/长截图时临时撤掉球：不弹"已隐藏"通知、不装边缘感应条，过一会儿自己回来。
     * 用户手动操作（点通知/边缘唤出）会立刻取消这次临时隐藏。
     */
    private var tempHidden = false
    private val uiHandler = Handler(Looper.getMainLooper())
    private val tempRestore = Runnable {
        if (tempHidden) {
            tempHidden = false
            showBall(manual = false)
        }
    }

    fun hideTemporarily(durationMs: Long) {
        val v = view ?: return
        uiHandler.removeCallbacks(tempRestore)
        if (hidden) {
            // 已经被自动隐藏/手动隐藏了，等它自己恢复就行，不接管
            return
        }
        // 面板开着也一并收起，避免长截图把面板拍进去。
        // 注意判的是独立面板窗口，不要再判球的 phase —— 球窗口的 phase 永远是 Collapsed
        if (panelView != null) collapse(false)
        hidden = true
        hiddenByAuto = false
        tempHidden = true
        runCatching { wm.removeView(v) }
        attached = false
        uiHandler.postDelayed(tempRestore, durationMs.coerceIn(1500L, 60_000L))
    }

    /** 服务侧的自动隐藏判断：全屏 / 名单里的应用 */
    fun setAutoHidden(shouldHide: Boolean) {
        if (shouldHide) {
            if (!hidden) hideBall(auto = true)
        } else if (hidden && hiddenByAuto) {
            // 只回收自动隐藏，用户手动隐藏的不动
            showBall()
        }
    }

    // ---------------- 窗口布局 ----------------

    private fun restorePosition(ball: Float) {
        val cfg = store.current
        val u = info.usable
        val spanX = (u.width() - ball).coerceAtLeast(1f)
        val spanY = (u.height() - ball).coerceAtLeast(1f)
        ballCenter.set(
            u.left + ball / 2f + cfg.ballX * spanX,
            u.top + ball / 2f + cfg.ballY * spanY
        )
    }

    /** 球窗口的尺寸恒等于一颗球，只跟着 ballCenter 走 */
    private fun applyLayout() {
        val v = view ?: return
        val lp = params ?: return
        val cfg = store.current
        val ball = dp(cfg.ballSizeDp)
        lp.width = ball.toInt()
        lp.height = ball.toInt()
        lp.x = (ballCenter.x - ball / 2f + originDeltaX).toInt()
        lp.y = (ballCenter.y - ball / 2f + originDeltaY).toInt()
        // 面板开着时球不接管触摸：否则那颗看不见的球会把面板边缘的点击吃掉
        lp.flags = baseFlags(cfg) or
            (if (panelView != null) WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else 0)
        if (attached) scheduleWindowUpdate()
        v.updateGeometry(
            info.bounds, info.usable, ballCenter,
            ballCenter.x - ball / 2f, ballCenter.y - ball / 2f,
            drawOffsetFor(false, ball), halfFrac
        )
    }

    /** 面板矩形：以球心为中心、夹在安全区里（球本身不动，面板可以贴边） */
    private fun panelRectFor(): RectF {
        val size = dp(store.current.panelSizeDp)
        val u = info.usable
        val left = (ballCenter.x - size / 2f)
            .coerceIn(u.left.toFloat(), (u.right - size).toFloat().coerceAtLeast(u.left.toFloat()))
        val top = (ballCenter.y - size / 2f)
            .coerceIn(u.top.toFloat(), (u.bottom - size).toFloat().coerceAtLeast(u.top.toFloat()))
        return RectF(left, top, left + size, top + size)
    }

    /**
     * 面板窗口入场：**窗口本身不做任何 alpha/scale 动画，第一帧就是最终样子**
     * （100% 大小、不透明、用户自己的配色）。
     *
     * 这条是被"面板会闪一下 / 缩到一半又放大 / 中间那帧是默认白底黑图标"逼出来的结论：
     * 只要在**窗口级**动 alpha 或 scale，就必然出现"半透明、半尺寸的面板 + 底下的浅色界面
     * 透出来"的中间帧（底层是设置页那种白底黑图标，于是看着像"默认样式闪了一下"），
     * 而且窗口属性的生效时机不完全由我们控制（首帧、换 layer 那几帧都可能先按 1 画）。
     *
     * 所以现在所有动画都画在 canvas 里（`FloatingView`）：
     *  - 入场：面板整体瞬间到位，只有 9 个格子的图标按"离中心格多远"依次淡入；
     *  - 收起：整块面板在 canvas 里朝球心缩小 + 淡出（`setPanelMorph`），播完才摘窗口。
     */
    private fun addPanel(kind: PanelKind) {
        // 上一次收起的动画可能还没播完，先掐掉，避免新旧两块面板叠在一起
        dropClosingPanel()

        val rect = panelRectFor()
        val cfg = store.current
        addScrim()

        val lp = WindowManager.LayoutParams(
            rect.width().toInt().coerceAtLeast(1),
            rect.height().toInt().coerceAtLeast(1),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            // 面板窗**不要** WATCH_OUTSIDE_TOUCH：收面板已经交给整屏遮罩了，
            // 留着它只会在某些 ROM 上凭空收到一个 ACTION_OUTSIDE，把刚弹出的面板立刻关掉。
            panelFlags(cfg),
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = rect.left.toInt()
            y = rect.top.toInt()
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        val pv = FloatingView(service, panelHost, panelOnly = true)
        pv.showPanelStatic(kind)
        pv.updateGeometry(
            info.bounds, info.usable,
            PointF(rect.centerX(), rect.centerY()),
            rect.left, rect.top, 0f, 0f
        )
        // 窗口级 alpha/scale 恒为 1（不是 1 就意味着会出现"半透明小面板"的中间帧），
        // 缩放/淡出全部走 canvas 的 panelMorph。
        pv.setPanelMorph(0f)
        pv.setMorphPivotAtBall(false)
        pv.alpha = 1f
        pv.scaleX = 1f
        pv.scaleY = 1f

        if (!runCatching { wm.addView(pv, lp) }.isSuccess) {
            removeScrim()
            return
        }
        panelView = pv
        panelParams = lp
        // 入场只跑一条进度：panelMorph 0→1（板子从球心长出来）+ 格子延后依次亮起，曲线见设置页
        pv.animatePanelIn(openMs(), openInterpolator())
    }

    /** 硬收（不停留、不播动画）：detach / refresh / 隐藏 / 截图都用它 */
    private fun removePanel() {
        dropClosingPanel()
        val pv = panelView
        if (pv == null) {
            removeScrim()
            return
        }
        panelView = null
        panelParams = null
        cancelPanelAnim()
        runCatching { wm.removeView(pv) }
        removeScrim()
    }

    private fun dropClosingPanel() {
        cancelPanelAnim()
        val pv = closingPanel ?: return
        closingPanel = null
        runCatching { wm.removeView(pv) }
    }

    private fun cancelPanelAnim() {
        val anim = panelAnim ?: return
        panelAnim = null
        anim.cancel()
    }

    /**
     * 收起动画：**不动窗口**，只把 `panelMorph` 从 1 跑到 0 —— `FloatingView` 在自己的
     * canvas 里朝球心缩小并淡出。窗口全程不透明、尺寸不变，所以中间任何一帧画出来的都是
     * 我们的深色面板，不可能闪出"默认白底黑图标"，也不会出现窗口属性的中间态。
     */
    private fun startCloseAnim(pv: FloatingView, onDone: () -> Unit) {
        cancelPanelAnim()
        val closeMs = closeMs()
        if (closeMs <= 0L) {
            onDone()
            return
        }
        pv.setMorphPivotAtBall(true)
        val anim = ValueAnimator.ofFloat(1f, 0f)
        anim.duration = closeMs
        anim.interpolator = closeInterpolator()
        anim.addUpdateListener { pv.setPanelMorph(it.animatedValue as Float) }
        var cancelled = false
        anim.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationCancel(animation: android.animation.Animator) {
                cancelled = true
            }

            override fun onAnimationEnd(animation: android.animation.Animator) {
                if (panelAnim === animation) panelAnim = null
                if (!cancelled) onDone()
            }
        })
        panelAnim = anim
        anim.start()
    }

    /**
     * 弹出时长：比「动画时长」稍长一点（默认 240 → 264ms）。Material 的弹层一般 200~300ms，
     * 短于 150ms 读起来就是"闪"，长于 320ms 会显得拖。
     */
    private fun openMs(): Long {
        val ms = store.current.animMs
        if (ms <= 0) return 0L
        return (ms * 1.1f).toLong().coerceIn(OPEN_MIN, OPEN_MAX)
    }

    /** 收起比弹出短一档（默认 240 → 192ms）：关得快一点才跟手 */
    private fun closeMs(): Long {
        val ms = store.current.animMs
        if (ms <= 0) return 0L
        return (ms * 0.8f).toLong().coerceIn(CLOSE_MIN, CLOSE_MAX)
    }

    private fun openInterpolator(): android.view.animation.Interpolator =
        when (store.current.panelAnimCurve) {
            // Material 3「强调减速」：一出现就有初速、尾段慢慢停住
            PanelAnimCurve.STANDARD -> PathInterpolator(0.05f, 0.7f, 0.1f, 1f)
            PanelAnimCurve.LINEAR -> android.view.animation.LinearInterpolator()
            PanelAnimCurve.EASE_IN_OUT -> PathInterpolator(0.42f, 0f, 0.58f, 1f)
            PanelAnimCurve.DECELERATE -> PathInterpolator(0f, 0f, 0.2f, 1f)
        }

    private fun closeInterpolator(): android.view.animation.Interpolator =
        when (store.current.panelAnimCurve) {
            // 收起用「强调加速」：起步慢、后段加速离开视线，不会"啪一下没了"再补一段空
            PanelAnimCurve.STANDARD -> PathInterpolator(0.3f, 0f, 0.8f, 0.15f)
            PanelAnimCurve.LINEAR -> android.view.animation.LinearInterpolator()
            PanelAnimCurve.EASE_IN_OUT -> PathInterpolator(0.42f, 0f, 0.58f, 1f)
            PanelAnimCurve.DECELERATE -> PathInterpolator(0.4f, 0f, 1f, 1f)
        }

    // ---------------- 整屏透明遮罩 ----------------

    private fun addScrim() {
        if (scrimView != null) return
        val b = info.bounds
        val lp = WindowManager.LayoutParams(
            b.width().coerceAtLeast(1), b.height().coerceAtLeast(1),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            // 触摸模态（不带 NOT_TOUCH_MODAL / NOT_TOUCHABLE）：整屏的触摸都归它，
            // 一笔都漏不到下面的应用。也不带 WATCH_OUTSIDE_TOUCH —— 它自己就是整块屏幕。
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = b.left
            y = b.top
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        // 就算开了「系统截图时隐身」也不给遮罩挂 FLAG_SECURE：它是全屏透明，
        // 挂上 SECURE 反而会在截图/录屏里留一整块直角打码块。
        val v = ScrimView()
        if (runCatching { wm.addView(v, lp) }.isSuccess) {
            scrimView = v
            scrimParams = lp
            scrimArmedAt = SystemClock.uptimeMillis()
        }
    }

    private fun removeScrim() {
        val v = scrimView ?: return
        scrimView = null
        scrimParams = null
        runCatching { wm.removeView(v) }
    }

    /**
     * 整屏透明遮罩：不画东西，只负责"点哪里都算点空白"。
     *
     * 按下就关面板（手感要跟手），但**遮罩留到这条手势结束再摘** —— 先摘的话，
     * 同一次按压的 UP 会被系统重新派发给下面的应用，等于又变回"误点一下"。
     */
    private inner class ScrimView : View(service) {
        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    // 遮罩铺上后 SCRIM_GUARD_MS 内的按下不认：这一下基本就是"把面板点出来的那一下"
                    // （部分 ROM 会把正在进行的那一笔派发给新加的整屏模态窗口），认了就成了
                    // 用户描述的那种"面板闪一下就消失"。吞掉而不是放行，仍然不漏到下层。
                    if (SystemClock.uptimeMillis() - scrimArmedAt < SCRIM_GUARD_MS) return true
                    if (panelView != null) collapse(true)
                    return true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    // 收起动画还在播时不用管，它的收尾会摘遮罩
                    if (panelView == null && closingPanel == null) removeScrim()
                    return true
                }
            }
            return true
        }
    }

    // ---------------- 单击先弹的小快捷按钮 ----------------

    /**
     * 收起态单击的第一下**只弹这个圆按钮**（画的是 `singleTap` 那个动作的图标），点它才真正执行。
     * 目的就是让"手指滑过碰了一下球"不会直接把九宫格顶出来；这一下点击本身已经照常计入
     * 单击/双击/长按判定（判断在 FloatingView 里，跟这个按钮无关）。
     *
     * 它是又一个 overlay 窗口，尺寸恒等于按钮本身（和球窗一样小），除了按钮那一小块，
     * 别处的触摸全部穿透；窗口 alpha 恒为 1，入场缩放只在它自己的 canvas 里画（跟面板一个道理）。
     * 位置贴在球靠屏幕内侧的那一侧，越界就翻到另一侧，再越界就夹进可用区。
     */
    private var miniView: MiniButtonView? = null
    private var miniParams: WindowManager.LayoutParams? = null
    private val miniHide = Runnable { hideMiniButton(fade = true) }

    private fun miniSize(): Float = max(dp(40), dp(store.current.ballSizeDp) * 0.92f)

    private fun miniFlags(cfg: Config): Int =
        baseFlags(cfg) and (WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH.inv())

    /** 弹小按钮；同一颗球上再点一下就是收起它（不执行动作） */
    private fun showMiniButton(action: ActionId) {
        val bv = view ?: return
        if (hidden || !attached) return
        // 球正在被拖 / 面板已经开着的时候不该弹
        if (bv.phase !is Phase.Collapsed) return
        val cfg = store.current
        val ball = dp(cfg.ballSizeDp)
        val size = miniSize()
        val half = size / 2f
        val gap = dp(10)
        val u = info.usable

        // 球在左半屏就往右弹、在右半屏就往左弹：永远朝屏幕内侧，不压到边缘手势区
        val toRight = ballCenter.x <= u.centerX()
        var cx = if (toRight) ballCenter.x + ball / 2f + gap + half
        else ballCenter.x - ball / 2f - gap - half
        if (cx - half < u.left || cx + half > u.right) {
            cx = if (toRight) ballCenter.x - ball / 2f - gap - half
            else ballCenter.x + ball / 2f + gap + half
        }
        cx = cx.coerceIn(u.left + half, (u.right - half).coerceAtLeast(u.left + half))
        val cy = ballCenter.y.coerceIn(u.top + half, (u.bottom - half).coerceAtLeast(u.top + half))

        val lp = miniParams
        if (lp == null || miniView == null) {
            val p = WindowManager.LayoutParams(
                size.toInt().coerceAtLeast(1), size.toInt().coerceAtLeast(1),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                miniFlags(cfg),
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = (cx - half).toInt()
                y = (cy - half).toInt()
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
            val mv = MiniButtonView(action)
            if (!runCatching { wm.addView(mv, p) }.isSuccess) return
            miniView = mv
            miniParams = p
            mv.playAppear()
        } else {
            val mv = miniView ?: return
            lp.x = (cx - half).toInt()
            lp.y = (cy - half).toInt()
            runCatching { wm.updateViewLayout(mv, lp) }
            mv.setAction(action)
            mv.playAppear()
        }
        uiHandler.removeCallbacks(miniHide)
        uiHandler.postDelayed(miniHide, MINI_SHOW_MS)
    }

    /** @param fade true 时先播一个 90ms 的缩小淡出再摘窗（超时自动消失用） */
    private fun hideMiniButton(fade: Boolean = false) {
        uiHandler.removeCallbacks(miniHide)
        val mv = miniView ?: return
        miniView = null
        miniParams = null
        if (fade) {
            mv.playDisappear { runCatching { wm.removeView(mv) } }
        } else {
            runCatching { wm.removeView(mv) }
        }
    }

    /** 小按钮本体：一个圆 + 动作图标，按下时圆环变强调色 */
    private inner class MiniButtonView(action: ActionId) : View(service) {
        private var action = action
        private var appear = 0f
        private var pressed = false
        /** 刚出现这段时间内的按下不认（免得弹出来那一笔被补派到按钮上，等于一点就开） */
        private var armedAt = 0L
        private var animator: ValueAnimator? = null
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG)

        fun setAction(id: ActionId) {
            action = id
            invalidate()
        }

        fun playAppear() {
            armedAt = SystemClock.uptimeMillis() + MINI_ARM_MS
            pressed = false
            animator?.cancel()
            if (appear >= 1f) {
                invalidate()
                return
            }
            val from = appear
            animator = ValueAnimator.ofFloat(from, 1f).apply {
                duration = MINI_IN_MS
                interpolator = PathInterpolator(0.2f, 0.8f, 0.2f, 1f)
                addUpdateListener {
                    appear = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        fun playDisappear(onEnd: () -> Unit) {
            animator?.cancel()
            val from = appear
            animator = ValueAnimator.ofFloat(from, 0f).apply {
                duration = MINI_OUT_MS
                addUpdateListener {
                    appear = it.animatedValue as Float
                    invalidate()
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) = onEnd()
                })
                start()
            }
        }

        override fun onDetachedFromWindow() {
            animator?.cancel()
            animator = null
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            val p = appear.coerceIn(0f, 1f)
            if (p <= 0.01f) return
            val cfg = store.current
            val half = min(width, height) / 2f
            val scale = 0.74f + 0.26f * p
            canvas.saveLayerAlpha(0f, 0f, width.toFloat(), height.toFloat(), (255 * p).toInt())
            canvas.scale(scale, scale, half, half)
            val r = half - 1.6f * density
            fill.color = 0x38000000
            canvas.drawCircle(half, half + 2f * density, r, fill)
            fill.color = cfg.panelColor
            canvas.drawCircle(half, half, r, fill)
            ring.strokeWidth = 1.4f * density
            ring.color = if (pressed) cfg.accentColor else (0x33 shl 24) or (cfg.iconColor and 0x00FFFFFF)
            canvas.drawCircle(half, half, r - 0.9f * density, ring)
            val g = min(width, height) * 0.46f
            Glyphs.draw(canvas, glyphPaint, action, half - g / 2f, half - g / 2f, g, cfg.iconColor)
            canvas.restore()
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    pressed = SystemClock.uptimeMillis() >= armedAt
                    invalidate()
                    return true
                }

                MotionEvent.ACTION_MOVE -> {
                    val inside = event.x >= 0f && event.y >= 0f &&
                        event.x <= width.toFloat() && event.y <= height.toFloat()
                    if (pressed && !inside) {
                        pressed = false
                        invalidate()
                    }
                    return true
                }

                MotionEvent.ACTION_UP -> {
                    val fire = pressed && SystemClock.uptimeMillis() >= armedAt
                    pressed = false
                    invalidate()
                    if (fire) {
                        val id = action
                        hideMiniButton()
                        performTapAction(id)
                    }
                    return true
                }

                MotionEvent.ACTION_CANCEL -> {
                    pressed = false
                    invalidate()
                    return true
                }
            }
            return true
        }
    }

    /** 球显形/隐身：只改可见性和可触摸标志，窗口不摘、不换尺寸，所以不会闪 */
    private fun setBallShown(shown: Boolean) {
        val v = view ?: return
        v.visibility = if (shown) View.VISIBLE else View.INVISIBLE
        applyLayout()
    }

    private var lastLpW = -1
    private var lastLpH = -1
    private var lastLpX = Int.MIN_VALUE
    private var lastLpY = Int.MIN_VALUE
    private var lastLpA = -1f
    private var lastLpF = -1
    private var updatePosted = false

    /**
     * 窗口挪位置/改尺寸必须推迟到这一帧末尾，**不能在 onTouchEvent 里同步调 updateViewLayout**。
     * 同步改窗口会让系统在拖动刚起步时就把整条手势取消掉（实测 ACTION_DOWN 后约 30ms 收到
     * ACTION_CANCEL），表现就是"球拖到一半突然不动了、也不再吸附"。
     * 延后一帧没有这个问题，而且多帧里的多次变化会合并成一次提交。
     */
    private fun scheduleWindowUpdate() {
        val v = view ?: return
        val lp = params ?: return
        if (updatePosted) return
        updatePosted = true
        v.post {
            updatePosted = false
            if (view !== v || !attached) return@post
            val p = params ?: return@post
            // flags 必须一起比对：面板收起后球窗口要去掉 FLAG_NOT_TOUCHABLE，
            // 只比尺寸/坐标/alpha 的话这次更新会被当成"没变化"丢掉，球就再也点不动了
            val same = lastLpW == p.width && lastLpH == p.height &&
                lastLpX == p.x && lastLpY == p.y && lastLpA == p.alpha &&
                lastLpF == p.flags
            if (same) return@post
            lastLpW = p.width; lastLpH = p.height
            lastLpX = p.x; lastLpY = p.y; lastLpA = p.alpha; lastLpF = p.flags
            android.util.Log.d("TA","update x=${p.x} y=${p.y} w=${p.width} f=${p.flags}")
            runCatching { wm.updateViewLayout(v, p) }
        }
    }

    private fun drawOffsetFor(wide: Boolean, ball: Float): Float =
        if (wide) 0f else edgeSide * (ball / 2f) * halfFrac

    /**
     * 首帧定位校准：量一次 → 补差值 → 再量一次确认收敛。
     *
     * 三条硬约束（之前踩过坑）：
     *  1. 只补"系统栏量级"的偏差（≤48dp）。真实设备上唯一的偏差来源就是状态栏/导航栏，
     *     一次测出几百像素的差值几乎一定是量错时机（窗口还在摆位），信了它就会把窗口推到
     *     屏幕外、球看着像"从屏幕中上区域飞过来"再落位。
     *  2. 补完必须复核。复核不收敛就把 originDelta 归零，保持原始位置，绝不带着错误偏移跑下去。
     *  3. 最多 3 轮，然后无条件显形。
     */
    private fun calibrateOnce(depth: Int = 0) {
        val v = view ?: return
        val lp = params ?: return
        if (depth == 0 && calibratedDone) {
            revealBall()
            return
        }
        if (depth >= 3) {
            revealBall()
            return
        }
        if (v.width == 0 || v.height == 0) {
            if (depth < 5) v.postDelayed({ calibrateOnce(depth) }, 120)
            return
        }
        val loc = IntArray(2)
        v.getLocationOnScreen(loc)
        val dx = lp.x - loc[0]
        val dy = lp.y - loc[1]
        if (abs(dx) <= 1 && abs(dy) <= 1) {
            revealBall()
            return
        }
        val limit = 48 * density
        if (abs(dx) > limit || abs(dy) > limit) {
            // 差值不像系统栏，是量错了：不采纳，回到无偏移，结束
            originDeltaX = 0f
            originDeltaY = 0f
            calibratedDone = true
            applyLayout()
            revealBall()
            return
        }
        originDeltaX += dx
        originDeltaY += dy
        calibratedDone = true
        applyLayout()
        v.postDelayed({ calibrateOnce(depth + 1) }, 60)
    }

    private fun revealBall() {
        val v = view ?: return
        if (v.alpha >= 1f) return
        v.animate().cancel()
        v.animate().alpha(1f).setDuration(120).start()
    }

    // ---------------- 展开 / 收起 ----------------

    fun expand(kind: PanelKind) {
        val bv = view ?: return
        // 拖动期间一律不展开：任何来源（长按、单击、广播唤出）都不许把面板顶出来
        if (bv.phase is Phase.Dragging) return
        if (panelView != null) {
            panelView?.switchPanel(kind)
            return
        }
        resetHalfHide()
        // 球原地不动、直接隐身；面板（连同整屏遮罩）另开窗口出现在球旁边。
        // 顺序：先把球置为不可见/不可触摸，再 add 遮罩、再 add 面板 —— 遮罩的 flag 更新是
        // post 到帧末的，短暂重叠肉眼看不到。
        setBallShown(false)
        addPanel(kind)
    }

    fun collapse(animated: Boolean = true) {
        val pv = panelView
        if (pv == null) {
            // 已经在收（或本来就没开）：别在这里把遮罩抽走，等收起动画自己收尾
            if (closingPanel == null) removeScrim()
            return
        }
        panelView = null
        panelParams = null

        if (!animated) {
            // 硬收：拖动画中断、截图、隐藏这些场景要立刻干净，不留过渡帧
            cancelPanelAnim()
            runCatching { wm.removeView(pv) }
            removeScrim()
            setBallShown(true)
            view?.wakeFromIdle()
            return
        }

        // 收起 = 面板在**自己的 canvas 里**朝球心缩下去并淡出（`panelMorph` 1→0），
        // 窗口的 alpha/scale/尺寸一动不动，所以不存在"先把面板摆到某个中间态"的帧；
        // 落定那一帧摘窗、球和图标一起显形。
        closingPanel = pv
        startCloseAnim(pv) {
            runCatching { wm.removeView(pv) }
            if (closingPanel === pv) closingPanel = null
            removeScrim()
            if (panelView == null) {
                setBallShown(true)
                view?.wakeFromIdle()
            }
        }
    }

    /** 吸附到最近的屏幕边缘，并把位置写回配置 */
    private fun snap() {
        val cfg = store.current
        val ball = dp(cfg.ballSizeDp)
        val u = info.usable
        val targetX = if (ballCenter.x < u.centerX()) {
            u.left + ball / 2f
        } else {
            u.right - ball / 2f
        }
        val startX = ballCenter.x
        val startY = ballCenter.y

        if (abs(targetX - startX) < 1f) {
            persistPosition(ball)
            applyLayout()
            return
        }

        snapAnimator?.cancel()
        val anim = ValueAnimator.ofFloat(0f, 1f)
        anim.duration = 140
        anim.addUpdateListener {
            val t = it.animatedValue as Float
            ballCenter.set(lerp(startX, targetX, t), startY)
            applyLayout()
        }
        anim.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                persistPosition(ball)
                applyLayout()
            }
        })
        snapAnimator = anim
        anim.start()
    }

    private fun persistPosition(ball: Float) {
        val u = info.usable
        val spanX = (u.width() - ball).coerceAtLeast(1f)
        val spanY = (u.height() - ball).coerceAtLeast(1f)
        val nx = ((ballCenter.x - u.left - ball / 2f) / spanX).coerceIn(0f, 1f)
        val ny = ((ballCenter.y - u.top - ball / 2f) / spanY).coerceIn(0f, 1f)
        store.update { it.copy(ballX = nx, ballY = ny) }
    }

    // ---------------- FloatingView.Host ----------------

    override fun config(): Config = store.current

    override fun onBallDrag(centerX: Float, centerY: Float) {
        if (halfFrac != 0f) {
            halfAnimator?.cancel()
            halfFrac = 0f
        }
        val radius = dp(store.current.ballSizeDp) / 2f
        val u = info.usable
        ballCenter.set(
            centerX.coerceIn(u.left + radius, u.right - radius),
            centerY.coerceIn(u.top + radius, u.bottom - radius)
        )
        applyLayout()
    }

    override fun onBallDragEnd() = snap()

    override fun onBallTouchDown() {
        // 半隐时一碰就整颗弹回来；这一下仍然算正常点击，不用点两次。
        // 这里必须"立刻"归位、不能再走 190ms 动画：动画和拖动会同时改窗口坐标，
        // 拖动刚开始就被系统 CANCEL 掉（实测按下 30ms 后收到 ACTION_CANCEL），球就拖不动了。
        if (halfFrac > 0f) {
            halfAnimator?.cancel()
            halfFrac = 0f
            applyLayout()
        }
    }

    /** 闲置到点：只对已经贴边的球生效，没贴边不动 */
    override fun onIdleHalfHide() {
        if (hidden || halfFrac >= 1f) return
        // 面板开着时球是隐身的，别在底下偷偷缩进半颗
        if (panelView != null) return
        val v = view ?: return
        if (v.phase !is Phase.Collapsed) return
        if (!store.current.halfHideOnIdle) return
        val ball = dp(store.current.ballSizeDp)
        val u = info.usable
        // 只要球在贴边范围内（不超过一颗球径），就按"离哪边近"决定往哪边藏。
        // 早期用的是 0.3*ball 的硬门槛，一旦窗口被 ROM 往里挤了几十像素就永远不触发，
        // 表现就是"有时候能缩进去一半，有时候怎么都不缩"。
        val leftDist = ballCenter.x - u.left
        val rightDist = u.right - ballCenter.x
        val nearest = minOf(leftDist, rightDist)
        if (nearest > ball) return
        edgeSide = if (leftDist <= rightDist) -1 else 1
        animateHalf(1f)
    }

    private fun animateHalf(target: Float) {
        if (halfFrac == target) return
        halfAnimator?.cancel()
        val from = halfFrac
        val anim = ValueAnimator.ofFloat(from, target)
        anim.duration = 190
        anim.interpolator = PathInterpolator(0.2f, 0.72f, 0.2f, 1f)
        anim.addUpdateListener {
            halfFrac = it.animatedValue as Float
            applyLayout()
        }
        halfAnimator = anim
        anim.start()
    }

    /**
     * 设置页改了「停靠边缘 / 垂直位置」：只把窗口挪到新坐标，不做整轮 refresh。
     * refresh 会重置 originDelta、强制收面板、再补一次校准，连续拖滑杆时会把吸附动画打断。
     */
    fun moveToConfigPosition() {
        if (hidden) return
        if (panelView != null) return
        val v = view ?: return
        if (v.phase !is Phase.Collapsed) return
        if (snapAnimator?.isRunning == true) return
        val ball = dp(store.current.ballSizeDp)
        val u = info.usable
        restorePosition(ball)
        ballCenter.set(
            ballCenter.x.coerceIn(u.left + ball / 2f, u.right - ball / 2f),
            ballCenter.y.coerceIn(u.top + ball / 2f, u.bottom - ball / 2f)
        )
        halfFrac = 0f
        applyLayout()
    }

    /** 改了「隐藏延迟 / 是否贴边藏一半」后，按新值重新计时（不用等下一次交互才生效） */
    fun rescheduleIdle(enabled: Boolean) {
        if (hidden) return
        if (!enabled) {
            resetHalfHide()
            return
        }
        view?.restartIdleTimer()
    }

    private fun resetHalfHide() {
        halfAnimator?.cancel()
        if (halfFrac != 0f) {
            halfFrac = 0f
            applyLayout()
        }
        view?.wakeFromIdle()
    }

    override fun onBallTap() {
        val action = store.current.singleTap
        if (action == ActionId.NONE) return
        // 小按钮还挂着：这一下就是"把它收回去"，不执行动作（这一下点击已经记过了）
        if (miniView != null) {
            hideMiniButton()
            return
        }
        // 默认行为：第一下只弹小按钮，点它才执行。关掉这个开关就退回老样子（点了就执行）
        if (store.current.tapShowsMiniButton) {
            showMiniButton(action)
            return
        }
        performTapAction(action)
    }

    /** 单击真正要干的事（旧 onBallTap 的 when 分支，原样搬过来） */
    private fun performTapAction(action: ActionId) {
        when (action) {
            ActionId.NONE -> Unit
            ActionId.OPEN_MENU -> expand(PanelKind.ACTIONS)
            ActionId.FAVORITES_PANEL -> expand(PanelKind.FAVORITES)
            else -> runAction(action)
        }
    }

    private fun swipeActionOf(dir: SwipeDir): ActionId = when (dir) {
        SwipeDir.UP -> store.current.swipeUp
        SwipeDir.DOWN -> store.current.swipeDown
        SwipeDir.LEFT -> store.current.swipeLeft
        SwipeDir.RIGHT -> store.current.swipeRight
    }

    override fun swipeBound(dir: SwipeDir): Boolean = swipeActionOf(dir) != ActionId.NONE

    override fun onBallSwipe(dir: SwipeDir) {
        val action = swipeActionOf(dir)
        if (action == ActionId.NONE) return
        runAction(action)
    }

    /** 这一拖其实是滑动动作：球回到按下时的位置，不吸附、不写配置 */
    override fun onBallDragAbort(startX: Float, startY: Float) {
        snapAnimator?.cancel()
        ballCenter.set(startX, startY)
        applyLayout()
    }

    override fun onBallDragStart() = hideMiniButton()

    override fun onBallDoubleTap() = runAction(store.current.doubleTap)

    override fun onBallLongPress() = runAction(store.current.longPress)

    override fun onCellTap(panel: PanelKind, index: Int) {
        val cfg = store.current
        if (panel == PanelKind.FAVORITES) {
            if (index == 4) {
                runAction(ActionId.BACK)
                return
            }
            val pkg = cfg.favoritePackageAt(index) ?: return
            collapse(true)
            launchApp(pkg)
            return
        }
        val action = cfg.actionAt(PanelKind.ACTIONS, index)
        if (index == 4 && action == ActionId.NONE) {
            collapse(true)
            return
        }
        runAction(action)
    }

    override fun onEmptyTap() = collapse(true)

    override fun onDismiss() = collapse(true)

    override fun onDragAbortPanel() = collapse(false)

    override fun onPhaseChanged(phase: Phase) {
        // 球窗口尺寸恒定，阶段变化不需要重排窗口；面板在自己的窗口里，也不受影响
    }

    override fun favoriteIcon(index: Int): Bitmap? {
        val pkg = store.current.favoritePackageAt(index) ?: return null
        if (iconCache.containsKey(pkg)) return iconCache[pkg]
        val bmp = loadIcon(pkg)
        iconCache[pkg] = bmp
        return bmp
    }

    override fun favoriteLabel(index: Int): String? {
        val pkg = store.current.favoritePackageAt(index) ?: return null
        return runCatching {
            val pm = service.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        }.getOrNull()
    }

    fun clearIconCache() = iconCache.clear()

    fun invalidate() {
        view?.invalidate()
    }

    /** 整个 overlay 窗口的透明度，用于截图前临时隐藏 */
    private fun setWindowAlpha(alpha: Float) {
        val v = view ?: return
        val lp = params ?: return
        if (lp.alpha == alpha) return
        lp.alpha = alpha
        if (attached) scheduleWindowUpdate()
    }

    /** 系统截图时是否把自己藏起来（FLAG_SECURE） */
    private fun setSecure(on: Boolean) {
        val v = view ?: return
        val lp = params ?: return
        lp.flags = if (on) baseFlags(store.current) or WindowManager.LayoutParams.FLAG_SECURE
        else baseFlags(store.current)
        if (attached) scheduleWindowUpdate()
    }

    // ---------------- 截图 ----------------

    private fun captureScreen() {
        val v = view ?: return
        val cfg = store.current
        collapse(false)
        v.postDelayed({
            // FLAG_SECURE 会让 takeScreenshot 变成"截不到/截出来是黑的"，先摘掉，
            // 只用窗口 alpha 隐身；截完按配置恢复。
            val restoreSecure = cfg.secureFromCapture
            if (restoreSecure) setSecure(false)
            setWindowAlpha(0f)
            v.postDelayed({
                ScreenShotter.capture(service, cfg.screenshotMode, cfg.screenshotFallbackToSystem) {
                    v.post {
                        setWindowAlpha(1f)
                        if (restoreSecure) setSecure(true)
                    }
                }
            }, 80)
        }, 60)
    }

    // ---------------- 边缘感应条 ----------------

    private fun addEdgeStrips() {
        if (edgeStrips.isNotEmpty()) return
        val u = info.usable
        val stripW = dp(9).toInt()
        val h = (dp(180)).toInt().coerceAtMost(u.height())
        val top = (ballCenter.y - h / 2f).toInt()
            .coerceIn(u.top, (u.bottom - h).coerceAtLeast(u.top))
        for (inward in intArrayOf(1, -1)) {
            val x = if (inward > 0) u.left else u.right - stripW
            val v = EdgeStripView(inward)
            val lp = WindowManager.LayoutParams(
                stripW, h,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                this.x = x
                this.y = top
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
            if (runCatching { wm.addView(v, lp) }.isSuccess) edgeStrips += v
        }
    }

    private fun removeEdgeStrips() {
        edgeStrips.forEach { runCatching { wm.removeView(it) } }
        edgeStrips.clear()
    }

    /**
     * 贴在屏幕边上的极窄感应条：只有"向内滑"会唤出悬浮球，其它手势原样交给系统。
     * 高度只覆盖球原来的纵向范围，尽量不干扰边缘返回手势。
     */
    private inner class EdgeStripView(private val inward: Int) : View(service) {
        private var downX = 0f
        private var armed = false

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    armed = true
                    return true
                }

                MotionEvent.ACTION_MOVE -> {
                    if (!armed) return true
                    val dx = event.rawX - downX
                    if (dx * inward >= dp(26)) {
                        armed = false
                        showBall()
                    }
                    return true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    armed = false
                    return true
                }
            }
            return true
        }
    }

    // ---------------- 隐藏时的通知入口 ----------------

    private fun postHiddenNotice() {
        if (!notificationsAllowed()) return
        runCatching {
            val nm = service.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "悬浮球", NotificationManager.IMPORTANCE_LOW)
            )
            val pi = PendingIntent.getBroadcast(
                service, 0,
                Intent(ACTION_SUMMON).setPackage(service.packageName),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val n = Notification.Builder(service, CHANNEL)
                .setSmallIcon(com.local.touchassistant.R.drawable.ic_notification)
                .setContentTitle("悬浮球已隐藏")
                .setContentText("点这里把它唤回来")
                .setContentIntent(pi)
                .setOngoing(true)
                .build()
            nm.notify(NOTICE_ID, n)
        }
    }

    private fun cancelHiddenNotice() {
        if (!notificationsAllowed()) return
        runCatching { service.getSystemService(NotificationManager::class.java).cancel(NOTICE_ID) }
    }

    private fun notificationsAllowed(): Boolean = runCatching {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            service.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        } else {
            androidx.core.app.NotificationManagerCompat.from(service).areNotificationsEnabled()
        }
    }.getOrDefault(false)

    /** 面板窗口用的 Host：只关心格子/空白/收起，球相关的回调一律空实现 */
    private val panelHost = object : FloatingView.Host {
        override fun config(): Config = store.current
        override fun onBallDrag(centerX: Float, centerY: Float) = Unit
        override fun onBallDragEnd() = Unit
        override fun onBallDragAbort(startX: Float, startY: Float) = Unit
        override fun onBallDragStart() = Unit
        override fun swipeBound(dir: SwipeDir): Boolean = false
        override fun onBallSwipe(dir: SwipeDir) = Unit
        override fun onBallTouchDown() = Unit
        override fun onIdleHalfHide() = Unit
        override fun onBallTap() = Unit
        override fun onBallDoubleTap() = Unit
        override fun onBallLongPress() = Unit
        override fun onCellTap(panel: PanelKind, index: Int) =
            this@OverlayHost.onCellTap(panel, index)
        override fun onEmptyTap() = this@OverlayHost.onEmptyTap()
        override fun onDismiss() = this@OverlayHost.onDismiss()
        override fun onDragAbortPanel() = Unit
        override fun onPhaseChanged(phase: Phase) = Unit
        override fun favoriteIcon(index: Int): Bitmap? = this@OverlayHost.favoriteIcon(index)
        override fun favoriteLabel(index: Int): String? = this@OverlayHost.favoriteLabel(index)
    }

    // ---------------- 内部工具 ----------------

    private fun runAction(id: ActionId) {
        when (id) {
            ActionId.NONE -> Unit
            ActionId.OPEN_MENU -> expand(PanelKind.ACTIONS)
            ActionId.FAVORITES_PANEL -> expand(PanelKind.FAVORITES)
            ActionId.SCREENSHOT -> captureScreen()
            else -> {
                if (store.current.collapseBeforeAction) collapse(true)
                Actions.run(service, store.current, id)
            }
        }
    }

    private fun launchApp(pkg: String) {
        val intent = service.packageManager.getLaunchIntentForPackage(pkg)
        if (intent == null) {
            Actions.toast(service, "应用已卸载")
            return
        }
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { service.startActivity(intent) }
            .onFailure { Actions.toast(service, "无法启动该应用") }
    }

    private fun loadIcon(pkg: String): Bitmap? = runCatching {
        val d: Drawable = service.packageManager.getApplicationIcon(pkg)
        val size = (48 * density).toInt().coerceAtLeast(48)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        d.setBounds(0, 0, size, size)
        d.draw(canvas)
        bmp
    }.getOrNull()

    private fun baseFlags(cfg: Config): Int {
        var f = FLAGS
        if (cfg.secureFromCapture) f = f or WindowManager.LayoutParams.FLAG_SECURE
        return f
    }

    /**
     * 面板窗的 flags：和球窗一样去掉/保留相应位，**但不带 `FLAG_WATCH_OUTSIDE_TOUCH`**。
     * 面板外的一切已由整屏遮罩接管；面板自己再挂着 WATCH_OUTSIDE_TOUCH，只会在部分 ROM 上
     * 凭空收到 ACTION_OUTSIDE（新增窗口时补发），把刚弹出来的面板立刻收掉。
     */
    private fun panelFlags(cfg: Config): Int =
        baseFlags(cfg) and (WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH.inv())

    companion object {
        const val ACTION_SUMMON = "com.local.touchassistant.SUMMON"
        private const val CHANNEL = "hidden_ball"
        private const val NOTICE_ID = 41

        private const val FLAGS = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH

        /**
         * 开合时长区间（毫秒）。**窗口级永远不做 alpha/scale 动画**，只有 canvas 里的 morph，
         * 时长跟设置里的「动画时长」联动：弹出 ×1.1、收起 ×0.8，再各自夹进下面这个区间。
         * 下限是为了"看得出动画"（低于 150ms 只有三四帧，就是闪），上限是为了别拖沓。
         */
        private const val OPEN_MIN = 150L
        private const val OPEN_MAX = 320L
        private const val CLOSE_MIN = 120L
        private const val CLOSE_MAX = 240L

        /** 遮罩刚铺上的这段时间内，按下不算"点空白"（挡掉把面板点出来的那一笔被补派过来） */
        private const val SCRIM_GUARD_MS = 120L

        /** 小快捷按钮自己消失（点球或点它都会立刻收） */
        private const val MINI_SHOW_MS = 2600L
        private const val MINI_IN_MS = 140L
        private const val MINI_OUT_MS = 90L
        /** 刚出现这段时间里不认按下 */
        private const val MINI_ARM_MS = 90L
    }
}
