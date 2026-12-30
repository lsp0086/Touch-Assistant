package com.local.touchassistant.core

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import rikka.shizuku.Shizuku
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Shizuku 桥。用的是 Shizuku 的 shell 通道（uid 2000），不是 ADB 授权也不是 root：
 *
 *  - 「无障碍自愈」：无障碍被系统关掉后，用 `settings put secure enabled_accessibility_services`
 *    把它重新写回去，系统会自己重绑，不需要用户手动点；
 *  - 「直连开关」：Wi-Fi / 移动数据 / 飞行模式 / 夜间模式，绕过 Android 11+ 只能开面板的限制；
 *  - 「清理后台 / 强停当前应用」。
 *
 * 全部是可选的：Shizuku 没装、没启动、没授权时，动作自动退回原来的无障碍/系统面板路径。
 */
object ShizukuBridge {

    /** Shizuku 管理器真正的包名（`moe.shizuku.manager` 只是权限命名空间，不是包名） */
    const val SHIZUKU_PKG = "moe.shizuku.privileged.api"

    /** 老版本/兼容别名，兜底用 */
    private const val SHIZUKU_PKG_LEGACY = "moe.shizuku.manager"

    /** shell 命令统一在单线程里跑，避免阻塞主线程（`am kill-all` 之类会卡几百毫秒） */
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "shizuku-shell").apply { isDaemon = true }
    }

    data class Result(val ok: Boolean, val out: String)

    fun installed(context: Context): Boolean =
        findPackage(context) != null

    private fun findPackage(context: Context): String? = listOf(SHIZUKU_PKG, SHIZUKU_PKG_LEGACY)
        .firstOrNull { runCatching { context.packageManager.getPackageInfo(it, 0); true }.getOrDefault(false) }

    /** 拉起 Shizuku 主界面；没装返回 false */
    fun launch(context: Context): Boolean {
        val pkg = findPackage(context) ?: return false
        return runCatching {
            context.packageManager.getLaunchIntentForPackage(pkg)?.let {
                it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(it)
            } != null
        }.getOrDefault(false)
    }

    /** binder 还活着（Shizuku 服务在跑） */
    fun alive(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    fun permissionGranted(): Boolean = runCatching {
        alive() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    /** 能直接跑 shell 命令 */
    fun ready(): Boolean = alive() && permissionGranted()

    /** 一行诊断，用来判断到底卡在哪一层（装/跑/授权/版本） */
    fun diagnose(context: Context): String {
        val pkg = findPackage(context)
        val alive = alive()
        val perm = if (alive) runCatching { Shizuku.checkSelfPermission() }.getOrDefault(-1) else -1
        val ver = if (alive) runCatching { Shizuku.getVersion() }.getOrDefault(-1) else -1
        val uid = if (alive) runCatching { Shizuku.getUid() }.getOrDefault(-1) else -1
        return buildString {
            append(if (pkg != null) "已安装($pkg)" else "未安装")
            append(" · 服务").append(if (alive) "在跑" else "未连上")
            append(" · 权限").append(if (perm == 0) "已授予" else "未授予")
            if (alive) append(" · v").append(ver).append(" · uid ").append(uid)
        }
    }

    fun requestPermission(activity: Activity, requestCode: Int): Boolean = runCatching {
        Shizuku.requestPermission(requestCode)
        true
    }.onFailure {
        android.util.Log.w("TAShizuku", "requestPermission failed", it)
        Actions_toast(activity, "调不起授权页，去 Shizuku 里手动授权")
    }.getOrDefault(false)

    /**
     * Shizuku 13.x 把 `newProcess` 收成了 private，这里用反射拿它；
     * 拿不到就当「这台机器不支持 shell 通道」，所有功能自动降级，不崩。
     */
    private val newProcessMethod by lazy {
        runCatching {
            Shizuku::class.java
                .getDeclaredMethod("newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java)
                .apply { isAccessible = true }
        }.getOrNull()
    }

    private fun spawn(command: String): Process? = runCatching {
        newProcessMethod?.invoke(null, arrayOf("sh", "-c", command), null, null) as? Process
    }.getOrNull()

    /** 读 shell 输出，最多等 2.5s，超时就当失败（不阻塞调用方线程） */
    fun shell(command: String): Result {
        if (!ready()) return Result(false, "")
        val latch = CountDownLatch(1)
        var result = Result(false, "")
        worker.execute {
            result = runCatching {
                val process = spawn(command) ?: return@runCatching Result(false, "")
                val out = process.inputStream.bufferedReader().use { it.readText() }.trim()
                val done = process.waitFor(2500, TimeUnit.MILLISECONDS)
                if (!done) {
                    runCatching { process.destroy() }
                    Result(false, out)
                } else {
                    Result(true, out)
                }
            }.getOrElse { Result(false, it.message ?: "") }
            latch.countDown()
        }
        runCatching { latch.await(3, TimeUnit.SECONDS) }
        return result
    }

    /** 异步执行，不关心返回值 */
    fun shellAsync(command: String, onDone: (Result) -> Unit = {}) {
        if (!ready()) {
            onDone(Result(false, ""))
            return
        }
        worker.execute {
            val r = runCatching {
                val process = spawn(command) ?: return@runCatching Result(false, "")
                val out = process.inputStream.bufferedReader().use { it.readText() }.trim()
                process.waitFor(2500, TimeUnit.MILLISECONDS)
                Result(true, out)
            }.getOrElse { Result(false, it.message ?: "") }
            onDone(r)
        }
    }

    /** 把本应用的无障碍服务补回 enabled_accessibility_services，同时保留别人已开的 */
    fun reenableAccessibility(context: Context, componentFlat: String): Boolean {
        if (!ready()) return false
        val current = shell("settings get secure enabled_accessibility_services").out
        // 没设置过时 settings get 会返回字符串 "null"，不能当成组件名写回去
        val parts = current.split(":")
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
            .toMutableList()
        if (parts.any { it.equals(componentFlat, ignoreCase = true) }) return true
        parts.add(componentFlat)
        val value = parts.joinToString(":")
        val r = shell("settings put secure enabled_accessibility_services '$value'")
        // 已经连着但被系统"软关"时，重新赋值不足以触发重绑，再补一次开关
        shell("settings put secure accessibility_enabled 1")
        return r.ok
    }

    /** 无障碍服务此刻是否还被系统认为启用着（不依赖进程） */
    fun accessibilityEnabled(context: Context, componentFlat: String): Boolean {
        val am = context.getSystemService(android.view.accessibility.AccessibilityManager::class.java)
        return runCatching {
            am.getEnabledAccessibilityServiceList(android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                .any { it.resolveInfo.serviceInfo.let { si -> "$componentFlat".contains(si.name) } }
        }.getOrDefault(false)
    }

    private fun Actions_toast(context: Context, text: String) {
        runCatching {
            android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_SHORT).show()
        }
    }
}
