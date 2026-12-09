package com.dsh.remote.ui.md

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 行内表情/图标的矢量（SVG 风格）系统。
 *
 * Bot 被要求回复里不使用 emoji；需要表达表情或图标时输出短码 `:icon(name):`。
 * 这里把短码解析出来，并用 24×24 SVG 路径画成 Compose [ImageVector]，随正文基线内联显示。
 * 所有路径都是几何描边，不依赖系统 emoji 字体，因此在任何 Android 设备上外观一致。
 */
internal enum class EmojiSvgGlyph(
    val code: String,
    val paths: List<String>,
    val fillPaths: List<String> = emptyList(),
    val tint: Color = Color(0xFF3B82F6),
) {
    WAVE(
        "wave",
        listOf(
            "M8 13V6.5a1.4 1.4 0 0 1 2.8 0V11",
            "M10.8 10.5V5.4a1.4 1.4 0 0 1 2.8 0V11",
            "M13.6 10.8V6.2a1.4 1.4 0 0 1 2.8 0V14",
            "M16.4 12V9.6a1.4 1.4 0 0 1 2.8 0V15c0 3.3-2.2 5.6-5.6 5.6h-1.2c-2 0-3.2-.9-4.4-2.6l-2.6-3.7a1.5 1.5 0 0 1 2.4-1.8L8 14",
        ),
    ),
    SMILE(
        "smile",
        listOf(
            "M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18Z",
            "M8.5 14.5c.9 1.3 2.1 2 3.5 2s2.6-.7 3.5-2",
        ),
        listOf("M8.6 9.8a1 1 0 1 0 0-.1", "M15.4 9.8a1 1 0 1 0 0-.1"),
        Color(0xFFF59E0B),
    ),
    HEART(
        "heart",
        listOf("M20.8 8.6c0 4.4-8.8 10.2-8.8 10.2S3.2 13 3.2 8.6A4.6 4.6 0 0 1 12 6.1a4.6 4.6 0 0 1 8.8 2.5Z"),
        emptyList(),
        Color(0xFFEF4444),
    ),
    FIRE(
        "fire",
        listOf(
            "M12 22c4 0 6.5-2.7 6.5-6.3 0-2.6-1.4-4.7-3.2-6.6.1 2-1 3.2-2.1 3.9.4-3-1.5-6.6-4.7-9 .6 3.4-.5 5.4-2 7.4C5.6 13 5.5 14.5 5.5 16 5.5 19.5 8 22 12 22Z",
        ),
        emptyList(),
        Color(0xFFF97316),
    ),
    THUMB_UP(
        "thumbsup",
        listOf(
            "M7 10.5 11 3a2.4 2.4 0 0 1 2.3 3.1L12.4 9H18a2 2 0 0 1 2 2.4l-1.4 7A2 2 0 0 1 16.6 20H7",
            "M7 10.5H4.5A1.5 1.5 0 0 0 3 12v6.5A1.5 1.5 0 0 0 4.5 20H7",
        ),
    ),
    OK(
        "ok",
        listOf("M20 6 9 17l-5-5"),
        emptyList(),
        Color(0xFF10B981),
    ),
    CHECK(
        "check",
        listOf("M20 6 9 17l-5-5"),
        emptyList(),
        Color(0xFF10B981),
    ),
    CROSS(
        "cross",
        listOf("M18 6 6 18", "M6 6l12 12"),
        emptyList(),
        Color(0xFFEF4444),
    ),
    STAR(
        "star",
        listOf("M12 3l2.7 5.6 6.1.9-4.4 4.3 1 6.1L12 17l-5.4 2.9 1-6.1-4.4-4.3 6.1-.9L12 3Z"),
        emptyList(),
        Color(0xFFF59E0B),
    ),
    IDEA(
        "idea",
        listOf(
            "M9 18h6",
            "M10 21h4",
            "M12 3a6 6 0 0 0-3.6 10.8c.6.5 1 1.3 1 2.2h5.2c0-.9.4-1.7 1-2.2A6 6 0 0 0 12 3Z",
        ),
        emptyList(),
        Color(0xFFEAB308),
    ),
    CLAP(
        "clap",
        listOf(
            "M9 11V6.5a1.3 1.3 0 0 1 2.6 0V10",
            "M11.6 9.5V5.2a1.3 1.3 0 0 1 2.6 0V10",
            "M14.2 9.8V6.4a1.3 1.3 0 0 1 2.6 0V13",
            "M16.8 12.5V10a1.3 1.3 0 0 1 2.6 0v5.5c0 3.2-2.2 5.5-5.5 5.5h-1c-2 0-3.3-.9-4.5-2.6L5.5 14.5a1.5 1.5 0 0 1 2.4-1.8L9 14",
        ),
    ),
    ROCKET(
        "rocket",
        listOf(
            "M14 4c3-1 5 1 4 4-1 4-4.5 7.5-8 9l-3-3c1.5-3.5 5-7 7-10Z",
            "M9 14l-3 3",
            "M6 17c-1.5 0-2.5 1-2.5 2.5C5 19.5 6 18.5 7.5 18.5",
        ),
        emptyList(),
        Color(0xFF8B5CF6),
    ),
    WARNING(
        "warning",
        listOf("M12 3 2.5 20h19L12 3Z", "M12 9v5", "M12 17.2v.1"),
        emptyList(),
        Color(0xFFF59E0B),
    ),
}

internal object EmojiSvgIcons {
    private val byCode: Map<String, EmojiSvgGlyph> = EmojiSvgGlyph.entries.associateBy { it.code }

    /** 短码是否受支持。 */
    fun has(code: String): Boolean = byCode.containsKey(code.lowercase())

    /** 把所有受支持的 `:icon(name):` 短码按出现顺序去重返回。 */
    fun presentCodes(text: String): List<String> =
        Regex(":icon\\(([a-zA-Z0-9_+-]+)\\):")
            .findAll(text)
            .map { it.groupValues[1].lowercase() }
            .filter { byCode.containsKey(it) }
            .distinct()
            .toList()

    fun glyph(code: String): EmojiSvgGlyph? = byCode[code.lowercase()]

    fun imageVector(code: String): ImageVector? {
        val g = glyph(code) ?: return null
        val builder = ImageVector.Builder(
            name = "emoji_svg_${g.code}",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        )
        for (d in g.paths) {
            builder.addPath(
                pathData = PathParser().parsePathString(d).toNodes(),
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
        for (d in g.fillPaths) {
            builder.addPath(
                pathData = PathParser().parsePathString(d).toNodes(),
                fill = SolidColor(Color.White),
            )
        }
        return builder.build()
    }
}

/** 单个行内矢量图标，尺寸随正文字号缩放，颜色由语义决定。 */
@Composable
internal fun EmojiSvgInlineIcon(
    code: String,
    fontSize: TextUnit,
) {
    val vector = EmojiSvgIcons.imageVector(code) ?: return
    val tint = EmojiSvgIcons.glyph(code)?.tint ?: Color(0xFF3B82F6)
    val sizeDp = (if (fontSize.isSp) fontSize.value else 14f) * 1.15f
    Icon(
        imageVector = vector,
        contentDescription = code,
        tint = tint,
        modifier = Modifier.size(sizeDp.dp),
    )
}

/** 生成一个供 BasicText.inlineContent 使用的占位符 id。 */
internal fun emojiSvgContentId(code: String): String = "emoji_svg:$code"
