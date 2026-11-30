package com.dsh.remote.gateway

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「发送失败」提示与「真实回灌」打架，以及排队占位永久挂在 Dock 上的回归测试。
 *
 * 现场（手机截图 · 会话 512a3a1a，2026-11-30 16:00:07）：带 2 张图的消息其实已经被 Host
 * 收下并起跑 turn 8（session 日志里有 user/message + turn/start），同一条 attempt 的 RPC
 * 却在挂起期间被「会话已切换」拦下 → 又补一条
 * 「⚠ 发送失败：会话已切换，消息未发送（可重新输入）」，聊天流底部于是出现
 * 「气泡 + 红色失败条」两条自相矛盾的行，用户据此重发，服务端真的收到两条。
 *
 * 修复两条规则：
 * 1. 失败提示按 requestId 精确配对，同 requestId 已回灌成真实行就不再宣告失败；
 * 2. 排队占位只有在「真实行已落地」或「会话已停 + 投影刷新成功 + inbox 里没有」时才撤。
 */
class SendFailureNoticeTest {

    @Test
    fun `failed notice carrying a delivered requestId is withdrawn`() {
        // 这条 attempt 就是已经落地的那条（Host 收下 → follow 回灌 source.rpcId 一致）
        assertTrue(LiveSession.shouldClearFailedNotice("req-7", "req-7"))
    }

    @Test
    fun `other requests keep their failure notice`() {
        // 用户把同一句话发两次、第二次真的没发出去：requestId 不同，红条必须留着让用户重发
        assertFalse(LiveSession.shouldClearFailedNotice("req-8", "req-7"))
        // 失败提示没有 requestId（老网关/合成消息）时不误删
        assertFalse(LiveSession.shouldClearFailedNotice("", "req-7"))
        assertFalse(LiveSession.shouldClearFailedNotice("req-7", ""))
    }

    @Test
    fun `queue entry is dropped as soon as the real row lands`() {
        assertTrue(
            LiveSession.shouldSweepQueueEntry(
                confirmed = true, running = true, projectionsFresh = false, inInbox = true,
            ),
        )
    }

    @Test
    fun `queue entry survives while the turn still runs`() {
        // 正在跑：它在 next-turn / next-step 里正常排队，撤掉就等于吞掉用户的消息
        assertFalse(
            LiveSession.shouldSweepQueueEntry(
                confirmed = false, running = true, projectionsFresh = true, inInbox = false,
            ),
        )
    }

    @Test
    fun `queue entry survives when the inbox still lists it`() {
        assertFalse(
            LiveSession.shouldSweepQueueEntry(
                confirmed = false, running = false, projectionsFresh = true, inInbox = true,
            ),
        )
        // 投影没刷成功 → 证明不了服务端没有它，宁可留着
        assertFalse(
            LiveSession.shouldSweepQueueEntry(
                confirmed = false, running = false, projectionsFresh = false, inInbox = false,
            ),
        )
    }

    @Test
    fun `dead queue entry is dropped when nobody will ever run it`() {
        assertTrue(
            LiveSession.shouldSweepQueueEntry(
                confirmed = false, running = false, projectionsFresh = true, inInbox = false,
            ),
        )
    }
}
