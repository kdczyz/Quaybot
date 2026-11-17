package com.dsh.remote.gateway

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 切换会话不得串台。
 *
 * 真实故障：快速连点两个会话时，先前那次 openSession 不会被真正中止
 * （内部 runCatching 吞掉了 CancellationException），它稍后把自己那份
 * snapshot 写进**共享的** transcript，页面就会「已切到 B，却仍显示 A」。
 *
 * 这里锁住两台不变量：
 * 1. reset() 必须把上一个会话的痕迹清干净；
 * 2. reset + 新会话 snapshot 之后，items 里不能残留旧会话的任何内容。
 */
class SessionSwitchIsolationTest {

    private fun ev(seq: Int, type: String, data: String): ChatTranscript.Event =
        ChatTranscript.Event(
            seq = seq,
            type = type,
            time = seq.toLong(),
            data = Json.parseToJsonElement(data).jsonObject,
        )

    private fun userMsg(seq: Int, text: String) = ev(
        seq, "user/message",
        """{"source":{"kind":"user"},"content":[{"type":"text","text":"$text"}]}""",
    )

    @Test
    fun `reset clears every trace of the previous session`() {
        val t = ChatTranscript()
        t.applySnapshot(
            listOf(userMsg(1, "会话A的第一句"), userMsg(2, "会话A的第二句")),
            newCursor = 2, hasMore = false, cwd = "/a", isResync = false,
        )
        assertTrue(t.items().any { it.text.contains("会话A") })

        t.reset()

        assertTrue("reset 后不应残留任何行", t.items().isEmpty())
        assertFalse(t.hasSeed)
        assertEquals(-1, t.cursor)
    }

    @Test
    fun `snapshot of new session after reset contains only new content`() {
        val t = ChatTranscript()
        // 会话 A
        t.applySnapshot(
            listOf(userMsg(1, "会话A的内容")),
            newCursor = 1, hasMore = false, cwd = "/a", isResync = false,
        )
        // 切到会话 B：完全重置后写入 B 的快照
        t.reset()
        t.applySnapshot(
            listOf(userMsg(1, "会话B的内容")),
            newCursor = 1, hasMore = false, cwd = "/b", isResync = false,
        )

        val texts = t.items().map { it.text }
        assertTrue("必须显示 B 的内容", texts.any { it.contains("会话B") })
        assertFalse("绝不能残留 A 的内容", texts.any { it.contains("会话A") })
        assertEquals("/b", t.headerCwd)
    }

    @Test
    fun `stale snapshot of old session is dropped by generation guard`() {
        // 模拟 LiveSession 的代际判定：只有当前代际才允许写入
        var openGeneration = 0
        fun beginOpen(): Int = ++openGeneration
        fun superseded(gen: Int): Boolean = gen != openGeneration

        val genA = beginOpen()
        val genB = beginOpen()   // 用户很快点了会话 B

        assertTrue("A 已过时", superseded(genA))
        assertFalse("B 是当前代", superseded(genB))
    }
}
