package com.dsh.remote.ui.screens.chat

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.SurfaceTexture
import android.view.HapticFeedbackConstants
import android.view.Surface
import android.view.TextureView
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardHide
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.dsh.remote.gateway.BotModeModels
import com.dsh.remote.gateway.HostScreenStreamState
import com.dsh.remote.ui.screens.LocalSidebarMoving
import com.dsh.remote.ui.screens.LocalSidebarPresence
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.abs
import kotlin.math.roundToInt

private fun Context.findHostActivity(): Activity? {
    var cur: Context? = this
    while (cur is ContextWrapper) {
        if (cur is Activity) return cur
        cur = cur.baseContext
    }
    return null
}

/**
 * 边桌模式（ChatMode.HARNESS）右侧栏顶部卡片，紧贴「主机信息」上方。
 * 集成：物理主屏实时显示（MediaCodec -> TextureView）、一键横屏、接管控制（触控 / 虚拟指针）。
 */
@Composable
internal fun HostScreenSidebarCard(
    hostInfo: BotModeModels.HostScreenInfo?,
    streamState: HostScreenStreamState,
    hostKey: String,
    isUsageTabActive: Boolean,
    toggleBusy: Boolean = false,
    actionError: String? = null,
    onToggleEnabled: (Boolean) -> Unit = {},
    onRefreshState: () -> Unit,
    onOpenStream: () -> Unit,
    onCloseStream: () -> Unit,
    onAttachSurface: (Surface?) -> Unit,
    onDetachSurface: (Surface) -> Unit = { s -> },
    onTakeover: (force: Boolean) -> Unit,
    onRelease: () -> Unit,
    onDismissConflict: () -> Unit,
    onSendInput: (JsonObject, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val sidebarMotion = LocalSidebarMoving.current
    val sidebarPresence = LocalSidebarPresence.current
    var fullscreenOpen by remember { mutableStateOf(false) }
    var fullscreenInitialLandscape by remember { mutableStateOf(false) }

    val enabled = hostInfo?.enabled == true
    val shouldOpen = enabled && (
        fullscreenOpen || (sidebarPresence.rightVisible && !sidebarMotion.moving && isUsageTabActive)
    )
    val shouldClose = !enabled || (!fullscreenOpen && (!sidebarPresence.rightVisible || !isUsageTabActive))
    val latestFullscreenOpen by rememberUpdatedState(fullscreenOpen)

    LaunchedEffect(sidebarPresence.rightVisible, isUsageTabActive) {
        if (sidebarPresence.rightVisible && isUsageTabActive) {
            onRefreshState()
        }
    }

    LaunchedEffect(shouldOpen, shouldClose) {
        if (shouldOpen) {
            onOpenStream()
        } else if (shouldClose) {
            onCloseStream()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            if (!latestFullscreenOpen) onCloseStream()
        }
    }

    val codecPillText = when {
        !enabled -> "未启用"
        streamState.codecName.isNotBlank() ->
            "${streamState.codecName.uppercase()} ${if (streamState.isHardware) "HW" else "SW"}"
        streamState.connected -> "协商中"
        else -> "待连接"
    }
    val pillColor = when {
        !enabled -> TextGray
        streamState.takenOver -> Color(0xFF10B981)
        streamState.connected -> LinkBlue
        else -> TextGray
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = SurfaceWhite,
        border = BorderStroke(0.65.dp, BorderLight.copy(alpha = 0.65f)),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(22.dp)
                        .clip(RoundedCornerShape(7.dp))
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
                    text = "物理主屏幕",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextWhite,
                    maxLines = 1,
                )
                Spacer(Modifier.weight(1f))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(pillColor.copy(alpha = 0.12f))
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = codecPillText,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        color = pillColor,
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.width(6.dp))
                // 远程电源开关：随时远程开启或关闭物理主屏幕共享
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(
                            if (enabled) Color(0x2610B981) else ChipBg.copy(alpha = 0.85f),
                        )
                        .clickable(enabled = !toggleBusy) { onToggleEnabled(!enabled) },
                ) {
                    Icon(
                        imageVector = Icons.Filled.PowerSettingsNew,
                        contentDescription = if (enabled) "关闭远程主屏" else "开启远程主屏",
                        tint = if (enabled) Color(0xFF10B981) else TextGray,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            // 16:9 实时屏幕显示预览区 + 本地指针绘制层
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF07090F))
                    .border(0.75.dp, BorderLight.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                    .clickable(enabled = enabled) {
                        fullscreenInitialLandscape = false
                        fullscreenOpen = true
                    },
            ) {
                if (!fullscreenOpen) {
                    // 提前挂载 TextureView，确保点击「开启屏幕」时 Surface 已就绪，零等待首帧关键帧
                    HostScreenTextureSurface(
                        onAttachSurface = onAttachSurface,
                        onDetachSurface = onDetachSurface,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                if (!enabled) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0xFF07090F))
                            .padding(horizontal = 12.dp),
                    ) {
                        Text(
                            text = "物理主屏幕未开启",
                            color = TextWhite.copy(alpha = 0.85f),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (toggleBusy) LinkBlue.copy(alpha = 0.45f) else LinkBlue)
                                .clickable(enabled = !toggleBusy) { onToggleEnabled(true) }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.PlayArrow,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(14.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = if (toggleBusy) "正在开启…" else "开启屏幕",
                                color = Color.White,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                } else {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        if (streamState.cursorVisible) {
                            drawHostLocalCursor(
                                normX = streamState.cursorX,
                                normY = streamState.cursorY,
                                cursorBitmap = streamState.cursorBitmap,
                                hotspotX = streamState.cursorHotspotX,
                                hotspotY = streamState.cursorHotspotY,
                                scaleFactor = 0.55f,
                            )
                        }
                    }
                    if (streamState.holderLabel.isNotBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(6.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(
                                    if (streamState.takenOver) Color(0xCC1E9E5A) else Color(0xB30F172A),
                                )
                                .padding(horizontal = 7.dp, vertical = 2.5.dp),
                        ) {
                            Text(
                                text = if (streamState.takenOver) "已接管" else "${streamState.holderLabel} 控制中",
                                color = Color.White,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            val errMsg = actionError ?: streamState.errorMessage
            if (!errMsg.isNullOrBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = errMsg,
                    color = Color(0xFFF59E0B),
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (streamState.conflictHolderLabel != null) {
                Spacer(Modifier.height(6.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0x26F59E0B))
                        .padding(horizontal = 9.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = "${streamState.conflictHolderLabel} 接管中",
                        color = TextWhite,
                        fontSize = 10.5.sp,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "取消",
                        color = TextGray,
                        fontSize = 10.5.sp,
                        modifier = Modifier
                            .clickable { onDismissConflict() }
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                    Text(
                        text = "强制接管",
                        color = LinkBlue,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clickable { onTakeover(true) }
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            // 顶部快捷操作条：屏幕显示（全屏）/ 横屏 / 接管
            Row(
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                HostScreenChipButton(
                    icon = Icons.Filled.Fullscreen,
                    label = "屏幕",
                    active = false,
                    enabled = enabled,
                    onClick = {
                        fullscreenInitialLandscape = false
                        fullscreenOpen = true
                    },
                    modifier = Modifier.weight(1f),
                )
                HostScreenChipButton(
                    icon = Icons.Filled.ScreenRotation,
                    label = "横屏",
                    active = false,
                    enabled = enabled,
                    onClick = {
                        fullscreenInitialLandscape = true
                        fullscreenOpen = true
                    },
                    modifier = Modifier.weight(1f),
                )
                HostScreenChipButton(
                    icon = Icons.Filled.PanTool,
                    label = if (streamState.takenOver) "交还" else "接管",
                    active = streamState.takenOver,
                    enabled = enabled,
                    activeColor = Color(0xFF1E9E5A),
                    onClick = {
                        if (streamState.takenOver) onRelease() else onTakeover(false)
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    if (fullscreenOpen) {
        HostScreenFullscreenDialog(
            hostKey = hostKey,
            streamState = streamState,
            initialLandscape = fullscreenInitialLandscape,
            onOpenStream = onOpenStream,
            onAttachSurface = onAttachSurface,
            onDetachSurface = onDetachSurface,
            onTakeover = onTakeover,
            onRelease = onRelease,
            onDismissConflict = onDismissConflict,
            onSendInput = onSendInput,
            onDismiss = { fullscreenOpen = false },
        )
    }
}

@Composable
private fun HostScreenChipButton(
    icon: ImageVector,
    label: String,
    active: Boolean,
    enabled: Boolean,
    activeColor: Color = LinkBlue,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bg = when {
        !enabled -> ChipBg.copy(alpha = 0.35f)
        active -> activeColor
        else -> ChipBg.copy(alpha = if (DshTheme.isLight) 0.9f else 0.72f)
    }
    val fg = when {
        !enabled -> TextGray.copy(alpha = 0.45f)
        active -> Color.White
        else -> TextWhite
    }
    Row(
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .height(34.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 6.dp),
    ) {
        Icon(icon, contentDescription = label, tint = fg, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(4.dp))
        Text(
            text = label,
            color = fg,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
private fun HostScreenTextureSurface(
    onAttachSurface: (Surface?) -> Unit,
    onDetachSurface: (Surface) -> Unit,
    modifier: Modifier = Modifier,
) {
    val latestAttach by rememberUpdatedState(onAttachSurface)
    val latestDetach by rememberUpdatedState(onDetachSurface)
    var activeSurface by remember { mutableStateOf<Surface?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            activeSurface?.let {
                latestDetach(it)
                runCatching { it.release() }
            }
            activeSurface = null
        }
    }

    AndroidView(
        factory = { ctx ->
            TextureView(ctx).apply {
                isOpaque = true
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                        val s = Surface(st)
                        activeSurface = s
                        latestAttach(s)
                    }

                    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) = Unit

                    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                        activeSurface?.let {
                            latestDetach(it)
                            runCatching { it.release() }
                        }
                        activeSurface = null
                        return true
                    }

                    override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                }
            }
        },
        modifier = modifier,
    )
}

private data class HostFullscreenParams(
    val hostKey: String,
    val streamState: HostScreenStreamState,
    val initialLandscape: Boolean,
    val onOpenStream: () -> Unit,
    val onAttachSurface: (Surface?) -> Unit,
    val onDetachSurface: (Surface) -> Unit,
    val onTakeover: (force: Boolean) -> Unit,
    val onRelease: () -> Unit,
    val onDismissConflict: () -> Unit,
    val onSendInput: (JsonObject, Boolean) -> Unit,
    val onDismiss: () -> Unit,
)

@Composable
private fun HostScreenFullscreenDialog(
    hostKey: String,
    streamState: HostScreenStreamState,
    initialLandscape: Boolean,
    onOpenStream: () -> Unit,
    onAttachSurface: (Surface?) -> Unit,
    onDetachSurface: (Surface) -> Unit,
    onTakeover: (force: Boolean) -> Unit,
    onRelease: () -> Unit,
    onDismissConflict: () -> Unit,
    onSendInput: (JsonObject, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val latestParams = HostFullscreenParams(
        hostKey = hostKey,
        streamState = streamState,
        initialLandscape = initialLandscape,
        onOpenStream = onOpenStream,
        onAttachSurface = onAttachSurface,
        onDetachSurface = onDetachSurface,
        onTakeover = onTakeover,
        onRelease = onRelease,
        onDismissConflict = onDismissConflict,
        onSendInput = onSendInput,
        onDismiss = onDismiss,
    )
    val overlayController = LocalFullscreenOverlayController.current
    if (overlayController != null) {
        val paramsState = remember { mutableStateOf(latestParams) }
        SideEffect { paramsState.value = latestParams }
        DisposableEffect(overlayController) {
            overlayController.content = {
                HostScreenFullscreenHost(params = paramsState.value, useDialogFallback = false)
            }
            onDispose {
                overlayController.content = null
            }
        }
    } else {
        HostScreenFullscreenHost(params = latestParams, useDialogFallback = true)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HostScreenFullscreenHost(
    params: HostFullscreenParams,
    useDialogFallback: Boolean,
) {
    val hostKey = params.hostKey
    val streamState = params.streamState
    val initialLandscape = params.initialLandscape
    val onOpenStream = params.onOpenStream
    val onAttachSurface = params.onAttachSurface
    val onDetachSurface = params.onDetachSurface
    val onTakeover = params.onTakeover
    val onRelease = params.onRelease
    val onDismissConflict = params.onDismissConflict
    val onSendInput = params.onSendInput
    val onDismiss = params.onDismiss

    val context = LocalContext.current
    val activity = remember(context) { context.findHostActivity() }
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val configuration = LocalConfiguration.current
    val scope = rememberCoroutineScope()

    var isLandscape by remember { mutableStateOf(initialLandscape) }
    var inputMode by remember(hostKey) {
        mutableStateOf(VirtualScreenInputModeStore.load(context, "host:$hostKey"))
    }
    var moreMenuExpanded by remember { mutableStateOf(false) }

    val screenW = streamState.width.coerceAtLeast(2)
    val screenH = streamState.height.coerceAtLeast(2)

    var localX by remember(hostKey) {
        mutableFloatStateOf((streamState.cursorX * screenW).coerceIn(0f, (screenW - 1).toFloat()))
    }
    var localY by remember(hostKey) {
        mutableFloatStateOf((streamState.cursorY * screenH).coerceIn(0f, (screenH - 1).toFloat()))
    }
    var syncedResolution by remember(hostKey) { mutableStateOf(0 to 0) }
    var zoom by remember { mutableFloatStateOf(VirtualScreenCameraMath.MIN_ZOOM) }
    var panX by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }
    var pointerVisual by remember { mutableStateOf(PointerVisualState.IDLE) }
    var touchPoint by remember { mutableStateOf<Offset?>(null) }
    var hintToast by remember { mutableStateOf<String?>(null) }
    var keyboardMode by remember { mutableStateOf(false) }
    var keyboardShowTick by remember { mutableIntStateOf(0) }
    var ctrlArmed by remember { mutableStateOf(false) }
    var imeAnchor by remember { mutableStateOf<ImeAnchorEditText?>(null) }
    var directSynced by remember { mutableStateOf("") }
    var dragOrigin by remember { mutableStateOf<Offset?>(null) }
    val imeVisible = WindowInsets.isImeVisible
    val softKeyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current

    fun resetZoom() {
        zoom = VirtualScreenCameraMath.MIN_ZOOM
        panX = 0f
        panY = 0f
    }

    val handleExitFullscreen = {
        keyboardMode = false
        softKeyboard?.hide()
        onDismiss()
    }

    DisposableEffect(activity) {
        val original = activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        onDispose {
            activity?.requestedOrientation = original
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
    LaunchedEffect(Unit) {
        onOpenStream()
    }

    // 远端真实分辨率就绪后对齐光标像素坐标
    LaunchedEffect(screenW, screenH, streamState.cursorX, streamState.cursorY, inputMode) {
        val res = screenW to screenH
        if (syncedResolution != res) {
            syncedResolution = res
            localX = (streamState.cursorX * screenW).coerceIn(0f, (screenW - 1).toFloat())
            localY = (streamState.cursorY * screenH).coerceIn(0f, (screenH - 1).toFloat())
        } else if (inputMode == VirtualScreenInputMode.TOUCH && pointerVisual == PointerVisualState.IDLE) {
            localX = (streamState.cursorX * screenW).coerceIn(0f, (screenW - 1).toFloat())
            localY = (streamState.cursorY * screenH).coerceIn(0f, (screenH - 1).toFloat())
        }
    }

    LaunchedEffect(pointerVisual) {
        if (pointerVisual == PointerVisualState.LEFT_CLICK || pointerVisual == PointerVisualState.RIGHT_CLICK) {
            delay(200)
            pointerVisual = PointerVisualState.IDLE
        }
    }

    LaunchedEffect(hintToast) {
        if (hintToast != null) {
            delay(2400)
            hintToast = null
        }
    }

    LaunchedEffect(keyboardMode, keyboardShowTick) {
        if (keyboardMode && keyboardShowTick > 0) {
            if (!streamState.takenOver) onTakeover(false)
            val anchor = imeAnchor
            if (anchor != null) {
                focusManager.clearFocus(force = true)
                anchor.clearFocus()
                delay(80)
                anchor.requestFocus()
                val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.showSoftInput(anchor, InputMethodManager.SHOW_IMPLICIT)
            }
        }
    }

    val screenWState by rememberUpdatedState(screenW)
    val screenHState by rememberUpdatedState(screenH)
    val takenOverState by rememberUpdatedState(streamState.takenOver)
    val connectedState by rememberUpdatedState(streamState.connected)
    val onSendInputState by rememberUpdatedState(onSendInput)
    val cursorXState by rememberUpdatedState(localX)
    val cursorYState by rememberUpdatedState(localY)
    val zoomState by rememberUpdatedState(zoom)
    val panXState by rememberUpdatedState(panX)
    val panYState by rememberUpdatedState(panY)

    fun sendMouse(
        kind: String,
        px: Float,
        py: Float,
        button: Int? = null,
        isDouble: Boolean = false,
        overwriteMove: Boolean = false,
    ) {
        val sw = screenWState.toFloat().coerceAtLeast(1f)
        val sh = screenHState.toFloat().coerceAtLeast(1f)
        val nx = (px / sw).toDouble().coerceIn(0.0, 1.0)
        val ny = (py / sh).toDouble().coerceIn(0.0, 1.0)
        onSendInputState(
            buildJsonObject {
                put("kind", kind)
                put("x", nx)
                put("y", ny)
                if (button != null) put("button", button)
                if (isDouble) put("double", true)
            },
            overwriteMove,
        )
    }

    fun sendWheel(px: Float, py: Float, deltaY: Int) {
        val sw = screenWState.toFloat().coerceAtLeast(1f)
        val sh = screenHState.toFloat().coerceAtLeast(1f)
        onSendInputState(
            buildJsonObject {
                put("kind", "wheel")
                put("x", (px / sw).toDouble().coerceIn(0.0, 1.0))
                put("y", (py / sh).toDouble().coerceIn(0.0, 1.0))
                put("deltaY", deltaY)
            },
            false,
        )
    }

    fun sendKey(combo: String) {
        val finalCombo = if (ctrlArmed) "ctrl+$combo" else combo
        ctrlArmed = false
        onSendInputState(
            buildJsonObject {
                put("kind", "key")
                put("combo", finalCombo)
            },
            false,
        )
    }

    fun sendDirectText(text: String) {
        if (text.isEmpty()) return
        onSendInputState(
            buildJsonObject {
                put("kind", "type")
                put("text", text)
            },
            false,
        )
    }

    fun selectInputMode(mode: VirtualScreenInputMode) {
        if (inputMode == mode) return
        inputMode = mode
        VirtualScreenInputModeStore.save(context, "host:$hostKey", mode)
        pointerVisual = PointerVisualState.IDLE
        touchPoint = null
        hintToast = if (mode == VirtualScreenInputMode.TOUCH) {
            "已切换「触控模式」：点按左键 · 滑动拖拽 · 长按右键 · 双指上下滚动"
        } else {
            "已切换「虚拟指针」：滑动移指针（0.5×）· 单击左键 · 长按右键 · 长按滑动拖拽"
        }
    }

    val fullscreenContent: @Composable () -> Unit = {
        val hostView = LocalView.current

        if (!useDialogFallback) {
            BackHandler(enabled = true) { handleExitFullscreen() }
        }

        // 1:1 复刻 Bot 模式沉浸式铺满：隐藏状态栏/导航栏 + 挖孔区域延伸，彻底消除白边与灰边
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

        // 横竖屏旋转后再次强制全屏沉浸，避免 OEM 恢复系统栏留白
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
                val hudTopDp = with(density) { hudInsetsPx.top.toDp() }
                val hudStartDp = with(density) { hudInsetsPx.start.toDp() }
                val hudEndDp = with(density) { hudInsetsPx.end.toDp() }
                val hudBottomDp = with(density) { hudInsetsPx.bottom.toDp() }

                LaunchedEffect(viewportW, viewportH, screenW, screenH, zoom) {
                    val (cx, cy) = VirtualScreenCameraMath.clampPan(
                        viewportW = viewportW,
                        viewportH = viewportH,
                        screenW = screenW,
                        screenH = screenH,
                        zoom = zoom,
                        panX = panX,
                        panY = panY,
                    )
                    if (cx != panX) panX = cx
                    if (cy != panY) panY = cy
                }

                // 1:1 复刻 Bot 模式交互画布：pointerInput 绝不把 zoom/panX/panY 作为 key
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(hostKey, inputMode) {
                            val touchMode = inputMode == VirtualScreenInputMode.TOUCH
                            var lastTapAtMs = 0L
                            var lastTapPos = Offset.Zero
                            awaitEachGesture {
                                val firstDown = awaitFirstDown(requireUnconsumed = false)
                                val downPos = firstDown.position
                                var lastSinglePos = downPos
                                var mode = FullscreenGestureMode.NONE
                                var maxPointerCount = 1
                                var lastSendMs = 0L
                                var scrollAccum = 0f
                                var touchOriginRemote = Offset.Zero
                                var twoFingerInitialSpan = 0f
                                var twoFingerVerticalAccum = 0f
                                val dragSlopPx = if (touchMode) 12f else 10f

                                fun currentMetrics() = VirtualScreenCameraMath.computeMetrics(
                                    vpWState, vpHState, screenWState, screenHState,
                                    zoomState, panXState, panYState,
                                )

                                fun remotePointAt(vp: Offset): Offset {
                                    return VirtualScreenCameraMath.viewportToCursor(
                                        currentMetrics(), screenWState, screenHState, vp.x, vp.y,
                                    )
                                }

                                val downMetrics = currentMetrics()
                                val downInsideContent = VirtualScreenCameraMath.isInsideContent(
                                    downMetrics, downPos.x, downPos.y,
                                )
                                if (touchMode && !downInsideContent) {
                                    mode = FullscreenGestureMode.IGNORED
                                } else if (touchMode && takenOverState && connectedState) {
                                    val pt = VirtualScreenCameraMath.viewportToCursor(
                                        downMetrics, screenWState, screenHState, downPos.x, downPos.y,
                                    )
                                    touchOriginRemote = pt
                                    localX = pt.x
                                    localY = pt.y
                                    touchPoint = downPos
                                    pointerVisual = PointerVisualState.IDLE
                                }

                                val longPressJob: Job? = if (mode != FullscreenGestureMode.IGNORED) {
                                    scope.launch {
                                        delay(460L)
                                        val movedFar = (lastSinglePos - downPos).getDistance() > dragSlopPx
                                        if (mode == FullscreenGestureMode.NONE && !movedFar) {
                                            if (touchMode) {
                                                if (takenOverState && connectedState) {
                                                    mode = FullscreenGestureMode.TOUCH_LONG_PRESS_CONSUMED
                                                    pointerVisual = PointerVisualState.RIGHT_CLICK
                                                    hostView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                                    sendMouse(
                                                        kind = "click",
                                                        px = touchOriginRemote.x,
                                                        py = touchOriginRemote.y,
                                                        button = 3,
                                                    )
                                                }
                                            } else if (takenOverState && connectedState) {
                                                mode = FullscreenGestureMode.LONG_PRESS_READY
                                                pointerVisual = PointerVisualState.LONG_PRESS_READY
                                                hostView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                            }
                                        }
                                    }
                                } else {
                                    null
                                }

                                try {
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val pressed = event.changes.filter { it.pressed }
                                        if (pressed.isEmpty()) break

                                        maxPointerCount = maxOf(maxPointerCount, pressed.size)
                                        if (pressed.size >= 2) {
                                            longPressJob?.cancel()
                                            touchPoint = null
                                            if (mode == FullscreenGestureMode.DRAGGING || mode == FullscreenGestureMode.TOUCH_DRAGGING) {
                                                sendMouse(
                                                    kind = "up",
                                                    px = cursorXState,
                                                    py = cursorYState,
                                                    button = 1,
                                                )
                                                dragOrigin = null
                                                pointerVisual = PointerVisualState.IDLE
                                            }
                                            if (mode != FullscreenGestureMode.TWO_FINGER_SCROLL &&
                                                mode != FullscreenGestureMode.TWO_FINGER_ZOOM
                                            ) {
                                                if (mode != FullscreenGestureMode.TWO_FINGER_DECIDING) {
                                                    twoFingerInitialSpan = event.calculateCentroidSize(useCurrent = true)
                                                    twoFingerVerticalAccum = 0f
                                                }
                                                mode = FullscreenGestureMode.TWO_FINGER_DECIDING
                                            }

                                            val zoomChange = event.calculateZoom()
                                            val panChange = event.calculatePan()
                                            val curSpan = event.calculateCentroidSize(useCurrent = true)
                                            val spanDiff = abs(curSpan - twoFingerInitialSpan)
                                            val spanRatio = if (twoFingerInitialSpan > 1f) {
                                                spanDiff / twoFingerInitialSpan
                                            } else {
                                                abs(zoomChange - 1f)
                                            }
                                            twoFingerVerticalAccum += abs(panChange.y)

                                            if (mode == FullscreenGestureMode.TWO_FINGER_DECIDING) {
                                                mode = when (
                                                    decideTwoFingerGesture(
                                                        touchMode = touchMode,
                                                        takenOver = takenOverState && connectedState,
                                                        spanDiff = spanDiff,
                                                        spanRatio = spanRatio,
                                                        verticalMove = twoFingerVerticalAccum,
                                                    )
                                                ) {
                                                    TwoFingerGestureKind.ZOOM -> FullscreenGestureMode.TWO_FINGER_ZOOM
                                                    TwoFingerGestureKind.SCROLL -> FullscreenGestureMode.TWO_FINGER_SCROLL
                                                    TwoFingerGestureKind.PENDING -> FullscreenGestureMode.TWO_FINGER_DECIDING
                                                }
                                            }

                                            when (mode) {
                                                FullscreenGestureMode.TWO_FINGER_ZOOM -> {
                                                    val prevZoom = zoomState
                                                    val nextZoom = (prevZoom * zoomChange).coerceIn(
                                                        VirtualScreenCameraMath.MIN_ZOOM,
                                                        VirtualScreenCameraMath.MAX_ZOOM,
                                                    )
                                                    if (nextZoom <= 1.03f && zoomChange <= 1f) {
                                                        zoom = VirtualScreenCameraMath.MIN_ZOOM
                                                        panX = 0f
                                                        panY = 0f
                                                    } else {
                                                        val curCentroid = event.calculateCentroid(useCurrent = true)
                                                        val scaleRatio = nextZoom / prevZoom
                                                        val rawPanX = panXState * scaleRatio +
                                                            (vpWState / 2f - curCentroid.x) * (scaleRatio - 1f) +
                                                            panChange.x
                                                        val rawPanY = panYState * scaleRatio +
                                                            (vpHState / 2f - curCentroid.y) * (scaleRatio - 1f) +
                                                            panChange.y
                                                        val (clampedX, clampedY) = VirtualScreenCameraMath.clampPan(
                                                            vpWState, vpHState, screenWState, screenHState,
                                                            nextZoom, rawPanX, rawPanY,
                                                        )
                                                        zoom = nextZoom
                                                        panX = clampedX
                                                        panY = clampedY
                                                    }
                                                }
                                                FullscreenGestureMode.TWO_FINGER_SCROLL -> {
                                                    scrollAccum += panChange.y
                                                    val curCentroid = event.calculateCentroid(useCurrent = true)
                                                    val now = System.currentTimeMillis()
                                                    if (abs(scrollAccum) >= 24f && now - lastSendMs >= 26L) {
                                                        val clicks = if (scrollAccum < 0f) 2 else -2
                                                        scrollAccum = 0f
                                                        lastSendMs = now
                                                        val scrollPos = if (touchMode) {
                                                            remotePointAt(curCentroid)
                                                        } else {
                                                            Offset(cursorXState, cursorYState)
                                                        }
                                                        sendWheel(scrollPos.x, scrollPos.y, clicks)
                                                    }
                                                }
                                                else -> {}
                                            }
                                            event.changes.forEach { it.consume() }
                                            continue
                                        }

                                        // 松开一根手指后剩余单指不再误触发点击/移动
                                        if (maxPointerCount >= 2 ||
                                            mode == FullscreenGestureMode.TWO_FINGER_DECIDING ||
                                            mode == FullscreenGestureMode.TWO_FINGER_SCROLL ||
                                            mode == FullscreenGestureMode.TWO_FINGER_ZOOM ||
                                            mode == FullscreenGestureMode.IGNORED
                                        ) {
                                            event.changes.forEach { it.consume() }
                                            continue
                                        }

                                        val ch = pressed.first()
                                        val delta = ch.position - ch.previousPosition
                                        lastSinglePos = ch.position
                                        val movedFromDown = (ch.position - downPos).getDistance()

                                        if (ch.positionChanged()) {
                                            if (!takenOverState || !connectedState) {
                                                // 未接管且已放大：单指可直接拖动平移画布（与 Bot 模式一致）
                                                if (zoomState > 1.01f && movedFromDown > dragSlopPx) {
                                                    longPressJob?.cancel()
                                                    mode = FullscreenGestureMode.MOVE_CURSOR
                                                    val (cx, cy) = VirtualScreenCameraMath.clampPan(
                                                        vpWState, vpHState, screenWState, screenHState,
                                                        zoomState, panXState + delta.x, panYState + delta.y,
                                                    )
                                                    panX = cx
                                                    panY = cy
                                                }
                                            } else if (touchMode) {
                                                when (mode) {
                                                    FullscreenGestureMode.TOUCH_LONG_PRESS_CONSUMED -> Unit
                                                    FullscreenGestureMode.NONE -> {
                                                        if (movedFromDown > dragSlopPx) {
                                                            longPressJob?.cancel()
                                                            mode = FullscreenGestureMode.TOUCH_DRAGGING
                                                            pointerVisual = PointerVisualState.DRAGGING
                                                            sendMouse(
                                                                kind = "down",
                                                                px = touchOriginRemote.x,
                                                                py = touchOriginRemote.y,
                                                                button = 1,
                                                            )
                                                            dragOrigin = downPos
                                                            val nextRemote = remotePointAt(ch.position)
                                                            localX = nextRemote.x
                                                            localY = nextRemote.y
                                                            touchPoint = ch.position
                                                            sendMouse(
                                                                kind = "move",
                                                                px = nextRemote.x,
                                                                py = nextRemote.y,
                                                                overwriteMove = true,
                                                            )
                                                            lastSendMs = System.currentTimeMillis()
                                                        }
                                                    }
                                                    FullscreenGestureMode.TOUCH_DRAGGING -> {
                                                        val nextRemote = remotePointAt(ch.position)
                                                        localX = nextRemote.x
                                                        localY = nextRemote.y
                                                        touchPoint = ch.position
                                                        val now = System.currentTimeMillis()
                                                        if (now - lastSendMs >= 16L) {
                                                            lastSendMs = now
                                                            sendMouse(
                                                                kind = "move",
                                                                px = nextRemote.x,
                                                                py = nextRemote.y,
                                                                overwriteMove = true,
                                                            )
                                                        }
                                                    }
                                                    else -> Unit
                                                }
                                            } else {
                                                // 虚拟指针（触控板式 0.5x）
                                                if (mode == FullscreenGestureMode.LONG_PRESS_READY && movedFromDown > dragSlopPx) {
                                                    longPressJob?.cancel()
                                                    mode = FullscreenGestureMode.DRAGGING
                                                    pointerVisual = PointerVisualState.DRAGGING
                                                    sendMouse(
                                                        kind = "down",
                                                        px = cursorXState,
                                                        py = cursorYState,
                                                        button = 1,
                                                    )
                                                    dragOrigin = Offset(cursorXState, cursorYState)
                                                } else if (mode == FullscreenGestureMode.NONE && movedFromDown > dragSlopPx) {
                                                    longPressJob?.cancel()
                                                    mode = FullscreenGestureMode.MOVE_CURSOR
                                                }
                                                if (mode == FullscreenGestureMode.MOVE_CURSOR || mode == FullscreenGestureMode.DRAGGING) {
                                                    val sens = virtualPointerSensitivity(zoomState)
                                                    val nx = (cursorXState + delta.x * sens).coerceIn(0f, (screenWState - 1).toFloat())
                                                    val ny = (cursorYState + delta.y * sens).coerceIn(0f, (screenHState - 1).toFloat())
                                                    localX = nx
                                                    localY = ny
                                                    if (zoomState > 1.01f) {
                                                        val (nextPanX, nextPanY) = VirtualScreenCameraMath.followCursorEdgePan(
                                                            viewportW = vpWState,
                                                            viewportH = vpHState,
                                                            screenW = screenWState,
                                                            screenH = screenHState,
                                                            zoom = zoomState,
                                                            panX = panXState,
                                                            panY = panYState,
                                                            cursorX = nx,
                                                            cursorY = ny,
                                                        )
                                                        if (nextPanX != panXState) panX = nextPanX
                                                        if (nextPanY != panYState) panY = nextPanY
                                                    }
                                                    val now = System.currentTimeMillis()
                                                    if (now - lastSendMs >= 16L) {
                                                        lastSendMs = now
                                                        sendMouse(
                                                            kind = "move",
                                                            px = nx,
                                                            py = ny,
                                                            overwriteMove = true,
                                                        )
                                                    }
                                                }
                                            }
                                            ch.consume()
                                        }
                                    }

                                    // 全部手指抬起：收尾单指手势
                                    touchPoint = null
                                    if (maxPointerCount == 1 && mode != FullscreenGestureMode.IGNORED) {
                                        if (touchMode) {
                                            when (mode) {
                                                FullscreenGestureMode.TOUCH_DRAGGING -> {
                                                    val endRemote = remotePointAt(lastSinglePos)
                                                    localX = endRemote.x
                                                    localY = endRemote.y
                                                    sendMouse(
                                                        kind = "up",
                                                        px = endRemote.x,
                                                        py = endRemote.y,
                                                        button = 1,
                                                    )
                                                    dragOrigin = null
                                                    pointerVisual = PointerVisualState.IDLE
                                                }
                                                FullscreenGestureMode.TOUCH_LONG_PRESS_CONSUMED -> Unit
                                                FullscreenGestureMode.NONE -> {
                                                    if (!takenOverState) {
                                                        hintToast = "当前为只读观看，点击「接管」即可直接触控屏幕"
                                                    } else if (connectedState) {
                                                        val now = System.currentTimeMillis()
                                                        val isDouble = (now - lastTapAtMs <= 280L) &&
                                                            (downPos - lastTapPos).getDistance() < 42f
                                                        lastTapAtMs = if (isDouble) 0L else now
                                                        lastTapPos = downPos
                                                        pointerVisual = PointerVisualState.LEFT_CLICK
                                                        sendMouse(
                                                            kind = "click",
                                                            px = touchOriginRemote.x,
                                                            py = touchOriginRemote.y,
                                                            button = 1,
                                                            isDouble = isDouble,
                                                        )
                                                    }
                                                }
                                                else -> Unit
                                            }
                                        } else {
                                            when (mode) {
                                                FullscreenGestureMode.DRAGGING -> {
                                                    sendMouse(
                                                        kind = "up",
                                                        px = cursorXState,
                                                        py = cursorYState,
                                                        button = 1,
                                                    )
                                                    dragOrigin = null
                                                    pointerVisual = PointerVisualState.IDLE
                                                }
                                                FullscreenGestureMode.LONG_PRESS_READY -> {
                                                    if (takenOverState && connectedState) {
                                                        pointerVisual = PointerVisualState.RIGHT_CLICK
                                                        sendMouse(
                                                            kind = "click",
                                                            px = cursorXState,
                                                            py = cursorYState,
                                                            button = 3,
                                                        )
                                                    }
                                                }
                                                FullscreenGestureMode.NONE -> {
                                                    if (!takenOverState) {
                                                        hintToast = "当前为只读观看，点击「接管」即可操控指针与鼠标"
                                                    } else if (connectedState) {
                                                        val now = System.currentTimeMillis()
                                                        val isDouble = (now - lastTapAtMs <= 280L) &&
                                                            (downPos - lastTapPos).getDistance() < 36f
                                                        lastTapAtMs = if (isDouble) 0L else now
                                                        lastTapPos = downPos
                                                        pointerVisual = PointerVisualState.LEFT_CLICK
                                                        sendMouse(
                                                            kind = "click",
                                                            px = cursorXState,
                                                            py = cursorYState,
                                                            button = 1,
                                                            isDouble = isDouble,
                                                        )
                                                    }
                                                }
                                                FullscreenGestureMode.MOVE_CURSOR -> {
                                                    if (takenOverState && connectedState) {
                                                        sendMouse(
                                                            kind = "move",
                                                            px = cursorXState,
                                                            py = cursorYState,
                                                            overwriteMove = true,
                                                        )
                                                    }
                                                }
                                                else -> Unit
                                            }
                                        }
                                    }
                                } finally {
                                    longPressJob?.cancel()
                                    dragOrigin = null
                                    touchPoint = null
                                }
                            }
                        },
                ) {
                    val m = VirtualScreenCameraMath.computeMetrics(
                        viewportW, viewportH, screenW, screenH, zoom, panX, panY,
                    )
                    HostScreenTextureSurface(
                        onAttachSurface = onAttachSurface,
                        onDetachSurface = onDetachSurface,
                        modifier = Modifier
                            .offset { IntOffset(m.left.roundToInt(), m.top.roundToInt()) }
                            .size(with(density) { m.drawWidth.toDp() }, with(density) { m.drawHeight.toDp() }),
                    )

                    Canvas(modifier = Modifier.fillMaxSize()) {
                        if (inputMode == VirtualScreenInputMode.POINTER) {
                            val pt = VirtualScreenCameraMath.cursorToViewport(
                                m, screenW, screenH, localX, localY,
                            )
                            drawClassicMouseCursor(
                                tip = pt,
                                scale = if (streamState.takenOver) 1.05f else 0.85f,
                                visualState = pointerVisual,
                            )
                        } else {
                            if (streamState.cursorVisible && touchPoint == null) {
                                val rx = (streamState.cursorX * screenW).coerceIn(0f, (screenW - 1).toFloat())
                                val ry = (streamState.cursorY * screenH).coerceIn(0f, (screenH - 1).toFloat())
                                val pt = VirtualScreenCameraMath.cursorToViewport(
                                    m, screenW, screenH, rx, ry,
                                )
                                drawClassicMouseCursor(
                                    tip = pt,
                                    scale = 0.85f,
                                    visualState = PointerVisualState.IDLE,
                                )
                            }
                            touchPoint?.let { tip ->
                                drawTouchIndicator(tip = tip, visualState = pointerVisual)
                            }
                        }
                    }
                }

                // —— HUD 控制栏：1:1 复刻 Bot 模式（竖屏顶部横排，横屏左侧竖排） ——
                val hudCapsuleColor = Color(0x991C1F26)
                val hudCapsuleBorder = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f))
                val menuLabel = Color(0xFF9AA3B2)
                val menuText = Color(0xFFF2F4F8)
                val codecTag = if (streamState.codecName.isNotBlank()) {
                    "${streamState.codecName.uppercase()} ${if (streamState.isHardware) "HW" else "SW"}"
                } else {
                    if (streamState.connected) "协商中" else "待连接"
                }

                @Composable
                fun TakeoverButton(iconOnly: Boolean) {
                    Surface(
                        shape = CircleShape,
                        color = if (streamState.takenOver) Color(0xE61E9E5A) else Color(0xE62563EB),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)),
                        modifier = Modifier
                            .then(if (iconOnly) Modifier.size(32.dp) else Modifier.height(38.dp))
                            .clip(CircleShape)
                            .clickable {
                                if (streamState.takenOver) {
                                    onRelease()
                                    hintToast = "已交还物理屏幕控制权"
                                } else {
                                    onTakeover(false)
                                    hintToast = if (inputMode == VirtualScreenInputMode.TOUCH) {
                                        "已接管：点按左键 · 滑动拖拽 · 长按右键 · 双指上下滚动"
                                    } else {
                                        "已接管：滑动移指针 · 单击左键 · 长按右键 · 长按滑动拖拽 · 双指滚动/缩放"
                                    }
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
                                    text = if (streamState.takenOver) "交还" else "接管",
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
                    val keyboardUp = keyboardMode && imeVisible
                    HudIconButton(
                        icon = if (keyboardUp) Icons.Filled.KeyboardHide else Icons.Filled.Keyboard,
                        description = "调起键盘（直接输入到画面）",
                        active = keyboardUp,
                        enabled = streamState.connected,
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
                            containerColor = Color(0xF21C2028),
                            tonalElevation = 0.dp,
                            shadowElevation = 12.dp,
                            border = BorderStroke(1.dp, Color(0x26FFFFFF)),
                            modifier = Modifier.width(248.dp),
                        ) {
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
                            Text("连接状态", color = menuLabel, fontSize = 11.sp, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp))
                            Text(
                                text = "$codecTag · ${screenW}×${screenH}",
                                color = menuText,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 6.dp),
                            )
                            if (zoom > 1.04f) {
                                Box(Modifier.padding(horizontal = 14.dp).fillMaxWidth().height(1.dp).background(Color(0x14FFFFFF)))
                                Text(
                                    text = "重置缩放 (${String.format("%.1fx", zoom)})",
                                    color = Color(0xFF93C5FD),
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            moreMenuExpanded = false
                                            resetZoom()
                                        }
                                        .padding(horizontal = 16.dp, vertical = 10.dp),
                                )
                            }
                        }
                    }
                }

                if (isLandscape) {
                    Surface(
                        shape = CircleShape,
                        color = hudCapsuleColor,
                        border = hudCapsuleBorder,
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .padding(start = hudStartDp),
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(vertical = 8.dp, horizontal = 6.dp),
                        ) {
                            HudIconButton(Icons.Filled.Close, "退出全屏", onClick = handleExitFullscreen)
                            TakeoverButton(iconOnly = true)
                            KeyboardButton()
                            RotateButton()
                            MoreButton()
                        }
                    }
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.TopCenter)
                            .padding(top = hudTopDp, start = hudStartDp, end = hudEndDp),
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = hudCapsuleColor,
                            border = hudCapsuleBorder,
                            modifier = Modifier
                                .height(38.dp)
                                .widthIn(max = 188.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(start = 5.dp, end = 12.dp),
                            ) {
                                HudIconButton(Icons.Filled.Close, "退出全屏", onClick = handleExitFullscreen)
                                Spacer(Modifier.width(4.dp))
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(
                                            when {
                                                streamState.takenOver -> Color(0xFF4ADE80)
                                                streamState.connected -> Color(0xFF60A5FA)
                                                else -> Color(0xFF9CA3AF)
                                            },
                                        ),
                                )
                                Spacer(Modifier.width(7.dp))
                                Text(
                                    text = "物理主屏幕 · ${if (streamState.takenOver) "接管中" else codecTag}",
                                    color = Color.White,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TakeoverButton(iconOnly = false)
                            Surface(
                                shape = CircleShape,
                                color = hudCapsuleColor,
                                border = hudCapsuleBorder,
                                modifier = Modifier.height(38.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                    modifier = Modifier.padding(horizontal = 4.dp),
                                ) {
                                    KeyboardButton()
                                    RotateButton()
                                    MoreButton()
                                }
                            }
                        }
                    }
                }

                // 缩放大于 1.0x 时显示快速复位角标
                if (zoom > 1.04f && !keyboardMode) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = hudCapsuleColor,
                        border = hudCapsuleBorder,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .navigationBarsPadding()
                            .padding(end = maxOf(14.dp, hudEndDp), bottom = maxOf(16.dp, hudBottomDp))
                            .clip(RoundedCornerShape(999.dp))
                            .clickable { resetZoom() },
                    ) {
                        Text(
                            text = "${String.format("%.1fx", zoom)} · 复位",
                            color = Color.White,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                        )
                    }
                }

                // 隐藏直连输入 EditText
                AndroidView(
                    factory = { ctx ->
                        ImeAnchorEditText(ctx).apply {
                            onCommittedText = { newText ->
                                if (keyboardMode && streamState.connected) {
                                    val old = directSynced
                                    for (op in diffDirectInput(old, newText)) {
                                        when (op) {
                                            is DirectInputOp.Key -> sendKey(op.combo)
                                            is DirectInputOp.Text -> sendDirectText(op.text)
                                        }
                                    }
                                    val trimmed = trimDirectField(newText)
                                    if (trimmed != null) {
                                        directSynced = trimmed
                                        replaceTextSilently(trimmed)
                                    } else {
                                        directSynced = newText
                                    }
                                }
                            }
                            onBackspaceAtStart = {
                                if (keyboardMode && streamState.connected) {
                                    sendKey("BackSpace")
                                }
                            }
                        }.also { imeAnchor = it }
                    },
                    modifier = Modifier.size(1.dp).align(Alignment.BottomStart),
                )

                // 键盘模式下悬在软键盘上方的一行常用功能键
                AnimatedVisibility(
                    visible = keyboardMode,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(
                            start = hudStartDp,
                            end = hudEndDp,
                            bottom = maxOf(8.dp, hudBottomDp),
                        ),
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color(0xEC161922),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                        ) {
                            Text(
                                text = "直连键入",
                                color = Color(0xFF8FD3A0),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            RemoteKeyChip("Esc", onClick = { sendKey("Escape") })
                            RemoteKeyChip("Tab", onClick = { sendKey("Tab") })
                            RemoteKeyChip(
                                label = if (ctrlArmed) "Ctrl ●" else "Ctrl",
                                highlighted = ctrlArmed,
                                onClick = { ctrlArmed = !ctrlArmed },
                            )
                            RemoteKeyChip("←", onClick = { sendKey("Left") })
                            RemoteKeyChip("↑", onClick = { sendKey("Up") })
                            RemoteKeyChip("↓", onClick = { sendKey("Down") })
                            RemoteKeyChip("→", onClick = { sendKey("Right") })
                            RemoteKeyChip("回车", onClick = { sendKey("Return") })
                            RemoteKeyChip("收起键盘", highlighted = true, onClick = {
                                keyboardMode = false
                                softKeyboard?.hide()
                            })
                        }
                    }
                }

                // 多端抢占冲突提示条
                if (streamState.conflictHolderLabel != null) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color(0xF01C2028),
                        border = BorderStroke(1.dp, Color(0x66F59E0B)),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(
                                bottom = maxOf(24.dp, hudBottomDp + 12.dp),
                                start = maxOf(20.dp, hudStartDp),
                                end = maxOf(20.dp, hudEndDp),
                            ),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        ) {
                            Text(
                                text = "「${streamState.conflictHolderLabel}」正在接管，是否强制抢占？",
                                color = Color.White,
                                fontSize = 12.sp,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "取消",
                                color = TextGray,
                                fontSize = 12.sp,
                                modifier = Modifier
                                    .clickable { onDismissConflict() }
                                    .padding(horizontal = 6.dp),
                            )
                            Text(
                                text = "强制接管",
                                color = LinkBlue,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clickable { onTakeover(true) }
                                    .padding(horizontal = 6.dp),
                            )
                        }
                    }
                }

                AnimatedVisibility(
                    visible = !hintToast.isNullOrBlank() && streamState.conflictHolderLabel == null,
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

private fun DrawScope.drawHostLocalCursor(
    normX: Float,
    normY: Float,
    cursorBitmap: android.graphics.Bitmap?,
    hotspotX: Int,
    hotspotY: Int,
    scaleFactor: Float,
) {
    val px = normX.coerceIn(0f, 1f) * size.width
    val py = normY.coerceIn(0f, 1f) * size.height
    if (cursorBitmap != null && !cursorBitmap.isRecycled) {
        val dstW = (cursorBitmap.width * scaleFactor).roundToInt().coerceAtLeast(8)
        val dstH = (cursorBitmap.height * scaleFactor).roundToInt().coerceAtLeast(8)
        val offX = (px - hotspotX * scaleFactor).roundToInt()
        val offY = (py - hotspotY * scaleFactor).roundToInt()
        drawImage(
            image = cursorBitmap.asImageBitmap(),
            dstOffset = IntOffset(offX, offY),
            dstSize = IntSize(dstW, dstH),
        )
        return
    }
    val s = 18f * scaleFactor
    val path = Path().apply {
        moveTo(px, py)
        lineTo(px + s * 0.72f, py + s * 0.56f)
        lineTo(px + s * 0.39f, py + s * 0.61f)
        lineTo(px + s * 0.56f, py + s * 0.94f)
        lineTo(px + s * 0.39f, py + s)
        lineTo(px + s * 0.22f, py + s * 0.67f)
        lineTo(px, py + s * 0.83f)
        close()
    }
    drawPath(path, color = Color.White)
    drawPath(path, color = Color(0xFF0F172A), style = Stroke(width = 2f * scaleFactor))
}
