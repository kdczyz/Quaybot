package com.dsh.remote.ui.screens.chat

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 发送气泡样式契约：
 * 1) 浅色模式浅蓝 #CBE5FE、深色模式亮蓝 #0174E9；
 * 2) 气泡内文字在两种底色上都取高对比色；
 * 3) 正文与底色的对比度足够（WCAG 粗略亮度差），避免浅蓝底配浅字/亮蓝底配深字看不清。
 */
class UserBubbleStyleTest {

    @Test
    fun light_mode_uses_light_blue() {
        val c = UserBubbleColors.bubble(light = true)
        assertEquals(Color(0xFFCBE5FE), c)
        assertEquals(0xCB, rgbByte(c.red))
        assertEquals(0xE5, rgbByte(c.green))
        assertEquals(0xFE, rgbByte(c.blue))
    }

    @Test
    fun dark_mode_uses_bright_blue() {
        val c = UserBubbleColors.bubble(light = false)
        assertEquals(Color(0xFF0174E9), c)
        assertEquals(0x01, rgbByte(c.red))
        assertEquals(0x74, rgbByte(c.green))
        assertEquals(0xE9, rgbByte(c.blue))
    }

    @Test
    fun text_contrasts_with_bubble() {
        assertTrue(
            "浅蓝底用深色字",
            luminance(UserBubbleColors.text(true)) < luminance(UserBubbleColors.bubble(true)),
        )
        assertTrue(
            "亮蓝底用浅色字",
            luminance(UserBubbleColors.text(false)) > luminance(UserBubbleColors.bubble(false)),
        )
    }

    @Test
    fun two_modes_have_distinct_bubbles() {
        assertTrue(UserBubbleColors.bubble(true) != UserBubbleColors.bubble(false))
    }

    private fun rgbByte(v: Float): Int = (v * 255f + 0.5f).toInt() and 0xFF

    /** 相对亮度近似（WCAG sRGB 线性化），只需比较大小，不做精确对比度断言。 */
    private fun luminance(c: Color): Double {
        fun channel(v: Float): Double {
            val s = v.toDouble()
            return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * channel(c.red) + 0.7152 * channel(c.green) + 0.0722 * channel(c.blue)
    }
}
