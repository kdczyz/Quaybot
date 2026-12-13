package com.dsh.remote.ui.screens.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 回到底部箭头与群聊列表共享 LazyListState 的接线回归。
 *
 * 曾经的 bug：BotRoomTranscriptView 内部 rememberLazyListState() 自建 state，
 * 外层箭头读 ChatReplicaScreen 的 listState，两条 state 分裂 —— 群里滚动不更新箭头的
 * snapshotFlow，点箭头 animateScrollToItem(0) 也滚不到群聊列表，箭头永久不消失。
 *
 * 这是纯 JVM 源码结构断言：无需 Compose/Robolectric 即可锁住这条接线不变量。
 */
class ChatJumpStateWiringTest {

    private val source: String by lazy {
        val rel = "src/main/java/com/dsh/remote/ui/screens/chat/RemoteMessageList.kt"
        val cwd = File(System.getProperty("user.dir") ?: ".")
        // Gradle 单测 cwd 通常是 app/ 模块目录；向上找最多 4 级，兼容从模块根或项目根运行。
        val candidates = buildList {
            add(File(cwd, rel))
            var p: File? = cwd
            repeat(4) {
                p = p?.parentFile
                if (p != null) add(File(p, "app/$rel")) else return@repeat
            }
        }
        val f = candidates.firstOrNull { it.exists() }
            ?: error("RemoteMessageList.kt not found; cwd=$cwd, tried=$candidates")
        f.readText()
    }

    /** 限定 BotRoomTranscriptView 函数体：签名后到下一个顶层声明前，避免 substring 到文件末尾误判。 */
    private val roomViewBody: String by lazy {
        source.substringAfter("private fun BotRoomTranscriptView(")
            .substringBefore("@Composable\nprivate fun BotScreenHelpSessionCard")
    }

    @Test
    fun `BotRoomTranscriptView receives listState instead of creating its own`() {
        // 函数签名里必须显式接收 listState 参数
        val sig = roomViewBody.substringBefore(") {")
        assertTrue("BotRoomTranscriptView must accept a listState parameter", "listState: LazyListState" in sig)

        // 函数体内不得再自建 rememberLazyListState（仅限本函数，不影响文件里其它列表）
        assertTrue(
            "BotRoomTranscriptView must NOT call rememberLazyListState (would split state from the arrow)",
            "rememberLazyListState" !in roomViewBody,
        )
    }

    @Test
    fun `room call site passes the shared listState`() {
        // 调用点必须把外层 state 传给群聊视图
        val call = source.substringAfter("BotRoomTranscriptView(")
            .substringBefore("previewPresented")
        assertTrue("call site must pass listState = listState", "listState = listState" in call)
    }

    @Test
    fun `room LazyColumn uses the shared listState`() {
        assertTrue("room LazyColumn must use state = listState", "state = listState" in roomViewBody)
        // 倒置列表：滚到索引 0 偏移 0 即在底部，箭头应消失
        assertTrue(
            isInvertedListAtLatest(firstVisibleIndex = 0, firstVisibleOffsetPx = 0, thresholdPx = 56)
        )
        assertEquals(
            false,
            isInvertedListAtLatest(firstVisibleIndex = 3, firstVisibleOffsetPx = 0, thresholdPx = 56),
        )
    }
}
