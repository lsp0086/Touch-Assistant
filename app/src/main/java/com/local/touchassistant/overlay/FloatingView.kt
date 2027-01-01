package com.local.touchassistant.overlay

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.Interpolator
import android.view.animation.PathInterpolator
import com.local.touchassistant.action.ActionId
import com.local.touchassistant.action.Glyphs
import com.local.touchassistant.core.Config
import com.local.touchassistant.core.CustomGlyph
import com.local.touchassistant.core.PanelKind
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 唯一的绘制与手势层：收起时是一个球，展开时是同一块画布长成的九宫格。
 *
 * 与原版最大的区别：
 *  - 不再拆「全屏画布 + 小触摸窗 + 探针窗」三层，窗口尺寸与阶段一一对应；
 *  - 触摸坐标一律用 rawX/rawY（屏幕坐标），不依赖窗口内坐标换算；
 *  - 手势只有这一套，不再有 GestureDetector 和自绘计数两套判定互相打架。
 */
class FloatingView(
    context: Context,
    private val host: Host,
    /** true = 这块 View 只画面板（独占一个窗口，尺寸固定），false = 只画球 */
    private val panelOnly: Boolean = false
) : View(context) {

    interface Host {
        fun config(): Config
        fun onBallDrag(centerX: Float, centerY: Float)
        fun onBallDragEnd()
        /**
         * 这次拖动其实是"滑动动作"：把球放回按下时的位置（不吸附、不写配置），
         * 然后由宿主执行该方向的滑动动作。
         */
        fun onBallDragAbort(startX: Float, startY: Float)
        fun onBallDragStart()
        fun onBallTouchDown()
        fun onIdleHalfHide()
        fun onBallTap()
        fun onBallDoubleTap()
        fun onBallLongPress()
        /** 这个方向是否绑了动作（没绑就不抢拖动，照旧拖球） */
        fun swipeBound(dir: SwipeDir): Boolean
        fun onBallSwipe(dir: SwipeDir)
        fun onCellTap(panel: PanelKind, index: Int)
        fun onEmptyTap()
        fun onDismiss()
        /** 立即归一到收起态（不走收起动画），拖动收尾时用 */
        fun onDragAbortPanel()
        fun onPhaseChanged(phase: Phase)
        fun favoriteIcon(index: Int): Bitmap?
        fun favoriteLabel(index: Int): String?
    }

    var phase: Phase = Phase.Collapsed
        private set

    /** 0 = 收起态（球），1 = 展开态（面板），中间值是动画中的过渡 */
    var progress: Float = 0f
        private set

    // 由 OverlayHost 在每次更新窗口前写入
    private var screen = Rect()
    private var usable = Rect()
    private val ballCenter = PointF()
    private var originX = 0f
    private var originY = 0f
    /** 贴边半隐时把球往外画一点（正数=向右移），窗口本身不动 */
    private var drawOffsetX = 0f
    /** 半隐程度 0~1：露出越少，球面图标越淡，避免看起来像被切成一半的靶心 */
    private var halfFrac = 0f

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = android.graphics.Typeface.DEFAULT
    }
    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    private var animator: ValueAnimator? = null
    private var swapAnimator: ValueAnimator? = null
    /** 面板间切换的淡入脉冲：0=刚切换，1=稳定 */
    private var swapPulse = 1f
    /** 面板窗专用：9 个格子依次亮起的进度，0=全暗、1=全部就位 */
    private var cellAppear = 1f
    /**
     * 面板整体"合拢进度"：1 = 正常展开（第一帧就是这个值，所以面板一出现就是 100%），
     * 收起时由宿主把它从 1 跑到 0 —— 缩放在自己的 canvas 里做，窗口属性全程不动。
     */
    private var panelMorph = 1f
    /**
     * morph 的缩放锚点：true = 球心（收起时"缩进球里"），false = 面板自己的中心（弹出时
     * 只在原地轻微放大）。两个方向用不同锚点/不同起始比例，才不会被读成"缩一半又放大"。
     */
    private var morphFromBall = true
    private var appearAnimator: ValueAnimator? = null
    /**
     * 收起态单击第一下的"按钮浮出"进度：0 = 球，1 = 按钮完全浮在球上。
     * 球本身不消失、不换形状，只是把球面图标让位给浮出来的按钮 ——
     * 上一版把整颗球"化形成按钮"（球淡出、按钮顶上）被用户点名否掉，改成叠加浮出。
     */
    private var buttonMorph = 0f
    private var buttonAnimator: ValueAnimator? = null

    /** 按钮是否已经浮出来（宿主用它判断"这一下单击由按钮消费，还是先浮按钮"） */
    val buttonShown: Boolean get() = buttonMorph > 0.01f
    /**
     * 入场保护截止时间：面板刚弹出来这一小会儿不认格子点击。
     * 目的是"开面板那一下的连点/余指"不要误点到格子上（尤其双击第二下会落在面板中心 = 收起）。
     */
    private var inputArmedAt = 0L
    private var pressedCell = -1
    /** 闲置时的球体不透明度：默认 170，可在设置里调（core/Config.idleAlpha） */
    private fun idleAlphaCfg(): Float = host.config().idleAlpha.coerceIn(30, 255).toFloat()
    private var idleAlpha = 255f
    private var lastPanel: PanelKind = PanelKind.ACTIONS

    private val handler = Handler(Looper.getMainLooper())
    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    /**
     * 闲置检测不再用一次性 postDelayed（任何一次 phase 顺序/取消的疏漏都会让它永远不再触发，
     * 表现就是"半透明和贴边半隐时好时坏"）。改成 500ms 自循环的 ticker：
     * 只在「收起态 + 到了闲置点」时动作，动作一次就把 idleAt 顶到 MAX，等下次交互再重置。
     */
    private var idleAt = Long.MAX_VALUE
    private val ticker = object : Runnable {
        override fun run() {
            if (phase is Phase.Collapsed && idleAt != Long.MAX_VALUE &&
                SystemClock.uptimeMillis() >= idleAt
            ) {
                applyIdleLook()
            }
            handler.postDelayed(this, 500)
        }
    }

    private fun applyIdleLook() {
        // 按钮浮出来这段时间算"活动态"：不能把球变成半透明、更不能贴边藏半颗，
        // 否则按钮会跟着一颗变灰/缩到屏幕外 —— 用户看到的就是"收回去半透明隐藏时按钮还在"。
        // 这里把闲置点往后推，等按钮收回（hideButtonState 的收尾会重新计时）再走原逻辑。
        if (buttonMorph > 0.01f) {
            idleAt = SystemClock.uptimeMillis() + maxOf(host.config().halfHideDelayMs.toLong(), 800L)
            return
        }
        idleAt = Long.MAX_VALUE
        val cfg = host.config()
        if (cfg.dimWhenIdle && idleAlpha > idleAlphaCfg()) {
            idleAlpha = idleAlphaCfg()
            invalidate()
        }
        if (cfg.halfHideOnIdle) host.onIdleHalfHide()
    }
    private val longPressRunnable = Runnable {
        if (phase is Phase.Collapsed && !dragging && !longPressFired) {
            longPressFired = true
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            host.onBallLongPress()
        }
    }

    // 手势中间变量
    private var dragging = false
    private var longPressFired = false
    /** 最近一次拖动结束的时间：抬起后极短时间内的那一下不当作点击，避免"拖完顺手把面板点开" */
    private var dragEndedAt = 0L
    /** 按在球外的空白区：这一整条手势都不响应（返回 false 拦不住后续事件，只能自己吞掉） */
    private var ignoreGesture = false
    /** 拖动看门狗：窗口跟着手指跑，偶尔会被系统掐掉后续事件，太久没 MOVE 就当作松手收尾 */
    private val dragWatchdog = Runnable { if (dragging) endDrag() }
    private var downRawX = 0f
    private var downRawY = 0f
    /** 按下时刻：滑动必须"快"，慢拖还是拖球 */
    private var downAt = 0L
    private var ballStartX = 0f
    private var ballStartY = 0f
    private var pendingTap: Runnable? = null

    // ---- 对外接口 ----

    fun updateGeometry(
        screen: Rect,
        usable: Rect,
        ballCenter: PointF,
        originX: Float,
        originY: Float,
        drawOffsetX: Float = 0f,
        halfFrac: Float = 0f
    ) {
        this.drawOffsetX = drawOffsetX
        this.halfFrac = halfFrac
        this.screen.set(screen)
        this.usable.set(usable)
        this.ballCenter.set(ballCenter)
        this.originX = originX
        this.originY = originY
        invalidate()
    }

    /** 面板窗口里直接以"已展开"状态出现，不走 0→1 动画（窗口尺寸本来就是面板大小） */
    fun showPanelStatic(kind: PanelKind) {
        lastPanel = kind
        phase = Phase.Open(kind)
        progress = 1f
        panelMorph = 1f
        invalidate()
    }

    /** 弹出/收起用不同的缩放锚点（见 [morphFromBall]） */
    fun setMorphPivotAtBall(atBall: Boolean) {
        if (morphFromBall == atBall) return
        morphFromBall = atBall
        invalidate()
    }

    /** 收起动画用的：1 = 完整面板，0 = 已合拢（画在 canvas 里，不动窗口属性） */
    fun setPanelMorph(m: Float) {
        val v = m.coerceIn(0f, 1f)
        if (v == panelMorph) return
        panelMorph = v
        invalidate()
    }

    /**
     * 面板入场：格子按"离中心格多远"依次亮起，配合窗口整体从球心放大，
     * 做出开源悬浮面板那种"从球里散开"的层次（不是九格同时硬闪一下）。
     */
    fun animateCellsIn(durationMs: Long = 240) {
        if (!panelOnly) return
        animatePanelIn(durationMs, PathInterpolator(0.2f, 0.72f, 0.2f, 1f))
    }

    /**
     * 面板入场：**一条进度**同时驱动"整体从球心长出来（panelMorph 0→1）"和"格子依次亮起"。
     * 以前是面板一出现就 100%、只有格子在淡入，读起来就是"啪一下弹出个满尺寸的板子"。
     *
     * 入场一开始 panelMorph 是 0（44% 大小、全透明），所以窗口 add 进来的第一帧什么都看不见，
     * 不可能闪出"半透明中间态"；随后按给定曲线长到 100%。格子留到进度 35% 之后才开始亮，
     * 这样"板子先成形、图标再落位"，层次是开源悬浮面板那种感觉。
     */
    fun animatePanelIn(durationMs: Long, interpolator: Interpolator) {
        if (!panelOnly) return
        appearAnimator?.cancel()
        appearAnimator = null
        // 展开过程中不接受格子点击：不然连点第二下会落在面板中心（= 收起）
        inputArmedAt = SystemClock.uptimeMillis() + durationMs + INPUT_GUARD_MS
        swapPulse = 1f
        if (durationMs <= 0L) {
            panelMorph = 1f
            cellAppear = 1f
            inputArmedAt = SystemClock.uptimeMillis() + INPUT_GUARD_MS
            invalidate()
            return
        }
        panelMorph = 0f
        cellAppear = 0f
        val anim = ValueAnimator.ofFloat(0f, 1f)
        anim.duration = durationMs
        anim.interpolator = interpolator
        anim.addUpdateListener { setPanelOpenProgress(it.animatedValue as Float) }
        appearAnimator = anim
        anim.start()
    }

    /** 入场进度：panelMorph 直接跟随，格子延后到 35% 才开始（0→1 映射到后 65%） */
    private fun setPanelOpenProgress(t: Float) {
        val v = t.coerceIn(0f, 1f)
        panelMorph = v
        cellAppear = ((v - 0.35f) / 0.65f).coerceIn(0f, 1f)
        invalidate()
    }

    /**
     * 单击第一下：按钮从球面上浮出来（缩放 + 淡入，跟面板弹出同一条曲线/时长）。
     * 球保持原样当底座，**不是**球变成按钮。
     */
    fun showButtonState(durationMs: Long, interpolator: Interpolator) {
        if (panelOnly) return
        animateButtonTo(1f, durationMs, interpolator)
    }

    /** 收回按钮（第二下点了按钮、开始弹面板、拖动、归零时都走这里） */
    fun hideButtonState() {
        if (panelOnly) return
        if (buttonMorph <= 0f && buttonAnimator == null) return
        animateButtonTo(0f, 130L, PathInterpolator(0.2f, 0.7f, 0.2f, 1f))
    }

    private fun animateButtonTo(target: Float, durationMs: Long, interpolator: Interpolator) {
        buttonAnimator?.cancel()
        buttonAnimator = null
        if (durationMs <= 0L) {
            buttonMorph = target
            invalidate()
            return
        }
        val from = buttonMorph
        val anim = ValueAnimator.ofFloat(from, target)
        anim.duration = durationMs
        anim.interpolator = interpolator
        anim.addUpdateListener {
            buttonMorph = (it.animatedValue as Float).coerceIn(0f, 1f)
            invalidate()
        }
        buttonAnimator = anim
        anim.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (animation !== buttonAnimator) return
                buttonAnimator = null
                buttonMorph = target
                invalidate()
                // 按钮收回去之后，球的半透明/贴边半隐才重新计时 —— 恢复原来的闲置逻辑
                if (target <= 0f) restartIdleTimer()
            }
        })
        anim.start()
    }

    fun open(kind: PanelKind) {
        lastPanel = kind
        val current = phase
        if (current is Phase.Open && current.kind == kind) return
        swapPulse = 1f
        animateTo(1f, Phase.Opening(kind)) { setPhase(Phase.Open(kind)) }
    }

    /** 已展开时在两个面板之间原地切换（原版这里会直接失效，点收藏没反应） */
    fun switchPanel(kind: PanelKind) {
        val current = phase
        if (current is Phase.Open && current.kind == kind) return
        lastPanel = kind
        if (current !is Phase.Open) {
            open(kind)
            return
        }
        setPhase(Phase.Open(kind))
        pressedCell = -1
        swapAnimator?.cancel()
        val anim = ValueAnimator.ofFloat(0f, 1f)
        anim.duration = 170
        anim.interpolator = PathInterpolator(0.2f, 0.8f, 0.2f, 1f)
        anim.addUpdateListener {
            swapPulse = it.animatedValue as Float
            invalidate()
        }
        anim.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                swapPulse = 1f
                invalidate()
            }
        })
        swapAnimator = anim
        anim.start()
    }

    fun close() {
        val kind = phase.panelKind ?: lastPanel
        animateTo(0f, Phase.Closing(kind)) { setPhase(Phase.Collapsed) }
    }

    /** 配置变化 / 屏幕变化 / 服务销毁时强制归零，保证永远不会停在中间态 */
    fun resetToCollapsed() {
        animator?.cancel()
        animator = null
        swapAnimator?.cancel()
        swapAnimator = null
        appearAnimator?.cancel()
        appearAnimator = null
        buttonAnimator?.cancel()
        buttonAnimator = null
        buttonMorph = 0f
        swapPulse = 1f
        cellAppear = 1f
        inputArmedAt = 0L
        progress = 0f
        pressedCell = -1
        setPhase(Phase.Collapsed)
        invalidate()
    }

    val isExpandedOrExpanding: Boolean get() = phase.isOpenish

    // ---- 尺寸与几何 ----

    private val density: Float get() = resources.displayMetrics.density

    private fun dp(v: Int): Float = v * density

    private fun ballSize(): Float = dp(host.config().ballSizeDp)

    private fun panelSize(): Float = dp(host.config().panelSizeDp)

    private fun lerpColor(from: Int, to: Int, t: Float): Int = Color.argb(
        lerp(Color.alpha(from).toFloat(), Color.alpha(to).toFloat(), t).toInt(),
        lerp(Color.red(from).toFloat(), Color.red(to).toFloat(), t).toInt(),
        lerp(Color.green(from).toFloat(), Color.green(to).toFloat(), t).toInt(),
        lerp(Color.blue(from).toFloat(), Color.blue(to).toFloat(), t).toInt()
    )

    /** 展开后的面板矩形：以球心为中心，夹在安全区内 */
    fun panelRect(target: RectF = RectF()): RectF {
        val size = panelSize()
        val half = size / 2f
        val minX = usable.left + size * 0f
        val maxX = usable.right.toFloat()
        var left = (ballCenter.x - half).coerceIn(minX, (maxX - size).coerceAtLeast(minX))
        var top = (ballCenter.y - half).coerceIn(
            usable.top.toFloat(),
            (usable.bottom - size).toFloat().coerceAtLeast(usable.top.toFloat())
        )
        // 安全区比面板还小时，退化成贴边
        if (left + size > maxX) left = maxX - size
        if (top + size > usable.bottom) top = usable.bottom - size
        target.set(left, top, left + size, top + size)
        return target
    }

    private fun cellEdge(size: Float): Float = size * 0.062f

    /** 命中测试，入参是屏幕坐标 */
    private fun cellAt(sx: Float, sy: Float): Int {
        val rect = panelRect()
        if (!rect.contains(sx, sy)) return -1
        val pad = cellEdge(rect.width())
        val cell = (rect.width() - pad * 2f) / 3f
        val col = ((sx - rect.left - pad) / cell).toInt().coerceIn(0, 2)
        val row = ((sy - rect.top - pad) / cell).toInt().coerceIn(0, 2)
        return row * 3 + col
    }

    // ---- 绘制 ----

    override fun onDraw(canvas: Canvas) {
        canvas.save()
        canvas.translate(-originX + drawOffsetX, -originY)
        // 面板收起：在自己 canvas 里朝球心缩小 + 淡出（窗口级 alpha/scale 全程是 1）。
        // 放在最外层：整块面板（含底色、格子、图标）一起缩、一起淡，绝不出现"半透明小面板"
        // 这种要靠窗口属性才成立的中间态。
        val morph = if (panelOnly) panelMorph.coerceIn(0f, 1f) else 1f
        val morphing = morph < 0.999f
        if (morphing) {
            // 透明度走 sqrt(morph)：进度到 25% 就已经 50% 不透明、50% 时 71%，
            // 肉眼看是"一块完整的板子快速实化"，而不是"半透明的一层在闪"
            // （线性 alpha 在低进度段太虚，正是之前被读成"闪"的原因）。
            val layer = (sqrt(morph) * 255f).toInt().coerceIn(0, 255)
            canvas.saveLayerAlpha(null, layer)
            // 弹出：从面板自己的中心放大，而且只从 86% 起（Material 弹层那种轻微 pop），
            // 绝不从"小面板"一路长成大面板 —— 那正是上一版被读成"缩一半又放大"的东西。
            // 收起：朝球心缩到 42%，读作"收进球里"。
            val start = if (morphFromBall) PANEL_CLOSE_MIN else PANEL_OPEN_MIN
            val s = start + (1f - start) * morph
            if (morphFromBall) {
                canvas.scale(s, s, ballCenter.x, ballCenter.y)
            } else {
                val pr = panelRect()
                canvas.scale(s, s, pr.centerX(), pr.centerY())
            }
        }
        val cfg = host.config()
        val ball = ballSize()
        val panel = panelSize()
        // 面板和球现在是两个独立窗口：各自的 t 恒为 0 / 1，不再有"一颗球长成面板"的中间态
        val t = if (panelOnly) 1f else 0f
        val bm = if (panelOnly) 0f else buttonMorph.coerceIn(0f, 1f)

        val target = panelRect()
        // 面板和球不是同心的：球贴边时面板被往里挤，两个中心差几十 dp（实测 200dp 面板差 ~76dp）。
        // 尺寸和位移必须用**同一个**缓动值，否则四条边不单调，看着就像一颗球在屏幕上滑。
        // 这里用 p = t²：收起时先快速缩（那时体量还大，看不出位移），后段已经缩到球大小、
        // 就贴在球的位置收进去，不再是"小球从屏幕中间飞回边上"。
        val p = t * t
        // 果冻感：收缩中段给一个 ±4% 的轻抖（两端归零），收尾必须严格回到 1.0，
        // 否则球停在边上时会被窗口/屏幕边缘切掉一条边
        val wobble = (t * (1f - t) * 4f).coerceIn(0f, 1f)
        val jelly = 1f + 0.04f * sin((t * 3.6f * PI).toFloat()) * wobble
        val size = lerp(ball, panel, p) * jelly
        val cx = lerp(ballCenter.x, target.centerX(), p)
        val cy = lerp(ballCenter.y, target.centerY(), p)
        // 收起态永远是正圆；展开时才变成面板的圆角矩形
        // pad：绘制内缩一点，保证描边/衬边完整落在窗口里（窗口尺寸就是球直径，画到边就被裁成直边）
        val pad = 1.4f * density
        val corner = lerp(ball / 2f - pad, dp(18).coerceAtMost(panel / 2f), p)

        val body = RectF(
            cx - size / 2f + pad, cy - size / 2f + pad,
            cx + size / 2f - pad, cy + size / 2f - pad
        )

        // 外圈衬边：让深色球在深色壁纸上也有轮廓（半径已被 pad 收进去，不会再被窗口切掉）
        fillPaint.color = 0x38000000
        val halo = 1.2f * density
        canvas.drawRoundRect(
            RectF(body.left - halo, body.top - halo, body.right + halo, body.bottom + halo),
            corner + halo, corner + halo, fillPaint
        )

        // 球底色：默认跟随图标样式自带的配色，用户设了「球底色」就以它为准
        val ballBase = if (cfg.ballColor != 0) cfg.ballColor else cfg.glyph.baseColor
        fillPaint.color = lerpColor(ballBase, cfg.panelColor, t)
        // 收起态闲置时半透明；但贴边半隐时半透明会让白色背景上的半圆变成一团灰，
        // 所以按 halfFrac 把透明度补回不透明，半隐时看到的是实心深色半圆
        val baseAlpha = if (t <= 0.001f) idleAlpha.toInt() else 255
        // 闲置半透明要连图标、描边一起淡，否则球身淡了、同心圆还是全亮，看着根本不"半透明"
        val idleFade = (idleAlpha / 255f).coerceIn(0f, 1f)
        // 半透明和贴边半隐是两件事，同时生效：半隐时球身也保持半透明，
        // 不要为了"半圆好看"把它强行补成不透明，否则用户会觉得"半透明根本没生效"
        fillPaint.alpha = baseAlpha
        canvas.drawRoundRect(body, corner, corner, fillPaint)

        // 收起态再补一圈浅色描边
        if (t < 0.6f) {
            strokePaint.style = Paint.Style.STROKE
            strokePaint.strokeWidth = 1.2f * density
            strokePaint.color = withAlpha(cfg.iconColor, ((1f - t / 0.6f) * 130 * idleFade).toInt())
            canvas.drawRoundRect(body, corner, corner, strokePaint)
        }

        // 收起态的球面图标，随展开淡出；半隐时也一起淡掉，只留一个干净的半圆贴边
        // 半隐时图标只留一点点（0.45），既不会在边上出现"半个靶心"的切口感，也不至于
        // 变成一颗完全空白的小圆片，让人认不出这是什么
        val glyphFade = (1f - halfFrac * 0.55f).coerceIn(0f, 1f)
        // 图标只在「球已经完全收好、静止在边上」之后才画：
        //   · 面板一弹出来图标立刻消失（原版就是这样，面板上没有小球图标）
        //   · 整个收起动画期间一律不画（连最后一段也不画），否则图标会先出现在窗口左上角
        //     再"移"到球心 —— 那是因为换窗那一帧绘制原点还是旧窗口的
        //   · 换窗结束、窗口 alpha 从 0 淡到 1 的时候，球和图标是一起亮起来的
        val settledBall = phase is Phase.Collapsed || phase is Phase.Dragging || phase is Phase.Snapping
        if (settledBall && glyphFade > 0.01f) {
            // 按钮浮出来时球面图标让位（球身不动，只淡掉图标）
            val alpha = (255 * glyphFade * idleFade * (1f - bm)).toInt().coerceIn(0, 255)
            val custom = if (cfg.glyph == BallGlyph.CUSTOM) CustomGlyph.load(cfg.customGlyphPath) else null
            BallGlyphPainter.draw(canvas, cfg.glyph, cx, cy, size / 2f - pad, alpha, cfg.iconColor, custom)
        }

        if (bm > 0.001f) drawButtonFace(canvas, cfg, cx, cy, size / 2f - pad, bm, idleFade)
        if (t > 0.12f) drawCells(canvas, cfg, RectF(body), t)
        if (morphing) canvas.restore()
        canvas.restore()
    }

    /**
     * 浮在球面上的按钮：略小于球、带投影和强调色细环、中间画 singleTap 那个动作的图标。
     * 缩放从 0.62 起（不是 0，读起来是"从球里顶出来"而不是"凭空画一个"），透明度跟随进度。
     */
    private fun drawButtonFace(
        canvas: Canvas, cfg: Config, cx: Float, cy: Float, ballR: Float, m: Float, fade: Float
    ) {
        val r = ballR * 0.86f
        // 浮起的缩放：0.62 → 1.0，末段稍微收一点，避免"啪"地弹到满
        val s = 0.62f + 0.38f * m
        canvas.save()
        canvas.scale(s, s, cx, cy)
        fillPaint.style = Paint.Style.FILL
        // 投影：让按钮读起来是"浮在球上"，不是贴在球面
        fillPaint.color = Color.argb((90 * m).toInt().coerceIn(0, 255), 0, 0, 0)
        canvas.drawCircle(cx, cy + 1.6f * density, r + 0.8f * density, fillPaint)
        fillPaint.color = cfg.panelColor
        fillPaint.alpha = (255 * fade).toInt().coerceIn(0, 255)
        canvas.drawCircle(cx, cy, r, fillPaint)
        // 强调色细环
        strokePaint.style = Paint.Style.STROKE
        strokePaint.strokeWidth = 1.6f * density
        strokePaint.color = withAlpha(cfg.accentColor, (235 * fade).toInt().coerceIn(0, 255))
        canvas.drawCircle(cx, cy, r - 0.9f * density, strokePaint)
        // 图标 = 单击动作
        val action = cfg.singleTap
        if (action != ActionId.NONE) {
            val iconSize = r * 0.94f
            Glyphs.draw(
                canvas, iconPaint, action,
                cx - iconSize / 2f, cy - iconSize / 2f, iconSize,
                withAlpha(cfg.iconColor, (255 * m * fade).toInt().coerceIn(0, 255))
            )
        }
        canvas.restore()
    }

    private fun drawCells(canvas: Canvas, cfg: Config, body: RectF, t: Float) {
        val panel = phase.panelKind ?: lastPanel
        val baseAlpha = ((t - 0.12f) / 0.88f).coerceIn(0f, 1f) * (0.28f + 0.72f * swapPulse)
        val pad = cellEdge(body.width())
        val cell = (body.width() - pad * 2f) / 3f
        val iconSize = cell * 0.44f
        textPaint.textSize = resources.displayMetrics.scaledDensity * 9f

        for (i in 0 until 9) {
            val col = i % 3
            val row = i / 3
            // 入场：离中心格越远的格子越晚亮（角 0.42 的延迟，边 0.30，中心 0）。
            // **只淡入、不缩放** —— 每格先缩 0.86 再放大，读起来像"面板缩了一下又放大"，
            // 用户已经点名否掉了；面板本身出现就是 100%，不要在这上面叠二段缩放。
            val dist = if (panelOnly) hypot(col - 1f, row - 1f) / 1.4142f else 0f
            val delay = 0.42f * dist
            val local = if (delay <= 0f) cellAppear
            else ((cellAppear - delay) / (1f - delay)).coerceIn(0f, 1f)
            val a = baseAlpha * local
            if (a <= 0.005f) continue

            val left = body.left + pad + col * cell
            val top = body.top + pad + row * cell
            val cxc = left + cell / 2f
            val cyc = top + cell / 2f


            if (pressedCell == i) {
                highlightPaint.color = cfg.accentColor
                highlightPaint.alpha = (46 * a).toInt()
                val hr = cell * 0.5f
                canvas.drawRoundRect(
                    RectF(cxc - hr, cyc - hr, cxc + hr, cyc + hr),
                    hr * 0.45f, hr * 0.45f, highlightPaint
                )
            }

            val action = cfg.actionAt(panel, i)
            val isEmpty = when (panel) {
                PanelKind.ACTIONS -> action == ActionId.NONE && i != 4
                PanelKind.FAVORITES -> i != 4 && cfg.favoritePackageAt(i) == null
            }

            when {
                isEmpty -> {
                    fillPaint.color = cfg.iconColor
                    fillPaint.alpha = (40 * a).toInt()
                    canvas.drawCircle(cxc, cyc, cell * 0.055f, fillPaint)
                }

                panel == PanelKind.FAVORITES && i != 4 -> {
                    val bmp = host.favoriteIcon(i)
                    if (bmp != null) {
                        val s = cell * 0.52f
                        val dst = RectF(cxc - s / 2f, cyc - s / 2f - cell * 0.06f, cxc + s / 2f, cyc + s / 2f - cell * 0.06f)
                        fillPaint.alpha = (255 * a).toInt()
                        canvas.drawBitmap(bmp, null, dst, fillPaint)
                    }
                }

                i == 4 && action == ActionId.NONE -> {
                    // 中心格 = 收起
                    iconPaint.style = Paint.Style.STROKE
                    iconPaint.strokeWidth = cell * 0.07f
                    iconPaint.strokeCap = Paint.Cap.ROUND
                    iconPaint.color = cfg.iconColor
                    iconPaint.alpha = (255 * a).toInt()
                    val r = cell * 0.13f
                    canvas.drawLine(cxc - r, cyc - r, cxc + r, cyc + r, iconPaint)
                    canvas.drawLine(cxc + r, cyc - r, cxc - r, cyc + r, iconPaint)
                }

                else -> {
                    iconPaint.alpha = (255 * a).toInt()
                    Glyphs.draw(
                        canvas, iconPaint, action,
                        cxc - iconSize / 2f, cyc - iconSize / 2f - cell * 0.03f,
                        iconSize, withAlpha(cfg.iconColor, (255 * a).toInt())
                    )
                }
            }

            // 文字标签
            if (a > 0.75f) {
                val label = when {
                    panel == PanelKind.FAVORITES && i != 4 -> host.favoriteLabel(i)
                    i == 4 && action == ActionId.NONE -> "收起"
                    else -> action.short
                }
                if (!label.isNullOrEmpty()) {
                    textPaint.color = withAlpha(cfg.iconColor, (200 * ((a - 0.75f) / 0.25f)).toInt())
                    // 按格子宽度省略，而不是硬截前 4 个字
                    val shown = TextUtils.ellipsize(label, textPaint, cell * 0.92f, TextUtils.TruncateAt.END).toString()
                    canvas.drawText(shown, cxc, top + cell * 0.90f, textPaint)
                }
            }
        }
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    // ---- 状态机 ----

    private fun setPhase(next: Phase) {
        if (phase == next) return
        val previous = phase
        // 先落 phase 再起计时器：restartIdleTimer 里要靠 phase 判断"现在是收起态"，
        // 顺序反了它就一直看到旧 phase（Closing/Open），闲置半隐永远不被 arm
        phase = next
        if (next is Phase.Collapsed) restartIdleTimer()
        if (previous is Phase.Open || next is Phase.Open) pressedCell = -1
        host.onPhaseChanged(next)
        invalidate()
    }

    private fun animateTo(target: Float, during: Phase, onEnd: () -> Unit) {
        animator?.cancel()
        val duration = (host.config().animMs * abs(target - progress)).toLong()
        setPhase(during)
        if (duration <= 0) {
            progress = target
            invalidate()
            onEnd()
            return
        }
        val anim = ValueAnimator.ofFloat(progress, target)
        anim.duration = duration
        anim.interpolator = PathInterpolator(0.22f, 0.72f, 0.2f, 1f)
        anim.addUpdateListener {
            progress = it.animatedValue as Float
            invalidate()
        }
        anim.addListener(object : AnimatorListenerAdapter() {
            private var cancelled = false
            override fun onAnimationCancel(animation: Animator) {
                cancelled = true
            }

            override fun onAnimationEnd(animation: Animator) {
                if (!cancelled) onEnd()
            }
        })
        animator = anim
        anim.start()
    }

    // ---- 手势 ----

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_OUTSIDE -> {
                // 拖动中手指跑出小窗口时系统只会补 OUTSIDE，不会补 UP；
                // 不收尾的话球就停在半路、永远不吸附
                if (ignoreGesture) {
                    ignoreGesture = false
                    return true
                }
                if (dragging) return true
                if (phase.isOpenish) host.onDismiss()
                return true
            }

            MotionEvent.ACTION_DOWN -> {
                ignoreGesture = false
                downRawX = event.rawX
                downRawY = event.rawY
                downAt = SystemClock.uptimeMillis()
                ballStartX = ballCenter.x
                ballStartY = ballCenter.y
                // 贴边半隐的球只露一半，窗口却还是整颗那么宽：落在球外的按下直接忽略，
                // 免得"看不见的那半颗"也吃触摸（返回 false 拦不住后续 MOVE，只能整条手势吞掉）
                if (phase is Phase.Collapsed) {
                    val r = dp(host.config().ballSizeDp) / 2f
                    val cx = ballCenter.x + drawOffsetX
                    if (hypot(event.rawX - cx, event.rawY - ballCenter.y) > r) {
                        ignoreGesture = true
                        return true
                    }
                }
                idleAlpha = 255f
                idleAt = Long.MAX_VALUE
                host.onBallTouchDown()
                if (phase.isOpenish) {
                    // 入场保护期内的按下不给高亮，也不记命中格
                    pressedCell = if (armedNow()) cellAt(event.rawX, event.rawY) else -1
                    invalidate()
                    return true
                }
                // 拖动过程中被系统重新下发一次 DOWN（窗口跟着手指挪，手势偶尔会被打断）：
                // 只把基准点对齐到当前位置，继续这次拖动，绝不能当成"新的一次点击"
                if (!dragging) {
                    longPressFired = false
                    handler.postDelayed(longPressRunnable, ViewConfiguration.getLongPressTimeout().toLong())
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (ignoreGesture) return true
                if (phase.isOpenish) return true
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                if (!dragging) {
                    val moved = hypot(dx, dy)
                    // 手指一动就不该再算长按；原来只在超过 slop 后才取消，
                    // 慢拖的前半秒会先把长按触发掉（长按设成打开菜单时就是"拖到一半面板自己弹出来"）
                    if (moved > slop * 0.5f) handler.removeCallbacks(longPressRunnable)
                    if (moved > slop) {
                        dragging = true
                        setPhase(Phase.Dragging)
                        host.onBallDragStart()
                    }
                }
                if (dragging) {
                    host.onBallDrag(ballStartX + dx, ballStartY + dy)
                    handler.removeCallbacks(dragWatchdog)
                    handler.postDelayed(dragWatchdog, 700L)
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                handler.removeCallbacks(longPressRunnable)
                if (ignoreGesture) {
                    ignoreGesture = false
                    return true
                }
                if (dragging) {
                    if (trySwipe(event.rawX, event.rawY)) return true
                    endDrag()
                    return true
                }
                if (phase.isOpenish) {
                    val index = pressedCell
                    pressedCell = -1
                    invalidate()
                    // 入场保护期：这一下既不算点格子、也不算点空白，直接丢掉。
                    // 否则"连点两下开面板"的第二下会落在面板中心（= 收起），看着像双击被识别错了。
                    if (!armedNow()) return true
                    if (index >= 0) host.onCellTap(phase.panelKind ?: lastPanel, index) else host.onEmptyTap()
                    return true
                }
                // 刚拖完的那一下不点开面板
                if (SystemClock.uptimeMillis() - dragEndedAt < 260L) {
                    restartIdleTimer()
                    return true
                }
                // 半隐时按下会先弹回整颗，但这一下照样算一次正常点击（不用点两下）
                if (!longPressFired) handleTap()
                restartIdleTimer()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(longPressRunnable)
                handler.removeCallbacks(dragWatchdog)
                if (ignoreGesture) {
                    ignoreGesture = false
                    return true
                }
                pressedCell = -1
                if (dragging) {
                    endDrag()
                } else {
                    restartIdleTimer()
                }
                invalidate()
                return true
            }
        }
        return true
    }

    /**
     * 拖动收尾。除了吸附，还必须把 phase 从 Dragging 归一回收起态 ——
     * 以前没人做这一步，拖完一次球就永远停在 Dragging：闲置变透明 / 贴边半隐 / 展开
     * 都以 "phase 是 Collapsed" 为前提，于是"隐藏延迟怎么调都不生效"。
     */
    private fun endDrag() {
        handler.removeCallbacks(dragWatchdog)
        dragging = false
        dragEndedAt = SystemClock.uptimeMillis()
        if (phase.isOpenish) host.onDragAbortPanel()
        setPhase(Phase.Collapsed)
        host.onBallDragEnd()
        restartIdleTimer()
    }

    /**
     * 松手时判一次滑动：必须是"又快又直"的一划（距离 > 球径 1.15 倍、耗时 < 450ms、主轴占优），
     * 而且那个方向确实绑了动作。判成滑动就把球放回原地（不吸附、不写配置）再执行动作。
     * 没绑的方向、慢拖、斜拖都照旧走拖动收尾，所以不改老习惯。
     */
    private fun trySwipe(upX: Float, upY: Float): Boolean {
        val dx = upX - downRawX
        val dy = upY - downRawY
        val ax = abs(dx)
        val ay = abs(dy)
        val dist = hypot(dx, dy)
        if (dist < dp(host.config().ballSizeDp) * 1.15f) return false
        if (SystemClock.uptimeMillis() - downAt > SWIPE_MAX_MS) return false
        val minor = min(ax, ay)
        val major = max(ax, ay)
        if (minor > 0f && major / minor < 1.35f) return false
        val dir = when {
            ax >= ay -> if (dx > 0f) SwipeDir.RIGHT else SwipeDir.LEFT
            else -> if (dy > 0f) SwipeDir.DOWN else SwipeDir.UP
        }
        if (!host.swipeBound(dir)) return false
        handler.removeCallbacks(dragWatchdog)
        dragging = false
        dragEndedAt = SystemClock.uptimeMillis()
        if (phase.isOpenish) host.onDragAbortPanel()
        setPhase(Phase.Collapsed)
        host.onBallDragAbort(ballStartX, ballStartY)
        host.onBallSwipe(dir)
        restartIdleTimer()
        return true
    }

    /** 面板是否已过入场保护期（过了才认点击） */
    private fun armedNow(): Boolean = SystemClock.uptimeMillis() >= inputArmedAt

    private fun handleTap() {
        val cfg = host.config()
        if (cfg.doubleTap == ActionId.NONE) {
            host.onBallTap()
            return
        }
        val existing = pendingTap
        if (existing == null) {
            val runnable = Runnable {
                pendingTap = null
                host.onBallTap()
            }
            pendingTap = runnable
            postDelayed(runnable, ViewConfiguration.getDoubleTapTimeout().toLong())
        } else {
            removeCallbacks(existing)
            pendingTap = null
            host.onBallDoubleTap()
        }
    }

    /** 每次交互结束后重新计时，延迟取配置值；graceMs 用于刚被叫醒后的宽限期 */
    fun restartIdleTimer(graceMs: Long = 0L) {
        if (panelOnly) return
        if (phase !is Phase.Collapsed) {
            idleAt = Long.MAX_VALUE
            return
        }
        val delay = maxOf(host.config().halfHideDelayMs.toLong(), graceMs)
        idleAt = SystemClock.uptimeMillis() + delay
    }

    /** 交互（含被叫醒、拖回整颗）时清掉闲置观感，重新计时 */
    fun wakeFromIdle(graceMs: Long = 0L) {
        if (idleAlpha < 255f) {
            idleAlpha = 255f
            invalidate()
        }
        restartIdleTimer(graceMs)
    }

    /**
     * 球贴着屏幕边（尤其是半隐时，露出的那半边完全落在系统的"边缘返回"手势区里）时，
     * 从球上按下再横向拖，会被系统的 edge-swipe 手势监控直接抢走 —— 实测 InputDispatcher
     * 会打出 "Channel [Gesture Monitor] edge-swipe is stealing touch"，我们收到 ACTION_CANCEL。
     * 这里把球的矩形登记成"系统手势排除区"（每个应用上限 200dp，一颗球远小于），
     * 保证在球上按下时不会被系统的边缘手势截胡。
     */
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (panelOnly) return
        if (w > 0 && h > 0) {
            systemGestureExclusionRects = listOf(android.graphics.Rect(0, 0, w, h))
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (panelOnly) return
        restartIdleTimer()
        handler.postDelayed(ticker, 500)
    }

    override fun onDetachedFromWindow() {
        handler.removeCallbacks(ticker)
        handler.removeCallbacksAndMessages(null)
        animator?.cancel()
        appearAnimator?.cancel()
        appearAnimator = null
        super.onDetachedFromWindow()
    }

    private companion object {
        /** 滑动必须在按下后这么快松手（慢拖=拖球，不算滑动） */
        private const val SWIPE_MAX_MS = 450L
        /** 面板弹出后的入场保护窗口：这段时间内的点击不算格子/空白 */
        const val INPUT_GUARD_MS = 180L

        /**
         * 收起时面板缩到多小（朝球心缩）：0.42 ≈ 一半偏小，配上淡出正好"收进球里"。
         * 缩放和淡出都画在自己的 canvas 里，窗口级 alpha/scale 恒为 1。
         */
        const val PANEL_CLOSE_MIN = 0.42f
        /** 弹出时的起始比例：只放大 14%，是"轻微 pop"而不是"从小长到大" */
        const val PANEL_OPEN_MIN = 0.86f
    }
}
