package com.local.touchassistant.action

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF

/**
 * 极简内置图标集：全部用 Canvas 原语在 24×24 的归一化坐标里画，
 * 不依赖任何位图/字体资源，换色只要改 Paint，天然支持主题色。
 */
object Glyphs {

    fun draw(
        canvas: Canvas,
        paint: Paint,
        id: ActionId,
        left: Float,
        top: Float,
        size: Float,
        color: Int
    ) {
        if (id == ActionId.NONE) return
        val u = size / 24f
        fun x(v: Float) = left + v * u
        fun y(v: Float) = top + v * u

        paint.isAntiAlias = true
        paint.color = color
        paint.strokeWidth = 1.9f * u
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        paint.style = Paint.Style.STROKE
        paint.pathEffect = null

        val p = Path()

        when (id) {
            ActionId.NONE -> Unit

            ActionId.OPEN_MENU -> {
                paint.style = Paint.Style.FILL
                for (cx in floatArrayOf(6f, 12f, 18f)) {
                    for (cy in floatArrayOf(6f, 12f, 18f)) {
                        canvas.drawCircle(x(cx), y(cy), 1.7f * u, paint)
                    }
                }
            }

            ActionId.HOME -> {
                p.moveTo(x(3.5f), y(11f)); p.lineTo(x(12f), y(4f)); p.lineTo(x(20.5f), y(11f))
                p.moveTo(x(6f), y(9.2f)); p.lineTo(x(6f), y(20f)); p.lineTo(x(18f), y(20f)); p.lineTo(x(18f), y(9.2f))
                canvas.drawPath(p, paint)
            }

            ActionId.BACK -> {
                p.moveTo(x(14.5f), y(4.5f)); p.lineTo(x(7f), y(12f)); p.lineTo(x(14.5f), y(19.5f))
                canvas.drawPath(p, paint)
            }

            ActionId.RECENTS -> {
                canvas.drawRoundRect(RectF(x(4f), y(5f), x(20f), y(19f)), 2.6f * u, 2.6f * u, paint)
                p.moveTo(x(4f), y(9f)); p.lineTo(x(20f), y(9f))
                canvas.drawPath(p, paint)
            }

            ActionId.PREVIOUS_APP -> {
                p.moveTo(x(12.5f), y(6f)); p.lineTo(x(6.5f), y(12f)); p.lineTo(x(12.5f), y(18f))
                p.moveTo(x(19f), y(6f)); p.lineTo(x(13f), y(12f)); p.lineTo(x(19f), y(18f))
                canvas.drawPath(p, paint)
            }

            ActionId.SPLIT_SCREEN -> {
                canvas.drawRoundRect(RectF(x(3.5f), y(5f), x(20.5f), y(19f)), 2.4f * u, 2.4f * u, paint)
                p.moveTo(x(12f), y(5f)); p.lineTo(x(12f), y(19f))
                canvas.drawPath(p, paint)
            }

            ActionId.SCREENSHOT -> {
                p.moveTo(x(4f), y(9f)); p.lineTo(x(4f), y(4f)); p.lineTo(x(9f), y(4f))
                p.moveTo(x(15f), y(4f)); p.lineTo(x(20f), y(4f)); p.lineTo(x(20f), y(9f))
                p.moveTo(x(20f), y(15f)); p.lineTo(x(20f), y(20f)); p.lineTo(x(15f), y(20f))
                p.moveTo(x(9f), y(20f)); p.lineTo(x(4f), y(20f)); p.lineTo(x(4f), y(15f))
                canvas.drawPath(p, paint)
            }

            ActionId.POWER_MENU -> {
                val r = RectF(x(4f), y(4.5f), x(20f), y(20.5f))
                canvas.drawArc(r, -64f, 308f, false, paint)
                p.moveTo(x(12f), y(3f)); p.lineTo(x(12f), y(11f))
                canvas.drawPath(p, paint)
            }

            ActionId.NOTIFICATIONS -> {
                p.moveTo(x(5.5f), y(17.5f)); p.lineTo(x(18.5f), y(17.5f))
                p.moveTo(x(7.5f), y(17.5f))
                p.cubicTo(x(7.5f), y(9f), x(8.5f), y(4.5f), x(12f), y(4.5f))
                p.cubicTo(x(15.5f), y(4.5f), x(16.5f), y(9f), x(16.5f), y(17.5f))
                p.moveTo(x(10.3f), y(20f)); p.lineTo(x(13.7f), y(20f))
                canvas.drawPath(p, paint)
            }

            ActionId.QUICK_SETTINGS -> {
                for (row in 0..2) {
                    val cy = 6.5f + row * 5.5f
                    p.moveTo(x(4f), y(cy)); p.lineTo(x(20f), y(cy))
                }
                canvas.drawPath(p, paint)
                paint.style = Paint.Style.FILL
                canvas.drawCircle(x(9f), y(6.5f), 2.1f * u, paint)
                canvas.drawCircle(x(15.5f), y(12f), 2.1f * u, paint)
                canvas.drawCircle(x(8f), y(17.5f), 2.1f * u, paint)
            }

            ActionId.KEYBOARD_SWITCH -> {
                canvas.drawRoundRect(RectF(x(3f), y(7f), x(21f), y(17f)), 2.4f * u, 2.4f * u, paint)
                paint.style = Paint.Style.FILL
                for (i in 0..3) {
                    canvas.drawCircle(x(7.5f + i * 3f), y(10.5f), 0.9f * u, paint)
                }
                p.moveTo(x(8f), y(14.5f)); p.lineTo(x(16f), y(14.5f))
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 1.6f * u
                canvas.drawPath(p, paint)
            }

            ActionId.SYNC_TOGGLE -> {
                canvas.drawArc(RectF(x(3.5f), y(3.5f), x(20.5f), y(20.5f)), 200f, 130f, false, paint)
                canvas.drawArc(RectF(x(3.5f), y(3.5f), x(20.5f), y(20.5f)), 20f, 130f, false, paint)
                paint.style = Paint.Style.FILL
                p.reset()
                p.moveTo(x(4.2f), y(7.6f)); p.lineTo(x(8.6f), y(9.6f)); p.lineTo(x(4.6f), y(11.8f)); p.close()
                canvas.drawPath(p, paint)
                p.reset()
                p.moveTo(x(19.8f), y(16.4f)); p.lineTo(x(15.4f), y(14.4f)); p.lineTo(x(19.4f), y(12.2f)); p.close()
                canvas.drawPath(p, paint)
            }

            ActionId.LOCK_SCREEN -> {
                canvas.drawRoundRect(RectF(x(5.5f), y(10.5f), x(18.5f), y(20.5f)), 2.2f * u, 2.2f * u, paint)
                p.moveTo(x(8f), y(10.5f))
                p.cubicTo(x(8f), y(4f), x(16f), y(4f), x(16f), y(10.5f))
                canvas.drawPath(p, paint)
            }

            ActionId.LOCATION -> {
                canvas.drawCircle(x(12f), y(9.5f), 3.5f * u, paint)
                p.moveTo(x(12f), y(21f)); p.lineTo(x(8.2f), y(13.4f)); p.lineTo(x(15.8f), y(13.4f)); p.close()
                canvas.drawPath(p, paint)
            }

            ActionId.WIFI -> {
                val r1 = RectF(x(2.5f), y(8.5f), x(21.5f), y(27.5f))
                canvas.drawArc(r1, 220f, 100f, false, paint)
                val r2 = RectF(x(5.5f), y(11.5f), x(18.5f), y(24.5f))
                canvas.drawArc(r2, 220f, 100f, false, paint)
                val r3 = RectF(x(8.5f), y(14.5f), x(15.5f), y(21.5f))
                canvas.drawArc(r3, 220f, 100f, false, paint)
                paint.style = Paint.Style.FILL
                canvas.drawCircle(x(12f), y(19.5f), 1.3f * u, paint)
            }

            ActionId.AIRPLANE -> {
                p.moveTo(x(2.5f), y(13.5f)); p.lineTo(x(21.5f), y(9f))
                p.moveTo(x(12f), y(11.4f)); p.lineTo(x(9.5f), y(4.5f)); p.lineTo(x(11.5f), y(4f))
                p.moveTo(x(12f), y(11.4f)); p.lineTo(x(9.5f), y(19f)); p.lineTo(x(11.5f), y(19.5f))
                canvas.drawPath(p, paint)
            }

            ActionId.BLUETOOTH -> {
                p.moveTo(x(8f), y(4f)); p.lineTo(x(16f), y(8.5f)); p.lineTo(x(8f), y(13f))
                canvas.drawPath(p, paint)
                p.moveTo(x(8f), y(19.5f)); p.lineTo(x(16f), y(15f)); p.lineTo(x(8f), y(10.5f))
                canvas.drawPath(p, paint)
                p.moveTo(x(8f), y(3f)); p.lineTo(x(8f), y(21f))
                canvas.drawPath(p, paint)
            }

            ActionId.AUTO_ROTATE -> {
                canvas.drawArc(RectF(x(4f), y(4f), x(20f), y(20f)), -160f, 250f, false, paint)
                paint.style = Paint.Style.FILL
                p.reset()
                p.moveTo(x(11.6f), y(3.4f)); p.lineTo(x(12.6f), y(8.2f)); p.lineTo(x(8.4f), y(6.2f)); p.close()
                canvas.drawPath(p, paint)
            }

            ActionId.OPEN_APP -> {
                paint.style = Paint.Style.FILL
                canvas.drawRoundRect(RectF(x(4f), y(4f), x(10.6f), y(10.6f)), 1.6f * u, 1.6f * u, paint)
                canvas.drawRoundRect(RectF(x(13.4f), y(4f), x(20f), y(10.6f)), 1.6f * u, 1.6f * u, paint)
                canvas.drawRoundRect(RectF(x(4f), y(13.4f), x(10.6f), y(20f)), 1.6f * u, 1.6f * u, paint)
                canvas.drawRoundRect(RectF(x(13.4f), y(13.4f), x(20f), y(20f)), 1.6f * u, 1.6f * u, paint)
            }

            ActionId.FLASHLIGHT -> {
                canvas.drawRoundRect(RectF(x(8.5f), y(3f), x(15.5f), y(10f)), 1.6f * u, 1.6f * u, paint)
                p.moveTo(x(9f), y(10f)); p.lineTo(x(6.5f), y(21f)); p.lineTo(x(17.5f), y(21f)); p.lineTo(x(15f), y(10f))
                canvas.drawPath(p, paint)
            }

            ActionId.MOBILE_DATA -> {
                paint.style = Paint.Style.FILL
                val heights = floatArrayOf(6f, 10f, 14f, 18f)
                for (i in heights.indices) {
                    val left = 4f + i * 4.6f
                    canvas.drawRoundRect(
                        RectF(x(left), y(20f - heights[i]), x(left + 3f), y(20f)),
                        0.8f * u, 0.8f * u, paint
                    )
                }
            }

            ActionId.NIGHT_MODE -> {
                paint.style = Paint.Style.FILL
                val outer = Path().apply { addCircle(x(12f), y(12f), 8.5f * u, Path.Direction.CW) }
                val bite = Path().apply { addCircle(x(16.6f), y(8.4f), 7.4f * u, Path.Direction.CW) }
                val moon = Path().apply {
                    op(outer, bite, Path.Op.DIFFERENCE)
                }
                canvas.drawPath(moon, paint)
            }

            ActionId.CLEAN_BG -> {
                // 扫帚：斜柄 + 帚头 + 两根须
                p.moveTo(x(17.5f), y(3.5f)); p.lineTo(x(10.5f), y(12.5f))
                canvas.drawPath(p, paint)
                paint.style = Paint.Style.FILL
                val broom = Path().apply {
                    moveTo(x(11.2f), y(11.8f))
                    lineTo(x(15.4f), y(15.4f))
                    lineTo(x(12.2f), y(20.4f))
                    lineTo(x(6.6f), y(16.2f))
                    close()
                }
                canvas.drawPath(broom, paint)
            }

            ActionId.FORCE_STOP -> {
                paint.style = Paint.Style.STROKE
                val oct = Path().apply {
                    moveTo(x(7.6f), y(3.5f)); lineTo(x(16.4f), y(3.5f))
                    lineTo(x(20.5f), y(7.6f)); lineTo(x(20.5f), y(16.4f))
                    lineTo(x(16.4f), y(20.5f)); lineTo(x(7.6f), y(20.5f))
                    lineTo(x(3.5f), y(16.4f)); lineTo(x(3.5f), y(7.6f))
                    close()
                }
                canvas.drawPath(oct, paint)
                p.moveTo(x(9f), y(9f)); p.lineTo(x(15f), y(15f))
                p.moveTo(x(15f), y(9f)); p.lineTo(x(9f), y(15f))
                canvas.drawPath(p, paint)
            }

            ActionId.VOLUME_PANEL, ActionId.VOLUME_UP, ActionId.VOLUME_DOWN, ActionId.MUTE -> {
                paint.style = Paint.Style.FILL
                p.reset()
                p.moveTo(x(3.5f), y(9f)); p.lineTo(x(7f), y(9f)); p.lineTo(x(10.5f), y(5f))
                p.lineTo(x(10.5f), y(19f)); p.lineTo(x(7f), y(15f)); p.lineTo(x(3.5f), y(15f)); p.close()
                canvas.drawPath(p, paint)

                paint.style = Paint.Style.STROKE
                when (id) {
                    ActionId.VOLUME_PANEL -> {
                        canvas.drawArc(RectF(x(10f), y(7f), x(17f), y(17f)), -55f, 110f, false, paint)
                        canvas.drawArc(RectF(x(10f), y(4f), x(21f), y(20f)), -55f, 110f, false, paint)
                    }
                    ActionId.VOLUME_UP -> {
                        canvas.drawArc(RectF(x(10f), y(7f), x(17f), y(17f)), -55f, 110f, false, paint)
                        p.reset()
                        p.moveTo(x(19f), y(8f)); p.lineTo(x(19f), y(14f))
                        p.moveTo(x(16f), y(11f)); p.lineTo(x(22f), y(11f))
                        canvas.drawPath(p, paint)
                    }
                    ActionId.VOLUME_DOWN -> {
                        canvas.drawArc(RectF(x(10f), y(7f), x(17f), y(17f)), -55f, 110f, false, paint)
                        p.reset()
                        p.moveTo(x(16f), y(11f)); p.lineTo(x(22f), y(11f))
                        canvas.drawPath(p, paint)
                    }
                    ActionId.MUTE -> {
                        p.reset()
                        p.moveTo(x(16f), y(7.5f)); p.lineTo(x(21f), y(14.5f))
                        p.moveTo(x(21f), y(7.5f)); p.lineTo(x(16f), y(14.5f))
                        canvas.drawPath(p, paint)
                    }
                    else -> Unit
                }
            }

            ActionId.RING_MODE -> {
                p.moveTo(x(9f), y(4.5f)); p.lineTo(x(11.2f), y(8f)); p.lineTo(x(9f), y(12f))
                p.lineTo(x(11.2f), y(16f)); p.lineTo(x(9f), y(19.5f))
                p.moveTo(x(15f), y(4.5f)); p.lineTo(x(17.2f), y(8f)); p.lineTo(x(15f), y(12f))
                p.lineTo(x(17.2f), y(16f)); p.lineTo(x(15f), y(19.5f))
                canvas.drawPath(p, paint)
            }

            ActionId.BRIGHTNESS -> {
                canvas.drawCircle(x(12f), y(12f), 4f * u, paint)
                for (i in 0 until 8) {
                    val a = Math.toRadians((i * 45).toDouble())
                    val sx = (12 + Math.cos(a) * 6.6).toFloat()
                    val sy = (12 + Math.sin(a) * 6.6).toFloat()
                    val ex = (12 + Math.cos(a) * 9.4).toFloat()
                    val ey = (12 + Math.sin(a) * 9.4).toFloat()
                    p.moveTo(x(sx), y(sy)); p.lineTo(x(ex), y(ey))
                }
                canvas.drawPath(p, paint)
            }

            ActionId.FAVORITES_PANEL -> {
                paint.style = Paint.Style.FILL
                p.reset()
                val cx = 12f
                val cy = 12.4f
                for (i in 0 until 10) {
                    val r = if (i % 2 == 0) 9f else 4f
                    val angle = Math.toRadians((-90 + i * 36).toDouble())
                    val px = (cx + Math.cos(angle) * r).toFloat()
                    val py = (cy + Math.sin(angle) * r).toFloat()
                    if (i == 0) p.moveTo(x(px), y(py)) else p.lineTo(x(px), y(py))
                }
                p.close()
                canvas.drawPath(p, paint)
            }
        }
    }
}
