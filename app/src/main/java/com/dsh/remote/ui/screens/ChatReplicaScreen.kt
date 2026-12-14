package com.dsh.remote.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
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
import kotlin.math.roundToInt
import com.dsh.remote.ui.screens.chat.BgBlack
import com.dsh.remote.ui.screens.chat.BorderLight
import com.dsh.remote.ui.screens.chat.BotAvatarModule
import com.dsh.remote.ui.screens.chat.BotAvatarSizeState
import com.dsh.remote.ui.screens.chat.chatContentTopPadding
import com.dsh.remote.ui.screens.chat.ChatTopFadeHeightDp
import com.dsh.remote.ui.screens.chat.chatBottomContentPaddingPx
import com.dsh.remote.ui.screens.chat.activityText
import com.dsh.remote.ui.screens.chat.avatarSignals
import com.dsh.remote.ui.screens.chat.speakerBotOrNull
import com.dsh.remote.ui.screens.chat.speakerMember
import com.dsh.remote.ui.screens.chat.resolveGroupAvatars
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
// v11（2026-11-30）：draggable 换成 sidebarSwipeGesture，语义从 v10 的「过阈值立刻补齐位移」
// 改成「缓冲区不跟手 + 零补发」—— v10 会在页面本该静止的时候突然跳到手指位置，视觉上有顿挫；
// 现在按下后有一小段缓冲区（系统 touchSlop ≈ 8dp）页面零位移，过缓冲才从 0 平滑起步跟手，
// 缓冲区那段位移不补发。缓冲区内还会提前预挂载对应侧侧栏、冻结流式刷新、收起键盘，
// 把首次挂载整棵侧栏的开销落在页面静止的帧里（第一帧不再掉）；竖向滚动/子层已消费时自动放手；
// 抬手用 VelocityTracker 真实速度判定惯性。
// v12（2026-12-07）：侧栏展开层由「压暗由深到浅」改为「高斯模糊由糊到清晰 + 从屏幕内向外推出」，
// 去掉侧栏两层黑色遮罩与主页面 0.14 压暗，全程不叠灰色阴影；blur/缩放/位移仍在 graphicsLayer 绘制阶段算。
// v11（2026-11-30）：draggable 换成 sidebarSwipeGesture，语义从 v10 的「过阈值立刻补齐位移」
@Composable
fun ChatReplicaScreen(
    state: ChatReplicaUiState,
    actions: ChatReplicaActions,
    dataSource: ChatReplicaDataSource,
    /** 顶部悬浮形象档位状态（无/小/中/大）；由 GatewayApp 创建并共享。 */
    sizeState: BotAvatarSizeState? = null,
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
            // 顶部预留出 bot 形象卡的位置：BOT 模式多留一段形象高度，标准模式形象已移除只留顶栏
            modifier = Modifier
                .fillMaxSize()
                .padding(top = chatContentTopPadding(state.selectedMode == ChatMode.BOT))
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
    // 缓冲区预挂载方向：0 无 / 1 左栏（右拖）/ -1 右栏（左拖）。
    // 只用于提前把侧栏组合出来，不参与位移计算。
    var swipeArmedSide by remember { mutableIntStateOf(0) }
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
    // 「主输入卡片」自身高度（不含队列/待办 dock 与斜杠菜单）：底部实色遮罩的兜底定位口径。
    var composerHeightPx by remember { mutableIntStateOf(0) }
    // 主输入卡片上边缘的实测位置（窗口坐标）与遮罩画布的窗口原点：
    // 遮罩只在「实测到卡片上沿」时才按它画，避免用「底距 + 卡片高」推算时把边界算进卡片内部
    // （实机上那会表现为遮罩从输入框中间开始、字还露在卡片上沿）。
    var composerTopInRootPx by remember { mutableFloatStateOf(-1f) }
    var veilOriginInRootPx by remember { mutableFloatStateOf(0f) }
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
    // 卡片区改为固定高度后，padding 直接跟随即可——不再需要「快增慢减」延迟（那会让正文卡在半空）。
    LaunchedEffect(density, listState) {
        snapshotFlow {
            chatBottomContentPaddingPx(
                imeBottomPx = imeInsets.getBottom(density),
                navigationBottomPx = navInsets.getBottom(density),
                inputBarHeightPx = inputBarHeightPx,
                barPaddingPx = with(density) { 16.dp.roundToPx() },
                ignoreIme = sidebarActive,
            )
        }.collect { totalPx: Int ->
            bottomContentPaddingState.value = with(density) { totalPx.toDp() }
        }
    }
    // 手势 lambda 只在首次组合挂上去（pointerInput key 不含 state），
    // 而 state 每次重组都是新快照：用 rememberUpdatedState 兜住，松手判定永远读最新一份
    val latestState = rememberUpdatedState(state)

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
    // 侧栏滑动手势挂在根容器上（全屏任意位置都能左右滑），
    // 根容器的 modifier 在 BoxWithConstraints 内容跑起来之前就定下来了，
    // 等不到里面的 maxWidth，所以宽在这里先算好。
    // 右侧侧边栏和左侧一样宽：82%（90% 时主页面窄条比 48px 圆角还窄，圆角描边显不出来）
    val sidebarWidthPx = with(LocalDensity.current) {
        LocalConfiguration.current.screenWidthDp.dp.toPx() * 0.82f
    }
    val rightSidebarWidthPx = sidebarWidthPx

    // ---- 跟手拖拽：位移钳位（两次滑动规则）+ 展开阈值触感 ----
    // 从中间页出发可去任意一侧；从左栏/右栏出发，这一程只能回中间页
    // （总偏移钳在 [0, +82%] 或 [-82%, 0]），想去另一侧必须松手回到中间页后再滑一次。
    fun applySwipeDelta(deltaPx: Float) {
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
    }

    // ---- 松手落位：先按速度、再按距离判定开/合，落位动画统一走 animateOffsetTo ----
    fun finishSwipe(velocityPx: Float) {
        isDragging = false
        val startPx = dragStartOffsetPx
        val currentPx = offsetAnim.value + dragOffsetPx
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
                    if (latestState.value.accountPanelExpanded) actions.onAccountCollapse()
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
            // v11：不用 Modifier.draggable，自己接管（sidebarSwipeGesture）。
            // 按下后有一段缓冲区（系统 touchSlop ≈ 8dp）：这段距离页面一动不动、位移不补发，
            // 过缓冲才从当前位置平滑起步按 delta 1:1 跟手 —— 不会出现「先不动、然后突然
            // 跳到手指处」的顿挫。缓冲区里同时预挂载侧栏 / 解冻与收起键盘，开销压在静止帧。
            .sidebarSwipeGesture(
                // 屏幕宽/旋转变化时重启手势，避免闭包抓到旧宽度
                key = sidebarWidthPx,
                // 缓冲区第一段（方向已知、还没开始移动）：先把这一侧的侧栏挂上，
                // 并冻结流式刷新和键盘，全部开销落在页面静止的帧里
                onSwipeArmed = { dxTotal ->
                    // 页面停在中间页才需要预挂载；已经开着侧栏时就不再挂另一侧
                    if (offsetAnim.value == 0f) {
                        swipeArmedSide = if (dxTotal > 0f) 1 else -1
                    }
                    if (!isDragging) {
                        isDragging = true
                        // 键盘没开就别走一遍 IME 收起：收起键盘会触发窗口 resize + 列表重排
                        if (imeInsets.getBottom(density) > 0) {
                            focusManager.clearFocus(force = true)
                            keyboardController?.hide()
                        }
                    }
                },
                // 缓冲区走完、真正开始跟手：这一笔不再补发缓冲区那段位移（避免页面「突然跳过去」）
                onSwipeStarted = {
                    dragStartOffsetPx = offsetAnim.value
                    dragExpandHapticFired = false
                    // 落位动画中途再上手抓：取消它，直接跟手，不跟动画较劲
                    snapJob?.cancel()
                },
                onSwipeDelta = { deltaPx -> applySwipeDelta(deltaPx) },
                onSwipeFinished = { velocityPx, wasSwiping ->
                    if (wasSwiping) finishSwipe(velocityPx)
                    isDragging = false
                    swipeArmedSide = 0
                },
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
        // v11：缓冲区预挂载 —— 手指在缓冲区里（还没开始跟手）时就把对应侧侧栏组合好，
        // 让「首次挂载整棵侧栏」的开销落在页面静止的这几帧，而不是落在真正开始移动的那一帧。
        val showLeft by remember {
            derivedStateOf { showSidebar || swipeArmedSide > 0 || (offsetAnim.value + dragOffsetPx) > 0.5f }
        }
        LaunchedEffect(showLeft) {
            if (!showLeft && state.leftSidebarSettingsOpen) {
                actions.onCloseSettings()
            }
        }
        val showRight by remember {
            derivedStateOf { showRightSidebar || swipeArmedSide < 0 || (offsetAnim.value + dragOffsetPx) < -0.5f }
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
        // 侧栏「从屏幕内向外推出」的起始压深：展开初段先向屏幕内侧压 28dp，到位归 0
        val revealDepthShiftPx = with(density) { 28.dp.toPx() }
        // 侧栏「由模糊变清楚」的最大模糊半径：完全收起时最糊，随展开退到 0；不用灰色遮罩表达纵深
        val revealMaxBlurPx = with(density) { 18.dp.toPx() }

        // 侧栏展开进度：0 = 完全收起（整层被主页面盖住），1 = 完全展开。
        // 只在 graphicsLayer 的 lambda 里读：拖动中每帧只更新侧栏图层的模糊/缩放/位移，
        // 不触发任何内容重组（和主页面位移同一套口径）。
        fun sidebarRevealFraction(): Float =
            ((offsetAnim.value + dragOffsetPx).absoluteValue / sidebarWidthPx).coerceIn(0f, 1f)

        // ---- 左侧边栏（在主页面下层），只在左开或向右拖时渲染 ----
        if (showLeft) {
            ReplicaLeftSidebar(
                // 展开层：由深到浅 + 从屏幕内向外推出（缩放/位移/压暗全在绘制阶段算）
                modifier = Modifier
                    .statusBarsPadding()
                    .sidebarRevealLayer(
                        isRightSide = false,
                        reveal = { sidebarRevealFraction() },
                        depthShiftPx = revealDepthShiftPx,
                        maxBlurPx = revealMaxBlurPx,
                    ),
                selectedMode = state.selectedMode,
                onModeToggle = { actions.onModeToggle() },
                onSelectMode = { actions.onSelectMode(it) },
                sessionListLoading = state.sessionListLoading,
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
                onArchiveBotChat = { actions.onArchiveBotChat(it) },
                onDeleteBotChat = { actions.onDeleteBotChat(it) },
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
                accountAvatarUrl = state.accountAvatarUrl,
                accountDisplayName = state.accountDisplayName,
                accountSignedIn = state.accountSignedIn,
                onAccountSelect = { actions.onAccountSelect(it) },
                onAccountEdit = { actions.onAccountEdit(it) },
                onAccountShowQr = { actions.onAccountShowQr(it) },
                onAccountLogin = { actions.onAccountLogin() },
                onAccountSignOut = { actions.onAccountSignOut() },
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
                presetSyncing = state.agentPresetsSyncing,
                presetSyncedAtMillis = state.agentPresetsSyncedAt,
                presetSyncError = state.agentPresetsSyncError,
                presetSwitchingId = state.presetSwitchingId,
                onRefreshAgentPresets = { actions.onRefreshAgentPresets() },
                onNewSessionInWorkspace = { cwd, workspaceId ->
                    actions.onNewSessionInWorkspace(cwd, workspaceId)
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
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .statusBarsPadding()
                            .sidebarRevealLayer(
                                isRightSide = true,
                                reveal = { sidebarRevealFraction() },
                                depthShiftPx = revealDepthShiftPx,
                                maxBlurPx = revealMaxBlurPx,
                            )
                    ) {
                        rightSidebarContent()
                    }
                } else {
                    ReplicaRightSidebar(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .statusBarsPadding()
                            .sidebarRevealLayer(
                                isRightSide = true,
                                reveal = { sidebarRevealFraction() },
                                depthShiftPx = revealDepthShiftPx,
                                maxBlurPx = revealMaxBlurPx,
                            ),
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
                    val total = offsetAnim.value + dragOffsetPx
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
                        // 不再给主页面压灰色遮罩，侧栏展开只靠圆角描边与位移表达层次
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
            // 雾化带高度 = ChatTopFadeHeightDp（原 156dp 的一半），渐隐过渡更快收干净。
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(ChatTopFadeHeightDp)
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

            // 背板遮罩（纯实色，无渐隐）：底部只做「盖住」，不做「雾化」。
            //   · 上边界抬到收起态输入卡片的上边缘：卡片两侧 16dp 留白、卡片下方 16dp+导航栏
            //     那一整片都是实色页面底，任何会话内容都不透出；
            //   · 卡片上边缘以上不再留 44dp 渐隐带 —— 浅色主题下那层带子表现为输入栏上方
            //     一层白雾（状态行、气泡末行发灰），已按要求去掉；渐隐只保留在顶栏那一处。
            // 全部在绘制阶段算（键盘/导航栏 inset、实测卡片高度）：键盘动画期间只重绘、不重组整屏。
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .onGloballyPositioned { veilOriginInRootPx = it.positionInRoot().y }
                    .drawBehind {
                        val imePx = if (sidebarActive) 0 else imeInsets.getBottom(this)
                        val bottomPx = maxOf(imePx, navInsets.getBottom(this))
                        // 首选实测：主输入卡片上边缘（换算到这张画布的坐标）就是遮罩上边界，
                        // 遮罩严格从输入框上沿拉起，不进入卡片内部。
                        val measuredTop = composerTopInRootPx - veilOriginInRootPx
                        // 兜底（卡片还没上屏的头几帧）：底距 16dp + 卡片高度推出来的卡片上边缘。
                        val fallbackTop = size.height - bottomPx - 16.dp.toPx() - composerHeightPx
                        val veilTop = (if (measuredTop >= 0f) measuredTop else fallbackTop).coerceAtLeast(0f)
                        if (veilTop < size.height) {
                            drawRect(
                                color = BgBlack,
                                topLeft = Offset(0f, veilTop),
                                size = Size(size.width, size.height - veilTop),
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
                onSendFork = { text -> actions.onSendFork(text) },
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
                mentionCandidates = state.mentionCandidates,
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
                onOpenAttachmentExternal = { actions.onOpenAttachmentExternal(it) },
                onExecuteSlashCommand = { actions.onExecuteSlashCommand(it) },
                onOpenFeedback = { actions.onOpenFeedback() },
                todos = state.todos,
                runningCommands = state.runningCommands,
                onInterruptCommand = { actions.onInterruptCommand(it) },
                ignoreIme = sidebarActive,
                onCardHeightChanged = { inputBarHeightPx = it },
                onComposerHeightChanged = { composerHeightPx = it },
                onComposerTopChanged = { composerTopInRootPx = it },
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

            // 展开时点主页面任意处收起侧边栏（左或右），透明点击拦截层（不再压暗，侧栏靠模糊+位移表达）
            if (overlayVisible) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(maxCornerShape)
                        .clickable { closeSidebars() }
                )
            }
        }

        // 标准模式（HARNESS）不再显示顶部 bot 形象模块；BOT 模式保持原样。
        val isBotMode = state.selectedMode == ChatMode.BOT

        // 悬浮顶栏：独立覆盖层，头像/胶囊的点击是 tap，不会被根容器的横向拖动手势吞掉；
        // statusBarsPadding 给系统状态栏留出空间（MainActivity 是 edge-to-edge）
        // 标准模式连接状态胶囊收进顶栏中间（正在连接 / 成功 / 异常可点重连）：
        // 形象模块移除后，连接/重试通知仍要可见可点；BOT 模式继续由形象下方气泡承载，顶栏保持空。
        ReplicaTopBar(
            isBotMode = isBotMode,
            connectionBannerText = if (!isBotMode) state.connectionBannerText else null,
            connectionBannerBusy = !isBotMode && state.connectionBannerBusy,
            connectionBannerSuccess = !isBotMode && state.connectionBannerSuccess,
            connectionBannerError = !isBotMode && state.connectionBannerError,
            onBannerClick = { actions.onBannerClick() },
            modifier = Modifier
                .graphicsLayer {
                    val total = offsetAnim.value + dragOffsetPx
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

        // 顶部居中的 bot 形象模块：只在 BOT 模式渲染（2026-12-02 按需求移除标准模式显示）：
        // - 标准模式（HARNESS）：形象与其下方气泡一律不渲染，连接状态改由顶栏中间胶囊承载
        // - BOT 模式：每个 BOT 独立显示自己的形象（含单聊与群聊当前发言 BOT），与标准模式完全隔离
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
        val roomSpeakerMember = activeRemoteRoom?.speakerMember()
        val roomSpeakerBot = activeRemoteRoom?.speakerBotOrNull(allKnownBots)
        val activeRoomAvatars = remember(activeRemoteRoom, allKnownBots) {
            activeRemoteRoom?.resolveGroupAvatars(allKnownBots, prioritizeSpeaker = true).orEmpty()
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
        // 「XXbot 正在干嘛」统一收进顶部形象下方的气泡：
        // - 群聊：当前发言 BOT 的名字 + 讨论状态（发言中 / 等你确认 / 已暂停）
        // - 单聊：BOT 自己在跑或排队时补一条带名字的状态（本地 DSH 轨迹更细时优先用它）
        val roomActivityText = activeRemoteRoom?.activityText(
            roomSpeakerMember?.name?.takeIf { it.isNotBlank() } ?: roomSpeakerBot?.name,
        )
        val botActivityText = if (isBotMode && activeRemoteRoom == null && !state.botAvatarSignals.running) {
            activeRemoteBot?.activityText()
        } else {
            null
        }
        // 群聊的「正在干嘛」不来自本地 DSH 轨迹，而是房间自己跑起来的状态
        val roomSignals = activeRemoteRoom?.avatarSignals()
        if (isBotMode) {
            BotAvatarModule(
                signals = roomSignals ?: state.botAvatarSignals,
                activityText = roomActivityText ?: botActivityText,
                prefsState = botAvatarPrefs,
                sizeState = sizeState,
                isBotMode = isBotMode,
                connectionText = state.connectionBannerText,
                connectionBusy = state.connectionBannerBusy,
                connectionError = state.connectionBannerError,
                onRetry = { actions.onBannerClick() },
                overridePrefs = remoteOverridePrefs,
                remoteBotId = topTargetBotId,
                remoteBotName = topTargetBotName,
                roomId = activeRemoteRoom?.id,
                groupAvatars = activeRoomAvatars,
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
                        val total = offsetAnim.value + dragOffsetPx
                        translationX = total
                    }
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 8.dp),
            )
        }

        // 全局非阻塞操作加载胶囊（点击无法纯本地预判的按钮或正在同步远端时立刻反馈「正在 xxx…」）
        val actionLoadingLabel = state.pendingActionLabel
        if (!actionLoadingLabel.isNullOrBlank()) {
            androidx.compose.material3.Surface(
                shape = RoundedCornerShape(20.dp),
                color = com.dsh.remote.ui.screens.chat.SurfaceWhite.copy(alpha = 0.96f),
                border = androidx.compose.foundation.BorderStroke(
                    1.dp,
                    com.dsh.remote.ui.screens.chat.LinkBlue.copy(alpha = 0.35f),
                ),
                shadowElevation = 4.dp,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = if (isBotMode) 64.dp else 56.dp),
            ) {
                androidx.compose.foundation.layout.Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                ) {
                    androidx.compose.material3.CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = com.dsh.remote.ui.screens.chat.LinkBlue,
                    )
                    androidx.compose.foundation.layout.Spacer(Modifier.width(8.dp))
                    Text(
                        text = actionLoadingLabel,
                        fontSize = 12.5.sp,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
                        color = TextWhite,
                        maxLines = 1,
                    )
                }
            }
        }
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
    ChatReplicaScreen(state, actions, dataSource, onMenuClick = onMenuClick, onInviteClick = onInviteClick)
}

// 独立运行的内存数据源：send 只追加用户消息，没有后端，不编造 AI 回复。
// 接 remote 时换成 GatewayChatReplicaDataSource（见 INTERFACE.md 第 5 节）。
internal val LocalSidebarMoving = androidx.compose.runtime.compositionLocalOf { false }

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

// ─────────────────────────────────────────────────────────────────────────────
// 侧边栏跟手拖拽 + 展开层（v10）
// ─────────────────────────────────────────────────────────────────────────────

/**
 * 缓冲区里的「方向已定」阈值：横向位移过这么一点就认定是横滑，
 * 用来在真正开始跟手之前把对应侧侧栏预挂载（视频见 sidebarSwipeGesture 第 3 步）。
 */
private val SidebarSwipeArmSlop = 2.5.dp

/**
 * 侧边栏跟手拖拽手势（v11：缓冲区不跟手 + 零补发，目标是抹掉视觉顿挫）。
 *
 * v10 的做法是「过阈值立刻把按下至今的位移一次补齐」—— 手指走了一小段，页面在本该静止的
 * 时候突然跳过去，视觉上就是一次顿挫。v11 换成「缓冲区」语义：
 *
 *  1. 按下即取样（VelocityTracker + 记录累计位移），但**页面一动不动**；
 *  2. 横向位移过 [SidebarSwipeArmSlop] 且横向占优 → onSwipeArmed：
 *     提前挂载对应侧侧栏、冻结流式刷新、收起键盘 —— 这些开销全部落在页面静止的帧里；
 *  3. 横向位移过缓冲区（系统 touchSlop，约 8dp）且横向占优 → onSwipeStarted：
 *     从这一笔开始按 delta 1:1 跟手。**缓冲区那段位移不补发**，页面从 0 平滑起步，
 *     不会出现「突然跳到手指位置」的顿挫；缓冲区就是缓冲区，之后每帧只跟新的位移；
 *  4. 竖向先过缓冲区且明显竖向 → 判定列表滚动，直接放手、不消费；
 *  5. 没开始跟手就被子层消费（列表滚动 / 文本框选字）→ 同样放手；
 *  6. 抬手（含未进入跟手就结束）一律回调 onSwipeFinished：进入过的走速度落位，
 *     没进入的只做收尾（解冻 + 撤销预挂载），页面不动。
 */
private fun Modifier.sidebarSwipeGesture(
    key: Any?,
    onSwipeArmed: (Float) -> Unit,
    onSwipeStarted: () -> Unit,
    onSwipeDelta: (Float) -> Unit,
    onSwipeFinished: (velocityPx: Float, wasSwiping: Boolean) -> Unit,
): Modifier = this.pointerInput(key) {
    // 缓冲区宽度：系统 touchSlop（约 8dp）。这段距离内页面零位移，过了才开始跟手。
    // 想更「跟手」就乘 0.8，想更「稳」就乘 1.2 —— 调这一个数即可。
    val bufferPx = viewConfiguration.touchSlop
    val armPx = SidebarSwipeArmSlop.toPx()
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val tracker = VelocityTracker()
        tracker.addPointerInputChange(down)
        var dxTotal = 0f
        var dyTotal = 0f
        var armed = false
        var swiping = false
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Main)
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            if (change.changedToUpIgnoreConsumed()) break
            // 还没开始跟手就被子层接管：这一下属于列表滚动 / 文本框选字，不属于侧边栏
            if (!swiping && change.isConsumed) break
            val delta = if (swiping) change.positionChangeIgnoreConsumed() else change.positionChange()
            tracker.addPointerInputChange(change)
            if (swiping) {
                if (delta.x != 0f) {
                    onSwipeDelta(delta.x)
                    change.consume()
                }
            } else {
                dxTotal += delta.x
                dyTotal += delta.y
                val adx = dxTotal.absoluteValue
                val ady = dyTotal.absoluteValue
                // 竖向优先：上下滑列表，放手
                if (ady > bufferPx && ady >= adx) break
                // 缓冲区第一段：方向已定，先把侧栏挂上（页面仍然不动）。
                // 1.5 倍横向占优才认，避免竖向滑动开头的一点横向抖动也去挂侧栏
                if (!armed && adx >= armPx && adx > ady * 1.5f) {
                    armed = true
                    onSwipeArmed(dxTotal)
                }
                // 缓冲区走完：从下一笔位移开始跟手，缓冲区那段位移不补发
                if (adx >= bufferPx && adx > ady) {
                    swiping = true
                    dxTotal = 0f
                    dyTotal = 0f
                    onSwipeStarted()
                    change.consume()
                }
            }
        }
        onSwipeFinished(if (swiping) tracker.calculateVelocity().x else 0f, swiping)
    }
}

/**
 * 侧边栏展开层：「由模糊变清晰 + 从屏幕内向外推出」。
 *
 * 全部读写都在绘制阶段（graphicsLayer / drawWithContent 之外无重组）完成：拖动中每帧只更新这一层的
 * 渲染参数，不触发任何内容重组 —— 和主页面位移同一套口径，保证 60/120fps 满帧跟手。
 *   · scale：0.90 → 1.00，锚点固定在屏幕外缘，像被从屏幕深处推到台前；
 *   · translateX：展开前向屏幕内侧压 [depthShiftPx]，到位归 0（「推出来」的那口气）；
 *   · blur：展开初段整层高斯模糊，radius 由 [maxBlurPx] 递减到 0，到位彻底清晰（由模糊变清楚）。
 * 不再叠加任何黑色遮罩/灰色阴影：侧栏自始至终保持自身配色，只靠模糊与位移表达纵深。
 *
 * @param isRightSide 右侧栏锚点在屏幕右缘，缩放/位移方向与左侧栏镜像。
 * @param reveal 展开进度 0..1（在绘制阶段调用，读的是拖动/落位的位移状态）。
 * @param depthShiftPx 展开初段向屏幕内侧的压深（px）。
 * @param maxBlurPx 完全收起时的最大模糊半径（px），随展开线性退到 0。
 */
private fun Modifier.sidebarRevealLayer(
    isRightSide: Boolean,
    reveal: () -> Float,
    depthShiftPx: Float,
    maxBlurPx: Float,
): Modifier = this
    .graphicsLayer {
        val f = reveal().coerceIn(0f, 1f)
        val dir = if (isRightSide) 1f else -1f
        transformOrigin = TransformOrigin(if (isRightSide) 1f else 0f, 0.5f)
        scaleX = 0.90f + 0.10f * f
        scaleY = 0.94f + 0.06f * f
        translationX = dir * depthShiftPx * (1f - f)
        // 由模糊变清晰：radius 随展开进度线性退到 0；到位后移除 effect，避免无谓的离屏缓冲。
        // 底层 RenderEffect 需要 Android 12（API 31），低版本退回无模糊（仅保留缩放位移的推出效果）。
        val blurRadius = maxBlurPx * (1f - f)
        renderEffect = if (
            blurRadius > 0.5f &&
            android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S
        ) {
            android.graphics.RenderEffect.createBlurEffect(
                blurRadius, blurRadius, android.graphics.Shader.TileMode.CLAMP,
            ).asComposeRenderEffect()
        } else {
            null
        }
    }
