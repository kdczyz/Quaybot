package com.dsh.remote.island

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
import com.dsh.remote.notify.DshNotificationManager
import com.dsh.remote.ui.MainActivity

/**
 * 流体云岛通知的宿主前台服务。
 *
 * 关键点：岛通知由前台服务承载（startForeground），并使用 START_STICKY，
 * 这样用户退出 App / 系统回收进程后，服务会被重启并在 onStartCommand(null) 里
 * 依据持久化的 spec 重建岛通知 —— 岛不会随 App 退出而消失。
 * 只有显式断开连接 / 关闭开关时才 stop，岛才撤掉。
 */
class IslandHostService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        // 前台服务必须在 5s 内 startForeground，全程同步、零挂起
        val spec = intent?.getSerializableExtraCompat() ?: IslandNotification.load(this)
        if (spec == null) {
            // 没有可显示的岛：不占着前台服务，直接退出
            stopSelf()
            return START_NOT_STICKY
        }

        val notification = buildNotification(this, spec)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NotificationFallback.ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING,
                )
            } else {
                startForeground(NotificationFallback.ID, notification)
            }
        }.onFailure {
            stopSelf()
        }
        // 被杀后自动重建
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // 从最近任务划掉 App 时不主动停服务；START_STICKY 会让系统在条件允许时重建，
        // 且岛通知由 notify() 发布，进程死亡后本身仍保留在通知栏。
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        super.onDestroy()
    }

    private fun Intent.getSerializableExtraCompat(): IslandNotificationSpec? = runCatching {
        @Suppress("DEPRECATION")
        getSerializableExtra(EXTRA_SPEC) as? IslandNotificationSpec
    }.getOrNull()

    companion object {
        private const val ACTION_START = "com.dsh.remote.island.START"
        private const val ACTION_STOP = "com.dsh.remote.island.STOP"
        private const val EXTRA_SPEC = "island_spec"

        /** 启动/更新岛宿主服务。spec 同时持久化，供进程重启后重建。 */
        fun startOrUpdate(context: Context, spec: IslandNotificationSpec) {
            if (!DshNotificationManager.hasNotificationPermission(context)) return
            val intent = Intent(context, IslandHostService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_SPEC, spec)
            }
            runCatching { ContextCompat.startForegroundService(context, intent) }
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, IslandHostService::class.java).apply { action = ACTION_STOP })
            }
        }

        /** 岛清空时停止宿主（显式撤销才停）。 */
        fun stopIfIdle(context: Context) = stop(context)

        /** 由 spec 构建岛通知（含 B 档 promoted 字段）。 */
        fun buildNotification(context: Context, spec: IslandNotificationSpec): Notification {
            DshNotificationManager.ensureChannels(context)
            val launch = PendingIntent.getActivity(
                context, NotificationFallback.ID,
                Intent(context, MainActivity::class.java).apply {
                    action = "com.dsh.remote.OPEN_ISLAND"
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val lines = spec.lines.ifEmpty { listOf(spec.title, spec.text).filter { it.isNotBlank() } }
            val builder = NotificationCompat.Builder(context, DshNotificationManager.CHANNEL_ISLAND)
                .setSmallIcon(R.drawable.ic_stat_dsh)
                .setContentTitle(spec.title)
                .setContentText(spec.text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(lines.joinToString("\n")))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setContentIntent(launch)
                .setDeleteIntent(
                    PendingIntent.getBroadcast(
                        context, NotificationFallback.ID + 1,
                        Intent(context, IslandActionReceiver::class.java).apply {
                            action = IslandActionReceiver.OP_DISMISS
                        },
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    )
                )

            // 岛通知只做状态显示：不渲染审批 / 选项 action 按钮。
            // ColorOS 流体云系统面板会把 action 点击统一改写成 contentIntent(OPEN_ISLAND)，
            // 按钮点了也不会回传广播，反而误导用户以为能直接回答。审批与提问请进 App 内处理。
            // spec.actions 仍持久化（供 App 内 UI / 将来厂商 action 回调使用），仅此处不挂载。

            val anchor = spec.anchorMs
            if (anchor > 0L) {
                runCatching {
                    builder.javaClass.getMethod(
                        "setWhen", Long::class.javaPrimitiveType, java.lang.Boolean.TYPE
                    ).invoke(builder, anchor, true)
                }.onFailure { builder.setWhen(anchor) }
                runCatching {
                    builder.javaClass.getMethod("setUsesChronometer", java.lang.Boolean.TYPE)
                        .invoke(builder, true)
                }
                builder.setShowWhen(true)
            }

            // B 档：原生 Live Updates 字段（用 extras 直接写，兼容任意 core 版本）
            // 只要设备支持芯片就注入；系统会根据自身能力决定是否提升为流体云胶囊。
            if (spec.promoted) {
                LiveUpdates.apply(builder, spec.chip, requestPromotion = true)
            }
            return builder.build()
        }
    }
}
