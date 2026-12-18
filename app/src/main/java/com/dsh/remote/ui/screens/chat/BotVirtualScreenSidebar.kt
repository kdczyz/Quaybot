package com.dsh.remote.ui.screens.chat

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.view.KeyEvent as AndroidKeyEvent
import android.view.WindowManager
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardHide
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.dsh.remote.gateway.BotModeModels
import com.dsh.remote.gateway.Dsh1
import com.dsh.remote.gateway.TerminalWsCallbacks
import androidx.compose.runtime.snapshotFlow
import com.dsh.remote.ui.screens.LocalSidebarMoving
import com.dsh.remote.ui.screens.LocalSidebarPresence
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.abs
import kotlin.math.hypot
import androidx.compose.foundation.border
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 虚拟屏缩放与镜头边缘跟随数学模型（Windows App 风格）：
 * - 画面按原始宽高比等比缩放完整显示，绝不拉伸变形；
 * - 画面之外的空余区域由黑色背景补齐，整个手机屏仍然被铺满（黑边填充）；
 * - 当 zoom > 1f 时画面放大，移动鼠标指针靠近视口边缘（默认 16% 安全区）时，
 *   镜头自动跟随鼠标平移，保证指针始终处于视野安全区且画面不越界留白。
 */
internal object VirtualScreenCameraMath {
    const val MIN_ZOOM = 1f
    const val MAX_ZOOM = 4f
    const val DEFAULT_EDGE_MARGIN_FRACTION = 0.16f

    data class ViewportMetrics(
        val drawWidth: Float,
        val drawHeight: Float,
        val left: Float,
        val top: Float,
        val maxPanX: Float,
        val maxPanY: Float,
    )

    fun computeMetrics(
        viewportW: Float,
        viewportH: Float,
        screenW: Int,
        screenH: Int,
        zoom: Float,
        panX: Float,
        panY: Float,
    ): ViewportMetrics {
        val vw = viewportW.coerceAtLeast(1f)
        val vh = viewportH.coerceAtLeast(1f)
        val sw = screenW.coerceAtLeast(1).toFloat()
        val sh = screenH.coerceAtLeast(1).toFloat()
        val z = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        // 等比适配：宽度和高度用同一缩放系数，保证画面不变形。
        // 未覆盖的空余部分由外层黑色背景补齐（黑边填充），整个手机屏依旧铺满。
        val baseScale = minOf(vw / sw, vh / sh)
        val drawW = sw * baseScale * z
        val drawH = sh * baseScale * z
        val maxPanX = ((drawW - vw) / 2f).coerceAtLeast(0f)
        val maxPanY = ((drawH - vh) / 2f).coerceAtLeast(0f)
        val clampedX = panX.coerceIn(-maxPanX, maxPanX)
        val clampedY = panY.coerceIn(-maxPanY, maxPanY)
        val left = (vw - drawW) / 2f + clampedX
        val top = (vh - drawH) / 2f + clampedY
        return ViewportMetrics(
            drawWidth = drawW,
            drawHeight = drawH,
            left = left,
            top = top,
            maxPanX = maxPanX,
            maxPanY = maxPanY,
        )
    }

    fun clampPan(
        viewportW: Float,
        viewportH: Float,
        screenW: Int,
        screenH: Int,
        zoom: Float,
        panX: Float,
        panY: Float,
    ): Pair<Float, Float> {
        val m = computeMetrics(viewportW, viewportH, screenW, screenH, zoom, panX, panY)
        return panX.coerceIn(-m.maxPanX, m.maxPanX) to panY.coerceIn(-m.maxPanY, m.maxPanY)
    }

    fun cursorToViewport(
        metrics: ViewportMetrics,
        screenW: Int,
        screenH: Int,
        cursorX: Float,
        cursorY: Float,
    ): Offset {
        val sw = screenW.coerceAtLeast(1).toFloat()
        val sh = screenH.coerceAtLeast(1).toFloat()
        val vx = metrics.left + (cursorX / sw) * metrics.drawWidth
        val vy = metrics.top + (cursorY / sh) * metrics.drawHeight
        return Offset(vx, vy)
    }

    /** 视口坐标 → 远端屏幕坐标（触控模式直触用），结果钳制在远端屏幕范围内。 */
    fun viewportToCursor(
        metrics: ViewportMetrics,
        screenW: Int,
        screenH: Int,
        viewportX: Float,
        viewportY: Float,
    ): Offset {
        val sw = screenW.coerceAtLeast(1).toFloat()
        val sh = screenH.coerceAtLeast(1).toFloat()
        val drawW = metrics.drawWidth.coerceAtLeast(1f)
        val drawH = metrics.drawHeight.coerceAtLeast(1f)
        val rx = ((viewportX - metrics.left) / drawW) * sw
        val ry = ((viewportY - metrics.top) / drawH) * sh
        return Offset(
            rx.coerceIn(0f, (sw - 1f).coerceAtLeast(0f)),
            ry.coerceIn(0f, (sh - 1f).coerceAtLeast(0f)),
        )
    }

    /** 视口坐标是否落在远端画面内（黑边区域不触发触控）。 */
    fun isInsideContent(metrics: ViewportMetrics, viewportX: Float, viewportY: Float): Boolean {
        val right = metrics.left + metrics.drawWidth
        val bottom = metrics.top + metrics.drawHeight
        return viewportX >= metrics.left && viewportX <= right &&
            viewportY >= metrics.top && viewportY <= bottom
    }

    /**
     * 当画面放大（zoom > 1）且鼠标指针进入视口边缘安全区时，平滑推镜头跟随鼠标。
     */
    fun followCursorEdgePan(
        viewportW: Float,
        viewportH: Float,
        screenW: Int,
        screenH: Int,
        zoom: Float,
        panX: Float,
        panY: Float,
        cursorX: Float,
        cursorY: Float,
        marginFraction: Float = DEFAULT_EDGE_MARGIN_FRACTION,
    ): Pair<Float, Float> {
        val m = computeMetrics(viewportW, viewportH, screenW, screenH, zoom, panX, panY)
        if (m.maxPanX <= 0f && m.maxPanY <= 0f) return 0f to 0f

        val vw = viewportW.coerceAtLeast(1f)
        val vh = viewportH.coerceAtLeast(1f)
        val marginX = (vw * marginFraction).coerceIn(24f, vw * 0.35f)
        val marginY = (vh * marginFraction).coerceIn(24f, vh * 0.35f)
        val pos = cursorToViewport(m, screenW, screenH, cursorX, cursorY)

        var nextPanX = panX.coerceIn(-m.maxPanX, m.maxPanX)
        var nextPanY = panY.coerceIn(-m.maxPanY, m.maxPanY)

        if (m.maxPanX > 0f) {
            if (pos.x < marginX) {
                nextPanX += (marginX - pos.x)
            } else if (pos.x > vw - marginX) {
                nextPanX -= (pos.x - (vw - marginX))
            }
            nextPanX = nextPanX.coerceIn(-m.maxPanX, m.maxPanX)
        }
        if (m.maxPanY > 0f) {
            if (pos.y < marginY) {
                nextPanY += (marginY - pos.y)
            } else if (pos.y > vh - marginY) {
                nextPanY -= (pos.y - (vh - marginY))
            }
            nextPanY = nextPanY.coerceIn(-m.maxPanY, m.maxPanY)
        }
        return nextPanX to nextPanY
    }
}

/**
 * 摄像头挖孔避让数学（纯函数，便于单测）。
 *
 * 全面屏手机的前置摄像头可能是居中打孔 / 右上角打孔 / 左上角打孔 / 刘海。全屏虚拟屏是
 * edge-to-edge 的，顶部 HUD 控制条会压到摄像头。本对象根据系统 WindowInsets 上报的
 * cutout 区域，给出控制条应该放在哪一侧、让开多少内边距。
 */
internal data class ScreenCutout(
    val left: Int = 0,
    val top: Int = 0,
    val right: Int = 0,
    val bottom: Int = 0,
) {
    val isPresent: Boolean get() = left > 0 || top > 0 || right > 0 || bottom > 0
    val widthPx: Int get() = (right - left).coerceAtLeast(0)
    val heightPx: Int get() = (bottom - top).coerceAtLeast(0)
}

internal object CutoutAvoidance {

    enum class HudSide { LEFT, CENTER, RIGHT }

    /**
     * 依据挖孔相对屏幕中线的位置，决定竖屏顶部控制条整体停靠在哪一侧：
     * - 挖孔在左侧 1/3：控制条靠右；
     * - 挖孔在右侧 1/3：控制条靠左；
     * - 居中打孔或刘海（覆盖中线）：保持居中，但整体下移到挖孔下方（见 [topOffsetPx]）。
     */
    fun chooseHudSide(screenWidth: Int, cutout: ScreenCutout): HudSide {
        val w = screenWidth.coerceAtLeast(1)
        if (!cutout.isPresent || cutout.widthPx <= 0) return HudSide.CENTER
        val cutoutCenter = (cutout.left + cutout.right) / 2f
        val leftThird = w / 3f
        val rightThird = w * 2f / 3f
        return when {
            cutoutCenter < leftThird -> HudSide.RIGHT
            cutoutCenter > rightThird -> HudSide.LEFT
            else -> HudSide.CENTER
        }
    }

    /**
     * 居中挖孔 / 刘海时，控制条顶部应下沉多少像素，才能完全让开摄像头。
     * 侧边挖孔时返回 0（靠 [chooseHudSide] 横向避让）。
     * [cutoutTopInset] 传系统状态栏高度之类已计入的基准，保证不重复叠加。
     */
    fun topOffsetPx(screenWidth: Int, cutout: ScreenCutout, cutoutTopInset: Int = 0): Int {
        val side = chooseHudSide(screenWidth, cutout)
        if (side != HudSide.CENTER || !cutout.isPresent) return 0
        // 居中挖孔：下沉到挖孔底边 + 8px 间隙；减去已计入的基准，避免重复。
        val target = cutout.bottom + GAP_PX
        return (target - cutoutTopInset).coerceAtLeast(0)
    }

    /**
     * 角部挖孔时控制条横向需要额外让出的内边距（返回 startPx / endPx）：
     * - 挖孔在左（HUD 靠右）：加大 start 内边距，把内容从左侧摄像头推开；
     * - 挖孔在右（HUD 靠左）：加大 end 内边距；
     * - 居中：两侧都为 0，交给 [topOffsetPx] 下沉处理。
     * 对横屏左侧竖排工具轨，只需取返回的 startPx。
     */
    fun horizontalAvoidPx(screenWidth: Int, cutout: ScreenCutout): Pair<Int, Int> {
        val side = chooseHudSide(screenWidth, cutout)
        if (!cutout.isPresent || cutout.widthPx <= 0) return 0 to 0
        val avoid = cutout.widthPx + GAP_PX
        return when (side) {
            HudSide.RIGHT -> avoid to 0
            HudSide.LEFT -> 0 to avoid
            HudSide.CENTER -> 0 to 0
        }
    }

    /**
     * 全屏 HUD 避让安全区（横竖屏通用，纯像素计算）：
     * - 竖屏隐藏状态栏后 `statusBarTop` 会归零，此时必须以系统 `displayCutout` 安全内边距与挖孔底边为下限，
     *   保证顶部按钮条始终落在摄像头挖孔下方；
     * - 横屏时（无论正向横屏摄像头在左，还是反向横屏摄像头在右），同步结合 `safeInsetLeft/Right` 与
     *   `boundingRects`，保证左侧竖排工具轨及底部快捷条彻底避让摄像头挖孔与屏幕圆角。
     */
    data class FullscreenHudInsetsPx(
        val start: Int,
        val top: Int,
        val end: Int,
        val bottom: Int,
    )

    fun resolveFullscreenHudInsetsPx(
        screenWidth: Int,
        screenHeight: Int,
        safeInsetLeft: Int,
        safeInsetTop: Int,
        safeInsetRight: Int,
        safeInsetBottom: Int,
        statusBarTop: Int = 0,
        boundingRects: List<ScreenCutout> = emptyList(),
        gapPx: Int = GAP_PX,
    ): FullscreenHudInsetsPx {
        val w = screenWidth.coerceAtLeast(1)
        val h = screenHeight.coerceAtLeast(1)
        var maxTop = maxOf(safeInsetTop.coerceAtLeast(0), statusBarTop.coerceAtLeast(0))
        var maxLeft = safeInsetLeft.coerceAtLeast(0)
        var maxRight = safeInsetRight.coerceAtLeast(0)
        var maxBottom = safeInsetBottom.coerceAtLeast(0)
        for (rect in boundingRects) {
            if (!rect.isPresent) continue
            // 顶部边缘挖孔（竖屏打孔/刘海）
            if (rect.top <= h / 4 && rect.bottom > 0 && rect.bottom <= h / 3) {
                maxTop = maxOf(maxTop, rect.bottom)
            }
            // 左侧边缘挖孔（横屏 90° 摄像头在左）
            if (rect.left <= w / 4 && rect.right > 0 && rect.right <= w / 3) {
                maxLeft = maxOf(maxLeft, rect.right)
            }
            // 右侧边缘挖孔（反向横屏 270° 摄像头在右）
            if (rect.right >= w * 3 / 4 && rect.left < w && (w - rect.left) <= w / 3) {
                maxRight = maxOf(maxRight, (w - rect.left).coerceAtLeast(0))
            }
            // 底部边缘挖孔
            if (rect.bottom >= h * 3 / 4 && rect.top < h && (h - rect.top) <= h / 3) {
                maxBottom = maxOf(maxBottom, (h - rect.top).coerceAtLeast(0))
            }
        }
        val g = gapPx.coerceAtLeast(0)
        return FullscreenHudInsetsPx(
            start = if (maxLeft > 0) maxLeft + g else g,
            top = if (maxTop > 0) maxTop + g else g,
            end = if (maxRight > 0) maxRight + g else g,
            bottom = if (maxBottom > 0) maxBottom + g else g,
        )
    }

    private const val GAP_PX = 8
}

/**
 * 根级全屏浮层宿主控制器（挂载在 MainActivity 根 Box，共享 edge-to-edge 物理全屏窗口）。
 *
 * 为什么不用 Compose Dialog：Android 11~15 部分 OEM 系统上 Dialog 独立窗口会被状态栏/导航栏/挖孔
 * 强行 inset，导致横竖屏全屏虚拟屏四周露白边。挂在 Activity 根级 Box 直接绘制到物理屏幕四边，
 * 配合隐藏系统栏 + LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS，才能 100% 用纯黑边铺满整块屏幕。
 */
internal class FullscreenOverlayController {
    var content by mutableStateOf<(@Composable () -> Unit)?>(null)
}

internal val LocalFullscreenOverlayController = staticCompositionLocalOf<FullscreenOverlayController?> { null }

internal enum class FullscreenGestureMode {
    NONE,
    IGNORED,
    MOVE_CURSOR,
    LONG_PRESS_READY,
    DRAGGING,
    TOUCH_DRAGGING,
    TOUCH_LONG_PRESS_CONSUMED,
    TWO_FINGER_DECIDING,
    TWO_FINGER_SCROLL,
    TWO_FINGER_ZOOM,
}

/**
 * 全屏虚拟屏操作模式：
 * - [TOUCH]：屏幕直触（默认）——手指落点直接映射为远端坐标；
 * - [POINTER]：触控板式虚拟指针。
 */
internal enum class VirtualScreenInputMode(val storageValue: String) {
    TOUCH("touch"),
    POINTER("pointer");

    companion object {
        fun fromStorage(raw: String?): VirtualScreenInputMode =
            entries.firstOrNull { it.storageValue == raw } ?: TOUCH
    }
}

/** 每个 Bot 独立保存虚拟屏操作模式，默认触控模式，跨会话/重启永久保留。 */
internal object VirtualScreenInputModeStore {
    private const val PREFS = "dsh_virtual_screen_input_mode"
    private const val KEY_PREFIX = "bot_"

    internal fun prefsKey(botId: String): String = "$KEY_PREFIX$botId"

    fun load(context: Context, botId: String): VirtualScreenInputMode {
        val sp = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return VirtualScreenInputMode.fromStorage(sp.getString(prefsKey(botId), null))
    }

    fun save(context: Context, botId: String, mode: VirtualScreenInputMode) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(prefsKey(botId), mode.storageValue).apply()
    }
}

/** 虚拟指针移动灵敏度：沿用原有缩放自适应曲线，整体降为 0.5 倍速度。 */
internal fun virtualPointerSensitivity(zoom: Float): Float {
    val base = (1.45f / sqrt(zoom.coerceAtLeast(0.01f))).coerceIn(0.65f, 1.55f)
    return base * 0.5f
}

internal enum class TwoFingerGestureKind {
    PENDING,
    ZOOM,
    SCROLL,
}

/**
 * 双指意图判定（纯函数，便于单测）：
 * - 未接管时只允许缩放画面；
 * - 触控模式下并排上下滑的指距变化远小于整体位移 → 滚动，捏合时指距变化占主导 → 缩放；
 * - 虚拟指针模式沿用原有阈值。
 */
internal fun decideTwoFingerGesture(
    touchMode: Boolean,
    takenOver: Boolean,
    spanDiff: Float,
    spanRatio: Float,
    verticalMove: Float,
): TwoFingerGestureKind {
    val zoomIntent = if (touchMode) {
        spanDiff > 24f && spanDiff > verticalMove * 1.5f
    } else {
        spanDiff > 22f || spanRatio > 0.08f
    }
    return when {
        !takenOver -> TwoFingerGestureKind.ZOOM
        zoomIntent -> TwoFingerGestureKind.ZOOM
        verticalMove > (if (touchMode) 16f else 18f) -> TwoFingerGestureKind.SCROLL
        else -> TwoFingerGestureKind.PENDING
    }
}

internal enum class PointerVisualState {
    IDLE,
    LEFT_CLICK,
    RIGHT_CLICK,
    LONG_PRESS_READY,
    DRAGGING,
}

/**
 * BOT 模式右侧边栏的专属配色：取 BOT 形象主体色作为色相来源，
 * 再拉开明度差（浅色模式用浅色同色系、深色模式用深色同色系），
 * 保证侧边栏与 BOT 形象属于同一色系、同时能明显区分开形象与背景。
 */
internal data class BotSidebarPalette(
    val accent: Color,
    val backgroundTop: Color,
    val backgroundBottom: Color,
    val surface: Color,
    val chip: Color,
    val border: Color,
    val screenBorder: Color,
)

private fun parseBotTintHex(hex: String, fallback: Color): Color {
    val clean = hex.trim().removePrefix("#")
    val expanded = when (clean.length) {
        3 -> clean.map { "$it$it" }.joinToString("")
        6 -> clean
        else -> return fallback
    }
    return runCatching { Color(("FF$expanded").toLong(16)) }.getOrDefault(fallback)
}

private fun mixBotTint(a: Color, b: Color, t: Float): Color {
    val x = t.coerceIn(0f, 1f)
    return Color(
        red = a.red + (b.red - a.red) * x,
        green = a.green + (b.green - a.green) * x,
        blue = a.blue + (b.blue - a.blue) * x,
        alpha = 1f,
    )
}

private fun colorLuminance(c: Color): Float = 0.2126f * c.red + 0.7152f * c.green + 0.0722f * c.blue

/** 纯函数：按 BOT 形象色与深浅主题推导侧边栏配色，便于单测验证「同色系且可区分」。 */
internal fun deriveBotSidebarPalette(avatarColorHex: String, isLight: Boolean): BotSidebarPalette {
    val defaultAccent = if (isLight) Color(0xFF0A7CFF) else Color(0xFF4C9AFF)
    val accent = parseBotTintHex(avatarColorHex, defaultAccent)
    val lum = colorLuminance(accent)
    return if (isLight) {
        // 浅色主题：同色系浅底；形象本身很浅（白/瓷白）时压深背景，避免白形象融进白背景。
        val base = if (lum > 0.78f) {
            val deepened = mixBotTint(accent, Color(0xFF4A4640), 0.34f)
            mixBotTint(deepened, Color.White, 0.30f)
        } else {
            mixBotTint(accent, Color.White, 0.84f)
        }
        val bgTop = if (lum > 0.78f) base else mixBotTint(base, Color.White, 0.35f)
        val bgBottom = if (lum > 0.78f) mixBotTint(base, Color(0xFF4A4640), 0.04f) else mixBotTint(accent, Color.White, 0.78f)
        BotSidebarPalette(
            accent = accent,
            backgroundTop = bgTop,
            backgroundBottom = bgBottom,
            surface = mixBotTint(accent, Color.White, 0.95f),
            chip = mixBotTint(accent, Color.White, 0.89f),
            border = mixBotTint(accent, Color.White, 0.58f).copy(alpha = 0.55f),
            screenBorder = mixBotTint(accent, Color.White, 0.58f),
        )
    } else {
        // 深色主题：同色系深底（参考图里黄形象 + 暖棕底）；形象本身很暗（黑曜石）时抬亮背景，
        // 避免深色形象贴在同样深色的背景上看不清轮廓。
        val baseDark = Color(0xFF000000)
        val bgTop: Color
        val bgBottom: Color
        if (lum < 0.16f) {
            val lifted = mixBotTint(Color(0xFF4C505C), accent, 0.28f)
            bgTop = lifted
            bgBottom = mixBotTint(lifted, Color.Black, 0.12f)
        } else {
            bgTop = mixBotTint(baseDark, accent, 0.20f)
            bgBottom = mixBotTint(baseDark, accent, 0.13f)
        }
        BotSidebarPalette(
            accent = accent,
            backgroundTop = bgTop,
            backgroundBottom = bgBottom,
            surface = mixBotTint(bgTop, Color.White, 0.06f),
            chip = mixBotTint(bgTop, Color.White, 0.105f),
            border = accent.copy(alpha = 0.26f),
            screenBorder = mixBotTint(bgBottom, Color.White, 0.16f),
        )
    }
}

/** 侧边栏主操作按钮文案：虚拟屏运行中显示「停止」，未运行时显示「启动」。 */
internal fun botSidebarPrimaryActionLabel(isScreenRunning: Boolean): String =
    if (isScreenRunning) "停止" else "启动"

/** 判断退出虚拟屏全屏时是否需要自动发送交还控制权指令（纯函数，便于单测）。 */
internal fun shouldReleaseTakeoverOnFullscreenExit(
    localTakenOver: Boolean,
    serverTakenOver: Boolean,
    alreadyReleased: Boolean,
    userManuallyReleased: Boolean,
): Boolean = !alreadyReleased && !userManuallyReleased && (localTakenOver || serverTakenOver)

/**
 * BOT 模式右侧边栏（参考移动端个人主页结构重构）：
 * 1. 顶部居中展示 BOT 形象、名字与在线状态（右上角保留产物入口与刷新）
 * 2. 虚拟屏幕预览（未启动可点击启动，运行中可点击进入全屏）
 * 3. 「终端」「启动 / 停止」操作行：虚拟屏运行中时启动切换为停止
 * 4. 主机信息三宫格（CPU / 内存 / 磁盘）与运行时长，对应参考图的「邮件 / 电话 / 支付」栏位
 */
@Composable
internal fun BotVirtualScreenSidebar(
    modifier: Modifier = Modifier,
    bot: BotModeModels.BotInfo?,
    screen: BotModeModels.BotScreenStatus?,
    screenGateway: BotModeModels.BotScreenGatewayInfo,
    onFetchGatewaySystemStats: (suspend () -> Result<DeviceSystemStats>)? = null,
    onPingGateway: (suspend () -> Long?)? = null,
    routines: List<BotModeModels.BotRoutine> = emptyList(),
    screenFiles: List<BotModeModels.BotScreenFile> = emptyList(),
    screenHelps: List<BotModeModels.BotScreenHelp> = emptyList(),
    approvals: List<BotModeModels.BotApproval> = emptyList(),
    actionBusy: Boolean,
    errorMessage: String?,
    fetchPreview: suspend (botId: String, cached: Boolean) -> Result<BotModeModels.BotScreenPreviewFrame>,
    // 虚拟屏脏块增量流；提供时画面优先走它，连不上才回退 [fetchPreview] 整帧轮询。
    openTileStream: (suspend (botId: String) -> okhttp3.Response?)? = null,
    // 虚拟屏 WebSocket 双向流（画面下行 + 输入上行同一连接）；优先级最高，最跟手。
    openScreenWs: ((botId: String, onFrame: (com.dsh.remote.gateway.Dsh1.Frame) -> Unit, onState: (Boolean) -> Unit, onError: (String) -> Unit) -> Boolean)? = null,
    onCloseScreenWs: () -> Unit = {},
    // Bot 工作区终端：直接连接宿主 PTY 的 WebSocket 文本流，不经过虚拟屏画面流。
    terminalStart: (suspend (String, Int, Int) -> Result<BotModeModels.BotTerminalSession>)? = null,
    terminalStop: (String, String?) -> Unit = { _, _ -> },
    openTerminalWs: ((String, String, Int, Int, TerminalWsCallbacks) -> Boolean)? = null,
    closeTerminalWs: () -> Unit = {},
    sendTerminalInput: (String) -> Boolean = { false },
    sendTerminalResize: (Int, Int) -> Boolean = { _, _ -> false },
    onTerminalOpenChange: (Boolean) -> Unit = {},
    onStartScreen: (String) -> Unit,
    onStopScreen: (String) -> Unit = {},
    onFreezeScreen: (String) -> Unit = {},
    onThawScreen: (String) -> Unit = {},
    onTakeoverScreen: (String) -> Unit,
    onReleaseScreen: (String) -> Unit,
    onBrakeScreen: (String) -> Unit,
    onSendScreenInput: (String, JsonObject) -> Unit,
    onRefreshFiles: (String) -> Unit = {},
    onPickUploadFile: (String) -> Unit = {},
    onDownloadFile: (String, String) -> Unit = { _, _ -> },
    onDeleteFile: (String, String) -> Unit = { _, _ -> },
    onSaveRoutine: (botId: String, name: String, cron: String, prompt: String) -> Unit = { _, _, _, _ -> },
    onToggleRoutine: (routineId: String, enabled: Boolean) -> Unit = { _, _ -> },
    onRunRoutine: (routineId: String) -> Unit = {},
    onDeleteRoutine: (routineId: String) -> Unit = {},
    onDecideScreenHelp: (helpId: String, decision: String, note: String) -> Unit = { _, _, _ -> },
    onDecideApproval: (approvalId: String, decision: String) -> Unit = { _, _ -> },
    onRefreshBotMode: () -> Unit,
    autoOpenFullscreen: Boolean = false,
    onConsumedAutoFullscreen: () -> Unit = {},
    artifacts: List<BotModeModels.BotArtifact> = emptyList(),
    artifactsLoading: Boolean = false,
    artifactsError: String? = null,
    artifactBusyId: String? = null,
    onRefreshArtifacts: (botId: String?, roomId: String?) -> Unit = { _, _ -> },
    onDownloadArtifact: (BotModeModels.BotArtifact) -> Unit = {},
    onLoadArtifactPreview: suspend (artifactId: String, botId: String?) -> Result<BotModeModels.DownloadedArtifact> = { _, _ ->
        Result.failure(IllegalStateException("未连接网关"))
    },
    onDownloadArtifactsBundle: (ids: List<String>, botId: String?, roomId: String?, filename: String) -> Unit = { _, _, _, _ -> },
    onPickUploadArtifact: (botId: String, roomId: String?) -> Unit = { _, _ -> },
    onDeleteArtifact: (artifactId: String, botId: String?) -> Unit = { _, _ -> },
    downloadTasks: Map<String, com.dsh.remote.download.DownloadTaskState> = emptyMap(),
    onOpenDownloaded: (String) -> Unit = {},
    onCancelDownload: (String) -> Unit = {},
    // 网关主目录远程文件传输（对接 dsh-quay-bot `/botmode/api/home-files/*`）
    onListHomeFiles: suspend (String) -> Result<BotModeModels.HomeFilesListing> = {
        Result.failure(IllegalStateException("未连接网关"))
    },
    onFetchHomeFilesConfig: suspend () -> Result<BotModeModels.HomeFilesAccessConfig> = {
        Result.failure(IllegalStateException("未连接网关"))
    },
    onSaveHomeFilesConfig: suspend (Boolean, Boolean, List<String>) -> Result<BotModeModels.HomeFilesAccessConfig> = { _, _, _ ->
        Result.failure(IllegalStateException("未连接网关"))
    },
    onPreviewHomeFile: suspend (String) -> Result<BotModeModels.DownloadedHomeFile> = {
        Result.failure(IllegalStateException("未连接网关"))
    },
    onDownloadHomeFile: (BotModeModels.HomeFileEntry) -> Unit = {},
    onDownloadHomeFolderZip: (path: String, displayName: String) -> Unit = { _, _ -> },
    onOpenDownloadDirectory: () -> Unit = {},
    onHomeFilesOpenChange: (Boolean) -> Unit = {},
    // 虚拟屏画质档位（high / balanced / low）：网关侧全局设置，与 dsh 端设置面板是同一份值
    screenQuality: String = "high",
    onSetScreenQuality: (String) -> Unit = {},
    // 虚拟屏帧率上限（60 / 30 / 15）：同为网关全局设置，切换后推流侧即时生效
    screenFrameRate: Int = 30,
    onSetScreenFrameRate: (Int) -> Unit = {},
    // Windows WSL2 镜像测速与一键启用状态（macOS MicroVM 不展示测速模块）
    mirrorProbing: Boolean = false,
    vmSetupBusy: Boolean = false,
    onProbeMirrors: () -> Unit = {},
    onSetupVm: () -> Unit = {},
    // 本机 Android 自托管 DSH 模式下启用 QuayBot 应用内原生 Chromium Bot 浏览器
    isNativeAndroidBrowser: Boolean = false,
    obtainNativeBrowser: ((String) -> com.dsh.remote.botscreen.BotBrowserController?)? = null,
) {
    val sidebarMotion = LocalSidebarMoving.current
    val sidebarPresence = LocalSidebarPresence.current
    val scope = rememberCoroutineScope()
    val sidebarIsLight = DshTheme.isLight
    val sidebarAvatarColor = remember(bot?.id, bot?.color, bot?.avatar) {
        bot?.effectiveAvatarPrefs()?.color ?: bot?.color ?: "#2563EB"
    }
    val sidebarPalette = remember(sidebarAvatarColor, sidebarIsLight) {
        deriveBotSidebarPalette(sidebarAvatarColor, sidebarIsLight)
    }

    var previewBitmap by remember(bot?.id) { mutableStateOf<ImageBitmap?>(null) }
    /** 当前实际使用的画面通道，显示在「更多」菜单：设置是否生效，先看走的是哪条通道 */
    var streamDiag by remember(bot?.id) { mutableStateOf("未连接") }
    var streamNonce by remember(bot?.id) { mutableIntStateOf(0) }
    var screenWidth by remember(bot?.id) { mutableIntStateOf(1280) }
    var screenHeight by remember(bot?.id) { mutableIntStateOf(720) }
    var pointerX by remember(bot?.id) { mutableStateOf<Int?>(null) }
    var pointerY by remember(bot?.id) { mutableStateOf<Int?>(null) }
    var localCursorX by remember(bot?.id) { mutableFloatStateOf(640f) }
    var localCursorY by remember(bot?.id) { mutableFloatStateOf(360f) }
    var lastCursorMoveMs by remember(bot?.id) { mutableStateOf(0L) }
    var refreshNonce by remember { mutableIntStateOf(0) }
    var fullscreenOpen by remember(bot?.id) { mutableStateOf(false) }
    var terminalOpen by remember(bot?.id) { mutableStateOf(false) }
    var homeFilesOpen by remember(bot?.id) { mutableStateOf(false) }
    var artifactsSheetOpen by remember(bot?.id) { mutableStateOf(false) }
    // 实时帧率：最近 1 秒内到达的画面帧
    var streamFps by remember(bot?.id) { mutableIntStateOf(0) }
    // 到网关的往返延迟（用网关系统信息请求的实测耗时，每 2.5s 刷新一次）
    var gatewayLatencyMs by remember(bot?.id) { mutableStateOf<Long?>(null) }
    val frameArrivalMs = remember(bot?.id) { java.util.ArrayDeque<Long>() }

    var gatewayStats by remember(onFetchGatewaySystemStats) { mutableStateOf<DeviceSystemStats?>(null) }
    var gatewayStatsError by remember(onFetchGatewaySystemStats) { mutableStateOf<String?>(null) }

    LaunchedEffect(onFetchGatewaySystemStats, sidebarMotion, sidebarPresence, refreshNonce, terminalOpen, homeFilesOpen) {
        if (onFetchGatewaySystemStats == null) {
            gatewayStats = null
            gatewayStatsError = null
            return@LaunchedEffect
        }
        while (isActive) {
            if (!sidebarMotion.moving && sidebarPresence.rightVisible && !terminalOpen && !homeFilesOpen) {
                val startedNs = System.nanoTime()
                onFetchGatewaySystemStats()
                    .onSuccess { stats ->
                        gatewayStats = stats
                        gatewayStatsError = null
                    }
                    .onFailure { err ->
                        gatewayStatsError = err.message ?: "网关系统信息获取失败"
                    }
                // 到网关延迟：用缓存预览请求实测往返耗时（3080 反代上 /healthz 不存在，/api/screens 需完整鉴权链路）
                val probeBotId = bot?.id.orEmpty()
                if (probeBotId.isNotEmpty()) {
                    val rttNs = System.nanoTime()
                    runCatching { fetchPreview(probeBotId, true) }
                        .onSuccess {
                            gatewayLatencyMs = ((System.nanoTime() - rttNs) / 1_000_000L).coerceAtLeast(0L)
                        }
                        .onFailure { gatewayLatencyMs = null }
                }
            }
            delay(2_500L)
        }
    }

    val screenState = screen?.state ?: "STOPPED"
    // screen 状态请求失败或还没回来时（screen == null），退回 bot 自身的 running 标记，
    // 否则 LaunchedEffect 会直接 return，画面永久停在「正在获取画面…」。
    val isRunning = if (screen != null) screen.isRunning else (bot?.running == true)
    val isFrozen = screen?.isFrozen == true
    val provisioningActive = screenGateway.vmProvisioning?.isActive == true

    // Windows WSL2 首次拉取镜像或启动网关期间自动高频刷新，实时显示下载百分比进度
    LaunchedEffect(screenGateway.starting, provisioningActive, vmSetupBusy, sidebarPresence) {
        if (!screenGateway.starting && !provisioningActive && !vmSetupBusy) return@LaunchedEffect
        while (isActive) {
            delay(1_000L)
            if (sidebarPresence.rightVisible) onRefreshBotMode()
        }
    }

    LaunchedEffect(autoOpenFullscreen, bot?.id) {
        if (autoOpenFullscreen && bot != null) {
            onConsumedAutoFullscreen()
            if (!isRunning) onStartScreen(bot.id)
            fullscreenOpen = true
        }
    }

    // Bot 切换 / 组件离开时关闭 WS 流，避免泄漏与旧流继续回帧。
    DisposableEffect(bot?.id) {
        onDispose {
            onCloseScreenWs()
            onTerminalOpenChange(false)
            onHomeFilesOpenChange(false)
        }
    }

    LaunchedEffect(terminalOpen) {
        onTerminalOpenChange(terminalOpen)
    }

    LaunchedEffect(homeFilesOpen) {
        onHomeFilesOpenChange(homeFilesOpen)
    }

    // 虚拟屏取帧：WS 双向流 > HTTP 脏块流 > 整帧轮询。
    // 关键：key 里不含 refreshNonce / sidebarMoving / fullscreenOpen —— 输入与侧栏滑动不再触发
    // 取流协程重建（重建=断流重连=黑屏等待），这是"操作不跟手"的主因之一。
    LaunchedEffect(bot?.id, isRunning, isFrozen, streamNonce, sidebarPresence, isNativeAndroidBrowser, terminalOpen, homeFilesOpen) {
        // UI 常驻挂载；侧边栏收起、终端/远程文件传输打开或本机原生浏览器正在前台独享 WebView 时暂停取流，退出后立即恢复。
        snapshotFlow {
            sidebarPresence.rightVisible && !terminalOpen && !homeFilesOpen && !(isNativeAndroidBrowser && fullscreenOpen)
        }.collectLatest { visible ->
        if (!visible) {
            onCloseScreenWs()
            return@collectLatest
        }
        val targetBot = bot ?: return@collectLatest
        // 只有「明确拿到状态且说 STOPPED」才停止取帧。状态请求失败（screen == null）时不能停，
        // 否则会永久停在「正在获取画面…」——此前就是因为 healthy 字段根本不存在而踩了这个坑。
        if (!isRunning && screen != null && screenState == "STOPPED") {
            previewBitmap = null
            return@collectLatest
        }

        // 帧处理：单一 Compositor 复用 + 实时帧率统计。三条取帧路径共用，避免重复分配。
        var compositor: Dsh1.Compositor? = null
        val frameHandler: (Dsh1.Frame) -> Unit = { frame ->
            screenWidth = frame.width.coerceAtLeast(1)
            screenHeight = frame.height.coerceAtLeast(1)
            val comp = compositor ?: Dsh1.Compositor(screenWidth, screenHeight).also { compositor = it }
            previewBitmap = comp.compose(frame).asImageBitmap()
            val nowMs = System.currentTimeMillis()
            frameArrivalMs.addLast(nowMs)
            while (frameArrivalMs.isNotEmpty() && nowMs - frameArrivalMs.peekFirst() > 1_000L) {
                frameArrivalMs.removeFirst()
            }
            streamFps = frameArrivalMs.size
        }

        // ① 最高优先：WebSocket 双向流（画面下行 + 输入上行同一连接，最跟手）。
        //    并发预拉一帧缓存预览图作为占位：WS 握手期间 ~150ms 即出画面，消除建连黑屏感。
        if (openScreenWs != null) {
            var wsFrames = 0
            var wsConnectFailed = false
            val previewWarmJob = scope.launch {
                if (previewBitmap != null) return@launch
                fetchPreview(targetBot.id, true).onSuccess { frame ->
                    if (wsFrames > 0 || previewBitmap != null) return@onSuccess
                    val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
                    val bmp = withContext(Dispatchers.Default) {
                        BitmapFactory.decodeByteArray(frame.bytes, 0, frame.bytes.size, opts)?.asImageBitmap()
                    }
                    if (bmp != null && wsFrames == 0 && previewBitmap == null) {
                        screenWidth = frame.width.coerceAtLeast(1)
                        screenHeight = frame.height.coerceAtLeast(1)
                        previewBitmap = bmp
                    }
                }
            }
            val started = openScreenWs.invoke(
                targetBot.id,
                { f -> wsFrames++; previewWarmJob.cancel(); frameHandler(f) },
                { _ -> },
            ) { _ ->
                if (wsFrames > 0) {
                    // 已收到过帧后中途断开：1.2 秒后重建整条通道，否则画面停在最后一帧
                    streamDiag = "WS 断开，重连中"
                    scope.launch {
                        delay(1200)
                        streamNonce++
                    }
                } else {
                    // 首帧前即握手失败/异常关闭（例如对端旧版中继不支持 /gw/*）：
                    // 立即结束 6 秒看门狗并降级 HTTP 流/轮询，避免 streamNonce++ 取消协程陷入死循环黑屏
                    wsConnectFailed = true
                }
            }
            if (started) {
                streamDiag = "WebSocket 增量流"
                // 首帧看门狗：TCP 连上但 4 秒不出帧时快速回退 HTTP，不死等黑屏
                var waitedMs = 0
                while (isActive && wsFrames == 0 && !wsConnectFailed && waitedMs < 4000) {
                    delay(150)
                    waitedMs += 150
                }
                previewWarmJob.cancel()
                if (wsFrames > 0) {
                    awaitCancellation()
                    return@collectLatest
                }
                streamDiag = "WS 无帧，回退 HTTP"
                onCloseScreenWs()
            } else {
                previewWarmJob.cancel()
            }
        }

        // ② 次选：脏块增量流（服务端只推变化块，实测 ~8fps / 2.4KB 每帧）
        // 整帧轮询 60KB/帧 + 请求往返 + delay，实际只有 3fps 左右，是接管画面卡顿的主因。
        var streamGotFrame = false
        if (openTileStream != null) {
            streamDiag = "HTTP 增量流"
            while (isActive) {
                var framesThisConn = 0
                val ok = runCatching {
                    val resp = openTileStream.invoke(targetBot.id)
                    if (resp == null || !resp.isSuccessful) {
                        runCatching { resp?.close() }
                        android.util.Log.w("BotScreen", "tile stream unavailable: code=" + (resp?.code ?: -1))
                        return@runCatching false
                    }
                    resp.use { r ->
                        val body = r.body ?: return@use
                        val input = java.io.BufferedInputStream(body.byteStream(), 256 * 1024)
                        val tileOptions = BitmapFactory.Options().apply {
                            inPreferredConfig = Bitmap.Config.RGB_565
                        }
                        var httpCompositor: Dsh1.Compositor? = null
                        while (isActive) {
                            when (val result = withContext(Dispatchers.IO) { Dsh1.read(input, tileOptions) }) {
                                is Dsh1.ReadResult.Heartbeat -> Unit
                                is Dsh1.ReadResult.Ended -> break
                                is Dsh1.ReadResult.FrameReady -> {
                                    val frame = result.frame
                                    screenWidth = frame.width.coerceAtLeast(1)
                                    screenHeight = frame.height.coerceAtLeast(1)
                                    val comp = httpCompositor ?: Dsh1.Compositor(screenWidth, screenHeight).also { httpCompositor = it }
                                    previewBitmap = comp.compose(frame).asImageBitmap()
                                    framesThisConn++
                                    // 实时帧率：只统计最近 1 秒内到达的帧
                                    run {
                                        val nowMs = System.currentTimeMillis()
                                        frameArrivalMs.addLast(nowMs)
                                        while (frameArrivalMs.isNotEmpty() && nowMs - frameArrivalMs.peekFirst() > 1_000L) {
                                            frameArrivalMs.removeFirst()
                                        }
                                        streamFps = frameArrivalMs.size
                                    }
                                }
                            }
                        }
                    }
                    true
                }.getOrDefault(false)
                if (framesThisConn > 0) streamGotFrame = true
                // 连不上，或者连上了却一帧都没拿到（屏幕还没起来 / 对端把长连接吞了）：
                // 立刻回退到整帧轮询，不能靠一句 streamGotFrame 把用户锁死在黑屏上。
                if (!ok || framesThisConn == 0) break
                if (!isActive) break
                delay(800L)
            }
        }
        if (streamGotFrame) return@collectLatest
        // ② 回退：整帧轮询
        // 解码侧开销控制：RGB_565（桌面帧无 alpha，比默认 ARGB_8888 省一半内存），
        // 并按“尺寸 + 内容哈希”跳过完全相同的帧——静止桌面时不再每 200ms 全帧解码一次。
        val decodeOptions = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        var lastBytesLength = -1
        var lastBytesHash = 0
        streamDiag = "整帧轮询（低帧率兜底）"
        while (isActive) {
            // 侧栏滑动期间不再冻结取帧（此前 sidebarMoving 会让回退轮询整段停摆，
            // 表现为滑出侧栏后画面停在旧帧）；Compose 重组节流已由 sidebarMoving 在上游处理。
            if (true) {
                fetchPreview(targetBot.id, true).onSuccess { frame ->
                    val bytes = frame.bytes
                    val hash = bytes.contentHashCode()
                    val unchanged = bytes.size == lastBytesLength && hash == lastBytesHash
                    if (!unchanged) {
                        lastBytesLength = bytes.size
                        lastBytesHash = hash
                        val bmp = withContext(Dispatchers.Default) {
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOptions)?.asImageBitmap()
                        }
                        if (bmp != null) {
                            previewBitmap = bmp
                            // 回退轮询也计入实时帧率（只有画面真正变化才计，静止时显示 0 是正确语义）
                            run {
                                val nowMs = System.currentTimeMillis()
                                frameArrivalMs.addLast(nowMs)
                                while (frameArrivalMs.isNotEmpty() && nowMs - frameArrivalMs.peekFirst() > 1_000L) {
                                    frameArrivalMs.removeFirst()
                                }
                                streamFps = frameArrivalMs.size
                            }
                        }
                    }
                    screenWidth = frame.width.coerceAtLeast(1)
                    screenHeight = frame.height.coerceAtLeast(1)
                    pointerX = frame.pointerX
                    pointerY = frame.pointerY
                    if (System.currentTimeMillis() - lastCursorMoveMs > 900L) {
                        frame.pointerX?.let { localCursorX = it.toFloat() }
                        frame.pointerY?.let { localCursorY = it.toFloat() }
                    }
                }.onFailure { e ->
                    android.util.Log.w("BotScreen", "preview failed: " + e.message)
                }
            }
            if (isFrozen) break
            // 回退轮询提速：侧栏 1200ms→500ms、全屏 200ms→120ms，降低落到回退时的卡顿感。
            // 轮询同样遵守帧率上限：15 档时不再 120ms 猛刷
            val pollIntervalMs = (1000L / screenFrameRate.coerceIn(5, 60)).coerceAtLeast(16L)
            delay(if (fullscreenOpen) maxOf(120L, pollIntervalMs) else 500L)
        }
        }
    }

    val burstRefresh: () -> Unit = {
        refreshNonce++
        scope.launch {
            delay(180)
            refreshNonce++
        }
    }

    BackHandler(enabled = terminalOpen && sidebarPresence.rightVisible) {
        terminalOpen = false
    }

    Box(
        modifier = modifier
            .fillMaxWidth(0.84f)
            .fillMaxHeight()
            .background(
                when {
                    terminalOpen && bot != null -> {
                        val terminalBg = if (sidebarIsLight) Color(0xFFFFFFFF) else BgBlack
                        Brush.verticalGradient(colors = listOf(terminalBg, terminalBg))
                    }
                    homeFilesOpen && bot != null -> {
                        val filesBg = gatewayHomeFilesBackgroundColor(sidebarIsLight)
                        Brush.verticalGradient(colors = listOf(filesBg, filesBg))
                    }
                    else -> {
                        Brush.verticalGradient(
                            colors = listOf(sidebarPalette.backgroundTop, sidebarPalette.backgroundBottom),
                        )
                    }
                },
            ),
    ) {
        if (terminalOpen && bot != null) {
            BotTerminalPage(
                bot = bot,
                onBack = { terminalOpen = false },
                terminalStart = terminalStart,
                terminalStop = terminalStop,
                openTerminalWs = openTerminalWs,
                closeTerminalWs = closeTerminalWs,
                sendTerminalInput = sendTerminalInput,
                sendTerminalResize = sendTerminalResize,
            )
        } else if (homeFilesOpen && bot != null) {
            GatewayHomeFilesPage(
                onListHomeFiles = onListHomeFiles,
                onFetchHomeFilesConfig = onFetchHomeFilesConfig,
                onSaveHomeFilesConfig = onSaveHomeFilesConfig,
                onPreviewHomeFile = onPreviewHomeFile,
                onDownloadHomeFile = onDownloadHomeFile,
                onDownloadHomeFolderZip = onDownloadHomeFolderZip,
                downloadTasks = downloadTasks,
                onOpenDownloaded = onOpenDownloaded,
                onCancelDownload = onCancelDownload,
                onOpenDownloadDirectory = onOpenDownloadDirectory,
                onUploadArtifact = { onPickUploadArtifact(bot.id, null) },
                onOpenArtifacts = { artifactsSheetOpen = true },
                onBack = { homeFilesOpen = false },
            )
        } else {
        Column(
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 10.dp, end = 14.dp, top = 10.dp, bottom = 20.dp),
        ) {
            if (bot == null) {
                BotSidebarEmptyCard(palette = sidebarPalette)
            } else {
                val statusDotColor = when {
                    provisioningActive || screenGateway.starting -> Color(0xFF3B82F6)
                    !isRunning -> TextGray
                    isFrozen -> Color(0xFF60A5FA)
                    screenState == "HUMAN_TAKEOVER" -> Color(0xFFF59E0B)
                    screenState == "NEED_HUMAN" -> Color(0xFFF59E0B)
                    else -> Color(0xFF22C55E)
                }
                val provPct = screenGateway.vmProvisioning?.percent
                val statusLabel = when {
                    provisioningActive && provPct != null -> "准备中 ${"%.0f".format(provPct.coerceIn(0.0, 100.0))}%"
                    provisioningActive || screenGateway.starting -> "启动底座中…"
                    !isRunning -> "未启动"
                    isFrozen -> "已冻结"
                    screenState == "HUMAN_TAKEOVER" -> "人工接管中"
                    screenState == "NEED_HUMAN" -> "等待人工接管"
                    else -> "在线"
                }
                BotSidebarProfileHeader(
                    bot = bot,
                    palette = sidebarPalette,
                    statusDotColor = statusDotColor,
                    statusLabel = statusLabel,
                    onOpenHomeFiles = { homeFilesOpen = true },
                    onRefresh = {
                        onRefreshBotMode()
                        refreshNonce++
                    },
                )
                BotSidebarVirtualScreenSection(
                    bot = bot,
                    palette = sidebarPalette,
                    screenGateway = screenGateway,
                    isNativeAndroidBrowser = isNativeAndroidBrowser,
                    isRunning = isRunning,
                    isFrozen = isFrozen,
                    previewBitmap = previewBitmap,
                    screenWidth = screenWidth,
                    screenHeight = screenHeight,
                    pointerX = pointerX,
                    pointerY = pointerY,
                    localCursorX = localCursorX,
                    localCursorY = localCursorY,
                    actionBusy = actionBusy,
                    errorMessage = errorMessage,
                    mirrorProbing = mirrorProbing,
                    vmSetupBusy = vmSetupBusy,
                    onStartScreen = { onStartScreen(bot.id) },
                    onStopScreen = { onStopScreen(bot.id) },
                    onExpandFullscreen = {
                        if (isNativeAndroidBrowser) {
                            if (!isRunning) onStartScreen(bot.id)
                            fullscreenOpen = true
                        } else if (isRunning) {
                            fullscreenOpen = true
                        }
                    },
                    onProbeMirrors = onProbeMirrors,
                    onSetupVm = onSetupVm,
                    onTerminalClick = { terminalOpen = true },
                )
                BotSidebarHostSection(
                    palette = sidebarPalette,
                    stats = gatewayStats,
                    errorMessage = gatewayStatsError,
                )
            }
        }
        }
    }

    val targetBot = bot
    if (fullscreenOpen && targetBot != null) {
        if (isNativeAndroidBrowser && obtainNativeBrowser != null) {
            BotInAppBrowserDialog(
                bot = targetBot,
                screen = screen,
                actionBusy = actionBusy,
                obtainBrowser = obtainNativeBrowser,
                onStartScreen = { onStartScreen(targetBot.id) },
                onTakeover = { onTakeoverScreen(targetBot.id) },
                onRelease = { onReleaseScreen(targetBot.id) },
                onBrake = { onBrakeScreen(targetBot.id) },
                onDismiss = {
                    fullscreenOpen = false
                    burstRefresh()
                },
            )
        } else {
            BotScreenFullscreenDialog(
                bot = targetBot,
                screen = screen,
                streamDiag = streamDiag,
                bitmap = previewBitmap,
                screenWidth = screenWidth,
                screenHeight = screenHeight,
                cursorX = localCursorX,
                cursorY = localCursorY,
                onCursorChange = { nx, ny ->
                    localCursorX = nx
                    localCursorY = ny
                    lastCursorMoveMs = System.currentTimeMillis()
                },
                actionBusy = actionBusy,
                onStartScreen = { onStartScreen(targetBot.id) },
                onSendInput = { input ->
                    onSendScreenInput(targetBot.id, input)
                    val k = input["kind"]?.toString().orEmpty()
                    if (!k.contains("move")) burstRefresh()
                },
                onTakeover = { onTakeoverScreen(targetBot.id) },
                onRelease = { onReleaseScreen(targetBot.id) },
                onBrake = { onBrakeScreen(targetBot.id) },
                onDismiss = { fullscreenOpen = false },
                streamFps = streamFps,
                gatewayLatencyMs = gatewayLatencyMs,
                screenQuality = screenQuality,
                onSetScreenQuality = onSetScreenQuality,
                screenFrameRate = screenFrameRate,
                onSetScreenFrameRate = onSetScreenFrameRate,
            )
        }
    }

    if (artifactsSheetOpen && targetBot != null) {
        BotArtifactsSheet(
            title = "${targetBot.name} · 网关产物",
            scopeBotId = targetBot.id,
            scopeRoomId = null,
            artifacts = artifacts,
            loading = artifactsLoading,
            errorMessage = artifactsError,
            busyId = artifactBusyId,
            onRefresh = onRefreshArtifacts,
            onDownloadArtifact = onDownloadArtifact,
            onLoadPreview = onLoadArtifactPreview,
            onDownloadBundle = onDownloadArtifactsBundle,
            onUploadArtifact = onPickUploadArtifact,
            onDeleteArtifact = onDeleteArtifact,
            onDismiss = { artifactsSheetOpen = false },
            downloadTasks = downloadTasks,
            onOpenDownloaded = onOpenDownloaded,
        )
    }
}

private enum class BotSidebarActionStyle {
    NEUTRAL,
    PRIMARY,
    DANGER,
}

@Composable
private fun BotSidebarEmptyCard(palette: BotSidebarPalette) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = palette.surface,
        border = BorderStroke(1.dp, palette.border),
        modifier = Modifier
            .fillMaxWidth()
            .wrapContentHeight(),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(LinkBlue.copy(alpha = 0.12f)),
            ) {
                Icon(
                    imageVector = Icons.Filled.DesktopWindows,
                    contentDescription = null,
                    tint = LinkBlue,
                    modifier = Modifier.size(21.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("虚拟屏幕", color = TextWhite, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "在左侧选择一个 BOT，即可实时预览并全屏操控它的专属虚拟桌面。",
                    color = TextGray,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                )
            }
        }
    }
}

@Composable
private fun BotSidebarProfileHeader(
    bot: BotModeModels.BotInfo,
    palette: BotSidebarPalette,
    statusDotColor: Color,
    statusLabel: String,
    onOpenHomeFiles: () -> Unit,
    onRefresh: () -> Unit,
) {
    Box(modifier = Modifier.fillMaxWidth()) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
        ) {
            // 形象悬浮展示：不加圆形背板/边框，并开启动态渲染（与聊天区顶部悬浮形象同一套动画）。
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(98.dp),
            ) {
                BotAvatarView(
                    prefs = bot.effectiveAvatarPrefs(),
                    stateKey = if (bot.running) "working" else "idle",
                    animated = true,
                    modifier = Modifier.size(84.dp),
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = bot.name,
                color = TextWhite,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 50.dp),
            )
            Spacer(Modifier.height(5.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(6.5.dp)
                        .clip(CircleShape)
                        .background(statusDotColor),
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = statusLabel,
                    color = TextGray,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.align(Alignment.TopEnd),
        ) {
            BotSidebarCircleButton(
                icon = Icons.Filled.Archive,
                contentDescription = "网关文件传输",
                palette = palette,
                onClick = onOpenHomeFiles,
            )
            BotSidebarCircleButton(
                icon = Icons.Filled.Refresh,
                contentDescription = "刷新屏幕",
                palette = palette,
                onClick = onRefresh,
            )
        }
    }
}

@Composable
private fun BotSidebarVirtualScreenSection(
    bot: BotModeModels.BotInfo,
    palette: BotSidebarPalette,
    screenGateway: BotModeModels.BotScreenGatewayInfo,
    isNativeAndroidBrowser: Boolean = false,
    isRunning: Boolean,
    isFrozen: Boolean,
    previewBitmap: ImageBitmap?,
    screenWidth: Int,
    screenHeight: Int,
    pointerX: Int?,
    pointerY: Int?,
    localCursorX: Float,
    localCursorY: Float,
    actionBusy: Boolean,
    errorMessage: String?,
    mirrorProbing: Boolean,
    vmSetupBusy: Boolean,
    onStartScreen: () -> Unit,
    onStopScreen: () -> Unit,
    onExpandFullscreen: () -> Unit,
    onProbeMirrors: () -> Unit,
    onSetupVm: () -> Unit,
    onTerminalClick: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
        ) {
            Text(
                text = if (isNativeAndroidBrowser) "内置浏览器" else "虚拟屏幕",
                color = TextWhite,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
            val badgeText = if (isNativeAndroidBrowser) "Chromium" else screenGateway.backendBadge
            if (badgeText.isNotBlank()) {
                Spacer(Modifier.width(6.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(LinkBlue.copy(alpha = 0.12f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = badgeText,
                        color = LinkBlue,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            Text(
                text = when {
                    isNativeAndroidBrowser && isRunning -> "点击打开内置浏览器"
                    isNativeAndroidBrowser -> "点击启动浏览器"
                    isRunning -> "点击画面进入全屏"
                    else -> "点击画面启动"
                },
                color = TextGray,
                fontSize = 10.sp,
                maxLines = 1,
            )
        }

        Surface(
            shape = RoundedCornerShape(18.dp),
            color = BgBlack,
            border = BorderStroke(1.dp, palette.screenBorder),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f),
            ) {
                SidebarScreenPreview(
                    bitmap = previewBitmap,
                    isRunning = isRunning,
                    isFrozen = isFrozen,
                    isNativeAndroidBrowser = isNativeAndroidBrowser,
                    screenWidth = screenWidth,
                    screenHeight = screenHeight,
                    pointerX = if (isNativeAndroidBrowser) null else if (isRunning) localCursorX.roundToInt() else pointerX,
                    pointerY = if (isNativeAndroidBrowser) null else if (isRunning) localCursorY.roundToInt() else pointerY,
                    actionBusy = actionBusy,
                    onStartRequested = onStartScreen,
                    onExpandFullscreen = onExpandFullscreen,
                    modifier = Modifier.fillMaxSize(),
                )
                if (isRunning && previewBitmap != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 10.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color(0xCC0B0D12))
                            .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(999.dp))
                            .clickable(onClick = onExpandFullscreen)
                            .padding(start = 13.dp, end = 9.dp, top = 6.dp, bottom = 6.dp),
                    ) {
                        Text(
                            text = if (isNativeAndroidBrowser) "打开浏览器" else "进入桌面",
                            color = Color.White,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Spacer(Modifier.width(2.dp))
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                }
            }
        }

        if (!errorMessage.isNullOrBlank()) {
            Text(
                text = errorMessage,
                color = Color(0xFFEF4444),
                fontSize = 10.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 2.dp),
            )
        } else if (!screenGateway.available && screenGateway.error.isNotBlank()) {
            Text(
                text = screenGateway.error,
                color = TextGray,
                fontSize = 10.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 2.dp),
            )
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            BotSidebarActionButton(
                label = if (isNativeAndroidBrowser) "打开浏览器" else "终端",
                icon = if (isNativeAndroidBrowser) Icons.Filled.Public else Icons.Filled.Terminal,
                style = BotSidebarActionStyle.NEUTRAL,
                palette = palette,
                enabled = !actionBusy,
                onClick = onTerminalClick,
                modifier = Modifier.weight(1f),
            )
            BotSidebarActionButton(
                label = botSidebarPrimaryActionLabel(isRunning),
                icon = if (isRunning) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                style = if (isRunning) BotSidebarActionStyle.DANGER else BotSidebarActionStyle.PRIMARY,
                palette = palette,
                enabled = !actionBusy && !vmSetupBusy,
                onClick = if (isRunning) onStopScreen else onStartScreen,
                modifier = Modifier.weight(1f),
            )
        }

        VmProvisioningAndMirrorsSection(
            screenGateway = screenGateway,
            mirrorProbing = mirrorProbing,
            vmSetupBusy = vmSetupBusy,
            onProbeMirrors = onProbeMirrors,
            onSetupVm = onSetupVm,
        )
    }
}

@Composable
private fun BotSidebarHostSection(
    palette: BotSidebarPalette,
    stats: DeviceSystemStats?,
    errorMessage: String?,
) {
    val bootTimeStr = remember(stats?.bootTimeIso) {
        formatBootTimeLocal(stats?.bootTimeIso, compact = true)
    }
    val uptimeStr = stats?.let { s ->
        s.uptimeFormatted?.takeIf { it.isNotBlank() } ?: formatUptimeDuration(s.uptimeMs)
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(24.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(LinkBlue.copy(alpha = 0.12f)),
            ) {
                Icon(
                    imageVector = Icons.Filled.DesktopWindows,
                    contentDescription = null,
                    tint = LinkBlue,
                    modifier = Modifier.size(13.dp),
                )
            }
            Spacer(Modifier.width(7.dp))
            Text(
                text = "主机信息",
                color = TextWhite,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            BotSidebarHostMetricTile(
                palette = palette,
                label = "CPU",
                percent = stats?.cpuPercent,
                detail = stats?.let { "${it.cpuCores} 核" } ?: "—",
                accent = LinkBlue,
                modifier = Modifier.weight(1f),
            )
            BotSidebarHostMetricTile(
                palette = palette,
                label = "内存",
                percent = stats?.memoryPercent,
                detail = stats?.let {
                    "${formatBytesCompact(it.memoryUsedBytes)}/${formatBytesCompact(it.memoryTotalBytes)}"
                } ?: "—",
                accent = Color(0xFF8B5CF6),
                modifier = Modifier.weight(1f),
            )
            BotSidebarHostMetricTile(
                palette = palette,
                label = "磁盘",
                percent = stats?.diskPercent,
                detail = stats?.let {
                    "${formatBytesCompact(it.diskUsedBytes)}/${formatBytesCompact(it.diskTotalBytes)}"
                } ?: "—",
                accent = Color(0xFF10B981),
                modifier = Modifier.weight(1f),
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(palette.chip)
                .padding(horizontal = 10.dp, vertical = 7.dp),
        ) {
            val hostError = errorMessage
            if (stats == null && !hostError.isNullOrBlank()) {
                Text(
                    text = hostError,
                    color = TextGray,
                    fontSize = 10.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Icon(
                    imageVector = Icons.Filled.Schedule,
                    contentDescription = null,
                    tint = TextGray.copy(alpha = 0.85f),
                    modifier = Modifier.size(12.dp),
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = uptimeStr?.let { "已运行 $it" } ?: "获取主机状态中…",
                    color = TextGray,
                    fontSize = 10.5.sp,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (!bootTimeStr.isNullOrBlank()) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "启动 $bootTimeStr",
                        color = TextWhite.copy(alpha = 0.78f),
                        fontSize = 10.sp,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun BotSidebarCircleButton(
    icon: ImageVector,
    contentDescription: String,
    palette: BotSidebarPalette,
    onClick: () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(32.dp)
            .clip(CircleShape)
            .background(palette.chip)
            .border(1.dp, palette.border, CircleShape)
            .clickable(onClick = onClick),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = TextGray,
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
private fun BotSidebarActionButton(
    label: String,
    icon: ImageVector,
    style: BotSidebarActionStyle,
    palette: BotSidebarPalette,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val dangerRed = if (DshTheme.isLight) Color(0xFFDC2626) else Color(0xFFF87171)
    val bg = when (style) {
        BotSidebarActionStyle.PRIMARY -> LinkBlue.copy(alpha = if (DshTheme.isLight) 0.13f else 0.22f)
        BotSidebarActionStyle.DANGER -> dangerRed.copy(alpha = if (DshTheme.isLight) 0.10f else 0.16f)
        BotSidebarActionStyle.NEUTRAL -> palette.surface
    }.let { if (enabled) it else it.copy(alpha = 0.45f) }
    val border = when (style) {
        BotSidebarActionStyle.PRIMARY -> LinkBlue.copy(alpha = 0.55f)
        BotSidebarActionStyle.DANGER -> dangerRed.copy(alpha = 0.42f)
        BotSidebarActionStyle.NEUTRAL -> palette.border
    }.let { if (enabled) it else it.copy(alpha = 0.3f) }
    val fg = when (style) {
        BotSidebarActionStyle.PRIMARY -> LinkBlue
        BotSidebarActionStyle.DANGER -> dangerRed
        BotSidebarActionStyle.NEUTRAL -> TextWhite
    }.let { if (enabled) it else TextGray }

    Surface(
        shape = RoundedCornerShape(15.dp),
        color = bg,
        border = BorderStroke(1.dp, border),
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(15.dp))
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        Row(
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxSize(),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = fg,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(7.dp))
            Text(
                text = label,
                color = fg,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun BotSidebarHostMetricTile(
    palette: BotSidebarPalette,
    label: String,
    percent: Int?,
    detail: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val clamped = (percent ?: 0).coerceIn(0, 100)
    val animatedFraction by animateFloatAsState(
        targetValue = clamped / 100f,
        animationSpec = tween(durationMillis = 450),
        label = "botSidebarHostMetric",
    )
    val arcColor = when {
        clamped >= 85 -> Color(0xFFEF4444)
        clamped >= 70 -> Color(0xFFF59E0B)
        else -> accent
    }
    val trackColor = BorderLight.copy(alpha = if (DshTheme.isLight) 0.55f else 0.45f)

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = palette.surface,
        border = BorderStroke(1.dp, palette.border),
        modifier = modifier,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 10.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(44.dp),
            ) {
                Canvas(modifier = Modifier.size(44.dp)) {
                    val stroke = 4.6.dp.toPx()
                    val inset = stroke / 2f
                    val arcSize = Size(size.width - stroke, size.height - stroke)
                    drawArc(
                        color = trackColor,
                        startAngle = 0f,
                        sweepAngle = 360f,
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = arcSize,
                        style = Stroke(width = stroke, cap = StrokeCap.Round),
                    )
                    if (animatedFraction > 0f) {
                        drawArc(
                            color = arcColor,
                            startAngle = -90f,
                            sweepAngle = 360f * animatedFraction,
                            useCenter = false,
                            topLeft = Offset(inset, inset),
                            size = arcSize,
                            style = Stroke(width = stroke, cap = StrokeCap.Round),
                        )
                    }
                }
                Text(
                    text = if (percent != null) "$clamped%" else "—",
                    color = TextWhite,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = label,
                color = TextWhite,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = detail,
                color = TextGray,
                fontSize = 8.5.sp,
                fontFamily = FontFamily.Monospace,
                style = TextStyle(fontFeatureSettings = "tnum"),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SidebarScreenPreview(
    bitmap: ImageBitmap?,
    isRunning: Boolean,
    isFrozen: Boolean,
    isNativeAndroidBrowser: Boolean = false,
    screenWidth: Int,
    screenHeight: Int,
    pointerX: Int?,
    pointerY: Int?,
    actionBusy: Boolean,
    onStartRequested: () -> Unit,
    onExpandFullscreen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(
        contentAlignment = Alignment.Center,
        modifier = modifier.background(BgBlack),
    ) {
        when {
            !isRunning -> {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable(enabled = !actionBusy) { onStartRequested() }
                        .padding(12.dp),
                ) {
                    if (actionBusy) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.2.dp, color = LinkBlue)
                        Spacer(Modifier.height(8.dp))
                        Text(if (isNativeAndroidBrowser) "正在启动内置浏览器…" else "正在启动虚拟屏幕…", color = TextGray, fontSize = 12.sp)
                    } else {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = LinkBlue, modifier = Modifier.size(30.dp))
                        Spacer(Modifier.height(4.dp))
                        Text(if (isNativeAndroidBrowser) "内置浏览器未启动 · 点击启动" else "虚拟屏幕未启动 · 点击启动", color = TextGray, fontSize = 12.sp)
                    }
                }
            }
            bitmap == null -> {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp, color = LinkBlue)
                    Spacer(Modifier.height(8.dp))
                    Text("正在连接画面…", color = TextGray, fontSize = 11.5.sp)
                }
            }
            else -> {
                val boxW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
                val boxH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
                val metrics = VirtualScreenCameraMath.computeMetrics(boxW, boxH, screenWidth, screenHeight, 1f, 0f, 0f)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable { onExpandFullscreen() },
                ) {
                    Image(
                        bitmap = bitmap,
                        contentDescription = "BOT 虚拟屏幕预览",
                        contentScale = ContentScale.Fit,
                        filterQuality = FilterQuality.High,
                        modifier = Modifier
                            .fillMaxSize()
                            .alpha(if (isFrozen) 0.55f else 1f),
                    )
                    if (pointerX != null && pointerY != null) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val pt = VirtualScreenCameraMath.cursorToViewport(
                                metrics, screenWidth, screenHeight, pointerX.toFloat(), pointerY.toFloat(),
                            )
                            drawClassicMouseCursor(pt, scale = 0.72f, visualState = PointerVisualState.IDLE)
                        }
                    }
                }
            }
        }
    }
}

/**
 * 全屏沉浸式虚拟屏幕：
 * - 纯黑全屏画布，无底部键鼠托盘
 * - 顶栏：左侧关闭 ×，中间 Bot 名称 + 在线/接管状态，右侧「接管/交还」按钮 + 横竖屏切换按钮 + 更多 •••
 * - 未点击「接管」前仅可预览与双指缩放/平移查看；点击「接管」后按当前操作模式交互。
 * - 操作模式收在右上角「···」菜单中（不占顶栏），默认触控，按 Bot 独立持久化：
 *   - 触控模式（默认）：屏幕直触
 *     - 单指轻点：左键（连点两下：双击）
 *     - 单指按住并滑动：从落点开始拖拽
 *     - 单指长按：在落点右键单击
 *     - 双指上下滑动：滚动；双指捏合：缩放画面（1x ~ 4x）
 *   - 虚拟指针模式：全屏作为触控板
 *     - 单指滑动：移动指针（速度较原先降为 0.5×，放大后靠近边缘自动推镜头跟随）
 *     - 单击：左键；长按松手：右键；长按后滑动：拖拽
 *     - 双指上下滑动：滚动；双指捏合：缩放画面
 */
@OptIn(ExperimentalLayoutApi::class)
private data class FullscreenScreenParams(
    val bot: BotModeModels.BotInfo,
    val screen: BotModeModels.BotScreenStatus?,
    val bitmap: ImageBitmap?,
    val screenWidth: Int,
    val screenHeight: Int,
    val cursorX: Float,
    val cursorY: Float,
    val onCursorChange: (Float, Float) -> Unit,
    val actionBusy: Boolean,
    val onStartScreen: () -> Unit,
    val onSendInput: (JsonObject) -> Unit,
    val onTakeover: () -> Unit,
    val onRelease: () -> Unit,
    val onBrake: () -> Unit,
    val onDismiss: () -> Unit,
    val streamDiag: String,
    val streamFps: Int,
    val gatewayLatencyMs: Long?,
    val screenQuality: String,
    val onSetScreenQuality: (String) -> Unit,
    val screenFrameRate: Int,
    val onSetScreenFrameRate: (Int) -> Unit,
)

@Composable
private fun BotScreenFullscreenDialog(
    bot: BotModeModels.BotInfo,
    screen: BotModeModels.BotScreenStatus?,
    bitmap: ImageBitmap?,
    screenWidth: Int,
    screenHeight: Int,
    cursorX: Float,
    cursorY: Float,
    onCursorChange: (Float, Float) -> Unit,
    actionBusy: Boolean,
    onStartScreen: () -> Unit,
    onSendInput: (JsonObject) -> Unit,
    onTakeover: () -> Unit,
    onRelease: () -> Unit,
    onBrake: () -> Unit,
    onDismiss: () -> Unit,
    streamDiag: String = "未连接",
    streamFps: Int = 0,
    gatewayLatencyMs: Long? = null,
    screenQuality: String = "high",
    onSetScreenQuality: (String) -> Unit = {},
    screenFrameRate: Int = 30,
    onSetScreenFrameRate: (Int) -> Unit = {},
) {
    val latestParams = FullscreenScreenParams(
        bot = bot,
        screen = screen,
        bitmap = bitmap,
        screenWidth = screenWidth,
        screenHeight = screenHeight,
        cursorX = cursorX,
        cursorY = cursorY,
        onCursorChange = onCursorChange,
        actionBusy = actionBusy,
        onStartScreen = onStartScreen,
        onSendInput = onSendInput,
        onTakeover = onTakeover,
        onRelease = onRelease,
        onBrake = onBrake,
        onDismiss = onDismiss,
        streamDiag = streamDiag,
        streamFps = streamFps,
        gatewayLatencyMs = gatewayLatencyMs,
        screenQuality = screenQuality,
        onSetScreenQuality = onSetScreenQuality,
        screenFrameRate = screenFrameRate,
        onSetScreenFrameRate = onSetScreenFrameRate,
    )
    val overlayController = LocalFullscreenOverlayController.current
    if (overlayController != null) {
        val paramsState = remember { mutableStateOf(latestParams) }
        SideEffect { paramsState.value = latestParams }
        DisposableEffect(overlayController) {
            overlayController.content = {
                BotScreenFullscreenHost(params = paramsState.value, useDialogFallback = false)
            }
            onDispose {
                overlayController.content = null
            }
        }
    } else {
        BotScreenFullscreenHost(params = latestParams, useDialogFallback = true)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BotScreenFullscreenHost(
    params: FullscreenScreenParams,
    useDialogFallback: Boolean,
) {
    val bot = params.bot
    val screen = params.screen
    val bitmap = params.bitmap
    val screenWidth = params.screenWidth
    val screenHeight = params.screenHeight
    val cursorX = params.cursorX
    val cursorY = params.cursorY
    val onCursorChange = params.onCursorChange
    val actionBusy = params.actionBusy
    val onStartScreen = params.onStartScreen
    val onSendInput = params.onSendInput
    val onTakeover = params.onTakeover
    val onRelease = params.onRelease
    val onBrake = params.onBrake
    val onDismiss = params.onDismiss
    val streamDiag = params.streamDiag
    val screenQuality = params.screenQuality
    val onSetScreenQuality = params.onSetScreenQuality
    val screenFrameRate = params.screenFrameRate
    val onSetScreenFrameRate = params.onSetScreenFrameRate

    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current

    val isRunning = screen?.isRunning == true
    val isFrozen = screen?.isFrozen == true
    val serverTakenOver = screen?.state == "HUMAN_TAKEOVER"

    // 只有点击「接管」按钮（或服务端已处于 HUMAN_TAKEOVER）后才允许触控操作
    var takenOver by remember(bot.id) { mutableStateOf(serverTakenOver) }
    var userManuallyReleased by remember(bot.id) { mutableStateOf(false) }
    var releasedOnExit by remember(bot.id) { mutableStateOf(false) }
    LaunchedEffect(serverTakenOver) {
        if (serverTakenOver) {
            if (!userManuallyReleased && !releasedOnExit) {
                takenOver = true
            }
        } else {
            userManuallyReleased = false
        }
    }

    val latestTakenOver by rememberUpdatedState(takenOver)
    val latestServerTakenOver by rememberUpdatedState(serverTakenOver)
    val latestOnRelease by rememberUpdatedState(onRelease)
    val latestOnDismiss by rememberUpdatedState(onDismiss)

    fun releaseTakeoverIfNeeded() {
        if (
            shouldReleaseTakeoverOnFullscreenExit(
                localTakenOver = latestTakenOver,
                serverTakenOver = latestServerTakenOver,
                alreadyReleased = releasedOnExit,
                userManuallyReleased = userManuallyReleased,
            )
        ) {
            releasedOnExit = true
            takenOver = false
            latestOnRelease()
        }
    }

    val handleExitFullscreen: () -> Unit = {
        releaseTakeoverIfNeeded()
        latestOnDismiss()
    }

    // 任意路径销毁全屏（切 BOT、系统返回、组件卸载）时兜底自动退出接管
    DisposableEffect(bot.id) {
        onDispose {
            releaseTakeoverIfNeeded()
        }
    }

    // 横竖屏切换（关闭全屏自动还原）
    var isLandscape by remember { mutableStateOf(false) }
    DisposableEffect(activity) {
        val originalOrientation = activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        onDispose {
            activity?.requestedOrientation = originalOrientation
        }
    }
    LaunchedEffect(isLandscape, activity) {
        if (activity != null) {
            activity.requestedOrientation = if (isLandscape) {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            } else {
                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
        }
    }

    // 缩放与镜头平移状态
    var zoom by remember(bot.id) { mutableFloatStateOf(1f) }
    var panX by remember(bot.id) { mutableFloatStateOf(0f) }
    var panY by remember(bot.id) { mutableFloatStateOf(0f) }
    var pointerVisual by remember { mutableStateOf(PointerVisualState.IDLE) }
    var hintToast by remember { mutableStateOf<String?>(null) }
    var moreMenuExpanded by remember { mutableStateOf(false) }
    // 操作模式：默认触控（TOUCH），按 bot.id 读取并持久化
    var inputMode by remember(bot.id) {
        mutableStateOf(VirtualScreenInputModeStore.load(context, bot.id))
    }
    /** 触控模式下的触点反馈位置（视口坐标） */
    var touchPoint by remember { mutableStateOf<Offset?>(null) }

    // —— 控制层自动隐藏：展开全屏后默认 5 秒收起，只留一枚小把手，不长期压住画面 ——
    var controlsVisible by remember { mutableStateOf(true) }
    var controlsTick by remember { mutableIntStateOf(0) }

    // —— 键盘直连：手机软键盘的输入实时进画面，不再「先输入到卡片再点发送」 ——
    var keyboardMode by remember { mutableStateOf(false) }
    /** 请求拉起 IME 的计数：keyboardMode 没变、但 IME 被系统收起时，靠它再次触发 LaunchedEffect */
    var keyboardShowTick by remember { mutableIntStateOf(0) }
    /** 软键盘真实可见性：用户用系统返回/键盘自带收起键关掉 IME 时，keyboardMode 不会自动变 false */
    val imeVisible = WindowInsets.isImeVisible
    var ctrlArmed by remember { mutableStateOf(false) }
    var imeAnchor by remember { mutableStateOf<ImeAnchorEditText?>(null) }
    val softKeyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    /** 已经同步到远端的文本，用于 diff 出「这次该退格几次、该输入什么」 */
    var directSynced by remember { mutableStateOf("") }

    fun pokeControls() {
        controlsVisible = true
        controlsTick++
    }

    fun selectInputMode(next: VirtualScreenInputMode) {
        if (next == inputMode) return
        inputMode = next
        VirtualScreenInputModeStore.save(context, bot.id, next)
        pointerVisual = PointerVisualState.IDLE
        touchPoint = null
        hintToast = if (next == VirtualScreenInputMode.TOUCH) {
            "已切换为触控模式"
        } else {
            "已切换为虚拟指针模式（0.5× 速度）"
        }
    }

    fun sendRemoteKey(combo: String) {
        onSendInput(buildJsonObject {
            put("kind", "key")
            put("combo", combo)
        })
    }

    fun sendRemoteText(text: String) {
        if (text.isEmpty()) return
        onSendInput(buildJsonObject {
            put("kind", "type")
            put("text", text)
        })
    }

    /** 特殊键芯片统一入口：支持 Ctrl 一次性修饰（Ctrl 亮起后点任意键 = ctrl+该键）。 */
    fun tapRemoteKey(combo: String) {
        sendRemoteKey(if (ctrlArmed) "ctrl+$combo" else combo)
        ctrlArmed = false
    }

    /**
     * 原生 IME 锚点提交驱动：只处理已经上屏的文本，组合中的拼音不发给远端。
     * 先在本地按公共前缀 diff，再翻译成远端 BackSpace / 文本 / Return。
     */
    fun onDirectTextChange(newText: String) {
        if (!keyboardMode) return
        val old = directSynced
        if (newText == old) return
        for (op in diffDirectInput(old, newText)) {
            when (op) {
                is DirectInputOp.Key -> sendRemoteKey(op.combo)
                is DirectInputOp.Text -> sendRemoteText(op.text)
            }
        }
        directSynced = newText
        // 原生 EditText 无限增长会拖慢 IME；远端已收到，本地只留末尾一小段上下文
        val trimmed = trimDirectField(newText)
        if (trimmed != null) {
            directSynced = trimmed
            imeAnchor?.replaceTextSilently(trimmed)
        }
    }

    fun hideIme() {
        ctrlArmed = false
        val anchor = imeAnchor
        if (anchor != null) {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.hideSoftInputFromWindow(anchor.windowToken, 0)
            anchor.clearFocus()
        }
        softKeyboard?.hide()
    }

    fun requestIme(showFailureToast: Boolean) {
        var failureToast = showFailureToast
        val anchor = imeAnchor
        if (anchor == null) {
            hintToast = "键盘输入组件尚未就绪，请重新打开全屏"
            return
        }
        // 系统返回键只收 IME、不清除焦点。先强制清焦点再让原生 EditText 重新取得
        // 输入连接，最后直接调用 IMM；Compose 的 keyboardController.show() 在
        // Dialog + 已收回 IME 的场景会被系统吞掉。
        focusManager.clearFocus(force = true)
        anchor.clearFocus()
        anchor.postDelayed({
            anchor.requestFocus()
            anchor.postDelayed({
                val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.showSoftInput(anchor, InputMethodManager.SHOW_IMPLICIT)
            }, 40)
        }, 60)
        scope.launch {
            // 不能用组合期读到的 imeVisible 布尔值轮询，它不会在协程里刷新；
            // 直接向窗口查 IME 可见性，才能判断键盘到底有没有出来。
            fun reallyVisible(): Boolean =
                ViewCompat.getRootWindowInsets(anchor)?.isVisible(WindowInsetsCompat.Type.ime()) == true
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            repeat(12) {
                if (reallyVisible()) {
                    hintToast = "键盘已直连：打字即刻进画面"
                    failureToast = false
                    return@launch
                }
                anchor.requestFocus()
                imm?.showSoftInput(anchor, InputMethodManager.SHOW_IMPLICIT)
                delay(120)
            }
            if (failureToast) {
                hintToast = "键盘未能弹出，请再点一次键盘按钮"
            }
        }
    }

    LaunchedEffect(keyboardMode, keyboardShowTick) {
        if (keyboardMode && keyboardShowTick > 0) {
            // 打字本身就是接管行为，没接管就先接管，避免输入被服务端挡掉
            if (!takenOver && isRunning && !isFrozen) {
                userManuallyReleased = false
                releasedOnExit = false
                takenOver = true
                onTakeover()
            }
            directSynced = ""
            imeAnchor?.replaceTextSilently("")
            requestIme(showFailureToast = true)
        } else if (!keyboardMode) {
            hideIme()
        }
    }

    // 控制层常驻（用户要求）：竖屏顶部横排、横屏左侧竖排，不再 5 秒自动收起

    LaunchedEffect(hintToast) {
        if (hintToast != null) {
            delay(1800)
            hintToast = null
        }
    }

    val curXState by rememberUpdatedState(cursorX)
    val curYState by rememberUpdatedState(cursorY)
    val swState by rememberUpdatedState(screenWidth)
    val shState by rememberUpdatedState(screenHeight)
    val takenOverState by rememberUpdatedState(takenOver && isRunning && !isFrozen)
    val isRunningState by rememberUpdatedState(isRunning)
    val zoomState by rememberUpdatedState(zoom)
    val panXState by rememberUpdatedState(panX)
    val panYState by rememberUpdatedState(panY)

    val fullscreenContent: @Composable () -> Unit = {
        val hostView = LocalView.current

        // 在非 Dialog 根浮层模式下，直接拦截系统返回键退出全屏
        if (!useDialogFallback) {
            BackHandler(enabled = true) { handleExitFullscreen() }
        }

        // 横竖屏统一：直接驱动宿主 Activity（或回退 Dialog）窗口铺满物理屏四边（含状态栏、导航栏、挖孔区）。
        // 这样无论竖屏还是横屏，黑边都会 100% 铺满整个物理屏，绝不露出下层聊天页白边。
        DisposableEffect(hostView, activity, useDialogFallback) {
            var targetWindow: android.view.Window? = null
            var prevCutoutMode: Int? = null
            var prevDecorBg: android.graphics.drawable.Drawable? = null
            var prevLightStatus: Boolean? = null
            var prevLightNav: Boolean? = null
            var prevStatusColor: Int? = null
            var prevNavColor: Int? = null
            var prevNavContrast: Boolean? = null
            var prevStatusContrast: Boolean? = null

            val applyImmersive = {
                val w = if (useDialogFallback) {
                    runCatching {
                        generateSequence(hostView.parent) { it.parent }
                            .filterIsInstance<DialogWindowProvider>()
                            .firstOrNull()?.window
                    }.getOrNull()
                } else {
                    activity?.window
                }
                if (w != null) {
                    if (targetWindow == null) {
                        targetWindow = w
                        prevDecorBg = w.decorView.background
                        @Suppress("DEPRECATION")
                        prevStatusColor = w.statusBarColor
                        @Suppress("DEPRECATION")
                        prevNavColor = w.navigationBarColor
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                            prevCutoutMode = w.attributes.layoutInDisplayCutoutMode
                        }
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                            prevNavContrast = w.isNavigationBarContrastEnforced
                            prevStatusContrast = w.isStatusBarContrastEnforced
                        }
                        val ctrl = WindowInsetsControllerCompat(w, w.decorView)
                        prevLightStatus = ctrl.isAppearanceLightStatusBars
                        prevLightNav = ctrl.isAppearanceLightNavigationBars
                    }
                    WindowCompat.setDecorFitsSystemWindows(w, false)
                    if (useDialogFallback) {
                        w.setLayout(
                            WindowManager.LayoutParams.MATCH_PARENT,
                            WindowManager.LayoutParams.MATCH_PARENT,
                        )
                        w.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
                        w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                        w.setDimAmount(0f)
                        w.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.BLACK))
                    }
                    w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                        w.attributes = w.attributes.apply {
                            layoutInDisplayCutoutMode =
                                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                                } else {
                                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                                }
                        }
                    }
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                        w.isNavigationBarContrastEnforced = false
                        w.isStatusBarContrastEnforced = false
                    }
                    w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
                    @Suppress("DEPRECATION")
                    w.statusBarColor = android.graphics.Color.TRANSPARENT
                    @Suppress("DEPRECATION")
                    w.navigationBarColor = android.graphics.Color.TRANSPARENT
                    w.decorView.setBackgroundColor(android.graphics.Color.BLACK)
                    WindowInsetsControllerCompat(w, w.decorView).apply {
                        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                        isAppearanceLightStatusBars = false
                        isAppearanceLightNavigationBars = false
                        hide(WindowInsetsCompat.Type.systemBars())
                    }
                }
            }

            hostView.post(applyImmersive)
            onDispose {
                targetWindow?.let { w ->
                    if (useDialogFallback) {
                        w.clearFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
                    }
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P && prevCutoutMode != null) {
                        w.attributes = w.attributes.apply {
                            layoutInDisplayCutoutMode = prevCutoutMode!!
                        }
                    }
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                        prevNavContrast?.let { w.isNavigationBarContrastEnforced = it }
                        prevStatusContrast?.let { w.isStatusBarContrastEnforced = it }
                    }
                    w.decorView.background = prevDecorBg
                    @Suppress("DEPRECATION")
                    if (prevStatusColor != null) w.statusBarColor = prevStatusColor!!
                    @Suppress("DEPRECATION")
                    if (prevNavColor != null) w.navigationBarColor = prevNavColor!!
                    WindowInsetsControllerCompat(w, w.decorView).apply {
                        prevLightStatus?.let { isAppearanceLightStatusBars = it }
                        prevLightNav?.let { isAppearanceLightNavigationBars = it }
                        show(WindowInsetsCompat.Type.systemBars())
                    }
                }
            }
        }

        // 横竖屏切换或系统旋转后再次隐藏系统栏并维持挖孔铺满，防止部分 OEM 旋转时恢复系统栏留白
        LaunchedEffect(isLandscape, configuration.orientation) {
            val w = activity?.window ?: return@LaunchedEffect
            hostView.post {
                WindowCompat.setDecorFitsSystemWindows(w, false)
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                    w.attributes = w.attributes.apply {
                        layoutInDisplayCutoutMode =
                            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                            } else {
                                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                            }
                    }
                }
                w.decorView.setBackgroundColor(android.graphics.Color.BLACK)
                WindowInsetsControllerCompat(w, w.decorView).apply {
                    systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    isAppearanceLightStatusBars = false
                    isAppearanceLightNavigationBars = false
                    hide(WindowInsetsCompat.Type.systemBars())
                }
            }
        }

        // 实时读取系统挖孔安全区 + 挖孔矩形：旋转/隐藏状态栏后仍能准确避开前置摄像头
        val cutoutInsets = WindowInsets.displayCutout
        val statusBarTopPx = WindowInsets.statusBars.getTop(density)
        val safeCutoutLeftPx = cutoutInsets.getLeft(density, layoutDirection)
        val safeCutoutTopPx = cutoutInsets.getTop(density)
        val safeCutoutRightPx = cutoutInsets.getRight(density, layoutDirection)
        val safeCutoutBottomPx = cutoutInsets.getBottom(density)

        Surface(
            color = Color.Black,
            modifier = Modifier.fillMaxSize(),
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black),
            ) {
                val viewportW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
                val viewportH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
                val vpWState by rememberUpdatedState(viewportW)
                val vpHState by rememberUpdatedState(viewportH)

                val cutoutBoundingRects = remember(
                    configuration.orientation,
                    constraints.maxWidth,
                    constraints.maxHeight,
                    safeCutoutLeftPx,
                    safeCutoutTopPx,
                    safeCutoutRightPx,
                    safeCutoutBottomPx,
                ) {
                    val rootInsets = ViewCompat.getRootWindowInsets(activity?.window?.decorView ?: hostView)
                    rootInsets?.displayCutout?.boundingRects.orEmpty().map { r ->
                        ScreenCutout(left = r.left, top = r.top, right = r.right, bottom = r.bottom)
                    }
                }
                val hudGapPx = with(density) { 8.dp.roundToPx() }
                val hudInsetsPx = CutoutAvoidance.resolveFullscreenHudInsetsPx(
                    screenWidth = constraints.maxWidth,
                    screenHeight = constraints.maxHeight,
                    safeInsetLeft = safeCutoutLeftPx,
                    safeInsetTop = safeCutoutTopPx,
                    safeInsetRight = safeCutoutRightPx,
                    safeInsetBottom = safeCutoutBottomPx,
                    statusBarTop = statusBarTopPx,
                    boundingRects = cutoutBoundingRects,
                    gapPx = hudGapPx,
                )
                val hudStartDp = with(density) { hudInsetsPx.start.toDp() }
                val hudTopDp = with(density) { hudInsetsPx.top.toDp() }
                val hudEndDp = with(density) { hudInsetsPx.end.toDp() }
                val hudBottomDp = with(density) { hudInsetsPx.bottom.toDp() }

                // 横竖屏变化时重新钳制镜头偏移，避免越界
                LaunchedEffect(viewportW, viewportH, screenWidth, screenHeight, zoom) {
                    val (cx, cy) = VirtualScreenCameraMath.clampPan(
                        viewportW, viewportH, screenWidth, screenHeight, zoom, panX, panY,
                    )
                    panX = cx
                    panY = cy
                }

                // 全屏主交互画布（触控模式直触远端画面 / 虚拟指针模式整屏触控板）
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(bot.id, inputMode) {
                            var lastTapUpMs = 0L
                            val touchMode = inputMode == VirtualScreenInputMode.TOUCH
                            awaitEachGesture {
                                val firstDown = awaitFirstDown(requireUnconsumed = false)
                                val downPos = firstDown.position
                                val downTimeMs = System.currentTimeMillis()

                                var mode = FullscreenGestureMode.NONE
                                var longPressJob: Job? = null
                                var totalSingleMovePx = 0f
                                var lastSendMs = 0L
                                var localX = curXState
                                var localY = curYState
                                var localZoom = zoomState
                                var localPanX = panXState
                                var localPanY = panYState
                                var lastUpPos: Offset? = null

                                // 触控模式：把视口落点映射成远端屏幕坐标（随缩放/平移保持一致）
                                fun remotePointAt(pos: Offset): Offset {
                                    val m = VirtualScreenCameraMath.computeMetrics(
                                        vpWState, vpHState, swState, shState, zoomState, panXState, panYState,
                                    )
                                    return VirtualScreenCameraMath.viewportToCursor(
                                        m, swState, shState, pos.x, pos.y,
                                    )
                                }
                                val downMetrics = VirtualScreenCameraMath.computeMetrics(
                                    vpWState, vpHState, swState, shState, zoomState, panXState, panYState,
                                )
                                val downInsideContent = VirtualScreenCameraMath.isInsideContent(
                                    downMetrics, downPos.x, downPos.y,
                                )
                                val downRemote = if (touchMode && downInsideContent) {
                                    VirtualScreenCameraMath.viewportToCursor(
                                        downMetrics, swState, shState, downPos.x, downPos.y,
                                    )
                                } else {
                                    Offset(localX, localY)
                                }
                                var remoteX = downRemote.x
                                var remoteY = downRemote.y

                                // 双指追踪变量
                                var initSpan = 0f
                                var prevSpan = 0f
                                var initCentroid = Offset.Zero
                                var prevCentroid = Offset.Zero
                                var scrollAccum = 0f
                                var maxPointers = 1

                                fun cancelLongPress() {
                                    longPressJob?.cancel()
                                    longPressJob = null
                                }

                                if (takenOverState) {
                                    longPressJob = scope.launch {
                                        delay(if (touchMode) 420L else 320L)
                                        if (mode == FullscreenGestureMode.NONE) {
                                            if (touchMode) {
                                                if (!downInsideContent) return@launch
                                                // 触控模式：单指长按 = 在落点右键单击
                                                mode = FullscreenGestureMode.TOUCH_LONG_PRESS_CONSUMED
                                                pointerVisual = PointerVisualState.RIGHT_CLICK
                                                touchPoint = downPos
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                onCursorChange(downRemote.x, downRemote.y)
                                                onSendInput(buildJsonObject {
                                                    put("kind", "click")
                                                    put("x", downRemote.x.roundToInt())
                                                    put("y", downRemote.y.roundToInt())
                                                    put("button", 3)
                                                })
                                                scope.launch {
                                                    delay(260)
                                                    if (pointerVisual == PointerVisualState.RIGHT_CLICK) {
                                                        pointerVisual = PointerVisualState.IDLE
                                                        touchPoint = null
                                                    }
                                                }
                                            } else {
                                                mode = FullscreenGestureMode.LONG_PRESS_READY
                                                pointerVisual = PointerVisualState.LONG_PRESS_READY
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            }
                                        }
                                    }
                                }

                                try {
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val pressed = event.changes.filter { it.pressed }
                                        if (pressed.size > maxPointers) maxPointers = pressed.size
                                        if (pressed.isEmpty()) {
                                            lastUpPos = event.changes.firstOrNull { it.id == firstDown.id }?.position
                                                ?: event.changes.firstOrNull()?.position
                                            break
                                        }

                                        if (pressed.size >= 2) {
                                            cancelLongPress()
                                            if (mode == FullscreenGestureMode.DRAGGING) {
                                                onSendInput(buildJsonObject {
                                                    put("kind", "mouseup")
                                                    put("x", localX.roundToInt())
                                                    put("y", localY.roundToInt())
                                                    put("button", 1)
                                                })
                                                pointerVisual = PointerVisualState.IDLE
                                            } else if (mode == FullscreenGestureMode.TOUCH_DRAGGING) {
                                                // 拖拽中第二指落下：先收尾左键，再按双指手势处理
                                                onSendInput(buildJsonObject {
                                                    put("kind", "mouseup")
                                                    put("x", remoteX.roundToInt())
                                                    put("y", remoteY.roundToInt())
                                                    put("button", 1)
                                                })
                                                pointerVisual = PointerVisualState.IDLE
                                                touchPoint = null
                                            }
                                            val p0 = pressed[0].position
                                            val p1 = pressed[1].position
                                            val curSpan = hypot((p1.x - p0.x).toDouble(), (p1.y - p0.y).toDouble()).toFloat()
                                            val curCentroid = Offset((p0.x + p1.x) / 2f, (p0.y + p1.y) / 2f)

                                            if (mode != FullscreenGestureMode.TWO_FINGER_DECIDING &&
                                                mode != FullscreenGestureMode.TWO_FINGER_SCROLL &&
                                                mode != FullscreenGestureMode.TWO_FINGER_ZOOM
                                            ) {
                                                mode = FullscreenGestureMode.TWO_FINGER_DECIDING
                                                initSpan = curSpan
                                                prevSpan = curSpan
                                                initCentroid = curCentroid
                                                prevCentroid = curCentroid
                                                scrollAccum = 0f
                                            } else {
                                                if (mode == FullscreenGestureMode.TWO_FINGER_DECIDING) {
                                                    val spanDiff = abs(curSpan - initSpan)
                                                    val spanRatio = if (initSpan > 1f) abs(curSpan / initSpan - 1f) else 0f
                                                    val dyFromInit = abs(curCentroid.y - initCentroid.y)
                                                    when (
                                                        decideTwoFingerGesture(
                                                            touchMode = touchMode,
                                                            takenOver = takenOverState,
                                                            spanDiff = spanDiff,
                                                            spanRatio = spanRatio,
                                                            verticalMove = dyFromInit,
                                                        )
                                                    ) {
                                                        TwoFingerGestureKind.ZOOM ->
                                                            mode = FullscreenGestureMode.TWO_FINGER_ZOOM
                                                        TwoFingerGestureKind.SCROLL ->
                                                            mode = FullscreenGestureMode.TWO_FINGER_SCROLL
                                                        TwoFingerGestureKind.PENDING -> Unit
                                                    }
                                                }

                                                when (mode) {
                                                    FullscreenGestureMode.TWO_FINGER_ZOOM -> {
                                                        val factor = if (prevSpan > 1f) (curSpan / prevSpan) else 1f
                                                        val newZoom = (localZoom * factor).coerceIn(
                                                            VirtualScreenCameraMath.MIN_ZOOM,
                                                            VirtualScreenCameraMath.MAX_ZOOM,
                                                        )
                                                        val zoomScaleRatio = if (localZoom > 0.001f) newZoom / localZoom else 1f
                                                        val centerOffsetX = curCentroid.x - vpWState / 2f
                                                        val centerOffsetY = curCentroid.y - vpHState / 2f
                                                        val panDelta = curCentroid - prevCentroid
                                                        val rawPanX = localPanX * zoomScaleRatio + centerOffsetX * (1f - zoomScaleRatio) + panDelta.x
                                                        val rawPanY = localPanY * zoomScaleRatio + centerOffsetY * (1f - zoomScaleRatio) + panDelta.y
                                                        val (clampedX, clampedY) = VirtualScreenCameraMath.clampPan(
                                                            vpWState, vpHState, swState, shState, newZoom, rawPanX, rawPanY,
                                                        )
                                                        localZoom = newZoom
                                                        localPanX = clampedX
                                                        localPanY = clampedY
                                                        zoom = newZoom
                                                        panX = clampedX
                                                        panY = clampedY
                                                    }
                                                    FullscreenGestureMode.TWO_FINGER_SCROLL -> {
                                                        val dy = curCentroid.y - prevCentroid.y
                                                        scrollAccum += dy
                                                        val now = System.currentTimeMillis()
                                                        if (abs(scrollAccum) >= 24f && now - lastSendMs >= 75L) {
                                                            // 自然滚动：双指向上滑 (dy < 0) 查看下方内容 -> clicks > 0 (X11 button 5)
                                                            val clicks = if (scrollAccum < 0f) 2 else -2
                                                            scrollAccum = 0f
                                                            lastSendMs = now
                                                            val scrollPos = if (touchMode) remotePointAt(curCentroid) else Offset(localX, localY)
                                                            onSendInput(buildJsonObject {
                                                                put("kind", "scroll")
                                                                put("x", scrollPos.x.roundToInt())
                                                                put("y", scrollPos.y.roundToInt())
                                                                put("clicks", clicks)
                                                            })
                                                        }
                                                    }
                                                    else -> {}
                                                }
                                                prevSpan = curSpan
                                                prevCentroid = curCentroid
                                            }
                                            pressed.forEach { it.consume() }
                                        } else {
                                            // 单指事件处理
                                            if (mode == FullscreenGestureMode.TWO_FINGER_DECIDING ||
                                                mode == FullscreenGestureMode.TWO_FINGER_SCROLL ||
                                                mode == FullscreenGestureMode.TWO_FINGER_ZOOM
                                            ) {
                                                // 双指刚抬起一根，避免误触发单指漂移
                                                pressed.first().consume()
                                                continue
                                            }

                                            val ch = pressed.first()
                                            val delta = ch.position - ch.previousPosition
                                            if (delta != Offset.Zero) {
                                                val stepDist = delta.getDistance()
                                                totalSingleMovePx += stepDist

                                                if (!takenOverState) {
                                                    // 未接管：仅允许放大后的画面平移浏览，不发送任何鼠标指令
                                                    if (localZoom > 1.01f) {
                                                        val (cx, cy) = VirtualScreenCameraMath.clampPan(
                                                            vpWState, vpHState, swState, shState,
                                                            localZoom, localPanX + delta.x, localPanY + delta.y,
                                                        )
                                                        localPanX = cx
                                                        localPanY = cy
                                                        panX = cx
                                                        panY = cy
                                                    }
                                                    ch.consume()
                                                    continue
                                                }

                                                if (touchMode) {
                                                    when (mode) {
                                                        FullscreenGestureMode.NONE -> {
                                                            if (totalSingleMovePx > 10f) {
                                                                cancelLongPress()
                                                                if (downInsideContent) {
                                                                    // 触控模式：单指按住并滑动 = 从落点开始拖拽
                                                                    mode = FullscreenGestureMode.TOUCH_DRAGGING
                                                                    pointerVisual = PointerVisualState.DRAGGING
                                                                    touchPoint = ch.position
                                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                                    val now = System.currentTimeMillis()
                                                                    lastSendMs = now
                                                                    val curRemote = remotePointAt(ch.position)
                                                                    remoteX = curRemote.x
                                                                    remoteY = curRemote.y
                                                                    onCursorChange(downRemote.x, downRemote.y)
                                                                    onSendInput(buildJsonObject {
                                                                        put("kind", "mousedown")
                                                                        put("x", downRemote.x.roundToInt())
                                                                        put("y", downRemote.y.roundToInt())
                                                                        put("button", 1)
                                                                    })
                                                                    onSendInput(buildJsonObject {
                                                                        put("kind", "move")
                                                                        put("x", remoteX.roundToInt())
                                                                        put("y", remoteY.roundToInt())
                                                                    })
                                                                } else {
                                                                    mode = FullscreenGestureMode.IGNORED
                                                                }
                                                            }
                                                        }
                                                        FullscreenGestureMode.TOUCH_DRAGGING -> {
                                                            val curRemote = remotePointAt(ch.position)
                                                            remoteX = curRemote.x
                                                            remoteY = curRemote.y
                                                            touchPoint = ch.position
                                                            onCursorChange(remoteX, remoteY)
                                                            val now = System.currentTimeMillis()
                                                            if (now - lastSendMs >= 50L) {
                                                                lastSendMs = now
                                                                onSendInput(buildJsonObject {
                                                                    put("kind", "move")
                                                                    put("x", remoteX.roundToInt())
                                                                    put("y", remoteY.roundToInt())
                                                                })
                                                            }
                                                        }
                                                        FullscreenGestureMode.TOUCH_LONG_PRESS_CONSUMED,
                                                        FullscreenGestureMode.IGNORED -> {}
                                                        else -> {}
                                                    }
                                                } else {
                                                    if (mode == FullscreenGestureMode.NONE && totalSingleMovePx > 10f) {
                                                        cancelLongPress()
                                                        mode = FullscreenGestureMode.MOVE_CURSOR
                                                    } else if (mode == FullscreenGestureMode.LONG_PRESS_READY &&
                                                        (ch.position - downPos).getDistance() > 10f
                                                    ) {
                                                        // 长按后滑动 -> 拖拽（先发左键按下 mousedown）
                                                        mode = FullscreenGestureMode.DRAGGING
                                                        pointerVisual = PointerVisualState.DRAGGING
                                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                        onSendInput(buildJsonObject {
                                                            put("kind", "mousedown")
                                                            put("x", localX.roundToInt())
                                                            put("y", localY.roundToInt())
                                                            put("button", 1)
                                                        })
                                                    }

                                                    if (mode == FullscreenGestureMode.MOVE_CURSOR || mode == FullscreenGestureMode.DRAGGING) {
                                                        // 放大时按缩放比自适应微调灵敏度，越放大越精准；整体速度降为 0.5×
                                                        val sens = virtualPointerSensitivity(localZoom)
                                                        localX = (localX + delta.x * sens).coerceIn(0f, (swState - 1).coerceAtLeast(1).toFloat())
                                                        localY = (localY + delta.y * sens).coerceIn(0f, (shState - 1).coerceAtLeast(1).toFloat())
                                                        onCursorChange(localX, localY)

                                                        // Windows App 风格：放大状态下指针靠近视口边缘时，镜头自动跟随指针移动
                                                        if (localZoom > 1.01f) {
                                                            val (nextPanX, nextPanY) = VirtualScreenCameraMath.followCursorEdgePan(
                                                                viewportW = vpWState,
                                                                viewportH = vpHState,
                                                                screenW = swState,
                                                                screenH = shState,
                                                                zoom = localZoom,
                                                                panX = localPanX,
                                                                panY = localPanY,
                                                                cursorX = localX,
                                                                cursorY = localY,
                                                            )
                                                            localPanX = nextPanX
                                                            localPanY = nextPanY
                                                            panX = nextPanX
                                                            panY = nextPanY
                                                        }

                                                        val now = System.currentTimeMillis()
                                                        if (now - lastSendMs >= 50L) {
                                                            lastSendMs = now
                                                            onSendInput(buildJsonObject {
                                                                put("kind", "move")
                                                                put("x", localX.roundToInt())
                                                                put("y", localY.roundToInt())
                                                            })
                                                        }
                                                    }
                                                }
                                                ch.consume()
                                            }
                                        }
                                    }
                                } finally {
                                    cancelLongPress()
                                }

                                // 所有手指均已抬起：收尾动作
                                if (!takenOverState) {
                                    val elapsed = System.currentTimeMillis() - downTimeMs
                                    val tapLimit = if (touchMode) 420L else 320L
                                    if (maxPointers == 1 && totalSingleMovePx < 12f && elapsed < tapLimit && isRunningState) {
                                        hintToast = "点上方「接管」后可触控 · 键盘图标可直接打字进画面"
                                    }
                                    firstDown.consume()
                                    return@awaitEachGesture
                                }

                                if (touchMode) {
                                    when (mode) {
                                        FullscreenGestureMode.TOUCH_DRAGGING -> {
                                            // 拖拽结束：用抬手点补发最终落点，再释放左键
                                            val endPos = lastUpPos
                                            if (endPos != null) {
                                                val curRemote = remotePointAt(endPos)
                                                remoteX = curRemote.x
                                                remoteY = curRemote.y
                                            }
                                            onCursorChange(remoteX, remoteY)
                                            onSendInput(buildJsonObject {
                                                put("kind", "move")
                                                put("x", remoteX.roundToInt())
                                                put("y", remoteY.roundToInt())
                                            })
                                            onSendInput(buildJsonObject {
                                                put("kind", "mouseup")
                                                put("x", remoteX.roundToInt())
                                                put("y", remoteY.roundToInt())
                                                put("button", 1)
                                            })
                                            pointerVisual = PointerVisualState.IDLE
                                            touchPoint = null
                                        }
                                        FullscreenGestureMode.NONE -> {
                                            val elapsed = System.currentTimeMillis() - downTimeMs
                                            if (downInsideContent && maxPointers == 1 && totalSingleMovePx < 12f && elapsed < 420L) {
                                                // 单指轻点 = 左键；连点两下 = 双击
                                                val now = System.currentTimeMillis()
                                                val isDouble = now - lastTapUpMs < 260L
                                                lastTapUpMs = if (isDouble) 0L else now
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                pointerVisual = PointerVisualState.LEFT_CLICK
                                                touchPoint = downPos
                                                onCursorChange(downRemote.x, downRemote.y)
                                                onSendInput(buildJsonObject {
                                                    put("kind", if (isDouble) "dblclick" else "click")
                                                    put("x", downRemote.x.roundToInt())
                                                    put("y", downRemote.y.roundToInt())
                                                    put("button", 1)
                                                })
                                                scope.launch {
                                                    delay(220)
                                                    if (pointerVisual == PointerVisualState.LEFT_CLICK) {
                                                        pointerVisual = PointerVisualState.IDLE
                                                        touchPoint = null
                                                    }
                                                }
                                            } else if (downInsideContent && maxPointers == 1 && totalSingleMovePx < 12f && elapsed >= 420L) {
                                                // 计时器被主线程繁忙错过时兜底：仍按长按右键处理
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                pointerVisual = PointerVisualState.RIGHT_CLICK
                                                touchPoint = downPos
                                                onCursorChange(downRemote.x, downRemote.y)
                                                onSendInput(buildJsonObject {
                                                    put("kind", "click")
                                                    put("x", downRemote.x.roundToInt())
                                                    put("y", downRemote.y.roundToInt())
                                                    put("button", 3)
                                                })
                                                scope.launch {
                                                    delay(260)
                                                    if (pointerVisual == PointerVisualState.RIGHT_CLICK) {
                                                        pointerVisual = PointerVisualState.IDLE
                                                        touchPoint = null
                                                    }
                                                }
                                            }
                                        }
                                        else -> {}
                                    }
                                    firstDown.consume()
                                    return@awaitEachGesture
                                }

                                val cx = localX.roundToInt()
                                val cy = localY.roundToInt()
                                when (mode) {
                                    FullscreenGestureMode.DRAGGING -> {
                                        // 拖拽结束：先同步最终落点再释放左键
                                        onSendInput(buildJsonObject {
                                            put("kind", "move")
                                            put("x", cx)
                                            put("y", cy)
                                        })
                                        onSendInput(buildJsonObject {
                                            put("kind", "mouseup")
                                            put("x", cx)
                                            put("y", cy)
                                            put("button", 1)
                                        })
                                        pointerVisual = PointerVisualState.IDLE
                                    }
                                    FullscreenGestureMode.LONG_PRESS_READY -> {
                                        // 长按未滑动直接松手 -> 右键单击
                                        pointerVisual = PointerVisualState.RIGHT_CLICK
                                        onSendInput(buildJsonObject {
                                            put("kind", "click")
                                            put("x", cx)
                                            put("y", cy)
                                            put("button", 3)
                                        })
                                        scope.launch {
                                            delay(260)
                                            if (pointerVisual == PointerVisualState.RIGHT_CLICK) {
                                                pointerVisual = PointerVisualState.IDLE
                                            }
                                        }
                                    }
                                    FullscreenGestureMode.MOVE_CURSOR -> {
                                        // 移动指针结束：补发最终精确坐标
                                        onSendInput(buildJsonObject {
                                            put("kind", "move")
                                            put("x", cx)
                                            put("y", cy)
                                        })
                                    }
                                    FullscreenGestureMode.NONE -> {
                                        val elapsed = System.currentTimeMillis() - downTimeMs
                                        if (maxPointers == 1 && totalSingleMovePx < 12f && elapsed < 320L) {
                                            // 单击（选中）/ 连点两下（双击）
                                            val now = System.currentTimeMillis()
                                            val isDouble = now - lastTapUpMs < 260L
                                            lastTapUpMs = if (isDouble) 0L else now
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            pointerVisual = PointerVisualState.LEFT_CLICK
                                            onSendInput(buildJsonObject {
                                                put("kind", if (isDouble) "dblclick" else "click")
                                                put("x", cx)
                                                put("y", cy)
                                                put("button", 1)
                                            })
                                            scope.launch {
                                                delay(220)
                                                if (pointerVisual == PointerVisualState.LEFT_CLICK) {
                                                    pointerVisual = PointerVisualState.IDLE
                                                }
                                            }
                                        }
                                    }
                                    else -> {
                                        pointerVisual = PointerVisualState.IDLE
                                    }
                                }
                                firstDown.consume()
                            }
                        },
                ) {
                    if (!isRunning) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                            modifier = Modifier
                                .align(Alignment.Center)
                                .clickable(enabled = !actionBusy) { onStartScreen() }
                                .padding(24.dp),
                        ) {
                            if (actionBusy) {
                                CircularProgressIndicator(modifier = Modifier.size(30.dp), strokeWidth = 2.4.dp, color = LinkBlue)
                                Spacer(Modifier.height(10.dp))
                                Text("正在启动虚拟屏幕…", color = Color(0xFFB4BDCB), fontSize = 13.sp)
                            } else {
                                Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = LinkBlue, modifier = Modifier.size(38.dp))
                                Spacer(Modifier.height(6.dp))
                                Text("点击启动虚拟屏幕", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    } else if (bitmap == null) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                            modifier = Modifier.align(Alignment.Center),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.2.dp, color = LinkBlue)
                            Spacer(Modifier.height(10.dp))
                            Text("正在获取画面…", color = Color(0xFFB4BDCB), fontSize = 12.5.sp)
                        }
                    } else {
                        // 画面图层：按缩放后的目标尺寸直接重采样绘制（FilterQuality.High）。
                        // 之前用 graphicsLayer 缩放，等于把已栅格化的位图再放大，1:1 像素映射被破坏，
                        // 静止区块沿用低质量缓存，表现就是“局部发虚、点一下才清楚”。
                        Canvas(modifier = Modifier.fillMaxSize().alpha(if (isFrozen) 0.55f else 1f)) {
                            val m = VirtualScreenCameraMath.computeMetrics(
                                size.width, size.height, screenWidth, screenHeight, zoom, panX, panY,
                            )
                            drawImage(
                                image = bitmap,
                                srcOffset = IntOffset.Zero,
                                srcSize = IntSize(bitmap.width, bitmap.height),
                                dstOffset = IntOffset(m.left.roundToInt(), m.top.roundToInt()),
                                dstSize = IntSize(
                                    m.drawWidth.roundToInt().coerceAtLeast(1),
                                    m.drawHeight.roundToInt().coerceAtLeast(1),
                                ),
                                filterQuality = FilterQuality.High,
                            )
                        }

                        // 指针 / 触点叠加层（始终保持清晰锐利大小，不受缩放模糊影响）
                        val metrics = VirtualScreenCameraMath.computeMetrics(
                            viewportW, viewportH, screenWidth, screenHeight, zoom, panX, panY,
                        )
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            if (inputMode == VirtualScreenInputMode.POINTER) {
                                val pt = VirtualScreenCameraMath.cursorToViewport(
                                    metrics, screenWidth, screenHeight, cursorX, cursorY,
                                )
                                drawClassicMouseCursor(
                                    tip = pt,
                                    scale = if (takenOver) 1.05f else 0.85f,
                                    visualState = pointerVisual,
                                )
                            } else {
                                touchPoint?.let { tip ->
                                    drawTouchIndicator(tip = tip, visualState = pointerVisual)
                                }
                            }
                        }
                    }
                }

                // —— 控制层常驻：竖屏在屏幕最上方横排，横屏在最左侧竖排；按钮统一 32dp 圆形、同一胶囊配色 ——
                val hudCapsuleColor = Color(0x991C1F26)
                val hudCapsuleBorder = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f))
                val menuLabel = Color(0xFF9AA3B2)
                val menuText = Color(0xFFF2F4F8)

                @Composable
                fun TakeoverButton(iconOnly: Boolean) {
                    Surface(
                        shape = CircleShape,
                        color = if (takenOver) Color(0xE61E9E5A) else Color(0xE62563EB),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)),
                        modifier = Modifier
                            .then(if (iconOnly) Modifier.size(32.dp) else Modifier.height(38.dp))
                            .clip(CircleShape)
                            .clickable(enabled = !actionBusy && isRunning) {
                                if (!takenOver) {
                                    userManuallyReleased = false
                                    releasedOnExit = false
                                    takenOver = true
                                    onTakeover()
                                    hintToast = if (inputMode == VirtualScreenInputMode.TOUCH) {
                                        "已接管：点按左键 · 滑动拖拽 · 长按右键 · 双指上下滚动"
                                    } else {
                                        "已接管：滑动移指针 · 单击左键 · 长按右键 · 长按滑动拖拽 · 双指滚动/缩放"
                                    }
                                } else {
                                    userManuallyReleased = true
                                    takenOver = false
                                    onRelease()
                                    hintToast = "已交还控制权给 BOT"
                                }
                            },
                    ) {
                        if (iconOnly) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Filled.PanTool, contentDescription = "接管/交还", tint = Color.White, modifier = Modifier.size(16.dp))
                            }
                        } else {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 12.dp),
                            ) {
                                Icon(Icons.Filled.PanTool, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = if (takenOver) "交还" else "接管",
                                    color = Color.White,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }

                @Composable
                fun KeyboardButton() {
                    // 用真实 IME 可见性判断：系统手势收起键盘后 keyboardMode 仍为 true
                    val keyboardUp = keyboardMode && imeVisible
                    HudIconButton(
                        icon = if (keyboardUp) Icons.Filled.KeyboardHide else Icons.Filled.Keyboard,
                        description = "调起键盘（直接输入到画面）",
                        active = keyboardUp,
                        enabled = isRunning && !isFrozen,
                    ) {
                        if (keyboardUp) {
                            keyboardMode = false
                            softKeyboard?.hide()
                        } else {
                            keyboardMode = true
                            keyboardShowTick++
                        }
                    }
                }

                @Composable
                fun RotateButton() {
                    HudIconButton(
                        icon = Icons.Filled.ScreenRotation,
                        description = if (isLandscape) "切换竖屏" else "切换横屏",
                        active = isLandscape,
                    ) { isLandscape = !isLandscape }
                }

                @Composable
                fun MoreButton() {
                    Box {
                        HudIconButton(icon = Icons.Filled.MoreHoriz, description = "更多操作") { moreMenuExpanded = true }
                        DropdownMenu(
                            expanded = moreMenuExpanded,
                            onDismissRequest = { moreMenuExpanded = false },
                            // 固定深色卡片：浅色主题下白底+白字会整片看不清
                            containerColor = Color(0xF21C2028),
                            tonalElevation = 0.dp,
                            shadowElevation = 12.dp,
                            border = BorderStroke(1.dp, Color(0x26FFFFFF)),
                            modifier = Modifier.width(248.dp),
                        ) {
                            // 操作模式：触控 / 虚拟指针收在「···」菜单里，默认触控，按 Bot 持久化
                            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                                Text("操作模式", color = menuLabel, fontSize = 11.sp)
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.padding(top = 8.dp),
                                ) {
                                    listOf(
                                        VirtualScreenInputMode.TOUCH to "触控",
                                        VirtualScreenInputMode.POINTER to "虚拟指针",
                                    ).forEach { (value, label) ->
                                        val picked = inputMode == value
                                        Surface(
                                            shape = RoundedCornerShape(999.dp),
                                            color = if (picked) Color(0xFF4D6BFE) else Color(0x1FFFFFFF),
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(999.dp))
                                                .clickable {
                                                    moreMenuExpanded = false
                                                    selectInputMode(value)
                                                },
                                        ) {
                                            Text(
                                                text = label,
                                                color = if (picked) Color.White else Color(0xFFC7CDD8),
                                                fontSize = 12.sp,
                                                fontWeight = if (picked) FontWeight.SemiBold else FontWeight.Normal,
                                                textAlign = TextAlign.Center,
                                                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = if (inputMode == VirtualScreenInputMode.TOUCH) {
                                        "单击左键 · 滑动拖拽 · 长按右键 · 双指上下滚动 · 捏合缩放"
                                    } else {
                                        "滑动移动指针（0.5×）· 单击左键 · 长按右键 · 长按滑动拖拽 · 双指滚动/缩放"
                                    },
                                    color = menuLabel,
                                    fontSize = 10.5.sp,
                                    lineHeight = 15.sp,
                                    modifier = Modifier.padding(top = 8.dp),
                                )
                            }
                            Box(Modifier.padding(horizontal = 14.dp).fillMaxWidth().height(1.dp).background(Color(0x14FFFFFF)))

                            Text("连接状态", color = menuLabel, fontSize = 11.sp, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp))
                            Text(
                                text = streamDiag,
                                color = menuText,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp),
                            )
                            Text(
                                text = "${screenFrameRate}fps · $screenQuality（网关全局）",
                                color = menuLabel,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 6.dp),
                            )
                            Box(Modifier.padding(horizontal = 14.dp).fillMaxWidth().height(1.dp).background(Color(0x14FFFFFF)))

                            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                                Text("画质", color = menuLabel, fontSize = 11.sp)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                                    listOf("high" to "高清", "balanced" to "均衡", "low" to "省流").forEach { (value, label) ->
                                        val picked = screenQuality == value
                                        Surface(
                                            shape = RoundedCornerShape(999.dp),
                                            color = if (picked) Color(0xFF4D6BFE) else Color(0x1FFFFFFF),
                                            modifier = Modifier.weight(1f).clickable { if (!picked) onSetScreenQuality(value) },
                                        ) {
                                            Text(
                                                text = label,
                                                color = if (picked) Color.White else Color(0xFFC7CDD8),
                                                fontSize = 12.sp,
                                                textAlign = TextAlign.Center,
                                                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                            )
                                        }
                                    }
                                }
                                Spacer(Modifier.height(14.dp))
                                Text("帧率", color = menuLabel, fontSize = 11.sp)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                                    listOf(60 to "60", 30 to "30", 15 to "15").forEach { (value, label) ->
                                        val picked = screenFrameRate == value
                                        Surface(
                                            shape = RoundedCornerShape(999.dp),
                                            color = if (picked) Color(0xFF4D6BFE) else Color(0x1FFFFFFF),
                                            modifier = Modifier.weight(1f).clickable { if (!picked) onSetScreenFrameRate(value) },
                                        ) {
                                            Text(
                                                text = "${label} fps",
                                                color = if (picked) Color.White else Color(0xFFC7CDD8),
                                                fontSize = 12.sp,
                                                textAlign = TextAlign.Center,
                                                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                            )
                                        }
                                    }
                                }
                            }
                            Box(Modifier.padding(horizontal = 14.dp).fillMaxWidth().height(1.dp).background(Color(0x14FFFFFF)))

                            DropdownMenuItem(
                                text = { Text("打开终端", color = menuText, fontSize = 13.sp) },
                                leadingIcon = { Icon(Icons.Filled.Terminal, contentDescription = null, tint = menuText, modifier = Modifier.size(18.dp)) },
                                enabled = isRunning && !isFrozen,
                                onClick = {
                                    moreMenuExpanded = false
                                    onSendInput(buildJsonObject { put("kind", "open_app"); put("app", "terminal") })
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("重置缩放 (1.0x)", color = menuText, fontSize = 13.sp) },
                                leadingIcon = { Icon(Icons.Filled.Refresh, contentDescription = null, tint = menuText, modifier = Modifier.size(18.dp)) },
                                onClick = {
                                    moreMenuExpanded = false
                                    zoom = 1f
                                    panX = 0f
                                    panY = 0f
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("紧急制动", color = Color(0xFFF87171), fontSize = 13.sp) },
                                leadingIcon = { Icon(Icons.Filled.Stop, contentDescription = null, tint = Color(0xFFF87171), modifier = Modifier.size(18.dp)) },
                                onClick = {
                                    moreMenuExpanded = false
                                    userManuallyReleased = true
                                    takenOver = false
                                    onBrake()
                                },
                            )
                        }
                    }
                }

                if (isLandscape) {
                    // 横屏：最左侧竖排工具轨，自动避让左侧前置摄像头挖孔与上下圆角，不遮挡按钮
                    Surface(
                        shape = RoundedCornerShape(22.dp),
                        color = hudCapsuleColor,
                        border = hudCapsuleBorder,
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .padding(
                                start = hudStartDp,
                                top = hudTopDp,
                                bottom = hudBottomDp,
                            ),
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(4.dp),
                        ) {
                            HudIconButton(icon = Icons.Filled.Close, description = "关闭全屏") { handleExitFullscreen() }
                            Box(contentAlignment = Alignment.BottomEnd, modifier = Modifier.padding(vertical = 2.dp)) {
                                BotAvatarView(
                                    prefs = bot.effectiveAvatarPrefs(),
                                    stateKey = if (bot.running) "working" else "idle",
                                    animated = false,
                                    modifier = Modifier.size(24.dp),
                                )
                                Box(
                                    Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(
                                            when {
                                                !isRunning -> Color(0xFF9CA3AF)
                                                takenOver -> Color(0xFFF59E0B)
                                                else -> Color(0xFF22C55E)
                                            },
                                        ),
                                )
                            }
                            Box(Modifier.width(22.dp).height(1.dp).background(Color(0x14FFFFFF)))
                            TakeoverButton(iconOnly = true)
                            KeyboardButton()
                            RotateButton()
                            MoreButton()
                        }
                    }
                } else {
                    // 竖屏：最上方横排，整体下沉到摄像头挖孔安全区下方（隐藏状态栏后仍严格避让居中/角部打孔）
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .padding(
                                top = hudTopDp,
                                start = maxOf(12.dp, hudStartDp),
                                end = maxOf(12.dp, hudEndDp),
                            ),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = hudCapsuleColor,
                            border = hudCapsuleBorder,
                            modifier = Modifier.weight(1f, fill = false),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(start = 3.dp, end = 10.dp, top = 3.dp, bottom = 3.dp),
                            ) {
                                HudIconButton(icon = Icons.Filled.Close, description = "关闭全屏") { handleExitFullscreen() }
                                Box(
                                    Modifier
                                        .padding(horizontal = 7.dp)
                                        .width(1.dp)
                                        .height(16.dp)
                                        .background(Color.White.copy(alpha = 0.14f)),
                                )
                                BotAvatarView(
                                    prefs = bot.effectiveAvatarPrefs(),
                                    stateKey = if (bot.running) "working" else "idle",
                                    animated = false,
                                    modifier = Modifier.size(20.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = bot.name,
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 72.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Box(
                                    Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(
                                            when {
                                                !isRunning -> Color(0xFF9CA3AF)
                                                takenOver -> Color(0xFFF59E0B)
                                                else -> Color(0xFF22C55E)
                                            },
                                        ),
                                )
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            TakeoverButton(iconOnly = false)
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = hudCapsuleColor,
                                border = hudCapsuleBorder,
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(3.dp)) {
                                    KeyboardButton()
                                    RotateButton()
                                    MoreButton()
                                }
                            }
                        }
                    }
                }

                // 缩放重置提示：独立胶囊，避开控制条与摄像头挖孔
                if (zoom > 1.04f) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = Color(0xAA2563EB),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(
                                top = if (isLandscape) maxOf(10.dp, hudTopDp) else hudTopDp + 48.dp,
                                start = if (isLandscape) hudStartDp + 48.dp else hudStartDp,
                                end = hudEndDp,
                            )
                            .clip(RoundedCornerShape(999.dp))
                            .clickable {
                                zoom = 1f
                                panX = 0f
                                panY = 0f
                            },
                    ) {
                        Text(
                            text = String.format("%.1fx 点我重置", zoom),
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                        )
                    }
                }

                // 隐藏的原生 EditText：它是 IME 真正绑定的编辑控件，2dp + 近乎全透明，不占画面。
                // 用原生控件而不是 BasicTextField，是因为系统收起键盘后 Compose 的
                // keyboardController.show() 会失效；直接对焦点 EditText 调 IMM 才可靠。
                AndroidView(
                    factory = { ctx ->
                        ImeAnchorEditText(ctx).also { anchor ->
                            anchor.onCommittedText = { newText -> onDirectTextChange(newText) }
                            anchor.onBackspaceAtStart = {
                                if (keyboardMode) sendRemoteKey("BackSpace")
                            }
                            imeAnchor = anchor
                        }
                    },
                    update = { anchor ->
                        anchor.onCommittedText = { newText -> onDirectTextChange(newText) }
                        anchor.onBackspaceAtStart = {
                            if (keyboardMode) sendRemoteKey("BackSpace")
                        }
                    },
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .size(2.dp)
                        .alpha(0.02f),
                )

                // 键盘直连时的快捷条：贴在 IME 上沿，不占远程画面；Ctrl 可点一下再点其他键组合
                AnimatedVisibility(
                    visible = keyboardMode && imeVisible,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.align(Alignment.BottomCenter),
                ) {
                    Surface(
                        color = Color(0xF0141820),
                        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .imePadding()
                            .navigationBarsPadding(),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier
                                .horizontalScroll(rememberScrollState())
                                .padding(
                                    start = maxOf(10.dp, hudStartDp),
                                    end = maxOf(10.dp, hudEndDp),
                                    top = 8.dp,
                                    bottom = 8.dp,
                                ),
                        ) {
                            Text(
                                text = "直连键入",
                                color = Color(0xFF8FD3A0),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            RemoteKeyChip("Esc", onClick = { tapRemoteKey("Escape") })
                            RemoteKeyChip("Tab", onClick = { tapRemoteKey("Tab") })
                            RemoteKeyChip(
                                label = if (ctrlArmed) "Ctrl ●" else "Ctrl",
                                highlighted = ctrlArmed,
                                onClick = { ctrlArmed = !ctrlArmed },
                            )
                            RemoteKeyChip("←", onClick = { tapRemoteKey("Left") })
                            RemoteKeyChip("↑", onClick = { tapRemoteKey("Up") })
                            RemoteKeyChip("↓", onClick = { tapRemoteKey("Down") })
                            RemoteKeyChip("→", onClick = { tapRemoteKey("Right") })
                            RemoteKeyChip("回车", onClick = { tapRemoteKey("Return") })
                            RemoteKeyChip("收起键盘", highlighted = true, onClick = { keyboardMode = false })
                        }
                    }
                }

                // 轻提示胶囊（自动淡出，不常驻遮挡画面，横屏避让摄像头）
                AnimatedVisibility(
                    visible = !hintToast.isNullOrBlank(),
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(
                            bottom = maxOf(26.dp, hudBottomDp + 12.dp),
                            start = maxOf(20.dp, hudStartDp),
                            end = maxOf(20.dp, hudEndDp),
                        ),
                ) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = Color(0xCC1E2430),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
                    ) {
                        Text(
                            text = hintToast.orEmpty(),
                            color = Color.White,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                        )
                    }
                }
            }
        }
    }

    if (useDialogFallback) {
        Dialog(
            onDismissRequest = handleExitFullscreen,
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
            ),
        ) {
            fullscreenContent()
        }
    } else {
        fullscreenContent()
    }

}

/** 全屏 HUD 里的等尺寸小圆图标按钮：active 时蓝底，禁用时淡白。 */
@Composable
internal fun HudIconButton(
    icon: ImageVector,
    description: String,
    active: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(32.dp)
            .clip(CircleShape)
            .background(if (active) Color(0xFF4D6BFE) else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = Color.White.copy(alpha = if (enabled) 1f else 0.4f),
            modifier = Modifier.size(18.dp),
        )
    }
}

/** 键盘直连条上的小芯片按钮。 */
@Composable
internal fun RemoteKeyChip(label: String, highlighted: Boolean = false, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (highlighted) Color(0xFF2563EB) else Color(0x22FFFFFF),
        border = BorderStroke(1.dp, Color.White.copy(alpha = if (highlighted) 0.35f else 0.10f)),
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            color = Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
        )
    }
}

/**
 * 绘制经典桌面鼠标箭头指针（黑芯白描边，尖端精确落在 [tip]），
 * 并根据点击 / 右键 / 长按 / 拖拽状态呈现轻反馈光环。
 */
internal fun androidx.compose.ui.graphics.drawscope.DrawScope.drawClassicMouseCursor(
    tip: Offset,
    scale: Float = 1f,
    visualState: PointerVisualState = PointerVisualState.IDLE,
) {
    when (visualState) {
        PointerVisualState.LEFT_CLICK -> {
            drawCircle(
                color = Color(0xFF38BDF8).copy(alpha = 0.55f),
                radius = 18f * scale,
                center = tip,
                style = Stroke(width = 2.6f),
            )
        }
        PointerVisualState.RIGHT_CLICK -> {
            drawCircle(
                color = Color(0xFFF59E0B).copy(alpha = 0.7f),
                radius = 20f * scale,
                center = tip,
                style = Stroke(width = 3f),
            )
        }
        PointerVisualState.LONG_PRESS_READY -> {
            drawCircle(
                color = Color(0xFFF59E0B).copy(alpha = 0.35f),
                radius = 18f * scale,
                center = tip,
            )
            drawCircle(
                color = Color(0xFFF59E0B),
                radius = 18f * scale,
                center = tip,
                style = Stroke(width = 2.5f),
            )
        }
        PointerVisualState.DRAGGING -> {
            drawCircle(
                color = Color(0xFF3B82F6).copy(alpha = 0.35f),
                radius = 16f * scale,
                center = tip,
            )
            drawCircle(
                color = Color(0xFF60A5FA),
                radius = 16f * scale,
                center = tip,
                style = Stroke(width = 2.2f),
            )
        }
        PointerVisualState.IDLE -> {}
    }

    val s = 15f * scale
    val path = Path().apply {
        moveTo(tip.x, tip.y)
        lineTo(tip.x, tip.y + 1.55f * s)
        lineTo(tip.x + 0.42f * s, tip.y + 1.18f * s)
        lineTo(tip.x + 0.72f * s, tip.y + 1.72f * s)
        lineTo(tip.x + 0.96f * s, tip.y + 1.58f * s)
        lineTo(tip.x + 0.66f * s, tip.y + 1.04f * s)
        lineTo(tip.x + 1.15f * s, tip.y + 1.02f * s)
        close()
    }
    val fillColor = when (visualState) {
        PointerVisualState.DRAGGING -> Color(0xFF2563EB)
        PointerVisualState.LONG_PRESS_READY -> Color(0xFFD97706)
        else -> Color(0xFF111827)
    }
    drawPath(path = path, color = Color.White, style = Stroke(width = 3.2f * scale))
    drawPath(path = path, color = fillColor, style = Fill)
}

/** 触控模式的触点反馈：轻点 / 拖拽 / 长按右键分别用不同色环提示落点。 */
internal fun androidx.compose.ui.graphics.drawscope.DrawScope.drawTouchIndicator(
    tip: Offset,
    visualState: PointerVisualState = PointerVisualState.IDLE,
) {
    val (accent, radius) = when (visualState) {
        PointerVisualState.RIGHT_CLICK -> Color(0xFFF59E0B) to 24f
        PointerVisualState.LEFT_CLICK -> Color(0xFF38BDF8) to 20f
        PointerVisualState.DRAGGING -> Color(0xFF3B82F6) to 22f
        PointerVisualState.LONG_PRESS_READY -> Color(0xFFF59E0B) to 22f
        PointerVisualState.IDLE -> Color.White to 16f
    }
    drawCircle(color = accent.copy(alpha = 0.24f), radius = radius, center = tip)
    drawCircle(
        color = Color.White.copy(alpha = 0.92f),
        radius = radius,
        center = tip,
        style = Stroke(width = 2.2f),
    )
    drawCircle(color = accent.copy(alpha = 0.95f), radius = 4.5f, center = tip)
}

internal class ImeAnchorEditText(context: Context) : EditText(context) {
    var onCommittedText: ((String) -> Unit)? = null
    var onBackspaceAtStart: (() -> Unit)? = null
    private var programmatic = false

    init {
        background = null
        setPadding(0, 0, 0, 0)
        includeFontPadding = false
        setTextColor(android.graphics.Color.TRANSPARENT)
        setHintTextColor(android.graphics.Color.TRANSPARENT)
        isCursorVisible = false
        isFocusable = true
        isFocusableInTouchMode = true
        showSoftInputOnFocus = true
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        imeOptions = EditorInfo.IME_ACTION_NONE
        setSingleLine(false)
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (programmatic || s == null) return
                // 拼音/手写还在组合区时不能把候选字母打到远端，等上屏后再 diff
                if (BaseInputConnection.getComposingSpanStart(s) >= 0) return
                onCommittedText?.invoke(s.toString())
            }
        })
    }

    fun replaceTextSilently(value: String) {
        programmatic = true
        setText(value)
        setSelection(value.length)
        programmatic = false
    }

    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent?): Boolean {
        if (keyCode == android.view.KeyEvent.KEYCODE_DEL && text.isEmpty()) {
            onBackspaceAtStart?.invoke()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun formatVmBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    return if (bytes >= 1024L * 1024L * 1024L) {
        "%.2f GB".format(bytes / (1024.0 * 1024.0 * 1024.0))
    } else {
        "%.1f MB".format(bytes / (1024.0 * 1024.0))
    }
}

private fun formatVmSpeed(bps: Long): String {
    if (bps <= 0L) return ""
    return when {
        bps >= 1024L * 1024L -> "%.1f MB/s".format(bps / (1024.0 * 1024.0))
        bps >= 1024L -> "${bps / 1024L} KB/s"
        else -> "$bps B/s"
    }
}

private fun formatVmEta(etaSec: Int?): String {
    val s = etaSec ?: return ""
    if (s < 0) return ""
    return if (s < 60) "剩余 ${s.coerceAtLeast(1)}s" else "剩余 ${s / 60}m ${s % 60}s"
}

/**
 * Windows WSL2 虚拟屏底座状态、实时镜像下载百分比进度与镜像源延迟测速面板。
 * macOS MicroVM 不再展示该模块（底座标题、镜像测速、下载进度一并移除）。
 */
@Composable
private fun VmProvisioningAndMirrorsSection(
    screenGateway: BotModeModels.BotScreenGatewayInfo,
    mirrorProbing: Boolean,
    vmSetupBusy: Boolean,
    onProbeMirrors: () -> Unit,
    onSetupVm: () -> Unit,
) {
    // macOS MicroVM 直接隐藏整个镜像测速/底座模块
    if (screenGateway.backend == "macos-vz-microvm") return
    val prov = screenGateway.vmProvisioning
    val mirrors = screenGateway.effectiveMirrors
    val showProv = prov != null && (prov.isActive || prov.phase == "reboot_required" || (prov.phase == "error" && prov.error.isNotBlank()))
    val shouldShow = showProv || screenGateway.canOneClickSetup || mirrors.isNotEmpty() || screenGateway.isManagedVm
    if (!shouldShow) return

    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 10.dp, end = 10.dp, bottom = 10.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFFF3F4F6))
            .border(1.dp, BorderLight.copy(alpha = 0.7f), RoundedCornerShape(10.dp))
            .padding(horizontal = 9.dp, vertical = 8.dp),
    ) {
        if (showProv && prov != null) {
            val isError = prov.phase == "error"
            val pct = if (isError) null else prov.percent?.coerceIn(0.0, 100.0)
            val title = if (isError) {
                prov.error.ifBlank { prov.message.ifBlank { "虚拟屏初始化失败" } }
            } else {
                prov.message.ifBlank {
                    when (prov.phase) {
                        "probing", "probing_mirrors" -> "正在测速选择最快镜像源…"
                        "downloading" -> "正在下载虚拟屏镜像"
                        "verifying" -> "正在校验镜像 SHA-256…"
                        "extracting" -> "正在解压虚拟屏组件…"
                        "importing" -> "正在导入独立 WSL2 实例…"
                        "installing_wsl" -> "正在自动启用/更新 WSL2…"
                        "booting" -> "正在启动虚拟屏网关…"
                        "reboot_required" -> "WSL2 已启用，请重启 Windows 生效"
                        else -> "正在准备虚拟屏底座…"
                    }
                }
            }
            Row(
                verticalAlignment = if (isError) Alignment.Top else Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = title,
                    color = if (isError) Color(0xFFDC2626) else TextWhite,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = if (isError) 5 else 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (pct != null) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "${"%.1f".format(pct)}%",
                        color = Color(0xFF2563EB),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }
            if (pct != null) {
                LinearProgressIndicator(
                    progress = { (pct / 100.0).toFloat() },
                    color = Color(0xFF2563EB),
                    trackColor = Color(0xFFDBEAFE),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp)),
                )
            } else if (prov.isActive) {
                LinearProgressIndicator(
                    color = Color(0xFF2563EB),
                    trackColor = Color(0xFFDBEAFE),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(3.dp)),
                )
            }
            val metaParts = buildList {
                if (prov.downloadedBytes > 0L) {
                    val bytesStr = if (prov.totalBytes > 0L) {
                        "${formatVmBytes(prov.downloadedBytes)} / ${formatVmBytes(prov.totalBytes)}"
                    } else {
                        formatVmBytes(prov.downloadedBytes)
                    }
                    add(bytesStr)
                }
                formatVmSpeed(prov.speedBps).takeIf { it.isNotBlank() }?.let(::add)
                formatVmEta(prov.etaSec).takeIf { it.isNotBlank() }?.let(::add)
            }
            if (metaParts.isNotEmpty()) {
                Text(
                    text = metaParts.joinToString(" · "),
                    color = TextGray,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (prov.mirrorName.isNotBlank()) {
                val latStr = prov.mirrorLatencyMs?.let { " (${it}ms)" }.orEmpty()
                Text(
                    text = "当前镜像源：${prov.mirrorName}$latStr",
                    color = TextGray,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // 操作栏：Windows 一键自动启用 WSL2 + 镜像源测速
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = when {
                    screenGateway.isWindowsWsl2 -> "Windows WSL2 底座"
                    else -> "镜像源延迟测速"
                },
                color = TextGray,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (screenGateway.canOneClickSetup) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (vmSetupBusy) Color(0xFF93C5FD) else Color(0xFF2563EB))
                        .clickable(enabled = !vmSetupBusy) { onSetupVm() }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = if (vmSetupBusy) "启用中…" else "一键启用 WSL2",
                        color = Color.White,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.White)
                    .border(1.dp, BorderLight, RoundedCornerShape(6.dp))
                    .clickable(enabled = !mirrorProbing) { onProbeMirrors() }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Text(
                    text = if (mirrorProbing) "测速中…" else "镜像测速",
                    color = TextWhite,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        if (mirrors.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                mirrors.forEachIndexed { idx, m ->
                    val ok = m.reachable && m.latencyMs != null
                    val lat = m.latencyMs
                    val latColor = when {
                        !ok || lat == null -> Color(0xFFEF4444)
                        lat < 300 -> Color(0xFF16A34A)
                        lat < 900 -> Color(0xFFD97706)
                        else -> Color(0xFFDC2626)
                    }
                    val isCurrent = prov?.mirrorName?.isNotBlank() == true && prov.mirrorName == m.name
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(5.dp))
                            .background(if (isCurrent) Color(0xFF3B82F6).copy(alpha = 0.12f) else Color.Transparent)
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = "${if (idx == 0 && ok) "★ " else ""}${m.name}",
                            color = TextWhite,
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (ok && lat != null) "${lat}ms" else "超时",
                            color = latColor,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }
        }
    }
}
