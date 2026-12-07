package com.dsh.remote.island

import com.dsh.remote.ui.screens.chat.DshChatModel.ActivityKind
import org.junit.Assert.*
import org.junit.Test

/** 灵动岛左侧图标：按工具实时切换 + 计划进度兜底。 */
class IslandIconsTest {

    @Test
    fun `每种工具映射到不同单色图标`() {
        val names = ActivityKind.entries.map { IslandIcons.iconName(it) }
        // 至少覆盖 8 种不同图标，确保不是固定一个
        assertTrue("工具图标种类过少：$names", names.toSet().size >= 8)
    }

    @Test
    fun `各工具图标映射正确`() {
        assertEquals("ic_stat_thinking", IslandIcons.iconName(ActivityKind.THINKING))
        assertEquals("ic_stat_file", IslandIcons.iconName(ActivityKind.READ))
        assertEquals("ic_stat_search", IslandIcons.iconName(ActivityKind.SEARCH))
        assertEquals("ic_stat_edit", IslandIcons.iconName(ActivityKind.EDIT))
        assertEquals("ic_stat_terminal", IslandIcons.iconName(ActivityKind.COMMANDS))
        assertEquals("ic_stat_code", IslandIcons.iconName(ActivityKind.CODE))
        assertEquals("ic_stat_web", IslandIcons.iconName(ActivityKind.WEB_FETCH))
        assertEquals("ic_stat_subagent", IslandIcons.iconName(ActivityKind.SUBAGENTS))
        assertEquals("ic_stat_tool", IslandIcons.iconName(ActivityKind.TOOLS))
    }

    private fun snap(kind: ActivityKind?, capsule: CapsuleView) = IslandSnapshot(
        capsule = capsule,
        panel = PanelView.DailyStats("今日", "1 小时", "1k tokens", 1),
        updatedAt = 0L,
        fingerprint = "",
        capabilities = IslandCapabilities(),
        activityKind = kind,
    )

    @Test
    fun `有计划进度但无活动 - 图标用计划清单`() {
        val s = snap(null, CapsuleView.PlanProgress(3, 6, 0L))
        assertEquals("ic_stat_plan_progress", IslandIcons.iconNameFor(s))
    }

    @Test
    fun `有计划进度且有活动 - 图标仍跟随实时工具`() {
        val s = snap(ActivityKind.SEARCH, CapsuleView.PlanProgress(3, 6, 0L))
        assertEquals("ic_stat_search", IslandIcons.iconNameFor(s))
    }

    @Test
    fun `单任务活动 - 图标跟随工具`() {
        val s = snap(ActivityKind.EDIT, CapsuleView.SingleActivity("a", ActivityKind.EDIT, "", "", 0L))
        assertEquals("ic_stat_edit", IslandIcons.iconNameFor(s))
    }

    @Test
    fun `无活动无特殊胶囊 - 用默认图标`() {
        val s = snap(null, CapsuleView.Idle)
        assertEquals(IslandIcons.DEFAULT, IslandIcons.iconNameFor(s))
    }
}
