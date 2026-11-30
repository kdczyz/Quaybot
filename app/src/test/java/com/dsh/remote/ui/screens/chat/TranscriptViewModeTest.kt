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
 * 「工作步骤展示」四档的可见规则：简单 1 行摘要 / 标准 3 条步骤 / 详细全步骤但无思考无详情 /
 * 完全展开全部步骤 + 工具详情 + 思考全文。
 */
class TranscriptViewModeTest {

    @Test
    fun `normalize falls back to detailed for unknown values`() {
        assertEquals("compact", DshChatModel.TranscriptViewMode.normalize("compact"))
        assertEquals("standard", DshChatModel.TranscriptViewMode.normalize("standard"))
        assertEquals("verbose", DshChatModel.TranscriptViewMode.normalize("verbose"))
        assertEquals("detailed", DshChatModel.TranscriptViewMode.normalize("detailed"))
        assertEquals("detailed", DshChatModel.TranscriptViewMode.normalize(""))
        assertEquals("detailed", DshChatModel.TranscriptViewMode.normalize(null))
        assertEquals("detailed", DshChatModel.TranscriptViewMode.normalize("weird"))
    }

    @Test
    fun `collapsed step window is one line compact three lines standard and unbounded after`() {
        val mode = DshChatModel.TranscriptViewMode
        // 简洁：折叠态只留最新 1 条步骤，其余要展开才出现
        assertEquals(1, mode.collapsedStepLimit("compact"))
        // 标准：折叠态最多三条步骤行
        assertEquals(3, mode.collapsedStepLimit("standard"))
        // 详细 / 完全展开：步骤行全部常显
        assertEquals(Int.MAX_VALUE, mode.collapsedStepLimit("detailed"))
        assertEquals(Int.MAX_VALUE, mode.collapsedStepLimit("verbose"))
        assertEquals(Int.MAX_VALUE, mode.collapsedStepLimit("unknown"))
    }

    @Test
    fun `only verbose groups are always open while detailed history can fold`() {
        val mode = DshChatModel.TranscriptViewMode
        assertFalse(mode.alwaysOpen("compact"))
        assertFalse(mode.alwaysOpen("standard"))
        assertFalse(mode.alwaysOpen("detailed"))
        assertTrue(mode.alwaysOpen("verbose"))
    }

    @Test
    fun `thinking rows are hidden only in detailed mode`() {
        val mode = DshChatModel.TranscriptViewMode
        assertTrue(mode.showsThinkingRows("compact"))
        assertTrue(mode.showsThinkingRows("standard"))
        assertFalse(mode.showsThinkingRows("detailed"))
        assertTrue(mode.showsThinkingRows("verbose"))
    }

    @Test
    fun `tool detail auto expands only in verbose mode`() {
        val mode = DshChatModel.TranscriptViewMode
        assertFalse(mode.autoExpandsToolDetail("compact"))
        assertFalse(mode.autoExpandsToolDetail("standard"))
        assertFalse(mode.autoExpandsToolDetail("detailed"))
        assertTrue(mode.autoExpandsToolDetail("verbose"))
    }

    @Test
    fun `every mode carries a concrete render hint`() {
        val mode = DshChatModel.TranscriptViewMode
        mode.ALL.forEach { view ->
            assertTrue("mode $view hint missing", mode.hint(view).isNotBlank())
        }
        // 简洁档的说明必须点明「只留最新一条、可展开」
        assertTrue(mode.hint("compact").contains("1 条"))
        assertTrue(mode.hint("compact").contains("点标题"))
        // 标准档必须点明三条
        assertTrue(mode.hint("standard").contains("3 条"))
        // 详细档必须点明思考与详情隐藏
        assertTrue(mode.hint("detailed").contains("隐藏"))
        // 完全展开必须点明详情与思考全部展开
        assertTrue(mode.hint("verbose").contains("展开"))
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

        val verbose = DshChatModel.buildFlowEntries(items, sessionRunning = true, transcriptView = "verbose")
            .single() as DshChatModel.FlowEntry.ProcessGroup
        assertEquals(2, verbose.members.size)
        assertEquals("ls -la", verbose.detail)
    }

    @Test
    fun `collapsed window always tracks the latest steps`() {
        val mode = DshChatModel.TranscriptViewMode
        val steps = (1..6).toList()
        // 简洁 1 条 / 标准 3 条，取的都是尾部最新那几步
        assertEquals(listOf(6), mode.latestWindow(steps, "compact"))
        assertEquals(listOf(4, 5, 6), mode.latestWindow(steps, "standard"))
        assertEquals(steps, mode.latestWindow(steps, "detailed"))
        assertEquals(steps, mode.latestWindow(steps, "verbose"))
        // 步数不足时原样返回，不会补空
        assertEquals(listOf(1, 2), mode.latestWindow(listOf(1, 2), "standard"))
        assertEquals(listOf(1), mode.latestWindow(listOf(1), "compact"))
    }
}
