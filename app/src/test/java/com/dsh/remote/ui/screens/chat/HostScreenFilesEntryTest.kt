package com.dsh.remote.ui.screens.chat

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.dsh.remote.gateway.HostScreenStreamState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/**
 * 标准模式「物理主屏幕」卡片快捷操作回归：
 * - 原「屏幕」全屏按钮替换为「文件」按钮（全屏仍可点上方预览进入）；
 * - 点击「文件」触发远程文件入口与轻震动反馈。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@ConscryptMode(ConscryptMode.Mode.OFF)
class HostScreenFilesEntryTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun filesChipReplacesScreenButtonAndFiresHaptic() {
        var filesOpened = false
        val hapticEvents = mutableListOf<HapticFeedbackType>()
        composeRule.setContent {
            CompositionLocalProvider(
                LocalHapticFeedback provides object : HapticFeedback {
                    override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                        hapticEvents += hapticFeedbackType
                    }
                },
            ) {
                HostScreenSidebarCard(
                    hostInfo = null,
                    streamState = HostScreenStreamState(),
                    hostKey = "host-test",
                    isUsageTabActive = false,
                    onRefreshState = {},
                    onOpenStream = {},
                    onCloseStream = {},
                    onAttachSurface = {},
                    onDetachSurface = {},
                    onTakeover = {},
                    onRelease = {},
                    onDismissConflict = {},
                    onSendInput = { _, _ -> },
                    onOpenHomeFiles = { filesOpened = true },
                )
            }
        }

        composeRule.onNodeWithText("屏幕").assertDoesNotExist()
        composeRule.onNodeWithText("文件").assertIsDisplayed().performClick()

        assertTrue(filesOpened)
        assertEquals(listOf(HapticFeedbackType.TextHandleMove), hapticEvents)
    }
}
