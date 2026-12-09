package com.dsh.remote.ui.screens.chat

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.performClick
import com.dsh.remote.gateway.LiveSession.AgentPresetItem
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/**
 * 侧栏入口验收：点顶栏模式胶囊必须打开「底部抽屉」而不是居中弹窗，
 * 且抽屉头部带网关同步状态、条目用中文模式名。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@ConscryptMode(ConscryptMode.Mode.OFF)
class LeftSidebarPresetEntryTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun sidebar(onSelect: (String) -> Unit = {}) {
        composeRule.setContent {
            ReplicaLeftSidebar(
                selectedMode = ChatMode.HARNESS,
                onModeToggle = {},
                onSessionClick = {},
                onSessionPinToggle = {},
                onSessionRename = { _, _ -> },
                onSessionFork = {},
                onSessionArchive = {},
                onNewSession = {},
                onCloseSidebar = {},
                folders = emptyList(),
                currentSessionId = "",
                onFolderToggle = {},
                accountPanelExpanded = false,
                onAccountToggle = {},
                accounts = listOf(ReplicaAccount(name = "arm", subtitle = "127.0.0.1")),
                selectedAccount = 0,
                onAccountSelect = {},
                onAddConnection = {},
                onSettingsClick = {},
                agentPresets = listOf(
                    AgentPresetItem("standard", "standard", "", true, true),
                    AgentPresetItem("ptc", "ptc", "", false, true),
                    AgentPresetItem("redteam", "红队模式", "攻防演练模式", false, false),
                ),
                activePresetId = "standard",
                onSelectAgentPreset = onSelect,
                presetSyncedAtMillis = 1_700_000_000_000L,
            )
        }
    }

    @Test
    fun capsuleOpensSheetWithGatewaySyncLineAndAnchoredToBottom() {
        sidebar()
        // 胶囊上必须已经是中文短名（不是裸 id）
        composeRule.onNodeWithText("标准").assertExists()
        composeRule.onNodeWithText("标准").performClick()

        // 抽屉头部同步行：只有底部抽屉才有（旧居中弹窗没有这一行）
        val syncLine = presetSyncLine(false, 1_700_000_000_000L, null, 3)
        composeRule.onNodeWithText(syncLine).assertExists()
        composeRule.onNodeWithText("PTC 模式").assertExists()
        composeRule.onNodeWithText("红队模式").assertExists()

        // 形态断言：内容必须贴着屏幕底部（居中弹窗会落在屏幕中部）。
        // 抽屉在独立 Dialog 窗口里，所以有两个 root，取最高的那个当屏幕高度。
        val rootHeight = composeRule.onAllNodes(isRoot()).fetchSemanticsNodes()
            .maxOf { it.size.height }.toFloat()
        val sheetBottom = composeRule.onNodeWithText("红队模式").fetchSemanticsNode().boundsInRoot.bottom
        assertTrue("sheet 应贴底：bottom=$sheetBottom root=$rootHeight", sheetBottom > rootHeight * 0.6f)
    }
}
