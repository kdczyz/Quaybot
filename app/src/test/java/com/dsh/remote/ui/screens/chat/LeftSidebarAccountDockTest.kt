package com.dsh.remote.ui.screens.chat

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.dsh.remote.gateway.ConnectionKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/**
 * 侧栏底部连接切换模块回归测试：
 * - 最下方展开按钮主展示当前登录的 Remote 账号 + 当前连接设备状态；
 * - 展开后仅展示所添加和连接的设备列表、快捷编辑/二维码/添加设备及顶栏轻量账号动作。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@ConscryptMode(ConscryptMode.Mode.OFF)
class LeftSidebarAccountDockTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val sampleDevices = listOf(
        ReplicaAccount(
            name = "arm",
            subtitle = "https://quaybot.cc.cd/1206047395/remote1",
            status = "已连接",
            kind = ConnectionKind.GATEWAY,
        ),
        ReplicaAccount(
            name = "work-pc",
            subtitle = "root@192.168.1.24:22",
            status = "未连接",
            kind = ConnectionKind.SSH,
        ),
    )

    @Test
    fun bottomTriggerShowsLoggedInRemoteAccountAndExpandedShowsDevices() {
        var selectedIdx = -1
        var loginClicked = false
        var signOutClicked = false
        var addClicked = false
        var qrIdx = -1
        var editIdx = -1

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
                accounts = sampleDevices,
                selectedAccount = 0,
                accountDisplayName = "1206047395@qq.com",
                accountSignedIn = true,
                onAccountSelect = { selectedIdx = it },
                onAccountEdit = { editIdx = it },
                onAccountShowQr = { qrIdx = it },
                onAccountLogin = { loginClicked = true },
                onAccountSignOut = { signOutClicked = true },
                onAddConnection = { addClicked = true },
                onSettingsClick = {},
            )
        }

        // 最下方展开按钮显示登录的 Remote 账号 + 当前连接设备状态，且展开态右侧露出「云端 / 退出」
        composeRule.onNodeWithText("1206047395@qq.com").assertIsDisplayed()
        composeRule.onNodeWithText("arm · 已连接").assertIsDisplayed()
        composeRule.onNodeWithText("云端").assertIsDisplayed()
        composeRule.onNodeWithText("退出").assertIsDisplayed()

        // 展开区域纯展示所添加和连接的设备及添加按钮
        composeRule.onNodeWithText("连接设备 (2)").assertIsDisplayed()
        composeRule.onNodeWithText("arm").assertIsDisplayed()
        composeRule.onNodeWithText("work-pc").assertIsDisplayed()
        composeRule.onNodeWithText("添加设备").assertIsDisplayed()

        composeRule.onNodeWithText("work-pc").performClick()
        assertEquals(1, selectedIdx)

        composeRule.onNodeWithText("云端").performClick()
        assertTrue(loginClicked)

        composeRule.onNodeWithText("退出").performClick()
        assertTrue(signOutClicked)

        composeRule.onNodeWithText("添加设备").performClick()
        assertTrue(addClicked)

        composeRule.onNodeWithContentDescription("设备二维码").performClick()
        assertEquals(0, qrIdx)

        composeRule.onAllNodes(androidx.compose.ui.test.hasContentDescription("编辑设备"))[1].performClick()
        assertEquals(1, editIdx)
    }

    @Test
    fun collapsedBottomBarHidesCloudAndLogoutButtons() {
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
                accounts = sampleDevices,
                selectedAccount = 0,
                accountDisplayName = "1206047395@qq.com",
                accountSignedIn = true,
                onAccountSelect = {},
                onAddConnection = {},
                onSettingsClick = {},
            )
        }

        composeRule.onNodeWithText("1206047395@qq.com").assertIsDisplayed()
        composeRule.onNodeWithText("arm · 已连接").assertIsDisplayed()
        composeRule.onNodeWithText("云端").assertDoesNotExist()
        composeRule.onNodeWithText("退出").assertDoesNotExist()
    }

    @Test
    fun signedOutShowsRemoteLoginPromptOnBottomAndHeaderActionWhenExpanded() {
        var loginClicked = false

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
                accounts = sampleDevices,
                selectedAccount = 0,
                accountDisplayName = "",
                accountSignedIn = false,
                onAccountSelect = {},
                onAccountLogin = { loginClicked = true },
                onAddConnection = {},
                onSettingsClick = {},
            )
        }

        composeRule.onNodeWithText("Remote 未登录").assertIsDisplayed()
        composeRule.onNodeWithText("arm · 已连接").assertIsDisplayed()
        composeRule.onNodeWithText("登录").assertIsDisplayed()
        composeRule.onNodeWithText("登录").performClick()
        assertTrue(loginClicked)
    }
}
