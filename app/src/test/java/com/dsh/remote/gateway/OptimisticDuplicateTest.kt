package com.dsh.remote.gateway

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 网关卡顿重连时“一条消息显示成两条”的回归测试。
 *
 * 根因：发送瞬间插入乐观 User 气泡；网关卡顿导致 follow 断开重连后，
 * 真实 user/message 通过 snapshot 首帧重放（而非增量 event），旧的
 * confirmOptimistic 只在增量分支调用，乐观气泡残留 → 与真实行叠加成双份。
 *
 * 修复：乐观项带 requestId，服务端以 source.rpcId 原样回灌；渲染层与快照
 * 清理两条路径都按 requestId 精确配对，保证只显示一条。
 */
class OptimisticDuplicateTest {

    @Test
    fun `optimistic bubble suppressed when real row with same requestId exists`() {
        val confirmed = setOf("req-1001")
        assertTrue(LiveSession.shouldSuppressOptimistic(null, "req-1001", confirmed))
        // 不同 requestId 的乐观项保留（用户连续发了两条）
        assertFalse(LiveSession.shouldSuppressOptimistic(null, "req-1002", confirmed))
        // 无 rpcId 的真实行（老网关）不误伤乐观项
        assertFalse(LiveSession.shouldSuppressOptimistic(null, "", confirmed))
    }

    @Test
    fun `failed optimistic bubble is never suppressed so user can retry`() {
        val confirmed = setOf("req-1001")
        assertFalse(LiveSession.shouldSuppressOptimistic("timeout", "req-1001", confirmed))
    }
}
