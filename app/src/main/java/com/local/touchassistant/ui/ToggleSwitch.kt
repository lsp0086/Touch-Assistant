package com.local.touchassistant.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import android.view.animation.PathInterpolator
import kotlin.math.min

/**
 * 自己画的开关。
 *
 * 之前直接用 [androidx.appcompat.widget.SwitchCompat]，轨道被拦腰截断、圆点比轨道还大还跑到轨道外面
 * （`splitTrack` + 主题缩放的组合问题），看着像没画完。这里干脆用两块矩形 + 一个圆点自己画：
 * 轨道 44×26dp，圆点 20dp，圆点在小半径内跑，任何主题下都一样。
 */
class ToggleSwitch(context: Context) : View(context) {

    var onToggle: ((Boolean) -> Unit)? = null

    var isOn: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            animateTo(if (value) 1f else 0f)
        }

    private var frac = 0f
    private var animator: ValueAnimator? = null

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFFFFFFFF.toInt()
    }
    private val thumbEdgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(0.6f)
        color = 0x1A000000
    }
    private val track = RectF()

    private val trackH = dp(26f)
    private val trackW = dp(44f)
    private val inset = dp(1.5f)
    private val thumbR = dp(10f)

    init {
        isClickable = true
        isFocusable = true
        contentDescription = null
    }

    private fun dp(v: Float) = v * resources.displayMetrics.density

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(
            resolve(widthMeasureSpec, (trackW + inset * 2).toInt()),
            resolve(heightMeasureSpec, dp(30f).toInt())
        )
    }

    private fun resolve(spec: Int, want: Int): Int {
        val size = MeasureSpec.getSize(spec)
        return when (MeasureSpec.getMode(spec)) {
            MeasureSpec.EXACTLY -> size
            MeasureSpec.AT_MOST -> min(size, want)
            else -> want
        }
    }

    private fun animateTo(target: Float) {
        animator?.cancel()
        val from = frac
        if (from == target) {
            invalidate()
            return
        }
        val a = ValueAnimator.ofFloat(from, target)
        a.duration = 160
        a.interpolator = PathInterpolator(0.2f, 0.72f, 0.2f, 1f)
        a.addUpdateListener {
            frac = it.animatedValue as Float
            invalidate()
        }
        animator = a
        a.start()
    }

    override fun onDraw(canvas: Canvas) {
        val h = trackH
        val w = trackW
        val left = (width - w) / 2f
        val top = (height - h) / 2f
        track.set(left, top, left + w, top + h)

        // 轨道颜色在「灰」和「强调色」之间过渡
        val off = 0xFFE3E3EA.toInt()
        trackPaint.color = lerpColor(off, ACCENT_COLOR, frac)
        val r = h / 2f
        canvas.drawRoundRect(track, r, r, trackPaint)

        // 圆点在轨道内侧来回跑，永远不会跑到轨道外面
        val cx = left + inset + thumbR + frac * (w - (inset + thumbR) * 2f)
        val cy = top + h / 2f
        canvas.drawCircle(cx, cy, thumbR, thumbPaint)
        canvas.drawCircle(cx, cy, thumbR, thumbEdgePaint)
    }

    private fun lerpColor(a: Int, b: Int, t: Float): Int {
        val f = t.coerceIn(0f, 1f)
        val ar = (a shr 16) and 0xFF
        val ag = (a shr 8) and 0xFF
        val ab = a and 0xFF
        val br = (b shr 16) and 0xFF
        val bg = (b shr 8) and 0xFF
        val bb = b and 0xFF
        val r = (ar + (br - ar) * f).toInt()
        val g = (ag + (bg - ag) * f).toInt()
        val bl = (ab + (bb - ab) * f).toInt()
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or bl
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        alpha = if (enabled) 1f else 0.4f
    }

    override fun performClick(): Boolean {
        val next = !isOn
        isOn = next
        onToggle?.invoke(next)
        return super.performClick()
    }
}
