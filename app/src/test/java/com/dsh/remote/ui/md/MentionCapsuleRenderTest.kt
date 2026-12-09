package com.dsh.remote.ui.md

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/** @提及胶囊真实渲染契约：正文里的 @名字作为 inlineContent 胶囊出现，且头像插槽按名字被调用。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@ConscryptMode(ConscryptMode.Mode.OFF)
class MentionCapsuleRenderTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun mentionRendersCapsuleAndInvokesAvatarSlot() {
        val mentioned = mutableListOf<String>()
        composeRule.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalMentionAvatarSlot provides { name -> mentioned += name }) {
                    Column {
                        MarkdownBody(md = "大家好我是 @测试Bot ，请指教")
                    }
                }
            }
        }
        // 胶囊的可见文本（@名字）应出现在渲染树中
        composeRule.onNodeWithText("@测试Bot", substring = true).assertExists()
        composeRule.waitForIdle()
        // 头像插槽应按被 @ 的名字调用一次
        org.junit.Assert.assertTrue(mentioned.contains("测试Bot"))
    }

    @Test
    fun plainTextWithoutMentionDoesNotInvokeAvatarSlot() {
        val mentioned = mutableListOf<String>()
        composeRule.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalMentionAvatarSlot provides { name -> mentioned += name }) {
                    Column {
                        MarkdownBody(md = "这是一段没有任何提及的普通回复")
                    }
                }
            }
        }
        composeRule.waitForIdle()
        org.junit.Assert.assertTrue(mentioned.isEmpty())
    }
}
