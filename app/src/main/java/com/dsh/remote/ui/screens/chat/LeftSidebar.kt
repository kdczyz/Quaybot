package com.dsh.remote.ui.screens.chat

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

internal data class LiquidCapsuleMetrics(
    val pillLeft: Float,
    val pillRight: Float,
    val pillTop: Float,
    val pillBottom: Float,
    val pillCorner: Float,
    val leftCircleX: Float,
    val rightCircleX: Float,
    val circleCenterY: Float,
    val circleRadius: Float,
    val bridgeStrength: Float,
    val sideIconAlpha: Float,
    val sideIconScale: Float,
    val panelContentAlpha: Float,
    val borderAlpha: Float,
)

private fun lerpF(a: Float, b: Float, t: Float): Float = a + (b - a) * t

private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
    if (edge1 <= edge0) return if (x >= edge1) 1f else 0f
    val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/**
 * 计算锚定底部、向上及向两侧水滴融合展开/收起时的几何参数（纯函数，便于单元测试）。
 * - 水平方向在 [0.00, 0.66] 内将中间胶囊向左右扩展并融合两侧圆形按钮
 * - 垂直方向在 [0.08, 1.00] 内紧贴底边向上伸展至目标高度
 */
internal fun computeLiquidCapsuleMetrics(
    width: Float,
    baseHeight: Float,
    expandedHeight: Float,
    gap: Float,
    cornerExpanded: Float,
    progress: Float,
): LiquidCapsuleMetrics {
    val p = progress.coerceIn(0f, 1f)
    val safeW = max(width, baseHeight * 2.2f)
    val r = baseHeight * 0.5f
    val restLeft = (2f * r + gap).coerceAtMost(safeW * 0.42f)
    val restRight = (safeW - restLeft).coerceAtLeast(restLeft + 8f)

    val wProg = smoothstep(0.0f, 0.66f, p)
    val hProg = smoothstep(0.08f, 1.0f, p)

    val pillLeft = lerpF(restLeft, 0f, wProg)
    val pillRight = lerpF(restRight, safeW, wProg)
    val currentH = lerpF(baseHeight, max(baseHeight, expandedHeight), hProg)
    // 融合完成前保持与圆形同半径，完全合并后平滑收紧为卡片圆角 22dp，避免底角外凸
    val pillCorner = lerpF(r, cornerExpanded, smoothstep(0.58f, 1.0f, p))

    val pullT = (wProg / 0.85f).coerceIn(0f, 1f)
    val pullIn = sin(PI * pullT).toFloat() * (gap * 0.45f)
    val leftCircleX = r + pullIn
    val rightCircleX = safeW - leftCircleX
    val circleCenterY = currentH - r

    val bridgeActive = wProg > 0.015f && pillLeft > leftCircleX - r * 0.35f
    val bridgeStrength = if (!bridgeActive) 0f else {
        val bt = ((wProg - 0.015f) / 0.52f).coerceIn(0f, 1f)
        1f - (1f - bt) * (1f - bt)
    }

    val iconFade = smoothstep(0.0f, 0.32f, p)
    val panelAlpha = smoothstep(0.26f, 0.88f, p)
    val borderAlpha = smoothstep(0.42f, 0.95f, p) * 0.85f

    return LiquidCapsuleMetrics(
        pillLeft = pillLeft,
        pillRight = pillRight,
        pillTop = 0f,
        pillBottom = currentH,
        pillCorner = pillCorner,
        leftCircleX = leftCircleX,
        rightCircleX = rightCircleX,
        circleCenterY = circleCenterY,
        circleRadius = r,
        bridgeStrength = bridgeStrength,
        sideIconAlpha = 1f - iconFade,
        sideIconScale = lerpF(1f, 0.45f, iconFade),
        panelContentAlpha = panelAlpha,
        borderAlpha = borderAlpha,
    )
}

/** 构造包含中间胶囊、两侧圆形按钮以及水滴融合凹腰桥接的单一闭合矢量轮廓。 */
private fun buildLiquidDockPath(m: LiquidCapsuleMetrics, width: Float): Path {
    val result = Path()
    val r = m.circleRadius
    val capsulePath = Path().apply {
        addRoundRect(
            RoundRect(
                left = m.pillLeft,
                top = m.pillTop,
                right = m.pillRight,
                bottom = m.pillBottom,
                cornerRadius = CornerRadius(m.pillCorner, m.pillCorner),
            )
        )
    }
    result.op(result, capsulePath, PathOperation.Union)

    // 左侧与右侧圆形按钮（尚未完全被吞并前加入并集）
    if (m.pillLeft > 1.5f || m.pillCorner > r) {
        val leftCircle = Path().apply {
            addOval(Rect(Offset(m.leftCircleX - r, m.circleCenterY - r), Size(2f * r, 2f * r)))
        }
        val rightCircle = Path().apply {
            addOval(Rect(Offset(m.rightCircleX - r, m.circleCenterY - r), Size(2f * r, 2f * r)))
        }
        result.op(result, leftCircle, PathOperation.Union)
        result.op(result, rightCircle, PathOperation.Union)
    }

    // 两侧水滴融合凹腰桥接（Metaball concave meniscus）
    if (m.bridgeStrength > 0.005f) {
        val leftBridge = buildSideBridgePath(
            isLeft = true,
            circleX = m.leftCircleX,
            circleY = m.circleCenterY,
            r = r,
            pillLeft = m.pillLeft,
            pillRight = m.pillRight,
            pillTop = m.pillTop,
            pillBottom = m.pillBottom,
            pillCorner = m.pillCorner,
            strength = m.bridgeStrength,
            totalWidth = width,
        )
        val rightBridge = buildSideBridgePath(
            isLeft = false,
            circleX = m.rightCircleX,
            circleY = m.circleCenterY,
            r = r,
            pillLeft = m.pillLeft,
            pillRight = m.pillRight,
            pillTop = m.pillTop,
            pillBottom = m.pillBottom,
            pillCorner = m.pillCorner,
            strength = m.bridgeStrength,
            totalWidth = width,
        )
        result.op(result, leftBridge, PathOperation.Union)
        result.op(result, rightBridge, PathOperation.Union)
    }
    return result
}

private fun buildSideBridgePath(
    isLeft: Boolean,
    circleX: Float,
    circleY: Float,
    r: Float,
    pillLeft: Float,
    pillRight: Float,
    pillTop: Float,
    pillBottom: Float,
    pillCorner: Float,
    strength: Float,
    totalWidth: Float,
): Path {
    val cy = circleY
    val theta = lerpF(0.32f, 1.30f, smoothstep(0.0f, 0.35f, strength))
    val dxCircle = r * cos(theta)
    val dyCircle = r * sin(theta)

    // 先按左侧坐标计算，再镜像到右侧，确保绝对对称
    val cX = if (isLeft) circleX else totalWidth - circleX
    val pEdge = if (isLeft) pillLeft else totalWidth - pillRight
    val pFar = if (isLeft) pillRight else totalWidth - pillLeft

    val aX = cX + dxCircle
    val aTopY = cy - dyCircle
    val aBotY = cy + dyCircle

    val bX = max(aX + 2f, min(pEdge + min(pillCorner * 0.72f, (pFar - pEdge) * 0.25f), pFar - 2f))
    val bTopTarget = max(pillTop + pillCorner * 0.45f, cy - r * 1.25f)
    val bTopY = lerpF(cy - dyCircle, min(cy - r * 0.96f, bTopTarget), strength)
    val bBotY = pillBottom - min(r * 0.04f, (pillBottom - pillTop) * 0.025f)

    val midX = (aX + bX) * 0.5f
    val waistHalf = r * lerpF(0.14f, 0.98f, strength)
    val waistTopY = cy - waistHalf
    val waistBotY = cy + waistHalf

    fun mx(x: Float) = if (isLeft) x else totalWidth - x

    return Path().apply {
        moveTo(mx(aX), aTopY)
        cubicTo(
            mx(lerpF(aX, midX, 0.55f)), lerpF(aTopY, waistTopY, 0.85f),
            mx(lerpF(midX, bX, 0.45f)), lerpF(waistTopY, bTopY, 0.35f),
            mx(bX), bTopY,
        )
        lineTo(mx(bX), bBotY)
        cubicTo(
            mx(lerpF(midX, bX, 0.45f)), lerpF(waistBotY, bBotY, 0.35f),
            mx(lerpF(aX, midX, 0.55f)), lerpF(aBotY, waistBotY, 0.85f),
            mx(aX), aBotY,
        )
        close()
    }
}

/** 过滤侧边栏可见文件夹下的匹配会话（按标题或工作目录模糊匹配）。 */
internal fun filterSidebarFolders(
    folders: List<ReplicaFolder>,
    rawQuery: String,
): List<ReplicaFolder> {
    val q = rawQuery.trim().lowercase()
    if (q.isEmpty()) return folders
    return folders.mapNotNull { folder ->
        val pool = if (folder.id == "archived") folder.sessions
        else folder.sessions.filter { !it.archived }
        val matched = pool.filter { s ->
            s.title.lowercase().contains(q) || s.cwd.lowercase().contains(q)
        }
        if (matched.isEmpty()) null else folder.copy(sessions = matched, expanded = true)
    }
}

/**
 * 左侧边栏：
 * - 顶部：模式切换 + 新建会话
 * - 中部：会话分组列表（支持底部搜索按钮展开实时搜索过滤）
 * - 底部：`[ 🔍 搜索会话 ]  [ 锚定底部、水滴融合向上及两侧展开的主机胶囊 ]  [ ⚙ 设置 ]`
 */
@Composable
internal fun ReplicaLeftSidebar(
    modifier: Modifier = Modifier,
    selectedMode: ChatMode,
    onModeToggle: () -> Unit,
    onNewSession: () -> Unit,
    onCloseSidebar: () -> Unit,
    folders: List<ReplicaFolder>,
    currentSessionId: String,
    switchingSessionId: String? = null,
    onFolderToggle: (String) -> Unit,
    accountPanelExpanded: Boolean,
    onAccountToggle: () -> Unit,
    onAccountCollapse: () -> Unit = { if (accountPanelExpanded) onAccountToggle() },
    accounts: List<ReplicaAccount>,
    selectedAccount: Int,
    onAccountSelect: (Int) -> Unit,
    onAccountEdit: (Int) -> Unit = {},
    onAddConnection: () -> Unit,
    onSettingsClick: () -> Unit,
    settingsOpen: Boolean = false,
    onCloseSettings: () -> Unit = {},
    settingsContent: (@Composable (onClose: () -> Unit) -> Unit)? = null,
    onSessionClick: (String) -> Unit,
    onSessionPinToggle: (String) -> Unit,
    onSessionRename: (String, String) -> Unit,
    onSessionFork: (String) -> Unit,
    onSessionArchive: (String) -> Unit,
) {
    var searchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    val searchFocusRequester = remember { FocusRequester() }
    LaunchedEffect(searchOpen) {
        if (searchOpen) runCatching { searchFocusRequester.requestFocus() }
        else searchQuery = ""
    }

    var menuSessionId by remember { mutableStateOf<String?>(null) }
    var renameSession by remember { mutableStateOf<ReplicaSession?>(null) }
    var renameText by remember { mutableStateOf("") }
    val clipboard = LocalClipboardManager.current

    val displayedFolders = remember(folders, searchOpen, searchQuery) {
        if (searchOpen && searchQuery.isNotBlank()) filterSidebarFolders(folders, searchQuery)
        else folders
    }

    val chevronRotation by animateFloatAsState(
        targetValue = if (accountPanelExpanded) 180f else 0f,
        animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
        label = "capsuleChevron",
    )
    val expandProgress by animateFloatAsState(
        targetValue = if (accountPanelExpanded) 1f else 0f,
        animationSpec = tween(durationMillis = 360, easing = CubicBezierEasing(0.28f, 0.0f, 0.16f, 1.0f)),
        label = "liquidCapsuleProgress",
    )

    val showingSettings = settingsOpen && settingsContent != null
    if (showingSettings && !accountPanelExpanded && LocalOnBackPressedDispatcherOwner.current != null) {
        BackHandler { onCloseSettings() }
    }

    Box(
        modifier = modifier
            .fillMaxWidth(0.82f)
            .fillMaxHeight(),
    ) {
        // 主内容区：在“会话选择列表”与“内嵌设置界面”之间做平滑滑动+淡入淡出过渡动画
        AnimatedContent(
            targetState = showingSettings,
            modifier = Modifier.fillMaxSize(),
            transitionSpec = {
                if (targetState) {
                    (slideInHorizontally(
                        animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing),
                    ) { fullWidth -> (fullWidth * 0.24f).toInt() } +
                        fadeIn(tween(durationMillis = 220, easing = FastOutSlowInEasing)))
                        .togetherWith(
                            slideOutHorizontally(
                                animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                            ) { fullWidth -> -(fullWidth * 0.16f).toInt() } +
                                fadeOut(tween(durationMillis = 180)),
                        )
                } else {
                    (slideInHorizontally(
                        animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing),
                    ) { fullWidth -> -(fullWidth * 0.24f).toInt() } +
                        fadeIn(tween(durationMillis = 220, easing = FastOutSlowInEasing)))
                        .togetherWith(
                            slideOutHorizontally(
                                animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                            ) { fullWidth -> (fullWidth * 0.16f).toInt() } +
                                fadeOut(tween(durationMillis = 180)),
                        )
                }.using(SizeTransform(clip = true))
            },
            label = "leftSidebarSettingsSwitch",
        ) { inSettings ->
            if (inSettings && settingsContent != null) {
                Box(modifier = Modifier.fillMaxSize()) {
                    settingsContent(onCloseSettings)
                }
            } else {
                // 会话列表区（底部预留 62dp 给底部悬浮胶囊行，展开时面板自底部向上悬浮覆盖，列表不抖动）
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = 24.dp, end = 16.dp, top = 16.dp, bottom = 24.dp),
                ) {
            // 顶部一行：模式切换胶囊 + 新建会话按钮
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(BubbleGray)
                        .clickable { onModeToggle() },
                ) {
                    AnimatedContent(
                        targetState = selectedMode.label,
                        transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(150)) },
                        label = "modeText",
                    ) { mode ->
                        Text(mode, color = TextWhite, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(BubbleGray)
                        .clickable { onNewSession() },
                ) {
                    Icon(Icons.Filled.Add, contentDescription = "新建会话", tint = TextWhite, modifier = Modifier.size(24.dp))
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // 可平滑展开收起的会话搜索框
            AnimatedVisibility(
                visible = searchOpen,
                enter = expandVertically(tween(200, easing = FastOutSlowInEasing)) + fadeIn(tween(180)),
                exit = shrinkVertically(tween(180, easing = FastOutSlowInEasing)) + fadeOut(tween(140)),
            ) {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = SurfaceWhite,
                    border = BorderStroke(1.dp, BorderLight),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    ) {
                        Icon(Icons.Filled.Search, contentDescription = null, tint = LinkBlue, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            singleLine = true,
                            cursorBrush = SolidColor(LinkBlue),
                            textStyle = TextStyle(color = TextWhite, fontSize = 14.sp),
                            decorationBox = { inner ->
                                if (searchQuery.isEmpty()) {
                                    Text("搜索会话标题或工作目录…", color = TextGray, fontSize = 13.5.sp, maxLines = 1)
                                }
                                inner()
                            },
                            modifier = Modifier
                                .weight(1f)
                                .focusRequester(searchFocusRequester),
                        )
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "关闭搜索",
                            tint = TextGray,
                            modifier = Modifier
                                .size(18.dp)
                                .clip(CircleShape)
                                .clickable {
                                    if (searchQuery.isNotEmpty()) searchQuery = ""
                                    else searchOpen = false
                                },
                        )
                    }
                }
            }

            Text(
                text = if (searchOpen && searchQuery.isNotBlank()) "搜索结果" else "旁聊",
                color = TextGray,
                fontSize = 14.sp,
            )
            Spacer(modifier = Modifier.height(10.dp))

            // 会话分组列表
            LazyColumn(modifier = Modifier.weight(1f)) {
                if (displayedFolders.isEmpty() && searchOpen && searchQuery.isNotBlank()) {
                    item(key = "search-empty") {
                        Text(
                            text = "未找到包含“${searchQuery.trim()}”的会话",
                            color = TextGray,
                            fontSize = 13.5.sp,
                            modifier = Modifier.padding(vertical = 18.dp, horizontal = 4.dp),
                        )
                    }
                }
                displayedFolders.forEachIndexed { folderIndex, folder ->
                    val visibleSessions = if (folder.id == "archived") folder.sessions
                    else folder.sessions.filter { !it.archived }
                    val orderedSessions = visibleSessions.sortedByDescending { it.pinned }
                    item(key = "header-${folder.id}") {
                        FolderHeader(folder.id, folder.name, orderedSessions.size, folder.expanded) {
                            onFolderToggle(folder.id)
                        }
                    }
                    if (folder.expanded) {
                        items(orderedSessions, key = { it.id }) { item ->
                            Box(modifier = Modifier.padding(start = 16.dp)) {
                                SessionRow(
                                    item = item,
                                    isActive = item.id == currentSessionId,
                                    isSwitching = item.id == switchingSessionId,
                                    menuOpen = menuSessionId == item.id,
                                    onClick = {
                                        searchOpen = false
                                        onSessionClick(item.id)
                                    },
                                    onLongClick = { menuSessionId = item.id },
                                    onDismissMenu = { menuSessionId = null },
                                    onTogglePin = { onSessionPinToggle(item.id); menuSessionId = null },
                                    onRename = { renameSession = item; renameText = item.title; menuSessionId = null },
                                    onFork = { onSessionFork(item.id); menuSessionId = null },
                                    onCopyId = { clipboard.setText(AnnotatedString(item.id)); menuSessionId = null },
                                    onArchive = { onSessionArchive(item.id); menuSessionId = null },
                                )
                            }
                        }
                    }
                    if (folderIndex < displayedFolders.size - 1) {
                        item(key = "gap-$folderIndex") {
                            Spacer(modifier = Modifier.height(8.dp))
                        }
                    }
                }
            }

            // 预留给底部 Dock 的安全空间（10dp 间距 + 52dp 默认胶囊高度）
            Spacer(modifier = Modifier.height(62.dp))
                }
            }
        }

        if (accountPanelExpanded && LocalOnBackPressedDispatcherOwner.current != null) {
            BackHandler { onAccountCollapse() }
        }

        // 展开时点侧边栏任意空白/列表区域立即收起主机胶囊（点主页面右侧遮罩与滑动收起由 ChatReplicaScreen 联动收起）
        if (accountPanelExpanded) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { onAccountCollapse() },
            )
        }

        // 锚定底部的液态水滴融合 Dock（居中胶囊向两侧融合搜索/设置圆钮并向上平滑伸展）
        LiquidAccountDock(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(start = 24.dp, end = 16.dp, bottom = 24.dp),
            progressProvider = { expandProgress },
            accountPanelExpanded = accountPanelExpanded,
            searchOpen = searchOpen && !showingSettings,
            settingsOpen = showingSettings,
            chevronRotationProvider = { chevronRotation },
            accounts = accounts,
            selectedAccount = selectedAccount,
            onSearchClick = {
                if (!accountPanelExpanded && expandProgress < 0.2f) {
                    if (showingSettings) {
                        onCloseSettings()
                        searchOpen = true
                    } else {
                        searchOpen = !searchOpen
                    }
                }
            },
            onAccountToggle = onAccountToggle,
            onSettingsClick = {
                if (!accountPanelExpanded && expandProgress < 0.2f) {
                    onSettingsClick()
                }
            },
            onAccountSelect = onAccountSelect,
            onAccountEdit = onAccountEdit,
            onAddConnection = onAddConnection,
        )
    }

    renameSession?.let { target ->
        AlertDialog(
            onDismissRequest = { renameSession = null },
            containerColor = SurfaceWhite,
            titleContentColor = TextWhite,
            textContentColor = TextWhite,
            confirmButton = {
                TextButton(onClick = {
                    if (renameText.isNotBlank()) onSessionRename(target.id, renameText.trim())
                    renameSession = null
                }) { Text("保存", color = LinkBlue) }
            },
            dismissButton = {
                TextButton(onClick = { renameSession = null }) { Text("取消", color = TextGray) }
            },
            text = {
                TextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    label = { Text("会话名称") },
                )
            },
        )
    }
}

private class LiquidDockStateHolder {
    var expandedH: Float = 0f
}

@Composable
private fun LiquidAccountDock(
    modifier: Modifier = Modifier,
    progressProvider: () -> Float,
    accountPanelExpanded: Boolean,
    searchOpen: Boolean,
    settingsOpen: Boolean = false,
    chevronRotationProvider: () -> Float,
    accounts: List<ReplicaAccount>,
    selectedAccount: Int,
    onSearchClick: () -> Unit,
    onAccountToggle: () -> Unit,
    onSettingsClick: () -> Unit,
    onAccountSelect: (Int) -> Unit,
    onAccountEdit: (Int) -> Unit,
    onAddConnection: () -> Unit,
) {
    val density = LocalDensity.current
    val baseHPx = with(density) { 52.dp.toPx() }
    val gapPx = with(density) { 10.dp.toPx() }
    val corner22Px = with(density) { 22.dp.toPx() }
    val strokePx = with(density) { 1.dp.toPx() }
    val holder = remember { LiquidDockStateHolder() }

    val bgColor = BubbleGray
    val borderColor = BorderLight

    val selected = accounts.getOrNull(selectedAccount)
    val selectedOnline = (selected?.status ?: "").contains("已连接")
    val selectedConnecting = (selected?.status ?: "").contains("连接中")

    Layout(
        modifier = modifier.drawWithContent {
            val targetH = holder.expandedH.coerceAtLeast(baseHPx)
            val m = computeLiquidCapsuleMetrics(
                width = size.width,
                baseHeight = baseHPx,
                expandedHeight = targetH,
                gap = gapPx,
                cornerExpanded = corner22Px,
                progress = progressProvider(),
            )
            clipPath(buildLiquidDockPath(m, size.width)) {
                this@drawWithContent.drawContent()
            }
        },
        content = {
            // 0. 液态水滴融合矢量背景与外描边
            Canvas(modifier = Modifier.fillMaxSize()) {
                val targetH = holder.expandedH.coerceAtLeast(baseHPx)
                val m = computeLiquidCapsuleMetrics(
                    width = size.width,
                    baseHeight = baseHPx,
                    expandedHeight = targetH,
                    gap = gapPx,
                    cornerExpanded = corner22Px,
                    progress = progressProvider(),
                )
                val path = buildLiquidDockPath(m, size.width)
                drawPath(path = path, color = bgColor)
                if (m.borderAlpha > 0.01f) {
                    // 向内略缩 0.5dp 描边，避免在 clipPath 边缘被裁半像素
                    val insetM = m.copy(
                        pillLeft = m.pillLeft + strokePx * 0.5f,
                        pillTop = m.pillTop + strokePx * 0.5f,
                        pillRight = (m.pillRight - strokePx * 0.5f).coerceAtLeast(m.pillLeft + 2f),
                        pillBottom = (m.pillBottom - strokePx * 0.5f).coerceAtLeast(m.pillTop + 2f),
                        circleRadius = (m.circleRadius - strokePx * 0.5f).coerceAtLeast(1f),
                    )
                    val borderPath = buildLiquidDockPath(insetM, size.width)
                    drawPath(
                        path = borderPath,
                        color = borderColor.copy(alpha = m.borderAlpha),
                        style = Stroke(width = strokePx),
                    )
                }
            }

            // 1. 左侧：搜索按钮（展开融合阶段渐隐并缩放滑入水滴内）
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .clickable(enabled = !accountPanelExpanded) { onSearchClick() },
            ) {
                if (searchOpen) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                alpha = (1f - smoothstep(0.0f, 0.25f, progressProvider())).coerceIn(0f, 1f)
                            }
                            .background(LinkBlue.copy(alpha = 0.18f), CircleShape)
                            .border(1.dp, LinkBlue.copy(alpha = 0.5f), CircleShape),
                    )
                }
                Icon(
                    imageVector = Icons.Filled.Search,
                    contentDescription = "搜索会话",
                    tint = if (searchOpen) LinkBlue else TextWhite,
                    modifier = Modifier
                        .size(22.dp)
                        .graphicsLayer {
                            val fade = smoothstep(0.0f, 0.30f, progressProvider())
                            alpha = 1f - fade
                            val s = lerpF(1f, 0.45f, fade)
                            scaleX = s
                            scaleY = s
                        },
                )
            }

            // 2. 右侧：设置按钮（展开融合阶段渐隐并缩放滑入水滴内；处于设置视图时高亮激活环）
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .clickable(enabled = !accountPanelExpanded) { onSettingsClick() },
            ) {
                if (settingsOpen) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                alpha = (1f - smoothstep(0.0f, 0.25f, progressProvider())).coerceIn(0f, 1f)
                            }
                            .background(LinkBlue.copy(alpha = 0.18f), CircleShape)
                            .border(1.dp, LinkBlue.copy(alpha = 0.5f), CircleShape),
                    )
                }
                Icon(
                    imageVector = Icons.Filled.Settings,
                    contentDescription = "设置",
                    tint = if (settingsOpen) LinkBlue else TextWhite,
                    modifier = Modifier
                        .size(22.dp)
                        .graphicsLayer {
                            val fade = smoothstep(0.0f, 0.30f, progressProvider())
                            alpha = 1f - fade
                            val s = lerpF(1f, 0.45f, fade)
                            scaleX = s
                            scaleY = s
                        },
                )
            }

            // 3. 上方展开内容：添加连接 + 主机列表（锚定在触发行上方随液滴轮廓向上展开，拦截内部非按钮点按避免误收起）
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {}
                    .graphicsLayer {
                        val contentAlpha = smoothstep(0.26f, 0.88f, progressProvider())
                        alpha = contentAlpha
                        scaleX = lerpF(0.90f, 1f, contentAlpha)
                    }
                    .padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 4.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(enabled = accountPanelExpanded) { onAddConnection() }
                        .padding(horizontal = 4.dp, vertical = 9.dp),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, tint = LinkBlue, modifier = Modifier.size(19.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("添加连接", color = TextWhite, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
                HorizontalDivider(color = BorderLight.copy(alpha = 0.65f))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 220.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(top = 4.dp),
                ) {
                    accounts.forEachIndexed { index, account ->
                        val isCur = selectedAccount == index
                        val ok = account.status.contains("已连接")
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (isCur) SurfaceWhite.copy(alpha = 0.55f) else Color.Transparent)
                                .clickable(enabled = accountPanelExpanded) { onAccountSelect(index) }
                                .padding(horizontal = 6.dp, vertical = 8.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(if (ok) Color(0xFF4CAF50) else TextGray.copy(alpha = 0.55f)),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    account.name,
                                    color = TextWhite,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    account.subtitle,
                                    color = TextGray,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (isCur) {
                                Icon(Icons.Filled.Check, contentDescription = "当前主机", tint = LinkBlue, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                            }
                            Icon(
                                imageVector = Icons.Filled.Edit,
                                contentDescription = "编辑主机",
                                tint = TextGray,
                                modifier = Modifier
                                    .size(22.dp)
                                    .clip(CircleShape)
                                    .clickable(enabled = accountPanelExpanded) { onAccountEdit(index) }
                                    .padding(3.dp),
                            )
                        }
                    }
                }
                HorizontalDivider(
                    modifier = Modifier.padding(top = 4.dp),
                    color = BorderLight.copy(alpha = 0.55f),
                )
            }

            // 4. 始终锚定在底部的主机胶囊触发行（高度固定 52dp，随胶囊向两侧同步拉宽）
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .clickable { onAccountToggle() }
                    .padding(horizontal = 10.dp),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(if (selectedOnline) Color(0xFF1E7A4C) else Color(0xFF4B5563)),
                ) {
                    Icon(Icons.Filled.Terminal, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                }
                Spacer(modifier = Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = selected?.name ?: "添加主机",
                        color = TextWhite,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        selectedOnline -> Color(0xFF4CAF50)
                                        selectedConnecting -> LinkBlue
                                        else -> Color(0xFFFFA726)
                                    },
                                ),
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = selected?.status ?: "未连接",
                            color = TextGray,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Icon(
                    imageVector = Icons.Filled.KeyboardArrowUp,
                    contentDescription = "展开或收起主机列表",
                    tint = TextGray,
                    modifier = Modifier
                        .size(19.dp)
                        .graphicsLayer { rotationZ = chevronRotationProvider() },
                )
            }
        },
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val baseH = baseHPx.roundToInt()
        val p = progressProvider().coerceIn(0f, 1f)
        val fallbackMaxUpperH = with(density) { 360.dp.roundToPx() }
        val maxUpperH = (if (constraints.hasBoundedHeight) min(constraints.maxHeight - baseH, fallbackMaxUpperH) else fallbackMaxUpperH)
            .coerceAtLeast(0)

        // 先按完整目标宽度测量上方展开内容，从而在展开第 0 帧即获得精确目标高度且文字不随宽度拉宽重排
        val upperPlaceable = measurables[3].measure(
            Constraints(minWidth = width, maxWidth = width, minHeight = 0, maxHeight = maxUpperH),
        )
        val expandedH = (baseH + upperPlaceable.height).toFloat()
        val m = computeLiquidCapsuleMetrics(
            width = width.toFloat(),
            baseHeight = baseHPx,
            expandedHeight = expandedH,
            gap = gapPx,
            cornerExpanded = corner22Px,
            progress = p,
        )
        holder.expandedH = expandedH

        val layoutH = m.pillBottom.roundToInt().coerceAtLeast(baseH)
        val canvasPlaceable = measurables[0].measure(Constraints.fixed(width, layoutH))
        val searchPlaceable = measurables[1].measure(Constraints.fixed(baseH, baseH))
        val settingsPlaceable = measurables[2].measure(Constraints.fixed(baseH, baseH))
        val triggerWidth = (m.pillRight - m.pillLeft).roundToInt().coerceAtLeast(baseH)
        val triggerPlaceable = measurables[4].measure(Constraints.fixed(triggerWidth, baseH))

        layout(width, layoutH) {
            canvasPlaceable.placeRelative(0, 0)
            if (m.sideIconAlpha > 0.01f) {
                val r = m.circleRadius
                searchPlaceable.placeRelative(
                    x = (m.leftCircleX - r).roundToInt(),
                    y = layoutH - baseH,
                )
                settingsPlaceable.placeRelative(
                    x = (m.rightCircleX - r).roundToInt(),
                    y = layoutH - baseH,
                )
            }
            if (p > 0.01f) {
                upperPlaceable.placeRelative(
                    x = 0,
                    y = layoutH - baseH - upperPlaceable.height,
                )
            }
            triggerPlaceable.placeRelative(
                x = m.pillLeft.roundToInt(),
                y = layoutH - baseH,
            )
        }
    }
}

@Composable
private fun FolderHeader(folderId: String, name: String, count: Int, expanded: Boolean, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp),
    ) {
        Icon(
            when (folderId) {
                "pinned" -> Icons.Filled.PushPin
                "archived" -> Icons.Filled.Archive
                else -> Icons.Filled.Folder
            },
            contentDescription = null,
            tint = TextGray,
            modifier = Modifier.size(20.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(name, color = TextWhite, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        Text("$count", color = TextGray, fontSize = 13.sp)
        Spacer(modifier = Modifier.width(4.dp))
        Icon(
            if (expanded) Icons.Filled.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = if (expanded) "折叠" else "展开",
            tint = TextGray,
            modifier = Modifier.size(20.dp),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SessionRow(
    item: ReplicaSession,
    isActive: Boolean,
    isSwitching: Boolean = false,
    menuOpen: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onDismissMenu: () -> Unit,
    onTogglePin: () -> Unit,
    onRename: () -> Unit,
    onFork: () -> Unit,
    onCopyId: () -> Unit,
    onArchive: () -> Unit,
) {
    val highlighted = isActive || item.pinned
    Box {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (highlighted) Modifier.clip(RoundedCornerShape(24.dp))
                        .background(if (isActive) SessionActiveGray else BubbleGray)
                    else Modifier,
                )
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(horizontal = if (highlighted) 16.dp else 0.dp, vertical = 12.dp),
        ) {
            Text(item.title, color = TextWhite, fontSize = if (highlighted) 16.sp else 17.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (isSwitching) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = TextGray,
                )
                Spacer(modifier = Modifier.width(8.dp))
            }
            if (item.turns > 0) {
                Text("${item.turns}轮", color = TextGray, fontSize = 12.sp)
                Spacer(modifier = Modifier.width(8.dp))
            }
            if (item.pinned) {
                Icon(Icons.Filled.PushPin, contentDescription = "已置顶", tint = TextGray, modifier = Modifier.size(20.dp))
            }
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = onDismissMenu) {
            DropdownMenuItem(text = { Text(if (item.pinned) "取消置顶" else "置顶会话") }, onClick = onTogglePin)
            DropdownMenuItem(text = { Text("重命名") }, onClick = onRename)
            DropdownMenuItem(text = { Text("分叉会话") }, onClick = onFork)
            DropdownMenuItem(text = { Text("复制 Session ID") }, onClick = onCopyId)
            DropdownMenuItem(text = { Text(if (item.archived) "取消归档" else "归档会话") }, onClick = onArchive)
        }
    }
}
