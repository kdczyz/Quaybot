package com.dsh.remote.island

import android.content.Context
import com.dsh.remote.ui.screens.chat.DshChatModel.ActivityKind
import java.io.Serializable

/** 岛偏好的本地读写（纯 SharedPreferences，UI 与 Source 共用一份）。 */
object IslandPrefsStore {
    private const val PREF = "dsh_island"
    fun load(context: Context): IslandPrefs {
        val sp = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        return IslandPrefs(
            enabled = sp.getBoolean("island_enabled", true),
            showThinking = sp.getBoolean("island_show_thinking", false),
            inForeground = sp.getBoolean("island_in_foreground", false),
            approvalOnly = sp.getBoolean("island_approval_only", false),
            showDailyStats = sp.getBoolean("island_show_daily_stats", true),
            alwaysOn = sp.getBoolean("island_always_on", true),
        )
    }
    fun save(context: Context, p: IslandPrefs) {
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putBoolean("island_enabled", p.enabled)
            .putBoolean("island_show_thinking", p.showThinking)
            .putBoolean("island_in_foreground", p.inForeground)
            .putBoolean("island_approval_only", p.approvalOnly)
            .putBoolean("island_show_daily_stats", p.showDailyStats)
            .putBoolean("island_always_on", p.alwaysOn)
            .apply()
    }
}

/** 收起态（胶囊）内容。 */
sealed interface CapsuleView {
    /** ≥2 个会话在运行。 */
    data class RunningCount(val count: Int, val sinceMs: Long) : CapsuleView

    /** 恰好 1 个会话在运行。 */
    data class SingleActivity(
        val sid: String,
        val kind: ActivityKind,
        val label: String,
        val detail: String,
        val sinceMs: Long,
    ) : CapsuleView

    /** 有任务计划时：胶囊显示计划完成进度（如 4/6），替代运行状态。 */
    data class PlanProgress(
        val done: Int,
        val total: Int,
        val sinceMs: Long,
    ) : CapsuleView

    /** 无运行会话但需常驻展示今日概览（退后台空闲态也上岛）。 */
    data class DailyOverview(
        val workTimeText: String,
        val tokensText: String,
    ) : CapsuleView

    /** 空闲态的胶囊：展示当前连接设备名 + 在线状态（替代工作时长/token）。 */
    data class DeviceStatus(
        val deviceName: String,
        val online: Boolean,
    ) : CapsuleView

    /** 无运行会话且无需展示（前台空闲）。 */
    data object Idle : CapsuleView
}

/** 展开态（面板）内容。 */
sealed interface PanelView {
    /** 有待办：审批 / 提问 / 计划审查。 */
    data class Pending(
        val items: List<PendingItem>,
        val totalPending: Int,
        val othersRunning: Int,
    ) : PanelView

    /** 无待办：今日工作概览。 */
    data class DailyStats(
        val dateLabel: String,
        val workTimeText: String,
        val tokensText: String,
        val sessionsToday: Int,
    ) : PanelView

    /** 有任务计划：显示计划步骤与完成进度（如"任务计划 (6/6)"）。 */
    data class Plan(
        val title: String,
        val done: Int,
        val total: Int,
        val steps: List<PlanStep>,
    ) : PanelView

    /** 空闲态面板：当前连接设备名 + 在线状态（替代工作时长/token）。 */
    data class Device(
        val name: String,
        val online: Boolean,
        val detail: String = "",
    ) : PanelView
}

/** 计划的一步。 */
data class PlanStep(
    val content: String,
    val status: String,   // pending / in_progress / completed
    val index: Int,
) {
    val isDone: Boolean get() = status == "completed"
    val isCurrent: Boolean get() = status == "in_progress"
}

data class PendingItem(
    val sid: String,
    val kind: PendingKind,
    val title: String,
    val body: String,
    val actions: List<IslandAction>,
)

enum class PendingKind { APPROVAL, QUESTION, PLAN_REVIEW, ACTION_CARD }

data class IslandAction(
    val op: String,           // approve / deny / answer / open / stop
    val label: String,
    val eventId: String = "",
    val callId: String = "",
    val questionId: String = "",
    val optionIndex: Int = -1,
    val sid: String = "",
) : Serializable

data class IslandSnapshot(
    val capsule: CapsuleView,
    val panel: PanelView,
    val updatedAt: Long,
    /** 文本 + 图标 + 计时锚点的哈希；相同则不重复 notify。 */
    val fingerprint: String,
    val capabilities: IslandCapabilities,
    /** 当前最新工具活动，用于灵动岛左侧小图标实时切换。 */
    val activityKind: ActivityKind? = null,
)

data class IslandCapabilities(
    val oppoSdkAvailable: Boolean = false,
    val promotedOngoing: Boolean = false,
    val usePanelApi: Boolean = false,
)

/** 今日累计（由 DailyUsageTracker 产出）。 */
data class DailyUsage(
    val dateKey: String,
    val activeMs: Long,
    val tokens: Long,
    val sessionIds: Set<String>,
)

data class IslandPrefs(
    val enabled: Boolean = true,
    val showThinking: Boolean = false,
    val inForeground: Boolean = false,
    val approvalOnly: Boolean = false,
    val showDailyStats: Boolean = true,
    /** 退后台空闲时也常驻上岛（显示今日概览）。 */
    val alwaysOn: Boolean = true,
)

/** 当前会话最新一步动作（岛的单任务胶囊靠它）。 */
data class ActivityTrace(
    val sid: String,
    val kind: ActivityKind,
    val label: String,
    val detail: String,
    val updatedAt: Long,
)
