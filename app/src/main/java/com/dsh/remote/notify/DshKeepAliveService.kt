package com.dsh.remote.notify

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat

/**
 * 轻量前台连接保活服务：
 * 当手机切入后台或熄屏且网关处于连接状态时挂载静默常驻通知，
 * 避免 Android 冻结进程导致 WebSocket 断联而漏掉「任务完成 / 中断 / 报错 / 审批 / 提问」通知。
 */
class DshKeepAliveService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        val hostName = intent?.getStringExtra(EXTRA_HOST_NAME).orEmpty()
        val runningCount = intent?.getIntExtra(EXTRA_RUNNING_COUNT, 0) ?: 0
        val notification = DshNotificationManager.buildKeepAliveNotification(
            context = this,
            hostName = hostName,
            runningCount = runningCount,
        )
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    DshNotificationManager.KEEP_ALIVE_NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING,
                )
            } else {
                startForeground(DshNotificationManager.KEEP_ALIVE_NOTIFICATION_ID, notification)
            }
        }.onFailure { e ->
            android.util.Log.w("DshKeepAlive", "startForeground failed: ${e.message}")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        super.onDestroy()
    }

    companion object {
        private const val ACTION_START = "com.dsh.remote.keepalive.START"
        private const val ACTION_STOP = "com.dsh.remote.keepalive.STOP"
        private const val EXTRA_HOST_NAME = "host_name"
        private const val EXTRA_RUNNING_COUNT = "running_count"

        fun startOrUpdate(context: Context, hostName: String, runningCount: Int) {
            val prefs = DshNotificationManager.loadPrefs(context)
            if (!prefs.enabled || !prefs.backgroundKeepAlive) {
                stop(context)
                return
            }
            if (!DshNotificationManager.hasNotificationPermission(context)) return
            val intent = Intent(context, DshKeepAliveService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_HOST_NAME, hostName)
                putExtra(EXTRA_RUNNING_COUNT, runningCount)
            }
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }.onFailure { e ->
                android.util.Log.w("DshKeepAlive", "startForegroundService failed: ${e.message}")
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, DshKeepAliveService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.stopService(intent) }
        }
    }
}
