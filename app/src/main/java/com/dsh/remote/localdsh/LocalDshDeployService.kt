package com.dsh.remote.localdsh

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.dsh.remote.R
import com.dsh.remote.notify.DshNotificationManager
import com.dsh.remote.ui.MainActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * 本机 DSH 后台部署前台服务。
 *
 * 负责在用户关闭部署页面后继续执行下载、安装、插件安装与启动流程，
 * 并在系统通知栏实时展示当前部署阶段与下载进度。
 */
class LocalDshDeployService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var deployJob: Job? = null
    private var activeGeneration = 0L

    @Volatile
    private var lastNotifyAt = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                val generation = activeGeneration
                deployJob?.cancel()
                deployJob = null
                if (generation != 0L) LocalDshDeployManager.markCancelled(generation)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_START -> {
                val generation = intent.getLongExtra(EXTRA_GENERATION, 0L)
                if (generation <= 0L) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                if (deployJob?.isActive == true) {
                    updateForegroundNotification(force = true)
                    return START_NOT_STICKY
                }
                activeGeneration = generation
                runCatching {
                    startForegroundCompat(buildProgressNotification())
                }.onFailure { e ->
                    Log.w(TAG, "startForeground failed: ${e.message}")
                    LocalDshDeployManager.markFailed(generation, "后台部署服务启动失败：${e.message}")
                    stopSelf()
                    return START_NOT_STICKY
                }
                deployJob = scope.launch { runDeploy(generation) }
            }

            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private suspend fun runDeploy(generation: Long) {
        val app = applicationContext
        try {
            val meta = LocalDshInstaller.install(
                context = app,
                onProgress = { progress ->
                    LocalDshDeployManager.updateProgress(generation, progress)
                    updateForegroundNotification(force = progress.fraction == 1f)
                },
                onLog = { line ->
                    LocalDshDeployManager.appendLog(generation, line)
                },
            )

            LocalDshDeployManager.markStarting(generation, meta)
            updateForegroundNotification(force = true)

            val endpoint = LocalDshRuntime.ensureRunning(
                context = app,
                preferredPort = meta.preferredPort,
                onDetail = { detail ->
                    LocalDshDeployManager.updateStartingDetail(generation, detail)
                    updateForegroundNotification()
                },
            )

            LocalDshDeployManager.markSuccess(generation, meta, endpoint)
            postResultNotification(LocalDshDeployManager.state.value)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        } catch (e: CancellationException) {
            LocalDshDeployManager.markCancelled(generation)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            throw e
        } catch (e: Exception) {
            val message = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
            LocalDshDeployManager.markFailed(generation, message)
            postResultNotification(LocalDshDeployManager.state.value)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun updateForegroundNotification(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastNotifyAt < 400L) return
        lastNotifyAt = now
        val state = LocalDshDeployManager.state.value
        if (!state.isActive) return
        if (!DshNotificationManager.hasNotificationPermission(this)) return
        runCatching {
            NotificationManagerCompat.from(this)
                .notify(DEPLOY_NOTIFICATION_ID, buildProgressNotification())
        }
    }

    private fun buildProgressNotification(): Notification {
        DshNotificationManager.ensureChannels(this)
        val state = LocalDshDeployManager.state.value
        val step = state.progress?.step
        val title = when (state.phase) {
            LocalDshDeployManager.Phase.STARTING -> "正在启动本机 DSH"
            else -> if (step != null) "正在部署本机 DSH · ${step.label}" else "正在部署本机 DSH"
        }
        val text = state.detail.ifBlank { "正在后台下载并部署本机 DSH…" }
        val builder = NotificationCompat.Builder(this, DshNotificationManager.CHANNEL_LOCAL_DSH_DEPLOY)
            .setSmallIcon(R.drawable.ic_stat_dsh)
            .setColor(0xFF2563EB.toInt())
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setContentIntent(openAppPendingIntent())
        val fraction = state.progress?.fraction
        if (fraction != null) {
            val pct = (fraction.coerceIn(0f, 1f) * 100f).roundToInt()
            builder.setProgress(100, pct, false)
        } else {
            builder.setProgress(0, 0, true)
        }
        return builder.build()
    }

    private fun postResultNotification(state: LocalDshDeployManager.State) {
        if (!DshNotificationManager.hasNotificationPermission(this)) return
        DshNotificationManager.ensureChannels(this)
        val success = state.phase == LocalDshDeployManager.Phase.SUCCESS
        val title = if (success) "本机 DSH 部署完成" else "本机 DSH 部署失败"
        val body = if (success) {
            val version = state.meta?.dshVersion?.takeIf { it.isNotBlank() }?.let { "v$it · " }.orEmpty()
            val port = state.endpoint?.port
            if (port != null) "${version}已就绪，127.0.0.1:$port" else "${version}已就绪"
        } else {
            state.error.orEmpty().ifBlank { "请打开 App 查看部署日志后重试" }
        }
        val builder = NotificationCompat.Builder(this, DshNotificationManager.CHANNEL_LOCAL_DSH_DEPLOY)
            .setSmallIcon(R.drawable.ic_stat_dsh)
            .setColor(if (success) 0xFF16A34A.toInt() else 0xFFDC2626.toInt())
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(
                if (success) NotificationCompat.CATEGORY_STATUS else NotificationCompat.CATEGORY_ERROR,
            )
            .setContentIntent(openAppPendingIntent())
        runCatching {
            NotificationManagerCompat.from(this).notify(RESULT_NOTIFICATION_ID, builder.build())
        }
    }

    private fun openAppPendingIntent(): PendingIntent {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            this,
            DEPLOY_NOTIFICATION_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                DEPLOY_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING,
            )
        } else {
            startForeground(DEPLOY_NOTIFICATION_ID, notification)
        }
    }

    override fun onDestroy() {
        val state = LocalDshDeployManager.state.value
        if (deployJob?.isActive == true && state.isActive && state.generation == activeGeneration) {
            deployJob?.cancel()
            LocalDshDeployManager.markCancelled(activeGeneration)
        }
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "LocalDshDeploy"
        private const val DEPLOY_NOTIFICATION_ID = 10022
        private const val RESULT_NOTIFICATION_ID = 10023
        private const val ACTION_START = "com.dsh.remote.localdsh.deploy.START"
        private const val ACTION_CANCEL = "com.dsh.remote.localdsh.deploy.CANCEL"
        private const val EXTRA_GENERATION = "generation"

        fun start(context: Context, generation: Long): Boolean {
            val intent = Intent(context, LocalDshDeployService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_GENERATION, generation)
            }
            return runCatching {
                ContextCompat.startForegroundService(context, intent)
                true
            }.onFailure { e ->
                Log.w(TAG, "startForegroundService failed: ${e.message}")
            }.getOrDefault(false)
        }

        fun cancel(context: Context) {
            val intent = Intent(context, LocalDshDeployService::class.java).apply {
                action = ACTION_CANCEL
            }
            runCatching { context.startService(intent) }.onFailure {
                runCatching {
                    context.stopService(Intent(context, LocalDshDeployService::class.java))
                }
            }
        }
    }
}
