package com.dsh.remote.gateway

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ChatTranscript 状态机单测：验证与 dsh-Go transcript.dart 行为一致。
 * 覆盖：思考行、工具完成/运行中、上下文注入、turn 结束、流式草稿聚合。
 */
class ChatTranscriptTest {

    private fun ev(seq: Int, type: String, data: String): ChatTranscript.Event =
        ChatTranscript.Event(
            seq = seq,
            type = type,
            time = seq.toLong(),
            data = Json.parseToJsonElement(data).jsonObject,
        )

    @Test
    fun `synthetic context injection becomes Context item`() {
        val t = ChatTranscript()
        // 真实 DSH 数据：source.kind = time-context
        t.applySnapshot(
            listOf(
                ev(1, "user/message", """{"source":{"kind":"time-context"},"content":[{"type":"text","text":"Current time: 2026-11-16 01:45 (Asia/Shanghai)"}]}"""),
                ev(2, "user/message", """{"source":{"kind":"skill-catalog"},"content":[{"type":"text","text":"Available skills:\n- dsh-doc\n- office"}]}"""),
                ev(3, "user/message", """{"source":{"kind":"user"},"content":[{"type":"text","text":"查一下这台机器"}]}"""),
            ),
            newCursor = 3, hasMore = false, cwd = "/home/ubuntu", isResync = false,
        )
        val items = t.items()
        val ctx = items.filter { it.kind == ChatTranscript.Kind.Context }
        assertEquals(2, ctx.size)
        assertEquals("time-context", ctx[0].contextKind)
        assertTrue(ctx[0].contextDetail.contains("Current time"))
        assertEquals("skill-catalog", ctx[1].contextKind)
        // 真人消息仍然只有一条
        assertEquals(1, items.count { it.kind == ChatTranscript.Kind.User })
    }

    @Test
    fun `assistant reasoning becomes Thinking item`() {
        val t = ChatTranscript()
        t.applySnapshot(
            listOf(
                ev(1, "assistant/message", """{"turn":1,"step":1,"message":{"content":[
                    {"type":"reasoning","text":"用户在问配置，需要先跑命令"},
                    {"type":"text","text":"我来看看"}]}}"""),
            ),
            newCursor = 1, hasMore = false, cwd = "/home/ubuntu", isResync = false,
        )
        val items = t.items()
        val thinking = items.first { it.kind == ChatTranscript.Kind.Thinking }
        assertEquals("用户在问配置，需要先跑命令", thinking.text)
        assertEquals("我来看看", items.first { it.kind == ChatTranscript.Kind.Assistant }.text)
    }

    @Test
    fun `tool call then result becomes succeeded tool item`() {
        val t = ChatTranscript()
        t.applySnapshot(
            listOf(
                ev(1, "tool/call", """{"turn":1,"step":1,"callId":"call_a","name":"bash","arguments":"{\"command\":\"ls\",\"description\":\"List files\"}"}"""),
                ev(2, "tool/result", """{"turn":1,"step":1,"message":{"role":"tool","toolCallId":"call_a","content":[{"type":"text","text":"a.txt\nb.txt"}]}}"""),
            ),
            newCursor = 2, hasMore = false, cwd = "/home/ubuntu", isResync = false,
        )
        val tool = t.items().first { it.kind == ChatTranscript.Kind.Tool }
        assertEquals("bash", tool.tool?.name)
        assertEquals(ChatTranscript.ToolStatus.SUCCEEDED, tool.toolStatus)
        assertTrue(tool.toolResult.contains("a.txt"))
    }

    @Test
    fun `tool without result stays running then cancelled at turn end`() {
        val t = ChatTranscript()
        t.applySnapshot(
            listOf(
                ev(1, "tool/call", """{"turn":1,"step":1,"callId":"call_b","name":"bash","arguments":"{}"}"""),
            ),
            newCursor = 1, hasMore = false, cwd = "/home/ubuntu", isResync = false,
        )
        assertEquals(ChatTranscript.ToolStatus.RUNNING, t.items().first { it.kind == ChatTranscript.Kind.Tool }.toolStatus)

        t.applyEvent(ev(2, "turn/end", """{"turn":1,"reason":{"kind":"aborted"}}"""))
        val after = t.items()
        assertEquals(ChatTranscript.ToolStatus.CANCELLED, after.first { it.kind == ChatTranscript.Kind.Tool }.toolStatus)
        // aborted → Notice
        assertTrue(after.any { it.kind == ChatTranscript.Kind.Notice })
    }

    @Test
    fun `streaming draft aggregates deltas and settle replaces it`() {
        val t = ChatTranscript()
        t.applySnapshot(emptyList(), newCursor = 0, hasMore = false, cwd = "/home/ubuntu", isResync = false)
        t.applyStreamStarted("att1", 1, 1)
        t.applyChunk("att1", 0, ChatTranscript.StreamChunk(type = "text-delta", blockIndex = 0, text = "你"))
        t.applyChunk("att1", 1, ChatTranscript.StreamChunk(type = "text-delta", blockIndex = 0, text = "好"))
        val streaming = t.items().first { it.kind == ChatTranscript.Kind.Assistant }
        assertEquals("你好", streaming.text)
        assertTrue(streaming.streaming)

        // settle：assistant/message 到达 → 草稿清除
        t.applyEvent(ev(10, "assistant/message", """{"turn":1,"step":1,"message":{"content":[{"type":"text","text":"你好！"}]}}"""))
        val settled = t.items()
        assertTrue(settled.none { it.streaming })
        assertTrue(settled.any { it.kind == ChatTranscript.Kind.Assistant && it.text == "你好！" })
    }
}
