package com.dsh.remote.island

import android.content.Context
import java.io.Serializable

/**
 * 岛通知的持久化快照：前台服务据此在退后台 / 进程被杀重启后重建岛。
 * 只存渲染通知所需的纯文本数据，不依赖 LiveSession / flow。
 */
data class IslandNotificationSpec(
    val title: String,
    val text: String,
    val lines: List<String>,
    val chip: String,
    val anchorMs: Long,
    val promoted: Boolean,
    val actions: List<IslandAction>,
    /** 灵动岛左侧小图标资源名（随工具实时变化）。 */
    val iconName: String = IslandIcons.DEFAULT,
) : Serializable

object IslandNotification {

    private const val PREF = "dsh_island_notif"
    private const val K_TITLE = "title"
    private const val K_TEXT = "text"
    private const val K_LINES = "lines"
    private const val K_CHIP = "chip"
    private const val K_ANCHOR = "anchor"
    private const val K_PROMOTED = "promoted"
    private const val K_ACTIONS = "actions"
    private const val K_ICON = "icon_name"
    private const val K_VALID = "valid"

    /** 从快照生成通知所需文本（复用兜底渲染的文案逻辑）。 */
    fun compose(snap: IslandSnapshot, promoted: Boolean): IslandNotificationSpec {
        val (title, text, lines) = NotificationFallback.compose(snap)
        val chip = when (val c = snap.capsule) {
            is CapsuleView.RunningCount -> "${c.count} 项运行"
            is CapsuleView.PlanProgress -> "${c.done}/${c.total}"
            is CapsuleView.SingleActivity -> IslandText.fit(c.label, 14)
            is CapsuleView.DailyOverview -> "今日概览"
            is CapsuleView.DeviceStatus -> IslandText.fit(
                if (c.online) c.deviceName else "离线·${c.deviceName}", 14
            )
            CapsuleView.Idle -> "QuayBot"
        }
        val anchor = when (val c = snap.capsule) {
            is CapsuleView.SingleActivity -> c.sinceMs
            is CapsuleView.RunningCount -> c.sinceMs
            is CapsuleView.PlanProgress -> c.sinceMs
            else -> 0L
        }
        val actions = (snap.panel as? PanelView.Pending)?.items?.firstOrNull()?.actions.orEmpty()
        return IslandNotificationSpec(
            title, text, lines, chip, anchor, promoted, actions,
            iconName = IslandIcons.iconNameFor(snap),
        )
    }

    fun save(context: Context, spec: IslandNotificationSpec) {
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putBoolean(K_VALID, true)
            .putString(K_TITLE, spec.title)
            .putString(K_TEXT, spec.text)
            .putString(K_LINES, spec.lines.joinToString("\n"))
            .putString(K_CHIP, spec.chip)
            .putLong(K_ANCHOR, spec.anchorMs)
            .putBoolean(K_PROMOTED, spec.promoted)
            .putString(K_ACTIONS, spec.actions.joinToString(";") { a ->
                listOf(a.op, a.label, a.eventId, a.callId, a.questionId, a.optionIndex.toString(), a.sid)
                    .joinToString(",") { it.replace(",", "%2C").replace(";", "%3B") }
            })
            .putString(K_ICON, spec.iconName)
            .apply()
    }

    fun load(context: Context): IslandNotificationSpec? {
        val sp = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        if (!sp.getBoolean(K_VALID, false)) return null
        val actions = sp.getString(K_ACTIONS, "").orEmpty()
            .split(';').filter { it.isNotBlank() }.mapNotNull { raw ->
                val parts = raw.split(',').map { it.replace("%2C", ",").replace("%3B", ";") }
                if (parts.size < 7) return@mapNotNull null
                IslandAction(
                    op = parts[0], label = parts[1], eventId = parts[2], callId = parts[3],
                    questionId = parts[4], optionIndex = parts[5].toIntOrNull() ?: -1, sid = parts[6],
                )
            }
        return IslandNotificationSpec(
            title = sp.getString(K_TITLE, "QuayBot").orEmpty(),
            text = sp.getString(K_TEXT, "").orEmpty(),
            lines = sp.getString(K_LINES, "").orEmpty().split('\n').filter { it.isNotBlank() },
            chip = sp.getString(K_CHIP, "QuayBot").orEmpty(),
            anchorMs = sp.getLong(K_ANCHOR, 0L),
            promoted = sp.getBoolean(K_PROMOTED, false),
            actions = actions,
            iconName = sp.getString(K_ICON, IslandIcons.DEFAULT).orEmpty().ifBlank { IslandIcons.DEFAULT },
        )
    }

    fun has(context: Context): Boolean =
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean(K_VALID, false)

    fun clear(context: Context) {
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putBoolean(K_VALID, false).apply()
    }
}
