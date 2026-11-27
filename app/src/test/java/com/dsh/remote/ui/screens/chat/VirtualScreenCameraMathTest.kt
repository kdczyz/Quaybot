package com.dsh.remote.ui.screens.chat

import com.dsh.remote.ui.screens.LeftSidebarModeSwipeMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VirtualScreenCameraMathTest {

    @Test
    fun `zoom 1x keeps screen centered with zero pan`() {
        val m = VirtualScreenCameraMath.computeMetrics(
            viewportW = 1080f,
            viewportH = 2400f,
            screenW = 1280,
            screenH = 720,
            zoom = 1f,
            panX = 200f,
            panY = -150f,
        )
        assertEquals(0f, m.maxPanX, 0.01f)
        assertEquals(0f, m.maxPanY, 0.01f)
        assertEquals(0f, m.left, 0.01f)
        assertEquals(1080f, m.drawWidth, 0.01f)

        val (px, py) = VirtualScreenCameraMath.followCursorEdgePan(
            viewportW = 1080f,
            viewportH = 2400f,
            screenW = 1280,
            screenH = 720,
            zoom = 1f,
            panX = 0f,
            panY = 0f,
            cursorX = 1270f,
            cursorY = 710f,
        )
        assertEquals(0f, px, 0.01f)
        assertEquals(0f, py, 0.01f)
    }

    @Test
    fun `zoomed screen pans camera when cursor approaches right or left edge`() {
        // 横屏 1920x1080，2x 放大后画布为 3840x2160，maxPanX = 960, maxPanY = 540
        val (rightPanX, _) = VirtualScreenCameraMath.followCursorEdgePan(
            viewportW = 1920f,
            viewportH = 1080f,
            screenW = 1280,
            screenH = 720,
            zoom = 2f,
            panX = 0f,
            panY = 0f,
            cursorX = 1200f,
            cursorY = 360f,
        )
        // 指针靠右边缘，画面应向左平移 (panX < 0) 以将右侧区域拉进视口
        assertTrue("Expected negative panX when cursor nears right edge, got $rightPanX", rightPanX < -100f)

        val (leftPanX, _) = VirtualScreenCameraMath.followCursorEdgePan(
            viewportW = 1920f,
            viewportH = 1080f,
            screenW = 1280,
            screenH = 720,
            zoom = 2f,
            panX = 0f,
            panY = 0f,
            cursorX = 80f,
            cursorY = 360f,
        )
        // 指针靠左边缘，画面应向右平移 (panX > 0) 以将左侧区域拉进视口
        assertTrue("Expected positive panX when cursor nears left edge, got $leftPanX", leftPanX > 100f)
    }

    @Test
    fun `zoomed screen edge pan stays clamped within viewport bounds`() {
        val (px, py) = VirtualScreenCameraMath.followCursorEdgePan(
            viewportW = 1920f,
            viewportH = 1080f,
            screenW = 1280,
            screenH = 720,
            zoom = 2f,
            panX = 0f,
            panY = 0f,
            cursorX = 1280f,
            cursorY = 720f,
        )
        assertEquals(-960f, px, 0.01f)
        assertEquals(-540f, py, 0.01f)
    }

    @Test
    fun `exiting fullscreen releases takeover exactly once when active`() {
        assertTrue(
            shouldReleaseTakeoverOnFullscreenExit(
                localTakenOver = true,
                serverTakenOver = false,
                alreadyReleased = false,
                userManuallyReleased = false,
            ),
        )
        assertTrue(
            shouldReleaseTakeoverOnFullscreenExit(
                localTakenOver = false,
                serverTakenOver = true,
                alreadyReleased = false,
                userManuallyReleased = false,
            ),
        )
        assertFalse(
            shouldReleaseTakeoverOnFullscreenExit(
                localTakenOver = true,
                serverTakenOver = true,
                alreadyReleased = true,
                userManuallyReleased = false,
            ),
        )
        assertFalse(
            shouldReleaseTakeoverOnFullscreenExit(
                localTakenOver = false,
                serverTakenOver = true,
                alreadyReleased = false,
                userManuallyReleased = true,
            ),
        )
        assertFalse(
            shouldReleaseTakeoverOnFullscreenExit(
                localTakenOver = false,
                serverTakenOver = false,
                alreadyReleased = false,
                userManuallyReleased = false,
            ),
        )
    }

    @Test
    fun `left sidebar over-pull math applies rubber damping hysteresis and release toggle`() {
        val d0 = LeftSidebarModeSwipeMath.dampedVisualOffsetPx(0f, 100f)
        val d1 = LeftSidebarModeSwipeMath.dampedVisualOffsetPx(80f, 100f)
        val d2 = LeftSidebarModeSwipeMath.dampedVisualOffsetPx(400f, 100f)
        assertEquals(0f, d0, 0.001f)
        assertTrue(d1 > 0f && d1 < d2 && d2 < 100f)

        assertFalse(LeftSidebarModeSwipeMath.nextArmedState(false, 120f, triggerThresholdPx = 180f))
        assertTrue(LeftSidebarModeSwipeMath.nextArmedState(false, 185f, triggerThresholdPx = 180f))
        // 迟滞回差：略微拉回仍在 72% 以上不解除，低于 72% 才解除
        assertTrue(LeftSidebarModeSwipeMath.nextArmedState(true, 150f, triggerThresholdPx = 180f))
        assertFalse(LeftSidebarModeSwipeMath.nextArmedState(true, 120f, triggerThresholdPx = 180f))

        assertTrue(LeftSidebarModeSwipeMath.shouldToggleModeOnRelease(armed = true, rawOverPullPx = 10f, velocityPx = 0f, quickFlingMinPullPx = 60f))
        assertTrue(LeftSidebarModeSwipeMath.shouldToggleModeOnRelease(armed = false, rawOverPullPx = 70f, velocityPx = 800f, quickFlingMinPullPx = 60f))
        assertFalse(LeftSidebarModeSwipeMath.shouldToggleModeOnRelease(armed = false, rawOverPullPx = 40f, velocityPx = 200f, quickFlingMinPullPx = 60f))
    }
}
