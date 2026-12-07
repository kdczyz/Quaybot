package com.dsh.remote.gateway

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 本地先行（optimistic UI）语义锁定：
 * - 同 key 后写覆盖先写，旧代次回滚不影响新意图；
 * - Host 快照与意图分治，推送不会把已点的状态冲回去；
 * - 标题 overlay 在 Host 采纳后自动释放。
 */
class LocalFirstOverlayTest {

    @Test
    fun overlayLastWriteWins() {
        val overlay = LocalFirstOverlay<String, Boolean>()
        val first = overlay.put("s1", true)
        overlay.put("s1", false)
        assertEquals(mapOf("s1" to false), overlay.snapshot())

        // 旧请求失败回滚：不能抹掉后一次点击
        overlay.clear("s1", first)
        assertEquals(mapOf("s1" to false), overlay.snapshot())

        // 新请求回滚：正常清除
        overlay.clear("s1", 2L)
        assertTrue(overlay.isEmpty())
    }

    @Test
    fun overlayClearIsKeyedPerSession() {
        val overlay = LocalFirstOverlay<String, Boolean>()
        val a = overlay.put("a", true)
        overlay.put("b", true)
        overlay.clear("a", a)
        assertEquals(mapOf("b" to true), overlay.snapshot())
    }

    @Test
    fun mergeKeepsHostOrderAndAppliesIntent() {
        val host = LiveSession.WorkspaceState(
            workspaces = emptyList(),
            archivedIds = setOf("old"),
            pinnedIds = listOf("p1", "p2"),
        )
        val merged = mergeWorkspaceOverlay(
            host = host,
            pinned = mapOf("s1" to true, "p2" to false),
            archived = mapOf("old" to false, "s2" to true),
        )
        assertEquals(listOf("s1", "p1"), merged.pinnedIds)
        assertEquals(setOf("s2"), merged.archivedIds)
        // 未涉及字段原样保留
        assertEquals(host.workspaces, merged.workspaces)
    }

    @Test
    fun mergeWithNoIntentReturnsHostUntouched() {
        val host = LiveSession.WorkspaceState(pinnedIds = listOf("p1"), archivedIds = setOf("a1"))
        val merged = mergeWorkspaceOverlay(host, emptyMap(), emptyMap())
        assertEquals(host, merged)
    }

    @Test
    fun pinIntentIsIdempotent() {
        val host = LiveSession.WorkspaceState(pinnedIds = listOf("p1"))
        val merged = mergeWorkspaceOverlay(host, mapOf("p1" to true), emptyMap())
        assertEquals(listOf("p1"), merged.pinnedIds)
    }

    @Test
    fun titleOverlayMasksHostTitleOnlyWhenPending() {
        val host = listOf(
            summary("s1", "旧标题"),
            summary("s2", "未改"),
        )
        val merged = applyTitleOverlay(host, mapOf("s1" to "新标题"))
        assertEquals("新标题", merged[0].title)
        assertEquals("未改", merged[1].title)
        // 原列表不可变，不产生副作用
        assertEquals("旧标题", host[0].title)
    }

    @Test
    fun publishSessionsReleasesIntentOnceHostAdopts() {
        val overlay = LocalFirstOverlay<String, String>()
        val seq = overlay.put("s1", "新标题")
        // Host 还没采纳：意图保留
        assertFalse(overlay.isEmpty())
        // Host 采纳后按同一代次释放
        overlay.clear("s1", seq)
        assertTrue(overlay.isEmpty())
    }

    @Test
    fun botDeleteSuppressionHidesBotFromStaleSnapshot() {
        val bots = listOf(bot("b1", running = true), bot("b2", running = false))
        val shown = filterBotSuppression(bots, deletedIds = setOf("b1"), stoppedIds = emptySet())
        assertEquals(listOf("b2"), shown.map { it.id })
    }

    @Test
    fun botStopSuppressionRendersStoppedUntilHostConfirms() {
        val bots = listOf(bot("b1", running = true, queued = 3), bot("b2", running = false))
        val shown = filterBotSuppression(bots, deletedIds = emptySet(), stoppedIds = setOf("b1"))
        assertEquals(false, shown[0].running)
        assertEquals(0, shown[0].queued)
        // 未涉及停止的 BOT 原样保留
        assertEquals(false, shown[1].running)
    }

    @Test
    fun botSuppressionIsNoOpWithoutIntents() {
        val bots = listOf(bot("b1", running = true))
        assertEquals(bots, filterBotSuppression(bots, emptySet(), emptySet()))
    }

    private fun bot(id: String, running: Boolean, queued: Int = 0): BotModeModels.BotInfo =
        BotModeModels.BotInfo(id = id, name = id, running = running, queued = queued)

    private fun summary(id: String, title: String): LiveSession.SessionSummary =
        LiveSession.SessionSummary(
            sessionId = id,
            title = title,
            cwd = "/tmp",
            createdAt = 0L,
            turns = 0,
        )
}
