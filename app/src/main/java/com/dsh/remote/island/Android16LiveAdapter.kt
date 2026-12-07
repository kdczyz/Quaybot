package com.dsh.remote.island

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.dsh.remote.R
import com.dsh.remote.notify.DshNotificationManager
import com.dsh.remote.ui.MainActivity

/**
 * B 档：Android 16 原生 Live Updates（ColorOS 16 流体云兼容）。
 *
 * 准入五件套（反射实现，避免把 compileSdk 锁到 36）：
 *   POST_PROMOTED_NOTIFICATIONS 权限 + contentTitle + ongoing + setRequestPromotedOngoing(true) + 富样式
 * 胶囊只认 shortCriticalText（≤7 字为佳），不设会回退 contentTitle 硬截断。
 */
class Android16LiveAdapter(private val context: Context) {

    private val nm = NotificationManagerCompat.from(context)

    fun post(snap: IslandSnapshot) {
        if (!isPromotable(context)) return
        DshNotificationManager.ensureChannels(context)
        if (!DshNotificationManager.hasNotificationPermission(context)) return

        val (title, _, lines) = NotificationFallback.compose(snap)
        // 胶囊文本：多任务给计数，单任务给动作标签，都压到 7 字内
        val chip = when (val c = snap.capsule) {
            is CapsuleView.RunningCount -> "${c.count} 项运行"
            is CapsuleView.SingleActivity -> IslandText.fit(c.label, 14)
            is CapsuleView.PlanProgress -> "计划 ${c.done}/${c.total}"
            is CapsuleView.DailyOverview -> "今日概览"
            is CapsuleView.DeviceStatus -> IslandText.fit(
                if (c.online) c.deviceName else "离线·${c.deviceName}", 14
            )
            CapsuleView.Idle -> "QuayBot"
        }

        val launch = PendingIntent.getActivity(
            context, ID,
            Intent(context, MainActivity::class.java).apply {
                action = "com.dsh.remote.OPEN_ISLAND"
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val builder = NotificationCompat.Builder(context, DshNotificationManager.CHANNEL_ISLAND)
            .setSmallIcon(IslandIcons.resolve(context, IslandIcons.iconNameFor(snap)))
            .setContentTitle(title)
            .setContentText(lines.joinToString(" · "))
            .setStyle(NotificationCompat.BigTextStyle().bigText(lines.joinToString("\n")))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(launch)

        invokeIfPresent(builder, "setRequestPromotedOngoing", java.lang.Boolean.TYPE, true)
        invokeIfPresent(builder, "setShortCriticalText", String::class.java, chip)

        // 富样式准入：BigTextStyle 已是富样式；core 版本支持 ProgressStyle 时再叠加。
        attachProgressStyleIfAvailable(builder, snap)

        runCatching { nm.notify(ID, builder.build()) }
    }

    /**
     * 尝试用 ProgressStyle 取代 BigTextStyle 作为富样式（部分 ROM 的 promoted ongoing 更认它）。
     * core 版本不支持时静默跳过，BigTextStyle 已满足富样式准入。
     */
    private fun attachProgressStyleIfAvailable(builder: NotificationCompat.Builder, snap: IslandSnapshot) {
        runCatching {
            val progressStyleClass = Class.forName("androidx.core.app.NotificationCompat\$ProgressStyle")
            val style = progressStyleClass.getConstructor().newInstance()
            val anchor = when (val c = snap.capsule) {
                is CapsuleView.SingleActivity -> c.sinceMs
                is CapsuleView.RunningCount -> c.sinceMs
                else -> 0L
            }
            if (anchor > 0L) {
                val elapsedSec = ((System.currentTimeMillis() - anchor) / 1000L).coerceAtLeast(0L)
                val segmentClass = Class.forName("androidx.core.app.NotificationCompat\$ProgressStyle\$Segment")
                val seg = segmentClass.getConstructor(Long::class.javaPrimitiveType).newInstance(elapsedSec)
                style.javaClass.getMethod("addProgressSegment", segmentClass).invoke(style, seg)
            }
            // setStyle 在 Builder 上是公开 API，直接强转调用（避免反射重载歧义）
            builder.setStyle(style as NotificationCompat.Style)
        }
    }

    private fun invokeIfPresent(target: Any, name: String, paramType: Class<*>, value: Any) {
        runCatching {
            val m = target.javaClass.getMethod(name, paramType)
            m.invoke(target, value)
        }
    }

    fun clear() {
        runCatching { nm.cancel(ID) }
    }

    companion object {
        const val ID = 20002

        /** 是否具备原生 Live Updates 条件（Android 16+ 且已授予 POST_PROMOTED_NOTIFICATIONS）。 */
        fun isPromotable(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < 36) return false
            return ContextCompat.checkSelfPermission(
                context, "android.permission.POST_PROMOTED_NOTIFICATIONS"
            ) == PackageManager.PERMISSION_GRANTED
        }
    }
}
