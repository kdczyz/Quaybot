package com.dsh.remote.island

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.dsh.remote.R
import com.dsh.remote.notify.DshNotificationManager
import com.dsh.remote.ui.MainActivity

/**
 * C 档兜底：普通常驻通知。任何机型可见，展开视图显示胶囊态 + 面板内容。
 * 岛通知 id 与保活通知（10001）分开。
 */
class NotificationFallback(private val context: Context) {

    private val nm = NotificationManagerCompat.from(context)

    fun post(snap: IslandSnapshot) {
        val spec = IslandNotification.compose(snap, promoted = false)
        postSpec(spec)
    }

    /** 供前台服务在进程重启后按持久化 spec 重建岛通知。 */
    fun postSpec(spec: IslandNotificationSpec) {
        DshNotificationManager.ensureChannels(context)
        if (!DshNotificationManager.hasNotificationPermission(context)) return

        val launch = PendingIntent.getActivity(
            context, ID,
            Intent(context, MainActivity::class.java).apply {
                action = "com.dsh.remote.OPEN_ISLAND"
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val lines = spec.lines.ifEmpty { listOf(spec.title, spec.text).filter { it.isNotBlank() } }
        val builder = NotificationCompat.Builder(context, DshNotificationManager.CHANNEL_ISLAND)
            .setSmallIcon(IslandIcons.resolve(context, spec.iconName))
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
                    context, ID + 1,
                    Intent(context, IslandActionReceiver::class.java).apply { action = IslandActionReceiver.OP_DISMISS },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            )

        // 岛通知只做状态显示：不挂载审批 / 选项 action 按钮，避免系统胶囊把点击改写成打开 App。
        // 审批与提问请进 App 内处理；spec.actions 仍保留供 App 内 UI 使用。

        val anchor = spec.anchorMs
        if (anchor > 0L) {
            // setWhen(when, chronometer) 需 core 1.17+；低版本回退单参 setWhen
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

        // 关键：这条 notify 会覆盖前台服务同 id 的通知，必须同样写入上岛 extras，
        // 否则最终留在通知栏的是没有 promoted 字段的普通通知，永远上不了岛。
        if (spec.promoted) {
            LiveUpdates.apply(builder, spec.chip, requestPromotion = true)
        }

        runCatching { nm.notify(ID, builder.build()) }
    }

    fun clear() {
        runCatching { nm.cancel(ID) }
    }

    companion object {
        const val ID = 20001

        /** 把快照转成通知文本（B 档与持久化宿主共用）。 */
        fun compose(snap: IslandSnapshot): Triple<String, String, List<String>> {
            val title: String
            val text: String
            val lines = mutableListOf<String>()

            when (val c = snap.capsule) {
                is CapsuleView.RunningCount -> {
                    title = "${c.count} 项运行"
                    text = "最长 ${IslandText.durationText(c.sinceMs, System.currentTimeMillis())}"
                }
                is CapsuleView.SingleActivity -> {
                    title = c.label
                    text = c.detail.ifBlank { IslandText.durationText(c.sinceMs, System.currentTimeMillis()) }
                }
                is CapsuleView.PlanProgress -> {
                    title = "任务计划 ${c.done}/${c.total}"
                    text = "已完成 ${c.done} 项 · 共 ${c.total} 项"
                }
                is CapsuleView.DailyOverview -> {
                    title = "今日工作 ${c.workTimeText}"
                    text = "消耗 ${c.tokensText}"
                }
                is CapsuleView.DeviceStatus -> {
                    val name = c.deviceName.ifBlank { "未连接设备" }
                    title = if (c.online) name else "离线 · $name"
                    text = if (c.online) "设备在线" else "设备已断开"
                }
                CapsuleView.Idle -> {
                    title = "QuayBot"
                    text = "DSH 远程连接"
                }
            }
            lines.add(title)
            if (text.isNotBlank() && text != title) lines.add(text)

            when (val p = snap.panel) {
                is PanelView.Pending -> {
                    for (item in p.items) lines.add("${item.title}：${item.body}")
                    if (p.totalPending > p.items.size) lines.add("还有 ${p.totalPending - p.items.size} 项待处理")
                    if (p.othersRunning > 0) lines.add("另有 ${p.othersRunning} 个任务运行中")
                }
                is PanelView.DailyStats -> {
                    lines.add("${p.dateLabel} · 工作 ${p.workTimeText}")
                    lines.add("消耗 ${p.tokensText} · 今日 ${p.sessionsToday} 个会话")
                }
                is PanelView.Plan -> {
                    lines.add("${p.title} · 当前第 ${p.done + 1} 步")
                    for (step in p.steps) {
                        val mark = if (step.isDone) "✓" else if (step.isCurrent) "▶" else "○"
                        lines.add("$mark ${IslandText.fit(step.content, 30)}")
                    }
                }
                is PanelView.Device -> {
                    lines.add(if (p.online) "● 在线 · ${p.detail}" else "● 离线 · ${p.detail}")
                    lines.add("设备：${p.name}")
                }
            }
            return Triple(title, text, lines)
        }
    }
}
