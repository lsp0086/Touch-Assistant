package com.local.touchassistant.action

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityService.ScreenshotResult
import android.accessibilityservice.AccessibilityService.TakeScreenshotCallback
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.Display
import com.local.touchassistant.core.ScreenshotMode

/**
 * 截图：走无障碍的 takeScreenshot()，不再像原版那样「把悬浮层隐藏 2 秒再 performGlobalAction(9)」。
 * 拿到的图直接写进相册（MediaStore），然后按配置甩给系统分享面板，本应用界面完全不出现。
 */
object ScreenShotter {

    fun capture(
        service: AccessibilityService,
        mode: ScreenshotMode,
        fallbackToSystem: Boolean = false,
        onDone: () -> Unit = {}
    ) {
        val callback = object : TakeScreenshotCallback {
            override fun onSuccess(result: ScreenshotResult) {
                val buffer = result.hardwareBuffer
                val wrapped = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
                val copy = wrapped?.copy(Bitmap.Config.ARGB_8888, false)
                buffer.close()
                onDone()
                if (copy == null) {
                    fallback(service, fallbackToSystem)
                    return
                }
                handle(service, copy, mode)
            }

            override fun onFailure(errorCode: Int) {
                onDone()
                fallback(service, fallbackToSystem)
            }
        }
        // 服务没有拿到 canTakeScreenshot 能力时会直接抛，这里兜底走系统截图
        val started = runCatching {
            service.takeScreenshot(Display.DEFAULT_DISPLAY, service.mainExecutor, callback)
        }.isSuccess
        if (!started) {
            onDone()
            fallback(service, fallbackToSystem)
        }
    }

    /**
     * 退回系统截屏。默认关闭：这条路会弹系统的截图预览界面（违背"截完直接丢出去"），
     * 而且在部分机型上截出来的图里仍带着悬浮球。
     */
    private fun fallback(service: AccessibilityService, allowed: Boolean) {
        if (!allowed) {
            Actions.toast(service, "这台设备不支持应用内截图，可在设置里允许退回系统截图")
            return
        }
        runCatching {
            service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT)
        }
    }

    private val main = Handler(Looper.getMainLooper())

    private fun handle(service: AccessibilityService, bitmap: Bitmap, mode: ScreenshotMode) {
        Thread {
            val uri = save(service, bitmap)
            bitmap.recycle()
            main.post {
                if (uri == null) {
                    Actions.toast(service, "截图保存失败")
                    return@post
                }
                if (mode == ScreenshotMode.SHARE) share(service, uri) else Actions.toast(service, "已保存到相册")
            }
        }.start()
    }

    private fun save(service: AccessibilityService, bitmap: Bitmap): Uri? {
        val resolver = service.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "ta_${System.currentTimeMillis()}.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(
                MediaStore.Images.Media.RELATIVE_PATH,
                Environment.DIRECTORY_PICTURES + "/Screenshots"
            )
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = runCatching { resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) }
            .getOrNull() ?: return null
        runCatching {
            resolver.openOutputStream(uri)?.use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        }.onFailure { return null }
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        return uri
    }

    private fun share(service: AccessibilityService, uri: Uri) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(send, null).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val ok = runCatching { service.startActivity(chooser) }.isSuccess
        if (!ok) {
            // 后台启动 Activity 被拦时至少告诉用户图在哪
            Actions.toast(service, "已保存到相册（分享面板未能打开）")
        }
    }
}
