package com.dsh.remote.ui.screens.chat

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color as AndroidColor
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import android.graphics.RectF as AndroidRectF
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.dsh.remote.botscreen.BotBrowserAgentPulse
import com.dsh.remote.botscreen.BotBrowserController
import com.dsh.remote.botscreen.BotBrowserUiState
import com.dsh.remote.botscreen.ChromiumBotBrowserSurface
import com.dsh.remote.gateway.BotModeModels
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.hypot

/**
 * QuayBot 全屏沉浸式内置 Chromium（Chrome 开源内核）Bot 浏览器：
 * - 网页 100% 全屏铺满显示，起始首页仅居中展示当前 Bot 形象并适配深浅色模式；
 * - 顶部三枚胶囊采用偏淡柔和色调 + 立体悬浮阴影，左右两枚与聊天窗口（[ReplicaTopBar]）位置大小一致（`42.dp`）；
 * - 点击顶部居中域名搜索胶囊时，伴随左右延伸弹性动画与液态水滴融合（Metaball 贝塞尔液桥）平滑融合左右两个圆形按钮，收起时反向分裂；
 * - 底部悬浮接管胶囊使用当前 Bot 形象作为头像；点击屏幕空白/正文平滑切换所有胶囊显隐。
 */
private data class InAppBrowserParams(
    val bot: BotModeModels.BotInfo,
    val screen: BotModeModels.BotScreenStatus?,
    val actionBusy: Boolean,
    val obtainBrowser: (String) -> BotBrowserController?,
    val onStartScreen: () -> Unit,
    val onTakeover: () -> Unit,
    val onRelease: () -> Unit,
    val onDismiss: () -> Unit,
)

@Composable
internal fun BotInAppBrowserDialog(
    bot: BotModeModels.BotInfo,
    screen: BotModeModels.BotScreenStatus?,
    actionBusy: Boolean,
    obtainBrowser: (String) -> BotBrowserController?,
    onStartScreen: () -> Unit,
    onTakeover: () -> Unit,
    onRelease: () -> Unit,
    @Suppress("UNUSED_PARAMETER")
    onBrake: () -> Unit = {},
    onDismiss: () -> Unit,
) {
    val latestParams = InAppBrowserParams(
        bot = bot,
        screen = screen,
        actionBusy = actionBusy,
        obtainBrowser = obtainBrowser,
        onStartScreen = onStartScreen,
        onTakeover = onTakeover,
        onRelease = onRelease,
        onDismiss = onDismiss,
    )
    val overlayController = LocalFullscreenOverlayController.current
    if (overlayController != null) {
        val paramsState = remember { mutableStateOf(latestParams) }
        SideEffect { paramsState.value = latestParams }
        DisposableEffect(overlayController) {
            overlayController.content = {
                BotInAppBrowserHost(params = paramsState.value, useDialogFallback = false)
            }
            onDispose {
                overlayController.content = null
            }
        }
    } else {
        BotInAppBrowserHost(params = latestParams, useDialogFallback = true)
    }
}

@Composable
private fun BotInAppBrowserHost(
    params: InAppBrowserParams,
    useDialogFallback: Boolean,
) {
    val bot = params.bot
    val screen = params.screen
    val actionBusy = params.actionBusy
    val obtainBrowser = params.obtainBrowser
    val onStartScreen = params.onStartScreen
    val onTakeover = params.onTakeover
    val onRelease = params.onRelease
    val onDismiss = params.onDismiss
    val context = LocalContext.current
    val activity = remember(context) { context.findHostActivity() }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val botAvatarPrefs = remember(bot.id, bot.avatar, bot.color) { bot.effectiveAvatarPrefs() }

    var controller by remember(bot.id) { mutableStateOf<BotBrowserController?>(null) }
    var loadError by remember(bot.id) { mutableStateOf<String?>(null) }

    val serverState = screen?.state?.uppercase().orEmpty()
    val serverTakenOver = serverState == "HUMAN_TAKEOVER"
    var localTakenOver by remember(bot.id) { mutableStateOf(serverTakenOver) }
    var userManuallyReleased by remember(bot.id) { mutableStateOf(false) }
    var releasedOnExit by remember(bot.id) { mutableStateOf(false) }

    LaunchedEffect(serverTakenOver) {
        if (serverTakenOver) {
            localTakenOver = true
            userManuallyReleased = false
        } else if (serverState == "AGENT_ACTIVE") {
            localTakenOver = false
        }
    }

    val effectiveTakenOver = localTakenOver || serverTakenOver

    LaunchedEffect(bot.id) {
        loadError = null
        val ctrl = withContext(Dispatchers.IO) {
            runCatching { obtainBrowser(bot.id) }.getOrNull()
        }
        if (ctrl != null) {
            controller = ctrl
        } else {
            onStartScreen()
            loadError = "正在启动内置 Chromium 浏览器…"
        }
    }

    val currentTakenOver by rememberUpdatedState(effectiveTakenOver)
    val currentServerTakenOver by rememberUpdatedState(serverTakenOver)
    val currentOnRelease by rememberUpdatedState(onRelease)
    val currentOnDismiss by rememberUpdatedState(onDismiss)

    val triggerTakeover: () -> Unit = {
        if (!effectiveTakenOver) {
            localTakenOver = true
            userManuallyReleased = false
            onTakeover()
        }
    }

    val triggerRelease: () -> Unit = {
        localTakenOver = false
        userManuallyReleased = true
        onRelease()
    }

    val closeDialog: () -> Unit = {
        if (shouldReleaseTakeoverOnFullscreenExit(
                localTakenOver = currentTakenOver,
                serverTakenOver = currentServerTakenOver,
                alreadyReleased = releasedOnExit,
                userManuallyReleased = userManuallyReleased,
            )
        ) {
            releasedOnExit = true
            currentOnRelease()
        }
        currentOnDismiss()
    }

    val uiState by (controller?.uiState?.collectAsState() ?: remember { mutableStateOf(BotBrowserUiState(botId = bot.id)) })
    val isStartPage = uiState.url.isBlank() || uiState.url == ChromiumBotBrowserSurface.START_PAGE_URL

    // 浮层显隐与搜索栏水滴展开状态
    var controlsVisible by remember(bot.id) { mutableStateOf(true) }
    var addressEditing by remember(bot.id) { mutableStateOf(false) }
    var moreMenuOpen by remember(bot.id) { mutableStateOf(false) }
    var addressField by remember(bot.id) { mutableStateOf(TextFieldValue("")) }
    val addressFocusRequester = remember { FocusRequester() }

    val displayDomain = remember(uiState.url) { formatBrowserCapsuleDomain(uiState.url) }

    val openAddressEditor: () -> Unit = {
        val currentUrl = if (isStartPage) "" else uiState.url
        addressField = TextFieldValue(
            text = currentUrl,
            selection = TextRange(0, currentUrl.length),
        )
        controlsVisible = true
        moreMenuOpen = false
        addressEditing = true
        if (!effectiveTakenOver) triggerTakeover()
    }

    val closeAddressEditor: () -> Unit = {
        addressEditing = false
        focusManager.clearFocus()
        keyboardController?.hide()
    }

    val submitAddress: () -> Unit = {
        val query = addressField.text.trim()
        if (query.isNotEmpty()) {
            if (!effectiveTakenOver) triggerTakeover()
            controller?.navigate(query)
        }
        closeAddressEditor()
    }

    LaunchedEffect(addressEditing) {
        if (addressEditing) {
            runCatching { addressFocusRequester.requestFocus() }
            keyboardController?.show()
        }
    }

    // 柔和偏淡胶囊色调 + 明显悬浮阴影，适配深浅色模式
    val isLight = DshTheme.isLight
    val pageBg = if (isLight) Color(0xFFF8F9FB) else Color(0xFF0F1117)
    val capsuleBg = if (isLight) Color(0xFFF1F3F7).copy(alpha = 0.96f) else Color(0xFF252A36).copy(alpha = 0.95f)
    val capsuleBorder = if (isLight) Color(0x1C0F172A) else Color(0x28FFFFFF)
    val capsuleShadowColor = if (isLight) Color(0x4A0F172A) else Color(0xA6000000)
    val capsuleText = if (isLight) Color(0xFF1F2937) else Color(0xFFF3F4F6)
    val secondaryText = if (isLight) Color(0xFF6B7280) else Color(0xFF9CA3AF)
    // 略偏柔和清淡的蓝色主按钮
    val softActionBlue = if (isLight) Color(0xFF3B82F6) else Color(0xFF4F8FF7)
    val agentGreen = Color(0xFF22C55E)
    val warnOrange = Color(0xFFF59E0B)

    val lastTapToggleMs = remember(bot.id) { AtomicLong(0L) }
    val onScreenTapToggle by rememberUpdatedState {
        val now = SystemClock.uptimeMillis()
        if (now - lastTapToggleMs.get() < 180L) return@rememberUpdatedState
        lastTapToggleMs.set(now)
        when {
            moreMenuOpen -> moreMenuOpen = false
            addressEditing -> closeAddressEditor()
            else -> controlsVisible = !controlsVisible
        }
    }

    // 搜索栏展开/收起的弹性进度（0f = 三胶囊分离态；1f = 水滴融合成全宽搜索栏）
    val searchExpandProgress by animateFloatAsState(
        targetValue = if (addressEditing) 1f else 0f,
        animationSpec = spring(
            dampingRatio = 0.82f,
            stiffness = 240f,
        ),
        label = "browser_search_liquid_merge",
    )

    val renderContent: @Composable () -> Unit = {
        val hostView = LocalView.current
        SideEffect {
            val targetWindow = if (useDialogFallback) {
                (hostView.parent as? DialogWindowProvider)?.window
            } else {
                activity?.window
            }
            if (targetWindow != null) {
                WindowCompat.setDecorFitsSystemWindows(targetWindow, false)
                if (useDialogFallback) {
                    targetWindow.setLayout(
                        WindowManager.LayoutParams.MATCH_PARENT,
                        WindowManager.LayoutParams.MATCH_PARENT,
                    )
                    targetWindow.setBackgroundDrawable(ColorDrawable(AndroidColor.TRANSPARENT))
                    targetWindow.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                    targetWindow.setDimAmount(0f)
                }
                @Suppress("DEPRECATION")
                targetWindow.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
                targetWindow.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
                @Suppress("DEPRECATION")
                targetWindow.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS)
                @Suppress("DEPRECATION")
                targetWindow.statusBarColor = AndroidColor.TRANSPARENT
                @Suppress("DEPRECATION")
                targetWindow.navigationBarColor = AndroidColor.TRANSPARENT
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    targetWindow.isStatusBarContrastEnforced = false
                    targetWindow.isNavigationBarContrastEnforced = false
                }
                val insetsCtrl = WindowCompat.getInsetsController(targetWindow, targetWindow.decorView)
                insetsCtrl.isAppearanceLightStatusBars = isLight
                insetsCtrl.isAppearanceLightNavigationBars = isLight
            }
        }

        BackHandler {
            when {
                moreMenuOpen -> moreMenuOpen = false
                addressEditing -> closeAddressEditor()
                !controlsVisible -> controlsVisible = true
                effectiveTakenOver && uiState.canGoBack -> controller?.goBack()
                else -> closeDialog()
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(pageBg),
        ) {
            // 1. 底层 100% 全屏原生 Chromium WebView
            val activeController = controller
            if (activeController == null || activity == null) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.align(Alignment.Center),
                ) {
                    CircularProgressIndicator(
                        color = softActionBlue,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(28.dp),
                    )
                    Text(
                        text = loadError ?: "正在连接内置 Chromium 内核…",
                        color = secondaryText,
                        fontSize = 13.sp,
                    )
                }
            } else {
                val hostContainer = remember(bot.id) {
                    TapObservingFrameLayout(context) {
                        onScreenTapToggle()
                    }.apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                    }
                }

                AndroidView(
                    factory = { hostContainer },
                    modifier = Modifier.fillMaxSize(),
                )

                DisposableEffect(activeController, hostContainer, activity) {
                    activeController.attachToForeground(activity, hostContainer)
                    onDispose {
                        activeController.detachFromForeground(hostContainer)
                    }
                }

                // 极简起始首页：深浅色背景自适应，仅居中展示当前 Bot 形象，无任何多余文字或元素
                if (isStartPage) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxSize()
                            .background(pageBg)
                            .clickable(
                                interactionSource = null,
                                indication = null,
                            ) {
                                onScreenTapToggle()
                            },
                    ) {
                        BotAvatarView(
                            prefs = botAvatarPrefs,
                            stateKey = if (!effectiveTakenOver && bot.running) "working" else "idle",
                            animated = true,
                            modifier = Modifier.size(132.dp),
                        )
                    }
                }

                // Agent 自动化旁观态：防误触拦截 + 点击脉冲波纹 + 单击画面切换胶囊显隐
                if (!effectiveTakenOver && !isStartPage) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(bot.id) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    down.consume()
                                    val downPos = down.position
                                    val downMs = System.currentTimeMillis()
                                    val up = waitForUpOrCancellation()
                                    if (up != null) {
                                        up.consume()
                                        val dist = hypot(
                                            (up.position.x - downPos.x).toDouble(),
                                            (up.position.y - downPos.y).toDouble(),
                                        )
                                        if (dist < 24.0 && System.currentTimeMillis() - downMs < 320L) {
                                            onScreenTapToggle()
                                        }
                                    }
                                }
                            },
                    ) {
                        AgentClickPulseOverlay(
                            pulse = uiState.lastAgentPulse,
                            accentColor = softActionBlue,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }

            // 地址栏编辑或更多菜单打开时的点击外部收起遮罩
            if (addressEditing || moreMenuOpen) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable(
                            interactionSource = null,
                            indication = null,
                        ) {
                            if (moreMenuOpen) moreMenuOpen = false
                            if (addressEditing) closeAddressEditor()
                        },
                )
            }

            // 2. 顶部液态水滴融合三胶囊（位置与大小 42.dp 完全对齐聊天窗口 ReplicaTopBar）
            AnimatedVisibility(
                visible = controlsVisible || addressEditing || moreMenuOpen || searchExpandProgress > 0.01f,
                enter = fadeIn(tween(180)) + slideInVertically(tween(200)) { -it / 2 },
                exit = fadeOut(tween(180)) + slideOutVertically(tween(200)) { -it / 2 },
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 8.dp, start = 16.dp, end = 16.dp),
            ) {
                LiquidMergeBrowserTopBar(
                    expandProgress = searchExpandProgress,
                    addressEditing = addressEditing,
                    displayDomain = displayDomain,
                    isPlaceholder = displayDomain == "搜索或输入网址",
                    loadingProgress = uiState.loadingProgress,
                    addressField = addressField,
                    addressFocusRequester = addressFocusRequester,
                    capsuleBg = capsuleBg,
                    capsuleBorder = capsuleBorder,
                    capsuleShadow = capsuleShadowColor,
                    capsuleText = capsuleText,
                    secondaryText = secondaryText,
                    actionBlue = softActionBlue,
                    onCloseClick = closeDialog,
                    onMoreClick = { moreMenuOpen = !moreMenuOpen },
                    onDomainClick = openAddressEditor,
                    onAddressChange = { next ->
                        if (next.text.contains('\n') || next.text.contains('\r')) {
                            val cleaned = next.text.replace("\r", "").replace("\n", "")
                            addressField = next.copy(text = cleaned, selection = TextRange(cleaned.length))
                            submitAddress()
                        } else {
                            addressField = next
                        }
                    },
                    onClearAddress = { addressField = TextFieldValue("") },
                    onSubmitAddress = submitAddress,
                    onCancelAddress = closeAddressEditor,
                )
            }

            // 3. 右上角「⋯」展开的精简菜单（导航 / 刷新 / PC·移动版 / 多标签，已移除紧急停止项）
            AnimatedVisibility(
                visible = moreMenuOpen && !addressEditing,
                enter = fadeIn(tween(150)) + slideInVertically(tween(170)) { -20 },
                exit = fadeOut(tween(140)) + slideOutVertically(tween(150)) { -20 },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(top = 62.dp, end = 16.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = capsuleBg,
                    border = BorderStroke(0.75.dp, capsuleBorder),
                    modifier = Modifier
                        .width(236.dp)
                        .shadow(
                            elevation = 14.dp,
                            shape = RoundedCornerShape(20.dp),
                            clip = false,
                            ambientColor = capsuleShadowColor,
                            spotColor = capsuleShadowColor,
                        ),
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(12.dp),
                    ) {
                        val isLoading = uiState.loadingProgress in 1..99
                        Row(
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            MenuIconAction(
                                icon = Icons.AutoMirrored.Filled.ArrowBack,
                                label = "后退",
                                enabled = uiState.canGoBack,
                                tint = capsuleText,
                                disabledTint = secondaryText.copy(alpha = 0.35f),
                                onClick = {
                                    if (!effectiveTakenOver) triggerTakeover()
                                    controller?.goBack()
                                    moreMenuOpen = false
                                },
                            )
                            MenuIconAction(
                                icon = Icons.AutoMirrored.Filled.ArrowForward,
                                label = "前进",
                                enabled = uiState.canGoForward,
                                tint = capsuleText,
                                disabledTint = secondaryText.copy(alpha = 0.35f),
                                onClick = {
                                    if (!effectiveTakenOver) triggerTakeover()
                                    controller?.goForward()
                                    moreMenuOpen = false
                                },
                            )
                            MenuIconAction(
                                icon = if (isLoading) Icons.Filled.Close else Icons.Filled.Refresh,
                                label = if (isLoading) "停止" else "刷新",
                                enabled = true,
                                tint = capsuleText,
                                disabledTint = secondaryText,
                                onClick = {
                                    if (isLoading) controller?.stopLoading() else controller?.reload()
                                    moreMenuOpen = false
                                },
                            )
                            MenuIconAction(
                                icon = if (uiState.desktopMode) Icons.Filled.DesktopWindows else Icons.Filled.PhoneAndroid,
                                label = if (uiState.desktopMode) "桌面版" else "移动版",
                                enabled = true,
                                tint = if (uiState.desktopMode) softActionBlue else capsuleText,
                                disabledTint = secondaryText,
                                onClick = {
                                    controller?.toggleDesktopMode()
                                    moreMenuOpen = false
                                },
                            )
                        }

                        HorizontalDivider(thickness = 0.5.dp, color = capsuleBorder)

                        // 多标签页管理
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = "标签页 (${uiState.tabs.size.coerceAtLeast(1)})",
                                color = secondaryText,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f),
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable {
                                        if (!effectiveTakenOver) triggerTakeover()
                                        controller?.newTab()
                                        moreMenuOpen = false
                                    }
                                    .padding(horizontal = 6.dp, vertical = 3.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Add,
                                    contentDescription = "新标签",
                                    tint = softActionBlue,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    text = "新建",
                                    color = softActionBlue,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            for (tab in uiState.tabs) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(
                                            if (tab.active) softActionBlue.copy(alpha = 0.12f)
                                            else Color.Transparent,
                                        )
                                        .clickable {
                                            if (!effectiveTakenOver) triggerTakeover()
                                            controller?.switchTab(tab.id)
                                            moreMenuOpen = false
                                        }
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                ) {
                                    Text(
                                        text = tab.title.ifBlank { "新标签页" },
                                        color = if (tab.active) softActionBlue else capsuleText,
                                        fontSize = 12.5.sp,
                                        fontWeight = if (tab.active) FontWeight.SemiBold else FontWeight.Normal,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Icon(
                                        imageVector = Icons.Filled.Close,
                                        contentDescription = "关闭标签",
                                        tint = secondaryText,
                                        modifier = Modifier
                                            .size(15.dp)
                                            .clickable {
                                                if (!effectiveTakenOver) triggerTakeover()
                                                controller?.closeTab(tab.id)
                                            },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 4. 底部悬浮接管胶囊（偏淡底色 + 明显立体阴影 + 当前 Bot 形象头像）
            AnimatedVisibility(
                visible = controlsVisible && !addressEditing,
                enter = fadeIn(tween(180)) + slideInVertically(tween(200)) { it / 2 },
                exit = fadeOut(tween(180)) + slideOutVertically(tween(200)) { it / 2 },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = capsuleBg,
                    border = BorderStroke(0.75.dp, capsuleBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(58.dp)
                        .shadow(
                            elevation = 12.dp,
                            shape = RoundedCornerShape(999.dp),
                            clip = false,
                            ambientColor = capsuleShadowColor,
                            spotColor = capsuleShadowColor,
                        ),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(start = 12.dp, end = 10.dp),
                    ) {
                        // 使用当前 Bot 形象作为接管胶囊头像
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.size(38.dp),
                        ) {
                            BotAvatarView(
                                prefs = botAvatarPrefs,
                                stateKey = if (!effectiveTakenOver) "working" else "idle",
                                animated = true,
                                modifier = Modifier.size(34.dp),
                            )
                            if (!effectiveTakenOver) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(if (serverState == "NEED_HUMAN") warnOrange else agentGreen)
                                        .border(1.5.dp, capsuleBg, CircleShape),
                                )
                            }
                        }
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = when {
                                effectiveTakenOver -> "全由你掌控"
                                serverState == "NEED_HUMAN" -> "Agent 请求协助"
                                else -> "Agent 正在操作"
                            },
                            color = capsuleText,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = softActionBlue,
                            modifier = Modifier
                                .height(38.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .clickable(enabled = !actionBusy) {
                                    if (effectiveTakenOver) triggerRelease() else triggerTakeover()
                                },
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = 20.dp),
                            ) {
                                Text(
                                    text = if (effectiveTakenOver) "交还" else "接管",
                                    color = Color.White,
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (useDialogFallback) {
        Dialog(
            onDismissRequest = closeDialog,
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
                dismissOnBackPress = false,
                dismissOnClickOutside = false,
            ),
        ) {
            renderContent()
        }
    } else {
        renderContent()
    }
}

/**
 * 顶部液态水滴融合三胶囊：
 * - `expandProgress = 0f` 时呈现左 `×`（42dp）、中域名胶囊（42dp）、右 `⋯`（42dp）三枚独立浮空胶囊；
 * - 展开/收起时中间搜索胶囊向左右弹性延伸，与左右两个圆形胶囊通过贝塞尔凹弧液桥平滑融合/分裂，
 *   使用统一 `Path.Op.UNION` 一次性绘制连续投影、柔和偏淡胶囊体与细描边，无接缝无重影。
 */
@Composable
private fun LiquidMergeBrowserTopBar(
    expandProgress: Float,
    addressEditing: Boolean,
    displayDomain: String,
    isPlaceholder: Boolean,
    loadingProgress: Int,
    addressField: TextFieldValue,
    addressFocusRequester: FocusRequester,
    capsuleBg: Color,
    capsuleBorder: Color,
    capsuleShadow: Color,
    capsuleText: Color,
    secondaryText: Color,
    actionBlue: Color,
    onCloseClick: () -> Unit,
    onMoreClick: () -> Unit,
    onDomainClick: () -> Unit,
    onAddressChange: (TextFieldValue) -> Unit,
    onClearAddress: () -> Unit,
    onSubmitAddress: () -> Unit,
    onCancelAddress: () -> Unit,
) {
    val density = LocalDensity.current
    val t = expandProgress.coerceIn(0f, 1f)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp),
    ) {
        val totalW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val totalH = with(density) { 48.dp.toPx() }
        val capH = with(density) { 42.dp.toPx() }
        val r = capH / 2f
        val cy = totalH / 2f
        val collapsedW = (totalW * 0.44f).coerceIn(
            with(density) { 132.dp.toPx() },
            with(density) { 210.dp.toPx() },
        ).coerceAtMost((totalW - capH * 2f - with(density) { 24.dp.toPx() }).coerceAtLeast(capH))

        val cLeft0 = (totalW - collapsedW) / 2f
        val cRight0 = (totalW + collapsedW) / 2f
        val cLeft = cLeft0 * (1f - t)
        val cRight = cRight0 + (totalW - cRight0) * t
        val bridgeRange = with(density) { 42.dp.toPx() }
        val shadowRadius = with(density) { 12.dp.toPx() }
        val shadowDy = with(density) { 4.dp.toPx() }
        val strokeW = with(density) { 0.75.dp.toPx() }

        // 1. 连续液态水滴融合背景 + 统一立体投影 + 柔和细描边
        Canvas(modifier = Modifier.fillMaxSize()) {
            val mergedPath = buildLiquidMergedBarPath(
                totalW = totalW,
                cy = cy,
                r = r,
                cLeft = cLeft,
                cRight = cRight,
                bridgeRange = bridgeRange,
            )
            val fillPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                style = AndroidPaint.Style.FILL
                color = capsuleBg.toArgb()
                setShadowLayer(shadowRadius, 0f, shadowDy, capsuleShadow.toArgb())
            }
            val borderPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                style = AndroidPaint.Style.STROKE
                strokeWidth = strokeW
                color = capsuleBorder.toArgb()
            }
            drawIntoCanvas { canvas ->
                canvas.nativeCanvas.drawPath(mergedPath, fillPaint)
                canvas.nativeCanvas.drawPath(mergedPath, borderPaint)
            }
        }

        // 2. 左侧关闭图标（随融合吞并平滑缩放淡出）
        val sideAlpha = (1f - t * 2.4f).coerceIn(0f, 1f)
        val sideScale = 1f - 0.24f * t
        if (sideAlpha > 0.01f) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .size(42.dp)
                    .clip(CircleShape)
                    .clickable(enabled = !addressEditing, onClick = onCloseClick)
                    .graphicsLayer {
                        alpha = sideAlpha
                        scaleX = sideScale
                        scaleY = sideScale
                    },
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = "关闭浏览器",
                    tint = capsuleText,
                    modifier = Modifier.size(21.dp),
                )
            }
        }

        // 3. 右侧更多图标（随融合吞并平滑缩放淡出）
        if (sideAlpha > 0.01f) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .size(42.dp)
                    .clip(CircleShape)
                    .clickable(enabled = !addressEditing, onClick = onMoreClick)
                    .graphicsLayer {
                        alpha = sideAlpha
                        scaleX = sideScale
                        scaleY = sideScale
                    },
            ) {
                Icon(
                    imageVector = Icons.Filled.MoreHoriz,
                    contentDescription = "更多",
                    tint = capsuleText,
                    modifier = Modifier.size(23.dp),
                )
            }
        }

        // 4. 居中域名展示态（常态可点击触发水滴延伸展开）
        val domainAlpha = (1f - t * 2.6f).coerceIn(0f, 1f)
        if (domainAlpha > 0.01f) {
            val domainWidthDp = with(density) { (cRight - cLeft).coerceAtLeast(capH).toDp() }
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .width(domainWidthDp)
                    .height(42.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .clickable(enabled = !addressEditing, onClick = onDomainClick)
                    .alpha(domainAlpha),
            ) {
                Text(
                    text = displayDomain,
                    color = if (isPlaceholder) secondaryText else capsuleText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 16.dp),
                )
                if (loadingProgress in 1..99) {
                    LinearProgressIndicator(
                        progress = { loadingProgress / 100f },
                        color = actionBlue,
                        trackColor = Color.Transparent,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(2.5.dp),
                    )
                }
            }
        }

        // 5. 展开后的全宽域名搜索输入框（随水滴延伸到位渐显）
        val editorAlpha = ((t - 0.30f) / 0.70f).coerceIn(0f, 1f)
        if (addressEditing || editorAlpha > 0.01f) {
            val editorWidthDp = with(density) { (cRight - cLeft).coerceAtLeast(capH).toDp() }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .align(Alignment.Center)
                    .width(editorWidthDp)
                    .height(42.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .alpha(editorAlpha)
                    .padding(start = 14.dp, end = 6.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Search,
                    contentDescription = null,
                    tint = secondaryText,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Box(
                    contentAlignment = Alignment.CenterStart,
                    modifier = Modifier.weight(1f),
                ) {
                    if (addressField.text.isEmpty()) {
                        Text(
                            text = "搜索或输入网址",
                            color = secondaryText,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = addressField,
                        onValueChange = onAddressChange,
                        singleLine = true,
                        textStyle = TextStyle(
                            color = capsuleText,
                            fontSize = 14.sp,
                        ),
                        cursorBrush = SolidColor(actionBlue),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            imeAction = ImeAction.Search,
                        ),
                        keyboardActions = KeyboardActions(
                            onSearch = { onSubmitAddress() },
                            onGo = { onSubmitAddress() },
                            onDone = { onSubmitAddress() },
                            onSend = { onSubmitAddress() },
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(addressFocusRequester)
                            .onPreviewKeyEvent { ev ->
                                if (ev.key == Key.Enter || ev.key == Key.NumPadEnter) {
                                    if (ev.type == KeyEventType.KeyUp) onSubmitAddress()
                                    true
                                } else if (ev.key == Key.Escape && ev.type == KeyEventType.KeyUp) {
                                    onCancelAddress()
                                    true
                                } else {
                                    false
                                }
                            },
                    )
                }
                if (addressField.text.isNotEmpty()) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onClearAddress),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "清空",
                            tint = secondaryText,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (addressField.text.isNotBlank()) actionBlue else secondaryText.copy(alpha = 0.22f),
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable {
                            if (addressField.text.isNotBlank()) onSubmitAddress() else onCancelAddress()
                        },
                ) {
                    Text(
                        text = if (addressField.text.isNotBlank()) "前往" else "取消",
                        color = if (addressField.text.isNotBlank()) Color.White else capsuleText,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }
}

/**
 * 构建顶部三胶囊的液态水滴融合路径：
 * 当中间胶囊向左右延伸靠近两侧圆形胶囊时，在间隙 `< bridgeRange` 区间生成对称二次贝塞尔内凹液桥，
 * 并通过 `Path.Op.UNION` 合并成单一无缝轮廓，实现水滴融合与分裂效果。
 */
private fun buildLiquidMergedBarPath(
    totalW: Float,
    cy: Float,
    r: Float,
    cLeft: Float,
    cRight: Float,
    bridgeRange: Float,
): AndroidPath {
    val leftCx = r
    val rightCx = totalW - r
    val top = cy - r
    val bottom = cy + r

    // 已完全合龙：直接返回干净的整条全宽圆角胶囊
    if (cLeft <= 0.5f && cRight >= totalW - 0.5f) {
        return AndroidPath().apply {
            addRoundRect(AndroidRectF(0f, top, totalW, bottom), r, r, AndroidPath.Direction.CW)
        }
    }

    val result = AndroidPath()

    val leftCircle = AndroidPath().apply {
        addCircle(leftCx, cy, r, AndroidPath.Direction.CW)
    }
    val rightCircle = AndroidPath().apply {
        addCircle(rightCx, cy, r, AndroidPath.Direction.CW)
    }
    val centerPill = AndroidPath().apply {
        addRoundRect(AndroidRectF(cLeft, top, cRight, bottom), r, r, AndroidPath.Direction.CW)
    }

    result.op(leftCircle, centerPill, AndroidPath.Op.UNION)
    result.op(rightCircle, AndroidPath.Op.UNION)

    // 左侧水滴液桥（左圆胶囊与中间延伸胶囊之间）
    val gapL = cLeft - (leftCx + r)
    if (gapL < bridgeRange && cLeft > 0.5f) {
        val merge = (1f - (gapL / bridgeRange).coerceIn(0f, 1f))
        val neckHalf = r * (0.18f + 0.82f * merge * merge)
        val x1 = leftCx
        val x2 = (cLeft + r).coerceAtMost(totalW * 0.5f)
        val midX = ((leftCx + r + cLeft) * 0.5f).coerceIn(x1, x2)
        val bridgeL = AndroidPath().apply {
            moveTo(x1, top)
            quadTo(midX, cy - neckHalf, x2, top)
            lineTo(x2, bottom)
            quadTo(midX, cy + neckHalf, x1, bottom)
            close()
        }
        result.op(bridgeL, AndroidPath.Op.UNION)
    }

    // 右侧水滴液桥（中间延伸胶囊与右圆胶囊之间）
    val gapR = (rightCx - r) - cRight
    if (gapR < bridgeRange && cRight < totalW - 0.5f) {
        val merge = (1f - (gapR / bridgeRange).coerceIn(0f, 1f))
        val neckHalf = r * (0.18f + 0.82f * merge * merge)
        val x1 = (cRight - r).coerceAtLeast(totalW * 0.5f)
        val x2 = rightCx
        val midX = ((cRight + rightCx - r) * 0.5f).coerceIn(x1, x2)
        val bridgeR = AndroidPath().apply {
            moveTo(x1, top)
            quadTo(midX, cy - neckHalf, x2, top)
            lineTo(x2, bottom)
            quadTo(midX, cy + neckHalf, x1, bottom)
            close()
        }
        result.op(bridgeR, AndroidPath.Op.UNION)
    }

    return result
}

@Composable
private fun MenuIconAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean,
    tint: Color,
    disabledTint: Color,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 4.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (enabled) tint else disabledTint,
            modifier = Modifier.size(19.dp),
        )
        Text(
            text = label,
            color = if (enabled) tint else disabledTint,
            fontSize = 10.5.sp,
            maxLines = 1,
        )
    }
}

/**
 * 仅旁路观察单指轻触事件（绝不拦截 WebView 任何点击、滚动、缩放与表单输入）：
 * 通过 `WebView.HitTestResult` + 页面实时 `document.elementFromPoint` 双重检测，
 * 仅当用户真正点击到页面空白区域时才触发胶囊显隐切换；点击链接、按钮、输入框及交互元素时绝不唤出胶囊。
 */
private class TapObservingFrameLayout(
    context: Context,
    private val onBlankTapDetected: () -> Unit,
) : FrameLayout(context) {
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var downTime = 0L
    private var moved = false
    private var multiTouch = false

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                downTime = ev.eventTime
                moved = false
                multiTouch = false
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                multiTouch = true
            }
            MotionEvent.ACTION_MOVE -> {
                if (abs(ev.x - downX) > touchSlop || abs(ev.y - downY) > touchSlop) {
                    moved = true
                }
            }
            MotionEvent.ACTION_UP -> {
                val duration = ev.eventTime - downTime
                if (!moved && !multiTouch && duration in 0L..320L) {
                    val tapX = ev.x
                    val tapY = ev.y
                    val childWebView = if (childCount > 0) getChildAt(0) as? WebView else null
                    if (childWebView == null) {
                        post { onBlankTapDetected() }
                    } else {
                        post { checkBlankAreaAndNotify(childWebView, tapX, tapY) }
                    }
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun checkBlankAreaAndNotify(wv: WebView, x: Float, y: Float) {
        val vw = wv.width.takeIf { it > 0 } ?: width.takeIf { it > 0 } ?: return
        val vh = wv.height.takeIf { it > 0 } ?: height.takeIf { it > 0 } ?: return
        val rx = (x / vw.toFloat()).coerceIn(0f, 1f)
        val ry = (y / vh.toFloat()).coerceIn(0f, 1f)
        val js = """
            (function(rx,ry){
              var x=rx*window.innerWidth, y=ry*window.innerHeight;
              var el=document.elementFromPoint(x,y);
              if(!el) return true;
              var cur=el;
              for(var i=0;i<8&&cur&&cur!==document.body&&cur!==document.documentElement;i++){
                var tag=(cur.tagName||'').toUpperCase();
                if(tag==='A'||tag==='BUTTON'||tag==='INPUT'||tag==='TEXTAREA'||tag==='SELECT'||
                   tag==='OPTION'||tag==='LABEL'||tag==='SUMMARY'||tag==='IMG'||tag==='SVG'||
                   tag==='VIDEO'||tag==='AUDIO'||tag==='CANVAS'||tag==='IFRAME'){
                  return false;
                }
                if(cur.isContentEditable) return false;
                var role=(cur.getAttribute&&cur.getAttribute('role')||'').toLowerCase();
                if(role==='button'||role==='link'||role==='tab'||role==='menuitem'||
                   role==='checkbox'||role==='radio'||role==='switch'||role==='textbox'||
                   role==='combobox'||role==='searchbox'||role==='option'||role==='slider'){
                  return false;
                }
                if(cur.onclick||(cur.getAttribute&&(cur.getAttribute('onclick')||
                   cur.getAttribute('tabindex')!==null||cur.getAttribute('href')||
                   cur.getAttribute('jsaction')))){
                  return false;
                }
                var cs=window.getComputedStyle?window.getComputedStyle(cur):null;
                if(cs&&cs.cursor==='pointer') return false;
                cur=cur.parentElement;
              }
              if(el===document.documentElement||el===document.body) return true;
              if(document.caretRangeFromPoint){
                var range=document.caretRangeFromPoint(x,y);
                if(range&&range.startContainer&&range.startContainer.nodeType===3){
                  var txt=(range.startContainer.textContent||'').trim();
                  if(txt.length>0){
                    var r=document.createRange();
                    r.selectNodeContents(range.startContainer);
                    var rects=r.getClientRects();
                    for(var j=0;j<rects.length;j++){
                      var rc=rects[j];
                      if(x>=rc.left-4&&x<=rc.right+4&&y>=rc.top-4&&y<=rc.bottom+4) return false;
                    }
                  }
                }
              }
              return true;
            })($rx,$ry);
        """.trimIndent()
        runCatching {
            wv.evaluateJavascript(js) { res ->
                if (res?.trim() == "true") {
                    onBlankTapDetected()
                }
            }
        }
    }
}

internal fun formatBrowserCapsuleDomain(rawUrl: String): String {
    val trimmed = rawUrl.trim()
    if (trimmed.isEmpty() || trimmed == ChromiumBotBrowserSurface.START_PAGE_URL) {
        return "搜索或输入网址"
    }
    val host = runCatching { Uri.parse(trimmed).host }.getOrNull()?.takeIf { it.isNotBlank() }
    return host ?: trimmed.removePrefix("https://").removePrefix("http://").substringBefore('/')
}

@Composable
private fun AgentClickPulseOverlay(
    pulse: BotBrowserAgentPulse?,
    accentColor: Color,
    modifier: Modifier = Modifier,
) {
    val progress = remember { Animatable(1f) }
    var activePulse by remember { mutableStateOf<BotBrowserAgentPulse?>(null) }

    LaunchedEffect(pulse?.timestampMs) {
        if (pulse == null) return@LaunchedEffect
        val ageMs = System.currentTimeMillis() - pulse.timestampMs
        if (ageMs > 2_500L) return@LaunchedEffect
        activePulse = pulse
        progress.snapTo(0f)
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 1_000, easing = FastOutSlowInEasing),
        )
        activePulse = null
    }

    val p = activePulse ?: return
    val t = progress.value
    if (t >= 1f) return

    Canvas(modifier = modifier) {
        val cx = (p.rx.coerceIn(0f, 1f)) * size.width
        val cy = (p.ry.coerceIn(0f, 1f)) * size.height
        val alpha = (1f - t).coerceIn(0f, 1f)
        val outerRadius = 14.dp.toPx() + 34.dp.toPx() * t
        val innerRadius = 6.dp.toPx() + 6.dp.toPx() * t
        drawCircle(
            color = accentColor.copy(alpha = alpha * 0.25f),
            radius = outerRadius,
            center = Offset(cx, cy),
        )
        drawCircle(
            color = accentColor.copy(alpha = alpha * 0.9f),
            radius = outerRadius,
            center = Offset(cx, cy),
            style = Stroke(width = 2.dp.toPx()),
        )
        drawCircle(
            color = accentColor.copy(alpha = alpha),
            radius = innerRadius,
            center = Offset(cx, cy),
        )
    }
}

private tailrec fun Context.findHostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findHostActivity()
    else -> null
}
