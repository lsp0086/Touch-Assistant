package com.local.touchassistant.overlay

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.cos
import kotlin.math.sin

/**
 * 悬浮球上的图标样式。每种样式自带一个底色，整颗球看起来是一枚小徽章。
 *
 * 画风统一按「羊了个羊」那种卡通萌系来做：圆胖的轮廓、奶油白/糖果色、眼睛带高光、
 * 统一加腮红，所有元素都收在 0.8r 以内，不会被球边裁掉。
 * 底色都调成低饱和的粉彩：橘子的底色原来是 0xF0821E，橘得太重，现在改成奶油底。
 */
enum class BallGlyph(val label: String, val baseColor: Int) {
    /** 默认：iOS 那种一圈一圈往里收 */
    RINGS("同心圆", 0xFF1C1C1E.toInt()),
    DOTS("三点", 0xFF33323A.toInt()),
    ORANGE("橙子", 0xFFFFF3E2.toInt()),
    LAMB("小羊", 0xFFC7E8DA.toInt()),
    PAW("猫爪", 0xFFFFDCE7.toInt()),
    MOON("月亮", 0xFF3C4771.toInt()),
    STAR("小星星", 0xFF8F7CF0.toInt()),
    /** 用户自己导入的 SVG / 图片（球心画那张图，底色由「球底色」决定） */
    CUSTOM("自定义", 0xFF2B2B30.toInt());

    companion object {
        fun of(name: String?): BallGlyph =
            entries.firstOrNull { it.name == name } ?: RINGS
    }
}

/** 全部用 Path 现画，不引资源、不用位图，任意尺寸都清晰。 */
object BallGlyphPainter {

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val tmpPath = Path()

    /** 萌系五官用的固定色 */
    private const val INK = 0xFF3B2F2A.toInt()      // 眼睛/嘴：暖黑
    private const val BLUSH = 0xFFFF9AA2.toInt()    // 腮红
    private const val CREAM = 0xFFFFFBF2.toInt()

    private fun al(color: Int, base: Int, a: Int): Int = (base * a / 255).coerceIn(0, 255).let {
        (color and 0x00FFFFFF) or (it shl 24)
    }

    fun draw(
        canvas: Canvas,
        glyph: BallGlyph,
        cx: Float,
        cy: Float,
        r: Float,
        alpha: Int,
        iconColor: Int,
        custom: android.graphics.Bitmap? = null
    ) {
        if (alpha <= 0 || r <= 0f) return
        val a = alpha.coerceIn(0, 255)
        canvas.save()
        // 裁到球内，圆胖的形状不会画到圆外面
        tmpPath.reset()
        tmpPath.addCircle(cx, cy, r * 0.995f, Path.Direction.CW)
        canvas.clipPath(tmpPath)
        when (glyph) {
            BallGlyph.RINGS -> drawRings(canvas, cx, cy, r, a, iconColor)
            BallGlyph.DOTS -> drawDots(canvas, cx, cy, r, a)
            BallGlyph.ORANGE -> drawOrange(canvas, cx, cy, r, a)
            BallGlyph.LAMB -> drawLamb(canvas, cx, cy, r, a)
            BallGlyph.PAW -> drawPaw(canvas, cx, cy, r, a)
            BallGlyph.MOON -> drawMoon(canvas, cx, cy, r, a)
            BallGlyph.STAR -> drawStar(canvas, cx, cy, r, a)
            BallGlyph.CUSTOM -> drawCustom(canvas, cx, cy, r, a, custom)
        }
        canvas.restore()
    }

    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    /** 导入的图标：等比铺满球心 0.78 直径的方框，透明背景直接叠在球底色上 */
    private fun drawCustom(c: Canvas, cx: Float, cy: Float, r: Float, a: Int, bmp: android.graphics.Bitmap?) {
        if (bmp == null || bmp.isRecycled) {
            // 还没导入或解码失败：画个中性占位，别留一颗空球
            fill.color = 0xFFFFFFFF.toInt()
            fill.alpha = (a * 0.6f).toInt()
            c.drawCircle(cx, cy, r * 0.32f, fill)
            return
        }
        val side = r * 0.78f
        val dst = RectF(cx - side, cy - side, cx + side, cy + side)
        bmpPaint.alpha = a
        c.drawBitmap(bmp, null, dst, bmpPaint)
    }

    // ---------- 公共小零件：萌系五官 ----------

    /** 一对带高光的圆眼睛，在 (x0/x1, y) */
    private fun eyes(c: Canvas, cx: Float, cy: Float, dx: Float, r: Float, a: Int, radius: Float = 0.085f) {
        fill.color = INK
        fill.alpha = a
        for (sign in intArrayOf(-1, 1)) {
            c.drawCircle(cx + sign * dx, cy, r * radius, fill)
        }
        // 高光：眼睛左上一点白，整张脸立刻"活"起来
        fill.color = 0xFFFFFFFF.toInt()
        fill.alpha = (235 * a) / 255
        for (sign in intArrayOf(-1, 1)) {
            c.drawCircle(cx + sign * dx - r * radius * 0.30f, cy - r * radius * 0.34f, r * radius * 0.34f, fill)
        }
    }

    /** 腮红 */
    private fun blush(c: Canvas, cx: Float, cy: Float, dx: Float, r: Float, a: Int) {
        fill.color = BLUSH
        fill.alpha = (95 * a) / 255
        for (sign in intArrayOf(-1, 1)) {
            c.drawCircle(cx + sign * dx, cy, r * 0.085f, fill)
        }
    }

    /** 小弯嘴（开口朝下的笑） */
    private fun smile(c: Canvas, cx: Float, cy: Float, r: Float, a: Int, width: Float = 0.16f) {
        stroke.color = INK
        stroke.alpha = (210 * a) / 255
        stroke.strokeWidth = r * 0.042f
        tmpPath.reset()
        tmpPath.addArc(
            RectF(cx - r * width, cy - r * width * 0.9f, cx + r * width, cy + r * width * 0.9f),
            20f, 140f
        )
        c.drawPath(tmpPath, stroke)
    }

    /** 一个四角闪光 */
    private fun sparkle(c: Canvas, x: Float, y: Float, size: Float, a: Int) {
        fill.color = 0xFFFFFFFF.toInt()
        fill.alpha = (200 * a) / 255
        tmpPath.reset()
        tmpPath.moveTo(x, y - size)
        tmpPath.quadTo(x + size * 0.20f, y - size * 0.20f, x + size, y)
        tmpPath.quadTo(x + size * 0.20f, y + size * 0.20f, x, y + size)
        tmpPath.quadTo(x - size * 0.20f, y + size * 0.20f, x - size, y)
        tmpPath.quadTo(x - size * 0.20f, y - size * 0.20f, x, y - size)
        c.drawPath(tmpPath, fill)
    }

    // ---------- 同心圆（默认） ----------
    private fun drawRings(c: Canvas, cx: Float, cy: Float, r: Float, a: Int, color: Int) {
        stroke.color = color
        val rings = floatArrayOf(0.74f, 0.52f, 0.30f)
        val widths = floatArrayOf(0.085f, 0.072f, 0.060f)
        val alphas = intArrayOf(90, 150, 210)
        for (i in rings.indices) {
            stroke.alpha = (alphas[i] * a) / 255
            stroke.strokeWidth = r * widths[i]
            c.drawCircle(cx, cy, r * rings[i], stroke)
        }
        fill.color = color
        fill.alpha = a
        c.drawCircle(cx, cy, r * 0.115f, fill)
    }

    // ---------- 三点：三颗带高光的糖果珠 ----------
    private fun drawDots(c: Canvas, cx: Float, cy: Float, r: Float, a: Int) {
        val beads = listOf(
            Triple(-0.33f, 0.035f, 0xFFF6C5D0.toInt()),
            Triple(0f, -0.02f, 0xFFFFF3D6.toInt()),
            Triple(0.33f, 0.035f, 0xFFC9E7F7.toInt())
        )
        for ((dx, dy, color) in beads) {
            val x = cx + r * dx
            val y = cy + r * dy
            fill.color = color
            fill.alpha = a
            c.drawCircle(x, y, r * 0.135f, fill)
            // 高光
            fill.color = 0xFFFFFFFF.toInt()
            fill.alpha = (200 * a) / 255
            c.drawCircle(x - r * 0.04f, y - r * 0.05f, r * 0.045f, fill)
        }
    }

    // ---------- 橙子：奶油底 + 圆胖的橙子 + 表情 ----------
    private fun drawOrange(c: Canvas, cx: Float, cy: Float, r: Float, a: Int) {
        val body = r * 0.58f
        // 果身（下深上浅，做出圆鼓鼓的立体感）
        fill.color = 0xFFFFB265.toInt()
        fill.alpha = a
        c.drawCircle(cx, cy + r * 0.04f, body, fill)
        fill.color = 0xFFFFC98A.toInt()
        fill.alpha = (200 * a) / 255
        c.drawCircle(cx - r * 0.10f, cy - r * 0.06f, body * 0.78f, fill)
        // 描边：稍微深一点的橘，卡通风要靠这一圈
        stroke.color = 0xFFE08A3F.toInt()
        stroke.alpha = (215 * a) / 255
        stroke.strokeWidth = r * 0.045f
        c.drawCircle(cx, cy + r * 0.04f, body, stroke)
        // 顶部叶子 + 小梗
        fill.color = 0xFF7FC46B.toInt()
        fill.alpha = a
        tmpPath.reset()
        tmpPath.addOval(RectF(cx - r * 0.20f, cy - r * 0.66f, cx + r * 0.16f, cy - r * 0.46f), Path.Direction.CW)
        c.save()
        c.rotate(-16f, cx - r * 0.02f, cy - r * 0.56f)
        c.drawPath(tmpPath, fill)
        c.restore()
        stroke.color = 0xFF8A6A3A.toInt()
        stroke.alpha = a
        stroke.strokeWidth = r * 0.05f
        c.drawLine(cx + r * 0.02f, cy - r * 0.50f, cx + r * 0.05f, cy - r * 0.38f, stroke)
        // 表情
        eyes(c, cx, cy + r * 0.02f, r * 0.19f, r, a)
        blush(c, cx, cy + r * 0.17f, r * 0.31f, r, a)
        smile(c, cx, cy + r * 0.12f, r, a, 0.13f)
        sparkle(c, cx + r * 0.38f, cy - r * 0.22f, r * 0.075f, a)
    }

    // ---------- 小羊：蓬蓬羊毛 + 奶油脸 + 表情 ----------
    private fun drawLamb(c: Canvas, cx: Float, cy: Float, r: Float, a: Int) {
        // 耳朵（压在羊毛下面）
        fill.color = 0xFFE7C6A8.toInt()
        fill.alpha = a
        for (sign in intArrayOf(-1, 1)) {
            val ex = cx + sign * r * 0.50f
            val ey = cy + r * 0.02f
            tmpPath.reset()
            tmpPath.addOval(RectF(ex - r * 0.16f, ey - r * 0.10f, ex + r * 0.16f, ey + r * 0.10f), Path.Direction.CW)
            c.save()
            c.rotate(sign * 22f, ex, ey)
            c.drawPath(tmpPath, fill)
            c.restore()
        }
        // 羊毛：一圈云朵
        fill.color = CREAM
        fill.alpha = a
        val puff = r * 0.19f
        val ring = r * 0.47f
        for (i in 0 until 10) {
            val rad = Math.toRadians(i * 36.0)
            c.drawCircle(cx + (cos(rad) * ring).toFloat(), cy + (sin(rad) * ring).toFloat(), puff, fill)
        }
        // 脸
        fill.color = 0xFFF6DFC4.toInt()
        fill.alpha = a
        tmpPath.reset()
        tmpPath.addOval(RectF(cx - r * 0.40f, cy - r * 0.33f, cx + r * 0.40f, cy + r * 0.43f), Path.Direction.CW)
        c.drawPath(tmpPath, fill)
        // 表情
        eyes(c, cx, cy - r * 0.03f, r * 0.155f, r, a, 0.082f)
        blush(c, cx, cy + r * 0.15f, r * 0.245f, r, a)
        smile(c, cx, cy + r * 0.09f, r, a, 0.12f)
        // 头顶一撮卷毛
        stroke.color = CREAM
        stroke.alpha = a
        stroke.strokeWidth = r * 0.055f
        tmpPath.reset()
        tmpPath.moveTo(cx - r * 0.06f, cy - r * 0.36f)
        tmpPath.quadTo(cx + r * 0.10f, cy - r * 0.52f, cx + r * 0.20f, cy - r * 0.40f)
        c.drawPath(tmpPath, stroke)
    }

    // ---------- 猫爪：四个肉垫 + 大掌垫，粉色内垫 ----------
    private fun drawPaw(c: Canvas, cx: Float, cy: Float, r: Float, a: Int) {
        val pad = CREAM
        // 掌垫
        fill.color = pad
        fill.alpha = a
        tmpPath.reset()
        tmpPath.addOval(RectF(cx - r * 0.40f, cy + r * 0.02f, cx + r * 0.40f, cy + r * 0.58f), Path.Direction.CW)
        c.drawPath(tmpPath, fill)
        // 四个脚趾
        val toes = listOf(-0.44f to -0.34f, -0.16f to -0.52f, 0.16f to -0.52f, 0.44f to -0.34f)
        for ((i, t) in toes.withIndex()) {
            val (tx, ty) = t
            val x = cx + r * tx
            val y = cy + r * ty
            fill.color = pad
            fill.alpha = a
            tmpPath.reset()
            tmpPath.addOval(RectF(x - r * 0.155f, y - r * 0.175f, x + r * 0.155f, y + r * 0.175f), Path.Direction.CW)
            c.save()
            c.rotate(if (i < 2) -16f else 16f, x, y)
            c.drawPath(tmpPath, fill)
            c.restore()
            // 粉色小肉垫
            fill.color = 0xFFF9A7BC.toInt()
            fill.alpha = (200 * a) / 255
            c.drawCircle(x, y + r * 0.02f, r * 0.075f, fill)
        }
        // 掌垫里的三颗小肉垫
        for (dx in listOf(-0.17f, 0f, 0.17f)) {
            fill.color = 0xFFF9A7BC.toInt()
            fill.alpha = (190 * a) / 255
            c.drawCircle(cx + r * dx, cy + r * 0.30f + (if (dx == 0f) -r * 0.04f else 0f), r * 0.075f, fill)
        }
        sparkle(c, cx + r * 0.46f, cy - r * 0.36f, r * 0.085f, a)
    }

    // ---------- 月亮：睡着的月牙 ----------
    private fun drawMoon(c: Canvas, cx: Float, cy: Float, r: Float, a: Int) {
        // 月亮
        fill.color = 0xFFFFD976.toInt()
        fill.alpha = a
        val moon = Path()
        moon.addCircle(cx - r * 0.04f, cy + r * 0.06f, r * 0.60f, Path.Direction.CW)
        val cut = Path()
        cut.addCircle(cx + r * 0.34f, cy - r * 0.12f, r * 0.54f, Path.Direction.CW)
        moon.op(cut, Path.Op.DIFFERENCE)
        c.drawPath(moon, fill)
        // 闭着的眼睛（两条小弧）
        stroke.color = 0xFF7A5620.toInt()
        stroke.alpha = (220 * a) / 255
        stroke.strokeWidth = r * 0.045f
        for (sign in intArrayOf(-1, 1)) {
            val ex = cx - r * 0.16f + sign * r * 0.14f
            tmpPath.reset()
            tmpPath.addArc(RectF(ex - r * 0.075f, cy + r * 0.02f, ex + r * 0.075f, cy + r * 0.14f), 200f, 140f)
            c.drawPath(tmpPath, stroke)
        }
        // 腮红 + 笑
        fill.color = BLUSH
        fill.alpha = (95 * a) / 255
        c.drawCircle(cx - r * 0.30f, cy + r * 0.24f, r * 0.075f, fill)
        stroke.color = 0xFF7A5620.toInt()
        stroke.alpha = (210 * a) / 255
        stroke.strokeWidth = r * 0.040f
        tmpPath.reset()
        tmpPath.addArc(RectF(cx - r * 0.12f, cy + r * 0.18f, cx + r * 0.02f, cy + r * 0.32f), 20f, 130f)
        c.drawPath(tmpPath, stroke)
        // 星星
        sparkle(c, cx + r * 0.42f, cy + r * 0.46f, r * 0.095f, a)
        sparkle(c, cx + r * 0.52f, cy + r * 0.06f, r * 0.06f, a)
    }

    // ---------- 小星星：圆胖五角星 + 表情 ----------
    private fun drawStar(c: Canvas, cx: Float, cy: Float, r: Float, a: Int) {
        fill.color = 0xFFFFD94F.toInt()
        fill.alpha = a
        stroke.color = 0xFFFFD94F.toInt()
        stroke.alpha = a
        // 先描一圈很粗的同色边，让五个角变成圆角（卡通风的关键）
        stroke.strokeWidth = r * 0.20f
        tmpPath.reset()
        val outer = r * 0.50f
        val inner = r * 0.245f
        for (i in 0 until 10) {
            val rad = Math.toRadians(-90.0 + i * 36.0)
            val radius = if (i % 2 == 0) outer else inner
            val x = cx + (cos(rad) * radius).toFloat()
            val y = cy + (sin(rad) * radius).toFloat()
            if (i == 0) tmpPath.moveTo(x, y) else tmpPath.lineTo(x, y)
        }
        tmpPath.close()
        c.drawPath(tmpPath, stroke)
        c.drawPath(tmpPath, fill)
        // 表情
        eyes(c, cx, cy + r * 0.02f, r * 0.155f, r, a, 0.078f)
        blush(c, cx, cy + r * 0.16f, r * 0.255f, r, a)
        smile(c, cx, cy + r * 0.10f, r, a, 0.115f)
        sparkle(c, cx + r * 0.44f, cy - r * 0.42f, r * 0.085f, a)
    }
}
