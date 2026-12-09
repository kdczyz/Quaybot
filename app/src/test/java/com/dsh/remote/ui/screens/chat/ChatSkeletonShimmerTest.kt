package com.dsh.remote.ui.screens.chat

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 骨架屏「铺满」规则：加载中的骨架必须一直铺到屏幕底边，
 * 只剩上半屏有灰块会让人以为内容就这么多（而实际内容还在后面）。
 */
class ChatSkeletonShimmerTest {

    @Test
    fun `零高度回落到两行兜底`() {
        assertEquals(listOf(0, 1), skeletonRowSlotsFor(0.dp))
    }

    @Test
    fun `手机高度铺满且行数合理`() {
        // 典型可视区高度：短横屏 360 / 常见竖屏 640 / 大屏 900
        val slotsFor360 = skeletonRowSlotsFor(360.dp)
        val slotsFor640 = skeletonRowSlotsFor(640.dp)
        val slotsFor900 = skeletonRowSlotsFor(900.dp)

        assertTrue("360dp 至少铺 4 行，实际 ${slotsFor360.size}", slotsFor360.size >= 4)
        assertTrue("640dp 至少铺 7 行，实际 ${slotsFor640.size}", slotsFor640.size >= 7)
        assertTrue("900dp 至少铺 9 行，实际 ${slotsFor900.size}", slotsFor900.size >= 9)
        // 高度增加只会铺更多，不会反而变少
        assertTrue(slotsFor360.size <= slotsFor640.size)
        assertTrue(slotsFor640.size <= slotsFor900.size)
    }

    @Test
    fun `行类型按五种循环出，不会连续同款`() {
        val slots = skeletonRowSlotsFor(900.dp)
        assertEquals(listOf(0, 1, 2, 3, 4, 0, 1, 2, 3, 4), slots.take(10))
        assertTrue(slots.all { it in 0..4 })
    }

    @Test
    fun `超长屏封顶十二行，不会无限铺`() {
        assertEquals(12, skeletonRowSlotsFor(4000.dp).size)
    }

    @Test
    fun `最后一行贴近底边，不留半屏空白`() {
        // 用同一张行高表反算铺出来的实际高度，覆盖率必须够高，否则视觉上就是「只有上半屏」。
        val slots = skeletonRowSlotsFor(640.dp)
        val contentHeight = slots.sumOf { rowHeightOf(it) } + (slots.size - 1) * 20
        val cap = 640
        assertTrue(
            "铺满后的内容高度 $contentHeight 应覆盖 640dp 的 85% 以上",
            contentHeight >= cap * 0.85,
        )
        assertTrue("内容高度不应明显溢出容器：$contentHeight", contentHeight <= cap + 24)
        assertTrue("底部补行后不该再留大空档：$contentHeight", contentHeight >= cap * 0.95)
    }


    @Test
    fun `每块小光在自己块内走完一趟，两端都不空等`() {
        val w = 200f
        val band = w * BlockBeamFraction
        // 起手整条光在块左外侧（右缘贴块左边界）
        assertEquals(-band, shimmerBandStart(0f, w), 0.01f)
        // 收尾整条光越过块右边界
        assertEquals(w, shimmerBandStart(1f, w), 0.01f)
        // 中点是块中心：光带中心正好压在块中心
        val mid = shimmerBandStart(0.5f, w)
        assertEquals(w / 2f - band / 2f, mid, 0.01f)
        // 匀速：等间隔进度 → 等间隔位移
        val d1 = shimmerBandStart(0.6f, w) - shimmerBandStart(0.5f, w)
        val d2 = shimmerBandStart(0.7f, w) - shimmerBandStart(0.6f, w)
        assertEquals(d1, d2, 0.01f)
    }

    @Test
    fun `进度越界被夹住，宽度为零不崩`() {
        assertEquals(-(100f * BlockBeamFraction), shimmerBandStart(-3f, 100f), 0.01f)
        assertEquals(100f, shimmerBandStart(9f, 100f), 0.01f)
        assertEquals(0f, shimmerBandStart(0.5f, 0f), 0.0f)
    }

    @Test
    fun `扫光时长是一千五百毫秒`() {
        assertEquals(1500, SkeletonSweepMillis)
    }

    private fun rowHeightOf(type: Int): Int = when (type) {
        0 -> 72
        1 -> 52
        2 -> 30
        3 -> 67
        else -> 33
    }
}
