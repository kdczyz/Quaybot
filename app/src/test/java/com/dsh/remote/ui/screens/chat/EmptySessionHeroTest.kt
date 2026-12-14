package com.dsh.remote.ui.screens.chat

import androidx.compose.ui.test.junit4.createComposeRule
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
 * 极简新建空白会话 Hero 页验收：
 * - 工作区友好名解析；
 * - 极简三层排版（星芒徽章 / 主副标题 / 一体式双段悬浮胶囊）与点击交互；
 * - 未连接 / 异常状态引导页交互。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@ConscryptMode(ConscryptMode.Mode.OFF)
class EmptySessionHeroTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun workspaceLabelPrefersFriendlyWorkspaceTitle() {
        val workspaces = listOf(
            "我的项目" to "/Users/dev/work/quayremote",
            "默认工作区" to "/Users/dev/default",
        )
        assertEquals("我的项目", resolveWorkspaceDisplayLabel("/Users/dev/work/quayremote/", workspaces))
        assertEquals("other-repo", resolveWorkspaceDisplayLabel("/Users/dev/other-repo", workspaces))
        assertEquals("选择工作区", resolveWorkspaceDisplayLabel("", workspaces))
    }

    @Test
    fun rendersMinimalHeroAndOpensPresetPickerOnSegmentTap() {
        var refreshCount = 0

        composeRule.setContent {
            DshEmptyHero(
                sessionReady = true,
                cwd = "/Users/a1412/Desktop/quayremote",
                light = true,
                workspaces = listOf("quayremote" to "/Users/a1412/Desktop/quayremote"),
                agentPresets = listOf(
                    AgentPresetItem("standard", "标准模式", "处理代码、文件和资料，适合大多数任务", true, true),
                    AgentPresetItem("ptc", "PTC 模式", "批量调用工具", false, true),
                ),
                presetsSynced = true,
                selectedPresetId = "standard",
                onSelectWorkspace = {},
                onSelectPreset = {},
                onRefreshPresets = { refreshCount += 1 },
            )
        }

        composeRule.onNodeWithText("探索未至之境").assertExists()
        composeRule.onNodeWithText("处理代码、文件和资料，适合大多数任务").assertExists()
        composeRule.onNodeWithText("quayremote").assertExists()
        composeRule.onNodeWithText("标准模式").assertExists()

        // 点击一体式胶囊右侧模式段应刷新目录并弹出预设抽屉
        composeRule.onNodeWithText("标准模式").performClick()
        assertEquals(1, refreshCount)
        composeRule.onNodeWithText("选择工作模式（Agent 预设）").assertExists()
    }

    @Test
    fun rendersDarkModeDisconnectedHeroAction() {
        var retried = false

        composeRule.setContent {
            GatewayDisconnectedHero(
                light = false,
                title = "探索未至之境",
                subtitle = "连接失败，请点击重试或切换主机",
                actionLabel = "重新连接",
                isError = true,
                onAction = { retried = true },
            )
        }

        composeRule.onNodeWithText("探索未至之境").assertExists()
        composeRule.onNodeWithText("连接失败，请点击重试或切换主机").assertExists()
        composeRule.onNodeWithText("重新连接").performClick()
        assertTrue(retried)
    }
}
