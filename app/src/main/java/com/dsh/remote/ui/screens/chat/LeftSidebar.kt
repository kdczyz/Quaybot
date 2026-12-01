package com.dsh.remote.ui.screens.chat

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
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
import androidx.compose.material.icons.filled.CallSplit
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.ui.window.Dialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dsh.remote.gateway.ConnectionKind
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

/** 普通模式下每个工作区文件夹默认最多显示的会话数，其余较旧会话折叠。 */
internal const val SIDEBAR_MAX_VISIBLE_SESSIONS = 5

/** 一个文件夹最终展示的会话与折叠数量。 */
internal data class FolderSessionsView(
    val visible: List<ReplicaSession>,
    val foldedCount: Int,
)

/**
 * 计算文件夹会话展示：
 * - limitEnabled=false（bot 模式 / 搜索中 / 特殊组）或 showAll=true：全部展示；
 * - 否则只展示前 [SIDEBAR_MAX_VISIBLE_SESSIONS] 条（调用方已按最新活动排序），
 *   foldedCount 为剩余较旧会话数。
 */
internal fun folderSessionsView(
    ordered: List<ReplicaSession>,
    limitEnabled: Boolean,
    showAll: Boolean,
): FolderSessionsView {
    if (!limitEnabled || showAll || ordered.size <= SIDEBAR_MAX_VISIBLE_SESSIONS) {
        return FolderSessionsView(ordered, 0)
    }
    return FolderSessionsView(
        ordered.take(SIDEBAR_MAX_VISIBLE_SESSIONS),
        ordered.size - SIDEBAR_MAX_VISIBLE_SESSIONS,
    )
}

/**
 * 左侧边栏：
 * - 顶部：模式切换 + 新建会话
 * - 中部：会话分组列表（支持底部搜索按钮展开实时搜索过滤）
 * - 底部：`[ 🔍 搜索会话 ]  [ 锚定底部、水滴融合向上及两侧展开的主机胶囊 ]  [ ⚙ 设置 ]`
 */
internal fun formatRelativeTimeZh(timestampMs: Long, nowMs: Long = System.currentTimeMillis()): String {
    if (timestampMs <= 0L) return ""
    val diffSec = ((nowMs - timestampMs) / 1000L).coerceAtLeast(0L)
    return when {
        diffSec < 60L -> "刚刚"
        diffSec < 3600L -> "${diffSec / 60L}分钟前"
        diffSec < 86400L -> "${diffSec / 3600L}小时前"
        diffSec < 86400L * 30L -> "${diffSec / 86400L}天前"
        else -> {
            val cal = java.util.Calendar.getInstance().apply { timeInMillis = timestampMs }
            val m = cal.get(java.util.Calendar.MONTH) + 1
            val d = cal.get(java.util.Calendar.DAY_OF_MONTH)
            "${m}月${d}日"
        }
    }
}

private fun presetDisplayName(preset: com.dsh.remote.gateway.LiveSession.AgentPresetItem?, fallbackId: String): String {
    val id = preset?.id ?: fallbackId
    return when (id) {
        "standard" -> "标准模式"
        "ptc" -> "PTC 模式"
        "minimal" -> "极简模式"
        "cordis" -> "创造模式"
        else -> preset?.name?.takeIf { it.isNotBlank() } ?: id.ifBlank { "标准模式" }
    }
}

private fun presetShortLabel(preset: com.dsh.remote.gateway.LiveSession.AgentPresetItem?, fallbackId: String): String {
    val id = preset?.id ?: fallbackId
    return when (id) {
        "standard" -> "标准"
        "ptc" -> "PTC"
        "minimal" -> "极简"
        "cordis" -> "创造"
        else -> preset?.name?.takeIf { it.isNotBlank() }?.removeSuffix("模式")?.trim()?.ifBlank { "标准" }
            ?: id.ifBlank { "标准" }
    }
}

/**
 * 左侧边栏：顶栏（动态 Agent 预设选择 + 新建会话）→ 搜索条 → 工作区 + 会话分组列表 → 底部液态融合胶囊 Dock。
 */
@Composable
internal fun ReplicaLeftSidebar(
    modifier: Modifier = Modifier,
    selectedMode: ChatMode,
    onModeToggle: () -> Unit,
    onSelectMode: (ChatMode) -> Unit = { _ -> onModeToggle() },
    botModeState: com.dsh.remote.gateway.BotModeModels.BotModeSnapshot? = null,
    botModeLoading: Boolean = false,
    botModeError: String? = null,
    botPluginInstall: com.dsh.remote.gateway.BotModeModels.BotPluginInstall =
        com.dsh.remote.gateway.BotModeModels.BotPluginInstall(),
    activeBotId: String? = null,
    activeRoomId: String? = null,
    botModelCatalog: com.dsh.remote.gateway.BotModeModels.BotModelCatalog? = null,
    botAvatarCatalog: com.dsh.remote.gateway.BotModeModels.BotAvatarCatalogInfo? = null,
    botAvatarSyncing: Boolean = false,
    onSelectBot: (String) -> Unit = {},
    onSaveBot: (String?, com.dsh.remote.gateway.BotModeModels.BotDraft) -> Unit = { _, _ -> },
    onSaveBotAvatar: (String, com.dsh.remote.gateway.BotModeModels.BotAvatarConfig) -> Unit = { _, _ -> },
    onRandomizeBotAvatar: (String) -> Unit = {},
    onDeleteBot: (String) -> Unit = {},
    onStopBot: (String) -> Unit = {},
    onRefreshBotMode: () -> Unit = {},
    onInstallBotPlugin: () -> Unit = {},
    onSelectRoom: (String) -> Unit = {},
    onSaveRoom: (String?, com.dsh.remote.gateway.BotModeModels.BotRoomDraft) -> Unit = { _, _ -> },
    onDeleteRoom: (String) -> Unit = {},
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
    /** 主机胶囊左侧头像：该机默认 BOT 形象（无则黑色 neko 白眼）。 */
    hostBotAvatarPrefs: BotAvatarPrefs? = null,
    onAccountSelect: (Int) -> Unit,
    onAccountEdit: (Int) -> Unit = {},
    onAccountShowQr: (Int) -> Unit = {},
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
    agentPresets: List<com.dsh.remote.gateway.LiveSession.AgentPresetItem> = emptyList(),
    activePresetId: String = "standard",
    onSelectAgentPreset: (String) -> Unit = {},
    onNewSessionInWorkspace: (String) -> Unit = {},
    hostDirectoryListing: com.dsh.remote.gateway.LiveSession.HostDirectoryListing? = null,
    hostDirectoryLoading: Boolean = false,
    hostDirectoryError: String? = null,
    onBrowseHostDirectory: (String?) -> Unit = {},
    onCreateHostDirectory: (parentPath: String, name: String) -> Unit = { _, _ -> },
    onCreateWorkspace: (String) -> Unit = {},
    onRenameWorkspace: (workspaceId: String, title: String) -> Unit = { _, _ -> },
    onDeleteWorkspace: (workspaceId: String) -> Unit = {},
    onArchiveWorkspace: (workspaceId: String, workspaceTitle: String, sessionIds: List<String>) -> Unit = { _, _, _ -> },
) {
    var searchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    // 普通模式下每个工作区已点「展开全部会话」的文件夹 id 集合；切文件夹/搜索不影响。
    var foldersShowAll by remember { mutableStateOf<Set<String>>(emptySet()) }
    val searchFocusRequester = remember { FocusRequester() }
    LaunchedEffect(searchOpen) {
        if (searchOpen) runCatching { searchFocusRequester.requestFocus() }
        else searchQuery = ""
    }

    var actionCardSession by remember { mutableStateOf<ReplicaSession?>(null) }
    var renameSession by remember { mutableStateOf<ReplicaSession?>(null) }
    var renameText by remember { mutableStateOf("") }

    var actionCardFolder by remember { mutableStateOf<ReplicaFolder?>(null) }
    var renameFolderTarget by remember { mutableStateOf<ReplicaFolder?>(null) }
    var renameFolderText by remember { mutableStateOf("") }
    var deleteFolderTarget by remember { mutableStateOf<ReplicaFolder?>(null) }

    var showPresetPicker by remember { mutableStateOf(false) }
    var showCreateWorkspaceDialog by remember { mutableStateOf(false) }
    var showBotEditor by remember { mutableStateOf(false) }
    var editingBot by remember { mutableStateOf<com.dsh.remote.gateway.BotModeModels.BotInfo?>(null) }
    var actionCardBot by remember { mutableStateOf<com.dsh.remote.gateway.BotModeModels.BotInfo?>(null) }
    var customizingAvatarBotId by remember { mutableStateOf<String?>(null) }
    var showRoomEditor by remember { mutableStateOf(false) }
    var editingRoom by remember { mutableStateOf<com.dsh.remote.gateway.BotModeModels.BotRoomInfo?>(null) }
    var actionCardRoom by remember { mutableStateOf<com.dsh.remote.gateway.BotModeModels.BotRoomInfo?>(null) }

    val clipboard = LocalClipboardManager.current

    // 相对时间每 30 秒轻微滴答一次，确保“刚刚 -> 1分钟前”自然更新。
    // 用 State 对象而非直接读取：ReplicaLeftSidebar 本体不读 .value，tick 时不会重组整个侧栏，
    // 只有 SessionRow 里那个极小的 RelativeTimeText 叶子节点会更新（会话多时避免整列表重排）。
    val timeTickState = remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(30_000L)
            timeTickState.value = System.currentTimeMillis()
        }
    }

    val effectivePresets = remember(agentPresets, activePresetId) {
        agentPresets.ifEmpty {
            listOf(
                com.dsh.remote.gateway.LiveSession.AgentPresetItem("standard", "标准模式", "通用工具与平衡策略", activePresetId == "standard", true),
                com.dsh.remote.gateway.LiveSession.AgentPresetItem("ptc", "PTC 模式", "适合复杂编程与代码任务", activePresetId == "ptc", true),
                com.dsh.remote.gateway.LiveSession.AgentPresetItem("minimal", "极简模式", "精简工具集，响应更快", activePresetId == "minimal", true),
                com.dsh.remote.gateway.LiveSession.AgentPresetItem("cordis", "创造模式", "完整扩展与自主探索", activePresetId == "cordis", true),
            )
        }
    }
    val currentPresetItem = effectivePresets.firstOrNull { it.id == activePresetId }
    val activePresetLabel = presetDisplayName(currentPresetItem, activePresetId)
    val activePresetShortLabel = presetShortLabel(currentPresetItem, activePresetId)
    val haptic = LocalHapticFeedback.current

    // 顶部 BOT 段用内置 bot 形象替代 SVG 机器人图标：优先当前 BOT / 群聊当前发言者的形象，
    // 否则给一个确定性的内置形象。remember 只在身份变化时重算，不随流式刷新抖动。
    val headerBotAvatarPrefs = remember(botModeState, activeBotId, activeRoomId) {
        val bots = botModeState?.bots.orEmpty()
        val room = botModeState?.rooms?.firstOrNull { it.id == activeRoomId }
        val speakerId = room?.currentSpeakerId
        val chosen = when {
            activeBotId != null -> bots.firstOrNull { it.id == activeBotId }
            speakerId != null -> bots.firstOrNull { it.id == speakerId }
            else -> bots.firstOrNull()
        }
        chosen?.effectiveAvatarPrefs() ?: BotAvatarPrefs()
    }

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
                                fadeOut(tween(tweenDurationMs())),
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
                                fadeOut(tween(tweenDurationMs())),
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
                // 会话列表区（底部预留 62dp 给底部悬浮胶囊行）
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = 18.dp, end = 14.dp, top = 14.dp, bottom = 22.dp),
                ) {
                    // 顶部一行：对称等高分段式滑动模式切换器 + 固定尺寸圆角主新建按钮（切换模式零宽度跳动）
                    val isBotMode = selectedMode == ChatMode.BOT
                    SidebarTopHeaderBar(
                        isBotMode = isBotMode,
                        activePresetShortLabel = activePresetShortLabel,
                        botAvatarPrefs = headerBotAvatarPrefs,
                        onSelectStandard = {
                            if (isBotMode) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelectMode(ChatMode.HARNESS)
                            } else {
                                showPresetPicker = true
                            }
                        },
                        onSelectBot = {
                            if (!isBotMode) {
                                searchOpen = false
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelectMode(ChatMode.BOT)
                            }
                        },
                        onNewSession = onNewSession,
                        onCreateBot = {
                            editingBot = null
                            showBotEditor = true
                        },
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    // 可平滑展开收起的会话搜索框
                    AnimatedVisibility(
                        visible = searchOpen,
                        enter = expandVertically(tween(200, easing = FastOutSlowInEasing)) + fadeIn(tween(180)),
                        exit = shrinkVertically(tween(180, easing = FastOutSlowInEasing)) + fadeOut(tween(140)),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = SurfaceWhite,
                            border = BorderStroke(1.dp, BorderLight),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 10.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            ) {
                                Icon(Icons.Filled.Search, contentDescription = null, tint = LinkBlue, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(7.dp))
                                BasicTextField(
                                    value = searchQuery,
                                    onValueChange = { searchQuery = it },
                                    singleLine = true,
                                    cursorBrush = SolidColor(LinkBlue),
                                    textStyle = TextStyle(color = TextWhite, fontSize = 13.sp),
                                    decorationBox = { inner ->
                                        if (searchQuery.isEmpty()) {
                                            Text(
                                                text = if (isBotMode) "搜索 BOT 名称或角色…" else "搜索会话标题或工作目录…",
                                                color = TextGray,
                                                fontSize = 12.5.sp,
                                                maxLines = 1,
                                            )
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
                                        .size(16.dp)
                                        .clip(CircleShape)
                                        .clickable {
                                            if (searchQuery.isNotEmpty()) searchQuery = ""
                                            else searchOpen = false
                                        },
                                )
                            }
                        }
                    }

                    if (isBotMode) {
                        // BOT 模式列表区：左侧会话列表切换为不同的 BOT（按 Section 分组）以及群聊
                        val allBots = botModeState?.visibleBots.orEmpty()
                        val filteredBots = remember(allBots, searchOpen, searchQuery) {
                            val q = searchQuery.trim().lowercase()
                            if (!searchOpen || q.isBlank()) allBots
                            else allBots.filter {
                                it.name.lowercase().contains(q) ||
                                    it.role.lowercase().contains(q) ||
                                    it.lastReply.lowercase().contains(q)
                            }
                        }
                        val allRooms = botModeState?.rooms.orEmpty()
                        val filteredRooms = remember(allRooms, searchOpen, searchQuery) {
                            val q = searchQuery.trim().lowercase()
                            if (!searchOpen || q.isBlank()) allRooms
                            else allRooms.filter { room ->
                                room.name.lowercase().contains(q) ||
                                    room.purpose.lowercase().contains(q) ||
                                    room.members.any { it.name.lowercase().contains(q) }
                            }
                        }
                        val sections = botModeState?.sections.orEmpty()
                        val screensMap = botModeState?.screens.orEmpty()

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp),
                        ) {
                            Text(
                                text = if (searchOpen && searchQuery.isNotBlank()) "搜索 BOT" else "BOT 团队 (${allBots.size})",
                                color = TextGray,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f),
                            )
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = LinkBlue.copy(alpha = 0.11f),
                                border = BorderStroke(1.dp, LinkBlue.copy(alpha = 0.32f)),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable {
                                        editingBot = null
                                        showBotEditor = true
                                    },
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.5.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Add,
                                        contentDescription = "新建 BOT",
                                        tint = LinkBlue,
                                        modifier = Modifier.size(13.5.dp),
                                    )
                                    Spacer(Modifier.width(3.dp))
                                    Text(
                                        text = "新建 BOT",
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = LinkBlue,
                                    )
                                }
                            }
                            Surface(
                                shape = CircleShape,
                                color = ChipBg,
                                border = BorderStroke(1.dp, BorderLight.copy(alpha = 0.6f)),
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .clickable { onRefreshBotMode() },
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    if (botModeLoading) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(13.dp),
                                            strokeWidth = 1.8.dp,
                                            color = LinkBlue,
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Filled.Refresh,
                                            contentDescription = "刷新 BOT",
                                            tint = TextGray,
                                            modifier = Modifier.size(14.dp),
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))

                        Box(modifier = Modifier.weight(1f)) {
                            when {
                                botModeLoading && botModeState == null -> {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center,
                                        modifier = Modifier.fillMaxSize().padding(16.dp),
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(24.dp),
                                            strokeWidth = 2.2.dp,
                                            color = LinkBlue,
                                        )
                                        Spacer(Modifier.height(10.dp))
                                        Text("正在通过 DSH 网关加载 BOT…", color = TextGray, fontSize = 12.5.sp)
                                    }
                                }
                                botModeState?.supported == false || !botModeError.isNullOrBlank() -> {
                                    val pluginMissing = botModeState?.supported == false
                                    val botPluginPackage = com.dsh.remote.gateway.BotModeModels.PLUGIN_PACKAGE
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = SurfaceWhite.copy(alpha = 0.7f),
                                        border = BorderStroke(1.dp, BorderLight.copy(alpha = 0.6f)),
                                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                                    ) {
                                        Column(modifier = Modifier.padding(14.dp)) {
                                            Text(
                                                text = when {
                                                    botPluginInstall.done -> "BOT 插件已安装"
                                                    pluginMissing -> "网关未启用 BOT 模式"
                                                    else -> "加载 BOT 失败"
                                                },
                                                color = TextWhite,
                                                fontSize = 13.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                            Spacer(Modifier.height(4.dp))
                                            Text(
                                                text = when {
                                                    botPluginInstall.done ->
                                                        "插件已装到网关宿主机，正在重新连接 BOT 服务。"
                                                    pluginMissing -> botModeError ?: botModeState?.error ?: "当前 DSH 网关未安装或未启用 $botPluginPackage 插件"
                                                    else -> botModeError ?: botModeState?.error ?: "请检查网关 $botPluginPackage 插件状态"
                                                },
                                                color = TextGray,
                                                fontSize = 12.sp,
                                                lineHeight = 17.sp,
                                            )
                                            if (pluginMissing) {
                                                Spacer(Modifier.height(10.dp))
                                                Text(
                                                    text = "一键安装会通过 npm（pnpm）在网关宿主机下载并启用最新版插件，无需登录服务器或开放新端口。",
                                                    color = TextGray,
                                                    fontSize = 11.5.sp,
                                                    lineHeight = 16.sp,
                                                )
                                                Spacer(Modifier.height(8.dp))
                                                Surface(
                                                    shape = RoundedCornerShape(10.dp),
                                                    color = if (botPluginInstall.busy) {
                                                        LinkBlue.copy(alpha = 0.55f)
                                                    } else {
                                                        LinkBlue
                                                    },
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clip(RoundedCornerShape(10.dp))
                                                        .clickable(enabled = !botPluginInstall.busy) {
                                                            if (botPluginInstall.done) onRefreshBotMode() else onInstallBotPlugin()
                                                        },
                                                ) {
                                                    Row(
                                                        horizontalArrangement = Arrangement.Center,
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                                    ) {
                                                        if (botPluginInstall.busy) {
                                                            CircularProgressIndicator(
                                                                modifier = Modifier.size(13.dp),
                                                                strokeWidth = 1.8.dp,
                                                                color = Color.White,
                                                            )
                                                            Spacer(Modifier.width(7.dp))
                                                        } else {
                                                            Icon(
                                                                imageVector = if (botPluginInstall.done) Icons.Filled.Check else Icons.Filled.Add,
                                                                contentDescription = null,
                                                                tint = Color.White,
                                                                modifier = Modifier.size(14.dp),
                                                            )
                                                            Spacer(Modifier.width(5.dp))
                                                        }
                                                        Text(
                                                            text = botPluginInstall.buttonLabel,
                                                            color = Color.White,
                                                            fontSize = 12.5.sp,
                                                            fontWeight = FontWeight.SemiBold,
                                                        )
                                                    }
                                                }
                                                val progress = botPluginInstall.message
                                                if (botPluginInstall.busy && !progress.isNullOrBlank()) {
                                                    Spacer(Modifier.height(7.dp))
                                                    Text(progress, color = LinkBlue, fontSize = 11.5.sp, lineHeight = 16.sp)
                                                }
                                                val installError = botPluginInstall.error
                                                if (!botPluginInstall.busy && !installError.isNullOrBlank()) {
                                                    Spacer(Modifier.height(7.dp))
                                                    Text(
                                                        text = installError,
                                                        color = Color(0xFFEF4444),
                                                        fontSize = 11.5.sp,
                                                        lineHeight = 16.sp,
                                                    )
                                                }
                                                if (botPluginInstall.done) {
                                                    val okText = botPluginInstall.message
                                                    if (!okText.isNullOrBlank()) {
                                                        Spacer(Modifier.height(7.dp))
                                                        Text(
                                                            text = okText,
                                                            color = Color(0xFF22C55E),
                                                            fontSize = 11.5.sp,
                                                            lineHeight = 16.sp,
                                                        )
                                                    }
                                                }
                                            }
                                            Spacer(Modifier.height(8.dp))
                                            TextButton(onClick = onRefreshBotMode) {
                                                Text("重试连接", color = LinkBlue)
                                            }
                                        }
                                    }
                                }
                                filteredBots.isEmpty() && filteredRooms.isEmpty() -> {
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = SurfaceWhite.copy(alpha = 0.7f),
                                        border = BorderStroke(1.dp, BorderLight.copy(alpha = 0.6f)),
                                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                                    ) {
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            modifier = Modifier.padding(16.dp),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.SmartToy,
                                                contentDescription = null,
                                                tint = LinkBlue,
                                                modifier = Modifier.size(28.dp),
                                            )
                                            Spacer(Modifier.height(8.dp))
                                            Text(
                                                text = if (searchOpen && searchQuery.isNotBlank()) "未找到匹配的 BOT 或群聊" else "还没有 BOT",
                                                color = TextWhite,
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                            Spacer(Modifier.height(4.dp))
                                            Text(
                                                text = "点击右上角「新建 BOT」创建你的第一个长期助手与专属虚拟屏幕。",
                                                color = TextGray,
                                                fontSize = 12.sp,
                                                lineHeight = 17.sp,
                                            )
                                            if (!searchOpen) {
                                                Spacer(Modifier.height(8.dp))
                                                TextButton(onClick = {
                                                    editingBot = null
                                                    showBotEditor = true
                                                }) {
                                                    Text("新建 BOT", color = LinkBlue, fontWeight = FontWeight.SemiBold)
                                                }
                                            }
                                        }
                                    }
                                }
                                else -> {
                                    val uniqueBots = remember(filteredBots) {
                                        filteredBots.distinctBy { it.id }
                                    }
                                    val uniqueSections = remember(sections) {
                                        sections.distinctBy { it.id }
                                    }
                                    val sectionGroups = remember(uniqueSections, uniqueBots) {
                                        uniqueSections.mapNotNull { sec ->
                                            val list = uniqueBots.filter { it.sectionId == sec.id }
                                            if (list.isEmpty()) null else sec to list
                                        }
                                    }
                                    val orphanBots = remember(uniqueSections, uniqueBots) {
                                        val known = uniqueSections.map { it.id }.toSet()
                                        uniqueBots.filter { it.sectionId !in known }
                                    }
                                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                                        sectionGroups.forEach { (sec, groupBots) ->
                                            item(key = "bot-sec-${sec.id}") {
                                                Text(
                                                    text = sec.displayName,
                                                    color = TextGray,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
                                                )
                                            }
                                            items(groupBots, key = { it.id }) { bot ->
                                                BotSidebarRow(
                                                    bot = bot,
                                                    screen = screensMap[bot.id],
                                                    isActive = activeRoomId == null && bot.id == activeBotId,
                                                    isSwitching = bot.sessionId.isNotBlank() && bot.sessionId == switchingSessionId,
                                                    onClick = {
                                                        searchOpen = false
                                                        onSelectBot(bot.id)
                                                    },
                                                    onLongClick = { actionCardBot = bot },
                                                )
                                            }
                                        }
                                        if (orphanBots.isNotEmpty()) {
                                            if (sectionGroups.isNotEmpty()) {
                                                item(key = "bot-sec-other") {
                                                    Text(
                                                        text = "其它",
                                                        color = TextGray,
                                                        fontSize = 12.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
                                                    )
                                                }
                                            }
                                            items(orphanBots, key = { it.id }) { bot ->
                                                BotSidebarRow(
                                                    bot = bot,
                                                    screen = screensMap[bot.id],
                                                    isActive = activeRoomId == null && bot.id == activeBotId,
                                                    isSwitching = bot.sessionId.isNotBlank() && bot.sessionId == switchingSessionId,
                                                    onClick = {
                                                        searchOpen = false
                                                        onSelectBot(bot.id)
                                                    },
                                                    onLongClick = { actionCardBot = bot },
                                                )
                                            }
                                        }

                                        // 群聊列表区块
                                        item(key = "bot-rooms-header") {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(start = 6.dp, end = 4.dp, top = 12.dp, bottom = 6.dp),
                                            ) {
                                                Text(
                                                    text = "群聊 (${filteredRooms.size})",
                                                    color = TextGray,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    modifier = Modifier.weight(1f),
                                                )
                                                if (allBots.isNotEmpty()) {
                                                    Text(
                                                        text = "+ 新建群",
                                                        color = LinkBlue,
                                                        fontSize = 12.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        modifier = Modifier
                                                            .clip(RoundedCornerShape(8.dp))
                                                            .clickable {
                                                                editingRoom = null
                                                                showRoomEditor = true
                                                            }
                                                            .padding(horizontal = 6.dp, vertical = 2.dp),
                                                    )
                                                }
                                            }
                                        }
                                        if (filteredRooms.isEmpty()) {
                                            item(key = "bot-rooms-empty") {
                                                Text(
                                                    text = if (searchOpen && searchQuery.isNotBlank()) "无匹配群聊" else "暂无群聊，点击「+ 新建群」拉多个 BOT 协作",
                                                    color = TextGray.copy(alpha = 0.72f),
                                                    fontSize = 11.5.sp,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                                )
                                            }
                                        } else {
                                            items(filteredRooms, key = { "room-${it.id}" }) { room ->
                                                RoomSidebarRow(
                                                    room = room,
                                                    isActive = room.id == activeRoomId,
                                                    onClick = {
                                                        searchOpen = false
                                                        onSelectRoom(room.id)
                                                    },
                                                    onLongClick = { actionCardRoom = room },
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        // 标题行：「工作区」 + 新建工作区（浏览电脑文件夹）
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp),
                        ) {
                            Text(
                                text = if (searchOpen && searchQuery.isNotBlank()) "搜索结果" else "工作区",
                                color = TextGray,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f),
                            )
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = ChipBg,
                                border = BorderStroke(1.dp, BorderLight.copy(alpha = 0.6f)),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable { showCreateWorkspaceDialog = true },
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.CreateNewFolder,
                                        contentDescription = "新建工作区",
                                        tint = LinkBlue,
                                        modifier = Modifier.size(14.5.dp),
                                    )
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        text = "新建工作区",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = TextWhite.copy(alpha = 0.9f),
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))

                        // 会话分组列表
                        LazyColumn(modifier = Modifier.weight(1f)) {
                            if (displayedFolders.isEmpty() && searchOpen && searchQuery.isNotBlank()) {
                                item(key = "search-empty") {
                                    Text(
                                        text = "未找到包含“${searchQuery.trim()}”的会话",
                                        color = TextGray,
                                        fontSize = 12.5.sp,
                                        modifier = Modifier.padding(vertical = 18.dp, horizontal = 4.dp),
                                    )
                                }
                            }
                            displayedFolders.forEachIndexed { folderIndex, folder ->
                                val visibleSessions = if (folder.id == "archived") folder.sessions
                                else folder.sessions.filter { !it.archived }
                                val orderedSessions = visibleSessions.sortedByDescending { it.pinned }
                                // 普通模式下，仅工作区文件夹（非置顶/归档/未分组等特殊组）限制默认可见会话数。
                                // bot 模式与搜索结果不折叠；入口已按最近活动排序，这里取前 5 条即最新 5 个。
                                val searching = searchOpen && searchQuery.isNotBlank()
                                val limitSessions = selectedMode == ChatMode.HARNESS &&
                                    !folder.isSpecialGroup && !searching
                                val sessionsView = folderSessionsView(
                                    ordered = orderedSessions,
                                    limitEnabled = limitSessions,
                                    showAll = folder.id in foldersShowAll,
                                )
                                item(key = "header-${folder.id}") {
                                    FolderHeader(
                                        folderId = folder.id,
                                        name = folder.name,
                                        count = orderedSessions.size,
                                        expanded = folder.expanded,
                                        isSpecialGroup = folder.isSpecialGroup,
                                        onClick = { onFolderToggle(folder.id) },
                                        onLongClick = { actionCardFolder = folder },
                                        onQuickNewSession = if (!folder.isSpecialGroup && folder.cwd.isNotBlank()) {
                                            { onNewSessionInWorkspace(folder.cwd) }
                                        } else null,
                                    )
                                }
                                if (folder.expanded) {
                                    items(sessionsView.visible, key = { it.id }) { item ->
                                        Box(modifier = Modifier.padding(start = 10.dp, bottom = 2.dp)) {
                                            SessionRow(
                                                item = item,
                                                isActive = item.id == currentSessionId,
                                                isSwitching = item.id == switchingSessionId,
                                                nowMsState = timeTickState,
                                                onClick = {
                                                    searchOpen = false
                                                    onSessionClick(item.id)
                                                },
                                                onLongClick = { actionCardSession = item },
                                            )
                                        }
                                    }
                                    if (sessionsView.foldedCount > 0) {
                                        item(key = "more-${folder.id}") {
                                            MoreSessionsRow(
                                                expanded = folder.id in foldersShowAll,
                                                foldedCount = sessionsView.foldedCount,
                                                onClick = {
                                                    foldersShowAll = if (folder.id in foldersShowAll) {
                                                        foldersShowAll - folder.id
                                                    } else foldersShowAll + folder.id
                                                },
                                            )
                                        }
                                    }
                                }
                                if (folderIndex < displayedFolders.size - 1) {
                                    item(key = "gap-$folderIndex") {
                                        Spacer(modifier = Modifier.height(6.dp))
                                    }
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

        // 展开时点侧边栏任意空白/列表区域立即收起主机胶囊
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

        // 锚定底部的液态水滴融合 Dock
        LiquidAccountDock(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(start = 18.dp, end = 14.dp, bottom = 22.dp),
            progressProvider = { expandProgress },
            accountPanelExpanded = accountPanelExpanded,
            searchOpen = searchOpen && !showingSettings,
            settingsOpen = showingSettings,
            chevronRotationProvider = { chevronRotation },
            accounts = accounts,
            selectedAccount = selectedAccount,
            hostBotAvatarPrefs = hostBotAvatarPrefs,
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
            onAccountShowQr = onAccountShowQr,
            onAddConnection = onAddConnection,
        )
    }

    // ---- 动态 Agent 预设选择器弹窗 ----
    if (showPresetPicker) {
        AlertDialog(
            onDismissRequest = { showPresetPicker = false },
            containerColor = SurfaceWhite,
            titleContentColor = TextWhite,
            textContentColor = TextWhite,
            title = { Text("切换工作模式（Agent 预设）", color = TextWhite, fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    effectivePresets.forEach { preset ->
                        val isSel = preset.id == activePresetId
                        val label = presetDisplayName(preset, preset.id)
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isSel) LinkBlue.copy(alpha = 0.14f) else ChipBg,
                            border = BorderStroke(1.dp, if (isSel) LinkBlue.copy(alpha = 0.65f) else BorderLight.copy(alpha = 0.6f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(enabled = preset.broken.isBlank()) {
                                    showPresetPicker = false
                                    onSelectAgentPreset(preset.id)
                                },
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = label,
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (preset.broken.isNotBlank()) TextGray else TextWhite,
                                        )
                                        if (!preset.builtIn) {
                                            Spacer(Modifier.width(6.dp))
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = LinkBlue.copy(alpha = 0.14f),
                                            ) {
                                                Text(
                                                    text = "自定义",
                                                    fontSize = 10.sp,
                                                    color = LinkBlue,
                                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                                )
                                            }
                                        }
                                    }
                                    if (preset.description.isNotBlank()) {
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            text = preset.description,
                                            fontSize = 11.5.sp,
                                            color = TextGray,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (preset.broken.isNotBlank()) {
                                        Text(
                                            text = "不可用：${preset.broken}",
                                            fontSize = 11.sp,
                                            color = Color(0xFFEF4444),
                                        )
                                    }
                                }
                                if (isSel) {
                                    Icon(Icons.Filled.Check, contentDescription = null, tint = LinkBlue, modifier = Modifier.size(17.dp))
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showPresetPicker = false }) { Text("关闭", color = LinkBlue) }
            },
        )
    }

    // ---- 新建工作区：直接浏览电脑主机目录并可创建新文件夹 ----
    if (showCreateWorkspaceDialog) {
        val recentPairs = folders.filter { !it.isSpecialGroup && it.cwd.isNotBlank() }
            .map { it.name to it.cwd }
        HostDirectoryBrowserDialog(
            title = "新建工作区（选择电脑文件夹）",
            confirmLabel = "设为工作区",
            initialPath = null,
            recentWorkspaces = recentPairs,
            listing = hostDirectoryListing,
            loading = hostDirectoryLoading,
            error = hostDirectoryError,
            onBrowsePath = onBrowseHostDirectory,
            onCreateDirectory = onCreateHostDirectory,
            onConfirmPath = { selectedPath ->
                showCreateWorkspaceDialog = false
                onCreateWorkspace(selectedPath)
            },
            onDismiss = { showCreateWorkspaceDialog = false },
        )
    }

    // ---- 会话长按悬浮功能卡片 ----
    actionCardSession?.let { target ->
        SessionActionCardDialog(
            session = target,
            onDismiss = { actionCardSession = null },
            onTogglePin = {
                actionCardSession = null
                onSessionPinToggle(target.id)
            },
            onRename = {
                actionCardSession = null
                renameSession = target
                renameText = target.title
            },
            onFork = {
                actionCardSession = null
                onSessionFork(target.id)
            },
            onCopyId = {
                actionCardSession = null
                clipboard.setText(AnnotatedString(target.id))
            },
            onArchive = {
                actionCardSession = null
                onSessionArchive(target.id)
            },
        )
    }

    // ---- 工作区文件夹长按悬浮功能卡片 ----
    actionCardFolder?.let { folder ->
        val activeIds = folder.sessions.filter { !it.archived }.map { it.id }
        WorkspaceActionCardDialog(
            folder = folder,
            activeSessionCount = activeIds.size,
            onDismiss = { actionCardFolder = null },
            onNewSession = {
                actionCardFolder = null
                if (folder.cwd.isNotBlank()) onNewSessionInWorkspace(folder.cwd)
            },
            onRename = {
                actionCardFolder = null
                renameFolderTarget = folder
                renameFolderText = folder.name
            },
            onArchiveAll = {
                actionCardFolder = null
                onArchiveWorkspace(folder.id, folder.name, activeIds)
            },
            onDelete = {
                actionCardFolder = null
                deleteFolderTarget = folder
            },
        )
    }

    // ---- 重命名会话弹窗 ----
    renameSession?.let { target ->
        AlertDialog(
            onDismissRequest = { renameSession = null },
            containerColor = SurfaceWhite,
            titleContentColor = TextWhite,
            textContentColor = TextWhite,
            title = { Text("重命名会话", fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold) },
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
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    label = { Text("会话名称") },
                    modifier = Modifier.fillMaxWidth(),
                )
            },
        )
    }

    // ---- 重命名工作区弹窗 ----
    renameFolderTarget?.let { folder ->
        AlertDialog(
            onDismissRequest = { renameFolderTarget = null },
            containerColor = SurfaceWhite,
            titleContentColor = TextWhite,
            textContentColor = TextWhite,
            title = { Text("重命名工作区", fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold) },
            confirmButton = {
                TextButton(
                    enabled = renameFolderText.isNotBlank(),
                    onClick = {
                        onRenameWorkspace(folder.id, renameFolderText.trim())
                        renameFolderTarget = null
                    },
                ) { Text("保存", color = LinkBlue) }
            },
            dismissButton = {
                TextButton(onClick = { renameFolderTarget = null }) { Text("取消", color = TextGray) }
            },
            text = {
                OutlinedTextField(
                    value = renameFolderText,
                    onValueChange = { renameFolderText = it },
                    singleLine = true,
                    label = { Text("工作区显示名称") },
                    modifier = Modifier.fillMaxWidth(),
                )
            },
        )
    }

    // ---- 新建 / 编辑 BOT 弹窗 ----
    if (showBotEditor) {
        BotEditorDialog(
            initialBot = editingBot,
            sections = botModeState?.sections.orEmpty(),
            modelCatalog = botModelCatalog,
            avatarCatalog = botAvatarCatalog,
            onSave = { botId, draft ->
                showBotEditor = false
                editingBot = null
                onSaveBot(botId, draft)
            },
            onDismiss = {
                showBotEditor = false
                editingBot = null
            },
        )
    }

    // ---- BOT 长按功能卡片 ----
    actionCardBot?.let { bot ->
        BotActionCardDialog(
            bot = bot,
            onDismiss = { actionCardBot = null },
            onEdit = {
                actionCardBot = null
                editingBot = bot
                showBotEditor = true
            },
            onCustomizeAvatar = {
                actionCardBot = null
                customizingAvatarBotId = bot.id
            },
            onRandomizeAvatar = {
                actionCardBot = null
                onRandomizeBotAvatar(bot.id)
            },
            onStop = {
                actionCardBot = null
                onStopBot(bot.id)
            },
            onCopySessionId = {
                actionCardBot = null
                clipboard.setText(AnnotatedString(bot.sessionId))
            },
            onDelete = {
                actionCardBot = null
                onDeleteBot(bot.id)
            },
        )
    }

    // ---- 直接编辑任意 BOT 远端形象 ----
    customizingAvatarBotId?.let { targetBotId ->
        val targetBot = botModeState?.bots?.firstOrNull { it.id == targetBotId }
        if (targetBot == null) {
            customizingAvatarBotId = null
        } else {
            BotAvatarCustomizerDialog(
                initialPrefs = targetBot.effectiveAvatarPrefs(),
                title = "Bot 形象 · ${targetBot.name}",
                subtitle = "同步至本机 BOT 配置与虚拟屏",
                syncing = botAvatarSyncing,
                remoteCatalog = botAvatarCatalog,
                resetDefaultPrefs = BotAvatarPrefs(clay = true),
                onPrefsCommit = { next -> onSaveBotAvatar(targetBot.id, next.toAvatarConfig()) },
                onRandomize = { onRandomizeBotAvatar(targetBot.id) },
                onDismiss = { customizingAvatarBotId = null },
            )
        }
    }

    // ---- 新建 / 编辑群聊弹窗 ----
    if (showRoomEditor) {
        RoomEditorDialog(
            initialRoom = editingRoom,
            bots = botModeState?.visibleBots.orEmpty(),
            onSave = { roomId, draft ->
                showRoomEditor = false
                editingRoom = null
                onSaveRoom(roomId, draft)
            },
            onDismiss = {
                showRoomEditor = false
                editingRoom = null
            },
        )
    }

    // ---- 群聊长按功能卡片 ----
    actionCardRoom?.let { room ->
        RoomActionCardDialog(
            room = room,
            onDismiss = { actionCardRoom = null },
            onEdit = {
                actionCardRoom = null
                editingRoom = room
                showRoomEditor = true
            },
            onDelete = {
                actionCardRoom = null
                onDeleteRoom(room.id)
            },
        )
    }

    // ---- 删除工作区确认弹窗 ----
    deleteFolderTarget?.let { folder ->
        AlertDialog(
            onDismissRequest = { deleteFolderTarget = null },
            containerColor = SurfaceWhite,
            titleContentColor = TextWhite,
            textContentColor = TextWhite,
            title = { Text("移除工作区「${folder.name}」？", fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Text(
                    "仅移除工作区分组，不会删除电脑磁盘上的文件夹或历史会话记录。",
                    fontSize = 13.sp,
                    color = TextGray,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onDeleteWorkspace(folder.id)
                    deleteFolderTarget = null
                }) { Text("移除", color = Color(0xFFEF4444), fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { deleteFolderTarget = null }) { Text("取消", color = TextGray) }
            },
        )
    }
}

private fun tweenDurationMs(): Int = 180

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
    hostBotAvatarPrefs: BotAvatarPrefs? = null,
    onSearchClick: () -> Unit,
    onAccountToggle: () -> Unit,
    onSettingsClick: () -> Unit,
    onAccountSelect: (Int) -> Unit,
    onAccountEdit: (Int) -> Unit,
    onAccountShowQr: (Int) -> Unit,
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
                            if (account.kind == ConnectionKind.GATEWAY) {
                                Icon(
                                    imageVector = Icons.Filled.QrCode2,
                                    contentDescription = "显示主机二维码",
                                    tint = TextGray,
                                    modifier = Modifier
                                        .size(22.dp)
                                        .clip(CircleShape)
                                        .clickable(enabled = accountPanelExpanded) { onAccountShowQr(index) }
                                        .padding(3.dp),
                                )
                                Spacer(Modifier.width(2.dp))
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
                    // 主机头像：该机默认 BOT 形象（无则黑色 neko 白眼兜底），替代原终端图标。
                    val hostAvatar = hostBotAvatarPrefs ?: BotAvatarPrefs(
                        avatarId = "neko", color = "#111111", eyeColor = "#FFFFFF",
                    )
                    BotAvatarView(
                        prefs = hostAvatar,
                        stateKey = "idle",
                        // 静态渲染：主机胶囊长期驻留，绝不能开 animated（那会常驻逐帧循环 + 每帧重组）
                        animated = false,
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape),
                    )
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MoreSessionsRow(
    expanded: Boolean,
    foldedCount: Int,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 10.dp, bottom = 2.dp)
            .clip(RoundedCornerShape(11.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 11.dp, vertical = 7.dp),
    ) {
        Icon(
            imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
            contentDescription = if (expanded) "收起较早会话" else "展开较早会话",
            tint = TextGray.copy(alpha = 0.8f),
            modifier = Modifier.size(15.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = if (expanded) "收起较早会话" else "还有 $foldedCount 个较早会话",
            color = TextGray.copy(alpha = 0.9f),
            fontSize = 12.5.sp,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderHeader(
    folderId: String,
    name: String,
    count: Int,
    expanded: Boolean,
    isSpecialGroup: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
    onQuickNewSession: (() -> Unit)? = null,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(11.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = if (!isSpecialGroup) onLongClick else null,
            )
            .padding(horizontal = 7.dp, vertical = 7.dp),
    ) {
        Icon(
            imageVector = when (folderId) {
                "pinned" -> Icons.Filled.PushPin
                "archived" -> Icons.Filled.Archive
                else -> if (expanded) Icons.Filled.FolderOpen else Icons.Filled.Folder
            },
            contentDescription = null,
            tint = when (folderId) {
                "pinned" -> Color(0xFFF59E0B)
                "archived" -> TextGray.copy(alpha = 0.72f)
                else -> LinkBlue.copy(alpha = 0.88f)
            },
            modifier = Modifier.size(17.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = name,
            color = if (isSpecialGroup) TextGray else TextWhite.copy(alpha = 0.92f),
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (onQuickNewSession != null) {
            IconButton(
                onClick = onQuickNewSession,
                modifier = Modifier.size(26.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Add,
                    contentDescription = "在工作区新建会话",
                    tint = TextGray,
                    modifier = Modifier.size(15.dp),
                )
            }
        }
        Spacer(modifier = Modifier.width(5.dp))
        Text("$count", color = TextGray.copy(alpha = 0.78f), fontSize = 12.sp)
        Spacer(modifier = Modifier.width(3.dp))
        Icon(
            imageVector = if (expanded) Icons.Filled.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = if (expanded) "折叠" else "展开",
            tint = TextGray.copy(alpha = 0.75f),
            modifier = Modifier.size(17.dp),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SessionRow(
    item: ReplicaSession,
    isActive: Boolean,
    isSwitching: Boolean = false,
    nowMsState: State<Long>? = null,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val bgColor = when {
        isActive -> SessionActiveGray
        item.pinned -> BubbleGray.copy(alpha = 0.65f)
        else -> Color.Transparent
    }
    val statusDotColor: Color? = when (item.statusKind) {
        com.dsh.remote.gateway.LiveSession.SessionStatusKind.RUNNING -> Color(0xFF3B82F6)
        com.dsh.remote.gateway.LiveSession.SessionStatusKind.WAITING_INPUT -> Color(0xFFF59E0B)
        com.dsh.remote.gateway.LiveSession.SessionStatusKind.ERROR -> Color(0xFFEF4444)
        com.dsh.remote.gateway.LiveSession.SessionStatusKind.UNREAD_DONE -> Color(0xFF22C55E)
        com.dsh.remote.gateway.LiveSession.SessionStatusKind.IDLE -> null
    }
    val waitingLabel = item.waitingLabel?.takeIf {
        item.statusKind == com.dsh.remote.gateway.LiveSession.SessionStatusKind.WAITING_INPUT && it.isNotBlank()
    }
    val trailingColor = when (item.statusKind) {
        com.dsh.remote.gateway.LiveSession.SessionStatusKind.WAITING_INPUT -> Color(0xFFF59E0B)
        com.dsh.remote.gateway.LiveSession.SessionStatusKind.RUNNING -> Color(0xFF3B82F6)
        com.dsh.remote.gateway.LiveSession.SessionStatusKind.ERROR -> Color(0xFFEF4444)
        else -> TextGray.copy(alpha = 0.85f)
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(11.dp))
            .background(bgColor)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 11.dp, vertical = 9.5.dp),
    ) {
        if (statusDotColor != null) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(statusDotColor),
            )
            Spacer(modifier = Modifier.width(8.dp))
        }
        Text(
            text = item.title,
            color = if (isActive) TextWhite else TextWhite.copy(alpha = 0.9f),
            fontSize = 15.sp,
            fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (isSwitching) {
            Spacer(modifier = Modifier.width(7.dp))
            CircularProgressIndicator(
                modifier = Modifier.size(14.5.dp),
                strokeWidth = 2.dp,
                color = LinkBlue,
            )
        }
        // 时间文本下沉到叶子节点：30s tick 只更新这一小块，不重组整行/整个侧栏。
        SessionTrailingText(
            endedAt = item.endedAt,
            waitingLabel = waitingLabel,
            color = trailingColor,
            nowMsState = nowMsState,
        )
        if (item.pinned) {
            Spacer(modifier = Modifier.width(6.dp))
            Icon(
                imageVector = Icons.Filled.PushPin,
                contentDescription = "已置顶",
                tint = Color(0xFFF59E0B).copy(alpha = 0.85f),
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

/** 会话行尾的相对时间 / 等待标签：唯一读取 30s tick State 的叶子节点。 */
@Composable
private fun SessionTrailingText(
    endedAt: Long,
    waitingLabel: String?,
    color: Color,
    nowMsState: State<Long>?,
) {
    val defaultNow = remember { mutableStateOf(System.currentTimeMillis()) }
    val text = if (!waitingLabel.isNullOrBlank()) {
        waitingLabel
    } else {
        formatRelativeTimeZh(endedAt, (nowMsState ?: defaultNow).value)
    }
    if (text.isNotBlank()) {
        Spacer(modifier = Modifier.width(7.dp))
        Text(text = text, color = color, fontSize = 12.sp, maxLines = 1)
    }
}

@Composable
private fun SessionActionCardDialog(
    session: ReplicaSession,
    onDismiss: () -> Unit,
    onTogglePin: () -> Unit,
    onRename: () -> Unit,
    onFork: () -> Unit,
    onCopyId: () -> Unit,
    onArchive: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = SurfaceWhite,
            border = BorderStroke(1.dp, BorderLight.copy(alpha = 0.7f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text(
                    text = session.title,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextWhite,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (session.cwd.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = session.cwd,
                        fontSize = 11.sp,
                        color = TextGray,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(10.dp))
                HorizontalDivider(color = BorderLight.copy(alpha = 0.5f))
                Spacer(Modifier.height(6.dp))
                ActionCardItem(
                    icon = Icons.Filled.PushPin,
                    label = if (session.pinned) "取消置顶" else "置顶会话",
                    onClick = onTogglePin,
                )
                ActionCardItem(
                    icon = Icons.Filled.Edit,
                    label = "重命名会话",
                    onClick = onRename,
                )
                ActionCardItem(
                    icon = Icons.Filled.CallSplit,
                    label = "分叉分支会话 (Fork)",
                    onClick = onFork,
                )
                ActionCardItem(
                    icon = Icons.Filled.ContentCopy,
                    label = "复制 Session ID",
                    onClick = onCopyId,
                )
                ActionCardItem(
                    icon = if (session.archived) Icons.Filled.Unarchive else Icons.Filled.Archive,
                    label = if (session.archived) "取消归档" else "归档会话",
                    tint = if (session.archived) LinkBlue else Color(0xFFF59E0B),
                    onClick = onArchive,
                )
            }
        }
    }
}

@Composable
private fun WorkspaceActionCardDialog(
    folder: ReplicaFolder,
    activeSessionCount: Int,
    onDismiss: () -> Unit,
    onNewSession: () -> Unit,
    onRename: () -> Unit,
    onArchiveAll: () -> Unit,
    onDelete: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = SurfaceWhite,
            border = BorderStroke(1.dp, BorderLight.copy(alpha = 0.7f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.FolderOpen, contentDescription = null, tint = LinkBlue, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = folder.name,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = TextWhite,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (folder.cwd.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = folder.cwd,
                        fontSize = 11.sp,
                        color = TextGray,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(10.dp))
                HorizontalDivider(color = BorderLight.copy(alpha = 0.5f))
                Spacer(Modifier.height(6.dp))
                if (folder.cwd.isNotBlank()) {
                    ActionCardItem(
                        icon = Icons.Filled.Add,
                        label = "在此工作区新建会话",
                        tint = LinkBlue,
                        onClick = onNewSession,
                    )
                }
                ActionCardItem(
                    icon = Icons.Filled.Edit,
                    label = "编辑工作区名称",
                    onClick = onRename,
                )
                ActionCardItem(
                    icon = Icons.Filled.Archive,
                    label = if (activeSessionCount > 0) "一键归档工作区会话 ($activeSessionCount)" else "一键归档工作区会话",
                    tint = Color(0xFFF59E0B),
                    onClick = onArchiveAll,
                )
                ActionCardItem(
                    icon = Icons.Filled.DeleteOutline,
                    label = "删除工作区",
                    tint = Color(0xFFEF4444),
                    onClick = onDelete,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BotSidebarRow(
    bot: com.dsh.remote.gateway.BotModeModels.BotInfo,
    screen: com.dsh.remote.gateway.BotModeModels.BotScreenStatus?,
    isActive: Boolean,
    isSwitching: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val bgColor = if (isActive) SessionActiveGray else Color.Transparent
    val avatarColor = parseBotColor(bot.color)
    val preview = when {
        bot.lastError.isNotBlank() -> "错误：${bot.lastError.trim()}"
        else -> com.dsh.remote.ui.md.InjectedContext.strip(bot.lastReply).trim()
            .ifBlank { bot.role.trim().ifBlank { "暂无消息" } }
    }
    val previewColor = if (bot.lastError.isNotBlank()) Color(0xFFEF4444) else TextGray
    val scrDotColor = when {
        screen == null || !screen.isRunning -> null
        screen.isFrozen -> Color(0xFF60A5FA)
        screen.needsHuman -> Color(0xFFF59E0B)
        else -> Color(0xFF22C55E)
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 3.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(bgColor)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(36.dp),
        ) {
            BotAvatarView(
                prefs = bot.effectiveAvatarPrefs(),
                stateKey = if (bot.running) "working" else "idle",
                animated = false,
                modifier = Modifier.size(36.dp),
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = bot.name,
                    color = if (isActive) TextWhite else TextWhite.copy(alpha = 0.92f),
                    fontSize = 14.5.sp,
                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (bot.role.isNotBlank()) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = bot.role,
                        color = LinkBlue.copy(alpha = 0.85f),
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = preview,
                color = previewColor,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (isSwitching) {
            Spacer(Modifier.width(6.dp))
            CircularProgressIndicator(
                modifier = Modifier.size(14.dp),
                strokeWidth = 2.dp,
                color = LinkBlue,
            )
        }
        if (bot.running) {
            Spacer(Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF3B82F6)),
            )
        }
        if (scrDotColor != null) {
            Spacer(Modifier.width(5.dp))
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(scrDotColor),
            )
        }
    }
}

@Composable
internal fun ActionCardItem(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color = TextWhite,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = Color.Transparent,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(10.dp))
            Text(label, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = tint)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RoomSidebarRow(
    room: com.dsh.remote.gateway.BotModeModels.BotRoomInfo,
    isActive: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val bgColor = if (isActive) SessionActiveGray else Color.Transparent
    val avatarColor = parseBotColor(room.color)
    val lastMsg = room.transcript.lastOrNull()?.let { msg ->
        val speaker = msg.botName.ifBlank { if (msg.kind == "user") "我" else "系统" }
        "$speaker: ${com.dsh.remote.ui.md.InjectedContext.strip(msg.text).trim()}"
    }
    val memberSummary = room.members.joinToString("、") { it.name }.ifBlank { "${room.memberIds.size} 位成员" }
    val preview = lastMsg ?: room.purpose.trim().ifBlank { memberSummary }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 3.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(bgColor)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(avatarColor.copy(alpha = 0.22f))
                .border(1.dp, avatarColor.copy(alpha = 0.65f), RoundedCornerShape(10.dp)),
        ) {
            Text(
                text = room.name.take(1).uppercase(),
                color = avatarColor,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = room.name,
                    color = if (isActive) TextWhite else TextWhite.copy(alpha = 0.92f),
                    fontSize = 14.5.sp,
                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "${room.memberIds.size}人",
                    color = TextGray,
                    fontSize = 11.sp,
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = preview,
                color = TextGray,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (room.running) {
            Spacer(Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF3B82F6)),
            )
        } else if (room.needsYou) {
            Spacer(Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(Color(0xFFF59E0B)),
            )
        }
    }
}

@Composable
private fun RoomActionCardDialog(
    room: com.dsh.remote.gateway.BotModeModels.BotRoomInfo,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = SurfaceWhite,
            border = BorderStroke(1.dp, BorderLight.copy(alpha = 0.6f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text(room.name, color = TextWhite, fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold)
                Text("${room.memberIds.size} 位 BOT 成员 · 模式 ${room.mode}", color = TextGray, fontSize = 12.sp)
                Spacer(Modifier.height(10.dp))
                ActionCardItem(icon = Icons.Filled.Edit, label = "编辑群聊设置", onClick = onEdit)
                ActionCardItem(
                    icon = Icons.Filled.DeleteOutline,
                    label = "删除群聊",
                    tint = Color(0xFFEF4444),
                    onClick = onDelete,
                )
            }
        }
    }
}

@Composable
private fun RoomEditorDialog(
    initialRoom: com.dsh.remote.gateway.BotModeModels.BotRoomInfo?,
    bots: List<com.dsh.remote.gateway.BotModeModels.BotInfo>,
    onSave: (String?, com.dsh.remote.gateway.BotModeModels.BotRoomDraft) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember(initialRoom) { mutableStateOf(initialRoom?.name.orEmpty()) }
    var purpose by remember(initialRoom) { mutableStateOf(initialRoom?.purpose.orEmpty()) }
    var mode by remember(initialRoom) { mutableStateOf(initialRoom?.mode ?: "auto") }
    var selectedIds by remember(initialRoom) {
        mutableStateOf(
            initialRoom?.memberIds?.toSet()
                ?: bots.take(2).map { it.id }.toSet(),
        )
    }
    var leadBotId by remember(initialRoom) {
        mutableStateOf(
            initialRoom?.leadBotId?.takeIf { it.isNotBlank() }
                ?: initialRoom?.memberIds?.firstOrNull()
                ?: bots.firstOrNull()?.id.orEmpty(),
        )
    }
    val selectedMembers = remember(bots, selectedIds) { bots.filter { it.id in selectedIds } }
    if (mode == "lead" && selectedMembers.isNotEmpty() && selectedMembers.none { it.id == leadBotId }) {
        leadBotId = selectedMembers.first().id
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SurfaceWhite,
        titleContentColor = TextWhite,
        textContentColor = TextWhite,
        title = {
            Text(
                text = if (initialRoom == null) "新建 BOT 群聊" else "编辑群聊「${initialRoom.name}」",
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    label = { Text("群聊名称", fontSize = 12.sp) },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = purpose,
                    onValueChange = { purpose = it },
                    minLines = 2,
                    label = { Text("协作目标 / 群简介（可选）", fontSize = 12.sp) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("发言模式", color = TextGray, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("auto" to "智能调度", "everyone" to "全员回复", "lead" to "主控协调").forEach { (m, label) ->
                        val active = mode == m
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = if (active) LinkBlue.copy(alpha = 0.18f) else ChipBg,
                            border = BorderStroke(1.dp, if (active) LinkBlue else BorderLight),
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable { mode = m },
                        ) {
                            Text(
                                text = label,
                                color = if (active) LinkBlue else TextWhite,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
                Text("选择成员 BOT (${selectedIds.size}，至少 2 位)", color = TextGray, fontSize = 12.sp)
                bots.forEach { b ->
                    val checked = b.id in selectedIds
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                selectedIds = if (checked) selectedIds - b.id else selectedIds + b.id
                            }
                            .padding(vertical = 4.dp, horizontal = 4.dp),
                    ) {
                        androidx.compose.material3.Checkbox(
                            checked = checked,
                            onCheckedChange = {
                                selectedIds = if (checked) selectedIds - b.id else selectedIds + b.id
                            },
                        )
                        Text(b.name, color = TextWhite, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        if (b.role.isNotBlank()) {
                            Text(b.role, color = TextGray, fontSize = 11.sp)
                        }
                    }
                }
                if (mode == "lead" && selectedMembers.isNotEmpty()) {
                    Text("主控 BOT", color = TextGray, fontSize = 12.sp)
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                    ) {
                        selectedMembers.forEach { member ->
                            val isLead = member.id == leadBotId
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = if (isLead) LinkBlue.copy(alpha = 0.18f) else ChipBg,
                                border = BorderStroke(1.dp, if (isLead) LinkBlue else BorderLight),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable { leadBotId = member.id },
                            ) {
                                Text(
                                    text = member.name,
                                    color = if (isLead) LinkBlue else TextWhite,
                                    fontSize = 12.sp,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && selectedIds.size >= 2,
                onClick = {
                    val effectiveLead = if (mode == "lead") {
                        leadBotId.takeIf { it in selectedIds } ?: selectedIds.firstOrNull().orEmpty()
                    } else ""
                    onSave(
                        initialRoom?.id,
                        com.dsh.remote.gateway.BotModeModels.BotRoomDraft(
                            name = name.trim(),
                            memberIds = selectedIds.toList(),
                            mode = mode,
                            leadBotId = effectiveLead,
                            purpose = purpose.trim(),
                            notes = initialRoom?.notes.orEmpty(),
                            workDir = initialRoom?.workDir.orEmpty(),
                            color = initialRoom?.color ?: "#d97706",
                        ),
                    )
                },
            ) {
                Text("保存", color = if (name.isNotBlank() && selectedIds.size >= 2) LinkBlue else TextGray, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = TextGray) }
        },
    )
}

/**
 * 左侧边栏顶部重塑栏：
 * - 左侧：带平滑滑动指示块的双段模式切换器（标准/预设 <-> BOT），文案精简不截断、零宽度跳动
 * - 右侧：固定 42dp 同圆角主新建按钮（标准模式「新建会话」浅蓝通透态 <-> BOT 模式「新建 BOT」实心主色态）
 */
@Composable
private fun SidebarTopHeaderBar(
    isBotMode: Boolean,
    activePresetShortLabel: String,
    botAvatarPrefs: BotAvatarPrefs,
    onSelectStandard: () -> Unit,
    onSelectBot: () -> Unit,
    onNewSession: () -> Unit,
    onCreateBot: () -> Unit,
) {
    val actionBg by animateColorAsState(
        targetValue = if (isBotMode) LinkBlue else LinkBlue.copy(alpha = 0.13f),
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "sidebarHeaderActionBg",
    )
    val actionBorder by animateColorAsState(
        targetValue = if (isBotMode) LinkBlue else LinkBlue.copy(alpha = 0.35f),
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "sidebarHeaderActionBorder",
    )
    val sliderBg by animateColorAsState(
        targetValue = if (isBotMode) LinkBlue else SurfaceWhite,
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "sidebarModeSliderBg",
    )

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        // 左侧：等宽双段滑动模式切换胶囊
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = BubbleGray,
            border = BorderStroke(1.dp, BorderLight.copy(alpha = 0.6f)),
            modifier = Modifier
                .weight(1f)
                .height(42.dp),
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(3.dp),
            ) {
                val segWidth = maxWidth / 2f
                val sliderOffset by animateDpAsState(
                    targetValue = if (isBotMode) segWidth else 0.dp,
                    animationSpec = tween(220, easing = FastOutSlowInEasing),
                    label = "sidebarModeSliderOffset",
                )

                // 平滑左右移动的高亮滑块
                Surface(
                    shape = RoundedCornerShape(11.dp),
                    color = sliderBg,
                    border = if (!isBotMode) BorderStroke(1.dp, BorderLight.copy(alpha = 0.78f)) else null,
                    shadowElevation = if (!isBotMode && DshTheme.isLight) 1.dp else 0.dp,
                    modifier = Modifier
                        .offset(x = sliderOffset)
                        .width(segWidth)
                        .fillMaxHeight(),
                ) {}

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    // 左段：标准模式（已选中时点击弹出预设选择器）
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(11.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = onSelectStandard,
                            )
                            .padding(horizontal = 6.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Hub,
                                contentDescription = "标准模式",
                                tint = if (!isBotMode) LinkBlue else TextGray,
                                modifier = Modifier.size(14.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = if (!isBotMode) activePresetShortLabel else "标准",
                                color = if (!isBotMode) TextWhite else TextGray,
                                fontSize = 12.5.sp,
                                fontWeight = if (!isBotMode) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (!isBotMode) {
                                Spacer(Modifier.width(1.dp))
                                Icon(
                                    imageVector = Icons.Filled.KeyboardArrowDown,
                                    contentDescription = "切换预设",
                                    tint = TextGray,
                                    modifier = Modifier.size(13.dp),
                                )
                            }
                        }
                    }

                    // 右段：BOT 模式
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(11.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = onSelectBot,
                            )
                            .padding(horizontal = 6.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            // 用内置 bot 形象替代原 SVG 机器人图标（同一形象模块顶部展示的渲染器）。
                            // 非 BOT 模式时降透明度作弱化，选中时全彩显示。
                            Box(
                                modifier = Modifier
                                    .size(18.dp)
                                    .graphicsLayer { alpha = if (isBotMode) 1f else 0.55f },
                            ) {
                                BotAvatarView(
                                    prefs = botAvatarPrefs,
                                    stateKey = "idle",
                                    animated = false,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "BOT",
                                color = if (isBotMode) Color.White else TextGray,
                                fontSize = 12.5.sp,
                                fontWeight = if (isBotMode) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        // 右侧：固定 42dp 同圆角主操作按钮（标准模式：新建会话 / BOT 模式：新建 BOT）
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = actionBg,
            border = BorderStroke(1.dp, actionBorder),
            modifier = Modifier
                .size(42.dp)
                .clip(RoundedCornerShape(14.dp))
                .clickable {
                    if (isBotMode) onCreateBot() else onNewSession()
                },
        ) {
            Box(contentAlignment = Alignment.Center) {
                AnimatedContent(
                    targetState = isBotMode,
                    transitionSpec = {
                        (fadeIn(tween(180)) + scaleIn(initialScale = 0.85f, animationSpec = tween(180)))
                            .togetherWith(fadeOut(tween(140)) + scaleOut(targetScale = 0.85f, animationSpec = tween(140)))
                    },
                    label = "sidebarHeaderNewActionIcon",
                ) { botMode ->
                    Icon(
                        imageVector = Icons.Filled.Add,
                        contentDescription = if (botMode) "新建 BOT" else "新建会话",
                        tint = if (botMode) Color.White else LinkBlue,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}
