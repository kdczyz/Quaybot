package com.dsh.remote.island

import com.dsh.remote.ui.screens.chat.DshChatModel.ActivityKind
import org.junit.Assert.*
import org.junit.Test

/**
 * IslandArbiter 状态矩阵单测：覆盖方案 §11 的核心场景。
 */
class IslandArbiterTest {

    private fun base(
        running: List<RunningSeed> = emptyList(),
        approvals: List<ApprovalSeed> = emptyList(),
        questions: List<QuestionSeed> = emptyList(),
        activity: ActivityTrace? = null,
        now: Long = 1_000_000L,
        foreground: Boolean = false,
        activeSid: String = "",
        daily: DailyUsage = DailyUsage("2026-12-04", 3 * 3_600_000L, 128_400L, setOf("a", "b")),
        deviceName: String = "workstation",
        deviceOnline: Boolean = true,
        plan: List<PlanStep> = emptyList(),
        prefs: IslandPrefs = IslandPrefs(),
        dismissedAt: Long = 0L,
    ) = IslandInput(
        approvals = approvals,
        questions = questions,
        runningSessions = running,
        activity = activity,
        daily = daily,
        dailyDateLabel = "今日 12-04",
        deviceName = deviceName,
        deviceOnline = deviceOnline,
        plan = plan,
        activeSid = activeSid,
        appForeground = foreground,
        dismissedAt = dismissedAt,
        prefs = prefs,
        oppoSdkAvailable = false,
        promotedOngoing = false,
        usePanelApi = false,
        now = now,
    )

    private fun editActivity(sid: String = "a") = ActivityTrace(
        sid, ActivityKind.EDIT, "修改文件", "LiveSession.kt +42 −7", 1_000_000L
    )

    private fun approval(sid: String = "a", others: Int = 0) = ApprovalSeed(
        sid, "evt-1", "call-1", "bash", "删除文件", others
    )

    private fun question(sid: String = "a", options: List<String> = listOf("测试", "预发"), multi: Boolean = false, others: Int = 0) =
        QuestionSeed(sid, "call-q", PendingKind.QUESTION, "需要你回答", "部署到哪个环境？", "q1", options, multi, others)

    @Test
    fun `1 单会话编辑 - 胶囊显示修改文件 面板今日统计`() {
        val s = IslandArbiter.reduce(base(running = listOf(RunningSeed("a", "重构", 900_000L)), activity = editActivity()))
        assertTrue(s.capsule is CapsuleView.SingleActivity)
        assertEquals("修改文件", (s.capsule as CapsuleView.SingleActivity).label)
        assertTrue(s.panel is PanelView.DailyStats)
        assertEquals("3 小时", (s.panel as PanelView.DailyStats).workTimeText)
        assertEquals("128k tokens", (s.panel as PanelView.DailyStats).tokensText)
    }

    @Test
    fun `2 单会话思考默认不显示摘要`() {
        val s = IslandArbiter.reduce(
            base(
                running = listOf(RunningSeed("a", "x", 900_000L)),
                activity = ActivityTrace("a", ActivityKind.THINKING, "思考中", "敏感思考内容", 1_000_000L),
            )
        )
        val cap = s.capsule as CapsuleView.SingleActivity
        assertEquals("思考中", cap.label)
        assertEquals("", cap.detail)
    }

    @Test
    fun `3 单会话思考开启开关后显示摘要`() {
        val s = IslandArbiter.reduce(
            base(
                running = listOf(RunningSeed("a", "x", 900_000L)),
                activity = ActivityTrace("a", ActivityKind.THINKING, "思考中", "正在梳理审批链路", 1_000_000L),
                prefs = IslandPrefs(showThinking = true),
            )
        )
        assertEquals("正在梳理审批链路", (s.capsule as CapsuleView.SingleActivity).detail)
    }

    @Test
    fun `4 多会话 - 胶囊显示个数 面板今日统计`() {
        val s = IslandArbiter.reduce(
            base(running = listOf(RunningSeed("a", "x", 900_000L), RunningSeed("b", "y", 800_000L)))
        )
        assertTrue(s.capsule is CapsuleView.RunningCount)
        assertEquals(2, (s.capsule as CapsuleView.RunningCount).count)
        assertEquals(800_000L, (s.capsule as CapsuleView.RunningCount).sinceMs)
        assertTrue(s.panel is PanelView.DailyStats)
    }

    @Test
    fun `5 待审批抢占 - 胶囊计数不变 面板审批动作`() {
        val s = IslandArbiter.reduce(
            base(
                running = listOf(
                    RunningSeed("a", "x", 900_000L),
                    RunningSeed("b", "y", 800_000L),
                    RunningSeed("c", "z", 850_000L),
                ),
                approvals = listOf(approval(others = 2)),
            )
        )
        assertEquals(3, (s.capsule as CapsuleView.RunningCount).count)
        val p = s.panel as PanelView.Pending
        assertEquals(PendingKind.APPROVAL, p.items.first().kind)
        assertEquals(listOf("approve", "deny", "open"), p.items.first().actions.map { it.op })
        assertEquals(2, p.othersRunning)
    }

    @Test
    fun `6 提问单选两选项 - 面板直接给选项动作`() {
        val s = IslandArbiter.reduce(base(questions = listOf(question())))
        val p = s.panel as PanelView.Pending
        assertEquals(listOf("answer", "answer", "open"), p.items.first().actions.map { it.op })
        assertEquals("测试", p.items.first().actions[0].label)
        assertEquals(0, p.items.first().actions[0].optionIndex)
    }

    @Test
    fun `7 提问多选 - 只留回答与查看`() {
        val s = IslandArbiter.reduce(
            base(questions = listOf(question(options = listOf("A", "B", "C", "D", "E"), multi = true)))
        )
        val p = s.panel as PanelView.Pending
        assertEquals(listOf("answer", "open"), p.items.first().actions.map { it.op })
    }

    @Test
    fun `8 审批优先于提问`() {
        val s = IslandArbiter.reduce(base(approvals = listOf(approval()), questions = listOf(question())))
        assertEquals(PendingKind.APPROVAL, (s.panel as PanelView.Pending).items.first().kind)
    }

    @Test
    fun `9 前台同会话看轨迹 - 不上岛`() {
        val s = IslandArbiter.reduce(
            base(
                running = listOf(RunningSeed("a", "x", 900_000L)),
                activity = editActivity(),
                foreground = true,
                activeSid = "a",
            )
        )
        assertTrue(s.capsule is CapsuleView.Idle)
    }

    @Test
    fun `10 前台同会话但有审批 - 仍然上岛`() {
        val s = IslandArbiter.reduce(
            base(approvals = listOf(approval()), foreground = true, activeSid = "a")
        )
        assertTrue(s.panel is PanelView.Pending)
        assertTrue((s.panel as PanelView.Pending).items.isNotEmpty())
    }

    @Test
    fun `11 划掉冷却期内 - 轨迹静默但审批穿透`() {
        val now = 1_000_000L
        val quiet = IslandArbiter.reduce(
            base(
                running = listOf(RunningSeed("a", "x", 900_000L)),
                activity = editActivity(),
                dismissedAt = now - 60_000L,
                now = now,
            )
        )
        assertTrue(quiet.capsule is CapsuleView.Idle)

        val urgent = IslandArbiter.reduce(
            base(approvals = listOf(approval()), dismissedAt = now - 60_000L, now = now)
        )
        assertTrue((urgent.panel as PanelView.Pending).items.isNotEmpty())
    }

    @Test
    fun `12 总开关关闭 - 全 idle`() {
        val s = IslandArbiter.reduce(
            base(
                running = listOf(RunningSeed("a", "x", 900_000L)),
                approvals = listOf(approval()),
                prefs = IslandPrefs(enabled = false),
            )
        )
        assertTrue(s.capsule is CapsuleView.Idle)
        assertTrue((s.panel as PanelView.Pending).items.isEmpty())
    }

    @Test
    fun `13 approvalOnly - 无待办不上岛`() {
        val s = IslandArbiter.reduce(
            base(
                running = listOf(RunningSeed("a", "x", 900_000L)),
                activity = editActivity(),
                prefs = IslandPrefs(approvalOnly = true),
            )
        )
        assertTrue(s.capsule is CapsuleView.Idle)
    }

    @Test
    fun `14 指纹不含计时锚点 - 走字不触发更新`() {
        val a = IslandArbiter.reduce(base(running = listOf(RunningSeed("a", "x", 900_000L)), activity = editActivity()))
        val b = IslandArbiter.reduce(
            base(running = listOf(RunningSeed("a", "x", 800_000L)), activity = editActivity(), now = 2_000_000L)
        )
        // 只有 sinceMs 与 now 不同，其余一致 → 指纹相同
        assertEquals(a.fingerprint, b.fingerprint)
    }

    @Test
    fun `15 退后台空闲 - 常驻开关开 显示设备名与在线状态`() {
        val s = IslandArbiter.reduce(base(foreground = false)) // 默认 alwaysOn=true
        assertTrue(s.capsule is CapsuleView.DeviceStatus)
        val cap = s.capsule as CapsuleView.DeviceStatus
        assertEquals("workstation", cap.deviceName)
        assertTrue(cap.online)
        assertTrue(s.panel is PanelView.Device)
        val p = s.panel as PanelView.Device
        assertEquals("workstation", p.name)
        assertTrue(p.online)
    }

    @Test
    fun `16 退后台空闲 - 关闭常驻开关则 idle`() {
        val s = IslandArbiter.reduce(
            base(foreground = false, prefs = IslandPrefs(alwaysOn = false))
        )
        assertTrue(s.capsule is CapsuleView.Idle)
    }

    @Test
    fun `17 前台空闲 - 不显示设备胶囊`() {
        val s = IslandArbiter.reduce(base(foreground = true))
        assertTrue(s.capsule is CapsuleView.Idle)
    }

    @Test
    fun `18 退后台空闲但 approvalOnly - 不上岛`() {
        val s = IslandArbiter.reduce(
            base(foreground = false, prefs = IslandPrefs(approvalOnly = true))
        )
        assertTrue(s.capsule is CapsuleView.Idle)
    }

    @Test
    fun `19 设备离线 - 静止态胶囊与面板显示离线`() {
        val s = IslandArbiter.reduce(base(foreground = false, deviceOnline = false))
        val cap = s.capsule as CapsuleView.DeviceStatus
        assertEquals("workstation", cap.deviceName)
        assertTrue(!cap.online)
        val p = s.panel as PanelView.Device
        assertTrue(!p.online)
        assertEquals("设备已断开", p.detail)
    }

    private fun samplePlan() = listOf(
        PlanStep("探索代码库，定位实现", "completed", 1),
        PlanStep("分析参考图片样式", "completed", 2),
        PlanStep("设计新样式", "completed", 3),
        PlanStep("实现卡片重构", "completed", 4),
        PlanStep("实现详情页样式", "completed", 5),
        PlanStep("添加测试", "in_progress", 6),
    )

    @Test
    fun `20 有任务计划 - 展开显示任务计划与进度`() {
        val s = IslandArbiter.reduce(base(plan = samplePlan()))
        assertTrue(s.panel is PanelView.Plan)
        val p = s.panel as PanelView.Plan
        assertEquals("任务计划 (5/6)", p.title)
        assertEquals(5, p.done)
        assertEquals(6, p.total)
        assertEquals(6, p.steps.size)
        assertTrue(p.steps.last().isCurrent)
    }

    @Test
    fun `21 任务计划完成 - 显示 6 分之 6`() {
        val allDone = samplePlan().map { it.copy(status = "completed") }
        val s = IslandArbiter.reduce(base(plan = allDone))
        val p = s.panel as PanelView.Plan
        assertEquals("任务计划 (6/6)", p.title)
    }

    @Test
    fun `22 计划优先级低于审批`() {
        val s = IslandArbiter.reduce(base(plan = samplePlan(), approvals = listOf(approval())))
        assertTrue(s.panel is PanelView.Pending)
        assertEquals(PendingKind.APPROVAL, (s.panel as PanelView.Pending).items.first().kind)
    }

    @Test
    fun `23 运行中且有计划 - 计划优先展示`() {
        val s = IslandArbiter.reduce(
            base(
                running = listOf(RunningSeed("a", "x", 900_000L)),
                activity = editActivity(),
                plan = samplePlan(),
            )
        )
        // 有任务计划时胶囊优先展示计划完成进度（用户要求），面板仍是计划步骤。
        assertTrue(s.capsule is CapsuleView.PlanProgress)
        assertEquals(6, (s.capsule as CapsuleView.PlanProgress).total)
        assertTrue(s.panel is PanelView.Plan)               // 面板显示计划
        // 图标仍跟随当前工具调用（计划态不丢活动图标）。
        assertEquals(ActivityKind.EDIT, s.activityKind)
    }
}
