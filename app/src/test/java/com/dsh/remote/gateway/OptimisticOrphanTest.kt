package com.dsh.remote.gateway

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * “排队消息只占位、永远等不到回复”的回归测试。
 *
 * 根因（会话 session-80a114d9 实况日志）：mode=queue 的 prompt 先落 next-turn，
 * 8.5 秒后被服务端以 `agent/inbox/spliced {outcome:"canceled"}` 丢弃（从未 claim），
 * 于是既没有 user/message 回灌，也不在 inbox 里 —— 而渲染层只有在“仍出现在 inbox”时
 * 才隐藏乐观气泡，条件失效后假气泡就复活并永久挂在聊天流末尾。
 *
 * 修复：乐观项带 seenInQueue / orphaned 状态；inbox 投影对账 + 发送看门狗把孤儿判定为
 * “服务端没有这条”，撤下气泡并把原文回填输入框（服务端无该消息，重发不会重复）。
 */
class OptimisticOrphanTest {

    private val empty = emptySet<String>()

    @Test
    fun `sending bubble is visible until server acknowledges it`() {
        assertFalse(
            LiveSession.shouldHideOptimistic(
                failed = null, orphaned = false, requestId = "req-1",
                confirmedRpcIds = empty, queuedRpcIds = empty, pendingIds = empty,
            ),
        )
    }

    @Test
    fun `bubble hidden while the prompt sits in inbox or in the local queue dock`() {
        assertTrue(
            LiveSession.shouldHideOptimistic(
                failed = null, orphaned = false, requestId = "req-1",
                confirmedRpcIds = empty, queuedRpcIds = setOf("req-1"), pendingIds = empty,
            ),
        )
        assertTrue(
            LiveSession.shouldHideOptimistic(
                failed = null, orphaned = false, requestId = "req-1",
                confirmedRpcIds = empty, queuedRpcIds = empty, pendingIds = setOf("req-1"),
            ),
        )
        // 只按 requestId 精确配对：别的排队项不能把这条气泡一起藏掉
        assertFalse(
            LiveSession.shouldHideOptimistic(
                failed = null, orphaned = false, requestId = "req-1",
                confirmedRpcIds = empty, queuedRpcIds = setOf("req-2"), pendingIds = setOf("req-3"),
            ),
        )
    }

    @Test
    fun `orphan bubble is dropped even without failure state`() {
        // 被服务端丢弃但 RPC 本身成功：旧实现在这里把气泡画回来，成为永久幽灵
        assertTrue(
            LiveSession.shouldHideOptimistic(
                failed = null, orphaned = true, requestId = "req-1",
                confirmedRpcIds = empty, queuedRpcIds = empty, pendingIds = empty,
            ),
        )
    }

    @Test
    fun `failed bubble stays visible for retry`() {
        assertFalse(
            LiveSession.shouldHideOptimistic(
                failed = "timeout", orphaned = false, requestId = "req-1",
                confirmedRpcIds = setOf("req-1"), queuedRpcIds = setOf("req-1"), pendingIds = empty,
            ),
        )
    }
}
