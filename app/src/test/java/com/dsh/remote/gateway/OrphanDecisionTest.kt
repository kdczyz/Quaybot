package com.dsh.remote.gateway

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「排队消息未被执行」误报的回归测试。
 *
 * 现场（截图 · 2026-11-30 16:29:23）：消息被判进 next-turn（inbox），3 毫秒后被 claim 进回合，
 * user/message 在 90 毫秒后落日志。手机端在 inbox 里“见过又消失”，于是走孤儿复核，
 * 但那一刻真实行还没认出来 → 判定「排队消息未被执行」，原文塞回输入框并弹提示，
 * 而回合其实已经在跑（正在分析请求 · 3 步）。
 *
 * 修复：孤儿判定四个条件必须同时成立 —— 没有落地证据、会话已停、投影里没有、投影刷新成功。
 * 尤其是 `running=true` 时必须一律判“仍在排队”，绝不误杀。
 */
class OrphanDecisionTest {

    @Test
    fun `running session never declares an orphan`() {
        assertFalse(
            LiveSession.shouldDeclareOrphan(
                delivered = false, running = true, inInbox = false, projectionsFresh = true,
            ),
        )
    }

    @Test
    fun `delivered message is never an orphan`() {
        assertFalse(
            LiveSession.shouldDeclareOrphan(
                delivered = true, running = false, inInbox = false, projectionsFresh = true,
            ),
        )
    }

    @Test
    fun `still queued in inbox is not an orphan`() {
        assertFalse(
            LiveSession.shouldDeclareOrphan(
                delivered = false, running = false, inInbox = true, projectionsFresh = true,
            ),
        )
    }

    @Test
    fun `unrefreshed projections cannot prove absence`() {
        assertFalse(
            LiveSession.shouldDeclareOrphan(
                delivered = false, running = false, inInbox = false, projectionsFresh = false,
            ),
        )
    }

    @Test
    fun `only a stopped session with proof-free absence is a real orphan`() {
        assertTrue(
            LiveSession.shouldDeclareOrphan(
                delivered = false, running = false, inInbox = false, projectionsFresh = true,
            ),
        )
    }
}
