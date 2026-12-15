package com.dsh.remote.ui.screens.chat

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class BotSidebarPaletteTest {
    private fun luminance(c: Color): Float = 0.2126f * c.red + 0.7152f * c.green + 0.0722f * c.blue

    private fun distance(a: Color, b: Color): Float {
        val dr = a.red - b.red
        val dg = a.green - b.green
        val db = a.blue - b.blue
        return sqrt(dr * dr + dg * dg + db * db)
    }

    @Test
    fun actionLabelSwitchesBetweenStartAndStop() {
        assertEquals("启动", botSidebarPrimaryActionLabel(isScreenRunning = false))
        assertEquals("停止", botSidebarPrimaryActionLabel(isScreenRunning = true))
    }

    @Test
    fun darkSidebarBackgroundStaysCloseToAvatarHueButSeparatedFromAvatar() {
        val amber = deriveBotSidebarPalette("#f59e0b", isLight = false)
        // 黄形象 → 暖棕底：红通道仍高于蓝通道，保持同色系
        assertTrue(amber.backgroundTop.red > amber.backgroundTop.blue)
        assertTrue("深色背景应保持足够暗", luminance(amber.backgroundTop) < 0.22f)
        assertTrue("形象与背景需明显区分", distance(amber.accent, amber.backgroundTop) > 0.45f)
    }

    @Test
    fun lightSidebarBackgroundIsTintedPastelAndSeparatedFromAvatar() {
        val blue = deriveBotSidebarPalette("#2563eb", isLight = true)
        assertTrue(blue.backgroundTop.blue > blue.backgroundTop.red)
        assertTrue("浅色背景应保持明亮", luminance(blue.backgroundTop) > 0.70f)
        assertTrue("形象与背景需明显区分", distance(blue.accent, blue.backgroundTop) > 0.45f)
    }

    @Test
    fun extremeAvatarColorsStillContrastWithBackground() {
        // 陶瓷白形象在浅色主题下不能贴在近白背景上
        val pearlLight = deriveBotSidebarPalette("#ede9e2", isLight = true)
        assertTrue(distance(pearlLight.accent, pearlLight.backgroundTop) > 0.10f)

        // 黑曜石形象在深色主题下需要抬亮背景，避免深色形象融进深色背景
        val obsidianDark = deriveBotSidebarPalette("#27272a", isLight = false)
        assertTrue(distance(obsidianDark.accent, obsidianDark.backgroundTop) > 0.15f)
    }

    @Test
    fun paletteSurfacesAndChipsAreTintedNotTransparent() {
        val palette = deriveBotSidebarPalette("#10b981", isLight = false)
        assertEquals(1f, palette.backgroundTop.alpha)
        assertEquals(1f, palette.surface.alpha)
        assertEquals(1f, palette.chip.alpha)
        assertTrue(distance(palette.surface, palette.backgroundTop) > 0.03f)
    }
}
