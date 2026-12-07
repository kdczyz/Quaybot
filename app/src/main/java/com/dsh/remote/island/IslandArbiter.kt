package com.dsh.remote.island

import com.dsh.remote.ui.screens.chat.DshChatModel.ActivityKind

/**
 * 仲裁输入（纯数据，无 Android / LiveSession 依赖，方便单测回放）。
 */
data class IslandInput(
    val approvals: List<ApprovalSeed>,
    val questions: List<QuestionSeed>,
    val runningSessions: List<RunningSeed>,
    val activity: ActivityTrace?,
    val daily: DailyUsage,
    val dailyDateLabel: String,
    /** 当前连接设备名（GatewayEntry.name）。 */
    val deviceName: String,
    /** 当前连接是否在线。 */
    val deviceOnline: Boolean,
    /** 当前会话的任务计划步骤（todos 投影）。 */
    val plan: List<PlanStep>,
    val activeSid: String,
    val appForeground: Boolean,
    val dismissedAt: Long,
    val prefs: IslandPrefs,
    val oppoSdkAvailable: Boolean,
    val promotedOngoing: Boolean,
    val usePanelApi: Boolean,
    val now: Long,
)

data class ApprovalSeed(
    val sid: String,
    val eventId: String,
    val callId: String,
    val toolName: String,
    val reason: String,
    val othersRunning: Int,
)

data class QuestionSeed(
    val sid: String,
    val callId: String,
    val kind: PendingKind,
    val title: String,
    val body: String,
    val questionId: String,
    val options: List<String>,
    val multiSelect: Boolean,
    val othersRunning: Int,
)

data class RunningSeed(
    val sid: String,
    val title: String,
    val sinceMs: Long,
)

/**
 * 纯函数仲裁：IslandInput → IslandSnapshot。
 *
 * 判定顺序：偏好闸 → 面板定内容（审批 > 提问 > 今日概览）→ 胶囊定内容（多任务计数 > 单任务动作 > idle）
 * → 前台抑制 → 划掉冷却。
 */
object IslandArbiter {

    private const val DISMISS_COOLDOWN_MS = 5 * 60_000L

    fun reduce(input: IslandInput): IslandSnapshot {
        val caps = IslandCapabilities(
            oppoSdkAvailable = input.oppoSdkAvailable,
            promotedOngoing = input.promotedOngoing,
            usePanelApi = input.usePanelApi,
        )

        // 1. 偏好闸
        if (!input.prefs.enabled) return idle(caps)

        val running = input.runningSessions
        val cooldownActive = input.dismissedAt > 0L &&
            input.now - input.dismissedAt < DISMISS_COOLDOWN_MS

        // 2. 面板内容
        var panel: PanelView
        var highlightSid = ""

        val approval = input.approvals.firstOrNull()
        val question = input.questions.firstOrNull()

        when {
            approval != null -> {
                highlightSid = approval.sid
                val actions = listOf(
                    IslandAction("approve", "批准", eventId = approval.eventId, callId = approval.callId, sid = approval.sid),
                    IslandAction("deny", "拒绝", eventId = approval.eventId, callId = approval.callId, sid = approval.sid),
                    IslandAction("open", "查看", sid = approval.sid),
                )
                val body = buildString {
                    append("工具 ").append(approval.toolName)
                    if (approval.reason.isNotBlank()) {
                        append(" · ").append(IslandText.fit(approval.reason, 18))
                    }
                }
                panel = PanelView.Pending(
                    items = listOf(
                        PendingItem(
                            sid = approval.sid,
                            kind = PendingKind.APPROVAL,
                            title = "需要审批",
                            body = IslandText.fit(body, 22),
                            actions = actions,
                        )
                    ),
                    totalPending = input.approvals.size + input.questions.size,
                    othersRunning = approval.othersRunning,
                )
            }

            question != null && !cooldownActive -> {
                highlightSid = question.sid
                val actions = mutableListOf<IslandAction>()
                if (!question.multiSelect && question.options.isNotEmpty() && question.options.size <= 3) {
                    question.options.forEachIndexed { idx, label ->
                        actions.add(
                            IslandAction(
                                "answer", IslandText.fit(label, 6), callId = question.callId,
                                questionId = question.questionId, optionIndex = idx, sid = question.sid,
                            )
                        )
                    }
                } else {
                    actions.add(IslandAction("answer", "回答", callId = question.callId, sid = question.sid))
                }
                actions.add(IslandAction("open", "查看", sid = question.sid))
                panel = PanelView.Pending(
                    items = listOf(
                        PendingItem(
                            sid = question.sid,
                            kind = question.kind,
                            title = question.title,
                            body = IslandText.fit(question.body, 22),
                            actions = actions,
                        )
                    ),
                    totalPending = input.approvals.size + input.questions.size,
                    othersRunning = question.othersRunning,
                )
            }

            input.plan.isNotEmpty() -> {
                // 有任务计划：展开显示计划步骤与进度（优先级低于审批/提问）
                val done = input.plan.count { it.isDone }
                val total = input.plan.size
                panel = PanelView.Plan(
                    title = "任务计划 ($done/$total)",
                    done = done,
                    total = total,
                    steps = input.plan,
                )
            }

            running.isNotEmpty() -> {
                // 运行中无待办无计划：面板显示今日工作概览
                panel = PanelView.DailyStats(
                    dateLabel = input.dailyDateLabel,
                    workTimeText = IslandText.workTimeText(input.daily.activeMs),
                    tokensText = IslandText.tokensText(input.daily.tokens),
                    sessionsToday = input.daily.sessionIds.size,
                )
            }

            else -> {
                // 静止态：展开显示当前连接设备名 + 在线状态
                panel = PanelView.Device(
                    name = input.deviceName.ifBlank { "未连接设备" },
                    online = input.deviceOnline,
                    detail = if (input.deviceOnline) "设备在线" else "设备已断开",
                )
            }
        }

        // 3. 胶囊内容
        // 有任务计划时优先显示"计划完成进度"，不再显示运行状态（用户要求）。
        val planDone = input.plan.count { it.isDone }
        val planTotal = input.plan.size
        val earliestStart = running.minByOrNull { it.sinceMs }?.sinceMs ?: input.now
        // 受理时进入胶囊的 tool 图标：计划态也跟随当前工具调用实时变化
        val capsule = when {
            planTotal > 0 -> CapsuleView.PlanProgress(planDone, planTotal, earliestStart)
            running.size >= 2 -> {
                val earliest = running.minByOrNull { it.sinceMs }?.sinceMs ?: input.now
                CapsuleView.RunningCount(running.size, earliest)
            }
            running.size == 1 -> {
                val only = running.first()
                val act = input.activity?.takeIf { it.sid == only.sid }
                if (act != null) {
                    // showThinking 只控制思考摘要（detail），不影响"思考中"标签本身
                    val detail = if (act.kind == ActivityKind.THINKING && !input.prefs.showThinking) "" else act.detail
                    CapsuleView.SingleActivity(
                        sid = only.sid,
                        kind = act.kind,
                        label = IslandText.fit(IslandText.capsuleLabel(act.kind), 14),
                        detail = detail,
                        sinceMs = only.sinceMs,
                    )
                } else {
                    CapsuleView.SingleActivity(
                        sid = only.sid,
                        kind = ActivityKind.THINKING,
                        label = IslandText.FALLBACK_LABEL,
                        detail = "",
                        sinceMs = only.sinceMs,
                    )
                }
            }
            else -> {
                // 空闲：退后台 + 常驻开关 → 设备名 + 在线状态胶囊；否则 Idle
                if (input.prefs.alwaysOn && !input.appForeground) {
                    CapsuleView.DeviceStatus(
                        deviceName = input.deviceName.ifBlank { "未连接" },
                        online = input.deviceOnline,
                    )
                } else {
                    CapsuleView.Idle
                }
            }
        }

        // 4. 前台抑制：用户正盯着目标会话时，轨迹/计数不上岛（审批/提问不受抑制）。
        //    无待办时目标 = 单任务会话；多任务/空闲不按会话抑制。
        if (highlightSid.isBlank() && capsule is CapsuleView.SingleActivity) {
            highlightSid = capsule.sid
        }
        val hasPending = panel is PanelView.Pending && panel.items.isNotEmpty()
        val viewingTarget = input.appForeground && !input.activeSid.isBlank() && input.activeSid == highlightSid
        if (viewingTarget && !hasPending && !input.prefs.inForeground) {
            return idle(caps)
        }

        // approvalOnly：只上审批/提问（今日概览也被视为"非待办"，按开关隐藏）
        if (input.prefs.approvalOnly && !hasPending) return idle(caps)

        // 5. 冷却：无待办时轨迹/计数静默；退后台的今日概览也尊重冷却（用户划掉后 5 分钟不打扰）
        if (cooldownActive && !hasPending) return idle(caps)

        // 图标跟随当前工具：即使胶囊显示计划进度，左侧图标仍取最新一步工具调用。
        val iconKind = input.activity?.kind
        val snap = IslandSnapshot(capsule, panel, input.now, "", caps, activityKind = iconKind)
        return snap.copy(fingerprint = IslandText.fingerprint(snap))
    }

    private fun idle(caps: IslandCapabilities): IslandSnapshot =
        IslandSnapshot(CapsuleView.Idle, PanelView.Pending(emptyList(), 0, 0),
            System.currentTimeMillis(), "idle", caps)
}
