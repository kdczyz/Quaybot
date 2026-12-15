package com.dsh.remote.ui.screens.chat

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/**
 * 权限设置页专用的 24×24 圆润线性图标。
 *
 * 统一采用约 2.0–2.4 的粗描边、圆角端点 / 连接，并在头部、圆点、柱条与叶形上使用同色实心填充，
 * 让图标在 22dp 下依然饱满清晰。所有形状只使用一种 tint，不携带多色或渐变。
 */
internal object PermissionIcons {
    private const val STROKE = 2.05f
    private const val HEAVY = 2.25f

    private fun softIcon(
        name: String,
        vararg strokes: String,
        strokeWidth: Float = STROKE,
        fills: List<String> = emptyList(),
        evenOddFills: List<String> = emptyList(),
    ): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            strokes.forEach { pathData ->
                addPath(
                    pathData = PathParser().parsePathString(pathData).toNodes(),
                    stroke = SolidColor(Color.Black),
                    strokeLineWidth = strokeWidth,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                )
            }
            fills.forEach { pathData ->
                addPath(
                    pathData = PathParser().parsePathString(pathData).toNodes(),
                    fill = SolidColor(Color.Black),
                )
            }
            evenOddFills.forEach { pathData ->
                addPath(
                    pathData = PathParser().parsePathString(pathData).toNodes(),
                    fill = SolidColor(Color.Black),
                    pathFillType = PathFillType.EvenOdd,
                )
            }
        }.build()

    val Refresh: ImageVector by lazy {
        softIcon(
            "PermissionRefresh",
            "M21 4.5V10h-5.5",
            "M20.49 15a9 9 0 1 1-2.12-9.36L21 10",
            strokeWidth = 2.15f,
        )
    }

    val ChevronRight: ImageVector by lazy {
        softIcon("PermissionChevronRight", "M9.7 6.8 14.9 12l-5.2 5.2", strokeWidth = 2.4f)
    }

    val CheckCircle: ImageVector by lazy {
        softIcon(
            "PermissionCheckCircle",
            evenOddFills = listOf(
                "M12 2.4a9.6 9.6 0 1 0 0 19.2 9.6 9.6 0 0 0 0-19.2z " +
                    "M8.6 11.1 10.6 13.1 15.7 7.9 17.3 9.5 10.6 16.3 7 12.7z",
            ),
        )
    }

    val Circle: ImageVector by lazy {
        softIcon(
            "PermissionCircle",
            "M12 3.3a8.7 8.7 0 1 0 0 17.4 8.7 8.7 0 0 0 0-17.4z",
            strokeWidth = 2.15f,
        )
    }

    val Battery: ImageVector by lazy {
        softIcon(
            "PermissionBattery",
            "M5.5 6.8h11a3 3 0 0 1 3 3v4.4a3 3 0 0 1-3 3h-11a3 3 0 0 1-3-3V9.8a3 3 0 0 1 3-3z",
            "M21.6 10.4v3.2",
            strokeWidth = 2.05f,
            fills = listOf(
                "M12.1 8.2c.3-.6 1.2-.4 1.2.3v2.1h1.5c.7 0 1 .8.6 1.3l-3.4 4.2c-.4.5-1.2.1-1.1-.5l.3-2.1H9.7c-.7 0-1-.8-.6-1.3z",
            ),
        )
    }

    val Leaf: ImageVector by lazy {
        softIcon(
            "PermissionLeaf",
            "M18.8 4.8C19.5 12.2 15.3 18 8.2 18.6c-1.6.1-3-.2-4.2-.9C3.9 10.9 8 5.5 15.1 5c1.3-.2 2.5-.2 3.7-.2z",
            "M4.4 20.2c1.1-4 3.7-7.5 7.5-10",
            strokeWidth = 2.05f,
            fills = listOf(
                "M18.8 4.8C19.5 12.2 15.3 18 8.2 18.6c-1.6.1-3-.2-4.2-.9C3.9 10.9 8 5.5 15.1 5c1.3-.2 2.5-.2 3.7-.2z",
            ),
        )
    }

    val Accessibility: ImageVector by lazy {
        softIcon(
            "PermissionAccessibility",
            "M4.8 8.3c4.6 1.3 9.8 1.3 14.4 0",
            "M12 9.5v5.3",
            "M12 14.8 8.8 20.1",
            "M12 14.8l3.2 5.3",
            strokeWidth = HEAVY,
            fills = listOf("M12 3.1a2.05 2.05 0 1 0 0 4.1 2.05 2.05 0 0 0 0-4.1z"),
        )
    }

    val Folder: ImageVector by lazy {
        softIcon(
            "PermissionFolder",
            "M3 8.2a2.8 2.8 0 0 1 2.8-2.8h3.4c.7 0 1.3.3 1.8.8l1 1.2h6.2A2.8 2.8 0 0 1 21 10.2v6a2.8 2.8 0 0 1-2.8 2.8H5.8A2.8 2.8 0 0 1 3 16.2z",
            strokeWidth = 2.05f,
        )
    }

    val Overlay: ImageVector by lazy {
        softIcon(
            "PermissionOverlay",
            "M7 4.5h10A3.5 3.5 0 0 1 20.5 8v7a3.5 3.5 0 0 1-3.5 3.5H7A3.5 3.5 0 0 1 3.5 15V8A3.5 3.5 0 0 1 7 4.5z",
            strokeWidth = 2.05f,
            fills = listOf(
                "M11.2 11h6.6a2 2 0 0 1 2 2v2.2a2 2 0 0 1-2 2h-6.6a2 2 0 0 1-2-2V13a2 2 0 0 1 2-2z",
            ),
        )
    }

    val Bell: ImageVector by lazy {
        softIcon(
            "PermissionBell",
            "M18 9.4a6 6 0 0 0-12 0c0 5.3-2.2 5.8-2.2 7 0 .7.5 1.2 1.2 1.2h14c.7 0 1.2-.5 1.2-1.2 0-1.2-2.2-1.7-2.2-7z",
            strokeWidth = 2.05f,
            fills = listOf("M12 19.6a1.45 1.45 0 1 0 0 2.9 1.45 1.45 0 0 0 0-2.9z"),
        )
    }

    val Chart: ImageVector by lazy {
        softIcon(
            "PermissionChart",
            fills = listOf(
                "M6.5 11.5a2.2 2.2 0 0 1 2.2 2.2v4.5a2.2 2.2 0 0 1-4.4 0v-4.5a2.2 2.2 0 0 1 2.2-2.2z",
                "M12 4.5a2.3 2.3 0 0 1 2.3 2.3v11.3a2.3 2.3 0 0 1-4.6 0V6.8A2.3 2.3 0 0 1 12 4.5z",
                "M17.5 8.9a2.2 2.2 0 0 1 2.2 2.2v7.1a2.2 2.2 0 0 1-4.4 0v-7.1a2.2 2.2 0 0 1 2.2-2.2z",
            ),
        )
    }

    val Sliders: ImageVector by lazy {
        softIcon(
            "PermissionSliders",
            "M4 7.2h5",
            "M15 7.2h5",
            "M4 12h3",
            "M13 12h7",
            "M4 16.8h8",
            "M18 16.8h2",
            strokeWidth = 2.15f,
            fills = listOf(
                "M12 4.6a2.6 2.6 0 1 0 0 5.2 2.6 2.6 0 0 0 0-5.2z",
                "M10 9.4a2.6 2.6 0 1 0 0 5.2 2.6 2.6 0 0 0 0-5.2z",
                "M15 14.2a2.6 2.6 0 1 0 0 5.2 2.6 2.6 0 0 0 0-5.2z",
            ),
        )
    }

    val Install: ImageVector by lazy {
        softIcon(
            "PermissionInstall",
            "M12 4v10.4",
            "M8 10.6l4 4 4-4",
            "M4 16.6v1.7A2.7 2.7 0 0 0 6.7 21h10.6a2.7 2.7 0 0 0 2.7-2.7v-1.7",
            strokeWidth = HEAVY,
        )
    }

    val Alarm: ImageVector by lazy {
        softIcon(
            "PermissionAlarm",
            "M12 5.4a7.1 7.1 0 1 0 0 14.2 7.1 7.1 0 0 0 0-14.2z",
            "M12 9.2v3.7l2.5 1.6",
            "M5.2 5 3 7.2",
            "M18.8 5 21 7.2",
            strokeWidth = HEAVY,
        )
    }

    val Terminal: ImageVector by lazy {
        softIcon(
            "PermissionTerminal",
            "M5 5.2h14a2.7 2.7 0 0 1 2.7 2.7v8.2a2.7 2.7 0 0 1-2.7 2.7H5a2.7 2.7 0 0 1-2.7-2.7V7.9A2.7 2.7 0 0 1 5 5.2z",
            "M7 9.2 9.8 12 7 14.8",
            "M12.6 15h4.4",
            strokeWidth = 2.05f,
        )
    }
}
