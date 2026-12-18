package com.dsh.remote.ui.screens.chat

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import com.dsh.remote.gateway.BotModeModels
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/**
 * BOT 概览顶部横向拨盘：
 * - 左右滑动切换并触发一次轻触感反馈；
 * - 点按侧边 BOT 也能切换；
 * - 名称标签随中间 BOT 更新。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@ConscryptMode(ConscryptMode.Mode.OFF)
class BotOverviewSwitcherTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun bot(id: String, name: String) = BotModeModels.BotInfo(
        id = id,
        name = name,
        role = "",
        avatar = BotModeModels.BotAvatarConfig(
            avatarId = "shape-sphere",
            color = "#4d6bfe",
            material = "flat",
            clay = false,
        ),
        running = false,
    )

    @Test
    fun swipeAndTapSwitchBotWithHapticTick() {
        val bots = listOf(bot("a", "aaa"), bot("b", "bbb"), bot("c", "ccc"))
        val activeId = mutableStateOf("b")
        val selected = mutableListOf<String>()
        val haptics = mutableListOf<HapticFeedbackType>()
        val recordingHaptic = object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                haptics += hapticFeedbackType
            }
        }

        composeRule.setContent {
            CompositionLocalProvider(LocalHapticFeedback provides recordingHaptic) {
                BotOverviewSwitcher(
                    bots = bots,
                    activeBotId = activeId.value,
                    animateAvatars = false,
                    onSelect = {
                        activeId.value = it.id
                        selected += it.id
                    },
                )
            }
        }

        composeRule.onNodeWithText("bbb").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("当前 BOT bbb").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("当前 BOT bbb").performTouchInput { swipeLeft() }
        composeRule.waitUntil(timeoutMillis = 5_000) { activeId.value == "c" }
        composeRule.waitForIdle()

        assertEquals(listOf("c"), selected)
        assertEquals(listOf(HapticFeedbackType.TextHandleMove), haptics)
        composeRule.onNodeWithText("ccc").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("当前 BOT ccc").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("切换到 bbb").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) { activeId.value == "b" }
        composeRule.waitForIdle()

        assertEquals(listOf("c", "b"), selected)
        assertEquals(2, haptics.size)
        assertEquals(HapticFeedbackType.TextHandleMove, haptics.last())
        composeRule.onNodeWithText("bbb").assertIsDisplayed()
    }

    @Test
    fun initialActiveBotCentersWithoutHapticOrSelection() {
        val bots = listOf(bot("a", "aaa"), bot("b", "bbb"), bot("c", "ccc"))
        val haptics = mutableListOf<HapticFeedbackType>()
        val selected = mutableListOf<String>()
        val recordingHaptic = object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                haptics += hapticFeedbackType
            }
        }

        composeRule.setContent {
            CompositionLocalProvider(LocalHapticFeedback provides recordingHaptic) {
                BotOverviewSwitcher(
                    bots = bots,
                    activeBotId = "c",
                    animateAvatars = false,
                    onSelect = { selected += it.id },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("ccc").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("当前 BOT ccc").assertIsDisplayed()
        assertEquals(emptyList<String>(), selected)
        assertEquals(emptyList<HapticFeedbackType>(), haptics)
    }
}
