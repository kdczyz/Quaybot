package com.dsh.remote.ui.screens.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentTrajectoryIconsTest {

    @Test
    fun allSvgTrajectoryGlyphsBuildValid24dpVectors() {
        AgentTraceGlyph.entries.forEach { glyph ->
            val vec = glyph.imageVector
            assertEquals(24f, vec.viewportWidth, 0.01f)
            assertEquals(24f, vec.viewportHeight, 0.01f)
            assertTrue("${glyph.id} should have stroke paths", glyph.strokePaths.isNotEmpty())
            assertTrue("${glyph.id} should produce vector nodes", vec.root.size > 0)
        }
    }

    @Test
    fun semanticGlyphMappingCoversToolsErrorsThinkingAndReplies() {
        assertEquals(AgentTraceGlyph.COMMAND_EXECUTION, glyphForActivity(DshChatModel.ActivityKind.COMMANDS))
        assertEquals(AgentTraceGlyph.SEARCH_RETRIEVAL, glyphForActivity(DshChatModel.ActivityKind.SEARCH))
        assertEquals(AgentTraceGlyph.HUMAN_APPROVAL, glyphForActivity(DshChatModel.ActivityKind.QUESTIONS))
        assertEquals(AgentTraceGlyph.ERROR_EXCEPTION, glyphForActivity(DshChatModel.ActivityKind.COMMANDS, isError = true))

        val bashRec = TrajectoryModel.Record(
            id = "t1", index = 1, seq = 1, turn = 1, step = 1,
            kind = TrajectoryModel.RecordKind.TOOL, title = "bash", summary = "ls",
            status = "completed", startedAtMs = 1L, durationMs = 50L,
            inputTokens = null, cacheReadTokens = null, cacheWriteTokens = null,
            outputTokens = null, thinkTokens = null, inputDetail = "", thinkingDetail = "", outputDetail = "",
            toolName = "bash",
        )
        assertEquals(AgentTraceGlyph.COMMAND_EXECUTION, glyphForTrajectoryRecord(bashRec))
        assertEquals(AgentTraceGlyph.ERROR_EXCEPTION, glyphForTrajectoryRecord(bashRec.copy(status = "error")))

        val thinkModelRec = bashRec.copy(kind = TrajectoryModel.RecordKind.MODEL, summary = "发起工具调用：bash", outputDetail = "")
        assertEquals(AgentTraceGlyph.THINKING_REASONING, glyphForTrajectoryRecord(thinkModelRec))

        val replyModelRec = bashRec.copy(kind = TrajectoryModel.RecordKind.MODEL, summary = "已完成排查", outputDetail = "问题已定位")
        assertEquals(AgentTraceGlyph.FINAL_RESPONSE, glyphForTrajectoryRecord(replyModelRec))

        // 验证 蓝(运行态) / 绿(完成态) / 红(出现报错) 三色配色映射
        assertEquals(TraceRunningBlue, traceStateColor(isError = false, isRunning = true))
        assertEquals(TraceSuccessGreen, traceStateColor(isError = false, isRunning = false))
        assertEquals(TraceErrorRed, traceStateColor(isError = true, isRunning = false))
        assertEquals(TraceErrorRed, traceStateColor(isError = true, isRunning = true))
    }
}
