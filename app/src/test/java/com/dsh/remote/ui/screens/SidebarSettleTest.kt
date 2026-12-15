package com.dsh.remote.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Test

/** 侧边栏松手落位判定：双条件（速度 400px/s / 50% 位置阈值）+ 两次滑动规则。 */
class SidebarSettleTest {

    private val width = 1000f
    private fun target(
        current: Float,
        velocity: Float = 0f,
        start: Float = 0f,
        lock: Int = 0,
    ) = resolveSidebarTargetPx(
        currentPx = current,
        velocityPx = velocity,
        startPx = start,
        sideLock = lock,
        sidebarWidthPx = width,
        rightSidebarWidthPx = width,
    )

    @Test
    fun slow_drag_from_closed_uses_half_width_threshold() {
        assertEquals(0f, target(current = 400f, lock = 1), 0f)
        assertEquals(width, target(current = 600f, lock = 1), 0f)
        assertEquals(0f, target(current = -400f, lock = -1), 0f)
        assertEquals(-width, target(current = -600f, lock = -1), 0f)
    }

    @Test
    fun fling_opens_even_with_short_distance() {
        assertEquals(width, target(current = 100f, velocity = 500f, lock = 1), 0f)
        assertEquals(-width, target(current = -100f, velocity = -500f, lock = -1), 0f)
    }

    @Test
    fun fling_velocity_threshold_boundary_is_exclusive() {
        // 400px/s 恰好等于阈值时不按甩动处理，回到 50% 位置判定
        assertEquals(0f, target(current = 100f, velocity = 400f, lock = 1), 0f)
    }

    @Test
    fun slow_drag_from_open_left_uses_nearest_anchor() {
        assertEquals(width, target(current = 600f, start = width), 0f)
        assertEquals(0f, target(current = 400f, start = width), 0f)
    }

    @Test
    fun fling_from_open_left_closes_only_to_center() {
        assertEquals(0f, target(current = 800f, velocity = -500f, start = width), 0f)
        // 已经贴边继续向外甩：没有更外侧锚点，保持展开
        assertEquals(width, target(current = width, velocity = 500f, start = width), 0f)
    }

    @Test
    fun two_swipe_rule_never_crosses_to_other_sidebar() {
        // 从中间页向右拖（左栏方向锁 +1），反向甩动也只能回到中间页，不能直接开右栏
        assertEquals(0f, target(current = 50f, velocity = -800f, start = 0f, lock = 1), 0f)
        // 从中间页向左拖（右栏方向锁 -1），反向甩动也只能回到中间页
        assertEquals(0f, target(current = -50f, velocity = 800f, start = 0f, lock = -1), 0f)
        // 从右栏起手同样只能回中间页或留在右栏
        assertEquals(0f, target(current = -200f, velocity = 800f, start = -width), 0f)
        assertEquals(-width, target(current = -800f, velocity = -500f, start = -width), 0f)
    }
}
