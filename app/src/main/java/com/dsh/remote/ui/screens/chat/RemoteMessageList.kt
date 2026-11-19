package com.dsh.remote.ui.screens.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
    sidebarMoving: Boolean = com.dsh.remote.ui.screens.LocalSidebarMoving.current,
) {
    val uiPrefs = DshTheme.prefs
    val textSp = DshTheme.textFontSizeSp
    val codeSp = DshTheme.codeFontSizeSp
    val fontFam = DshTheme.fontFamily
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
                sidebarMoving = sidebarMoving,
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
    sidebarMoving: Boolean = com.dsh.remote.ui.screens.LocalSidebarMoving.current,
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
    val approvalKeys = remember(approvals) { uniqueKeysFor(approvals) { "approval#${it.eventId}" } }
    val cardKeys = remember(cards) { uniqueKeysFor(cards) { "card#${it.callId}#${it.phase}" } }

    val expandedGroups = remember(live, activeSessionId) { mutableStateMapOf<String, Boolean>() }
    val expandedTools = remember(live, activeSessionId) { mutableStateMapOf<String, Boolean>() }
    var autoFollow by remember(live) { mutableStateOf(true) }
    var rememberedCount by remember(live) { mutableIntStateOf(0) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val bottomThresholdPx = remember(density) { with(density) { 56.dp.roundToPx() } }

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
        rememberedCount = flowEntries.size
        if (flowEntries.isNotEmpty()) {
            safeScrollTo(listState, flowEntries.lastIndex, animate = false)
        }
    }

    val lastOptKey = items.lastOrNull()
        ?.takeIf { it.optimistic && it.kind == ChatTranscript.Kind.User }
        ?.localKey
    LaunchedEffect(lastOptKey) {
        if (lastOptKey != null) autoFollow = true
    }

    val totalRenderCount = flowEntries.size +
        (if (todos.isNotEmpty()) 1 else 0) +
        (if (running) 1 else 0) +
        cards.size +
        approvals.size
    val tailTextLen = items.lastOrNull()?.text?.length ?: 0

    LaunchedEffect(totalRenderCount, tailTextLen, autoFollow, sidebarMoving) {
        if (!autoFollow || totalRenderCount <= 0 || sidebarMoving || listState.isScrollInProgress) return@LaunchedEffect
        val last = totalRenderCount - 1
        val isNewRow = totalRenderCount > rememberedCount
        rememberedCount = totalRenderCount
        // 新增一条独立消息时柔和滚动；流式逐字变长时用 dispatchRawDelta 仅推进换行溢出像素，零打断手势
        safeScrollTo(listState, last, animate = isNewRow && rememberedCount > 1 && !running)
    }

    // 追踪主聊天视口当前停留的消息轮次与 seq，供右侧轨迹侧边栏打开时自动定位（不以 flowEntries 为 key，避免流式每 50ms 重启协程）
    val todosOffset = if (todos.isNotEmpty()) 1 else 0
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

    if (flowEntries.isEmpty() && !running && cards.isEmpty() && approvals.isEmpty() && todos.isEmpty()) {
        DshEmptyHero(
            sessionReady = activeSessionId.isNotBlank(),
            cwd = live.sessionCwd,
            light = light,
            workspaces = workspaces,
            agentPresets = agentPresets,
            selectedPresetId = selectedPresetId,
            onSelectWorkspace = onSelectWorkspace,
            onSelectPreset = onSelectPreset,
            modifier = modifier.padding(contentPadding),
        )
        return
    }

    LazyColumn(
        modifier = modifier.padding(horizontal = 14.dp),
        state = listState,
        contentPadding = contentPadding,
    ) {
        if (todos.isNotEmpty()) {
            item(key = "dsh-todos") {
                DshTodoList(todos = todos, light = light)
                Spacer(Modifier.height(6.dp))
            }
        }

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
                )
                Spacer(Modifier.height(8.dp))
            }
        }

        if (running) {
            item(key = "dsh-running-status") {
                DshRunningStatusRow(startTime = turnStartTime, light = light)
                Spacer(Modifier.height(8.dp))
            }
        }

        itemsIndexed(approvals, key = { idx, _ -> approvalKeys[idx] }) { _, approval ->
            DshApprovalCard(
                approval = approval,
                onRespond = { allow -> onApprovalRespond(approval.eventId, allow) },
                light = light,
            )
        }

        itemsIndexed(cards, key = { idx, _ -> cardKeys[idx] }) { _, card ->
            DshCardView(
                card = card,
                onSubmit = { answers -> onCardAnswer(card.callId, answers) },
                onAct = { verb -> onCardAct(card.callId, verb) },
                light = light,
            )
        }
    }

    previewPresented?.let { file ->
        DeliverablePreviewSheet(
            file = file,
            hostAvailable = hostDesktop?.available == true,
            loadContent = { p -> live.readDeliverableText(p) },
            onOpenOnHost = {
                msgScope.launch { live.openPresentedFile(file.seq, file.index, file.path, action = "open") }
            },
            onDismiss = { previewPresented = null },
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
    val itemBottom = lastVisible.offset + lastVisible.size
    val distanceToBottom = itemBottom - info.viewportEndOffset
    return distanceToBottom <= thresholdPx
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
    modifier: Modifier = Modifier,
) {
    val titleColor = if (light) Color(0xFF1F2329) else Color(0xFFE8E8F0)
    val subColor = if (light) Color(0xFF8A8F98) else Color(0xFF9BA0AF)
    val pillBg = if (light) Color(0xFFF3F5F8) else Color(0xFF1E2128)
    val pillBorder = if (light) Color(0xFFE2E6EE) else Color(0xFF2E3340)

    var showWorkspacePicker by remember { mutableStateOf(false) }
    var showPresetPicker by remember { mutableStateOf(false) }
    var customCwdInput by remember(cwd) { mutableStateOf(cwd) }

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
        AlertDialog(
            onDismissRequest = { showWorkspacePicker = false },
            containerColor = SurfaceWhite,
            titleContentColor = TextWhite,
            textContentColor = TextWhite,
            title = { Text("选择工作区", color = TextWhite, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                ) {
                    workspaces.forEach { (wsTitle, wsPath) ->
                        val isSel = wsPath.trimEnd('/') == cwd.trimEnd('/')
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (isSel) LinkBlue.copy(alpha = 0.14f) else ChipBg,
                            border = BorderStroke(1.dp, if (isSel) LinkBlue else BorderLight),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    showWorkspacePicker = false
                                    onSelectWorkspace(wsPath)
                                },
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(wsTitle, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = TextWhite)
                                    Text(wsPath, fontSize = 11.5.sp, color = TextGray, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                if (isSel) {
                                    Icon(Icons.Filled.Check, contentDescription = null, tint = LinkBlue, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text("或输入自定义目录路径", fontSize = 12.sp, color = TextGray)
                    OutlinedTextField(
                        value = customCwdInput,
                        onValueChange = { customCwdInput = it },
                        singleLine = true,
                        placeholder = { Text("/path/to/workspace", color = TextGray) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = customCwdInput.isNotBlank(),
                    onClick = {
                        val path = customCwdInput.trim()
                        showWorkspacePicker = false
                        onSelectWorkspace(path)
                    },
                ) { Text("确定", color = LinkBlue) }
            },
            dismissButton = {
                TextButton(onClick = { showWorkspacePicker = false }) { Text("取消", color = TextGray) }
            },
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
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp, vertical = 2.dp),
    ) {
        if (text.isNotBlank()) {
            if (streaming) {
                StreamingPlainText(text)
            } else {
                SelectionContainer {
                    MarkdownBlock(text, streaming = false)
                }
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
private fun UserBubble(text: String, light: Boolean = false, images: Int = 0, files: Int = 0) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Surface(
            color = if (light) BubbleBlue else MaterialTheme.colorScheme.primaryContainer,
            shape = RoundedCornerShape(topStart = 18.dp, topEnd = 6.dp, bottomStart = 18.dp, bottomEnd = 18.dp),
            modifier = Modifier.widthIn(max = 310.dp),
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                if (text.isNotBlank()) {
                    val bodySp = DshTheme.textFontSizeSp
                    SelectionContainer {
                        Text(
                            text,
                            color = if (light) Color(0xFF1F2329) else Color(0xFFECEEF4),
                            fontFamily = DshTheme.fontFamily,
                            fontSize = bodySp.sp,
                            lineHeight = (bodySp * 1.5f).sp,
                        )
                    }
                }
                if (images > 0 || files > 0) {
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

@Composable
private fun DshRunningStatusRow(startTime: Long?, light: Boolean) {
    var now by remember(startTime) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(startTime) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }
    val elapsedSec = if (startTime != null && startTime > 0L) ((now - startTime).coerceAtLeast(1000L) / 1000L) else null
    val label = if (startTime != null && startTime > 0L) {
        val elapsed = (now - startTime).coerceAtLeast(1000L)
        "深度求索中 · ${DshChatModel.formatElapsed(elapsed)}"
    } else {
        "深度求索中"
    }
    Surface(
        shape = RoundedCornerShape(11.dp),
        color = TraceRunningBlue.copy(alpha = if (light) 0.06f else 0.09f),
        border = BorderStroke(1.dp, TraceRunningBlue.copy(alpha = 0.30f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
        ) {
            AgentSvgBadge(
                glyph = AgentTraceGlyph.THINKING_REASONING,
                overrideColor = TraceRunningBlue,
                boxSize = 24.dp,
                iconSize = 13.dp,
                cornerRadius = 7.dp,
                activePulse = true,
            )
            Spacer(Modifier.width(9.dp))
            Text(
                text = label,
                fontSize = 13.sp,
                color = if (light) Color(0xFF1D4ED8) else TraceRunningBlue,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            if (elapsedSec != null) {
                Text(
                    text = "${elapsedSec}s",
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = TraceRunningBlue,
                )
            }
        }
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
    val muted = if (light) Color(0xFF6B7280) else MaterialTheme.colorScheme.onSurfaceVariant
    val stateColor = traceStateColor(isError = false, isRunning = info.running)
    val title = if (info.running) "正在压缩上下文…" else buildString {
        append("上下文已压缩")
        if (info.itemsCount > 0) append(" · 已压缩 ${info.itemsCount} 条记录")
    }
    val cardBg = if (info.running) stateColor.copy(alpha = if (light) 0.04f else 0.06f) else if (light) Color.White else Color(0xFF171A23)
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = cardBg,
        border = BorderStroke(1.dp, stateColor.copy(alpha = 0.30f)),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = info.summary.isNotBlank()) { open = !open },
    ) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                AgentSvgBadge(
                    glyph = AgentTraceGlyph.CONTEXT_COMPACT,
                    overrideColor = stateColor,
                    boxSize = 24.dp,
                    iconSize = 13.dp,
                    cornerRadius = 7.dp,
                    activePulse = info.running,
                )
                Spacer(Modifier.width(8.dp))
                Text(title, fontSize = 12.5.sp, color = if (info.running) stateColor else muted, modifier = Modifier.weight(1f))
            }
            if (open && info.summary.isNotBlank()) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 32.dp, top = 6.dp, bottom = 2.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (light) Color(0xFFF6F7FA) else Color(0xFF1E222E))
                        .padding(8.dp),
                ) {
                    MarkdownBody(info.summary, streaming = false)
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
