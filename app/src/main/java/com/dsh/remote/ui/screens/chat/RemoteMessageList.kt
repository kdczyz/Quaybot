package com.dsh.remote.ui.screens.chat

import com.dsh.remote.gateway.CommandResultText
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import com.dsh.remote.ui.md.LocalDshCodeFontSizeSp
import com.dsh.remote.ui.md.LocalDshFontFamily
import com.dsh.remote.ui.md.LocalDshLetterSpacingSp
import com.dsh.remote.ui.md.LocalDshLineHeightMult
import com.dsh.remote.ui.md.LocalDshTextFontSizeSp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dsh.remote.gateway.ChatTranscript
import com.dsh.remote.gateway.DshCards
import com.dsh.remote.gateway.DshDeliverables
import com.dsh.remote.gateway.LiveSession
import com.dsh.remote.gateway.MessageAttachment
import com.dsh.remote.gateway.VaultClient
import com.dsh.remote.ui.md.MarkdownBody
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * DSH 官方对话页消息渲染（对齐 `dsh-client-ui-chat`）：
 * - 用户消息：右对齐柔和蓝气泡，带图片/文件附件徽章
 * - 过程组（思考 + 工具调用 + 上下文注入）：按 DSH 规则自动折叠归类（如「执行了命令」「执行了命令并修改了文件」「已搜索网页」），点击展开逐条明细
 * - 助手回复：无气泡全宽 Markdown 正文，流式期间纯文本零正则卡顿，落定后完整渲染标题/行内代码/代码块/表格/链接
 * - 实时运行状态：「深度求索中，用时 X秒 ···」按秒刷新
 * - 交互卡片：任务清单 todos + 提问卡 / 计划审查 / 行动卡 / 工具审批卡
 */
@Composable
internal fun RemoteMessageList(
    live: LiveSession,
    listState: LazyListState,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    light: Boolean = false,
    cards: List<DshCards.Card> = emptyList(),
    todos: List<DshCards.Todo> = emptyList(),
    approvals: List<LiveSession.PendingApproval> = emptyList(),
    onCardAnswer: (String, List<DshCards.AnswerItem>) -> Unit = { _, _ -> },
    onCardAct: (String, String) -> Unit = { _, _ -> },
    onApprovalRespond: (String, Boolean) -> Unit = { _, _ -> },
    onVisibleAnchorChanged: (turn: Int, seq: Int) -> Unit = { _, _ -> },
    workspaces: List<Pair<String, String>> = emptyList(),
    agentPresets: List<LiveSession.AgentPresetItem> = emptyList(),
    selectedPresetId: String = "standard",
    onSelectWorkspace: ((String) -> Unit)? = null,
    onSelectPreset: ((String) -> Unit)? = null,
    hostDirectoryListing: LiveSession.HostDirectoryListing? = null,
    hostDirectoryLoading: Boolean = false,
    hostDirectoryError: String? = null,
    onBrowseHostDirectory: (String?) -> Unit = {},
    onCreateHostDirectory: (parentPath: String, name: String) -> Unit = { _, _ -> },
    sidebarMoving: Boolean = com.dsh.remote.ui.screens.LocalSidebarMoving.current,
    isBotMode: Boolean = false,
    /** 密码箱卡片用的网关句柄；群聊与 1:1 两条渲染路径共用。 */
    vaultRpc: com.dsh.remote.net.DshRpc? = null,
    activeBot: com.dsh.remote.gateway.BotModeModels.BotInfo? = null,
    activeRoom: com.dsh.remote.gateway.BotModeModels.BotRoomInfo? = null,
    /** 全部 BOT 名单：群聊消息按 botId 回查形象与名字（成员快照缺头像 / 改名时兜底）。 */
    roomBots: List<com.dsh.remote.gateway.BotModeModels.BotInfo> = emptyList(),
    botScreenHelps: List<com.dsh.remote.gateway.BotModeModels.BotScreenHelp> = emptyList(),
    botApprovals: List<com.dsh.remote.gateway.BotModeModels.BotApproval> = emptyList(),
    botQuestions: List<com.dsh.remote.gateway.BotModeModels.BotQuestion> = emptyList(),
    onDecideBotScreenHelp: (helpId: String, decision: String, note: String) -> Unit = { _, _, _ -> },
    onDecideBotApproval: (approvalId: String, decision: String) -> Unit = { _, _ -> },
    onDecideBotQuestion: (questionId: String, answers: kotlinx.serialization.json.JsonObject) -> Unit = { _, _ -> },
    onOpenVirtualScreenTakeover: (botId: String) -> Unit = {},
    onControlRoom: (roomId: String, action: String) -> Unit = { _, _ -> },
    downloadDeliverableBytes: (suspend (String) -> Result<ByteArray>)? = null,
    botArtifacts: List<com.dsh.remote.gateway.BotModeModels.BotArtifact> = emptyList(),
    botArtifactsLoading: Boolean = false,
    botArtifactsError: String? = null,
    botArtifactBusyId: String? = null,
    onRefreshBotArtifacts: (botId: String?, roomId: String?) -> Unit = { _, _ -> },
    onDownloadBotArtifact: (com.dsh.remote.gateway.BotModeModels.BotArtifact) -> Unit = {},
    onLoadBotArtifactPreview: suspend (artifactId: String, botId: String?) -> Result<com.dsh.remote.gateway.BotModeModels.DownloadedArtifact> = { _, _ ->
        Result.failure(IllegalStateException("未连接网关"))
    },
    onDownloadBotArtifactsBundle: (ids: List<String>, botId: String?, roomId: String?, filename: String) -> Unit = { _, _, _, _ -> },
    onPickUploadBotArtifact: (botId: String, roomId: String?) -> Unit = { _, _ -> },
    onDeleteBotArtifact: (artifactId: String, botId: String?) -> Unit = { _, _ -> },
    /** 产物 / 交付文件下载任务状态（进度与完成态），产物面板、交付卡与预览抽屉共享。 */
    downloadTasks: Map<String, com.dsh.remote.download.DownloadTaskState> = emptyMap(),
    /** 下载完成后点击「打开」的回调，key 与 downloadTasks 的 key 一致。 */
    onOpenDownloaded: (String) -> Unit = {},
    /** 交付文件下载入口（由 ViewModel 驱动，带进度与通知）。 */
    onDownloadPresentedFile: ((DshDeliverables.PresentedFile) -> Unit)? = null,
) {
    val uiPrefs = DshTheme.prefs
    val textSp = DshTheme.textFontSizeSp
    val codeSp = DshTheme.codeFontSizeSp
    val fontFam = DshTheme.fontFamily
    val letterSp = DshTheme.letterSpacingSp
    val lineMult = DshTheme.lineHeightMultiplier
    val scheme = if (light) {
        lightColorScheme(
            primary = LinkBlue,
            onSurface = TextWhite,
            onSurfaceVariant = TextGray,
            surface = SurfaceWhite,
            surfaceVariant = ChipBg,
            outlineVariant = BorderLight,
        )
    } else {
        darkColorScheme(
            primary = LinkBlue,
            onSurface = TextWhite,
            onSurfaceVariant = TextGray,
            surface = SurfaceWhite,
            surfaceVariant = ChipBg,
            outlineVariant = BorderLight,
        )
    }
    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(
            LocalContentColor provides TextWhite,
            LocalDshTextFontSizeSp provides textSp,
            LocalDshCodeFontSizeSp provides codeSp,
            LocalDshFontFamily provides fontFam,
            LocalDshLetterSpacingSp provides letterSp,
            LocalDshLineHeightMult provides lineMult,
        ) {
            RemoteMessageListContent(
                live = live,
                listState = listState,
                modifier = modifier,
                contentPadding = contentPadding,
                light = light,
                transcriptView = uiPrefs.transcriptView,
                collapseTiming = uiPrefs.collapseTiming,
                foldedReplies = uiPrefs.foldedReplies,
                cards = cards,
                todos = todos,
                approvals = approvals,
                onCardAnswer = onCardAnswer,
                onCardAct = onCardAct,
                onApprovalRespond = onApprovalRespond,
                onVisibleAnchorChanged = onVisibleAnchorChanged,
                workspaces = workspaces,
                agentPresets = agentPresets,
                selectedPresetId = selectedPresetId,
                onSelectWorkspace = onSelectWorkspace,
                onSelectPreset = onSelectPreset,
                hostDirectoryListing = hostDirectoryListing,
                hostDirectoryLoading = hostDirectoryLoading,
                hostDirectoryError = hostDirectoryError,
                onBrowseHostDirectory = onBrowseHostDirectory,
                onCreateHostDirectory = onCreateHostDirectory,
                sidebarMoving = sidebarMoving,
                isBotMode = isBotMode,
                vaultRpc = live.rpc,
                activeBot = activeBot,
                activeRoom = activeRoom,
                roomBots = roomBots,
                botScreenHelps = botScreenHelps,
                botApprovals = botApprovals,
                botQuestions = botQuestions,
                onDecideBotScreenHelp = onDecideBotScreenHelp,
                onDecideBotApproval = onDecideBotApproval,
                onDecideBotQuestion = onDecideBotQuestion,
                onOpenVirtualScreenTakeover = onOpenVirtualScreenTakeover,
                onControlRoom = onControlRoom,
                downloadDeliverableBytes = downloadDeliverableBytes,
                botArtifacts = botArtifacts,
                botArtifactsLoading = botArtifactsLoading,
                botArtifactsError = botArtifactsError,
                botArtifactBusyId = botArtifactBusyId,
                onRefreshBotArtifacts = onRefreshBotArtifacts,
                onDownloadBotArtifact = onDownloadBotArtifact,
                onLoadBotArtifactPreview = onLoadBotArtifactPreview,
                onDownloadBotArtifactsBundle = onDownloadBotArtifactsBundle,
                onPickUploadBotArtifact = onPickUploadBotArtifact,
                onDeleteBotArtifact = onDeleteBotArtifact,
                downloadTasks = downloadTasks,
                onOpenDownloaded = onOpenDownloaded,
                onDownloadPresentedFile = onDownloadPresentedFile,
            )
        }
    }
}

@Composable
private fun RemoteMessageListContent(
    live: LiveSession,
    listState: LazyListState,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    light: Boolean = false,
    transcriptView: String = "detailed",
    collapseTiming: String = "completion",
    foldedReplies: String = "all",
    cards: List<DshCards.Card> = emptyList(),
    todos: List<DshCards.Todo> = emptyList(),
    approvals: List<LiveSession.PendingApproval> = emptyList(),
    onCardAnswer: (String, List<DshCards.AnswerItem>) -> Unit = { _, _ -> },
    onCardAct: (String, String) -> Unit = { _, _ -> },
    onApprovalRespond: (String, Boolean) -> Unit = { _, _ -> },
    onVisibleAnchorChanged: (turn: Int, seq: Int) -> Unit = { _, _ -> },
    workspaces: List<Pair<String, String>> = emptyList(),
    agentPresets: List<LiveSession.AgentPresetItem> = emptyList(),
    selectedPresetId: String = "standard",
    onSelectWorkspace: ((String) -> Unit)? = null,
    onSelectPreset: ((String) -> Unit)? = null,
    hostDirectoryListing: LiveSession.HostDirectoryListing? = null,
    hostDirectoryLoading: Boolean = false,
    hostDirectoryError: String? = null,
    onBrowseHostDirectory: (String?) -> Unit = {},
    onCreateHostDirectory: (parentPath: String, name: String) -> Unit = { _, _ -> },
    sidebarMoving: Boolean = com.dsh.remote.ui.screens.LocalSidebarMoving.current,
    isBotMode: Boolean = false,
    /** 密码箱卡片用的网关句柄；群聊与 1:1 两条渲染路径共用。 */
    vaultRpc: com.dsh.remote.net.DshRpc? = null,
    activeBot: com.dsh.remote.gateway.BotModeModels.BotInfo? = null,
    activeRoom: com.dsh.remote.gateway.BotModeModels.BotRoomInfo? = null,
    /** 全部 BOT 名单：群聊消息按 botId 回查形象与名字（成员快照缺头像 / 改名时兜底）。 */
    roomBots: List<com.dsh.remote.gateway.BotModeModels.BotInfo> = emptyList(),
    botScreenHelps: List<com.dsh.remote.gateway.BotModeModels.BotScreenHelp> = emptyList(),
    botApprovals: List<com.dsh.remote.gateway.BotModeModels.BotApproval> = emptyList(),
    botQuestions: List<com.dsh.remote.gateway.BotModeModels.BotQuestion> = emptyList(),
    onDecideBotScreenHelp: (helpId: String, decision: String, note: String) -> Unit = { _, _, _ -> },
    onDecideBotApproval: (approvalId: String, decision: String) -> Unit = { _, _ -> },
    onDecideBotQuestion: (questionId: String, answers: kotlinx.serialization.json.JsonObject) -> Unit = { _, _ -> },
    onOpenVirtualScreenTakeover: (botId: String) -> Unit = {},
    onControlRoom: (roomId: String, action: String) -> Unit = { _, _ -> },
    downloadDeliverableBytes: (suspend (String) -> Result<ByteArray>)? = null,
    botArtifacts: List<com.dsh.remote.gateway.BotModeModels.BotArtifact> = emptyList(),
    botArtifactsLoading: Boolean = false,
    botArtifactsError: String? = null,
    botArtifactBusyId: String? = null,
    onRefreshBotArtifacts: (botId: String?, roomId: String?) -> Unit = { _, _ -> },
    onDownloadBotArtifact: (com.dsh.remote.gateway.BotModeModels.BotArtifact) -> Unit = {},
    onLoadBotArtifactPreview: suspend (artifactId: String, botId: String?) -> Result<com.dsh.remote.gateway.BotModeModels.DownloadedArtifact> = { _, _ ->
        Result.failure(IllegalStateException("未连接网关"))
    },
    onDownloadBotArtifactsBundle: (ids: List<String>, botId: String?, roomId: String?, filename: String) -> Unit = { _, _, _, _ -> },
    onPickUploadBotArtifact: (botId: String, roomId: String?) -> Unit = { _, _ -> },
    onDeleteBotArtifact: (artifactId: String, botId: String?) -> Unit = { _, _ -> },
    /** 产物 / 交付文件下载任务状态（进度与完成态），产物面板、交付卡与预览抽屉共享。 */
    downloadTasks: Map<String, com.dsh.remote.download.DownloadTaskState> = emptyMap(),
    /** 下载完成后点击「打开」的回调，key 与 downloadTasks 的 key 一致。 */
    onOpenDownloaded: (String) -> Unit = {},
    /** 交付文件下载入口（由 ViewModel 驱动，带进度与通知）。 */
    onDownloadPresentedFile: ((DshDeliverables.PresentedFile) -> Unit)? = null,
) {
    val rawItems by live.itemsFlow.collectAsState()
    var frozenItems by remember(live) { mutableStateOf(rawItems) }
    if (!sidebarMoving) {
        frozenItems = rawItems
    }
    val items = if (sidebarMoving) frozenItems else rawItems
    val running by live.runningFlow.collectAsState()
    val turnStartTime by live.turnStartTimeFlow.collectAsState()
    val activeSessionId by live.sessionIdFlow.collectAsState()
    val deliverablesByTurn by live.deliverablesFlow.collectAsState()
    val changesSummaries by live.changesSummaryFlow.collectAsState()
    val hostDesktop by live.hostDesktopFlow.collectAsState()
    var previewPresented by remember(live, activeSessionId) { mutableStateOf<DshDeliverables.PresentedFile?>(null) }
    var previewDiffTarget by remember(live, activeSessionId) { mutableStateOf<Triple<Int, Int, DshDeliverables.ChangedFile>?>(null) }
    val msgScope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    val effectiveDownloadBytes: suspend (String) -> Result<ByteArray> = remember(live, downloadDeliverableBytes) {
        downloadDeliverableBytes ?: { p -> live.downloadDeliverableBytes(p) }
    }

    if (isBotMode && activeRoom != null) {
        val roomHelps = remember(botScreenHelps, activeRoom.id) {
            botScreenHelps.filter { it.roomId == activeRoom.id || it.botId in activeRoom.memberIds }
        }
        val roomApprovals = remember(botApprovals, activeRoom.id) {
            botApprovals.filter { it.roomId == activeRoom.id }
        }
        val roomQuestions = remember(botQuestions, activeRoom.id) {
            botQuestions.filter { it.roomId == activeRoom.id }
        }
        BotRoomTranscriptView(
            room = activeRoom,
            bots = roomBots,
            helps = roomHelps,
            approvals = roomApprovals,
            questions = roomQuestions,
            light = light,
            contentPadding = contentPadding,
            vaultRpc = live.rpc,
            modifier = modifier,
            onDecideScreenHelp = onDecideBotScreenHelp,
            onDecideApproval = onDecideBotApproval,
            onDecideQuestion = onDecideBotQuestion,
            onOpenVirtualScreenTakeover = onOpenVirtualScreenTakeover,
            onControlRoom = onControlRoom,
            artifacts = botArtifacts,
            artifactsLoading = botArtifactsLoading,
            artifactsError = botArtifactsError,
            artifactBusyId = botArtifactBusyId,
            onRefreshArtifacts = onRefreshBotArtifacts,
            onDownloadArtifact = onDownloadBotArtifact,
            onLoadArtifactPreview = onLoadBotArtifactPreview,
            onDownloadArtifactsBundle = onDownloadBotArtifactsBundle,
            onPickUploadArtifact = onPickUploadBotArtifact,
            onDeleteArtifact = onDeleteBotArtifact,
            downloadTasks = downloadTasks,
            onOpenDownloaded = onOpenDownloaded,
        )
        return
    }

    // Bot 单聊：同一提问/审批同时出现在通用投影与 botmode 控制面，按内容剔除通用侧重复项。
    // botmode 卡是权威通道（与群聊视图一致），无对应物的计划审查/行动卡等原样保留。
    val singleChatBotQuestions = remember(botQuestions, activeBot) {
        if (isBotMode && activeBot != null) {
            botQuestions.filter { it.botId == activeBot.id && it.roomId.isBlank() }
        } else emptyList()
    }
    val singleChatBotApprovals = remember(botApprovals, activeBot) {
        if (isBotMode && activeBot != null) {
            botApprovals.filter { it.botId == activeBot.id && it.roomId.isBlank() }
        } else emptyList()
    }
    val shownCards = remember(cards, singleChatBotQuestions) {
        BotModeCardDedup.dedupCards(cards, singleChatBotQuestions)
    }
    val shownApprovals = remember(approvals, singleChatBotApprovals) {
        BotModeCardDedup.dedupApprovals(approvals, singleChatBotApprovals)
    }

    val flowEntries = remember(items, running, transcriptView, foldedReplies) {
        DshChatModel.buildFlowEntries(items, running, transcriptView, foldedReplies)
    }
    val tailEntryIdxByTurn = remember(flowEntries) {
        val map = LinkedHashMap<Int, Int>()
        flowEntries.forEachIndexed { idx, entry ->
            val turn = when (entry) {
                is DshChatModel.FlowEntry.UserRow -> entry.item.turn
                is DshChatModel.FlowEntry.AssistantRow -> entry.item.turn
                is DshChatModel.FlowEntry.ProcessGroup -> entry.turn
                is DshChatModel.FlowEntry.RetryRow -> entry.item.turn
                is DshChatModel.FlowEntry.CompactionRow -> entry.item.turn
                is DshChatModel.FlowEntry.NoticeRow -> entry.item.turn
            }
            if (turn >= 1) map[turn] = idx
        }
        map
    }
    val turnReferencedImages = remember(flowEntries, deliverablesByTurn, changesSummaries) {
        val assistantByTurn = LinkedHashMap<Int, MutableList<ChatTranscript.ChatItem>>()
        for (entry in flowEntries) {
            if (entry is DshChatModel.FlowEntry.AssistantRow && entry.item.turn >= 1) {
                assistantByTurn.getOrPut(entry.item.turn) { mutableListOf() }.add(entry.item)
            }
        }
        val allTurns = (assistantByTurn.keys + deliverablesByTurn.keys).distinct()
        val result = HashMap<Int, List<TurnImageRef>>()
        for (t in allTurns) {
            val deliv = deliverablesByTurn[t]
            val summary = deliv?.changesSeq?.let { changesSummaries[it] }
            val imgs = extractTurnReferencedImages(
                assistantItems = assistantByTurn[t].orEmpty(),
                deliverables = deliv,
                changesSummary = summary,
            )
            if (imgs.isNotEmpty()) {
                result[t] = imgs
            }
        }
        result
    }
    val latestTurn = remember(flowEntries) {
        flowEntries.maxOfOrNull {
            when (it) {
                is DshChatModel.FlowEntry.UserRow -> it.item.turn
                is DshChatModel.FlowEntry.AssistantRow -> it.item.turn
                is DshChatModel.FlowEntry.ProcessGroup -> it.turn
                else -> 0
            }
        } ?: 0
    }
    val entryKeys = remember(flowEntries) { uniqueKeysFor(flowEntries) { it.key } }
    val approvalKeys = remember(shownApprovals) { uniqueKeysFor(shownApprovals) { "approval#${it.eventId}" } }
    val cardKeys = remember(shownCards) { uniqueKeysFor(shownCards) { "card#${it.callId}#${it.phase}" } }

    val expandedGroups = remember(live, activeSessionId) { mutableStateMapOf<String, Boolean>() }
    val expandedTools = remember(live, activeSessionId) { mutableStateMapOf<String, Boolean>() }
    var autoFollow by remember(live) { mutableStateOf(true) }
    var rememberedCount by remember(live) { mutableIntStateOf(0) }
    // 进会话贴底标记：切换 / 打开会话的那一下，列表状态还停在上一会话的像素位置，
    // 而缓存快照是一次性整段抵达的。若按「新消息柔和滚动」走 animate，用户进会话会先落在
    // 中段、再被缓慢拖到底（长历史会话尤其明显）。标记期间所有贴底滚动一律瞬时完成：
    // 一落到最底部就清掉，恢复与新消息一致的柔和动画。
    var enterJumpPending by remember(live) { mutableStateOf(true) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val bottomThresholdPx = remember(density) { with(density) { ChatBottomThresholdDp.roundToPx() } }

    // 仅在用户主动触摸/惯性滑动期间检测视口是否偏离底边，避免流式单帧暴涨导致误关 autoFollow，
    // 同时用户一旦上滑离开底边即刻关闭 autoFollow，绝不在滑动中和用户手势抢夺控制权。
    LaunchedEffect(listState, bottomThresholdPx) {
        snapshotFlow {
            val scrolling = listState.isScrollInProgress
            val nearBottom = isLazyListNearBottom(listState.layoutInfo, bottomThresholdPx)
            scrolling to nearBottom
        }.collect { (scrolling, nearBottom) ->
            if (scrolling) {
                autoFollow = nearBottom
            } else if (nearBottom && !autoFollow) {
                autoFollow = true
            }
        }
    }

    // 手指真正开始拖动列表（而不是我们自己的 scrollToItem / animateScrollToItem）：
    // 一上手就放弃「进会话瞬时贴底」，之后完全按普通 autoFollow 规则走，
    // 绝不在用户上翻历史时把列表拽回底部。
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { interaction ->
            if (interaction is DragInteraction.Start) enterJumpPending = false
        }
    }

    // 用户上滑到列表顶部且远端仍有更早历史时，静默向前分页补齐（session/page）
    var loadingOlder by remember(live, activeSessionId) { mutableStateOf(false) }
    LaunchedEffect(listState, activeSessionId) {
        snapshotFlow {
            val info = listState.layoutInfo
            val first = info.visibleItemsInfo.firstOrNull()?.index ?: Int.MAX_VALUE
            val total = info.totalItemsCount
            total > 5 && first <= 1
        }.collect { nearTop ->
            if (nearTop && !autoFollow && !loadingOlder && live.transcript.hasMoreHistory) {
                loadingOlder = true
                try {
                    live.loadMoreHistory()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                } finally {
                    loadingOlder = false
                }
            }
        }
    }

    LaunchedEffect(activeSessionId) {
        autoFollow = true
        enterJumpPending = true
        rememberedCount = 0
        // 切会话只标记一次「待贴底」，真正的贴底统一由下方单一协程完成。
        // 旧实现在这里额外 scrollToItem 一次（对变高行是 O(n) 全量 measure），
        // 与下方 while+另两个 effect 抢同一个 MutatorMutex，反复取消、反复重排 → 切会话卡顿。
    }

    val lastOptKey = items.lastOrNull()
        ?.takeIf { it.optimistic && it.kind == ChatTranscript.Kind.User }
        ?.localKey
    LaunchedEffect(lastOptKey) {
        if (lastOptKey != null) autoFollow = true
    }

    val totalRenderCount = flowEntries.size +
        (if (running) 1 else 0) +
        shownCards.size +
        shownApprovals.size +
        // BOT 单聊的求助/审批/提问卡片同样占 LazyColumn 条目，必须计入，
        // 否则贴底判定会漏算它们，过早结束进会话贴底、误判「新增消息」。
        (if (isBotMode && activeBot != null) {
            botScreenHelps.count { it.botId == activeBot.id && it.roomId.isBlank() } +
                botApprovals.count { it.botId == activeBot.id && it.roomId.isBlank() } +
                botQuestions.count { it.botId == activeBot.id && it.roomId.isBlank() }
        } else 0)
    // 统一的贴底调度：一个协程接管「进会话贴底」+「新消息/流式跟随」。
    // 关键修复：切会话不再 while 循环 12 次 scrollToItem（每次都对变高行做 O(n) 全量 measure），
    // 也不再与另外两个 effect 抢 MutatorMutex。改为监听 layoutInfo，布局稳定后只发一次 scroll。
    LaunchedEffect(listState, activeSessionId, bottomThresholdPx) {
        var lastScrolledTotal = -1
        var lastOverflowKey = -1L
        data class ScrollSnap(val total: Int, val nearBottom: Boolean, val scrolling: Boolean, val lastSize: Int)
        snapshotFlow {
            val info = listState.layoutInfo
            val total = info.totalItemsCount
            ScrollSnap(total, isLazyListNearBottom(info, bottomThresholdPx), listState.isScrollInProgress, info.visibleItemsInfo.lastOrNull()?.size ?: 0)
        }.collect { snap ->
            val (total, nearBottom, scrolling, lastSize) = snap
            if (total <= 0 || scrolling) return@collect
            if (enterJumpPending) {
                // 进会话：条目排齐且确实到底才算完成；scrollToItem 只发一次，不循环。
                if (total >= totalRenderCount && nearBottom) {
                    enterJumpPending = false
                    autoFollow = true
                    rememberedCount = totalRenderCount
                    lastScrolledTotal = total
                } else if (lastScrolledTotal != total) {
                    lastScrolledTotal = total
                    safeJumpScroll(listState, total - 1, animate = false)
                }
                return@collect
            }
            if (!autoFollow) return@collect
            when {
                // 新增独立消息：柔和滚动一次（按 total 去重）
                total > rememberedCount && total > 1 && !running -> {
                    rememberedCount = total
                    lastScrolledTotal = total
                    safeJumpScroll(listState, total - 1, animate = true)
                }
                // 流式变高（同一条末项变长）：只补溢出像素，幂等、不占 scroll 互斥锁。
                // 用 (total,lastSize) 去重，避免每个 layoutInfo 抖动都重复 dispatch。
                !nearBottom -> {
                    val overflowKey = total * 1_000_000L + lastSize
                    if (overflowKey != lastOverflowKey && lastScrolledTotal == total) {
                        lastOverflowKey = overflowKey
                        val info = listState.layoutInfo
                        val lastVis = info.visibleItemsInfo.lastOrNull()
                        if (lastVis != null && lastVis.index == total - 1) {
                            val overflow = (lastVis.offset + lastVis.size) - info.viewportEndOffset
                            if (overflow > 0) listState.dispatchRawDelta(overflow.toFloat())
                        }
                    }
                }
                else -> rememberedCount = total
            }
        }
    }

    // 追踪主聊天视口当前停留的消息轮次与 seq，供右侧轨迹侧边栏打开时自动定位（不以 flowEntries 为 key，避免流式每 50ms 重启协程）
    val todosOffset = 0
    val anchorCallback by rememberUpdatedState(onVisibleAnchorChanged)
    val latestFlowEntries by rememberUpdatedState(flowEntries)
    LaunchedEffect(listState, todosOffset, autoFollow) {
        snapshotFlow {
            val entries = latestFlowEntries
            if (entries.isEmpty()) return@snapshotFlow null
            val entry = if (autoFollow) {
                entries.last()
            } else {
                val info = listState.layoutInfo
                val visible = info.visibleItemsInfo
                if (visible.isEmpty()) {
                    entries.last()
                } else {
                    val midY = (info.viewportStartOffset + info.viewportEndOffset) / 2
                    val picked = visible.minByOrNull { item ->
                        val center = item.offset + item.size / 2
                        kotlin.math.abs(center - midY)
                    } ?: visible.first()
                    val flowIdx = (picked.index - todosOffset).coerceIn(0, entries.lastIndex)
                    entries[flowIdx]
                }
            }
            when (entry) {
                is DshChatModel.FlowEntry.UserRow -> entry.item.turn to entry.item.seq
                is DshChatModel.FlowEntry.AssistantRow -> entry.item.turn to entry.item.seq
                is DshChatModel.FlowEntry.ProcessGroup -> {
                    val seq = entry.members.lastOrNull()?.item?.seq
                        ?: entry.members.firstOrNull()?.item?.seq
                        ?: 0
                    entry.turn to seq
                }
                is DshChatModel.FlowEntry.RetryRow -> entry.item.turn to entry.item.seq
                is DshChatModel.FlowEntry.CompactionRow -> entry.item.turn to entry.item.seq
                is DshChatModel.FlowEntry.NoticeRow -> entry.item.turn to entry.item.seq
            }
        }.collect { anchor ->
            if (anchor != null) anchorCallback(anchor.first, anchor.second)
        }
    }

    if (flowEntries.isEmpty() && !running && shownCards.isEmpty() && shownApprovals.isEmpty()) {
        if (isBotMode) {
            BotEmptyHero(
                bot = activeBot,
                modifier = modifier.padding(contentPadding),
            )
        } else {
            DshEmptyHero(
                sessionReady = activeSessionId.isNotBlank(),
                cwd = live.sessionCwd,
                light = light,
                workspaces = workspaces,
                agentPresets = agentPresets,
                selectedPresetId = selectedPresetId,
                onSelectWorkspace = onSelectWorkspace,
                onSelectPreset = onSelectPreset,
                hostDirectoryListing = hostDirectoryListing,
                hostDirectoryLoading = hostDirectoryLoading,
                hostDirectoryError = hostDirectoryError,
                onBrowseHostDirectory = onBrowseHostDirectory,
                onCreateHostDirectory = onCreateHostDirectory,
                modifier = modifier.padding(contentPadding),
            )
        }
        return
    }

    LazyColumn(
        modifier = modifier.padding(horizontal = 14.dp),
        state = listState,
        contentPadding = contentPadding,
    ) {
        itemsIndexed(
            items = flowEntries,
            key = { idx, _ -> entryKeys[idx] },
            contentType = { _, entry -> entry::class.simpleName ?: "row" },
        ) { idx, entry ->
            val entryTurn = when (entry) {
                is DshChatModel.FlowEntry.UserRow -> entry.item.turn
                is DshChatModel.FlowEntry.AssistantRow -> entry.item.turn
                is DshChatModel.FlowEntry.ProcessGroup -> entry.turn
                is DshChatModel.FlowEntry.RetryRow -> entry.item.turn
                is DshChatModel.FlowEntry.CompactionRow -> entry.item.turn
                is DshChatModel.FlowEntry.NoticeRow -> entry.item.turn
            }
            when (entry) {
                is DshChatModel.FlowEntry.UserRow -> {
                    UserBubble(
                        text = entry.item.text,
                        light = light,
                        images = entry.item.images,
                        files = entry.item.files,
                        attachments = entry.item.attachments,
                        loadAttachmentBytes = { live.loadAttachmentImage(it) },
                    )
                    Spacer(Modifier.height(10.dp))
                }
                is DshChatModel.FlowEntry.AssistantRow -> {
                    AssistantReplyView(
                        text = entry.item.text,
                        streaming = entry.item.streaming,
                        interrupted = entry.item.interrupted,
                        assistantImages = entry.item.assistantImages,
                        light = light,
                        vaultRpc = vaultRpc,
                    )
                    Spacer(Modifier.height(10.dp))
                }
                is DshChatModel.FlowEntry.ProcessGroup -> {
                    val defaultOpen = transcriptView == "verbose" ||
                        (collapseTiming == "next-input" && entry.turn > 0 && entry.turn == latestTurn)
                    val curExpanded = expandedGroups[entry.key] ?: defaultOpen
                    DshProcessGroupRow(
                        group = entry,
                        expanded = curExpanded,
                        onToggle = { expandedGroups[entry.key] = !curExpanded },
                        expandedTools = expandedTools,
                        light = light,
                    )
                    Spacer(Modifier.height(4.dp))
                }
                is DshChatModel.FlowEntry.RetryRow -> {
                    DshRetryRow(entry.item, light)
                    Spacer(Modifier.height(4.dp))
                }
                is DshChatModel.FlowEntry.CompactionRow -> {
                    DshCompactionRow(entry.item, light)
                    Spacer(Modifier.height(4.dp))
                }
                is DshChatModel.FlowEntry.NoticeRow -> {
                    DshNoticeRow(entry.item, light)
                    Spacer(Modifier.height(8.dp))
                }
            }
            val turnDeliv = if (entryTurn >= 1 && tailEntryIdxByTurn[entryTurn] == idx && (!running || entryTurn != latestTurn)) {
                deliverablesByTurn[entryTurn]
            } else null
            if (turnDeliv != null) {
                TurnDeliverablesTail(
                    deliverables = turnDeliv,
                    changesSummary = turnDeliv.changesSeq?.let { changesSummaries[it] },
                    hostDesktop = hostDesktop,
                    light = light,
                    onOpenDiff = { seq, fileIdx, file ->
                        previewDiffTarget = Triple(seq, fileIdx, file)
                    },
                    onPreviewPresented = { file -> previewPresented = file },
                    onOpenPresentedOnHost = { file ->
                        msgScope.launch {
                            live.openPresentedFile(file.seq, file.index, file.path, action = "open")
                        }
                    },
                    onDownloadPresented = { file ->
                        if (onDownloadPresentedFile != null) {
                            onDownloadPresentedFile.invoke(file)
                        } else {
                            msgScope.launch {
                                val res = effectiveDownloadBytes(file.path).fold(
                                    onSuccess = { bytes ->
                                        saveDeliverableToLocalDownloads(context, file.fileName, bytes)
                                    },
                                    onFailure = { Result.failure(it) },
                                )
                                res.onSuccess { saved ->
                                    android.widget.Toast.makeText(context, "已下载到本地：$saved", android.widget.Toast.LENGTH_SHORT).show()
                                }.onFailure { err ->
                                    android.widget.Toast.makeText(context, "下载失败：${err.message ?: "请重试"}", android.widget.Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    },
                    downloadTasks = downloadTasks,
                    onOpenDownloaded = onOpenDownloaded,
                )
                Spacer(Modifier.height(8.dp))
            }
            val turnImages: List<TurnImageRef> = when {
                entryTurn >= 1 && tailEntryIdxByTurn[entryTurn] == idx ->
                    turnReferencedImages[entryTurn].orEmpty()
                entryTurn <= 0 && entry is DshChatModel.FlowEntry.AssistantRow ->
                    remember(entry.item.key, entry.item.text, entry.item.inlineImageRefs) {
                        extractTurnReferencedImages(listOf(entry.item))
                    }
                else -> emptyList()
            }
            if (turnImages.isNotEmpty()) {
                TurnStackedImageDeck(
                    images = turnImages,
                    light = light,
                    loadBytes = { src -> live.loadReferencedImageBytes(src) },
                )
                Spacer(Modifier.height(8.dp))
            }
        }

        if (running) {
            item(key = "dsh-running-status") {
                DshElapsedTimerTail(startTime = turnStartTime, light = light)
                Spacer(Modifier.height(6.dp))
            }
        }

        itemsIndexed(shownApprovals, key = { idx, _ -> approvalKeys[idx] }) { _, approval ->
            DshApprovalCard(
                approval = approval,
                onRespond = { allow -> onApprovalRespond(approval.eventId, allow) },
                light = light,
            )
        }

        itemsIndexed(shownCards, key = { idx, _ -> cardKeys[idx] }) { _, card ->
            DshCardView(
                card = card,
                onSubmit = { answers -> onCardAnswer(card.callId, answers) },
                onAct = { verb -> onCardAct(card.callId, verb) },
                light = light,
            )
        }

        if (isBotMode && activeBot != null) {
            val activeBotHelps = botScreenHelps.filter { it.botId == activeBot.id && it.roomId.isBlank() }

            itemsIndexed(activeBotHelps, key = { idx, h -> "bot-help-${h.id}#$idx" }) { _, help ->
                BotScreenHelpSessionCard(
                    help = help,
                    light = light,
                    onOpenTakeover = { onOpenVirtualScreenTakeover(help.botId) },
                    onRelease = { note -> onDecideBotScreenHelp(help.id, "release", note) },
                    onCancel = { note -> onDecideBotScreenHelp(help.id, "cancel", note) },
                )
            }
            itemsIndexed(singleChatBotApprovals, key = { idx, ap -> "bot-ap-${ap.id}#$idx" }) { _, ap ->
                BotApprovalSessionCard(
                    approval = ap,
                    light = light,
                    onDecide = { dec -> onDecideBotApproval(ap.id, dec) },
                )
            }
            itemsIndexed(singleChatBotQuestions, key = { idx, q -> "bot-q-${q.id}#$idx" }) { _, q ->
                BotQuestionSessionCard(
                    question = q,
                    light = light,
                    onSubmit = { answers -> onDecideBotQuestion(q.id, answers) },
                )
            }
        }
    }

    previewPresented?.let { file ->
        val sheetKey = com.dsh.remote.download.presentedDownloadKey(file.path)
        DeliverablePreviewSheet(
            file = file,
            hostAvailable = hostDesktop?.available == true,
            loadContent = { p -> live.readDeliverableText(p) },
            loadBytes = { p -> effectiveDownloadBytes(p) },
            onOpenOnHost = {
                msgScope.launch { live.openPresentedFile(file.seq, file.index, file.path, action = "open") }
            },
            onDismiss = { previewPresented = null },
            downloadTask = downloadTasks[sheetKey],
            onStartDownload = onDownloadPresentedFile?.let { { it(file) } },
            onOpenDownloaded = { onOpenDownloaded(sheetKey) },
        )
    }

    previewDiffTarget?.let { (seq, fileIdx, file) ->
        ChangesDiffPreviewSheet(
            file = file,
            seq = seq,
            index = fileIdx,
            loadDiff = { s, i -> live.fetchChangesDiff(s, i) },
            onDismiss = { previewDiffTarget = null },
        )
    }
}

/**
 * 为 LazyColumn 条目生成保证唯一的 key：首项保留原 key 以稳定展开状态与动画，
 * 发生重复或空白时自动追加消歧后缀，防止 Compose 抛出 duplicate key 崩溃。
 */
internal fun <T> uniqueKeysFor(items: List<T>, baseKey: (T) -> String): List<String> {
    if (items.isEmpty()) return emptyList()
    val counts = HashMap<String, Int>(items.size)
    return items.mapIndexed { idx, item ->
        val raw = baseKey(item).ifBlank { "blank#$idx" }
        val n = counts.getOrDefault(raw, 0)
        counts[raw] = n + 1
        if (n == 0) raw else "$raw#$n"
    }
}

/**
 * Bot 单聊里同一个提问/审批会走两条通道各渲染一次：
 * - 通用 DSH 会话投影 `cards` / `approvals`（蓝色卡、发送回答）；
 * - botmode 控制面 `botQuestions` / `botApprovals`（紫色「XX 需要你确认」）。
 *
 * 两套 id 体系不同，无法按 id 对齐；但 botmode 卡是权威通道（提交走 question.decide /
 * approval.decide，且群聊视图本来只认 botmode 卡）。因此按**内容指纹**剔除通用侧的重复项，
 * 保留 botmode 没有对应物的卡（计划审查 / 行动卡 / 无提问项的卡）。
 */
internal object BotModeCardDedup {
    private val NON_TEXT = Regex("[^\\p{L}\\p{N}]")

    private fun norm(s: String): String = NON_TEXT.replace(s, "").lowercase()

    private fun cardFingerprint(card: DshCards.Card): String =
        norm(card.questions.joinToString(" ") { "${it.header} ${it.question} ${it.detail}" })

    private fun botFingerprint(q: com.dsh.remote.gateway.BotModeModels.BotQuestion): String =
        norm(q.questions.joinToString(" ") { "${it.header} ${it.question} ${it.detail}" })

    /** 短文本要求完全相等，长文本允许一方包含另一方（botmode 正文常带 header 前缀）。 */
    private fun matches(a: String, b: String): Boolean {
        if (a.length < 8 || b.length < 8) return a == b
        return a.contains(b) || b.contains(a)
    }

    fun dedupCards(
        cards: List<DshCards.Card>,
        botQuestions: List<com.dsh.remote.gateway.BotModeModels.BotQuestion>,
    ): List<DshCards.Card> {
        if (botQuestions.isEmpty()) return cards
        val fps = botQuestions.map(::botFingerprint)
        return cards.filterNot { card ->
            card.kind == DshCards.Kind.QUESTION &&
                card.questions.isNotEmpty() &&
                fps.any { matches(cardFingerprint(card), it) }
        }
    }

    private fun approvalFingerprint(tool: String, reason: String): String = norm("$tool $reason")

    fun dedupApprovals(
        approvals: List<com.dsh.remote.gateway.LiveSession.PendingApproval>,
        botApprovals: List<com.dsh.remote.gateway.BotModeModels.BotApproval>,
    ): List<com.dsh.remote.gateway.LiveSession.PendingApproval> {
        if (botApprovals.isEmpty()) return approvals
        val fps = botApprovals.map { approvalFingerprint(it.toolName, it.reason) }
        return approvals.filterNot { pa ->
            val fp = approvalFingerprint(pa.toolName, pa.reason)
            fps.any { matches(fp, it) }
        }
    }
}

/**
 * 按最后一项底边与视口底边的实际像素距离判定是否贴底（纯函数，便于单测）。
 * 修复原先 `last >= total - 2` 在长文本流式回复（AssistantRow 高达上千像素）时，
 * 用户向上滑动整屏仍被误判为贴底、每 50ms 被强制拉回底部的卡顿问题。
 */
internal fun isLazyListNearBottom(
    info: androidx.compose.foundation.lazy.LazyListLayoutInfo,
    thresholdPx: Int,
): Boolean {
    val total = info.totalItemsCount
    if (total <= 0) return true
    val lastVisible = info.visibleItemsInfo.lastOrNull() ?: return true
    if (lastVisible.index < total - 1) return false
    return lastItemBottomOverflowPx(info, total - 1) <= thresholdPx
}

/**
 * 末项底边超出视口底边的像素数（纯函数，便于单测）：> 0 表示底下还有内容没露出来，
 * 0 表示末项已经整条进视口（含内容不足一屏、底下还有余量的情况，此时不该再补像素）。
 * `lastIndex` 与视口里最后一项对不上时返回 0 —— 那说明末项还没渲染进来，
 * 由调用方按「不在底部」另行处理，不能靠溢出量判断。
 */
internal fun lastItemBottomOverflowPx(
    info: androidx.compose.foundation.lazy.LazyListLayoutInfo,
    lastIndex: Int,
): Int {
    val lastVisible = info.visibleItemsInfo.lastOrNull() ?: return 0
    if (lastVisible.index != lastIndex) return 0
    return ((lastVisible.offset + lastVisible.size) - info.viewportEndOffset).coerceAtLeast(0)
}

/**
 * 进会话贴底是否算完成（纯函数，便于单测）。
 *
 * 三个条件缺一不可：
 * - `laidOutCount > 0`：LazyColumn 真的排过行。空 `layoutInfo` 的贴底判定是真空态语义
 *   （`total <= 0 → true`），直接拿它清标记，会把「还没测量的新列表」误当成「已经贴底」，
 *   进会话贴底就整个失效（这是最容易写错的一处，所以单拎出来测）。
 * - `laidOutCount >= totalRenderCount`：本次渲染知道的条目已经全部排进布局，末项就是真末项。
 * - `nearBottom`：视口确实落在底边容差内。
 */
internal fun enterJumpLanded(
    laidOutCount: Int,
    totalRenderCount: Int,
    nearBottom: Boolean,
): Boolean = laidOutCount > 0 && laidOutCount >= totalRenderCount && nearBottom

/**
 * 「回到底部」箭头的跳转实现：动画滚到末项，再补齐末项撑出视口时的溢出像素。
 * 末项常常是几千像素的长回复，animateScrollToItem 只会把它的顶边对齐视口顶边 ——
 * 不补最后这一步，点完箭头会停在正文中间，箭头也不会消失。
 * 用 animateScrollToItem 而非 scrollToItem：它会取消正在跑的惯性滑动，点击永远有效。
 */
internal suspend fun scrollToLatest(listState: LazyListState, animate: Boolean = true) {
    val total = listState.layoutInfo.totalItemsCount
    if (total <= 0) return
    val last = total - 1
    try {
        if (animate) listState.animateScrollToItem(last) else listState.scrollToItem(last)
        // 末项溢出补齐：动画刚结束时 layoutInfo 已是最新布局，做两轮兜住跨帧测量；
        // 索引每轮按当前条数重算，流式期间新行插进来也不至于补到旧末项上。
        repeat(2) {
            val info = listState.layoutInfo
            val overflow = lastItemBottomOverflowPx(info, info.totalItemsCount - 1)
            if (overflow <= 0) return
            listState.scrollBy(overflow.toFloat())
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        // 列表尚未完成首次布局或并发缩短时忽略滚动异常
    }
}

/**
 * 贴底跳转：与 [safeScrollTo] 同样必须把 CancellationException 原样抛出，
 * 否则 runCatching 会吞掉协程取消信号，切会话/离屏取消后协程还会多跑一段、
 * 与 DragInteraction 抢同一个 MutatorMutex，造成滚动错乱甚至 ANR。
 */
private suspend fun safeJumpScroll(listState: LazyListState, index: Int, animate: Boolean) {
    val target = index.coerceAtLeast(0)
    try {
        if (animate) listState.animateScrollToItem(target) else listState.scrollToItem(target)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        // 列表尚未完成首次布局或并发缩短时忽略滚动异常
    }
}

private suspend fun safeScrollTo(listState: LazyListState, index: Int, animate: Boolean) {
    if (listState.isScrollInProgress) return
    val target = index.coerceAtLeast(0)
    try {
        val info = listState.layoutInfo
        val lastVis = info.visibleItemsInfo.lastOrNull()
        // 流式吐字期间若最后一项已在视口内，仅在换行产生底部溢出时用 dispatchRawDelta 推进像素，
        // 不占用 scroll MutatorMutex（绝不打断用户刚发起的触摸手势，且同行吐字 0 滚动开销）
        if (!animate && lastVis != null && lastVis.index == target) {
            val overflow = (lastVis.offset + lastVis.size) - info.viewportEndOffset
            if (overflow > 0) {
                listState.dispatchRawDelta(overflow.toFloat())
            }
            return
        }
        if (animate) {
            listState.animateScrollToItem(target)
        } else {
            listState.scrollToItem(target)
            val afterInfo = listState.layoutInfo
            val afterLast = afterInfo.visibleItemsInfo.lastOrNull()
            if (afterLast != null && afterLast.index == target) {
                val overflow = (afterLast.offset + afterLast.size) - afterInfo.viewportEndOffset
                if (overflow > 0) {
                    listState.dispatchRawDelta(overflow.toFloat())
                }
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        // 列表尚未完成首次布局或并发缩短时忽略滚动异常
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DshEmptyHero(
    sessionReady: Boolean,
    cwd: String,
    light: Boolean,
    workspaces: List<Pair<String, String>> = emptyList(),
    agentPresets: List<LiveSession.AgentPresetItem> = emptyList(),
    selectedPresetId: String = "standard",
    onSelectWorkspace: ((String) -> Unit)? = null,
    onSelectPreset: ((String) -> Unit)? = null,
    hostDirectoryListing: LiveSession.HostDirectoryListing? = null,
    hostDirectoryLoading: Boolean = false,
    hostDirectoryError: String? = null,
    onBrowseHostDirectory: (String?) -> Unit = {},
    onCreateHostDirectory: (parentPath: String, name: String) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
) {
    val titleColor = if (light) Color(0xFF1F2329) else Color(0xFFE8E8F0)
    val subColor = if (light) Color(0xFF8A8F98) else Color(0xFF9BA0AF)
    val pillBg = if (light) Color(0xFFF3F5F8) else Color(0xFF1E2128)
    val pillBorder = if (light) Color(0xFFE2E6EE) else Color(0xFF2E3340)

    var showWorkspacePicker by remember { mutableStateOf(false) }
    var showPresetPicker by remember { mutableStateOf(false) }

    val presets = agentPresets.ifEmpty {
        listOf(
            LiveSession.AgentPresetItem("standard", "标准模式", "通用工具与平衡策略", selectedPresetId == "standard", true),
            LiveSession.AgentPresetItem("ptc", "PTC 模式", "适合复杂编程与代码任务", selectedPresetId == "ptc", true),
            LiveSession.AgentPresetItem("minimal", "极简模式", "精简工具集，响应更快", selectedPresetId == "minimal", true),
            LiveSession.AgentPresetItem("cordis", "创造模式", "完整扩展与自主探索", selectedPresetId == "cordis", true),
        )
    }
    val activePreset = presets.firstOrNull { it.id == selectedPresetId } ?: presets.firstOrNull()
    val presetDisplayName = when (activePreset?.id) {
        "standard" -> "标准模式"
        "ptc" -> "PTC 模式"
        "minimal" -> "极简模式"
        "cordis" -> "创造模式"
        else -> activePreset?.name?.ifBlank { selectedPresetId } ?: selectedPresetId
    }

    if (showWorkspacePicker && onSelectWorkspace != null) {
        HostDirectoryBrowserDialog(
            title = "选择工作区目录",
            confirmLabel = "使用此目录",
            initialPath = cwd.takeIf { it.isNotBlank() },
            recentWorkspaces = workspaces,
            listing = hostDirectoryListing,
            loading = hostDirectoryLoading,
            error = hostDirectoryError,
            onBrowsePath = onBrowseHostDirectory,
            onCreateDirectory = onCreateHostDirectory,
            onConfirmPath = { selectedPath ->
                showWorkspacePicker = false
                onSelectWorkspace(selectedPath)
            },
            onDismiss = { showWorkspacePicker = false },
        )
    }

    if (showPresetPicker && onSelectPreset != null) {
        AlertDialog(
            onDismissRequest = { showPresetPicker = false },
            containerColor = SurfaceWhite,
            titleContentColor = TextWhite,
            textContentColor = TextWhite,
            title = { Text("选择工作模式（Agent 预设）", color = TextWhite, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                ) {
                    presets.forEach { preset ->
                        val isSel = preset.id == selectedPresetId
                        val label = when (preset.id) {
                            "standard" -> "标准模式"
                            "ptc" -> "PTC 模式"
                            "minimal" -> "极简模式"
                            "cordis" -> "创造模式"
                            else -> preset.name.ifBlank { preset.id }
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (isSel) LinkBlue.copy(alpha = 0.14f) else ChipBg,
                            border = BorderStroke(1.dp, if (isSel) LinkBlue else BorderLight),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(enabled = preset.broken.isBlank()) {
                                    showPresetPicker = false
                                    onSelectPreset(preset.id)
                                },
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(label, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = TextWhite)
                                    if (preset.description.isNotBlank()) {
                                        Text(preset.description, fontSize = 11.5.sp, color = TextGray, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                if (isSel) {
                                    Icon(Icons.Filled.Check, contentDescription = null, tint = LinkBlue, modifier = Modifier.size(16.dp))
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

    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 24.dp)) {
            Text(
                if (sessionReady) "探索未至之境" else "正在连接网关…",
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
                color = titleColor,
            )
            Spacer(Modifier.height(12.dp))
            if (!sessionReady) {
                Text(
                    "正在建立远程 DSH 会话通道",
                    fontSize = 13.sp,
                    color = subColor,
                )
            } else if (onSelectWorkspace != null || onSelectPreset != null) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (onSelectWorkspace != null) {
                        val wsLabel = workspaces.firstOrNull { it.second.trimEnd('/') == cwd.trimEnd('/') }?.first
                            ?: cwd.substringAfterLast('/').ifBlank { cwd }.ifBlank { "选择工作区" }
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = pillBg,
                            border = BorderStroke(1.dp, pillBorder),
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable { showWorkspacePicker = true },
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            ) {
                                Icon(Icons.Filled.FolderOpen, contentDescription = null, tint = LinkBlue, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "工作区：$wsLabel",
                                    fontSize = 12.5.sp,
                                    color = titleColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 170.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = subColor, modifier = Modifier.size(15.dp))
                            }
                        }
                    }
                    if (onSelectPreset != null) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = pillBg,
                            border = BorderStroke(1.dp, pillBorder),
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable { showPresetPicker = true },
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            ) {
                                Icon(Icons.Filled.Hub, contentDescription = null, tint = LinkBlue, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "模式：$presetDisplayName",
                                    fontSize = 12.5.sp,
                                    color = titleColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.width(4.dp))
                                Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = subColor, modifier = Modifier.size(15.dp))
                            }
                        }
                    }
                }
            } else {
                Text(
                    if (cwd.isNotBlank()) "工作区：$cwd" else "输入任务或提问开始对话",
                    fontSize = 13.sp,
                    color = subColor,
                )
            }
        }
    }
}

@Composable
private fun AssistantReplyView(
    text: String,
    streaming: Boolean,
    interrupted: Boolean,
    assistantImages: Int,
    light: Boolean,
    vaultRpc: com.dsh.remote.net.DshRpc? = null,
) {
    val vaultCards = remember(text) { VaultClient.markersIn(text) }
    val bodyText = remember(text) { VaultClient.stripMarkers(text) }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp, vertical = 2.dp),
    ) {
        if (bodyText.isNotBlank()) {
            if (streaming) {
                StreamingPlainText(bodyText)
            } else {
                SelectionContainer {
                    MarkdownBlock(bodyText, streaming = false)
                }
            }
        }
        if (!streaming) {
            vaultCards.forEach { cardId ->
                VaultCardView(rpc = vaultRpc, cardId = cardId, light = light)
            }
        }
        if (assistantImages > 0) {
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Image, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(4.dp))
                Text("包含 $assistantImages 张图片", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (interrupted) {
            Spacer(Modifier.height(4.dp))
            Surface(
                shape = RoundedCornerShape(4.dp),
                color = if (light) Color(0xFFE6E9EF) else Color(0xFF282B36),
            ) {
                Text(
                    "已停止",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun UserBubble(
    text: String,
    light: Boolean = false,
    images: Int = 0,
    files: Int = 0,
    attachments: List<MessageAttachment> = emptyList(),
    loadAttachmentBytes: suspend (MessageAttachment) -> ByteArray? = { null },
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Surface(
            color = if (light) BubbleBlue else MaterialTheme.colorScheme.primaryContainer,
            shape = RoundedCornerShape(topStart = 18.dp, topEnd = 6.dp, bottomStart = 18.dp, bottomEnd = 18.dp),
            modifier = Modifier.widthIn(max = 310.dp),
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                if (text.isNotBlank()) {
                    val bodySp = DshTheme.textFontSizeSp
                    val letterSp = DshTheme.letterSpacingSp
                    val lineMult = DshTheme.lineHeightMultiplier
                    SelectionContainer {
                        Text(
                            text,
                            color = if (light) Color(0xFF1F2329) else Color(0xFFECEEF4),
                            fontFamily = DshTheme.fontFamily,
                            fontSize = bodySp.sp,
                            letterSpacing = letterSp.sp,
                            lineHeight = (bodySp * lineMult).sp,
                        )
                    }
                }
                if (attachments.isNotEmpty()) {
                    if (text.isNotBlank()) Spacer(Modifier.height(8.dp))
                    UserAttachmentPanel(
                        attachments = attachments,
                        light = light,
                        loadAttachmentBytes = loadAttachmentBytes,
                    )
                } else if (images > 0 || files > 0) {
                    if (text.isNotBlank()) Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (images > 0) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Filled.Image,
                                    contentDescription = "图片",
                                    tint = if (light) Color(0xFF1F2329) else LocalContentColor.current,
                                    modifier = Modifier.size(14.dp),
                                )
                                Spacer(Modifier.width(3.dp))
                                Text("$images 张图片", color = if (light) Color(0xFF1F2329) else Color.Unspecified, fontSize = 12.sp)
                            }
                        }
                        if (files > 0) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Filled.AttachFile,
                                    contentDescription = "文件",
                                    tint = if (light) Color(0xFF1F2329) else LocalContentColor.current,
                                    modifier = Modifier.size(14.dp),
                                )
                                Spacer(Modifier.width(3.dp))
                                Text("$files 个文件", color = if (light) Color(0xFF1F2329) else Color.Unspecified, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 已发送消息的附件区：图片铺缩略图（最多一行两张），文件铺卡片（名称 + 类型 · 大小）。
 * 点击任意附件打开预览；图片字节按需从 `session/attachment` 取，失败给占位而不是空白。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UserAttachmentPanel(
    attachments: List<MessageAttachment>,
    light: Boolean,
    loadAttachmentBytes: suspend (MessageAttachment) -> ByteArray?,
) {
    var preview by remember { mutableStateOf<AttachmentPreviewPayload?>(null) }
    val imageList = remember(attachments) { attachments.filter { it.isImage } }
    val fileList = remember(attachments) { attachments.filterNot { it.isImage } }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (imageList.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                maxItemsInEachRow = 2,
            ) {
                imageList.forEach { att ->
                    UserAttachmentThumb(
                        attachment = att,
                        light = light,
                        widthDp = if (imageList.size == 1) 200 else 136,
                        loadAttachmentBytes = loadAttachmentBytes,
                        onOpen = { bytes -> preview = att.toPreviewPayload(bytes) },
                    )
                }
            }
        }
        fileList.forEach { att ->
            AttachmentFileCard(
                name = att.name,
                mediaType = att.mediaType,
                bytes = att.bytes,
                light = light,
                onClick = { preview = att.toPreviewPayload(null) },
            )
        }
    }
    preview?.let { payload ->
        AttachmentPreviewDialog(payload = payload, onDismiss = { preview = null })
    }
}

@Composable
private fun UserAttachmentThumb(
    attachment: MessageAttachment,
    light: Boolean,
    widthDp: Int,
    loadAttachmentBytes: suspend (MessageAttachment) -> ByteArray?,
    onOpen: (ByteArray?) -> Unit,
) {
    val key = attachment.attachmentId.ifBlank { "${attachment.name}|${attachment.bytes}" }
    var bytes by remember(key) { mutableStateOf<ByteArray?>(null) }
    LaunchedEffect(key) {
        bytes = runCatching { loadAttachmentBytes(attachment) }.getOrNull()
    }
    val ratio = if (attachment.width > 0 && attachment.height > 0) {
        attachment.width.toFloat() / attachment.height.toFloat()
    } else {
        1f
    }
    AttachmentImageThumb(
        bytes = bytes,
        name = attachment.name,
        light = light,
        widthDp = widthDp,
        ratio = ratio,
        onClick = { onOpen(bytes) },
    )
}

/**
 * 生成文本右下角极简流光运行计时：删除原「深度求索中」大卡片，
 * 仅在生成内容右下角展示本次提问已运行时间，并带有从左到右流光效果。
 */
@Composable
private fun DshElapsedTimerTail(startTime: Long?, light: Boolean) {
    var now by remember(startTime) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(startTime) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }
    val elapsedText = if (startTime != null && startTime > 0L) {
        val elapsed = (now - startTime).coerceAtLeast(1000L)
        DshChatModel.formatElapsed(elapsed)
    } else {
        "1秒"
    }
    val baseColor = if (light) Color(0xFF8C93A1) else Color(0xFF8E95A5)
    val highlightColor = if (light) Color(0xFF1F2937) else Color(0xFFFFFFFF)

    Row(
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp, end = 2.dp),
    ) {
        ShimmerSweepText(
            text = elapsedText,
            active = true,
            baseColor = baseColor,
            highlightColor = highlightColor,
            fontSize = 11.5.sp,
            lineHeight = 16.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
        )
    }
}

@Composable
private fun DshRetryRow(item: ChatTranscript.ChatItem, light: Boolean) {
    val info = item.retryInfo ?: return
    var open by remember(item.key) { mutableStateOf(false) }
    val muted = if (light) Color(0xFF6B7280) else MaterialTheme.colorScheme.onSurfaceVariant
    val hasFailure = info.failureMessage.isNotBlank() || info.failureCode.isNotBlank()
    val isRunning = info.state == "scheduled" || info.state == "started"
    val stateColor = traceStateColor(isError = hasFailure && info.state != "started", isRunning = isRunning && !hasFailure)
    val glyph = if (hasFailure) AgentTraceGlyph.ERROR_EXCEPTION else AgentTraceGlyph.RETRY_LOOP
    val stateLabel = when (info.state) {
        "cancelled" -> "模型请求重试已取消"
        "started" -> "已重试模型请求"
        else -> "等待重试模型请求"
    }
    val maxStr = info.maxRetries?.toString() ?: "∞"
    val secs = ((info.delayMs + 999L) / 1000L).coerceAtLeast(1L)
    val cardBg = if (hasFailure) stateColor.copy(alpha = if (light) 0.04f else 0.06f) else if (light) Color.White else Color(0xFF171A23)

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = cardBg,
        border = BorderStroke(1.dp, stateColor.copy(alpha = 0.32f)),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable { open = !open },
    ) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                AgentSvgBadge(
                    glyph = glyph,
                    overrideColor = stateColor,
                    boxSize = 24.dp,
                    iconSize = 13.dp,
                    cornerRadius = 7.dp,
                    activePulse = info.state == "started",
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "$stateLabel（${info.retry}/$maxStr） · ${secs}s",
                    fontSize = 12.5.sp,
                    color = if (hasFailure) stateColor else if (light) Color(0xFF374151) else Color(0xFFE2E4ED),
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    if (open) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    contentDescription = null,
                    tint = muted,
                    modifier = Modifier.size(15.dp),
                )
            }
            if (open) {
                Column(Modifier.padding(start = 32.dp, top = 5.dp, bottom = 2.dp)) {
                    Text("重试延迟：${info.delayMs}毫秒", fontSize = 11.5.sp, fontFamily = FontFamily.Monospace, color = muted)
                    if (info.failureMessage.isNotBlank()) {
                        Text("失败原因：${info.failureMessage}", fontSize = 11.5.sp, color = TraceErrorRed)
                    }
                }
            }
        }
    }
}

@Composable
private fun DshCompactionRow(item: ChatTranscript.ChatItem, light: Boolean) {
    val info = item.compactionInfo ?: return
    var open by remember(item.key) { mutableStateOf(false) }
    val muted = if (light) Color(0xFF8C93A1) else Color(0xFF8E95A5)
    val accent = AgentTraceGlyph.CONTEXT_COMPACT.color
    val stateColor = when {
        info.failed -> TraceErrorRed
        info.running -> accent
        else -> muted
    }
    val expandable = info.summary.isNotBlank() || info.failed
    // 对齐官方 `message.compaction*` 文案：标题「上下文已压缩」，摘要「已压缩 N 条历史记录（约 X tokens）」
    val title = when {
        info.running -> "正在压缩…"
        info.failed -> "上下文压缩未应用"
        else -> "上下文已压缩"
    }
    val summary = when {
        info.running -> "温习历史生成摘要中"
        info.failed -> CommandResultText.humanize(info.error)
        info.itemsCount > 0 && info.tokens > 0 -> "已压缩 ${info.itemsCount} 条历史记录（约 ${info.tokens} tokens）"
        info.itemsCount > 0 -> "已压缩 ${info.itemsCount} 条历史记录"
        info.summary.isNotBlank() -> "点击查看压缩摘要"
        else -> "压缩摘要不可用"
    }
    val chevronRot by animateFloatAsState(
        targetValue = if (open) 180f else 0f,
        animationSpec = tween(200),
        label = "compactionChevron",
    )
    // 与工具调用同一种行式：无卡片背板、单行标题 + 分隔点 + 摘要 + 折叠箭头，行首一个 SVG 图标
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = expandable) { open = !open }
            .padding(vertical = 3.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            AgentSvgIcon(
                glyph = AgentTraceGlyph.CONTEXT_COMPACT,
                tint = stateColor,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(6.dp))
            val rowSp = (DshTheme.terminalFontSizeSp - 0.5f).coerceIn(10f, 20f)
            ShimmerSweepText(
                text = title,
                active = info.running,
                baseColor = stateColor,
                highlightColor = if (light) Color(0xFF1F2937) else Color(0xFFFFFFFF),
                fontSize = rowSp.sp,
                lineHeight = (rowSp * 1.44f).sp,
                maxLines = 1,
            )
            Spacer(Modifier.width(6.dp))
            Text("·", fontSize = rowSp.sp, color = muted.copy(alpha = 0.7f))
            Spacer(Modifier.width(6.dp))
            Text(
                text = summary,
                fontSize = rowSp.sp,
                lineHeight = (rowSp * 1.44f).sp,
                color = if (info.failed) TraceErrorRed.copy(alpha = 0.9f) else muted,
                maxLines = if (open) 3 else 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (expandable) {
                Spacer(Modifier.width(4.dp))
                Icon(
                    imageVector = Icons.Filled.KeyboardArrowDown,
                    contentDescription = null,
                    tint = muted.copy(alpha = 0.8f),
                    modifier = Modifier
                        .size(15.dp)
                        .graphicsLayer { rotationZ = chevronRot },
                )
            }
        }
        AnimatedVisibility(visible = open && expandable) {
            Column(Modifier.padding(start = 20.dp, top = 6.dp, bottom = 2.dp)) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (light) Color(0xFFF6F7FA) else Color(0xFF1E222E))
                        .padding(10.dp),
                ) {
                    MarkdownBody(info.summary.ifBlank { CommandResultText.humanize(info.error) }, streaming = false)
                }
            }
        }
    }
}

@Composable
private fun DshNoticeRow(item: ChatTranscript.ChatItem, light: Boolean) {
    val isErr = item.text.contains("失败") || item.text.contains("错误") || item.sendFailed
    val stateColor = traceStateColor(isError = isErr, isRunning = false)
    val glyph = if (isErr) AgentTraceGlyph.ERROR_EXCEPTION else AgentTraceGlyph.CONTEXT_INJECTION
    val textColor = if (isErr) {
        if (light) Color(0xFFB91C1C) else TraceErrorRed
    } else {
        if (light) Color(0xFF6B7280) else MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (isErr) stateColor.copy(alpha = 0.08f) else Color.Transparent,
        border = if (isErr) BorderStroke(1.dp, stateColor.copy(alpha = 0.30f)) else null,
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = if (isErr) 8.dp else 2.dp, vertical = 6.dp),
        ) {
            AgentSvgBadge(glyph = glyph, overrideColor = stateColor, boxSize = 22.dp, iconSize = 12.dp, cornerRadius = 6.dp)
            Spacer(Modifier.width(8.dp))
            Text(item.text, fontSize = 13.sp, lineHeight = 19.sp, color = textColor)
        }
    }
}

/**
 * 流式中的 assistant 文本：**不做任何 Markdown 解析**。
 * DSH 每字一帧 × Markdown 全文重解析 = 主线程被正则打满，流式期间用纯 Text 渲染，settle 后再交给 MarkdownBody。
 */
@Composable
private fun StreamingPlainText(text: String) {
    val bodySp = DshTheme.textFontSizeSp
    Column(Modifier.fillMaxWidth()) {
        Text(
            text = "$text ▍",
            fontFamily = DshTheme.fontFamily,
            fontSize = bodySp.sp,
            lineHeight = (bodySp * 1.62f).sp,
        )
    }
}

@Composable
private fun MarkdownBlock(text: String, streaming: Boolean) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
        Column(Modifier.fillMaxWidth()) {
            MarkdownBody(text, streaming = streaming)
            if (streaming) Text("▍", color = MaterialTheme.colorScheme.primary, fontSize = 15.sp)
        }
    }
}

@Composable
private fun BotEmptyHero(
    bot: com.dsh.remote.gateway.BotModeModels.BotInfo?,
    modifier: Modifier = Modifier,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.fillMaxSize().padding(horizontal = 24.dp),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (bot == null) {
                Text(
                    text = "BOT 模式已就绪",
                    color = TextWhite,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "向右滑动打开左侧侧边栏，选择一个 BOT 或点击「新建 BOT」开始对话。",
                    color = TextGray,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                )
            } else {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(64.dp),
                ) {
                    BotAvatarView(
                        prefs = bot.effectiveAvatarPrefs(),
                        stateKey = if (bot.running) "thinking" else "idle",
                        animated = true,
                        modifier = Modifier.size(64.dp),
                    )
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    text = bot.name,
                    color = TextWhite,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                if (bot.role.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = bot.role,
                        color = LinkBlue,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
                if (bot.instructions.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = SurfaceWhite.copy(alpha = 0.7f),
                        border = BorderStroke(1.dp, BorderLight.copy(alpha = 0.5f)),
                    ) {
                        Text(
                            text = bot.instructions,
                            color = TextGray,
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    text = "向左滑动或点击右上角屏幕图标，可查看与接管「${bot.name}」的虚拟屏幕。",
                    color = TextGray.copy(alpha = 0.85f),
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
            }
        }
    }
}

@Composable
private fun BotRoomTranscriptView(
    room: com.dsh.remote.gateway.BotModeModels.BotRoomInfo,
    bots: List<com.dsh.remote.gateway.BotModeModels.BotInfo> = emptyList(),
    helps: List<com.dsh.remote.gateway.BotModeModels.BotScreenHelp>,
    approvals: List<com.dsh.remote.gateway.BotModeModels.BotApproval>,
    questions: List<com.dsh.remote.gateway.BotModeModels.BotQuestion>,
    light: Boolean,
    contentPadding: PaddingValues,
    vaultRpc: com.dsh.remote.net.DshRpc? = null,
    modifier: Modifier = Modifier,
    onDecideScreenHelp: (helpId: String, decision: String, note: String) -> Unit,
    onDecideApproval: (approvalId: String, decision: String) -> Unit,
    onDecideQuestion: (questionId: String, answers: kotlinx.serialization.json.JsonObject) -> Unit,
    onOpenVirtualScreenTakeover: (botId: String) -> Unit,
    onControlRoom: (roomId: String, action: String) -> Unit,
    artifacts: List<com.dsh.remote.gateway.BotModeModels.BotArtifact> = emptyList(),
    artifactsLoading: Boolean = false,
    artifactsError: String? = null,
    artifactBusyId: String? = null,
    onRefreshArtifacts: (botId: String?, roomId: String?) -> Unit = { _, _ -> },
    onDownloadArtifact: (com.dsh.remote.gateway.BotModeModels.BotArtifact) -> Unit = {},
    onLoadArtifactPreview: suspend (artifactId: String, botId: String?) -> Result<com.dsh.remote.gateway.BotModeModels.DownloadedArtifact> = { _, _ ->
        Result.failure(IllegalStateException("未连接网关"))
    },
    onDownloadArtifactsBundle: (ids: List<String>, botId: String?, roomId: String?, filename: String) -> Unit = { _, _, _, _ -> },
    onPickUploadArtifact: (botId: String, roomId: String?) -> Unit = { _, _ -> },
    onDeleteArtifact: (artifactId: String, botId: String?) -> Unit = { _, _ -> },
    downloadTasks: Map<String, com.dsh.remote.download.DownloadTaskState> = emptyMap(),
    onOpenDownloaded: (String) -> Unit = {},
) {
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    var roomArtifactsOpen by remember(room.id) { mutableStateOf(false) }
    val roomArtifactCount = remember(artifacts, room.id) { artifacts.count { it.roomId == room.id } }
    val totalCount = room.transcript.size + helps.size + approvals.size + questions.size
    LaunchedEffect(room.id, totalCount) {
        if (totalCount > 0) {
            runCatching { listState.scrollToItem(totalCount) }
        }
    }

    LazyColumn(
        state = listState,
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
    ) {
        item(key = "room-header-${room.id}") {
            val roomColor = parseBotColor(room.color)
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = SurfaceWhite.copy(alpha = 0.85f),
                border = BorderStroke(1.dp, BorderLight.copy(alpha = 0.6f)),
                modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(roomColor.copy(alpha = 0.2f)),
                        ) {
                            Text(room.name.take(1).uppercase(), color = roomColor, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(room.name, color = TextWhite, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            val names = room.members.joinToString(" · ") { it.name }.ifBlank { "${room.memberIds.size} 位 BOT 成员" }
                            Text(names, color = TextGray, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        TextButton(onClick = { roomArtifactsOpen = true }) {
                            Text(
                                text = if (roomArtifactCount > 0) "产物($roomArtifactCount)" else "产物",
                                color = LinkBlue,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        if (room.running) {
                            TextButton(onClick = { onControlRoom(room.id, "stop") }) {
                                Text("停止", color = Color(0xFFEF4444), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        } else if (room.needsYou || room.status == "paused" || room.status == "stalled" || room.status == "capped") {
                            TextButton(onClick = { onControlRoom(room.id, "continue") }) {
                                Text("继续讨论", color = LinkBlue, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                    if (room.purpose.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(room.purpose, color = TextGray, fontSize = 12.sp, lineHeight = 17.sp)
                    }
                }
            }
        }

        if (room.transcript.isEmpty()) {
            item(key = "room-empty-${room.id}") {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                ) {
                    Text(
                        text = "在下方输入目标或问题，群内 BOT 将协同讨论并回复。",
                        color = TextGray,
                        fontSize = 13.sp,
                    )
                }
            }
        } else {
            itemsIndexed(room.transcript, key = { idx, m -> "rmsg-${m.id}#$idx" }) { _, msg ->
                when (msg.kind) {
                    "user" -> {
                        Row(
                            horizontalArrangement = Arrangement.End,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = LinkBlue.copy(alpha = if (light) 0.14f else 0.24f),
                                border = BorderStroke(1.dp, LinkBlue.copy(alpha = 0.35f)),
                                modifier = Modifier.widthIn(max = 310.dp),
                            ) {
                                Text(
                                    text = msg.text,
                                    color = TextWhite,
                                    fontSize = 14.sp,
                                    lineHeight = 20.sp,
                                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp),
                                )
                            }
                        }
                    }
                    "system" -> {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        ) {
                            Text(
                                text = msg.text,
                                color = TextGray,
                                fontSize = 11.5.sp,
                            )
                        }
                    }
                    else -> {
                        val bColor = parseBotColor(msg.color)
                        // 群聊里每条 BOT 回复都必须带自己的形象和名字（解析规则见 resolveRoomMessageAuthor）
                        val author = resolveRoomMessageAuthor(msg, room, bots)
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                // 头像底盘：BOT 主题色 16% 铺底，形象居中绘制（26dp），和左侧栏 / 顶栏同一套形象
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(30.dp)
                                        .clip(CircleShape)
                                        .background(bColor.copy(alpha = 0.16f)),
                                ) {
                                    BotAvatarView(
                                        prefs = author.prefs,
                                        // 静态渲染：列表里可能同时出现多条同一 BOT 的回复，
                                        // 逐条跑动画会白烧帧；「正在干嘛」由顶部形象下方气泡统一表达。
                                        stateKey = "idle",
                                        animated = false,
                                        modifier = Modifier.size(26.dp),
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = author.name,
                                    color = TextWhite,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (author.role.isNotBlank()) {
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = author.role,
                                        color = bColor,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Spacer(Modifier.height(5.dp))
                            // 正文与名字左缘对齐（30dp 头像 + 8dp 间距），像群聊里的一条条 BOT 发言
                            val vaultCards = remember(msg.text) { VaultClient.markersIn(msg.text) }
                            val bodyText = remember(msg.text) { VaultClient.stripMarkers(msg.text) }
                            Box(Modifier.padding(start = 38.dp)) {
                                Column {
                                    if (bodyText.isNotBlank()) {
                                        SelectionContainer {
                                            MarkdownBody(md = bodyText)
                                        }
                                    }
                                    vaultCards.forEach { cardId ->
                                        VaultCardView(rpc = vaultRpc, cardId = cardId, light = light)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 群聊「XXbot 正在干嘛」不在这里占一行：已上移到顶部 BOT 形象下方的气泡（见 BotAvatarModule.activityText）。

        itemsIndexed(helps, key = { idx, h -> "room-help-${h.id}#$idx" }) { _, help ->
            BotScreenHelpSessionCard(
                help = help,
                light = light,
                onOpenTakeover = { onOpenVirtualScreenTakeover(help.botId) },
                onRelease = { note -> onDecideScreenHelp(help.id, "release", note) },
                onCancel = { note -> onDecideScreenHelp(help.id, "cancel", note) },
            )
        }
        itemsIndexed(approvals, key = { idx, ap -> "room-ap-${ap.id}#$idx" }) { _, ap ->
            BotApprovalSessionCard(
                approval = ap,
                light = light,
                onDecide = { dec -> onDecideApproval(ap.id, dec) },
            )
        }
        itemsIndexed(questions, key = { idx, q -> "room-q-${q.id}#$idx" }) { _, q ->
            BotQuestionSessionCard(
                question = q,
                light = light,
                onSubmit = { answers -> onDecideQuestion(q.id, answers) },
            )
        }
    }

    if (roomArtifactsOpen) {
        val uploadBotId = room.leadBotId.ifBlank { room.members.firstOrNull()?.id.orEmpty() }
        BotArtifactsSheet(
            title = "${room.name} · 群聊网关产物",
            scopeBotId = uploadBotId.takeIf { it.isNotBlank() },
            scopeRoomId = room.id,
            artifacts = artifacts,
            loading = artifactsLoading,
            errorMessage = artifactsError,
            busyId = artifactBusyId,
            onRefresh = onRefreshArtifacts,
            onDownloadArtifact = onDownloadArtifact,
            onLoadPreview = onLoadArtifactPreview,
            onDownloadBundle = onDownloadArtifactsBundle,
            onUploadArtifact = if (uploadBotId.isNotBlank()) onPickUploadArtifact else null,
            onDeleteArtifact = onDeleteArtifact,
            onDismiss = { roomArtifactsOpen = false },
            downloadTasks = downloadTasks,
            onOpenDownloaded = onOpenDownloaded,
        )
    }
}

@Composable
private fun BotScreenHelpSessionCard(
    help: com.dsh.remote.gateway.BotModeModels.BotScreenHelp,
    light: Boolean,
    onOpenTakeover: () -> Unit,
    onRelease: (String) -> Unit,
    onCancel: (String) -> Unit,
) {
    var note by remember(help.id) { mutableStateOf("") }
    val accent = Color(0xFFF59E0B)
    val categoryLabel = when (help.category.lowercase()) {
        "captcha" -> "验证码验证"
        "login" -> "登录授权"
        "mfa" -> "二次验证 (MFA)"
        "payment" -> "支付确认"
        "confirm" -> "高风险确认"
        else -> "人工接管"
    }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (light) Color(0xFFFFFBEB) else accent.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = accent.copy(alpha = 0.18f),
                ) {
                    Text(
                        text = categoryLabel,
                        color = accent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "${help.botName.ifBlank { "BOT" }} 请求人工介入",
                    color = TextWhite,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
            }
            if (help.reason.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = help.reason,
                    color = TextWhite.copy(alpha = 0.92f),
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                )
            }
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                singleLine = true,
                placeholder = { Text("可选：交还时附带说明（如已登录/已完成验证）", color = TextGray, fontSize = 12.sp) },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = LinkBlue,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onOpenTakeover() },
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 9.dp)) {
                        Text("打开虚拟屏接管", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xFF10B981).copy(alpha = 0.18f),
                    border = BorderStroke(1.dp, Color(0xFF10B981).copy(alpha = 0.5f)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onRelease(note.trim()) },
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                        Text("已完成交还", color = Color(0xFF10B981), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = ChipBg,
                    border = BorderStroke(1.dp, BorderLight.copy(alpha = 0.6f)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onCancel(note.trim()) },
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp)) {
                        Text("取消", color = TextGray, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun BotApprovalSessionCard(
    approval: com.dsh.remote.gateway.BotModeModels.BotApproval,
    light: Boolean,
    onDecide: (String) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (light) Color(0xFFEFF6FF) else LinkBlue.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, LinkBlue.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = "工具审批 · ${approval.toolName}",
                color = TextWhite,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
            if (approval.reason.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(approval.reason, color = TextGray, fontSize = 12.5.sp, lineHeight = 18.sp)
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = LinkBlue,
                    modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { onDecide("once") },
                ) {
                    Text("允许一次", color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
                }
                if (approval.roomId.isBlank()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = ChipBg,
                        border = BorderStroke(1.dp, BorderLight.copy(alpha = 0.6f)),
                        modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { onDecide("session") },
                    ) {
                        Text("本会话允许", color = TextWhite, fontSize = 12.5.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
                    }
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xFFEF4444).copy(alpha = 0.15f),
                    border = BorderStroke(1.dp, Color(0xFFEF4444).copy(alpha = 0.5f)),
                    modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { onDecide("deny") },
                ) {
                    Text("拒绝", color = Color(0xFFEF4444), fontSize = 12.5.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
                }
            }
        }
    }
}

@Composable
private fun BotQuestionSessionCard(
    question: com.dsh.remote.gateway.BotModeModels.BotQuestion,
    light: Boolean,
    onSubmit: (kotlinx.serialization.json.JsonObject) -> Unit,
) {
    val selected = remember(question.id) { mutableStateMapOf<String, String>() }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (light) Color(0xFFF5F3FF) else Color(0xFF8B5CF6).copy(alpha = 0.12f),
        border = BorderStroke(1.dp, Color(0xFF8B5CF6).copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "${question.botName.ifBlank { "BOT" }} 需要你确认",
                color = TextWhite,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
            question.questions.forEach { item ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (item.header.isNotBlank()) {
                        Text(item.header, color = LinkBlue, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Text(item.question, color = TextWhite, fontSize = 13.sp, lineHeight = 18.sp)
                    if (item.options.isNotEmpty()) {
                        item.options.forEach { opt ->
                            val isSel = selected[item.id] == opt.label
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (isSel) LinkBlue.copy(alpha = 0.18f) else ChipBg,
                                border = BorderStroke(1.dp, if (isSel) LinkBlue else BorderLight.copy(alpha = 0.5f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { selected[item.id] = opt.label },
                            ) {
                                Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                                    Text(opt.label, color = if (isSel) LinkBlue else TextWhite, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                                    if (opt.description.isNotBlank()) {
                                        Text(opt.description, color = TextGray, fontSize = 11.sp)
                                    }
                                }
                            }
                        }
                    } else {
                        OutlinedTextField(
                            value = selected[item.id].orEmpty(),
                            onValueChange = { selected[item.id] = it },
                            singleLine = true,
                            placeholder = { Text("输入你的回答…", color = TextGray, fontSize = 12.sp) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = LinkBlue,
                modifier = Modifier
                    .align(Alignment.End)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable {
                        val obj = kotlinx.serialization.json.buildJsonObject {
                            selected.forEach { (k, v) -> put(k, kotlinx.serialization.json.JsonPrimitive(v)) }
                        }
                        onSubmit(obj)
                    },
            ) {
                Text("提交回答", color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
            }
        }
    }
}
