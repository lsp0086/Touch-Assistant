package com.local.touchassistant.core

import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore

/**
 * 监听系统截图落盘，用来在「截图 / 长截图」期间把悬浮球临时撤掉。
 *
 * 为什么不用 FLAG_SECURE：它是把窗口整个从画面里抠掉，很多 ROM（MIUI / HyperOS 等）
 * 会在截图和长截图上留一块直角黑方块 —— 用户看到的"黑块"就是它。改成"检测到有人截图，
 * 就把球先撤掉几秒"：截图本身照常成功、也没有黑块。
 *
 * 边界也要说清：
 *  · 正在拍的那一张里，球可能还在（文件是拍完才出现的，检测天然滞后 100~300ms）；
 *  · 但长截图是"先截一张 → 进编辑界面 → 再滚动拼接"，拼接发生在检测之后，
 *    那时球已经撤掉，所以长截图是干净的；
 *  · 台账里新出现的图片才算数，只在「Screenshots 目录 / 名字带 screenshot」时触发，
 *    不会因为相机存图、下载图片而乱闪。
 */
class ScreenshotWatcher(context: Context, private val onShot: () -> Unit) {

    private val resolver = context.applicationContext.contentResolver
    private val handler = Handler(Looper.getMainLooper())
    private var lastSeenId = -1L
    private var started = false

    private val observer = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) = check()
        override fun onChange(selfChange: Boolean, uri: Uri?) = check()
    }

    fun start() {
        if (started) return
        started = true
        // 先记住当前最后一张，避免一开启就把历史截图当成"刚截的"
        lastSeenId = newest()?.id ?: -1L
        runCatching {
            resolver.registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, observer)
        }
    }

    fun stop() {
        if (!started) return
        started = false
        runCatching { resolver.unregisterContentObserver(observer) }
    }

    private fun check() {
        val item = newest() ?: return
        if (item.id == lastSeenId) return
        lastSeenId = item.id
        if (item.isScreenshot) onShot()
    }

    private class Item(val id: Long, val isScreenshot: Boolean)

    private fun newest(): Item? = runCatching {
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.RELATIVE_PATH
        )
        resolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            projection,
            null,
            null,
            "${MediaStore.Images.Media.DATE_ADDED} DESC"
        )?.use { c ->
            if (!c.moveToFirst()) return@use null
            val id = c.getLong(0)
            val name = c.getString(1) ?: ""
            val rel = if (c.columnCount > 2) c.getString(2) ?: "" else ""
            // 自己截图动作存的文件（ta_*.png）不算"别人在截图"，避免自己截完又把球藏一遍
            val own = name.startsWith("ta_")
            val hit = !own && (name.contains("screenshot", true) || rel.contains("screenshot", true))
            Item(id, hit)
        }
    }.getOrNull()
}
