package com.dsh.remote.localdsh

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.dsh.remote.R
import com.dsh.remote.botscreen.AndroidBotScreenGateway
import com.dsh.remote.notify.DshNotificationManager
import com.dsh.remote.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 本机 DSH 自托管前台保活服务：
 * 当本机 PRoot + Node.js DSH 网关运行时挂载静默前台通知，
 * 避免手机切后台或锁屏后 Android 回收子进程导致会话中断。
 */
class LocalDshService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_STOP_AND_KILL -> {
                CoroutineScope(Dispatchers.IO).launch {
                    LocalDshRuntime.stop(applicationContext)
                }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
        }
        val port = intent?.getIntExtra(EXTRA_PORT, 0) ?: 0
        val notification = buildNotification(port)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }.onFailure { e ->
            android.util.Log.w("LocalDshService", "startForeground failed: ${e.message}")
            stopSelf()
        }
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // 默认关闭省电模式：划掉后台 App 卡片不停止本机 DSH；
        // 开启省电模式后：划掉后台 App 卡片时自动停止本机 DSH 进程与前台保活服务。
        if (LocalDshPrefs.shouldStopOnAppExit(LocalDshPrefs.isPowerSaveEnabled(applicationContext))) {
            LocalDshRuntime.stopNow(applicationContext)
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    private fun buildNotification(port: Int): Notification {
        DshNotificationManager.ensureChannels(this)
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            NOTIFICATION_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = Intent(this, LocalDshService::class.java).apply {
            action = ACTION_STOP_AND_KILL
        }
        val stopPending = PendingIntent.getService(
            this,
            NOTIFICATION_ID + 1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val contentText = if (port > 0) "本机自托管运行中 · 127.0.0.1:$port" else "本机自托管 DSH 运行中"
        return NotificationCompat.Builder(this, DshNotificationManager.CHANNEL_KEEP_ALIVE)
            .setSmallIcon(R.drawable.ic_stat_dsh)
            .setContentTitle("QuayBot 本机 DSH")
            .setContentText(contentText)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openPending)
            .addAction(0, "停止本机 DSH", stopPending)
            .build()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        AndroidBotScreenGateway.onTrimMemory(level)
    }

    override fun onDestroy() {
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        super.onDestroy()
    }

    companion object {
        private const val NOTIFICATION_ID = 10021
        private const val ACTION_START = "com.dsh.remote.localdsh.START"
        private const val ACTION_STOP = "com.dsh.remote.localdsh.STOP"
        private const val ACTION_STOP_AND_KILL = "com.dsh.remote.localdsh.STOP_AND_KILL"
        private const val EXTRA_PORT = "port"

        fun startOrUpdate(context: Context, port: Int) {
            // Android 13+ 启动前台服务不要求先授予 POST_NOTIFICATIONS（未授权仅不展示通知图标），
            // 始终启动前台服务以保障默认后台持续运行，以及省电模式下 onTaskRemoved 准确触发停服。
            val intent = Intent(context, LocalDshService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_PORT, port)
            }
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }.onFailure { e ->
                android.util.Log.w("LocalDshService", "startForegroundService failed: ${e.message}")
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, LocalDshService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.stopService(intent) }
        }
    }
}
