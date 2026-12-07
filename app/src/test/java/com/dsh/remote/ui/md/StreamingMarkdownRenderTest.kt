package com.dsh.remote.ui.md

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/**
 * 流式渲染契约（匀速吐字版）：
 * - 稳定前缀走缓存 MarkdownBody：标题/列表/表格等块级结构只解析一次。
 * - 活跃尾段走纯文本 inlineMarkdown：每帧成本与回答总长度无关，不做块级解析（不顿挫）。
 * - 落定后由 AssistantReplyView 切完整 MarkdownBlock，一次全量渲染。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@ConscryptMode(ConscryptMode.Mode.OFF)
class StreamingMarkdownRenderTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun stablePrefixRendersMarkdownStructure() {
        val md = "# 安装步骤\n\n正文尾段"
        composeRule.setContent {
            MaterialTheme {
                StreamingMarkdownBody(md = md, stablePrefix = 8, onLinkClick = null)
            }
        }
        // 稳定前缀（标题）必须作为 Markdown 结构渲染，而不是字面 "# 安装步骤"。
        composeRule.onNodeWithText("安装步骤").assertExists()
    }

    @Test
    fun activeTailRendersAsPlainTextWithoutBlockParsing() {
        // 活跃尾段含未闭合列表/表格标记：不应被解析成块级结构，原样可见即可。
        val md = "段落\n\n- 第一步\n| 架构 | ARM64"
        composeRule.setContent {
            MaterialTheme {
                StreamingMarkdownBody(md = md, stablePrefix = 4, onLinkClick = null)
            }
        }
        composeRule.onNodeWithText("第一步", substring = true).assertExists()
        composeRule.onNodeWithText("ARM64", substring = true).assertExists()
    }
}
