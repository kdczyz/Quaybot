package com.dsh.remote.ui.screens.chat

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@ConscryptMode(ConscryptMode.Mode.OFF)
class AssistantActionRowUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun copyForkAndTokenUsageDetailWorkCleanly() {
        var forked = false
        var lastNotice = ""

        composeRule.setContent {
            AssistantActionRow(
                text = "最终回答内容",
                usage = AssistantTurnUsage(
                    inputTokens = 12_400L,
                    outputTokens = 3_200L,
                    cacheReadTokens = 8_000L,
                    thinkTokens = 1_500L,
                    turnTokens = 25_100L,
                    sessionTokens = 1_100_000L,
                ),
                light = true,
                onForkSession = { forked = true },
                onNotice = { lastNotice = it },
            )
        }

        composeRule.onNodeWithText("复制").assertIsDisplayed().performClick()
        assertEquals("已复制回答", lastNotice)
        composeRule.onNodeWithText("已复制").assertIsDisplayed()

        composeRule.onNodeWithText("分支").assertIsDisplayed().performClick()
        assertTrue(forked)

        composeRule.onNodeWithText("25.1K").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("本轮 Token 用量").assertIsDisplayed()
        composeRule.onNodeWithText("输入").assertIsDisplayed()
        composeRule.onNodeWithText("输出").assertIsDisplayed()
        composeRule.onNodeWithText("缓存读取").assertIsDisplayed()
        composeRule.onNodeWithText("思考").assertIsDisplayed()
    }
}
