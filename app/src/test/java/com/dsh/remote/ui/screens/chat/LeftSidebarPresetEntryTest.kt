package com.dsh.remote.ui.screens.chat

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.dsh.remote.gateway.LiveSession.AgentPresetItem
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/**
 * 侧栏模式切换验收：标准模式下不再提供 agent 预设展开/切换入口。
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
                accountPanelExpanded = true,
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
    fun standardSegmentDoesNotOpenPresetPicker() {
        sidebar()

        composeRule.onNodeWithText("标准").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("切换预设").assertDoesNotExist()

        composeRule.onNodeWithText("标准").performClick()

        // 点击已选中的「标准」只保持当前模式，不再弹出预设抽屉
        composeRule.onNodeWithText(presetSyncLine(false, 1_700_000_000_000L, null, 3))
            .assertDoesNotExist()
        composeRule.onNodeWithText("PTC 模式").assertDoesNotExist()
        composeRule.onNodeWithText("红队模式").assertDoesNotExist()
    }
}
