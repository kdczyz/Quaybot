package com.dsh.remote.ui.screens.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 会话最底部发送后「最新消息不自动滚到底」的根因回归。
 *
 * 根因：倒置 LazyColumn（索引 0 = 最新）靠「新消息从底边向上长、视口不动」实现跟随，
 * 但 Compose 的 scroll anchoring 会在头部插入新条目时锁住旧锚点的视觉位置，
 * 把刚发出的消息留在视口下方。旧代码只在 itemsFlow 收集器里把 autoFollow 置回 true，
 * 从未发出命令式滚动 —— 表现为「发出去了却不往下滚」。
 *
 * 修复：最新条目身份变化（新消息 / 新乐观气泡，非流式吐字）且仍在跟随底部、没在拖侧栏时，
 * 命令式 scrollToItem(0) 贴底一次。本测试锁住决策函数与源码接线。
 */
class AutoScrollToLatestTest {

    // ---- 纯决策：何时必须命令式贴底 ----

    @Test
    fun `snaps when a new latest row arrives while following`() {
        assertTrue(shouldSnapToLatest(autoFollow = true, sidebarMoving = false, latestKeyChanged = true))
    }

    @Test
    fun `no snap while reading history`() {
        // 上翻读历史时新消息不得抢走阅读位置
        assertFalse(shouldSnapToLatest(autoFollow = false, sidebarMoving = false, latestKeyChanged = true))
    }

    @Test
    fun `no snap while dragging sidebar`() {
        assertFalse(shouldSnapToLatest(autoFollow = true, sidebarMoving = true, latestKeyChanged = true))
    }

    @Test
    fun `own send snaps even when autoFollow was wrongly turned off`() {
        // 键盘收起可能把 autoFollow 误判成「离开底部」：用户自己发的消息必须无条件贴底
        assertTrue(
            shouldSnapToLatest(
                autoFollow = false,
                sidebarMoving = false,
                latestKeyChanged = true,
                ownSend = true,
            ),
        )
        // 但拖侧栏期间连自己的消息也不抢滚动锁
        assertFalse(
            shouldSnapToLatest(
                autoFollow = false,
                sidebarMoving = true,
                latestKeyChanged = true,
                ownSend = true,
            ),
        )
    }

    @Test
    fun `no snap on streaming growth because latest key is unchanged`() {
        // 流式吐字只让同一条消息长高，key 不变 → 不 scroll（倒置布局天然跟随，避免每帧 relayout 抢滚动锁）
        assertFalse(shouldSnapToLatest(autoFollow = true, sidebarMoving = false, latestKeyChanged = false))
    }

    // ---- 首帧守卫 ----

    @Test
    fun `first key is not a change`() {
        // 进会话首帧 latestRowKey 从 null 变来，不算「新消息」，避免空滚
        assertFalse(latestRowKeyChanged(previous = null, current = "latest-1"))
        assertFalse(latestRowKeyChanged(previous = "latest-1", current = null))
        assertFalse(latestRowKeyChanged(previous = "latest-1", current = "latest-1"))
        assertTrue(latestRowKeyChanged(previous = "latest-1", current = "latest-2"))
    }

    // ---- 源码接线：贴底 effect 必须真实存在且受同一决策约束 ----

    private val source: String by lazy {
        val rel = "src/main/java/com/dsh/remote/ui/screens/chat/RemoteMessageList.kt"
        val cwd = File(System.getProperty("user.dir") ?: ".")
        val candidates = buildList {
            add(File(cwd, rel))
            var p: File? = cwd
            repeat(4) {
                p = p?.parentFile
                if (p != null) add(File(p, "app/$rel")) else return@repeat
            }
        }
        (candidates.firstOrNull { it.exists() }
            ?: error("RemoteMessageList.kt not found; cwd=$cwd, tried=$candidates")).readText()
    }

    @Test
    fun `auto scroll effect is wired through the decision and scrollToLatest`() {
        assertTrue("must compute the first visible row key", "val snapFirstKey = displayEntries.firstOrNull()?.key" in source)
        assertTrue("must track own-send epoch", "ownSendEpoch++" in source)
        assertTrue("must branch on shouldSnapToLatest at the call site", "if (shouldSnapToLatest(" in source)
        assertTrue("must call latestRowKeyChanged guard", "latestRowKeyChanged(" in source)
        // 命中决策时命令式贴底到索引 0（animate=false，与进会话瞬时贴底同口径）
        assertTrue("must snap with scrollToLatest(animate = false)", "scrollToLatest(listState, animate = false)" in source)
    }
}
