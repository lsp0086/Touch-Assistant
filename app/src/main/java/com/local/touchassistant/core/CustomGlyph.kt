package com.local.touchassistant.core

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Picture
import java.io.File
import java.io.FileInputStream

/**
 * 用户导入的球面图标（SVG / PNG / JPG）。
 *
 * Android 本身不认 SVG，所以引了 androidsvg：先把它渲染成一张位图，再按球心尺寸缩放画上去。
 * 位图按「文件路径 + 版本号」缓存，改文件后 mtime 变了会自动重新解码。
 */
object CustomGlyph {

    private class Entry(val path: String, val size: Int, val stamp: Long, val bmp: Bitmap?)

    private var cached: Entry? = null

    /** 解码时用的基准像素尺寸；真正绘制时会按球半径缩放，所以按 4 倍球径足以保清晰 */
    private const val BASE_SIZE = 320

    fun load(path: String?): Bitmap? {
        if (path.isNullOrEmpty()) return null
        val f = File(path)
        if (!f.isFile) return null
        val stamp = f.lastModified()
        cached?.let { if (it.path == path && it.stamp == stamp) return it.bmp }
        val bmp = runCatching { decode(f) }.getOrNull()
        cached = Entry(path, BASE_SIZE, stamp, bmp)
        return bmp
    }

    fun clear() {
        cached = null
    }

    private fun decode(f: File): Bitmap? {
        // SVG 是文本，先看开头几个字节判断；扩展名不可靠（有些下载器会给成 .bin）
        val isSvg = runCatching {
            f.inputStream().use { ins ->
                val buf = ByteArray(256)
                val n = ins.read(buf)
                val head = String(buf, 0, n.coerceAtLeast(0)).lowercase()
                head.contains("<svg") || head.contains("<?xml")
            }
        }.getOrDefault(false)

        if (isSvg) {
            val picture: Picture = FileInputStream(f).use { ins ->
                com.caverock.androidsvg.SVG.getFromInputStream(ins).renderToPicture(BASE_SIZE, BASE_SIZE)
            }
            val bmp = Bitmap.createBitmap(BASE_SIZE, BASE_SIZE, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.drawPicture(picture)
            return bmp
        }

        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.absolutePath, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
        var sample = 1
        while (opts.outWidth / (sample * 2) >= BASE_SIZE && opts.outHeight / (sample * 2) >= BASE_SIZE) {
            sample *= 2
        }
        val dec = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeFile(f.absolutePath, dec)
    }
}
