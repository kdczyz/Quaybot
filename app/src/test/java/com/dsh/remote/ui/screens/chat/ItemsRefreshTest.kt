package com.dsh.remote.ui.screens.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * "发送后会话不刷新" 根因回归。
 *
 * 根因链（见 findings.md）：
 *   发送 → 乐观气泡 → autoFollow=true + 贴底 scrollToItem(0)
 *   → 滚动中间帧被 snapshotFlow 误判为「离开底部」→ autoFollow 卡在 false
 *   → itemsFlow 收集器用 (followNow || sentOptimistic) 门控 items 更新
 *   → 所有非乐观的新数据（流式吐字 / AI 回复 / 工具事件）都不再写入 items
 *   → 会话永久冻结，用户主观看到「发送不过去、会话不刷新」。
 *
 * 修复：数据更新只受 sidebarMoving 门控（拖侧栏时冻结以保满帧），与 autoFollow
 * 彻底解耦；阅读位置靠 LazyColumn scroll anchoring + 命令式贴底保持，不靠冻结数据。
 */
class ItemsRefreshTest {

    // ---- 纯决策：数据是否应用到 UI ----

    @Test
    fun `data updates regardless of follow state (the freeze bug)`() {
        // 函数签名里根本没有 autoFollow / followNow 参数 —— 数据更新与跟随状态解耦。
        // 只要没在拖侧栏，新快照就必须落到 items，否则会话会冻结。
        assertTrue(shouldApplyItemsUpdate(sidebarMoving = false))
    }

    @Test
    fun `data frozen only while dragging sidebar`() {
        // 拖侧栏的短暂区间冻结数据更新，保满帧跟手；松手后由补偿 effect 同步最新值。
        assertFalse(shouldApplyItemsUpdate(sidebarMoving = true))
    }

    // ---- 源码接线 ----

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
    fun `items collector decouples data update from autoFollow`() {
        // 收集器必须用解耦后的判定，不能再把 items 更新门控在 followNow 上。
        assertTrue(
            "collector must gate items only on sidebar via shouldApplyItemsUpdate",
            "shouldApplyItemsUpdate(sidebarMovingNow)" in source,
        )
        assertFalse(
            "items update must NOT be gated on followNow (that is the freeze bug)",
            "(followNow || sentOptimistic)) items = raw" in source,
        )
    }

    @Test
    fun `catch-up effect also decouples from autoFollow`() {
        // 侧栏松手后的补偿同步同样不能依赖 autoFollow，否则读历史态松手后数据仍冻结。
        assertTrue(
            "catch-up effect must use shouldApplyItemsUpdate",
            "shouldApplyItemsUpdate(sidebarMoving)" in source,
        )
    }

    @Test
    fun `turn usage effect keys on the collected version value not the flow object`() {
        // durableVersion 是 StateFlow；必须 collectAsState 取值当 key，否则 effect 永不重启、token 明细不刷新。
        assertTrue(
            "must collect durableVersion as state",
            "live.transcript.durableVersion.collectAsState()" in source,
        )
        assertFalse(
            "must NOT pass the StateFlow object itself as an effect key",
            "LaunchedEffect(live, activeSessionId, live.transcript.durableVersion)" in source,
        )
    }

    @Test
    fun `programmatic snap guards autoFollow from mid-scroll misjudgement`() {
        // 贴底 scrollToItem 的中间帧会触发 snapshotFlow，必须有一处保护窗口跳过 autoFollow 改写。
        assertTrue(
            "snapshotFlow must honor the programmatic-snap guard window",
            "now < programmaticSnapUntilNs" in source,
        )
        assertTrue(
            "snap must open the guard window before scrolling",
            "programmaticSnapUntilNs = System.nanoTime()" in source,
        )
    }
}
