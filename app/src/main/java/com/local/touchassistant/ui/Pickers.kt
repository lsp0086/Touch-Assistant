package com.local.touchassistant.ui

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.local.touchassistant.action.ActionId
import com.local.touchassistant.overlay.BallGlyph
import com.local.touchassistant.overlay.BallGlyphPainter

object Pickers {

    private var appCache: List<Pair<String, String>>? = null

    fun action(context: Context, current: ActionId, onPick: (ActionId) -> Unit) {
        val items = ActionId.selectable
        val labels = items.map { id ->
            val note = id.requirementNote
            if (note == null) id.title else "${id.title} · $note"
        }.toTypedArray()
        val checked = items.indexOf(current).coerceAtLeast(0)
        AlertDialog.Builder(context)
            .setTitle("选择动作")
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                onPick(items[which])
                dialog.dismiss()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /** 通用单选列表：文案 + 下标，设置页里那些小枚举都用它 */
    fun choice(
        context: Context,
        title: String,
        labels: List<String>,
        currentIndex: Int,
        onPick: (Int) -> Unit
    ) {
        AlertDialog.Builder(context)
            .setTitle(title)
            .setSingleChoiceItems(labels.toTypedArray(), currentIndex.coerceIn(0, labels.size - 1)) { dialog, which ->
                onPick(which)
                dialog.dismiss()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    fun app(context: Context, current: String?, onPick: (String?) -> Unit) {
        val apps = loadApps(context)
        val labels = ArrayList<String>()
        labels.add("清除该位置")
        apps.forEach { labels.add(it.second) }
        val checked = if (current == null) 0 else apps.indexOfFirst { it.first == current } + 1
        AlertDialog.Builder(context)
            .setTitle("选择应用")
            .setSingleChoiceItems(labels.toTypedArray(), checked) { dialog, which ->
                onPick(if (which == 0) null else apps[which - 1].first)
                dialog.dismiss()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /** 图标选择：每个选项直接画出成品小球，选之前就能看到长什么样 */
    fun glyph(
        context: Context,
        current: BallGlyph,
        customPath: String? = null,
        onPick: (BallGlyph) -> Unit
    ) {
        val customBmp = com.local.touchassistant.core.CustomGlyph.load(customPath)
        // 没有导入过文件就不显示「自定义」这一格，免得出现一个空球
        val entries = BallGlyph.entries.filter { it != BallGlyph.CUSTOM || customBmp != null }
        val grid = GridLayout(context).apply {
            columnCount = 3
            setPadding(context.dp(12), context.dp(12), context.dp(12), context.dp(8))
        }
        lateinit var dialog: AlertDialog
        for (g in entries) {
            val cell = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(context.dp(6), context.dp(10), context.dp(6), context.dp(10))
                background = if (g == current) {
                    GradientDrawable().apply {
                        cornerRadius = context.dp(16).toFloat()
                        setColor(0x14000000)
                        setStroke(context.dp(2), ACCENT_COLOR)
                    }
                } else {
                    GradientDrawable().apply {
                        cornerRadius = context.dp(16).toFloat()
                        setColor(Color.TRANSPARENT)
                    }
                }
                isClickable = true
                setOnClickListener {
                    onPick(g)
                    dialog.dismiss()
                }
            }
            cell.addView(
                GlyphPreview(context, g, if (g == BallGlyph.CUSTOM) customBmp else null),
                LinearLayout.LayoutParams(context.dp(60), context.dp(60))
            )
            cell.addView(TextView(context).apply {
                text = g.label
                textSize = 12f
                gravity = Gravity.CENTER
                setTextColor(TEXT_COLOR)
                setPadding(0, context.dp(8), 0, 0)
            })
            grid.addView(cell, GridLayout.LayoutParams().apply {
                width = context.dp(96)
                height = GridLayout.LayoutParams.WRAP_CONTENT
            })
        }
        dialog = AlertDialog.Builder(context)
            .setTitle("选择图标")
            .setView(grid)
            .setNegativeButton("取消", null)
            .create()
        dialog.show()
    }

    /** 支持 #RRGGBB / #AARRGGBB 两种写法，也接受省略 # 和 3 位简写 */
    fun parseColor(text: String): Int? {
        val raw = text.trim().removePrefix("#").removePrefix("0x").removePrefix("0X")
        val hex = when (raw.length) {
            3 -> buildString { raw.forEach { append(it).append(it) } }
            4 -> buildString { raw.forEach { append(it).append(it) } }   // #ARGB
            6, 8 -> raw
            else -> return null
        }
        if (hex.any { it.digitToIntOrNull(16) == null }) return null
        val v = hex.toLong(16)
        return when (hex.length) {
            6 -> (0xFF000000L or v).toInt()
            8 -> v.toInt()
            else -> null
        }
    }

    fun color(context: Context, current: Int, onPick: (Int) -> Unit) {
        val palette = intArrayOf(
            0xFF1C1C1E.toInt(), 0xFF2C2C2E.toInt(), 0xFF3A3A3C.toInt(), 0xFF8E8E93.toInt(),
            0xFFF2F2F7.toInt(), 0xFFFFFFFF.toInt(), 0xFF4C8DFF.toInt(), 0xFF34C759.toInt(),
            0xFFFF9F0A.toInt(), 0xFFFF3B30.toInt(), 0xFFAF52DE.toInt(), 0xFF00C7BE.toInt()
        )
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(16), context.dp(8), context.dp(16), context.dp(4))
        }
        val grid = GridLayout(context).apply { columnCount = 4 }
        lateinit var dialog: AlertDialog
        for (color in palette) {
            val swatch = View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(color)
                    if (color == current) setStroke(context.dp(3), ACCENT_COLOR)
                    else setStroke(context.dp(1), 0x22000000)
                }
                setOnClickListener {
                    onPick(color)
                    dialog.dismiss()
                }
            }
            grid.addView(
                swatch,
                GridLayout.LayoutParams().apply {
                    width = context.dp(44)
                    height = context.dp(44)
                    setMargins(context.dp(8), context.dp(8), context.dp(8), context.dp(8))
                }
            )
        }
        root.addView(grid)

        // 自定义色值：调色盘只有 12 个预设，用户想精确指定某个品牌色就没路了
        // 提示里用 6 位 RGB（不透明），8 位 ARGB 太长且对纯色没意义
        val curHex = String.format("#%06X", 0xFFFFFF and current)
        val hexRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, context.dp(14), 0, context.dp(2))
        }
        val preview = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(current)
                setStroke(context.dp(1), 0x22000000)
            }
        }
        hexRow.addView(preview, LinearLayout.LayoutParams(context.dp(28), context.dp(28)))
        val input = android.widget.EditText(context).apply {
            // 留空 + 提示当前值：预填再全选会被输入法拼成"半旧半新"的乱值
            hint = "输入 $curHex，或点上面色盘"
            setHintTextColor(SUB_COLOR)
            textSize = 14f
            setSingleLine()
            setPadding(context.dp(10), 0, 0, 0)
        }
        hexRow.addView(input, LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(hexRow)
        val tip = TextView(context).apply {
            text = "支持 #RRGGBB（不透明）和 #AARRGGBB（带透明度）"
            textSize = 12f
            setTextColor(SUB_COLOR)
            setPadding(0, context.dp(4), 0, context.dp(8))
        }
        root.addView(tip)

        input.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) {
                val c = parseColor(s?.toString() ?: "")
                (preview.background as? GradientDrawable)?.setColor(c ?: 0x00000000)
            }
        })

        dialog = AlertDialog.Builder(context)
            .setTitle("选择颜色")
            .setView(root)
            .setPositiveButton("用这个色值", null)
            .setNegativeButton("取消", null)
            .create()
        dialog.show()
        // 用自定义点击覆盖默认行为：色值输错时留在对话框里让人改，而不是直接关掉
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val c = parseColor(input.text.toString())
            if (c == null) {
                android.widget.Toast.makeText(context, "色值格式不对，示例 #FF8800", android.widget.Toast.LENGTH_SHORT).show()
            } else {
                dialog.dismiss()
                onPick(c)
            }
        }
    }

    fun toHex(color: Int): String = String.format("#%08X", color)

    fun choose(context: Context, title: String, options: List<String>, current: Int, onPick: (Int) -> Unit) {
        AlertDialog.Builder(context)
            .setTitle(title)
            .setSingleChoiceItems(options.toTypedArray(), current) { dialog, which ->
                onPick(which)
                dialog.dismiss()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun loadApps(context: Context): List<Pair<String, String>> {
        appCache?.let { return it }
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val list = pm.queryIntentActivities(intent, 0)
            .asSequence()
            .mapNotNull { it.activityInfo?.packageName }
            .distinct()
            .map { pkg -> pkg to runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg) }
            .sortedBy { it.second.lowercase() }
            .toList()
        appCache = list
        return list
    }

    /** 供设置页显示用 */
    fun quickLabel(context: Context, pkg: String?): String {
        if (pkg.isNullOrEmpty()) return "未设置"
        return runCatching {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg)
    }

    /** 预览用的小球：底色 + 图标，跟悬浮球收起态完全一样的画法 */
    private class GlyphPreview(
        context: Context,
        private val glyph: BallGlyph,
        private val custom: android.graphics.Bitmap? = null,
        private val ballColor: Int = 0
    ) : View(context) {
        private val fill = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        private val halo = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)

        override fun onDraw(canvas: android.graphics.Canvas) {
            val r = minOf(width, height) / 2f - context.dp(3)
            val cx = width / 2f
            val cy = height / 2f
            halo.color = 0x22000000
            canvas.drawCircle(cx, cy, r + context.dp(2), halo)
            fill.color = if (ballColor != 0) ballColor else glyph.baseColor
            canvas.drawCircle(cx, cy, r, fill)
            BallGlyphPainter.draw(canvas, glyph, cx, cy, r, 255, 0xFFFFFFFF.toInt(), custom)
        }
    }

    @Suppress("unused")
    private fun centerText(context: Context, text: String): TextView =
        TextView(context).apply {
            this.text = text
            gravity = Gravity.CENTER
            setTextColor(TEXT_COLOR)
        }

    @Suppress("unused")
    private fun wrap(v: View): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
}
