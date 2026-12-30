package com.local.touchassistant

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.core.app.NotificationCompat
import com.local.touchassistant.core.ConfigStore
import com.local.touchassistant.core.ShizukuBridge
import com.local.touchassistant.ui.SettingsActivity

/**
 * 常驻守护（GKD 那种做法）：
 *
 *  1. 前台通知常驻，保证进程有前台优先级，不被随手回收；
 *  2. 每 20s 自检一次「无障碍服务是否还挂着」，掉线立刻提示，能自愈就自愈；
 *  3. 自愈走 Shizuku（shell uid 2000）：把本应用写回 enabled_accessibility_services，系统会自己重绑，
 *     不需要用户再进设置点一遍；
 *  4. 服务被系统重启时（START_STICKY）第一件事也是做一次自检 + 自愈。
 */
class KeepAliveService : Service() {

    private val main = Handler(Looper.getMainLooper())
    private var lastHealthy: Boolean? = null
    private var recovering = false

    private val watchdog = object : Runnable {
        override fun run() {
            checkHealth()
            main.postDelayed(this, WATCHDOG_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE -> {
                ConfigStore.get(this).update { it.copy(enabled = false) }
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_CHECK -> checkHealth(force = true)
        }
        startForegroundCompat(buildNotification(healthy = null))
        main.removeCallbacks(watchdog)
        main.post(watchdog)
        // 进程刚被拉起来时先自检一次（Shizuku 可用就直接把无障碍补回去）
        main.postDelayed({ checkHealth(force = true) }, 800)
        return START_STICKY
    }

    override fun onDestroy() {
        main.removeCallbacks(watchdog)
        super.onDestroy()
    }

    // ---------------- 自检 / 自愈 ----------------

    private fun checkHealth(force: Boolean = false) {
        val enabled = isAccessibilityEnabled()
        if (!force && lastHealthy == enabled) return
        lastHealthy = enabled
        if (enabled) {
            recovering = false
            updateNotification(buildNotification(healthy = true))
            return
        }
        val cfg = ConfigStore.get(this).current
        if (cfg.autoRecoverAccessibility && ShizukuBridge.ready() && !recovering) {
            recovering = true
            val flat = "$packageName/${FloatingService::class.java.name}"
            ShizukuBridge.shellAsync(
                "settings put secure enabled_accessibility_services '$flat'; " +
                    "settings put secure accessibility_enabled 1"
            ) {
                main.postDelayed({
                    recovering = false
                    lastHealthy = null
                    checkHealth(force = true)
                }, 2500)
            }
            updateNotification(buildNotification(healthy = false, recovering = true))
        } else {
            updateNotification(buildNotification(healthy = false))
        }
    }

    private fun isAccessibilityEnabled(): Boolean {
        val am = getSystemService(AccessibilityManager::class.java)
        val byManager = runCatching {
            am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).any {
                val si = it.resolveInfo.serviceInfo
                si.packageName == packageName && si.name == FloatingService::class.java.name
            }
        }.getOrDefault(false)
        if (byManager) return true
        // 部分 ROM 的 AccessibilityManager 缓存不准，再直接读一遍设置
        val flat = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
        return flat.split(':').any { it.trim().startsWith("$packageName/") }
    }

    // ---------------- 通知 ----------------

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun updateNotification(notification: Notification) {
        runCatching {
            getSystemService(NotificationManager::class.java).notify(NOTIF_ID, notification)
        }
    }

    private fun buildNotification(healthy: Boolean?, recovering: Boolean = false): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, SettingsActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val pause = PendingIntent.getService(
            this, 1, Intent(this, KeepAliveService::class.java).setAction(ACTION_PAUSE),
            PendingIntent.FLAG_IMMUTABLE
        )
        val check = PendingIntent.getService(
            this, 2, Intent(this, KeepAliveService::class.java).setAction(ACTION_CHECK),
            PendingIntent.FLAG_IMMUTABLE
        )
        val title: String
        val text: String
        when {
            recovering -> {
                title = getString(R.string.alive_title)
                text = getString(R.string.alive_recovering)
            }
            healthy == false -> {
                title = getString(R.string.alive_broken_title)
                text = getString(R.string.alive_broken_text)
            }
            else -> {
                title = getString(R.string.alive_title)
                text = getString(R.string.alive_text)
            }
        }
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .addAction(0, getString(R.string.alive_check), check)
            .addAction(0, getString(R.string.alive_pause), pause)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) != null) return
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL,
                getString(R.string.channel_alive_name),
                NotificationManager.IMPORTANCE_MIN
            ).apply {
                description = getString(R.string.channel_alive_desc)
                setShowBadge(false)
            }
        )
    }

    companion object {
        private const val CHANNEL = "keep_alive"
        private const val NOTIF_ID = 1001
        private const val WATCHDOG_MS = 20_000L
        private const val ACTION_PAUSE = "com.local.touchassistant.PAUSE"
        private const val ACTION_CHECK = "com.local.touchassistant.CHECK"

        fun start(context: Context): Boolean {
            val intent = Intent(context, KeepAliveService::class.java)
            return runCatching { context.startForegroundService(intent) }.isSuccess
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, KeepAliveService::class.java))
        }
    }
}
