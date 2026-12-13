package com.dsh.remote.ui.screens.chat

import com.dsh.remote.gateway.ChatTranscript
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 回复底部动作栏的纯逻辑：
 * - [formatActionTokens] 紧凑数字格式；
 * - [AssistantTurnUsage.badgeText] 本轮优先、无逐轮数据时回退会话累计；
 * - [computeTurnUsage] 从 assistant/message 的 usage 字段逐轮汇总 token。
 */
class AssistantActionRowTest {

    private fun ev(seq: Int, type: String, body: String) = ChatTranscript.Event(
        seq = seq,
        type = type,
        time = seq * 100L,
        data = Json.parseToJsonElement(body).jsonObject,
    )

    @Test
    fun `formatActionTokens compact form`() {
        assertEquals("0", formatActionTokens(0L))
        assertEquals("999", formatActionTokens(999L))
        assertEquals("1K", formatActionTokens(1_000L))
        assertEquals("1.2K", formatActionTokens(1_234L))
        assertEquals("2M", formatActionTokens(2_000_000L))
    }

    @Test
    fun `badge prefers turn tokens and falls back to session total`() {
        val turn = AssistantTurnUsage(turnTokens = 340L, sessionTokens = 99_999L)
        assertTrue(turn.hasTurnData)
        assertEquals("340", turn.badgeText)

        val sessionOnly = AssistantTurnUsage(sessionTokens = 12_345L)
        assertFalse(sessionOnly.hasTurnData)
        assertEquals("12.3K", sessionOnly.badgeText)
    }

    @Test
    fun `computeTurnUsage sums per-turn usage from message usage object`() {
        val events = listOf(
            ev(1, "assistant/message", """{"turn":1,"step":0,"usage":{"inputTokens":120,"outputTokens":45,"thinkingTokens":10,"cacheReadTokens":20},"message":{"content":[{"type":"text","text":"hi"}]}}"""),
            ev(2, "assistant/message", """{"turn":1,"step":1,"usage":{"inputTokens":30,"outputTokens":15},"message":{"content":[{"type":"text","text":"more"}]}}"""),
            ev(3, "assistant/message", """{"turn":2,"step":0,"usage":{"inputTokens":200,"outputTokens":80},"message":{"content":[{"type":"text","text":"next"}]}}"""),
            ev(4, "assistant/message", """{"turn":3,"step":0,"message":{"content":[{"type":"text","text":"no usage"}]}}"""),
        )
        val usage = computeTurnUsage(events)
        assertEquals(2, usage.size)
        val t1 = usage[1]!!
        assertEquals(150L, t1.inputTokens)
        assertEquals(60L, t1.outputTokens)
        assertEquals(10L, t1.thinkTokens)
        assertEquals(20L, t1.cacheReadTokens)
        assertEquals(240L, t1.turnTokens)
        assertEquals(280L, usage[2]!!.turnTokens)
        assertFalse(3 in usage)
    }

    @Test
    fun `computeTurnUsage reads nested message usage and aliases`() {
        val events = listOf(
            ev(1, "assistant/message", """{"turn":5,"message":{"usage":{"input":50,"completionTokens":25,"reasoningTokens":5},"content":[{"type":"text","text":"x"}]}}"""),
        )
        val usage = computeTurnUsage(events)
        val t5 = usage[5]!!
        assertEquals(50L, t5.inputTokens)
        assertEquals(25L, t5.outputTokens)
        assertEquals(5L, t5.thinkTokens)
        assertEquals(80L, t5.turnTokens)
    }

    @Test
    fun `computeTurnUsage ignores non assistant events and blank numbers`() {
        val events = listOf(
            ev(1, "user/message", """{"turn":1,"usage":{"inputTokens":999},"content":[{"type":"text","text":"x"}]}"""),
            ev(2, "assistant/message", """{"turn":1,"usage":{"inputTokens":"bad","outputTokens":0},"message":{"content":[]}}"""),
        )
        assertTrue(computeTurnUsage(events).isEmpty())
    }
}
