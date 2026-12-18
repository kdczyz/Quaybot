package com.dsh.remote.localdsh

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.dsh.remote.R
import com.dsh.remote.botscreen.AndroidBotScreenGateway
import com.dsh.remote.notify.DshNotificationManager
import com.dsh.remote.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 本机 DSH 自托管前台保活服务：
 * 当本机 PRoot + Node.js DSH 网关运行时挂载静默前台通知，
 * 避免手机切后台或锁屏后 Android 回收子进程导致会话中断。
 */
class LocalDshService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var statsJob: Job? = null
    private val restoreInFlight = AtomicBoolean(false)

    @Volatile
    private var currentPort: Int = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                LocalDshPrefs.setDesiredRunning(applicationContext, false)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_STOP_AND_KILL -> {
                LocalDshPrefs.setDesiredRunning(applicationContext, false)
                CoroutineScope(Dispatchers.IO).launch {
                    LocalDshRuntime.stop(applicationContext)
                }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
        }
        val port = intent?.getIntExtra(EXTRA_PORT, 0) ?: 0
        val desiredRunning = LocalDshPrefs.isDesiredRunning(applicationContext)
        val alivePort = LocalDshRuntime.currentEndpointIfAlive()?.port ?: 0
        val runtimeAlive = alivePort > 0
        val managedInstalled = LocalDshEnvironment.isManagedInstalled(LocalDshPaths.from(applicationContext))
        android.util.Log.i(
            "LocalDshService",
            "onStartCommand action=${intent?.action} port=$port desired=$desiredRunning alive=$runtimeAlive installed=$managedInstalled",
        )
        if (!desiredRunning && !runtimeAlive && !managedInstalled) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        val displayPort = if (runtimeAlive) alivePort else 0
        if (displayPort > 0) currentPort = displayPort
        val notification = buildNotification(displayPort, latestStats)
        val foregroundOk = runCatching {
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
        }.isSuccess
        if (!foregroundOk) {
            stopSelf()
            return START_NOT_STICKY
        }
        startStatsLoop()
        if (!runtimeAlive && managedInstalled) {
            // 注意：START_STICKY 重建时系统可能重新投递旧的 ACTION_START（带旧端口），
            // 不能只看 intent 是否为空或端口是否存在，必须确认当前进程里 DSH 是否真的活着。
            restoreRuntime()
        }
        return START_STICKY
    }

    /**
     * 系统回收进程后用 START_STICKY 重建服务时，onStartCommand 的 intent 为 null。
     * 此时必须把真正的 PRoot/Node 进程重新拉起来，而不是只显示一条「运行中」通知。
     */
    private fun restoreRuntime() {
        if (!restoreInFlight.compareAndSet(false, true)) return
        // 用独立线程而不是 Service 的协程作用域：避免系统重建服务时作用域被提前取消，
        // 导致“通知已恢复、PRoot/Node 却没有重新拉起”。
        Thread({
            try {
                android.util.Log.i("LocalDshService", "restore local dsh: starting")
                val ep = runBlocking {
                    LocalDshRuntime.ensureRunning(
                        context = applicationContext,
                        preferredPort = LocalDshPrefs.getLastPort(applicationContext),
                    )
                }
                android.util.Log.i("LocalDshService", "restore local dsh: ok port=${ep.port}")
            } catch (e: Exception) {
                android.util.Log.w("LocalDshService", "restore local dsh failed: ${e.message}")
                LocalDshPrefs.setDesiredRunning(applicationContext, false)
                Handler(Looper.getMainLooper()).post {
                    runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
                    stopSelf()
                }
            } finally {
                restoreInFlight.set(false)
            }
        }, "local-dsh-restore").apply {
            isDaemon = true
            start()
        }
    }

    /** 定时刷新常驻通知中的主机 CPU / 内存 / 网络上下传速率；被手动划掉时也会自动补回。 */
    private fun startStatsLoop() {
        if (statsJob?.isActive == true) return
        statsJob = scope.launch {
            val sampler = LocalDshStatsSampler(applicationContext)
            while (true) {
                val stats = runCatching { sampler.next() }.getOrNull()
                if (stats != null) {
                    latestStats = stats
                    val port = LocalDshRuntime.currentEndpointIfAlive()?.port ?: currentPort
                    runCatching {
                        NotificationManagerCompat.from(this@LocalDshService)
                            .notify(NOTIFICATION_ID, buildNotification(port, stats))
                    }
                }
                delay(STATS_REFRESH_MS)
            }
        }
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

    private fun buildNotification(port: Int, stats: LocalDshStats? = null): Notification {
        DshNotificationManager.ensureChannels(this)
        val openIntent = Intent(this, MainActivity::class.java).apply {
            action = ACTION_OPEN_CONTROL
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            NOTIFICATION_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val statusLine = when {
            port > 0 -> "127.0.0.1:$port"
            LocalDshPrefs.isDesiredRunning(this) -> "正在恢复本机自托管 DSH…"
            else -> "本机自托管 DSH 运行中"
        }
        val contentText = if (stats != null) {
            "主机 ${stats.hostName} · CPU ${stats.cpuPercent}% · 内存 ${stats.memorySummary}"
        } else {
            statusLine
        }
        val bigText = if (stats != null) {
            "主机 ${stats.hostName}\n" +
                "CPU ${stats.cpuPercent}% · 内存 ${stats.memorySummary}\n" +
                "网络 ${stats.networkSummary}\n" +
                "端口 $statusLine"
        } else {
            statusLine
        }
        val built = NotificationCompat.Builder(this, DshNotificationManager.CHANNEL_LOCAL_DSH_RUNNING)
            .setSmallIcon(R.drawable.ic_stat_dsh)
            .setContentTitle("QuayBot 本机 DSH")
            .setContentText(contentText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openPending)
            .build()
        // 双重加固：除 ongoing 外再带 NO_CLEAR，避免部分 ROM 允许手动划掉常驻服务通知。
        built.flags = built.flags or Notification.FLAG_NO_CLEAR or Notification.FLAG_ONGOING_EVENT
        return built
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        AndroidBotScreenGateway.onTrimMemory(level)
    }

    override fun onDestroy() {
        latestStats = null
        scope.cancel()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        super.onDestroy()
    }

    companion object {
        private const val NOTIFICATION_ID = 10021
        private const val ACTION_START = "com.dsh.remote.localdsh.START"
        private const val ACTION_STOP = "com.dsh.remote.localdsh.STOP"
        private const val ACTION_STOP_AND_KILL = "com.dsh.remote.localdsh.STOP_AND_KILL"
        private const val EXTRA_PORT = "port"
        private const val STATS_REFRESH_MS = 2_000L

        const val ACTION_OPEN_CONTROL = "com.dsh.remote.localdsh.OPEN_CONTROL"

        @Volatile
        var latestStats: LocalDshStats? = null
            private set

        fun startOrUpdate(context: Context, port: Int) {
            // Android 13+ 启动前台服务不要求先授予 POST_NOTIFICATIONS（未授权仅不展示通知图标），
            // 始终启动前台服务以保障默认后台持续运行，以及省电模式下 onTaskRemoved 准确触发停服。
            if (port > 0) {
                LocalDshPrefs.setDesiredRunning(context.applicationContext, true)
                LocalDshPrefs.setLastPort(context.applicationContext, port)
            }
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
