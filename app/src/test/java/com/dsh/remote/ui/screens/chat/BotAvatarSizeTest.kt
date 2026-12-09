package com.dsh.remote.ui.screens.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 顶部悬浮 Bot 形象「无 / 小 / 中 / 大」四档的单测。
 * 锁定：档位解析、尺寸倍数（小=1x、中=1.5x、大=2x）、预留高度与持久化 key 映射。
 */
class BotAvatarSizeTest {

    @Test
    fun four_levels_with_expected_scale() {
        assertEquals(4, BotAvatarSizeLevel.entries.size)
        assertEquals(BotAvatarSizeLevel.OFF, BotAvatarSizeLevel.entries[0])
        assertEquals(BotAvatarSizeLevel.SMALL, BotAvatarSizeLevel.entries[1])
        assertEquals(BotAvatarSizeLevel.MEDIUM, BotAvatarSizeLevel.entries[2])
        assertEquals(BotAvatarSizeLevel.LARGE, BotAvatarSizeLevel.entries[3])
        assertEquals(0f, BotAvatarSizeLevel.OFF.scale, 0f)
        assertEquals(1f, BotAvatarSizeLevel.SMALL.scale, 0f)
        assertEquals(1.5f, BotAvatarSizeLevel.MEDIUM.scale, 0f)
        assertEquals(2f, BotAvatarSizeLevel.LARGE.scale, 0f)
    }

    @Test
    fun size_dp_follows_multipliers() {
        assertEquals(0f, BotAvatarSizeLevel.OFF.sizeDp(), 0f)
        assertEquals(56f, BotAvatarSizeLevel.SMALL.sizeDp(), 0f)
        assertEquals(84f, BotAvatarSizeLevel.MEDIUM.sizeDp(), 0f)
        assertEquals(112f, BotAvatarSizeLevel.LARGE.sizeDp(), 0f)
    }

    @Test
    fun reserved_height_scales_and_off_is_zero() {
        assertEquals(0f, BotAvatarSizeLevel.OFF.moduleReservedHeightDp(), 0f)
        assertEquals(88f, BotAvatarSizeLevel.SMALL.moduleReservedHeightDp(), 0f)
        assertEquals(116f, BotAvatarSizeLevel.MEDIUM.moduleReservedHeightDp(), 0f)
        assertEquals(144f, BotAvatarSizeLevel.LARGE.moduleReservedHeightDp(), 0f)
    }

    @Test
    fun top_padding_tracks_level_in_bot_mode() {
        // 顶栏 88 + 档位预留 + 24；标准模式不受档位影响。
        val base = 88f + 24f
        assertEquals(base + 0f, chatContentTopPadding(false, BotAvatarSizeLevel.LARGE).value, 0f)
        assertEquals(base + 88f, chatContentTopPadding(true, BotAvatarSizeLevel.SMALL).value, 0f)
        assertEquals(base + 116f, chatContentTopPadding(true, BotAvatarSizeLevel.MEDIUM).value, 0f)
        assertEquals(base + 144f, chatContentTopPadding(true, BotAvatarSizeLevel.LARGE).value, 0f)
        assertEquals(base + 0f, chatContentTopPadding(true, BotAvatarSizeLevel.OFF).value, 0f)
    }

    @Test
    fun from_key_is_case_insensitive_and_defaults_to_small() {
        assertEquals(BotAvatarSizeLevel.OFF, BotAvatarSizeLevel.fromKey("off"))
        assertEquals(BotAvatarSizeLevel.SMALL, BotAvatarSizeLevel.fromKey("SMALL"))
        assertEquals(BotAvatarSizeLevel.MEDIUM, BotAvatarSizeLevel.fromKey("Medium"))
        assertEquals(BotAvatarSizeLevel.LARGE, BotAvatarSizeLevel.fromKey("large"))
        assertEquals(BotAvatarSizeLevel.SMALL, BotAvatarSizeLevel.fromKey(null))
        assertEquals(BotAvatarSizeLevel.SMALL, BotAvatarSizeLevel.fromKey("bogus"))
    }

    @Test
    fun labels_are_chinese_four_levels() {
        assertEquals("无", BotAvatarSizeLevel.OFF.label)
        assertEquals("小", BotAvatarSizeLevel.SMALL.label)
        assertEquals("中", BotAvatarSizeLevel.MEDIUM.label)
        assertEquals("大", BotAvatarSizeLevel.LARGE.label)
        assertTrue(BotAvatarSizeLevel.entries.map { it.label } == listOf("无", "小", "中", "大"))
    }
}
