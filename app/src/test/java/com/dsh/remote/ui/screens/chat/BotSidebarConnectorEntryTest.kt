package com.dsh.remote.ui.screens.chat

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/**
 * 侧栏底部右侧圆钮回归测试：
 * - BOT 模式显示为「连接器」，点击后侧栏切换为「添加连接器」预留页；
 * - 点击返回后回到 BOT 列表；
 * - 标准模式仍为「新建会话」并触发新建回调。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@ConscryptMode(ConscryptMode.Mode.OFF)
class BotSidebarConnectorEntryTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun botModeBottomActionShowsConnectorAndOpensAddConnectorPage() {
        composeRule.setContent {
            ReplicaLeftSidebar(
                selectedMode = ChatMode.BOT,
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
                accounts = emptyList(),
                selectedAccount = 0,
                onAccountSelect = {},
                onAddConnection = {},
                onSettingsClick = {},
            )
        }

        composeRule.onNodeWithContentDescription("连接器").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("新建会话").assertDoesNotExist()

        composeRule.onNodeWithContentDescription("连接器").performClick()
        composeRule.onNodeWithText("添加连接器").assertIsDisplayed()
        composeRule.onNodeWithText("连接器即将开放").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("返回").performClick()
        composeRule.onNodeWithText("添加连接器").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("连接器").assertIsDisplayed()
    }

    @Test
    fun standardModeBottomActionStillStartsNewSession() {
        var newSessionClicked = false
        composeRule.setContent {
            ReplicaLeftSidebar(
                selectedMode = ChatMode.HARNESS,
                onModeToggle = {},
                onSessionClick = {},
                onSessionPinToggle = {},
                onSessionRename = { _, _ -> },
                onSessionFork = {},
                onSessionArchive = {},
                onNewSession = { newSessionClicked = true },
                onCloseSidebar = {},
                folders = emptyList(),
                currentSessionId = "",
                onFolderToggle = {},
                accountPanelExpanded = false,
                onAccountToggle = {},
                accounts = emptyList(),
                selectedAccount = 0,
                onAccountSelect = {},
                onAddConnection = {},
                onSettingsClick = {},
            )
        }

        composeRule.onNodeWithContentDescription("连接器").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("新建会话").performClick()
        assertTrue(newSessionClicked)
    }
}
