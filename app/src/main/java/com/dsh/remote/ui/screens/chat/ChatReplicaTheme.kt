package com.dsh.remote.ui.screens.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import com.dsh.remote.gateway.DshSettingsSnapshot.UiPreferences

/**
 * 全局动态主题与展示偏好状态（支持浅色 / 深色 / 跟随系统实时切换，以及字号/字体/工作步骤详略定制）。
 * 各界面组件直接读取 `BgBlack` / `SurfaceWhite` / `TextWhite` 等属性即可自动随设置页实时重组切换。
 */
internal object DshTheme {
    data class Palette(
        val isLight: Boolean,
        val bgBlack: Color,
        val bubbleGray: Color,
        val sessionActiveGray: Color,
        val bubbleBlue: Color,
        val textWhite: Color,
        val textGray: Color,
        val linkBlue: Color,
        val surfaceWhite: Color,
        val borderLight: Color,
        val previewGray: Color,
        val chipBg: Color,
        val codeBg: Color,
    )

    val LightPalette = Palette(
        isLight = true,
        bgBlack = Color(0xFFF5F6F7),
        bubbleGray = Color(0xFFE9EBEE),
        sessionActiveGray = Color(0xFFC9CFD8),
        bubbleBlue = Color(0xFFDCEBFE),
        textWhite = Color(0xFF1F2329),
        textGray = Color(0xFF6B7280),
        linkBlue = Color(0xFF0A7CFF),
        surfaceWhite = Color(0xFFFFFFFF),
        borderLight = Color(0xFFE0E3EA),
        previewGray = Color(0xFFDDE1E6),
        chipBg = Color(0xFFF3F5F8),
        codeBg = Color(0xFFF6F7FA),
    )

    val DarkPalette = Palette(
        isLight = false,
        bgBlack = Color(0xFF141519),
        bubbleGray = Color(0xFF23262E),
        sessionActiveGray = Color(0xFF343844),
        bubbleBlue = Color(0xFF1E3252),
        textWhite = Color(0xFFECEEF4),
        textGray = Color(0xFF9AA0AE),
        linkBlue = Color(0xFF4C9AFF),
        surfaceWhite = Color(0xFF1E2026),
        borderLight = Color(0xFF2F333E),
        previewGray = Color(0xFF282B34),
        chipBg = Color(0xFF272A33),
        codeBg = Color(0xFF181A20),
    )

    var palette by mutableStateOf(LightPalette)
    var prefs by mutableStateOf(UiPreferences())

    val isLight: Boolean get() = palette.isLight
    val textFontSizeSp: Float get() = prefs.fontSize.toFloat().coerceIn(10f, 22f)
    val codeFontSizeSp: Float get() = prefs.codeFontSize.toFloat().coerceIn(10f, 20f)
    val terminalFontSizeSp: Float get() = prefs.terminalFontSize.toFloat().coerceIn(10f, 20f)
    val typographyStyle: String
        get() = when {
            prefs.textFontFamily.contains("serif", ignoreCase = true) &&
                !prefs.textFontFamily.contains("sans", ignoreCase = true) -> "serif"
            prefs.textFontFamily.contains("mono", ignoreCase = true) -> "mono"
            else -> "default"
        }
    val fontFamily: FontFamily
        get() = when (typographyStyle) {
            "serif" -> FontFamily.Serif
            "mono" -> FontFamily.Monospace
            else -> FontFamily.SansSerif
        }
    val letterSpacingSp: Float
        get() = when (typographyStyle) {
            "serif" -> 0.45f
            "mono" -> 0.2f
            else -> 0f
        }
    val lineHeightMultiplier: Float
        get() = when (typographyStyle) {
            "serif" -> 1.78f
            "mono" -> 1.66f
            else -> 1.62f
        }

    fun apply(uiPrefs: UiPreferences, systemDark: Boolean) {
        prefs = uiPrefs
        val useDark = when (uiPrefs.appearance) {
            "dark" -> true
            "light" -> false
            else -> systemDark
        }
        palette = if (useDark) DarkPalette else LightPalette
    }
}

internal val BgBlack: Color get() = DshTheme.palette.bgBlack
internal val BubbleGray: Color get() = DshTheme.palette.bubbleGray
internal val SessionActiveGray: Color get() = DshTheme.palette.sessionActiveGray
internal val BubbleBlue: Color get() = DshTheme.palette.bubbleBlue
internal val TextWhite: Color get() = DshTheme.palette.textWhite
internal val TextGray: Color get() = DshTheme.palette.textGray
internal val LinkBlue: Color get() = DshTheme.palette.linkBlue
internal val SurfaceWhite: Color get() = DshTheme.palette.surfaceWhite
internal val BorderLight: Color get() = DshTheme.palette.borderLight
internal val PreviewGray: Color get() = DshTheme.palette.previewGray
internal val ChipBg: Color get() = DshTheme.palette.chipBg
internal val CodeBg: Color get() = DshTheme.palette.codeBg

data class ReplicaCard(val title: String, val subtitle: String)

data class ReplicaMessage(val text: String, val isUser: Boolean, val card: ReplicaCard? = null)

internal fun initialMessages() = listOf(
    ReplicaMessage(
        text = "2 台在线，2 台离线。",
        isUser = false
    ),
)
