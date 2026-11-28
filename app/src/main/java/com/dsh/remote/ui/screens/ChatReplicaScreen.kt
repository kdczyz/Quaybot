package com.dsh.remote.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.absoluteValue
import kotlin.math.exp
import kotlin.math.roundToInt
import com.dsh.remote.ui.screens.chat.BgBlack
import com.dsh.remote.ui.screens.chat.BorderLight
import com.dsh.remote.ui.screens.chat.BotAvatarModule
import com.dsh.remote.ui.screens.chat.BotAvatarModuleReservedHeight
import com.dsh.remote.ui.screens.chat.effectiveAvatarPrefs
import com.dsh.remote.ui.screens.chat.rememberBotAvatarPrefsState
import com.dsh.remote.ui.screens.chat.toAvatarConfig
import com.dsh.remote.ui.screens.chat.ChatJumpArrowGapDp
import com.dsh.remote.ui.screens.chat.ChatJumpToLatestButton
import com.dsh.remote.ui.screens.chat.chatJumpArrowBottomPx
import com.dsh.remote.ui.screens.chat.ChatMode
import com.dsh.remote.ui.screens.chat.ChatReplicaActions
import com.dsh.remote.ui.screens.chat.ChatReplicaDataSource
import com.dsh.remote.ui.screens.chat.ChatReplicaUiState
import com.dsh.remote.ui.screens.chat.ReplicaFolder
import com.dsh.remote.ui.screens.chat.ReplicaInputBar
import com.dsh.remote.ui.screens.chat.ReplicaLeftSidebar
import com.dsh.remote.ui.screens.chat.ReplicaMessage
import com.dsh.remote.ui.screens.chat.ReplicaMessageList
import com.dsh.remote.ui.screens.chat.ReplicaRightSidebar
import com.dsh.remote.ui.screens.chat.ReplicaSession
import com.dsh.remote.ui.screens.chat.ReplicaTopBar
import com.dsh.remote.ui.screens.chat.TextWhite
import com.dsh.remote.ui.screens.chat.initialMessages
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 复刻截图的聊天界面 — 按 dsh-remote-app 现有栈写的 Compose 版。
 *
 * 位置：dsh-remote-app/app/src/main/java/com/dsh/remote/ui/screens/ChatReplicaScreen.kt
 * 依赖：只有 Jetpack Compose + Material3 Icons，项目已有，无需加依赖。
 * 导航：composable("chat_replica") { ChatReplicaScreen() }
 * 头像：把头像图放进 res/drawable/avatar_doubao.png 后，
 *   把 Avatar 里的 Box 换成 Image(painterResource(R.drawable.avatar_doubao))。
 * 注意：不要底部 5 个按钮导航栏，本文件不含 BottomNavigation。
 * 顶栏/底栏：头像 + “豆包”胶囊 + “邀请”胶囊 + 汉堡按钮、输入胶囊都是悬浮的，
 *   直接叠在消息列表上面，本身没有任何黑色背板遮挡。
 * 键盘：点输入框弹键盘时页面内容跟随键盘上移（微信式丝滑跟随），
 *   主页面加 imePadding()（Compose 1.7 无 navigationBarsWithImePadding/union，用 imePadding+导航栏内边距组合），
 *   键盘高度逐帧同步，输入胶囊始终贴在键盘上方。
 * 会话栏滚动：进入/切换会话一律瞬时落在最新内容（列表状态按 currentSessionId 重建，
 *   不继承上一会话的像素位置），上滑离开底部时输入栏正上方浮出「回到底部」箭头
 *   （chat/ChatJumpToBottom.kt），点击柔和滚回最新内容并补齐长回复撑出视口的溢出像素。
 * 侧边栏：点左上角两条杠，侧边栏占屏幕 82%（参考 DSH 项目实测），
 *   主页面被整体向右推开，右侧露出约 18%，主页面左上/左下角是
 *   28dp 圆角 + 阴影，像一张卡片被推开一样，点右侧主页面可收起。
 *   左右滑动跟手 + 惯性：手指拖动主页面实时跟随，松手按速度
 *   （>400px/s）和拖过一半的距离惯性打开/收起，否则弹回。
 *
 * 文件结构（对标 remote 的 ui/ 分层，ui/md/ 子包的写法，2026-11-16 09:15 已修）：
 * 本文件只留入口编排：状态 + 手势 + 偏移/圆角计算 + 四块拼装。
 * 叶子 UI 全在 ui/screens/chat/ 子包：
 * - ChatReplicaContracts.kt：接口声明（目标契约，本地已接线，见 INTERFACE.md 第 4 节）
 * - ChatReplicaTheme.kt：颜色（浅色模式 #F5F6F7，名字沿用旧的 BgBlack/TextWhite）+
 *   ReplicaMessage(text, isUser, card) + ReplicaCard + initialMessages
 * - TopBar.kt：悬浮顶栏（头像 / 豆包胶囊 / 更多）
 * - MessageList.kt：消息列表（浅色气泡 + 富媒体卡片，含 IP 蓝色下划线）
 * - InputBar.kt：悬浮底部输入胶囊
 * - ChatJumpToBottom.kt：「回到底部」悬浮箭头 + 贴底容差口径 + 箭头偏移纯函数
 * - LeftSidebar.kt：左侧边栏（模式切换 / 文件夹 / 账号胶囊 / 设置，背板已移除）
 * - RightSidebar.kt：右侧边栏（轨迹时间线面板，无背板浮空）
 * 接口说明见根目录 INTERFACE.md（v3，含各模块实际签名与支持状态）。
 * 数据层不动：gateway/、net/、ssh/、store/ 一行没动；
 * 独立运行用本文件底部的 LocalChatReplicaDataSource（内存假实现）；
 * 接真实数据时把 dataSource 换成 GatewayChatReplicaDataSource，
 * 消息走 LiveSession 的 StateFlow，发送接到 DshRpc 即可。
 */

// ---- 完整入口：数据走 state，回调走 actions，消息走 dataSource ----
// 侧边栏显隐、跟手拖动、头像/名字展开是瞬态 UI 状态，由本函数内部持有；
// state 只带数据（消息初始值 / 输入 / 模式 / 账号 / 文件夹 / 轨迹）。
// onCloseSidebar 在这里同时收起左右栏并转发给 actions。
// messageContent：消息区插槽。默认渲染 dataSource 的 ReplicaMessageList（浅色假数据气泡，
// 独立运行用）；接 remote 时传 RemoteMessageList（ChatScreen 的行渲染，气泡/Markdown/工具卡
// 沿用 remote 的）。插槽自己管滚动跟随，入口只提供 listState。
// 拖动性能：偏移走 Animatable（静止位）+ dragOffsetPx（手指位），经 Modifier.offset { }
// lambda 以 IntOffset 应用——拖动中只走 layout，不重组消息列表和侧边栏；
// 侧边栏显隐用 derivedStateOf 只在开/合边界变化时重组。
// 圆角/上下留白/描边按拖动进度（|总偏移|/侧边栏宽）插值，主页面随手指从屏幕边缘
// 缓慢收缩，不跳变；两次滑动规则：从左栏/右栏出发的一程只能回中间页，不能直达另一侧，
// 想去另一侧必须回到中间页后再滑一次（见 onDragStarted/onDragStopped 的 dragStartOffsetPx）。
// 落位动画统一走 animateOffsetTo（协程）：它先把静止位 snap 到松手时的总偏移，
// 再清手指位、动画到目标 —— v6 之前 onDragStopped 里先清手指位再改布尔，
// 松手瞬间页面先跳回静止位（回弹：关一下再展开），落位动画再把它推开。
// v6 试过把插值改到绘制阶段（graphicsLayer/drawWithContent），
// 但在 App 里没生效（主页不缩小、圆角不出），已撤回，改回 mode 仓库的组合阶段插值，1:1。
// v8：侧边栏显隐看总偏移（收起动画里主页面完全盖住前不卸载，侧边栏不再先消失）；
// draggable 从主页面盒子移到根容器，全屏任意位置都能左右滑开/收起侧边栏
// （顶栏、输入框、侧边栏区域都行；竖向滑动、点按不受影响）。
/**
 * 左侧边栏展开状态下继续滑动切换模式（标准模式 <-> BOT 模式）的纯数学与阈值模型。
 */
internal object LeftSidebarModeSwipeMath {
    /** 将超过侧边栏宽度的原始拉动距离映射为柔和渐近的橡胶阻尼视觉位移。 */
    fun dampedVisualOffsetPx(rawOverPullPx: Float, maxVisualPx: Float): Float {
        if (rawOverPullPx <= 0f || maxVisualPx <= 0f) return 0f
        val norm = rawOverPullPx / (maxVisualPx * 2.2f)
        return maxVisualPx * (1f - exp(-norm.toDouble()).toFloat())
    }

    /** 归一化拉动进度（0f..1f），用于驱动提示胶囊与进度条。 */
    fun progress(rawOverPullPx: Float, triggerThresholdPx: Float): Float {
        if (triggerThresholdPx <= 0f) return 0f
        return (rawOverPullPx / triggerThresholdPx).coerceIn(0f, 1f)
    }

    /** 带迟滞回差的武装判定：达到触发阈值时武装，拉回低于解除阈值时解除，避免边界反复震动。 */
    fun nextArmedState(
        currentlyArmed: Boolean,
        rawOverPullPx: Float,
        triggerThresholdPx: Float,
        disarmThresholdPx: Float = triggerThresholdPx * 0.72f,
    ): Boolean = when {
        !currentlyArmed && rawOverPullPx >= triggerThresholdPx -> true
        currentlyArmed && rawOverPullPx < disarmThresholdPx -> false
        else -> currentlyArmed
    }

    /** 松手时是否应切换模式（已武装，或短距离继续快速甩动）。 */
    fun shouldToggleModeOnRelease(
        armed: Boolean,
        rawOverPullPx: Float,
        velocityPx: Float,
        quickFlingMinPullPx: Float,
        quickFlingMinVelocityPx: Float = 680f,
    ): Boolean = armed || (rawOverPullPx >= quickFlingMinPullPx && velocityPx >= quickFlingMinVelocityPx)
}

@Composable
fun ChatReplicaScreen(
    state: ChatReplicaUiState,
    actions: ChatReplicaActions,
    dataSource: ChatReplicaDataSource,
    onMenuClick: () -> Unit = {},
    onInviteClick: () -> Unit = {},
    leftSidebarSettingsContent: (@Composable (onClose: () -> Unit) -> Unit)? = null,
    rightSidebarContent: (@Composable () -> Unit)? = null,
    messageContent: @Composable (LazyListState, Dp) -> Unit = { listState, _ ->
        val messages by dataSource.messages.collectAsState()
        // 键盘展开/收起时不要用 animateScrollToItem 做动画滚动，
        // 动画滚动在窗口 resize 期间会掉帧，改成瞬间滚动
        LaunchedEffect(messages.size) {
            if (messages.isNotEmpty()) listState.scrollToItem(messages.size - 1)
        }
        ReplicaMessageList(
            messages = messages,
            listState = listState,
            // 顶部预留出 bot 形象卡的位置（真实链路由 RemoteMessageList 的 contentPadding 预留）
            modifier = Modifier
                .fillMaxSize()
                .padding(top = 88.dp + BotAvatarModuleReservedHeight)
        )
    }
) {
    // 瞬态 UI 状态：初始值取 state，之后由本函数内部改
    var showSidebar by remember { mutableStateOf(state.showLeftSidebar) }
    var showRightSidebar by remember { mutableStateOf(state.showRightSidebar) }
    // 顶部中间的头像/名字胶囊气泡已移除（见 TopBar.kt），对应瞬态状态一并删除。
    // 跟手滑动：静止位 offsetAnim（px，松手动画落位）+ 手指位 dragOffsetPx（px，拖动中同步改），
    // 两者之和经 offset{} lambda 以 IntOffset 应用，只走 layout 不重组内容
    var isDragging by remember { mutableStateOf(false) }
    var dragOffsetPx by remember { mutableFloatStateOf(0f) }
    // 本次手势出发时的静止位：决定这一下能去哪 —— 从左栏/右栏出发只能回中间页，
    // 不能一次滑到另一侧；想去另一侧必须再滑一次（中间页 → 另一侧）
    var dragStartOffsetPx by remember { mutableFloatStateOf(0f) }
    var dragExpandHapticFired by remember { mutableStateOf(false) }
    // 左侧边栏展开状态下继续拉动切换模式（标准 <-> BOT）的过拉状态与回弹动画
    var leftOverPullRawPx by remember { mutableFloatStateOf(0f) }
    var leftOverPullArmed by remember { mutableStateOf(false) }
    val leftOverPullAnim = remember { Animatable(0f) }
    var overPullSnapJob by remember { mutableStateOf<Job?>(null) }
    val offsetAnim = remember { Animatable(0f) }
    val haptic = LocalHapticFeedback.current
    // 会话栏列表状态按会话重建：切会话绝不能继承上一会话的像素位置（否则进新会话先闪在旧位置，
    // 再被滚动动画拖到底），也不能留着旧的 layoutInfo 快照 —— 空会话的原生空态页上，
    // 残留的「不在底部」判定会让输入框上方凭空冒出一个「回到底部」箭头。
    // 每次进入会话都是全新状态（首帧在第 0 项），由 RemoteMessageList 的进会话贴底协程瞬时落到最新内容。
    val listState = remember(state.currentSessionId) { LazyListState() }
    // Bot 形象本地偏好（形象/配色/材质/体积），点击顶部形象卡可自定义
    val botAvatarPrefs = rememberBotAvatarPrefsState()
    // 键盘跟随（微信式，按用户方案重做）：主页面不再用 imePadding 缩整体——Box 收缩会让
    // 列表底部内容被截，且 imeNestedScroll 在 1.7.2 上推不动。改为：列表底部 padding =
    // 键盘/导航栏实时高度 + 输入框高度 + 16dp，键盘每帧高度增量用 dispatchRawDelta 同步
    // 推列表上移；停在历史消息中间也不会跳回底部（只推增量，不 scrollToItem）。
    // 注意：1.7.2 没有 navigationBarsWithImePadding()，底部内边距用 maxOf(ime, navigationBars)。
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var inputBarHeightPx by remember { mutableIntStateOf(0) }
    // 「主输入卡片」自身高度（不含队列/待办 dock 与斜杠菜单）：底部渐隐遮罩按它定位
    // 折叠态卡片中线，保证会话内容不会越过输入框的中线。
    var composerHeightPx by remember { mutableIntStateOf(0) }
    // 输入栏整摞高度（斜杠菜单 + 队列/待办 dock + 输入卡片），只用于把「回到底部」箭头
    // 摆到整个输入栏正上方：斜杠菜单弹出时输入卡片本身高度不变，但挡住箭头的区域变高了。
    var inputStackHeightPx by remember { mutableIntStateOf(0) }
    val imeInsets = WindowInsets.ime
    val navInsets = WindowInsets.navigationBars

    // 任意一侧侧边栏处于打开或滑动展开中时，主会话页忽略键盘高度变化，避免侧边栏搜素框调起键盘时误抬升主页面与主输入框
    val sidebarActive by remember {
        derivedStateOf { showSidebar || showRightSidebar || (offsetAnim.value + dragOffsetPx).absoluteValue > 0.5f }
    }
    // 侧边栏处于手指跟手拖动或松手落位动画的短暂区间（~260ms）：冻结主聊天区与右侧轨迹面板的流式后台重组，保证 60/120fps 满帧跟手
    val sidebarMoving by remember {
        derivedStateOf { isDragging || offsetAnim.isRunning }
    }

    // 打开侧边栏时自动收起主会话页键盘
    LaunchedEffect(showSidebar, showRightSidebar) {
        if (showSidebar || showRightSidebar) {
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
        }
    }

    // 底部内边距是高频状态（键盘 / 输入卡片展开期间每帧变化）。
    // 关键：不要让 ChatReplicaScreen 本体直接读它，否则每帧都会重组整屏（含巨大的左侧会话栏），
    // 表现为「会话多时展开输入框卡顿掉帧」。改为写一个独立 State，只在 MessageContentSlot 叶子节点里读取，
    // 把每帧重组范围收敛到消息列表本身；其余顶栏 / 侧栏 / Bot 形象完全不参与。
    val bottomContentPaddingState = remember {
        mutableStateOf(with(density) { navInsets.getBottom(density).toDp() } + 84.dp)
    }
    // 在 snapshotFlow 中读取 imeInsets，避免键盘动画期间每帧触发整个 ChatReplicaScreen 重组。
    // 关键修复：键盘/输入卡片展开时不再逐帧 dispatchRawDelta（那会在 260ms 动画里发 16+ 次
    // 命令式滚动，每次强制 LazyColumn 全量 relayout，并与消息列表自己的贴底协程抢 MutatorMutex）。
    // 现在只更新 contentPadding：LazyColumn 在贴底状态下会自动把末项顶上来，零命令式滚动。
    LaunchedEffect(density, listState) {
        snapshotFlow {
            val imePx = if (sidebarActive) 0 else imeInsets.getBottom(density)
            val navPx = navInsets.getBottom(density)
            maxOf(imePx, navPx) + inputBarHeightPx
        }.collect { totalPx ->
            bottomContentPaddingState.value = with(density) { totalPx.toDp() } + 16.dp
        }
    }
    // 落位动画的唯一入口：先取消上一次，再把静止位 snap 到当前总偏移（手指位置），
    // 然后清手指位、动画到目标。snap 这一步是关键 —— 不先对齐就清手指位，
    // 松手瞬间页面会跳回旧静止位（回弹），动画再把它推开。
    // onDragStarted 里取消它（落位动画中途再上手抓，直接跟手，不跟动画较劲）。
    val scope = rememberCoroutineScope()
    var snapJob by remember { mutableStateOf<Job?>(null) }
    fun animateOffsetTo(targetPx: Float) {
        snapJob?.cancel()
        snapJob = scope.launch {
            offsetAnim.snapTo(offsetAnim.value + dragOffsetPx)
            dragOffsetPx = 0f
            offsetAnim.animateTo(targetPx, tween(durationMillis = 260, easing = FastOutSlowInEasing))
        }
    }

    // 任意收起侧边栏操作（滑动关闭、点击右侧主页面、新建/切换会话等）均自动收起主机切换胶囊
    LaunchedEffect(showSidebar) {
        if (!showSidebar && state.accountPanelExpanded) {
            actions.onAccountCollapse()
        }
    }

    // 收起左右栏：先改本地显隐，再转发给 actions
    val closeSidebars: () -> Unit = {
        showSidebar = false
        showRightSidebar = false
        animateOffsetTo(0f)
        if (state.accountPanelExpanded) actions.onAccountCollapse()
        actions.onCloseSidebar()
    }

    // 侧边栏宽按屏幕宽算（根容器是 fillMaxSize，maxWidth 就是屏幕宽）：
    // draggable 要挂在根容器上（全屏任意位置都能左右滑），
    // 根容器的 modifier 在 BoxWithConstraints 内容跑起来之前就定下来了，
    // 等不到里面的 maxWidth，所以宽在这里先算好。
    // 右侧侧边栏和左侧一样宽：82%（90% 时主页面窄条比 48px 圆角还窄，圆角描边显不出来）
    val sidebarWidthPx = with(LocalDensity.current) {
        LocalConfiguration.current.screenWidthDp.dp.toPx() * 0.82f
    }
    val rightSidebarWidthPx = sidebarWidthPx
    val modeSwipeTriggerPx = with(density) { 64.dp.toPx() }
    val modeSwipeMaxVisualPx = with(density) { 38.dp.toPx() }
    val modeSwipeQuickFlingPx = with(density) { 22.dp.toPx() }
    // 过拉进度是每帧变化的高频状态：放进独立 State，只在横滑手势的 lambda 里写，
    // 由 LeftSidebar 内部的叶子节点读取，避免每帧重组整个左栏（会话多时尤其卡）。
    // 显示与否另用派生布尔，只在越过可见阈值的边界变化时重组。
    val leftModeSwipeProgressState = remember { mutableStateOf(0f) }
    val leftModeSwipeVisibleState = remember { mutableStateOf(false) }
    val visualLeftOverPullPx by remember {
        derivedStateOf {
            if (isDragging) LeftSidebarModeSwipeMath.dampedVisualOffsetPx(leftOverPullRawPx, modeSwipeMaxVisualPx)
            else leftOverPullAnim.value
        }
    }
    // 武装状态每帧最多翻转一次，用独立 state 隔离，配合进度条做平滑过渡动画。
    val leftArmedState = remember { mutableStateOf(false) }
    LaunchedEffect(leftOverPullArmed) { leftArmedState.value = leftOverPullArmed }
    fun releaseLeftOverPull() {
        val currentVisual = LeftSidebarModeSwipeMath.dampedVisualOffsetPx(leftOverPullRawPx, modeSwipeMaxVisualPx)
        leftOverPullRawPx = 0f
        leftOverPullArmed = false
        leftModeSwipeProgressState.value = 0f
        leftModeSwipeVisibleState.value = false
        leftArmedState.value = false
        overPullSnapJob?.cancel()
        if (currentVisual > 0.5f) {
            overPullSnapJob = scope.launch {
                leftOverPullAnim.snapTo(currentVisual)
                leftOverPullAnim.animateTo(0f, tween(durationMillis = 220, easing = FastOutSlowInEasing))
            }
        }
    }
    LaunchedEffect(state.openRightSidebarNonce) {
        if (state.openRightSidebarNonce > 0) {
            showSidebar = false
            showRightSidebar = true
            animateOffsetTo(-rightSidebarWidthPx)
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(BgBlack)
            // 左右滑动跟手 + 惯性：挂在根容器上，全屏任意位置都能左右滑开/收起侧边栏
            // （顶栏、输入框、侧边栏区域都行；竖向滑动、点按不受影响）。
            // 之前挂在主页面盒子上，只有主页面区域能滑，顶栏和侧边栏区域滑不动。
            .draggable(
                state = rememberDraggableState { deltaPx ->
                    // 左侧边栏已展开（且未打开内嵌设置页）时：
                    // 往展开方向继续滑动（突破 sidebarWidthPx）进入橡胶阻尼过拉，达到阈值震动并在松手时切换标准/BOT模式
                    val canOverPullSwitchMode = dragStartOffsetPx > 0f && !state.leftSidebarSettingsOpen
                    if (canOverPullSwitchMode) {
                        val currentTotal = offsetAnim.value + dragOffsetPx
                        val atLeftEdge = currentTotal >= sidebarWidthPx - 0.5f
                        if (leftOverPullRawPx > 0f || (atLeftEdge && deltaPx > 0f)) {
                            val nextRaw = leftOverPullRawPx + deltaPx
                            if (nextRaw >= 0f) {
                                leftOverPullRawPx = nextRaw
                                dragOffsetPx = sidebarWidthPx - offsetAnim.value
                                val nextArmed = LeftSidebarModeSwipeMath.nextArmedState(
                                    currentlyArmed = leftOverPullArmed,
                                    rawOverPullPx = leftOverPullRawPx,
                                    triggerThresholdPx = modeSwipeTriggerPx,
                                )
                                if (nextArmed && !leftOverPullArmed) {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                }
                                leftOverPullArmed = nextArmed
                                // 写独立 state：只让左栏横滑提示胶囊叶子节点重组，不牵动整个左栏。
                                val p = LeftSidebarModeSwipeMath.progress(leftOverPullRawPx, modeSwipeTriggerPx)
                                leftModeSwipeProgressState.value = p
                                leftModeSwipeVisibleState.value = p > 0.04f
                                leftArmedState.value = leftOverPullArmed
                                return@rememberDraggableState
                            } else {
                                // 反向拉回超过 0：清零过拉，将剩余负位移用于平滑关闭左侧边栏
                                leftOverPullRawPx = 0f
                                leftOverPullArmed = false
                                leftModeSwipeProgressState.value = 0f
                                leftModeSwipeVisibleState.value = false
                                leftArmedState.value = false
                                dragOffsetPx = (sidebarWidthPx - offsetAnim.value + nextRaw).coerceIn(
                                    -offsetAnim.value,
                                    sidebarWidthPx - offsetAnim.value,
                                )
                                return@rememberDraggableState
                            }
                        }
                    }

                    // 两次滑动规则：从中间页出发可去任意一侧；从左栏/右栏出发，
                    // 这一程只能回中间页（总偏移钳在 [0, +82%] 或 [-82%, 0]），
                    // 想去另一侧必须松手回到中间页后再滑一次
                    val (minTotal, maxTotal) = when {
                        dragStartOffsetPx > 0f -> 0f to sidebarWidthPx
                        dragStartOffsetPx < 0f -> -rightSidebarWidthPx to 0f
                        else -> -rightSidebarWidthPx to sidebarWidthPx
                    }
                    dragOffsetPx = (dragOffsetPx + deltaPx).coerceIn(
                        minTotal - offsetAnim.value,
                        maxTotal - offsetAnim.value
                    )
                    if (dragStartOffsetPx == 0f && !dragExpandHapticFired) {
                        val totalNow = offsetAnim.value + dragOffsetPx
                        val threshold = if (totalNow >= 0f) sidebarWidthPx * 0.5f else rightSidebarWidthPx * 0.5f
                        if (totalNow.absoluteValue >= threshold) {
                            dragExpandHapticFired = true
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                    }
                },
                orientation = Orientation.Horizontal,
                onDragStarted = {
                    dragStartOffsetPx = offsetAnim.value
                    dragExpandHapticFired = false
                    overPullSnapJob?.cancel()
                    leftOverPullRawPx = 0f
                    leftOverPullArmed = false
                    leftModeSwipeProgressState.value = 0f
                    leftModeSwipeVisibleState.value = false
                    leftArmedState.value = false
                    // 落位动画中途再上手抓：取消它，直接跟手，不跟动画较劲
                    snapJob?.cancel()
                    isDragging = true
                    focusManager.clearFocus(force = true)
                    keyboardController?.hide()
                },
                onDragStopped = { velocityPx ->
                    isDragging = false
                    val startPx = dragStartOffsetPx
                    val currentPx = offsetAnim.value + dragOffsetPx
                    val wasOverPulling = startPx > 0f && leftOverPullRawPx > 0f && !state.leftSidebarSettingsOpen
                    if (wasOverPulling) {
                        val shouldToggle = LeftSidebarModeSwipeMath.shouldToggleModeOnRelease(
                            armed = leftOverPullArmed,
                            rawOverPullPx = leftOverPullRawPx,
                            velocityPx = velocityPx,
                            quickFlingMinPullPx = modeSwipeQuickFlingPx,
                        )
                        val alreadyHaptic = leftOverPullArmed
                        releaseLeftOverPull()
                        if (shouldToggle) {
                            haptic.performHapticFeedback(
                                if (alreadyHaptic) HapticFeedbackType.TextHandleMove else HapticFeedbackType.LongPress,
                            )
                            actions.onModeToggle()
                        }
                        showSidebar = true
                        showRightSidebar = false
                        animateOffsetTo(sidebarWidthPx)
                        return@draggable
                    }
                    releaseLeftOverPull()
                    // 注意：这里不把 dragOffsetPx 清零，留给 animateOffsetTo：
                    // 它先把静止位 snap 到 currentPx，再清手指位，松手不跳变。
                    // 之前是先清零再改布尔，松手瞬间页面先跳回静止位（回弹：关一下再展开），
                    // 落位动画再把它推开 —— 这就是手动拉开完全展开后松手的回弹。
                    // 惯性：速度快按方向开/合，速度慢按拖过一半判断，否则弹回；
                    // 从左栏/右栏出发的这一下只能回左栏/右栏或中间页，绝不到另一侧
                    val targetPx = when {
                        startPx > 0f -> {
                            if (velocityPx < -400f || currentPx < sidebarWidthPx * 0.5f) {
                                showSidebar = false; showRightSidebar = false
                                if (state.accountPanelExpanded) actions.onAccountCollapse()
                                actions.onCloseSidebar()
                                0f
                            } else {
                                showSidebar = true; showRightSidebar = false; sidebarWidthPx
                            }
                        }
                        startPx < 0f -> {
                            if (velocityPx > 400f || currentPx > -rightSidebarWidthPx * 0.5f) {
                                showSidebar = false; showRightSidebar = false; 0f
                            } else {
                                showSidebar = false; showRightSidebar = true; -rightSidebarWidthPx
                            }
                        }
                        velocityPx > 400f -> { showSidebar = true; showRightSidebar = false; sidebarWidthPx }
                        velocityPx < -400f -> { showSidebar = false; showRightSidebar = true; -rightSidebarWidthPx }
                        currentPx > sidebarWidthPx * 0.5f -> { showSidebar = true; showRightSidebar = false; sidebarWidthPx }
                        currentPx < -rightSidebarWidthPx * 0.5f -> { showSidebar = false; showRightSidebar = true; -rightSidebarWidthPx }
                        else -> { showSidebar = false; showRightSidebar = false; 0f }
                    }
                    if (startPx == 0f && targetPx != 0f && !dragExpandHapticFired) {
                        dragExpandHapticFired = true
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                    animateOffsetTo(targetPx)
                }
            )
    ) {
        val density = LocalDensity.current
        // 顶栏纵向位移用的像素常量（组合阶段算一次，不随拖动变）：上下留白 12dp
        val gapPx = with(density) { 12.dp.toPx() }
        // 首次进入：按 state 的初始显隐把静止位放到位（一般是关闭 0，不动画）
        LaunchedEffect(Unit) {
            animateOffsetTo(
                when {
                    showSidebar -> sidebarWidthPx
                    showRightSidebar -> -rightSidebarWidthPx
                    else -> 0f
                }
            )
        }
        // 侧边栏只渲染当前要显示的那一个：两边都是 82% 宽、背景透明，
        // 同时渲染会在中间 18%~82% 区域互相透出，顶部图例/底部状态行叠成乱码。
        // 显隐看总偏移，不只看显隐布尔：收起时布尔一翻、静止位才刚开始从 ±82% 滑回 0，
        // 如果这时就卸载侧边栏，主页面还没滑回来盖住它，侧边栏先没了、底下露黑底；
        // 所以只要页面还偏着（总偏移 > 0.5px），对应侧的侧边栏就一直留着，
        // 偏移回到 0（主页面完全盖住）那一刻才卸载。
        // derivedStateOf 只在 0.5px 边界变化时重组，拖动/动画中每帧不重组。
        val showLeft by remember {
            derivedStateOf { showSidebar || (offsetAnim.value + dragOffsetPx) > 0.5f }
        }
        LaunchedEffect(showLeft) {
            if (!showLeft && state.leftSidebarSettingsOpen) {
                actions.onCloseSettings()
            }
        }
        val showRight by remember {
            derivedStateOf { showRightSidebar || (offsetAnim.value + dragOffsetPx) < -0.5f }
        }
        // 点主页面收起的遮罩：展开中或拖动中才有，只在偏移过 0 的边界变化时重组
        val overlayVisible by remember {
            derivedStateOf { (offsetAnim.value + dragOffsetPx).absoluteValue > 0.5f }
        }
        val isRightSide by remember {
            derivedStateOf {
                if (isDragging) offsetAnim.value + dragOffsetPx < 0f else showRightSidebar
            }
        }
        val rounded28Px = with(density) { 28.dp.toPx() }
        val borderStrokePx = with(density) { 2.dp.toPx() }
        val verticalShrinkPx = with(density) { 24.dp.toPx() }
        val maxCornerShape = remember { RoundedCornerShape(28.dp) }

        // ---- 左侧边栏（在主页面下层），只在左开或向右拖时渲染 ----
        if (showLeft) {
            ReplicaLeftSidebar(
                modifier = Modifier
                    .statusBarsPadding()
                    .graphicsLayer {
                        translationX = visualLeftOverPullPx * 0.35f
                    },
                selectedMode = state.selectedMode,
                modeSwipeProgressState = leftModeSwipeProgressState,
                modeSwipeVisibleState = leftModeSwipeVisibleState,
                modeSwipeArmedState = leftArmedState,
                onModeToggle = { actions.onModeToggle() },
                onSelectMode = { actions.onSelectMode(it) },
                botModeState = state.botModeState,
                botModeLoading = state.botModeLoading,
                botModeError = state.botModeError,
                botPluginInstall = state.botPluginInstall,
                activeBotId = state.activeBotId,
                activeRoomId = state.activeRoomId,
                botModelCatalog = state.botModelCatalog,
                botAvatarCatalog = state.botAvatarCatalog,
                botAvatarSyncing = state.botAvatarSyncing,
                onSelectBot = { botId ->
                    actions.onSelectBot(botId)
                    showSidebar = false
                    animateOffsetTo(0f)
                },
                onSaveBot = { botId, draft ->
                    actions.onSaveBot(botId, draft)
                    showSidebar = false
                    animateOffsetTo(0f)
                },
                onSaveBotAvatar = { botId, avatar -> actions.onSaveBotAvatar(botId, avatar) },
                onRandomizeBotAvatar = { botId -> actions.onRandomizeBotAvatar(botId) },
                onDeleteBot = { actions.onDeleteBot(it) },
                onStopBot = { actions.onStopBot(it) },
                onRefreshBotMode = { actions.onRefreshBotMode() },
                onInstallBotPlugin = { actions.onInstallBotPlugin() },
                onSelectRoom = { roomId ->
                    actions.onSelectRoom(roomId)
                    showSidebar = false
                    animateOffsetTo(0f)
                },
                onSaveRoom = { roomId, draft ->
                    actions.onSaveRoom(roomId, draft)
                    showSidebar = false
                    animateOffsetTo(0f)
                },
                onDeleteRoom = { actions.onDeleteRoom(it) },
                onNewSession = {
                    actions.onNewSession()
                    showSidebar = false
                    animateOffsetTo(0f)
                },
                onCloseSidebar = closeSidebars,
                folders = state.folders,
                currentSessionId = state.currentSessionId,
                switchingSessionId = state.switchingSessionId,
                onFolderToggle = { actions.onFolderToggle(it) },
                accountPanelExpanded = state.accountPanelExpanded,
                onAccountToggle = { actions.onAccountToggle() },
                onAccountCollapse = { actions.onAccountCollapse() },
                accounts = state.accounts,
                selectedAccount = state.selectedAccount,
                hostBotAvatarPrefs = state.hostBotAvatarPrefs,
                onAccountSelect = { actions.onAccountSelect(it) },
                onAccountEdit = { actions.onAccountEdit(it) },
                onAccountShowQr = { actions.onAccountShowQr(it) },
                onAddConnection = { actions.onAddConnection() },
                onSettingsClick = { actions.onSettingsClick() },
                settingsOpen = state.leftSidebarSettingsOpen,
                onCloseSettings = { actions.onCloseSettings() },
                settingsContent = leftSidebarSettingsContent,
                onSessionClick = {
                    actions.onSessionClick(it)
                    showSidebar = false
                    animateOffsetTo(0f)
                },
                onSessionPinToggle = { actions.onSessionPinToggle(it) },
                onSessionRename = { id, title -> actions.onSessionRename(id, title) },
                onSessionFork = { actions.onSessionFork(it) },
                onSessionArchive = { actions.onSessionArchive(it) },
                agentPresets = state.agentPresets,
                activePresetId = state.activePresetId,
                onSelectAgentPreset = { actions.onSelectAgentPreset(it) },
                onNewSessionInWorkspace = { cwd ->
                    actions.onNewSessionInWorkspace(cwd)
                    showSidebar = false
                    animateOffsetTo(0f)
                },
                hostDirectoryListing = state.hostDirectoryListing,
                hostDirectoryLoading = state.hostDirectoryLoading,
                hostDirectoryError = state.hostDirectoryError,
                onBrowseHostDirectory = { actions.onBrowseHostDirectory(it) },
                onCreateHostDirectory = { p, n -> actions.onCreateHostDirectory(p, n) },
                onCreateWorkspace = { actions.onCreateWorkspace(it) },
                onRenameWorkspace = { id, title -> actions.onRenameWorkspace(id, title) },
                onDeleteWorkspace = { actions.onDeleteWorkspace(it) },
                onArchiveWorkspace = { id, title, sids -> actions.onArchiveWorkspace(id, title, sids) },
            )
        }

        // ---- 右侧边栏（在主页面下层）：只在右开或向左拖时渲染 ----
        if (showRight) {
            androidx.compose.runtime.CompositionLocalProvider(LocalSidebarMoving provides sidebarMoving) {
                if (rightSidebarContent != null) {
                    Box(modifier = Modifier.align(Alignment.CenterEnd).statusBarsPadding()) {
                        rightSidebarContent()
                    }
                } else {
                    ReplicaRightSidebar(
                        modifier = Modifier.align(Alignment.CenterEnd).statusBarsPadding(),
                        events = state.traceEvents,
                        items = state.traceChatItems,
                        hasMoreHistory = state.traceHasMoreHistory,
                        onLoadOlderHistory = { actions.onLoadOlderHistory() },
                        turns = state.traceTurns,
                        steps = state.traceSteps,
                        speedText = state.statSpeed,
                        cacheHitText = state.statCacheHit,
                        totalText = state.statTotal,
                        usageStats = state.usageStats,
                        activeContextWindow = state.activeContextWindow,
                        selectedTab = state.rightSidebarTab,
                        onSelectTab = { actions.onRightSidebarTabSelect(it) },
                        hostHome = state.hostHome,
                        hostRemoteUrl = state.hostRemoteUrl,
                        sessionCwd = state.sessionCwd,
                    )
                }
            }
        }

        // ---- 主页面：拖动与圆角/缩放在 graphicsLayer + drawWithContent GPU 阶段完成，拖动过程中触发 0 次内容重组 ----
        val borderColor = BorderLight
        Box(
            modifier = Modifier
                .graphicsLayer {
                    val total = offsetAnim.value + dragOffsetPx + visualLeftOverPullPx
                    val f = ((offsetAnim.value + dragOffsetPx).absoluteValue / sidebarWidthPx).coerceIn(0f, 1f)
                    translationX = total
                    if (f > 0.001f && size.height > 1f) {
                        val sy = ((size.height - verticalShrinkPx * f) / size.height).coerceIn(0.8f, 1f)
                        scaleY = sy
                        shape = maxCornerShape
                        clip = true
                    } else {
                        scaleY = 1f
                        shape = RectangleShape
                        clip = false
                    }
                }
                .fillMaxSize()
                .background(BgBlack)
                .drawWithContent {
                    drawContent()
                    val total = offsetAnim.value + dragOffsetPx
                    val f = (total.absoluteValue / sidebarWidthPx).coerceIn(0f, 1f)
                    if (f > 0.001f) {
                        drawRect(Color.Black.copy(alpha = 0.14f * f))
                        val r = rounded28Px * f
                        drawRoundRect(
                            color = borderColor.copy(alpha = f),
                            cornerRadius = CornerRadius(r, r),
                            style = Stroke(width = borderStrokePx),
                        )
                    }
                }
        ) {
            // 消息区：默认是 dataSource 的复刻气泡列表；接 remote 时由调用方传 RemoteMessageList
            androidx.compose.runtime.CompositionLocalProvider(LocalSidebarMoving provides sidebarMoving) {
                // 高频 bottom padding 只在 MessageContentSlot 叶子节点读取，
                // 键盘/输入卡片展开的每帧变化不会重组本函数（顶栏 / 侧栏 / 形象保持稳定）。
                MessageContentSlot(
                    bottomPaddingState = bottomContentPaddingState,
                    content = messageContent,
                    listState = listState,
                )
            }

            // 顶部渐变虚化：消息滚动到顶栏 / 形象后面时柔和消隐，形成毛玻璃式过渡
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(156.dp)
                    .background(
                        Brush.verticalGradient(
                            colorStops = arrayOf(
                                0.00f to BgBlack,
                                0.55f to BgBlack.copy(alpha = 0.92f),
                                0.82f to BgBlack.copy(alpha = 0.55f),
                                1.00f to BgBlack.copy(alpha = 0f),
                            )
                        )
                    )
            )

            // 背板遮罩（按红线口径）：红线 = 收起态输入卡片的垂直中线。
            //   · 红线以下：整片实色页面底，任何会话内容（气泡 / 工具卡片 / 代码块）都不再透出，
            //     连卡片两侧 16dp 留白、卡片下方 16dp+导航栏那一段也一并盖掉；
            //   · 红线以上：44dp 渐隐带，气泡是「化开」而不是被卡片上边缘切一刀。
            // 全部在绘制阶段算（键盘/导航栏 inset、实测卡片高度）：键盘动画期间只重绘、不重组整屏。
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .drawBehind {
                        val imePx = if (sidebarActive) 0 else imeInsets.getBottom(this)
                        val bottomPx = maxOf(imePx, navInsets.getBottom(this))
                        val cardHalfPx = composerHeightPx / 2f
                        // 卡片底边距屏幕底 = bottomPx + 16dp；再抬半个卡片高就是卡片中线（红线）
                        val lineY = size.height - bottomPx - 16.dp.toPx() - cardHalfPx
                        if (lineY < size.height) {
                            val fadePx = ChatComposerVeilFadeDp.toPx() + cardHalfPx
                            val fadeTop = (lineY - fadePx).coerceAtLeast(0f)
                            if (lineY > fadeTop) {
                                drawRect(
                                    brush = Brush.verticalGradient(
                                        colorStops = arrayOf(
                                            0.00f to BgBlack.copy(alpha = 0f),
                                            0.45f to BgBlack.copy(alpha = 0.55f),
                                            0.78f to BgBlack.copy(alpha = 0.90f),
                                            1.00f to BgBlack,
                                        ),
                                        startY = fadeTop,
                                        endY = lineY,
                                    ),
                                    topLeft = Offset(0f, fadeTop),
                                    size = Size(size.width, lineY - fadeTop),
                                )
                            }
                            drawRect(
                                color = BgBlack,
                                topLeft = Offset(0f, lineY),
                                size = Size(size.width, size.height - lineY),
                            )
                        }
                    }
            )

            // 「回到底部」悬浮箭头：贴在整摞输入栏正上方（斜杠菜单弹出时自动再上抬），
            // 用户上滑离开底部时淡入，点一下回到最新内容。画在输入栏之前（z 序更低）：
            // 输入栏还没测出高度的头几帧，箭头会被输入卡片盖住，不会闪在卡片上。
            ChatJumpToLatestButton(
                listState = listState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .offset {
                        val imePx = if (sidebarActive) 0 else imeInsets.getBottom(this)
                        val bottomPx = maxOf(imePx, navInsets.getBottom(this))
                        // 没测到整摞高度时退回输入卡片高度（斜杠菜单未展开时两者一致）
                        val stackPx = if (inputStackHeightPx > 0) inputStackHeightPx else inputBarHeightPx
                        IntOffset(
                            0,
                            chatJumpArrowBottomPx(
                                bottomInsetPx = bottomPx,
                                barPaddingPx = 16.dp.roundToPx(),
                                stackHeightPx = stackPx,
                                gapPx = ChatJumpArrowGapDp.roundToPx(),
                            ),
                        )
                    },
            )

            // 悬浮底部输入栏（在 layout 阶段跟随键盘高度变化，顺滑零重组）
            ReplicaInputBar(
                input = state.input,
                onInputChange = { actions.onInputChange(it) },
                onSend = { actions.onSend(it) },
                onSendWithMode = { text, modeOverride -> actions.onSendWithMode(text, modeOverride) },
                onCancel = { actions.onCancel() },
                isRunning = state.isRunning,
                promptMode = state.promptMode,
                onPromptModeToggle = { actions.onPromptModeToggle() },
                queuedItems = state.queuedItems,
                onSteerQueuedItem = { actions.onSteerQueuedItem(it) },
                onEditQueuedItem = { id, txt -> actions.onEditQueuedItem(id, txt) },
                onRemoveQueuedItem = { actions.onRemoveQueuedItem(it) },
                onSteerAllQueued = { actions.onSteerAllQueued() },
                modelName = state.currentModelName,
                permissionLabel = state.permissionLabel,
                permissionValue = state.permissionValue,
                permissionOptions = state.permissionOptions,
                pendingAttachments = state.pendingAttachments,
                slashCommands = state.slashCommands,
                slashSkills = state.slashSkills,
                onSlashMenuOpen = { actions.onSlashMenuOpen() },
                onModelClick = { actions.onModelClick() },
                onPermissionClick = { actions.onPermissionClick() },
                onSelectPermission = { actions.onSelectPermission(it) },
                onPickAlbum = { actions.onPickAlbum() },
                onTakePhoto = { actions.onTakePhoto() },
                onPickFile = { actions.onPickFile() },
                onRemoveAttachment = { actions.onRemoveAttachment(it) },
                onRetryAttachment = { actions.onRetryAttachment(it) },
                onExecuteSlashCommand = { actions.onExecuteSlashCommand(it) },
                onOpenFeedback = { actions.onOpenFeedback() },
                todos = state.todos,
                runningCommands = state.runningCommands,
                onInterruptCommand = { actions.onInterruptCommand(it) },
                ignoreIme = sidebarActive,
                onCardHeightChanged = { inputBarHeightPx = it },
                onComposerHeightChanged = { composerHeightPx = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .offset {
                        val imePx = if (sidebarActive) 0 else imeInsets.getBottom(this)
                        val bottomPx = maxOf(imePx, navInsets.getBottom(this))
                        IntOffset(0, -bottomPx)
                    }
                    .padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
                    // 在 padding 之后量：得到整摞输入栏（斜杠菜单 + dock + 卡片）的内容高度，
                    // 给「回到底部」箭头定位用，不影响 bottomContentPaddingDp 那套卡片高度口径
                    .onSizeChanged { inputStackHeightPx = it.height }
            )

            // 展开时点主页面任意处收起侧边栏（左或右），透明点击拦截层（视觉变暗已由 drawWithContent GPU 绘制）
            if (overlayVisible) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(maxCornerShape)
                        .clickable { closeSidebars() }
                )
            }
        }

        // 悬浮顶栏：独立覆盖层，头像/胶囊的点击是 tap，不会被根容器的横向拖动手势吞掉；
        // statusBarsPadding 给系统状态栏留出空间（MainActivity 是 edge-to-edge）
        ReplicaTopBar(
            isBotMode = state.selectedMode == ChatMode.BOT,
            modifier = Modifier
                .graphicsLayer {
                    val total = offsetAnim.value + dragOffsetPx + visualLeftOverPullPx
                    val fraction = ((offsetAnim.value + dragOffsetPx).absoluteValue / sidebarWidthPx).coerceIn(0f, 1f)
                    translationX = total
                    translationY = gapPx * fraction
                }
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 8.dp, start = 16.dp, end = 16.dp),
            onMenuClick = {
                showSidebar = true
                showRightSidebar = false
                animateOffsetTo(sidebarWidthPx)
                actions.onMenuClick()
                onMenuClick()
            },
            onInviteClick = {
                showSidebar = false
                showRightSidebar = true
                animateOffsetTo(-rightSidebarWidthPx)
                actions.onInviteClick()
                onInviteClick()
            }
        )

        // 顶部居中的 bot 形象模块：
        // - 普通模式（HARNESS）：始终显示并编辑普通模式专属独立形象（dsh_bot_avatar）
        // - BOT 模式：每个 BOT 独立显示自己的形象（含单聊与群聊当前发言 BOT），与普通模式完全隔离
        val isBotMode = state.selectedMode == ChatMode.BOT
        val allKnownBots = state.botModeState?.bots.orEmpty()
        val visibleBots = state.botModeState?.visibleBots.orEmpty()
        val activeRemoteBot = if (isBotMode && state.activeRoomId == null) {
            visibleBots.firstOrNull { it.id == state.activeBotId } ?: visibleBots.firstOrNull()
        } else {
            null
        }
        val activeRemoteRoom = if (isBotMode && state.activeRoomId != null) {
            state.botModeState?.rooms?.firstOrNull { it.id == state.activeRoomId }
        } else {
            null
        }
        val roomSpeakerMember = activeRemoteRoom?.let { room ->
            room.members.firstOrNull { it.id == room.currentSpeakerId } ?: room.members.firstOrNull()
        }
        val roomSpeakerBot = roomSpeakerMember?.let { m ->
            allKnownBots.firstOrNull { it.id == m.id }
        }
        val topTargetBotId = activeRemoteBot?.id ?: roomSpeakerBot?.id ?: roomSpeakerMember?.id
        val topTargetBotName = activeRemoteBot?.name ?: roomSpeakerBot?.name ?: roomSpeakerMember?.name
        val remoteOverridePrefs = when {
            !isBotMode -> null
            activeRemoteBot != null -> activeRemoteBot.effectiveAvatarPrefs()
            roomSpeakerBot != null -> roomSpeakerBot.effectiveAvatarPrefs()
            roomSpeakerMember != null -> roomSpeakerMember.effectiveAvatarPrefs()
            else -> null
        }
        BotAvatarModule(
            signals = state.botAvatarSignals,
            prefsState = botAvatarPrefs,
            isBotMode = isBotMode,
            connectionText = state.connectionBannerText,
            connectionBusy = state.connectionBannerBusy,
            connectionError = state.connectionBannerError,
            onRetry = { actions.onBannerClick() },
            overridePrefs = remoteOverridePrefs,
            remoteBotId = topTargetBotId,
            remoteBotName = topTargetBotName,
            remoteSyncing = state.botAvatarSyncing,
            remoteCatalog = state.botAvatarCatalog,
            onSaveRemotePrefs = topTargetBotId?.let { bid ->
                { nextPrefs -> actions.onSaveBotAvatar(bid, nextPrefs.toAvatarConfig()) }
            },
            onRandomizeRemote = topTargetBotId?.let { bid ->
                { actions.onRandomizeBotAvatar(bid) }
            },
            modifier = Modifier
                .graphicsLayer {
                    val total = offsetAnim.value + dragOffsetPx + visualLeftOverPullPx
                    translationX = total
                }
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 8.dp),
        )
    }
}

/**
 * 消息区插槽的叶子包装：唯一读取高频 bottom padding 状态的地方。
 * 把状态读取下沉到这里，键盘/输入卡片展开时每帧只重组本节点及其 content 槽，
 * 不会牵动 ChatReplicaScreen 里的顶部 Bot 形象、左右侧栏等重量级组件。
 */
@Composable
private fun MessageContentSlot(
    bottomPaddingState: androidx.compose.runtime.State<Dp>,
    content: @Composable (LazyListState, Dp) -> Unit,
    listState: LazyListState,
) {
    val bottomPadding by bottomPaddingState
    content(listState, bottomPadding)
}

// ---- 简版入口：独立运行，数据状态归这里管，数据源是内存假实现 ----
// folders / 模式 / 账号 / 输入这些数据状态由这里持有，
// 每帧拼成 ChatReplicaUiState 快照传给完整入口；
// 瞬态 UI 状态（侧边栏显隐、拖动、头像/名字展开）归完整入口内部管。
@Composable
fun ChatReplicaScreen(
    onMenuClick: () -> Unit = {},
    onInviteClick: () -> Unit = {}
) {
    val dataSource = remember { LocalChatReplicaDataSource() }
    val scope = rememberCoroutineScope()
    var input by remember { mutableStateOf("") }
    var selectedMode by remember { mutableStateOf(ChatMode.BOT) }
    var selectedAccount by remember { mutableStateOf(0) }
    var accountPanelExpanded by remember { mutableStateOf(false) }
    var rightSidebarTab by remember { mutableStateOf("trajectory") }
    val folders = remember {
        mutableStateListOf<ReplicaFolder>().apply { addAll(ChatReplicaUiState().folders) }
    }
    var newSessionCounter by remember { mutableStateOf(0) }
    var forkCounter by remember { mutableStateOf(0) }

    fun updateSession(sessionId: String, transform: (ReplicaSession) -> ReplicaSession) {
        val folderIndex = folders.indexOfFirst { folder -> folder.sessions.any { it.id == sessionId } }
        if (folderIndex < 0) return
        val folder = folders[folderIndex]
        folders[folderIndex] = folder.copy(
            sessions = folder.sessions.map { if (it.id == sessionId) transform(it) else it }
        )
    }

    fun findSession(sessionId: String): ReplicaSession? =
        folders.firstNotNullOfOrNull { folder -> folder.sessions.firstOrNull { it.id == sessionId } }

    val actions = object : ChatReplicaActions {
        override fun onMenuClick() {}
        override fun onInviteClick() {}
        override fun onAvatarClick() {}
        override fun onNameClick() {}
        override fun onInputChange(text: String) { input = text }
        override fun onSend(text: String) {
            scope.launch { dataSource.send(text) }
            input = ""
        }
        override fun onModeToggle() { selectedMode = selectedMode.toggle() }
        override fun onNewSession() {
            if (folders.isEmpty()) return
            newSessionCounter += 1
            val first = folders[0]
            folders[0] = first.copy(
                sessions = first.sessions + ReplicaSession(
                    id = "sess-new-$newSessionCounter",
                    title = "新会话",
                    folder = first.id
                )
            )
        }
        override fun onCloseSidebar() {
            accountPanelExpanded = false
        }
        override fun onFolderToggle(folderId: String) {
            val index = folders.indexOfFirst { it.id == folderId }
            if (index >= 0) folders[index] = folders[index].copy(expanded = !folders[index].expanded)
        }
        override fun onSessionClick(sessionId: String) {
            // 独立运行没有后端可打开，收起侧边栏由完整入口处理
        }
        override fun onSessionPinToggle(sessionId: String) {
            updateSession(sessionId) { it.copy(pinned = !it.pinned) }
        }
        override fun onSessionRename(sessionId: String, title: String) {
            updateSession(sessionId) { it.copy(title = title) }
        }
        override fun onSessionFork(sessionId: String) {
            val source = findSession(sessionId) ?: return
            forkCounter += 1
            val copy = source.copy(
                id = "${source.id}-fork-$forkCounter",
                title = "${source.title} 副本",
                pinned = false
            )
            val folderIndex = folders.indexOfFirst { folder -> folder.sessions.any { it.id == sessionId } }
            if (folderIndex < 0) return
            val folder = folders[folderIndex]
            val at = folder.sessions.indexOfFirst { it.id == sessionId }
            val next = folder.sessions.toMutableList().apply { add(at + 1, copy) }
            folders[folderIndex] = folder.copy(sessions = next)
        }
        override fun onSessionArchive(sessionId: String) {
            updateSession(sessionId) { it.copy(archived = true) }
        }
        override fun onAccountToggle() { accountPanelExpanded = !accountPanelExpanded }
        override fun onAccountCollapse() { accountPanelExpanded = false }
        override fun onAccountSelect(index: Int) {
            selectedAccount = index
            accountPanelExpanded = false
        }
        override fun onAddConnection() {
            // 独立运行默认空实现：等 remote 的添加连接对话框
        }
        override fun onSettingsClick() {
            // 独立运行默认空实现：等 remote 的设置页
        }
        override fun onRightSidebarTabSelect(tab: String) {
            rightSidebarTab = tab
        }
    }

    val state = ChatReplicaUiState(
        input = input,
        selectedMode = selectedMode,
        selectedAccount = selectedAccount,
        accountPanelExpanded = accountPanelExpanded,
        folders = folders,
        traceItems = emptyList(),
        rightSidebarTab = rightSidebarTab,
    )
    ChatReplicaScreen(state, actions, dataSource, onMenuClick, onInviteClick)
}

// 独立运行的内存数据源：send 只追加用户消息，没有后端，不编造 AI 回复。
// 接 remote 时换成 GatewayChatReplicaDataSource（见 INTERFACE.md 第 5 节）。
internal val LocalSidebarMoving = androidx.compose.runtime.compositionLocalOf { false }

/** 红线上方渐隐带的可见高度（卡片中线之上）：会话内容柔和消隐，而不是被硬切一刀。 */
private val ChatComposerVeilFadeDp = 44.dp

internal class LocalChatReplicaDataSource(
    initial: List<ReplicaMessage> = initialMessages()
) : ChatReplicaDataSource {
    private val _messages = MutableStateFlow(initial)
    override val messages: StateFlow<List<ReplicaMessage>> = _messages.asStateFlow()
    override val streaming: StateFlow<Boolean> = MutableStateFlow(false)

    override suspend fun send(text: String) {
        _messages.value = _messages.value + ReplicaMessage(text, isUser = true)
    }

    override fun cancel() {}
}
