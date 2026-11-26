package com.dsh.remote.ui.screens.chat

import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 会话栏「进会话贴底 + 回到底部箭头」的纯逻辑单测：
 * - 贴底判定（isLazyListNearBottom）必须与 autoFollow 同口径，长回复撑出视口时不能误判为贴底；
 * - 末项溢出量（lastItemBottomOverflowPx）决定点箭头后还要不要再补一段像素；
 * - 箭头偏移（chatJumpArrowBottomPx）必须永远落在整摞输入栏上方，并随键盘/输入栏长高同步上抬。
 */
class ChatScrollBottomTest {

    private class FakeItem(
        override val index: Int,
        override val offset: Int,
        override val size: Int,
    ) : LazyListItemInfo {
        override val key: Any = index
    }

    private class FakeLayout(
        override val visibleItemsInfo: List<LazyListItemInfo>,
        override val totalItemsCount: Int,
        override val viewportStartOffset: Int = 0,
        override val viewportEndOffset: Int = 2000,
    ) : LazyListLayoutInfo

    // ---- 贴底判定 ----

    @Test
    fun emptyConversationCountsAsBottomSoNoArrowIsShown() {
        assertTrue(isLazyListNearBottom(FakeLayout(emptyList(), 0), thresholdPx = 56))
    }

    @Test
    fun listAnchoredAtBottomCountsAsBottom() {
        val layout = FakeLayout(
            visibleItemsInfo = listOf(FakeItem(index = 9, offset = 1400, size = 600)),
            totalItemsCount = 10,
        )
        assertTrue(isLazyListNearBottom(layout, thresholdPx = 56))
    }

    @Test
    fun longReplyOvershootingViewportIsNotBottom() {
        // 末项是几千像素的长回复：整屏上滑后底边溢出 900px，绝不能被误判为贴底
        val layout = FakeLayout(
            visibleItemsInfo = listOf(FakeItem(index = 9, offset = 0, size = 2900)),
            totalItemsCount = 10,
        )
        assertFalse(isLazyListNearBottom(layout, thresholdPx = 56))
        assertEquals(900, lastItemBottomOverflowPx(layout, lastIndex = 9))
    }

    @Test
    fun toleranceBoundaryFollowsThreshold() {
        val inside = FakeLayout(
            visibleItemsInfo = listOf(FakeItem(index = 9, offset = 1400, size = 640)),
            totalItemsCount = 10,
        )
        val outside = FakeLayout(
            visibleItemsInfo = listOf(FakeItem(index = 9, offset = 1400, size = 700)),
            totalItemsCount = 10,
        )
        // 溢出 40 < 56：仍算贴底（避免流式吐字时箭头闪烁）
        assertTrue(isLazyListNearBottom(inside, thresholdPx = 56))
        // 溢出 100 > 56：箭头出现
        assertFalse(isLazyListNearBottom(outside, thresholdPx = 56))
    }

    @Test
    fun moreItemsBelowViewportIsNotBottom() {
        val layout = FakeLayout(
            visibleItemsInfo = listOf(
                FakeItem(index = 3, offset = 0, size = 800),
                FakeItem(index = 4, offset = 900, size = 800),
            ),
            totalItemsCount = 12,
        )
        assertFalse(isLazyListNearBottom(layout, thresholdPx = 56))
    }

    @Test
    fun noMeasuredItemsIsTreatedAsBottomToAvoidFlicker() {
        assertTrue(isLazyListNearBottom(FakeLayout(emptyList(), 10), thresholdPx = 56))
    }

    // ---- 末项溢出量 ----

    @Test
    fun overflowIsZeroWhenLastItemIsNotTheOneInView() {
        val layout = FakeLayout(
            visibleItemsInfo = listOf(FakeItem(index = 4, offset = 0, size = 800)),
            totalItemsCount = 12,
        )
        assertEquals(0, lastItemBottomOverflowPx(layout, lastIndex = 11))
    }

    @Test
    fun overflowIsZeroWhenLastItemFitsInsideViewport() {
        val layout = FakeLayout(
            visibleItemsInfo = listOf(FakeItem(index = 11, offset = 1200, size = 400)),
            totalItemsCount = 12,
        )
        assertEquals(0, lastItemBottomOverflowPx(layout, lastIndex = 11))
    }

    // ---- 进会话贴底是否算完成 ----

    @Test
    fun unmeasuredListIsNotTreatedAsLanded() {
        // 空 layoutInfo 的贴底判定是真空态语义，绝不能拿来清「进会话贴底」标记
        assertFalse(enterJumpLanded(laidOutCount = 0, totalRenderCount = 8, nearBottom = true))
    }

    @Test
    fun partiallyLaidOutListIsNotLandedEvenIfViewportLooksBottom() {
        assertFalse(enterJumpLanded(laidOutCount = 5, totalRenderCount = 8, nearBottom = true))
    }

    @Test
    fun fullyLaidOutButScrolledUpIsNotLanded() {
        assertFalse(enterJumpLanded(laidOutCount = 8, totalRenderCount = 8, nearBottom = false))
    }

    @Test
    fun fullyLaidOutAndAtBottomIsLanded() {
        assertTrue(enterJumpLanded(laidOutCount = 8, totalRenderCount = 8, nearBottom = true))
        // 布局比本次渲染知道的条目还多（多出来的拉进来了）：同样算落地
        assertTrue(enterJumpLanded(laidOutCount = 9, totalRenderCount = 8, nearBottom = true))
    }

    // ---- 箭头偏移 ----

    @Test
    fun arrowSitsAboveTheWholeInputStack() {
        val offset = chatJumpArrowBottomPx(
            bottomInsetPx = 0,
            barPaddingPx = 16,
            stackHeightPx = 120,
            gapPx = 10,
        )
        // 输入卡片顶边距页面底边 16 + 120 = 136，箭头底边还要再高 10
        assertEquals(-146, offset)
        assertTrue(-offset > 136)
    }

    @Test
    fun arrowRisesWithKeyboardAndWithTallerInputStack() {
        val idle = chatJumpArrowBottomPx(0, 16, 120, 10)
        val keyboard = chatJumpArrowBottomPx(800, 16, 120, 10)
        val slashMenu = chatJumpArrowBottomPx(0, 16, 260, 10)
        // 键盘弹起时输入栏整体上抬多少，箭头就上抬多少
        assertEquals(idle - 800, keyboard)
        // 斜杠菜单弹出把整摞输入栏撑高多少，箭头就再上抬多少（始终压在菜单上方）
        assertEquals(idle - 140, slashMenu)
    }
}