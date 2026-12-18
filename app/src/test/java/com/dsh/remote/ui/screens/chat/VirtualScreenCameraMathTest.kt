package com.dsh.remote.ui.screens.chat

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
    fun `screen keeps aspect ratio and centers with black bars on portrait phone`() {
        // 竖屏视口 1080x2400，远程画面 1280x720（16:9）
        // 等比适配：缩放系数统一，画面 1080x607.5 居中，上下由黑边填充（不变形）
        val m = VirtualScreenCameraMath.computeMetrics(
            viewportW = 1080f, viewportH = 2400f,
            screenW = 1280, screenH = 720,
            zoom = 1f, panX = 0f, panY = 0f,
        )
        assertEquals(1080f, m.drawWidth, 0.01f)
        assertEquals(607.5f, m.drawHeight, 0.01f)
        // 等比：宽高缩放系数必须一致，不能拉伸
        val scaleX = m.drawWidth / 1280f
        val scaleY = m.drawHeight / 720f
        assertEquals(scaleX, scaleY, 0.0001f)
        // 水平铺满、垂直居中留黑边
        assertEquals(0f, m.left, 0.01f)
        assertTrue("top black bar should be positive", m.top > 0f)
        // 1x 不产生平移空间
        assertEquals(0f, m.maxPanX, 0.01f)
        assertEquals(0f, m.maxPanY, 0.01f)
    }

    @Test
    fun `zoom scales width and height by the same factor and keeps click mapping aligned`() {
        // 竖屏 1080x2400，远端 1280x720：1x 时 1080x607.5，2x 必须同时变为 2160x1215，
        // 不允许只放大/压缩某一轴（宿主 TextureView 曾被父约束夹回宽度导致横向挤压）。
        val fit = VirtualScreenCameraMath.computeMetrics(
            viewportW = 1080f, viewportH = 2400f,
            screenW = 1280, screenH = 720,
            zoom = 1f, panX = 0f, panY = 0f,
        )
        val zoomed = VirtualScreenCameraMath.computeMetrics(
            viewportW = 1080f, viewportH = 2400f,
            screenW = 1280, screenH = 720,
            zoom = 2f, panX = 0f, panY = 0f,
        )
        assertEquals(2160f, zoomed.drawWidth, 0.01f)
        assertEquals(1215f, zoomed.drawHeight, 0.01f)
        assertEquals(2f, zoomed.drawWidth / fit.drawWidth, 0.0001f)
        assertEquals(2f, zoomed.drawHeight / fit.drawHeight, 0.0001f)
        // 放大后任取视口点，反算远端坐标再正算回视口必须一致（点击不偏移）。
        val remote = VirtualScreenCameraMath.viewportToCursor(zoomed, 1280, 720, 700f, 1300f)
        val back = VirtualScreenCameraMath.cursorToViewport(zoomed, 1280, 720, remote.x, remote.y)
        assertEquals(700f, back.x, 0.05f)
        assertEquals(1300f, back.y, 0.05f)
    }

    @Test
    fun `1x contain has no pan space so black bars stay stable`() {
        val (px, py) = VirtualScreenCameraMath.clampPan(
            viewportW = 1080f, viewportH = 2400f,
            screenW = 1280, screenH = 720,
            zoom = 1f, panX = 99999f, panY = -99999f,
        )
        assertEquals(0f, px, 0.01f)
        assertEquals(0f, py, 0.01f)
    }

    @Test
    fun `cutout at left third moves HUD to right`() {
        // 1080 宽屏，挖孔在左侧（left=80,right=200，中心 140 < 360）
        val cutout = ScreenCutout(left = 80, top = 0, right = 200, bottom = 40)
        assertEquals(CutoutAvoidance.HudSide.RIGHT, CutoutAvoidance.chooseHudSide(1080, cutout))
        val (start, end) = CutoutAvoidance.horizontalAvoidPx(1080, cutout)
        assertTrue("start padding must grow to avoid left camera", start > 0)
        assertEquals(0, end)
    }

    @Test
    fun `cutout at right third moves HUD to left`() {
        val cutout = ScreenCutout(left = 880, top = 0, right = 1000, bottom = 40)
        assertEquals(CutoutAvoidance.HudSide.LEFT, CutoutAvoidance.chooseHudSide(1080, cutout))
        val (start, end) = CutoutAvoidance.horizontalAvoidPx(1080, cutout)
        assertEquals(0, start)
        assertTrue("end padding must grow to avoid right camera", end > 0)
    }

    @Test
    fun `centered punch hole keeps HUD centered but pushes it down`() {
        // 居中打孔：中心在 540（中线），左右都在中间 1/3
        val cutout = ScreenCutout(left = 470, top = 0, right = 610, bottom = 36)
        assertEquals(CutoutAvoidance.HudSide.CENTER, CutoutAvoidance.chooseHudSide(1080, cutout))
        val (start, end) = CutoutAvoidance.horizontalAvoidPx(1080, cutout)
        assertEquals(0, start)
        assertEquals(0, end)
        // 下沉到挖孔底边(36)+间隙(8) - 已计入基准(0) = 44
        assertEquals(44, CutoutAvoidance.topOffsetPx(1080, cutout, cutoutTopInset = 0))
        // 若状态栏已计入 24，则只需再下沉 20
        assertEquals(20, CutoutAvoidance.topOffsetPx(1080, cutout, cutoutTopInset = 24))
    }

    @Test
    fun `no cutout means no avoidance`() {
        val none = ScreenCutout()
        assertEquals(CutoutAvoidance.HudSide.CENTER, CutoutAvoidance.chooseHudSide(1080, none))
        assertEquals(0 to 0, CutoutAvoidance.horizontalAvoidPx(1080, none))
        assertEquals(0, CutoutAvoidance.topOffsetPx(1080, none))
    }

    @Test
    fun `fullscreen hud insets avoid top punch-hole even when status bar is hidden in portrait`() {
        // 竖屏隐藏状态栏后 statusBarTop=0，但 displayCutout safeInsetTop=108、挖孔底边 108
        val insets = CutoutAvoidance.resolveFullscreenHudInsetsPx(
            screenWidth = 1080,
            screenHeight = 2400,
            safeInsetLeft = 0,
            safeInsetTop = 108,
            safeInsetRight = 0,
            safeInsetBottom = 0,
            statusBarTop = 0,
            boundingRects = listOf(ScreenCutout(left = 490, top = 0, right = 590, bottom = 108)),
            gapPx = 24,
        )
        assertEquals(132, insets.top)
        assertEquals(24, insets.start)
        assertEquals(24, insets.end)
    }

    @Test
    fun `fullscreen hud insets avoid left camera cutout in landscape and right camera in reverse landscape`() {
        // 正向横屏：摄像头在左侧（safeInsetLeft=112）
        val leftCam = CutoutAvoidance.resolveFullscreenHudInsetsPx(
            screenWidth = 2400,
            screenHeight = 1080,
            safeInsetLeft = 112,
            safeInsetTop = 0,
            safeInsetRight = 0,
            safeInsetBottom = 0,
            statusBarTop = 0,
            boundingRects = listOf(ScreenCutout(left = 0, top = 490, right = 112, bottom = 590)),
            gapPx = 24,
        )
        assertEquals(136, leftCam.start)
        assertEquals(24, leftCam.end)

        // 反向横屏：摄像头在右侧（safeInsetRight=112）
        val rightCam = CutoutAvoidance.resolveFullscreenHudInsetsPx(
            screenWidth = 2400,
            screenHeight = 1080,
            safeInsetLeft = 0,
            safeInsetTop = 0,
            safeInsetRight = 112,
            safeInsetBottom = 0,
            statusBarTop = 0,
            boundingRects = listOf(ScreenCutout(left = 2288, top = 490, right = 2400, bottom = 590)),
            gapPx = 24,
        )
        assertEquals(24, rightCam.start)
        assertEquals(136, rightCam.end)
    }

    @Test
    fun `landscape wide phone centers 16_9 screen with left and right black bars without changing resolution`() {
        // 20:9 全面屏横屏 2400x1080，虚拟屏保持 1280x720 (16:9) 原分辨率不变
        val m = VirtualScreenCameraMath.computeMetrics(
            viewportW = 2400f,
            viewportH = 1080f,
            screenW = 1280,
            screenH = 720,
            zoom = 1f,
            panX = 0f,
            panY = 0f,
        )
        assertEquals(1920f, m.drawWidth, 0.01f)
        assertEquals(1080f, m.drawHeight, 0.01f)
        assertEquals(240f, m.left, 0.01f)
        assertEquals(0f, m.top, 0.01f)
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
    fun `viewport touch maps to remote coordinates across zoom and pan`() {
        val m1 = VirtualScreenCameraMath.computeMetrics(2400f, 1080f, 1280, 720, 1f, 0f, 0f)
        // 16:9 画面在 20:9 屏幕里左右各留 240px 黑边：画面中心对应远端屏幕中心
        val center = VirtualScreenCameraMath.viewportToCursor(m1, 1280, 720, 1200f, 540f)
        assertEquals(640f, center.x, 0.01f)
        assertEquals(360f, center.y, 0.01f)
        val leftTop = VirtualScreenCameraMath.viewportToCursor(m1, 1280, 720, 240f, 0f)
        assertEquals(0f, leftTop.x, 0.01f)
        assertEquals(0f, leftTop.y, 0.01f)
        assertTrue(VirtualScreenCameraMath.isInsideContent(m1, 1200f, 540f))
        assertFalse(VirtualScreenCameraMath.isInsideContent(m1, 100f, 540f))
        assertFalse(VirtualScreenCameraMath.isInsideContent(m1, 1200f, -10f))

        // 2x 放大 + 平移后，viewportToCursor 与 cursorToViewport 互为逆运算
        val m2 = VirtualScreenCameraMath.computeMetrics(2400f, 1080f, 1280, 720, 2f, -300f, 120f)
        val back = VirtualScreenCameraMath.viewportToCursor(m2, 1280, 720, 1000f, 700f)
        val viewport = VirtualScreenCameraMath.cursorToViewport(m2, 1280, 720, back.x, back.y)
        assertEquals(1000f, viewport.x, 0.05f)
        assertEquals(700f, viewport.y, 0.05f)

        // 画面外的触点被钳制在远端屏幕边缘内
        val clamped = VirtualScreenCameraMath.viewportToCursor(m1, 1280, 720, 50f, 540f)
        assertEquals(0f, clamped.x, 0.01f)
        val clampedEnd = VirtualScreenCameraMath.viewportToCursor(m1, 1280, 720, 2390f, 540f)
        assertEquals(1279f, clampedEnd.x, 0.01f)
    }

    @Test
    fun `virtual pointer sensitivity is half of the original curve`() {
        // 原曲线 zoom=1 -> 1.45；降速 0.5× 后 0.725
        assertEquals(0.725f, virtualPointerSensitivity(1f), 0.0001f)
        // 原曲线 zoom=4 -> 1.45 / 2 = 0.725；降速 0.5× 后 0.3625
        assertEquals(0.3625f, virtualPointerSensitivity(4f), 0.0001f)
        // 保留原本「越放大越精准」的曲线
        assertTrue(virtualPointerSensitivity(2f) < virtualPointerSensitivity(1f))
    }

    @Test
    fun `two finger swipe scrolls in touch mode while pinch zooms`() {
        // 触控模式：并排上下滑（指距基本不变，质心位移大）→ 滚动
        assertEquals(
            TwoFingerGestureKind.SCROLL,
            decideTwoFingerGesture(touchMode = true, takenOver = true, spanDiff = 12f, spanRatio = 0.04f, verticalMove = 24f),
        )
        // 触控模式：双指捏合（指距变化占主导）→ 缩放
        assertEquals(
            TwoFingerGestureKind.ZOOM,
            decideTwoFingerGesture(touchMode = true, takenOver = true, spanDiff = 60f, spanRatio = 0.2f, verticalMove = 10f),
        )
        // 位移与指距变化都不足时保持待判定
        assertEquals(
            TwoFingerGestureKind.PENDING,
            decideTwoFingerGesture(touchMode = true, takenOver = true, spanDiff = 4f, spanRatio = 0.01f, verticalMove = 8f),
        )
        // 未接管仅允许缩放画面
        assertEquals(
            TwoFingerGestureKind.ZOOM,
            decideTwoFingerGesture(touchMode = true, takenOver = false, spanDiff = 0f, spanRatio = 0f, verticalMove = 40f),
        )
        // 虚拟指针模式沿用原阈值：指距变化超过 22px 判缩放
        assertEquals(
            TwoFingerGestureKind.ZOOM,
            decideTwoFingerGesture(touchMode = false, takenOver = true, spanDiff = 23f, spanRatio = 0.05f, verticalMove = 40f),
        )
        assertEquals(
            TwoFingerGestureKind.SCROLL,
            decideTwoFingerGesture(touchMode = false, takenOver = true, spanDiff = 10f, spanRatio = 0.05f, verticalMove = 20f),
        )
    }
}
