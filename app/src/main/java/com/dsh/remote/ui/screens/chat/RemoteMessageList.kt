package com.dsh.remote.ui.screens.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dsh.remote.gateway.ChatTranscript
import com.dsh.remote.gateway.DshCards
import com.dsh.remote.gateway.LiveSession
import com.dsh.remote.ui.md.MarkdownBody
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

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
) {
    val items by live.itemsFlow.collectAsState()
    val running by live.runningFlow.collectAsState()
    val turnStartTime by live.turnStartTimeFlow.collectAsState()
    val activeSessionId by live.sessionIdFlow.collectAsState()

    val flowEntries = remember(items, running, transcriptView, foldedReplies) {
        DshChatModel.buildFlowEntries(items, running, transcriptView, foldedReplies)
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

    LaunchedEffect(listState) {
        snapshotFlow {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            val total = info.totalItemsCount
            total == 0 || last >= total - 2
        }.collect { atBottom -> autoFollow = atBottom }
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

    LaunchedEffect(totalRenderCount, tailTextLen, autoFollow) {
        if (!autoFollow || totalRenderCount <= 0) return@LaunchedEffect
        val last = totalRenderCount - 1
        val isNewRow = totalRenderCount > rememberedCount
        rememberedCount = totalRenderCount
        // 新增一条独立消息时柔和滚动；流式逐字变长时直接无动画跟底，避免每 50ms 重建协程打断帧率
        safeScrollTo(listState, last, animate = isNewRow && rememberedCount > 1 && !running)
    }

    // 追踪主聊天视口当前停留的消息轮次与 seq，供右侧轨迹侧边栏打开时自动定位
    val todosOffset = if (todos.isNotEmpty()) 1 else 0
    val anchorCallback by rememberUpdatedState(onVisibleAnchorChanged)
    LaunchedEffect(listState, flowEntries, todosOffset, autoFollow) {
        snapshotFlow {
            if (flowEntries.isEmpty()) return@snapshotFlow null
            val entry = if (autoFollow) {
                flowEntries.last()
            } else {
                val info = listState.layoutInfo
                val visible = info.visibleItemsInfo
                if (visible.isEmpty()) {
                    flowEntries.last()
                } else {
                    val midY = (info.viewportStartOffset + info.viewportEndOffset) / 2
                    val picked = visible.minByOrNull { item ->
                        val center = item.offset + item.size / 2
                        kotlin.math.abs(center - midY)
                    } ?: visible.first()
                    val flowIdx = (picked.index - todosOffset).coerceIn(0, flowEntries.lastIndex)
                    flowEntries[flowIdx]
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
        ) { _, entry ->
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

private suspend fun safeScrollTo(listState: LazyListState, index: Int, animate: Boolean) {
    val target = index.coerceAtLeast(0)
    try {
        if (animate) listState.animateScrollToItem(target)
        else listState.scrollToItem(target)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        // 列表尚未完成首次布局或并发缩短时忽略滚动异常
    }
}

@Composable
private fun DshEmptyHero(
    sessionReady: Boolean,
    cwd: String,
    light: Boolean,
    modifier: Modifier = Modifier,
) {
    val titleColor = if (light) Color(0xFF1F2329) else Color(0xFFE8E8F0)
    val subColor = if (light) Color(0xFF8A8F98) else Color(0xFF9BA0AF)
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 24.dp)) {
            Text(
                if (sessionReady) "探索未至之境" else "正在连接网关…",
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
                color = titleColor,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                if (sessionReady) {
                    if (cwd.isNotBlank()) "工作区：$cwd" else "输入任务或提问开始对话"
                } else {
                    "正在建立远程 DSH 会话通道"
                },
                fontSize = 13.sp,
                color = subColor,
            )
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
                MarkdownBlock(text, streaming = false)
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
                    Text(
                        text,
                        color = if (light) Color(0xFF1F2329) else Color(0xFFECEEF4),
                        fontFamily = DshTheme.fontFamily,
                        fontSize = bodySp.sp,
                        lineHeight = (bodySp * 1.5f).sp,
                    )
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
    val accent = if (light) Color(0xFF0A7CFF) else MaterialTheme.colorScheme.primary
    val label = if (startTime != null && startTime > 0L) {
        val elapsed = (now - startTime).coerceAtLeast(1000L)
        "深度求索中，用时 ${DshChatModel.formatElapsed(elapsed)} ···"
    } else {
        "深度求索中 ···"
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp, horizontal = 2.dp),
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(accent))
        Spacer(Modifier.width(8.dp))
        Text(label, fontSize = 13.sp, color = accent, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun DshRetryRow(item: ChatTranscript.ChatItem, light: Boolean) {
    val info = item.retryInfo ?: return
    var open by remember(item.key) { mutableStateOf(false) }
    val muted = if (light) Color(0xFF6B7280) else MaterialTheme.colorScheme.onSurfaceVariant
    val stateLabel = when (info.state) {
        "cancelled" -> "模型请求重试已取消"
        "started" -> "已重试模型请求"
        else -> "等待重试模型请求"
    }
    val maxStr = info.maxRetries?.toString() ?: "∞"
    val secs = ((info.delayMs + 999L) / 1000L).coerceAtLeast(1L)

    Column(Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 3.dp),
        ) {
            Icon(Icons.Filled.Refresh, contentDescription = null, tint = muted, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                "$stateLabel（${info.retry}/$maxStr） · ${secs}s",
                fontSize = 13.sp,
                color = muted,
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
            Column(Modifier.padding(start = 20.dp, top = 2.dp, bottom = 4.dp)) {
                Text("重试延迟：${info.delayMs}毫秒", fontSize = 12.sp, color = muted)
                if (info.failureMessage.isNotBlank()) {
                    Text("失败原因：${info.failureMessage}", fontSize = 12.sp, color = muted)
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
    val title = if (info.running) "正在压缩…" else buildString {
        append("上下文已压缩")
        if (info.itemsCount > 0) append(" · 已压缩 ${info.itemsCount} 条历史记录")
    }
    Column(Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = info.summary.isNotBlank()) { open = !open }
                .padding(vertical = 3.dp),
        ) {
            Icon(Icons.Filled.Compress, contentDescription = null, tint = muted, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
            Text(title, fontSize = 13.sp, color = muted, modifier = Modifier.weight(1f))
        }
        if (open && info.summary.isNotBlank()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, top = 3.dp, bottom = 4.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (light) Color.White else Color(0xFF1A1C24))
                    .padding(8.dp),
            ) {
                MarkdownBody(info.summary, streaming = false)
            }
        }
    }
}

@Composable
private fun DshNoticeRow(item: ChatTranscript.ChatItem, light: Boolean) {
    val isErr = item.text.contains("失败") || item.text.contains("错误") || item.sendFailed
    val dotColor = if (isErr) Color(0xFFDC2626) else Color(0xFF9CA3AF)
    val textColor = if (isErr) {
        if (light) Color(0xFFB91C1C) else Color(0xFFEF5350)
    } else {
        if (light) Color(0xFF6B7280) else MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (isErr) dotColor.copy(alpha = 0.08f) else Color.Transparent,
        border = if (isErr) BorderStroke(1.dp, dotColor.copy(alpha = 0.25f)) else null,
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = if (isErr) 10.dp else 2.dp, vertical = 6.dp),
        ) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(dotColor))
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
