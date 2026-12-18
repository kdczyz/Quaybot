package com.dsh.remote.ui.screens.chat

import androidx.compose.ui.graphics.Color
import com.dsh.remote.gateway.DshSettingsSnapshot
import com.dsh.remote.gateway.DshSettingsSnapshot.UiPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 深浅色切换的确定性规则：
 * 1) 只有 light / dark / system 三档，脏值一律回落到跟随系统；
 * 2) 深色 / 浅色强制档不受系统设置影响，跟随系统档严格跟随系统；
 * 3) DSH 服务端外观值只在「桌面端真的改过」时采纳，本机选择不会被旧值回声改回去；
 * 4) 全局调色板同步（DshTheme.apply）只在组合提交后调用，结果与纯函数一致。
 */
class ThemeModeTest {

    @Test
    fun `appearance normalizes to light dark or system`() {
        assertEquals("light", DshSettingsSnapshot.normalizeAppearance("light"))
        assertEquals("dark", DshSettingsSnapshot.normalizeAppearance("dark"))
        assertEquals("system", DshSettingsSnapshot.normalizeAppearance("system"))
        assertEquals("dark", DshSettingsSnapshot.normalizeAppearance(" DARK "))
        assertEquals("system", DshSettingsSnapshot.normalizeAppearance(null))
        assertEquals("system", DshSettingsSnapshot.normalizeAppearance(""))
        assertEquals("system", DshSettingsSnapshot.normalizeAppearance("auto"))
    }

    @Test
    fun `forced light ignores a dark system`() {
        val palette = DshTheme.paletteFor(UiPreferences(appearance = "light"), systemDark = true)
        assertSame(DshTheme.LightPalette, palette)
        assertTrue(DshTheme.isLightFor(UiPreferences(appearance = "light"), systemDark = true))
    }

    @Test
    fun `forced dark ignores a light system`() {
        val palette = DshTheme.paletteFor(UiPreferences(appearance = "dark"), systemDark = false)
        assertSame(DshTheme.DarkPalette, palette)
        assertFalse(DshTheme.isLightFor(UiPreferences(appearance = "dark"), systemDark = false))
    }

    @Test
    fun `system mode follows the phone appearance`() {
        assertSame(
            DshTheme.DarkPalette,
            DshTheme.paletteFor(UiPreferences(appearance = "system"), systemDark = true),
        )
        assertSame(
            DshTheme.LightPalette,
            DshTheme.paletteFor(UiPreferences(appearance = "system"), systemDark = false),
        )
    }

    @Test
    fun `unknown appearance degrades to following the system instead of a stale palette`() {
        assertSame(
            DshTheme.DarkPalette,
            DshTheme.paletteFor(UiPreferences(appearance = "光"), systemDark = true),
        )
        assertSame(
            DshTheme.LightPalette,
            DshTheme.paletteFor(UiPreferences(appearance = "光"), systemDark = false),
        )
    }

    @Test
    fun `default preferences follow the system`() {
        assertEquals("system", UiPreferences().appearance)
    }

    @Test
    fun `local appearance survives a repeated server echo`() {
        // 本机选了跟随系统，服务端只是把同一个旧值（light）回声回来：保留本机选择
        assertEquals(
            "system",
            DshSettingsSnapshot.mergeAppearance(
                localAppearance = "system",
                serverAppearance = "light",
                lastServerSeen = "light",
            ),
        )
    }

    @Test
    fun `server appearance wins when it changed on the desktop`() {
        // 桌面端把主题改成了深色：服务端值变化，App 跟上
        assertEquals(
            "dark",
            DshSettingsSnapshot.mergeAppearance(
                localAppearance = "system",
                serverAppearance = "dark",
                lastServerSeen = "light",
            ),
        )
    }

    @Test
    fun `missing server value keeps the local choice`() {
        assertEquals(
            "dark",
            DshSettingsSnapshot.mergeAppearance(
                localAppearance = "dark",
                serverAppearance = null,
                lastServerSeen = "light",
            ),
        )
    }

    @Test
    fun `first sync adopts the account appearance`() {
        assertEquals(
            "dark",
            DshSettingsSnapshot.mergeAppearance(
                localAppearance = "system",
                serverAppearance = "dark",
                lastServerSeen = null,
            ),
        )
    }

    @Test
    fun `legacy default light migrates to following the system`() {
        assertEquals("system", DshSettingsSnapshot.migrateLegacyAppearance(null))
        assertEquals("system", DshSettingsSnapshot.migrateLegacyAppearance(""))
        assertEquals("system", DshSettingsSnapshot.migrateLegacyAppearance("light"))
        // 用户自己选过的深色 / 跟随系统绝不改动
        assertEquals("dark", DshSettingsSnapshot.migrateLegacyAppearance("dark"))
        assertEquals("system", DshSettingsSnapshot.migrateLegacyAppearance("system"))
    }

    @Test
    fun `apply keeps the global palette in sync with the pure resolution`() {
        DshTheme.apply(UiPreferences(appearance = "dark"), systemDark = false)
        assertFalse(DshTheme.isLight)
        assertSame(DshTheme.DarkPalette, DshTheme.palette)

        DshTheme.apply(UiPreferences(appearance = "system"), systemDark = false)
        assertTrue(DshTheme.isLight)

        DshTheme.apply(UiPreferences(appearance = "system"), systemDark = true)
        assertFalse(DshTheme.isLight)

        // 复位，避免影响其它用例
        DshTheme.apply(UiPreferences(), systemDark = false)
    }

    @Test
    fun `dark palette uses pure black canvas with visible dark gray cards`() {
        val p = DshTheme.DarkPalette
        // 页面底必须是纯黑，OLED 对应像素完全熄灭
        assertEquals(Color(0xFF000000), p.bgBlack)
        // 卡片是深灰而非纯黑：比底亮一档，但不刺眼
        assertTrue(p.surfaceWhite.red > p.bgBlack.red)
        assertTrue(p.surfaceWhite.red in (0x12 / 255f)..(0x30 / 255f))
        // 层级：底 < 卡片 < chip / 次级填充，边界用描边再勾一层
        assertTrue(p.chipBg.red > p.surfaceWhite.red)
        assertTrue(p.bubbleGray.red > p.surfaceWhite.red)
        assertTrue(p.borderLight.red > p.surfaceWhite.red)
        // 卡片底与页面底必须明显不同，否则分不清边界
        assertTrue(p.surfaceWhite.red - p.bgBlack.red >= 0.08f)
    }

    @Test
    fun `dark material scheme maps background to pure black and cards to dark gray`() {
        val p = DshTheme.DarkPalette
        val scheme = DshTheme.colorSchemeFor(p)
        assertEquals(p.bgBlack, scheme.background)
        assertEquals(p.bgBlack, scheme.surface)
        assertEquals(p.surfaceWhite, scheme.surfaceContainer)
        assertEquals(p.surfaceWhite, scheme.surfaceContainerHigh)
        assertEquals(p.borderLight, scheme.outlineVariant)
    }
}
