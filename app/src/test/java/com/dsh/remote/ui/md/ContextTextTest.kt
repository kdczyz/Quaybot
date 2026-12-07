package com.dsh.remote.ui.md

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 注入上下文（记忆召回 / 场景导航 / 运行时提醒）只给模型看，不该出现在对话气泡里。 */
class ContextTextTest {

    @Test
    fun `memory and scene blocks are removed and the typed text survives`() {
        val raw = """
            <relevant-memories>
            以下是当前对话召回的相关记忆（仅作参考）：

            - [fact] 一条内部记忆
            </relevant-memories>

            <scene-navigation>
            Available scenes:
            - Scene: automation/routines
            </scene-navigation>

            清掉 sk
        """.trimIndent()

        assertEquals("清掉 sk", InjectedContext.strip(raw))
    }

    @Test
    fun `an unclosed block from a streaming frame never reaches the bubble`() {
        assertEquals("", InjectedContext.strip("<relevant-memories>\n- [fact] 半截"))
        assertEquals("先说结论", InjectedContext.strip("先说结论\n<scene-navigation>\n- Scene: a"))
    }

    @Test
    fun `plain prose and fenced code stay untouched`() {
        assertEquals("普通回答，没有注入。", InjectedContext.strip("普通回答，没有注入。"))
        val code = "```html\n<relevant-memories>示例</relevant-memories>\n```"
        assertEquals(code, InjectedContext.strip(code))
    }

    @Test
    fun `context-only message reports no visible text`() {
        assertFalse(InjectedContext.hasVisibleText("<scene-navigation>\n- Scene: a\n</scene-navigation>"))
        assertTrue(InjectedContext.hasVisibleText("<user-core>\n- x\n</user-core>\n\n真正的问题"))
    }

    @Test
    fun `markdown parser already drops injected blocks`() {
        val blocks = MdBlocks.parse(
            "<relevant-memories>\n- [fact] x\n</relevant-memories>\n\n## 结论\n正文",
        )
        val text = blocks.joinToString("\n") { it.text }
        assertFalse(text.contains("relevant-memories"))
        assertTrue(blocks.any { it.kind == MdBlocks.Kind.Heading && it.text == "结论" })
    }

    @Test
    fun `auto-dispatched vault and bootstrap service messages are hidden from chat UI`() {
        val vaultNotice = "[vault] 用户已把「https://idmsa.apple.com/appleauth/auth/authorize/signin」的账号密码存入密码箱（entryId=ve_2d86bc69bac56825d3）。请直接调用 vault_fill 填入当前窗口并继续原来的任务；不要再发卡片，也不用等用户再确认。"
        assertTrue(InjectedContext.isHiddenSystemUserMessage(vaultNotice))
        assertTrue(
            InjectedContext.isHiddenSystemUserMessage(
                "<scene-navigation>\n- Scene: browser-login\n</scene-navigation>\n\n$vaultNotice",
            ),
        )
        assertTrue(InjectedContext.isHiddenSystemUserMessage("[bot-bootstrap-v1]\n首次初始化"))
        assertTrue(InjectedContext.isHiddenSystemUserMessage("<scene-navigation>\n- Scene: a\n</scene-navigation>"))

        // 带图片附件的纯图消息和正常用户对话不能误隐藏
        assertFalse(InjectedContext.isHiddenSystemUserMessage("", hasAttachments = true))
        assertFalse(InjectedContext.isHiddenSystemUserMessage("帮我查一下 [vault] 密码箱怎么用"))
        assertFalse(InjectedContext.isHiddenSystemUserMessage("你是什么"))
    }

    @Test
    fun `buildFlowEntries hides vault service UserRow while keeping subsequent assistant reply`() {
        val items = listOf(
            com.dsh.remote.gateway.ChatTranscript.ChatItem(
                kind = com.dsh.remote.gateway.ChatTranscript.Kind.User,
                seq = 1,
                key = "u1",
                text = "帮我登录 iCloud",
                turn = 1,
            ),
            com.dsh.remote.gateway.ChatTranscript.ChatItem(
                kind = com.dsh.remote.gateway.ChatTranscript.Kind.Assistant,
                seq = 2,
                key = "a1",
                text = "请先填写密码箱卡片",
                turn = 1,
            ),
            com.dsh.remote.gateway.ChatTranscript.ChatItem(
                kind = com.dsh.remote.gateway.ChatTranscript.Kind.User,
                seq = 3,
                key = "u2",
                text = "[vault] 用户已把「https://idmsa.apple.com」的账号密码存入密码箱（entryId=ve_123）。请直接调用 vault_fill。",
                turn = 2,
            ),
            com.dsh.remote.gateway.ChatTranscript.ChatItem(
                kind = com.dsh.remote.gateway.ChatTranscript.Kind.Assistant,
                seq = 4,
                key = "a2",
                text = "已自动填入并继续登录",
                turn = 2,
            ),
        )
        val entries = com.dsh.remote.ui.screens.chat.DshChatModel.buildFlowEntries(items, sessionRunning = false)
        val userRows = entries.filterIsInstance<com.dsh.remote.ui.screens.chat.DshChatModel.FlowEntry.UserRow>()
        val assistantRows = entries.filterIsInstance<com.dsh.remote.ui.screens.chat.DshChatModel.FlowEntry.AssistantRow>()
        assertEquals(listOf("帮我登录 iCloud"), userRows.map { it.item.text })
        assertEquals(2, assistantRows.size)
    }
}
