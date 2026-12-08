package com.dsh.remote.ui.screens.chat

import com.dsh.remote.gateway.ChatTranscript.ChatItem
import com.dsh.remote.gateway.ChatTranscript.Kind
import com.dsh.remote.gateway.ChatTranscript.ToolInfo
import com.dsh.remote.gateway.ChatTranscript.ToolStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「工作步骤展示」四档的规则：简洁 1 行 / 标准 3 行 / 详细全步骤但无思考无详情 /
 * 不展示工具调用（整组不出现，也不留折叠摘要）。
 *
 * 已下线的「完全展开 `verbose`」只作为历史值出现，读入归到详细。
 */
class TranscriptViewModeTest {

    @Test
    fun `normalize keeps the four modes and maps retired ones`() {
        val mode = DshChatModel.TranscriptViewMode
        assertEquals("compact", mode.normalize("compact"))
        assertEquals("standard", mode.normalize("standard"))
        assertEquals("detailed", mode.normalize("detailed"))
        assertEquals("hidden", mode.normalize("hidden"))
        // 完全展开已下线：读入归到详细；旧别名同理
        assertEquals("detailed", mode.normalize("verbose"))
        assertEquals("detailed", mode.normalize("normal"))
        assertEquals("detailed", mode.normalize("expanded"))
        // 未知 / 缺省按默认档简洁（折叠态只留最新 1 步）
        assertEquals("compact", mode.normalize(""))
        assertEquals("compact", mode.normalize(null))
        assertEquals("compact", mode.normalize("weird"))
    }

    @Test
    fun `the option list is compact standard detailed and hidden`() {
        assertEquals(
            listOf("compact", "standard", "detailed", "hidden"),
            DshChatModel.TranscriptViewMode.ALL,
        )
    }

    @Test
    fun `collapsed step window is one line compact three lines standard and unbounded after`() {
        val mode = DshChatModel.TranscriptViewMode
        assertEquals(1, mode.collapsedStepLimit("compact"))
        assertEquals(3, mode.collapsedStepLimit("standard"))
        assertEquals(Int.MAX_VALUE, mode.collapsedStepLimit("detailed"))
        assertEquals(Int.MAX_VALUE, mode.collapsedStepLimit("hidden"))
        // 已下线的完全展开归到详细：不再限制步数
        assertEquals(Int.MAX_VALUE, mode.collapsedStepLimit("verbose"))
        // 未知值按默认档简洁：只留最新 1 步
        assertEquals(1, mode.collapsedStepLimit("unknown"))
    }

    @Test
    fun `thinking rows are hidden only in detailed mode`() {
        val mode = DshChatModel.TranscriptViewMode
        assertTrue(mode.showsThinkingRows("compact"))
        assertTrue(mode.showsThinkingRows("standard"))
        assertFalse(mode.showsThinkingRows("detailed"))
        assertEquals(false, mode.showsThinkingRows("verbose"))
    }

    @Test
    fun `no mode auto expands tool detail`() {
        val mode = DshChatModel.TranscriptViewMode
        mode.ALL.forEach { view -> assertFalse(mode.autoExpandsToolDetail(view)) }
        // 完全展开原本是唯一自动铺开的一档，已下线
        assertFalse(mode.autoExpandsToolDetail("verbose"))
    }

    @Test
    fun `only the hidden mode drops tool calls entirely`() {
        val mode = DshChatModel.TranscriptViewMode
        assertTrue(mode.hidesToolCalls("hidden"))
        assertFalse(mode.hidesToolCalls("compact"))
        assertFalse(mode.hidesToolCalls("standard"))
        assertFalse(mode.hidesToolCalls("detailed"))
        assertFalse(mode.hidesToolCalls("verbose"))
    }

    @Test
    fun `every mode carries a concrete render hint`() {
        val mode = DshChatModel.TranscriptViewMode
        mode.ALL.forEach { view ->
            assertTrue("mode $view hint missing", mode.hint(view).isNotBlank())
        }
        assertTrue(mode.hint("compact").contains("1 条"))
        assertTrue(mode.hint("compact").contains("点标题"))
        assertTrue(mode.hint("standard").contains("3 条"))
        assertTrue(mode.hint("detailed").contains("隐藏"))
        // 第四档必须点明「过程不出现、也没有折叠摘要」
        assertTrue(mode.hint("hidden").contains("不出现"))
        assertTrue(mode.hint("hidden").contains("折叠摘要"))
    }

    @Test
    fun `compact flow drops context members and live detail while others keep them`() {
        val items = listOf(
            ChatItem(
                Kind.Tool, 1, "t1", turn = 1,
                tool = ToolInfo("c1", "bash", """{"command":"ls -la"}"""),
                toolStatus = ToolStatus.RUNNING,
            ),
            ChatItem(Kind.Context, 2, "ctx1", turn = 1, text = "注入的上下文"),
        )
        val compact = DshChatModel.buildFlowEntries(items, sessionRunning = true, transcriptView = "compact")
            .single() as DshChatModel.FlowEntry.ProcessGroup
        assertEquals(1, compact.members.size)
        assertEquals("", compact.detail)

        val standard = DshChatModel.buildFlowEntries(items, sessionRunning = true, transcriptView = "standard")
            .single() as DshChatModel.FlowEntry.ProcessGroup
        assertEquals(2, standard.members.size)
        assertEquals("ls -la", standard.detail)
    }

    @Test
    fun `hidden mode emits no process group at all`() {
        val items = listOf(
            ChatItem(Kind.User, 1, "u1", text = "跑一下测试", turn = 1),
            ChatItem(Kind.Thinking, 2, "th1", text = "先看目录", turn = 1),
            ChatItem(
                Kind.Tool, 3, "t1", turn = 1,
                tool = ToolInfo("c1", "bash", """{"command":"ls"}"""),
                toolStatus = ToolStatus.SUCCEEDED,
            ),
            ChatItem(Kind.Assistant, 4, "a1", text = "测试通过", turn = 1),
        )
        val hidden = DshChatModel.buildFlowEntries(items, sessionRunning = false, transcriptView = "hidden")
        assertTrue(
            "不展示工具调用时既不铺步骤也不留折叠摘要",
            hidden.none { it is DshChatModel.FlowEntry.ProcessGroup },
        )
        // 回复本身照常保留
        assertEquals(1, hidden.count { it is DshChatModel.FlowEntry.UserRow })
        assertEquals(1, hidden.count { it is DshChatModel.FlowEntry.AssistantRow })

        // 其它档位照旧保留过程组
        assertTrue(
            DshChatModel.buildFlowEntries(items, sessionRunning = false, transcriptView = "compact")
                .any { it is DshChatModel.FlowEntry.ProcessGroup },
        )
    }

    @Test
    fun `collapsed window always tracks the latest steps`() {
        val mode = DshChatModel.TranscriptViewMode
        val steps = (1..6).toList()
        assertEquals(listOf(6), mode.latestWindow(steps, "compact"))
        assertEquals(listOf(4, 5, 6), mode.latestWindow(steps, "standard"))
        assertEquals(steps, mode.latestWindow(steps, "detailed"))
        // 步数不足时原样返回，不会补空
        assertEquals(listOf(1, 2), mode.latestWindow(listOf(1, 2), "standard"))
        assertEquals(listOf(1), mode.latestWindow(listOf(1), "compact"))
    }
}
