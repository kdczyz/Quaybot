package com.dsh.remote.ui.screens.chat

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.dsh.remote.gateway.LiveSession.AgentPresetItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/**
 * 预设抽屉验收：列表必须原样呈现网关目录（含自定义预设与 broken 原因），
 * 点击只回传网关 id，本地不推断、不伪造。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@ConscryptMode(ConscryptMode.Mode.OFF)
class AgentPresetPickerSheetTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val gatewayRoster = listOf(
        AgentPresetItem("standard", "标准模式", "通用工具与平衡策略", true, true),
        AgentPresetItem("ptc", "PTC 模式", "批量调用工具", false, true),
        AgentPresetItem("redteam", "红队模式", "攻防演练模式", false, false),
        AgentPresetItem("broken-mode", "坏掉的模式", "加载失败的自定义预设", false, false, broken = "tool-subagent-list-agents: never started"),
    )

    @Test
    fun rendersGatewayRosterWithCustomAndBrokenStates() {
        composeRule.setContent {
            AgentPresetPickerSheet(
                presets = gatewayRoster,
                activePresetId = "standard",
                onSelect = {},
                onDismiss = {},
                syncing = false,
                syncedAtMillis = 1_700_000_000_000L,
                syncError = null,
            )
        }

        composeRule.onNodeWithText("标准模式").assertExists()
        composeRule.onNodeWithText("红队模式").assertExists()
        // 自定义预设来自网关，不能被打成内置
        composeRule.onAllNodesWithText("自定义").assertCountEquals(2)
        // broken 原因必须可见，用户才知道为什么点不动
        composeRule.onNodeWithText("不可用：tool-subagent-list-agents: never started").assertExists()
    }

    @Test
    fun tappingRowReportsGatewayId() {
        var picked: String? = null
        composeRule.setContent {
            PresetSheetRow(
                preset = gatewayRoster.first { it.id == "redteam" },
                selected = false,
                switching = false,
                onClick = { picked = "redteam" },
            )
        }
        composeRule.onNodeWithText("红队模式").performClick()
        assertEquals("redteam", picked)
    }

    @Test
    fun brokenPresetRowHasNoClickAction() {
        var clicked = false
        composeRule.setContent {
            PresetSheetRow(
                preset = gatewayRoster.first { it.id == "broken-mode" },
                selected = false,
                switching = false,
                onClick = { clicked = true },
            )
        }
        // broken 行必须没有可点击语义：点不动是产品行为，不是测试偶然
        composeRule.onNodeWithText("坏掉的模式").assertIsNotEnabled()
        assertEquals(false, clicked)
    }

    @Test
    fun emptyRosterExplainsGatewayStateInsteadOfInventingPresets() {
        composeRule.setContent {
            AgentPresetPickerSheet(
                presets = emptyList(),
                activePresetId = "standard",
                onSelect = {},
                onDismiss = {},
                syncedAtMillis = 1_700_000_000_000L,
            )
        }

        composeRule.onNodeWithText("网关没有返回任何 Agent 预设，请检查 DSH 预设注册表。").assertExists()
        composeRule.onAllNodesWithText("标准模式").assertCountEquals(0)
    }

    @Test
    fun syncLineDistinguishesFreshSyncFromFailure() {
        assertTrue(presetSyncLine(false, 1_700_000_000_000L, null, 4).startsWith("已同步网关 · "))
        assertTrue(presetSyncLine(false, null, null, 4).contains("共 4 个模式"))
        assertTrue(presetSyncLine(false, null, "socket closed", 0).startsWith("同步失败：socket closed"))
        assertTrue(presetSyncLine(true, null, null, 0).contains("正在从网关同步"))
    }

    @Test
    fun builtInPresetsKeepChineseLabelsEvenWhenGatewayEchoesIdAsName() {
        // 网关对内置预设经常把 id 回填进 name：界面必须仍是中文，不能出现裸 id
        assertEquals("标准模式", presetDisplayName(AgentPresetItem("standard", "standard", "", true, true), "standard"))
        assertEquals("PTC 模式", presetDisplayName(AgentPresetItem("ptc", "ptc", "", false, true), "ptc"))
        assertEquals("极简模式", presetDisplayName(AgentPresetItem("minimal", "", "", false, true), "minimal"))
        assertEquals("创造模式", presetDisplayName(AgentPresetItem("cordis", "cordis", "", false, true), "cordis"))
        // 胶囊短名同样走中文
        assertEquals("标准", presetShortLabel(AgentPresetItem("standard", "standard", "", true, true), "standard"))
        assertEquals("PTC", presetShortLabel(AgentPresetItem("ptc", "ptc", "", false, true), "ptc"))
    }

    @Test
    fun customPresetsUseGatewayNameAndFallBackToId() {
        assertEquals("红队模式", presetDisplayName(AgentPresetItem("redteam", "红队模式", "", false, false), "redteam"))
        assertEquals("自定义甲", presetDisplayName(AgentPresetItem("x", "自定义甲", "", false, false), "x"))
        // 自定义预设没起名字（name == id）时不伪造中文名
        assertEquals("my-mode", presetDisplayName(AgentPresetItem("my-mode", "my-mode", "", false, false), "my-mode"))
    }

    @Test
    fun builtInPresetsNeverRenderBlankDescription() {
        assertTrue(presetDescription(AgentPresetItem("standard", "standard", "", true, true)).isNotBlank())
        assertTrue(presetDescription(AgentPresetItem("ptc", "ptc", "", false, true)).isNotBlank())
        assertEquals("网关给的描述", presetDescription(AgentPresetItem("x", "自定义甲", "网关给的描述", false, false)))
    }
}
