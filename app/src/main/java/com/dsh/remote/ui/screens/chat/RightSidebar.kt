package com.dsh.remote.ui.screens.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material.icons.filled.UnfoldLess
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dsh.remote.gateway.ChatTranscript
import com.dsh.remote.gateway.LiveSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private val TrajPurple = Color(0xFFA855F7)
private val TrajOrange = Color(0xFFF59E0B)
private val TrajCyan = Color(0xFF06B6D4)
private val TrajRed = Color(0xFFF43F5E)
private val CtxMsgBlue = Color(0xFF3B82F6)
private val CtxSysSlate = Color(0xFF9CA3AF)

/** 右侧「性能用量」页签聚合模型，完整对齐 DSH 服务端三组面板（上下文已用 / 会话统计 / Token 用量）。 */
internal data class PerformanceUsageSummary(
    val turns: Int,
    val steps: Int,
    val modelMs: Long,
    val toolMs: Long,
    val avgTtftMs: Double?,
    val speedText: String?,
    val cacheHitPercent: Int?,
    val totalTokens: Long,
    val uncachedInputTokens: Long,
    val cacheReadTokens: Long,
    val cacheWriteTokens: Long,
    val outputTokens: Long,
    val contextUsedTokens: Long,
    val contextWindowTokens: Long,
    val compactionPercent: Int,
    val systemPromptTokens: Long,
    val toolDefTokens: Long,
    val conversationTokens: Long,
)

/** 从轨迹记录中按聊天视口当前停留的 `(turn, seq)` 匹配定位最接近的轨迹节点。 */
internal fun findAnchorTrajectoryRecord(
    records: List<TrajectoryModel.Record>,
    anchorTurn: Int?,
    anchorSeq: Int?,
): TrajectoryModel.Record? {
    if (records.isEmpty()) return null
    val turnPool = if (anchorTurn != null && anchorTurn > 0) {
        records.filter { it.turn == anchorTurn }.ifEmpty { records }
    } else {
        records
    }
    if (anchorSeq != null && anchorSeq > 0) {
        turnPool.firstOrNull { it.seq == anchorSeq }?.let { return it }
        turnPool.filter { it.seq >= anchorSeq }.minByOrNull { it.seq }?.let { return it }
        turnPool.minByOrNull { abs(it.seq - anchorSeq) }?.let { return it }
    }
    return if (anchorTurn != null && anchorTurn > 0) turnPool.last() else records.last()
}

/** 计算指定 `recordId` 在右侧轨迹 `LazyColumn` 中的扁平下标（含历史加载头部与各轮折叠状态）。 */
internal fun computeLazyItemIndexForRecord(
    visibleTurns: List<TrajectoryModel.TurnGroup>,
    recordId: String,
    hasMoreHistory: Boolean,
    isTurnCollapsed: (turnKey: Int, group: TrajectoryModel.TurnGroup) -> Boolean,
): Int? {
    var cursor = if (hasMoreHistory) 1 else 0
    if (visibleTurns.isEmpty()) return null
    visibleTurns.forEachIndexed { turnIdx, tg ->
        val turnKey = tg.turn ?: (-1000 - turnIdx)
        cursor += 1 // TurnHeaderCard
        val collapsed = isTurnCollapsed(turnKey, tg)
        if (!collapsed) {
            val posInTurn = tg.records.indexOfFirst { it.id == recordId }
            if (posInTurn >= 0) return cursor + posInTurn
            cursor += tg.records.size
        } else if (tg.records.any { it.id == recordId }) {
            // 理论上调用前会先展开所属轮次；保底返回该轮次标题位置
            return cursor - 1
        }
    }
    return null
}

/** 汇总 DSH 服务端投影统计与本地事件流，输出性能与用量三卡所需全量指标（纯函数，便于单测）。 */
internal fun computePerformanceUsage(
    ledger: TrajectoryModel.Ledger,
    events: List<ChatTranscript.Event>,
    items: List<ChatTranscript.ChatItem>,
    usage: LiveSession.SessionUsageStats?,
    turnsFallback: Int,
    stepsFallback: Int,
    speedTextFallback: String?,
    cacheHitTextFallback: String?,
    totalTextFallback: String?,
    activeContextWindow: Long?,
): PerformanceUsageSummary {
    val modelRecs = ledger.records.filter { it.kind == TrajectoryModel.RecordKind.MODEL }
    val toolRecs = ledger.records.filter { it.kind == TrajectoryModel.RecordKind.TOOL }

    val turns = maxOf(usage?.turns ?: 0, turnsFallback, ledger.turns.count { it.turn != null && it.turn > 0 })
    val steps = maxOf(usage?.steps ?: 0, stepsFallback, modelRecs.size)

    val modelMs = usage?.modelMs?.takeIf { it > 0L }
        ?: modelRecs.sumOf { it.durationMs ?: 0L }
    val toolMs = usage?.toolMs?.takeIf { it > 0L }
        ?: toolRecs.sumOf { it.durationMs ?: 0L }
    val avgTtftMs = usage?.avgTtftMs ?: extractAvgTtftFromEvents(events)
    val speedText = usage?.speedText ?: speedTextFallback

    val uncached = usage?.uncachedInputTokens?.takeIf { it > 0L }
        ?: modelRecs.sumOf { (it.inputTokens ?: 0).toLong() }
    val cacheRead = usage?.cacheReadTokens?.takeIf { it > 0L }
        ?: modelRecs.sumOf { (it.cacheReadTokens ?: 0).toLong() }
    val cacheWrite = usage?.cacheWriteTokens ?: modelRecs.sumOf { (it.cacheWriteTokens ?: 0).toLong() }
    val output = usage?.outputTokens?.takeIf { it > 0L }
        ?: modelRecs.sumOf { (it.outputTokens ?: 0).toLong() }

    val billed = uncached + cacheRead + cacheWrite
    val totalTokens = usage?.totalTokens?.takeIf { it > 0L } ?: (billed + output).takeIf { it > 0L }
        ?: parseCompactTokensText(totalTextFallback)

    val cacheHitPercent = usage?.cacheHitPercent ?: if (billed > 0L) {
        ((cacheRead * 100.0) / billed).roundToInt().coerceIn(0, 100)
    } else {
        parsePercentText(cacheHitTextFallback)
    }

    val ctxWindow = usage?.contextWindowTokens?.takeIf { it > 0L }
        ?: activeContextWindow?.takeIf { it > 0L }
        ?: 1_048_576L

    // 上下文当前占用：优先服务端上下文投影；其次取最近一次压缩之后的最新模型步总输入+输出
    val lastCompIdx = ledger.records.indexOfLast { it.kind == TrajectoryModel.RecordKind.COMPACTED }
    val postCompRecs = if (lastCompIdx >= 0) ledger.records.drop(lastCompIdx + 1) else ledger.records
    val latestModelInWindow = postCompRecs.lastOrNull { it.kind == TrajectoryModel.RecordKind.MODEL }
    val stepContextTokens = latestModelInWindow?.let { m ->
        (m.inputTokens ?: 0).toLong() +
            (m.cacheReadTokens ?: 0).toLong() +
            (m.cacheWriteTokens ?: 0).toLong() +
            (m.outputTokens ?: 0).toLong()
    }?.takeIf { it > 0L }
    val fallbackCharsTokens = if (stepContextTokens == null && items.isNotEmpty()) {
        val lastItemComp = items.indexOfLast { it.kind == ChatTranscript.Kind.Compaction }
        val activeItems = if (lastItemComp >= 0) items.drop(lastItemComp + 1) else items
        (activeItems.sumOf { (it.text.length + it.reasoning.length + it.toolResult.length).toLong() } / 3L)
    } else 0L

    val ctxUsed = usage?.contextUsedTokens?.takeIf { it > 0L }
        ?: stepContextTokens
        ?: fallbackCharsTokens

    val serverBreakdownSum = (usage?.systemPromptTokens ?: 0L) +
        (usage?.toolDefTokens ?: 0L) +
        (usage?.conversationTokens ?: 0L)
    val (sysTokens, toolDefTokens, convTokens) = if (serverBreakdownSum > 0L) {
        Triple(
            usage?.systemPromptTokens ?: 0L,
            usage?.toolDefTokens ?: 0L,
            usage?.conversationTokens ?: 0L,
        )
    } else if (ctxUsed > 0L) {
        val rawSys = (postCompRecs.filter { it.kind == TrajectoryModel.RecordKind.SYSTEM || it.kind == TrajectoryModel.RecordKind.CONTEXT }
            .sumOf { it.inputDetail.length.toLong() } / 3L).coerceAtMost((ctxUsed * 0.25).toLong())
        val rawConv = ((postCompRecs.filter {
            it.kind == TrajectoryModel.RecordKind.USER || it.kind == TrajectoryModel.RecordKind.MODEL || it.isToolCategory
        }.sumOf {
            (it.inputDetail.length + it.thinkingDetail.length + it.outputDetail.length).toLong()
        }) / 3L).coerceIn(0L, (ctxUsed - rawSys).coerceAtLeast(0L))
        Triple(rawSys, 0L, rawConv)
    } else {
        Triple(0L, 0L, 0L)
    }

    val compactPct = usage?.compactionPercent
        ?: if (ctxUsed > 0L && ctxWindow > 0L) ((ctxUsed * 100.0) / ctxWindow).roundToInt().coerceIn(0, 100) else 0

    return PerformanceUsageSummary(
        turns = turns,
        steps = steps,
        modelMs = modelMs,
        toolMs = toolMs,
        avgTtftMs = avgTtftMs,
        speedText = speedText,
        cacheHitPercent = cacheHitPercent,
        totalTokens = totalTokens,
        uncachedInputTokens = uncached,
        cacheReadTokens = cacheRead,
        cacheWriteTokens = cacheWrite,
        outputTokens = output,
        contextUsedTokens = ctxUsed,
        contextWindowTokens = ctxWindow,
        compactionPercent = compactPct,
        systemPromptTokens = sysTokens,
        toolDefTokens = toolDefTokens,
        conversationTokens = convTokens,
    )
}

private fun extractAvgTtftFromEvents(events: List<ChatTranscript.Event>): Double? {
    val samples = mutableListOf<Double>()
    for (e in events) {
        if (e.type != "assistant/message") continue
        val msg = e.data["message"] as? JsonObject
        val ttft = (e.data["ttftMs"] as? JsonPrimitive)?.doubleOrNull
            ?: (msg?.get("ttftMs") as? JsonPrimitive)?.doubleOrNull
        if (ttft != null && ttft > 0.0) samples += ttft
    }
    return if (samples.isEmpty()) null else samples.average()
}

private fun parsePercentText(text: String?): Int? {
    if (text.isNullOrBlank()) return null
    val digits = Regex("(\\d+)\\s*%").find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()
    return digits?.coerceIn(0, 100)
}

private fun parseCompactTokensText(text: String?): Long {
    if (text.isNullOrBlank()) return 0L
    val m = Regex("([0-9]+(?:\\.[0-9]+)?)\\s*([kKmM])?").find(text.trim()) ?: return 0L
    val num = m.groupValues[1].toDoubleOrNull() ?: return 0L
    val mul = when (m.groupValues.getOrElse(2) { "" }.lowercase(Locale.ROOT)) {
        "m" -> 1_000_000.0
        "k" -> 1_000.0
        else -> 1.0
    }
    return (num * mul).toLong()
}

internal fun formatCommaTokens(tokens: Long): String =
    NumberFormat.getIntegerInstance(Locale.US).format(tokens.coerceAtLeast(0L))

internal fun formatChineseDuration(ms: Long): String {
    if (ms <= 0L) return "0 秒"
    if (ms < 1000L) return "${ms} ms"
    val totalSec = ms / 1000L
    if (totalSec < 60L) {
        return if (ms < 10_000L) String.format(Locale.US, "%.1f 秒", ms / 1000.0)
        else "$totalSec 秒"
    }
    val m = totalSec / 60L
    val s = totalSec % 60L
    if (m < 60L) return "$m 分 $s 秒"
    val h = m / 60L
    val remM = m % 60L
    return "$h 小时 $remM 分 $s 秒"
}

internal fun formatWindowLabel(tokens: Long): String = when {
    tokens <= 0L -> "1M"
    tokens >= 1_000_000L -> {
        val m = tokens / 1_048_576.0
        if (abs(m - m.roundToInt()) < 0.08) "${m.roundToInt()}M"
        else String.format(Locale.US, "%.1fM", tokens / 1_000_000.0)
    }
    tokens >= 1_000L -> {
        val k = tokens / 1024.0
        if (abs(k - k.roundToInt()) < 0.08) "${k.roundToInt()}K"
        else "${(tokens / 1000.0).roundToInt()}K"
    }
    else -> "$tokens"
}

internal fun formatContextShort(tokens: Long): String = when {
    tokens <= 0L -> "0"
    tokens >= 1_000_000L -> String.format(Locale.US, "~%.2fM", tokens / 1_000_000.0)
    tokens >= 10_000L -> "~${(tokens / 1000.0).roundToInt()}K"
    tokens >= 1_000L -> String.format(Locale.US, "~%.1fK", tokens / 1000.0)
    else -> "$tokens"
}

/**
 * 右侧边栏：DSH 轨迹与性能用量面板
 * - 顶部切换表：「轨迹」/「性能用量」（持久化记住离开页签，关闭侧边栏与重进保持一致）
 * - 「轨迹」页签：常驻搜索框、工具栏、时间线点按滚动定位、# 卡片点击向下内嵌展开、打开自动定位至聊天位置
 * - 「性能用量」页签：对照 DSH 服务端展示 上下文已用 / 会话统计 / Token 用量 三卡
 * - 底部常驻：汇总指标 + 上下文长度与圆形距离压缩百分比指示器
 */
@Composable
internal fun ReplicaRightSidebar(
    modifier: Modifier = Modifier,
    events: List<ChatTranscript.Event> = emptyList(),
    items: List<ChatTranscript.ChatItem> = emptyList(),
    hasMoreHistory: Boolean = false,
    onLoadOlderHistory: () -> Unit = {},
    turns: Int = 0,
    steps: Int = 0,
    speedText: String? = null,
    cacheHitText: String? = null,
    totalText: String? = null,
    usageStats: LiveSession.SessionUsageStats? = null,
    activeContextWindow: Long? = null,
    selectedTab: String = "trajectory",
    onSelectTab: (String) -> Unit = {},
    anchorTurn: Int? = null,
    anchorSeq: Int? = null,
    hostLabel: String = "",
    hostHome: String = "",
    hostRemoteUrl: String? = null,
    sessionCwd: String = "",
    onFetchGatewaySystemStats: (suspend () -> Result<DeviceSystemStats>)? = null,
) {
    val sidebarMoving = com.dsh.remote.ui.screens.LocalSidebarMoving.current
    var ledger by remember { mutableStateOf(TrajectoryModel.build(emptyList(), emptyList())) }
    var perf by remember {
        mutableStateOf(
            computePerformanceUsage(
                ledger = ledger,
                events = emptyList(),
                items = emptyList(),
                usage = usageStats,
                turnsFallback = turns,
                stepsFallback = steps,
                speedTextFallback = speedText,
                cacheHitTextFallback = cacheHitText,
                totalTextFallback = totalText,
                activeContextWindow = activeContextWindow,
            ),
        )
    }
    var lastComputeAt by remember { mutableStateOf(0L) }
    LaunchedEffect(
        events,
        items,
        usageStats,
        turns,
        steps,
        speedText,
        cacheHitText,
        totalText,
        activeContextWindow,
        sidebarMoving,
    ) {
        if (sidebarMoving && ledger.records.isNotEmpty()) return@LaunchedEffect
        val now = System.currentTimeMillis()
        val elapsed = now - lastComputeAt
        if (ledger.records.isNotEmpty() && elapsed in 1..220) {
            delay(220 - elapsed)
        }
        val (builtLedger, builtPerf) = withContext(Dispatchers.Default) {
            val l = TrajectoryModel.build(events, items)
            val p = computePerformanceUsage(
                ledger = l,
                events = events,
                items = items,
                usage = usageStats,
                turnsFallback = turns,
                stepsFallback = steps,
                speedTextFallback = speedText,
                cacheHitTextFallback = cacheHitText,
                totalTextFallback = totalText,
                activeContextWindow = activeContextWindow,
            )
            l to p
        }
        lastComputeAt = System.currentTimeMillis()
        ledger = builtLedger
        perf = builtPerf
    }

    var showToolsBar by remember { mutableStateOf(false) }
    var actualDuration by remember { mutableStateOf(true) }
    var searchQuery by remember { mutableStateOf("") }
    var activeFilter by remember { mutableStateOf(TrajectoryModel.RecordFilter.ALL) }
    var allTurnsCollapsed by remember { mutableStateOf(false) }
    var expandToolsInline by remember { mutableStateOf(false) }
    var showSubCalls by remember { mutableStateOf(true) }
    val turnCollapsedOverrides = remember { mutableStateMapOf<Int, Boolean>() }
    val expandedRecordIds = remember { mutableStateMapOf<String, Boolean>() }
    var highlightedRecordId by remember { mutableStateOf<String?>(null) }
    var selectedTimelineRecordId by remember { mutableStateOf<String?>(null) }
    var pendingScrollRecordId by remember { mutableStateOf<String?>(null) }
    var pendingAnimateScroll by remember { mutableStateOf(true) }
    var positionedOnOpen by remember { mutableStateOf(false) }

    val trajListState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()

    val visibleTurns = remember(ledger, activeFilter, searchQuery, showSubCalls) {
        ledger.turns.mapNotNull { tg ->
            val filteredRecords = tg.records.filter { r ->
                (showSubCalls || r.kind != TrajectoryModel.RecordKind.SUBTOOL) &&
                    r.matchesFilter(activeFilter) &&
                    r.matchesQuery(searchQuery)
            }
            if (filteredRecords.isEmpty()) null else tg.copy(records = filteredRecords)
        }
    }
    val timelineRecords = remember(visibleTurns) { visibleTurns.flatMap { it.records } }

    // 每次打开右侧边栏进入「轨迹」页签时，根据主聊天视口位置定位到对应轨迹节点
    LaunchedEffect(selectedTab, ledger.records, anchorTurn, anchorSeq) {
        if (selectedTab != "trajectory" || positionedOnOpen || visibleTurns.isEmpty()) return@LaunchedEffect
        val target = findAnchorTrajectoryRecord(
            records = timelineRecords.ifEmpty { ledger.records },
            anchorTurn = anchorTurn,
            anchorSeq = anchorSeq,
        )
        if (target != null) {
            val turnIdx = visibleTurns.indexOfFirst { tg -> tg.records.any { it.id == target.id } }
            if (turnIdx >= 0) {
                val turnKey = visibleTurns[turnIdx].turn ?: (-1000 - turnIdx)
                turnCollapsedOverrides[turnKey] = false
                highlightedRecordId = target.id
                selectedTimelineRecordId = target.id
                pendingAnimateScroll = false
                pendingScrollRecordId = target.id
            }
        }
        positionedOnOpen = true
    }

    // 待滚动目标执行器：等待轮次展开重组完成后精准滚至目标 # 卡片
    LaunchedEffect(pendingScrollRecordId, visibleTurns, turnCollapsedOverrides.toMap()) {
        val targetId = pendingScrollRecordId ?: return@LaunchedEffect
        val flatIdx = computeLazyItemIndexForRecord(
            visibleTurns = visibleTurns,
            recordId = targetId,
            hasMoreHistory = hasMoreHistory,
        ) { turnKey, _ ->
            turnCollapsedOverrides[turnKey] ?: allTurnsCollapsed
        }
        if (flatIdx != null && flatIdx >= 0) {
            if (pendingAnimateScroll) {
                trajListState.animateScrollToItem(flatIdx)
            } else {
                trajListState.scrollToItem(flatIdx)
            }
        }
        pendingScrollRecordId = null
    }

    Column(
        modifier = modifier
            .fillMaxWidth(0.84f)
            .fillMaxHeight()
            .navigationBarsPadding()
            .background(Color.Transparent)
            .padding(start = 16.dp, end = 14.dp, top = 8.dp, bottom = 10.dp),
    ) {
        // 简约顶栏：「轨迹 / 性能」分段切换 + 右侧轻量检索与折叠图标
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Box(modifier = Modifier.weight(1f)) {
                RightSidebarModeTabs(
                    selectedTab = selectedTab,
                    onSelectTab = onSelectTab,
                )
            }
            if (selectedTab != "usage") {
                Spacer(Modifier.width(6.dp))
                val filterActive = showToolsBar || searchQuery.isNotBlank() || activeFilter != TrajectoryModel.RecordFilter.ALL
                Surface(
                    shape = CircleShape,
                    color = if (filterActive) LinkBlue.copy(alpha = 0.14f) else SurfaceWhite,
                    border = BorderStroke(1.dp, if (filterActive) LinkBlue.copy(alpha = 0.45f) else BorderLight.copy(alpha = 0.6f)),
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .clickable { showToolsBar = !showToolsBar },
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Filled.Search,
                            contentDescription = "搜索与筛选",
                            tint = if (filterActive) LinkBlue else TextGray,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
                Spacer(Modifier.width(6.dp))
                Surface(
                    shape = CircleShape,
                    color = if (allTurnsCollapsed) LinkBlue.copy(alpha = 0.14f) else SurfaceWhite,
                    border = BorderStroke(1.dp, if (allTurnsCollapsed) LinkBlue.copy(alpha = 0.45f) else BorderLight.copy(alpha = 0.6f)),
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .clickable {
                            allTurnsCollapsed = !allTurnsCollapsed
                            turnCollapsedOverrides.clear()
                        },
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (allTurnsCollapsed) Icons.Filled.UnfoldMore else Icons.Filled.UnfoldLess,
                            contentDescription = if (allTurnsCollapsed) "展开全部轮次" else "收起全部轮次",
                            tint = if (allTurnsCollapsed) LinkBlue else TextGray,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))

        if (selectedTab == "usage") {
            PerformanceUsageTab(
                perf = perf,
                hostLabel = hostLabel,
                hostRemoteUrl = hostRemoteUrl,
                onFetchGatewaySystemStats = onFetchGatewaySystemStats,
                modifier = Modifier.weight(1f),
            )
        } else {
            // 按需展开的简约检索/过滤条：默认隐藏，最大化轨迹视野
            if (showToolsBar || searchQuery.isNotBlank() || activeFilter != TrajectoryModel.RecordFilter.ALL) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(SurfaceWhite)
                            .border(1.dp, BorderLight.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                    ) {
                        Icon(Icons.Filled.Search, contentDescription = null, tint = LinkBlue, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(6.dp))
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            singleLine = true,
                            cursorBrush = SolidColor(LinkBlue),
                            textStyle = TextStyle(color = TextWhite, fontSize = 12.5.sp),
                            modifier = Modifier.weight(1f),
                            decorationBox = { inner ->
                                if (searchQuery.isEmpty()) Text("搜索工具、思考或 #序号…", color = TextGray, fontSize = 12.5.sp)
                                inner()
                            },
                        )
                        if (searchQuery.isNotEmpty()) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = "清空",
                                tint = TextGray,
                                modifier = Modifier.size(15.dp).clickable { searchQuery = "" },
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                    ) {
                        LegendFilterPill("全部", null, null, activeFilter == TrajectoryModel.RecordFilter.ALL) {
                            activeFilter = TrajectoryModel.RecordFilter.ALL
                        }
                        LegendFilterPill("模型", TraceRunningBlue, AgentTraceGlyph.THINKING_REASONING, activeFilter == TrajectoryModel.RecordFilter.MODEL) {
                            activeFilter = toggleFilter(activeFilter, TrajectoryModel.RecordFilter.MODEL)
                        }
                        LegendFilterPill("工具", TraceSuccessGreen, AgentTraceGlyph.TOOL_CALLING, activeFilter == TrajectoryModel.RecordFilter.TOOL) {
                            activeFilter = toggleFilter(activeFilter, TrajectoryModel.RecordFilter.TOOL)
                        }
                        if (ledger.errorCount > 0) {
                            LegendFilterPill("错误 (${ledger.errorCount})", TraceErrorRed, AgentTraceGlyph.ERROR_EXCEPTION, activeFilter == TrajectoryModel.RecordFilter.ERROR) {
                                activeFilter = toggleFilter(activeFilter, TrajectoryModel.RecordFilter.ERROR)
                            }
                        }
                        ToolbarChip(
                            icon = AgentTraceGlyph.TOOL_CALLING.imageVector,
                            label = "详参",
                            active = expandToolsInline,
                            onClick = { expandToolsInline = !expandToolsInline },
                        )
                        ToolbarChip(
                            icon = AgentTraceGlyph.SUBAGENT_DELEGATION.imageVector,
                            label = "子调用",
                            active = showSubCalls,
                            onClick = { showSubCalls = !showSubCalls },
                        )
                    }
                }
            }

            // 精简时间分布条（无多余重边框与重复图例，点击直接跳转到对应节点）
            if (timelineRecords.isNotEmpty()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp)
                        .height(10.dp),
                ) {
                    val shown = timelineRecords.takeLast(44)
                    shown.forEach { rec ->
                        val w = if (actualDuration) {
                            ((rec.durationMs ?: 120L).coerceIn(100L, 12000L)).toFloat()
                        } else 1f
                        val isSelectedBlock = selectedTimelineRecordId == rec.id
                        Box(
                            modifier = Modifier
                                .weight(w)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(3.dp))
                                .background(recordColor(rec))
                                .then(
                                    if (isSelectedBlock) Modifier.border(1.5.dp, TextWhite, RoundedCornerShape(3.dp))
                                    else Modifier,
                                )
                                .clickable {
                                    selectedTimelineRecordId = rec.id
                                    highlightedRecordId = rec.id
                                    val turnIdx = visibleTurns.indexOfFirst { tg -> tg.records.any { it.id == rec.id } }
                                    if (turnIdx >= 0) {
                                        val turnKey = visibleTurns[turnIdx].turn ?: (-1000 - turnIdx)
                                        val wasCollapsed = turnCollapsedOverrides[turnKey] ?: allTurnsCollapsed
                                        if (wasCollapsed) {
                                            turnCollapsedOverrides[turnKey] = false
                                            pendingAnimateScroll = true
                                            pendingScrollRecordId = rec.id
                                        } else {
                                            val idx = computeLazyItemIndexForRecord(
                                                visibleTurns = visibleTurns,
                                                recordId = rec.id,
                                                hasMoreHistory = hasMoreHistory,
                                            ) { tk, _ ->
                                                turnCollapsedOverrides[tk] ?: allTurnsCollapsed
                                            }
                                            if (idx != null) {
                                                coroutineScope.launch { trajListState.animateScrollToItem(idx) }
                                            }
                                        }
                                    }
                                },
                        )
                    }
                }
            }

            // 5. 分轮次事件账本（LazyColumn）：SVG 节点 + 垂直时间连线，点击任意 # 卡片向下展开详单
            LazyColumn(
                state = trajListState,
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(0.dp),
            ) {
                if (hasMoreHistory) {
                    item(key = "traj-load-older") {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = SurfaceWhite,
                            border = BorderStroke(1.dp, BorderLight),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 8.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(onClick = onLoadOlderHistory),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                                modifier = Modifier.padding(vertical = 8.dp),
                            ) {
                                Icon(Icons.Filled.History, contentDescription = null, tint = LinkBlue, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("加载更早的历史轨迹", fontSize = 12.5.sp, color = LinkBlue, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }

                if (visibleTurns.isEmpty()) {
                    item(key = "traj-empty") {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = SurfaceWhite,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = if (ledger.records.isEmpty()) "暂无轨迹（发送消息或加载历史后显示实时时间线）" else "当前筛选下无匹配轨迹",
                                color = TextGray,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(14.dp),
                            )
                        }
                    }
                }

                visibleTurns.forEachIndexed { turnIdx, tg ->
                    val turnKey = tg.turn ?: (-1000 - turnIdx)
                    val collapsed = turnCollapsedOverrides[turnKey] ?: allTurnsCollapsed
                    item(key = "th#$turnIdx#${tg.turn}") {
                        TurnHeaderCard(
                            group = tg,
                            collapsed = collapsed,
                            onToggle = { turnCollapsedOverrides[turnKey] = !collapsed },
                            modifier = Modifier.padding(top = if (turnIdx > 0) 6.dp else 0.dp, bottom = 8.dp),
                        )
                    }
                    if (!collapsed) {
                        itemsIndexed(tg.records, key = { idx, r -> "${r.id}#$idx" }) { recIdx, rec ->
                            val isExpanded = expandedRecordIds[rec.id] == true
                            TrajectoryRecordRow(
                                record = rec,
                                isLastInTurn = recIdx == tg.records.lastIndex,
                                isExpanded = isExpanded,
                                isHighlighted = highlightedRecordId == rec.id,
                                expandToolInline = expandToolsInline,
                                onToggleExpand = {
                                    expandedRecordIds[rec.id] = !isExpanded
                                    highlightedRecordId = rec.id
                                    selectedTimelineRecordId = rec.id
                                },
                            )
                        }
                    }
                }
            }
        }

        if (selectedTab != "usage") {
            Spacer(Modifier.height(8.dp))

            // 6. 底部汇总 + 上下文长度 & 圆形距离压缩百分比（仅轨迹页展示；性能用量页已一页完整呈现全部指标）
            BottomStatsAndContextBar(
                ledger = ledger,
                perf = perf,
                onContextRingClick = { onSelectTab("usage") },
            )
        }
    }
}

@Composable
private fun RightSidebarModeTabs(
    selectedTab: String,
    onSelectTab: (String) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = ChipBg,
        border = BorderStroke(1.dp, BorderLight.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(3.dp),
        ) {
            SidebarModeTabPill(
                icon = Icons.Filled.Timeline,
                label = "轨迹",
                selected = selectedTab != "usage",
                modifier = Modifier.weight(1f),
                onClick = { onSelectTab("trajectory") },
            )
            SidebarModeTabPill(
                icon = Icons.Filled.Speed,
                label = "性能用量",
                selected = selectedTab == "usage",
                modifier = Modifier.weight(1f),
                onClick = { onSelectTab("usage") },
            )
        }
    }
}

@Composable
private fun SidebarModeTabPill(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(9.dp),
        color = if (selected) SurfaceWhite else Color.Transparent,
        border = if (selected) BorderStroke(1.dp, BorderLight.copy(alpha = 0.8f)) else null,
        modifier = modifier
            .clip(RoundedCornerShape(9.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(vertical = 7.dp, horizontal = 8.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) LinkBlue else TextGray,
                modifier = Modifier.size(15.dp),
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = label,
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) TextWhite else TextGray,
            )
        }
    }
}

internal enum class UsageLayoutTier {
    COMFORTABLE,
    COMPACT,
    ULTRA_COMPACT,
}

/**
 * 性能用量页自适应密度档位（根据实际视口高度、宽度与字体缩放动态决定）：
 * - 常规手机：一页完整展示全部四张卡片（主机信息 / 上下文已用 / 会话统计 / Token 用量），无需滚动
 * - 小屏 / 超小屏：逐级收紧边距、圆环直径与字号，尽最大可能仍一页展示；极端超小屏由 verticalScroll 兜底不截断
 */
internal data class UsagePageLayoutSpec(
    val tier: UsageLayoutTier,
    val cardGapDp: Float,
    val cardPadHDp: Float,
    val cardPadVDp: Float,
    val dividerPadVDp: Float,
    val ringSizeDp: Float,
    val ringStrokeDp: Float,
    val titleFontSp: Float,
    val metricLabelSp: Float,
    val metricValueSp: Float,
    val barHeightDp: Float,
)

internal fun computeUsageLayoutSpec(
    availHeightDp: Float,
    availWidthDp: Float,
    fontScale: Float = 1f,
): UsagePageLayoutSpec {
    val safeScale = fontScale.coerceIn(0.85f, 2.0f)
    val effectiveH = availHeightDp / safeScale
    return when {
        effectiveH >= 560f && availWidthDp >= 280f -> UsagePageLayoutSpec(
            tier = UsageLayoutTier.COMFORTABLE,
            cardGapDp = 9f,
            cardPadHDp = 13f,
            cardPadVDp = 10f,
            dividerPadVDp = 7f,
            ringSizeDp = 48f,
            ringStrokeDp = 4.6f,
            titleFontSp = 13f,
            metricLabelSp = 11.5f,
            metricValueSp = 12f,
            barHeightDp = 6f,
        )
        effectiveH >= 435f && availWidthDp >= 235f -> UsagePageLayoutSpec(
            tier = UsageLayoutTier.COMPACT,
            cardGapDp = 7f,
            cardPadHDp = 11f,
            cardPadVDp = 8f,
            dividerPadVDp = 5.5f,
            ringSizeDp = 41f,
            ringStrokeDp = 4.1f,
            titleFontSp = 12.5f,
            metricLabelSp = 11f,
            metricValueSp = 11.5f,
            barHeightDp = 5.5f,
        )
        else -> UsagePageLayoutSpec(
            tier = UsageLayoutTier.ULTRA_COMPACT,
            cardGapDp = 5f,
            cardPadHDp = 9f,
            cardPadVDp = 6.5f,
            dividerPadVDp = 4.5f,
            ringSizeDp = 35f,
            ringStrokeDp = 3.6f,
            titleFontSp = 12f,
            metricLabelSp = 10.5f,
            metricValueSp = 11f,
            barHeightDp = 5f,
        )
    }
}

@Composable
private fun PerformanceUsageTab(
    perf: PerformanceUsageSummary,
    hostLabel: String = "",
    hostRemoteUrl: String? = null,
    onFetchGatewaySystemStats: (suspend () -> Result<DeviceSystemStats>)? = null,
    modifier: Modifier = Modifier,
) {
    val sidebarMoving = com.dsh.remote.ui.screens.LocalSidebarMoving.current
    var deviceStats by remember(onFetchGatewaySystemStats) { mutableStateOf<DeviceSystemStats?>(null) }
    var statsError by remember(onFetchGatewaySystemStats) { mutableStateOf<String?>(null) }

    LaunchedEffect(onFetchGatewaySystemStats, sidebarMoving) {
        if (onFetchGatewaySystemStats == null) {
            deviceStats = null
            statsError = null
            return@LaunchedEffect
        }
        while (isActive) {
            if (!sidebarMoving) {
                onFetchGatewaySystemStats()
                    .onSuccess { stats ->
                        deviceStats = stats
                        statsError = null
                    }
                    .onFailure { err ->
                        statsError = err.message ?: "网关系统信息获取失败"
                    }
            }
            delay(2_500L)
        }
    }

    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val layoutSpec = computeUsageLayoutSpec(
            availHeightDp = maxHeight.value,
            availWidthDp = maxWidth.value,
            fontScale = fontScale,
        )
        // 一页完整呈现四张核心卡片；超小屏或特大字体自动切换更紧凑档位并由 verticalScroll 兜底防截断
        Column(
            verticalArrangement = Arrangement.spacedBy(layoutSpec.cardGapDp.dp),
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
        ) {
            // 卡片 1：网关宿主机实时状态（CPU / 内存 / 磁盘 / 运行时长与启动时间）
            GatewayHostSystemCard(
                stats = deviceStats,
                errorMessage = statsError,
                hostLabel = hostLabel,
                hostRemoteUrl = hostRemoteUrl,
                compact = true,
                layoutSpec = layoutSpec,
            )

            // 卡片 2：上下文已用（占比 + 分段进度条 + 三项明细）
            BotContextUsageCard(
                perf = perf,
                compact = true,
                layoutSpec = layoutSpec,
            )

            // 卡片 3：会话统计（2×2 紧凑网格：模型用时 / 工具用时 / 首字 TTFT / 输出速度 TPS）
            SessionStatsCompactCard(
                perf = perf,
                layoutSpec = layoutSpec,
            )

            // 卡片 4：Token 用量（总 Token + 2×2 紧凑网格）
            BotTokenUsageCard(
                perf = perf,
                compact = true,
                layoutSpec = layoutSpec,
            )
        }
    }
}

@Composable
private fun SessionStatsCompactCard(
    perf: PerformanceUsageSummary,
    layoutSpec: UsagePageLayoutSpec,
    modifier: Modifier = Modifier,
) {
    val isUltra = layoutSpec.tier == UsageLayoutTier.ULTRA_COMPACT
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = SurfaceWhite,
        border = BorderStroke(1.dp, BorderLight.copy(alpha = 0.72f)),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier.padding(
                horizontal = layoutSpec.cardPadHDp.dp,
                vertical = layoutSpec.cardPadVDp.dp,
            ),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Icon(
                    Icons.Filled.Speed,
                    contentDescription = null,
                    tint = TextWhite,
                    modifier = Modifier.size(if (isUltra) 13.5.dp else 14.5.dp),
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = "会话统计",
                    fontSize = layoutSpec.titleFontSp.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextWhite,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "${perf.turns} 轮 ${perf.steps} 步",
                    fontSize = layoutSpec.metricValueSp.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace,
                    color = TextWhite,
                    maxLines = 1,
                )
            }
            HorizontalDivider(
                Modifier.padding(vertical = layoutSpec.dividerPadVDp.dp),
                color = BorderLight.copy(alpha = 0.62f),
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(if (isUltra) 6.dp else 10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                CompactMetricPair(
                    label = "模型用时",
                    value = formatChineseDuration(perf.modelMs),
                    labelSp = layoutSpec.metricLabelSp,
                    valueSp = layoutSpec.metricValueSp,
                    modifier = Modifier.weight(1f),
                )
                CompactMetricPair(
                    label = "工具用时",
                    value = formatChineseDuration(perf.toolMs),
                    labelSp = layoutSpec.metricLabelSp,
                    valueSp = layoutSpec.metricValueSp,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(if (isUltra) 3.dp else 4.5.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(if (isUltra) 6.dp else 10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                CompactMetricPair(
                    label = "首字 TTFT",
                    value = perf.avgTtftMs?.let { formatChineseDuration(it.roundToInt().toLong()) } ?: "—",
                    labelSp = layoutSpec.metricLabelSp,
                    valueSp = layoutSpec.metricValueSp,
                    modifier = Modifier.weight(1f),
                )
                CompactMetricPair(
                    label = "速度 TPS",
                    value = perf.speedText ?: "—",
                    labelSp = layoutSpec.metricLabelSp,
                    valueSp = layoutSpec.metricValueSp,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/**
 * 上下文已用卡片（支持根据屏幕尺寸自适应的一页紧凑展示）。
 */
@Composable
internal fun BotContextUsageCard(
    perf: PerformanceUsageSummary,
    compact: Boolean = false,
    layoutSpec: UsagePageLayoutSpec? = null,
    modifier: Modifier = Modifier,
) {
    val padH = (layoutSpec?.cardPadHDp ?: if (compact) 12f else 14f).dp
    val padV = (layoutSpec?.cardPadVDp ?: if (compact) 9f else 14f).dp
    val isUltra = layoutSpec?.tier == UsageLayoutTier.ULTRA_COMPACT
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = SurfaceWhite,
        border = BorderStroke(1.dp, BorderLight.copy(alpha = if (compact) 0.72f else 1f)),
        modifier = modifier.fillMaxWidth(),
    ) {
        if (compact) {
            Column(Modifier.padding(horizontal = padH, vertical = padV)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("上下文已用", fontSize = (layoutSpec?.titleFontSp ?: 12f).sp, color = TextGray)
                    Spacer(Modifier.width(5.dp))
                    Text(
                        "${perf.compactionPercent}%",
                        fontSize = ((layoutSpec?.titleFontSp ?: 12.5f) + 0.5f).sp,
                        fontWeight = FontWeight.SemiBold,
                        color = TextWhite,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        "${formatContextShort(perf.contextUsedTokens)} / ${formatWindowLabel(perf.contextWindowTokens)}",
                        fontSize = (layoutSpec?.metricValueSp ?: 11.5f).sp,
                        fontFamily = FontFamily.Monospace,
                        color = TextWhite,
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.height(if (isUltra) 4.5.dp else 6.dp))
                SegmentedContextBar(
                    totalWindow = perf.contextWindowTokens,
                    usedTotal = perf.contextUsedTokens,
                    systemTokens = perf.systemPromptTokens,
                    toolTokens = perf.toolDefTokens,
                    conversationTokens = perf.conversationTokens,
                    barHeight = (layoutSpec?.barHeightDp ?: 5.5f).dp,
                )
                Spacer(Modifier.height(if (isUltra) 5.dp else 7.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(if (isUltra) 4.dp else 6.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    CompactContextLegendCell(CtxSysSlate, "系统提示词", formatContextShort(perf.systemPromptTokens), isUltra, Modifier.weight(1f))
                    CompactContextLegendCell(TrajPurple, "工具定义", formatContextShort(perf.toolDefTokens), isUltra, Modifier.weight(1f))
                    CompactContextLegendCell(CtxMsgBlue, "对话消息", formatContextShort(perf.conversationTokens), isUltra, Modifier.weight(1f))
                }
            }
        } else {
            Column(Modifier.padding(14.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("上下文已用", fontSize = 13.sp, color = TextGray)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "${perf.compactionPercent}%",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = TextWhite,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        "${formatContextShort(perf.contextUsedTokens)} / ${formatWindowLabel(perf.contextWindowTokens)}",
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace,
                        color = TextWhite,
                    )
                }

                Spacer(Modifier.height(10.dp))
                SegmentedContextBar(
                    totalWindow = perf.contextWindowTokens,
                    usedTotal = perf.contextUsedTokens,
                    systemTokens = perf.systemPromptTokens,
                    toolTokens = perf.toolDefTokens,
                    conversationTokens = perf.conversationTokens,
                )
                Spacer(Modifier.height(12.dp))

                ContextLegendRow(CtxSysSlate, "系统提示词", formatContextShort(perf.systemPromptTokens))
                Spacer(Modifier.height(6.dp))
                ContextLegendRow(TrajPurple, "工具定义", formatContextShort(perf.toolDefTokens))
                Spacer(Modifier.height(6.dp))
                ContextLegendRow(CtxMsgBlue, "对话消息", formatContextShort(perf.conversationTokens))
            }
        }
    }
}

@Composable
private fun CompactContextLegendCell(
    dotColor: Color,
    label: String,
    value: String,
    ultraCompact: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Column(
        horizontalAlignment = Alignment.Start,
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(ChipBg.copy(alpha = 0.65f))
            .padding(horizontal = if (ultraCompact) 5.dp else 7.dp, vertical = if (ultraCompact) 3.dp else 4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(if (ultraCompact) 5.5.dp else 6.5.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(dotColor),
            )
            Spacer(Modifier.width(if (ultraCompact) 3.dp else 4.dp))
            Text(
                text = label,
                fontSize = if (ultraCompact) 9.5.sp else 10.sp,
                color = TextGray,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(1.dp))
        Text(
            text = value,
            fontSize = if (ultraCompact) 11.sp else 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace,
            color = TextWhite,
            maxLines = 1,
        )
    }
}

/**
 * Token 用量卡片（支持根据屏幕尺寸自适应的一页紧凑展示）。
 */
@Composable
internal fun BotTokenUsageCard(
    perf: PerformanceUsageSummary,
    compact: Boolean = false,
    layoutSpec: UsagePageLayoutSpec? = null,
    showInlineMeta: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val padH = (layoutSpec?.cardPadHDp ?: if (compact) 12f else 14f).dp
    val padV = (layoutSpec?.cardPadVDp ?: if (compact) 9f else 14f).dp
    val divV = (layoutSpec?.dividerPadVDp ?: 6f).dp
    val titleSp = layoutSpec?.titleFontSp ?: 12.5f
    val labelSp = layoutSpec?.metricLabelSp ?: 11f
    val valueSp = layoutSpec?.metricValueSp ?: 11.5f
    val isUltra = layoutSpec?.tier == UsageLayoutTier.ULTRA_COMPACT
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = SurfaceWhite,
        border = BorderStroke(1.dp, BorderLight.copy(alpha = if (compact) 0.72f else 1f)),
        modifier = modifier.fillMaxWidth(),
    ) {
        if (compact) {
            Column(Modifier.padding(horizontal = padH, vertical = padV)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Icon(
                        Icons.Filled.Storage,
                        contentDescription = null,
                        tint = TextWhite,
                        modifier = Modifier.size(if (isUltra) 13.dp else 14.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text("Token 用量", fontSize = titleSp.sp, fontWeight = FontWeight.SemiBold, color = TextWhite)
                    val meta = buildList {
                        if (perf.turns > 0 || perf.steps > 0) add("${perf.turns}轮${perf.steps}步")
                        perf.speedText?.takeIf { it.isNotBlank() }?.let { add(it) }
                    }.joinToString(" · ")
                    if (meta.isNotBlank() && showInlineMeta) {
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = meta,
                            fontSize = 10.sp,
                            color = TextGray,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                    Spacer(Modifier.width(4.dp))
                    Text(
                        "${formatCommaTokens(perf.totalTokens)} tok",
                        fontSize = valueSp.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace,
                        color = TextWhite,
                        maxLines = 1,
                    )
                }
                HorizontalDivider(Modifier.padding(vertical = divV), color = BorderLight.copy(alpha = 0.6f))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(if (isUltra) 6.dp else 10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    CompactMetricPair(
                        label = "缓存命中",
                        value = perf.cacheHitPercent?.let { "$it%" } ?: "—",
                        labelSp = labelSp,
                        valueSp = valueSp,
                        modifier = Modifier.weight(1f),
                    )
                    CompactMetricPair(
                        label = "未缓存输入",
                        value = formatCommaTokens(perf.uncachedInputTokens),
                        labelSp = labelSp,
                        valueSp = valueSp,
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(if (isUltra) 3.dp else 4.5.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(if (isUltra) 6.dp else 10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    CompactMetricPair(
                        label = "缓存读取",
                        value = formatCommaTokens(perf.cacheReadTokens),
                        labelSp = labelSp,
                        valueSp = valueSp,
                        modifier = Modifier.weight(1f),
                    )
                    CompactMetricPair(
                        label = "输出",
                        value = formatCommaTokens(perf.outputTokens),
                        labelSp = labelSp,
                        valueSp = valueSp,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (perf.cacheWriteTokens > 0L) {
                    Spacer(Modifier.height(if (isUltra) 3.dp else 4.5.dp))
                    CompactMetricPair(
                        label = "缓存写入",
                        value = "${formatCommaTokens(perf.cacheWriteTokens)} tok",
                        labelSp = labelSp,
                        valueSp = valueSp,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        } else {
            Column(Modifier.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.Storage, contentDescription = null, tint = TextWhite, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Token 用量", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextWhite, modifier = Modifier.weight(1f))
                    Text(
                        "${formatCommaTokens(perf.totalTokens)} tok",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace,
                        color = TextWhite,
                    )
                }
                HorizontalDivider(Modifier.padding(vertical = 10.dp), color = BorderLight.copy(alpha = 0.7f))
                UsageStatRow("缓存命中", perf.cacheHitPercent?.let { "$it%" } ?: "—")
                Spacer(Modifier.height(8.dp))
                UsageStatRow("未缓存输入", "${formatCommaTokens(perf.uncachedInputTokens)} tok")
                Spacer(Modifier.height(8.dp))
                UsageStatRow("缓存读取", "${formatCommaTokens(perf.cacheReadTokens)} tok")
                if (perf.cacheWriteTokens > 0L) {
                    Spacer(Modifier.height(8.dp))
                    UsageStatRow("缓存写入", "${formatCommaTokens(perf.cacheWriteTokens)} tok")
                }
                Spacer(Modifier.height(8.dp))
                UsageStatRow("输出", "${formatCommaTokens(perf.outputTokens)} tok")
            }
        }
    }
}

@Composable
private fun CompactMetricPair(
    label: String,
    value: String,
    labelSp: Float = 11f,
    valueSp: Float = 11.5f,
    modifier: Modifier = Modifier,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier,
    ) {
        Text(
            text = label,
            fontSize = labelSp.sp,
            color = TextGray,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = value,
            fontSize = valueSp.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Medium,
            color = TextWhite,
            maxLines = 1,
        )
    }
}

/**
 * 统一网关主机信息卡片：数据 100% 来自网关 `/botmode/api/system`（含 CPU / 内存 / 磁盘 / 开机时长与电脑启动时间）。
 */
@Composable
internal fun GatewayHostSystemCard(
    stats: DeviceSystemStats?,
    errorMessage: String? = null,
    hostLabel: String = "",
    hostRemoteUrl: String? = null,
    compact: Boolean = false,
    layoutSpec: UsagePageLayoutSpec? = null,
    modifier: Modifier = Modifier,
) {
    val resolvedHost = stats?.hostLabel?.takeIf { it.isNotBlank() }
        ?: hostLabel.takeIf { it.isNotBlank() }
        ?: hostRemoteUrl?.removePrefix("https://")?.removePrefix("http://")?.substringBefore('/')?.takeIf { it.isNotBlank() }
    val bootTimeStr = remember(stats?.bootTimeIso, compact) {
        formatBootTimeLocal(stats?.bootTimeIso, compact = compact)
    }
    val uptimeStr = stats?.let { s ->
        s.uptimeFormatted?.takeIf { it.isNotBlank() } ?: formatUptimeDuration(s.uptimeMs)
    }
    val isLive = stats != null
    val statusColor = when {
        isLive -> Color(0xFF10B981)
        !errorMessage.isNullOrBlank() -> TrajOrange
        else -> TextGray
    }
    val statusText = when {
        isLive -> "网关实时"
        !errorMessage.isNullOrBlank() -> "待连接"
        else -> "获取中"
    }
    val padH = (layoutSpec?.cardPadHDp ?: if (compact) 12f else 14f).dp
    val padV = (layoutSpec?.cardPadVDp ?: if (compact) 9f else 14f).dp
    val divV = (layoutSpec?.dividerPadVDp ?: if (compact) 6f else 10f).dp
    val titleSp = layoutSpec?.titleFontSp ?: if (compact) 12.5f else 14f
    val isUltra = layoutSpec?.tier == UsageLayoutTier.ULTRA_COMPACT

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = SurfaceWhite,
        border = BorderStroke(1.dp, BorderLight.copy(alpha = if (compact) 0.72f else 1f)),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = padH, vertical = padV)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Icon(
                    Icons.Filled.Memory,
                    contentDescription = null,
                    tint = TextWhite,
                    modifier = Modifier.size(if (isUltra) 13.dp else if (compact) 14.dp else 16.dp),
                )
                Spacer(Modifier.width(if (compact) 5.dp else 6.dp))
                Text(
                    text = "主机信息",
                    fontSize = titleSp.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextWhite,
                )
                if (resolvedHost != null) {
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = resolvedHost,
                        fontSize = if (isUltra) 10.sp else if (compact) 10.5.sp else 11.5.sp,
                        color = TextGray,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
                Spacer(Modifier.width(5.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(statusColor.copy(alpha = 0.14f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(5.5.dp)
                            .clip(CircleShape)
                            .background(statusColor),
                    )
                    Spacer(Modifier.width(3.5.dp))
                    Text(statusText, fontSize = 10.sp, fontWeight = FontWeight.Medium, color = statusColor)
                }
            }

            HorizontalDivider(
                Modifier.padding(vertical = divV),
                color = BorderLight.copy(alpha = 0.65f),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(if (isUltra) 4.dp else if (compact) 6.dp else 8.dp),
            ) {
                UsageRingGauge(
                    percent = stats?.cpuPercent ?: 0,
                    label = "CPU",
                    detail = stats?.let { "${it.cpuCores} 核" } ?: "—",
                    compact = compact,
                    ringSizeOverrideDp = layoutSpec?.ringSizeDp,
                    strokeOverrideDp = layoutSpec?.ringStrokeDp,
                    ultraCompact = isUltra,
                    modifier = Modifier.weight(1f),
                )
                UsageRingGauge(
                    percent = stats?.memoryPercent ?: 0,
                    label = "内存",
                    detail = stats?.let {
                        "${formatBytesCompact(it.memoryUsedBytes)}/${formatBytesCompact(it.memoryTotalBytes)}"
                    } ?: "—",
                    compact = compact,
                    ringSizeOverrideDp = layoutSpec?.ringSizeDp,
                    strokeOverrideDp = layoutSpec?.ringStrokeDp,
                    ultraCompact = isUltra,
                    modifier = Modifier.weight(1f),
                )
                UsageRingGauge(
                    percent = stats?.diskPercent ?: 0,
                    label = "磁盘",
                    detail = stats?.let {
                        "${formatBytesCompact(it.diskUsedBytes)}/${formatBytesCompact(it.diskTotalBytes)}"
                    } ?: "—",
                    compact = compact,
                    ringSizeOverrideDp = layoutSpec?.ringSizeDp,
                    strokeOverrideDp = layoutSpec?.ringStrokeDp,
                    ultraCompact = isUltra,
                    modifier = Modifier.weight(1f),
                )
            }

            HorizontalDivider(
                Modifier.padding(vertical = divV),
                color = BorderLight.copy(alpha = 0.65f),
            )

            if (compact) {
                if (stats == null && !errorMessage.isNullOrBlank()) {
                    Text(
                        text = errorMessage,
                        fontSize = if (isUltra) 10.sp else 10.5.sp,
                        color = TextGray,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(
                            Icons.Filled.Schedule,
                            contentDescription = null,
                            tint = TextGray,
                            modifier = Modifier.size(12.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = uptimeStr?.let { "运行 $it" } ?: "正在通过网关获取…",
                            fontSize = if (isUltra) 10.sp else 10.5.sp,
                            color = TextGray,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (!bootTimeStr.isNullOrBlank()) {
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "启动 $bootTimeStr",
                                fontSize = if (isUltra) 10.sp else 10.5.sp,
                                fontFamily = FontFamily.Monospace,
                                color = TextWhite.copy(alpha = 0.88f),
                                maxLines = 1,
                            )
                        }
                    }
                }
            } else {
                UsageStatRow(
                    label = "开机时长",
                    value = uptimeStr ?: "—",
                )
                if (!bootTimeStr.isNullOrBlank()) {
                    Spacer(Modifier.height(6.dp))
                    UsageStatRow(
                        label = "启动时间",
                        value = bootTimeStr,
                    )
                }
                if (stats == null && !errorMessage.isNullOrBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = errorMessage,
                        fontSize = 11.sp,
                        color = TextGray,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun UsageRingGauge(
    percent: Int,
    label: String,
    detail: String,
    compact: Boolean = false,
    ringSizeOverrideDp: Float? = null,
    strokeOverrideDp: Float? = null,
    ultraCompact: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val clamped = percent.coerceIn(0, 100)
    val animatedFraction by animateFloatAsState(
        targetValue = clamped / 100f,
        animationSpec = tween(durationMillis = 450),
        label = "usageRingFraction",
    )
    val arcColor = when {
        clamped >= 85 -> TrajRed
        clamped >= 65 -> TrajOrange
        else -> LinkBlue
    }
    val trackColor = BorderLight.copy(alpha = 0.55f)
    val ringSize = (ringSizeOverrideDp ?: if (compact) 44f else 58f).dp
    val strokeDp = (strokeOverrideDp ?: if (compact) 4.4f else 5.5f).dp

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier,
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(ringSize),
        ) {
            Canvas(modifier = Modifier.size(ringSize)) {
                val stroke = strokeDp.toPx()
                val inset = stroke / 2f
                val arcSize = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke)
                drawArc(
                    color = trackColor,
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = androidx.compose.ui.geometry.Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
                if (animatedFraction > 0f) {
                    drawArc(
                        color = arcColor,
                        startAngle = -90f,
                        sweepAngle = 360f * animatedFraction,
                        useCenter = false,
                        topLeft = androidx.compose.ui.geometry.Offset(inset, inset),
                        size = arcSize,
                        style = Stroke(width = stroke, cap = StrokeCap.Round),
                    )
                }
            }
            Text(
                text = "$clamped%",
                fontSize = if (ultraCompact) 10.sp else if (compact) 11.sp else 13.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace,
                color = TextWhite,
            )
        }
        Spacer(Modifier.height(if (ultraCompact) 2.dp else if (compact) 3.dp else 6.dp))
        Text(
            text = label,
            fontSize = if (ultraCompact) 10.5.sp else if (compact) 11.sp else 12.sp,
            fontWeight = FontWeight.Medium,
            color = TextWhite,
            maxLines = 1,
        )
        Text(
            text = detail,
            fontSize = if (ultraCompact) 9.sp else if (compact) 9.5.sp else 10.sp,
            fontFamily = FontFamily.Monospace,
            color = TextGray,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SegmentedContextBar(
    totalWindow: Long,
    usedTotal: Long,
    systemTokens: Long,
    toolTokens: Long,
    conversationTokens: Long,
    barHeight: androidx.compose.ui.unit.Dp = 7.dp,
) {
    val window = totalWindow.coerceAtLeast(1L).toFloat()
    val sysF = (systemTokens.toFloat() / window).coerceIn(0f, 1f)
    val toolF = (toolTokens.toFloat() / window).coerceIn(0f, (1f - sysF))
    val convF = (conversationTokens.toFloat() / window).coerceIn(0f, (1f - sysF - toolF))
    val extraUsedF = ((usedTotal - systemTokens - toolTokens - conversationTokens).coerceAtLeast(0L).toFloat() / window)
        .coerceIn(0f, (1f - sysF - toolF - convF).coerceAtLeast(0f))

    val trackColor = BorderLight.copy(alpha = 0.45f)
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(barHeight)
            .clip(CircleShape)
            .background(trackColor),
    ) {
        val w = size.width
        val h = size.height
        var x = 0f
        fun drawSeg(fraction: Float, color: Color) {
            if (fraction <= 0f) return
            val segW = (w * fraction).coerceAtLeast(3.dp.toPx()).coerceAtMost(w - x)
            if (segW > 0f) {
                drawRect(color = color, topLeft = androidx.compose.ui.geometry.Offset(x, 0f), size = androidx.compose.ui.geometry.Size(segW, h))
                x += segW + 1.5.dp.toPx()
            }
        }
        drawSeg(sysF, CtxSysSlate)
        drawSeg(toolF, TrajPurple)
        drawSeg(convF, CtxMsgBlue)
        if (sysF + toolF + convF == 0f && extraUsedF > 0f) {
            drawSeg(extraUsedF, CtxMsgBlue)
        }
    }
}

@Composable
private fun ContextLegendRow(dotColor: Color, label: String, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .size(9.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(dotColor),
        )
        Spacer(Modifier.width(8.dp))
        Text(label, fontSize = 13.sp, color = TextGray, modifier = Modifier.weight(1f))
        Text(value, fontSize = 13.sp, fontFamily = FontFamily.Monospace, color = TextWhite)
    }
}

@Composable
private fun UsageStatRow(label: String, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, fontSize = 13.sp, color = TextGray, modifier = Modifier.weight(1f))
        Text(value, fontSize = 13.sp, fontFamily = FontFamily.Monospace, color = TextWhite)
    }
}

@Composable
private fun BottomStatsAndContextBar(
    ledger: TrajectoryModel.Ledger,
    perf: PerformanceUsageSummary,
    onContextRingClick: () -> Unit,
) {
    val isDetailedPerf = DshTheme.prefs.performanceUsage != "compact"
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        if (isDetailedPerf) {
            val line1 = buildString {
                append("${perf.turns} 轮 ${perf.steps} 步 · ${ledger.callCount} 调用")
                if (ledger.subCallCount > 0) append(" (${ledger.subCallCount} 子调用)")
                if (ledger.errorCount > 0) append(" · ${ledger.errorCount} 失败")
            }
            Text(line1, color = TextGray, fontSize = 11.5.sp)
        }

        val metricParts = buildList {
            perf.speedText?.let { add(it) }
            if (isDetailedPerf && perf.totalTokens > 0L) add("${formatContextShort(perf.totalTokens).removePrefix("~")} tok")
            perf.cacheHitPercent?.let { add("缓存命中 $it%") }
        }.joinToString(" · ")

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                if (metricParts.isNotEmpty()) {
                    Text(
                        text = metricParts,
                        color = TextGray,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = "上下文 ${formatContextShort(perf.contextUsedTokens)} / ${formatWindowLabel(perf.contextWindowTokens)}",
                    color = TextGray,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(Modifier.width(8.dp))

            // 圆形进度条指示距离压缩百分比，右侧紧随百分比数字
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = ChipBg,
                border = BorderStroke(1.dp, BorderLight.copy(alpha = 0.7f)),
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onContextRingClick),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                ) {
                    CircularContextRing(percent = perf.compactionPercent)
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = "${perf.compactionPercent}%",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        fontFamily = FontFamily.Monospace,
                        color = TextWhite,
                    )
                }
            }
        }
    }
}

@Composable
private fun CircularContextRing(percent: Int) {
    val fraction = (percent.coerceIn(0, 100)) / 100f
    val arcColor = when {
        percent >= 85 -> TrajRed
        percent >= 65 -> TrajOrange
        else -> LinkBlue
    }
    val trackColor = BorderLight
    Canvas(modifier = Modifier.size(16.dp)) {
        val stroke = 2.4.dp.toPx()
        val inset = stroke / 2f
        val arcSize = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke)
        drawArc(
            color = trackColor,
            startAngle = 0f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = androidx.compose.ui.geometry.Offset(inset, inset),
            size = arcSize,
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )
        if (fraction > 0f) {
            drawArc(
                color = arcColor,
                startAngle = -90f,
                sweepAngle = 360f * fraction,
                useCenter = false,
                topLeft = androidx.compose.ui.geometry.Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
        }
    }
}

private fun toggleFilter(current: TrajectoryModel.RecordFilter, target: TrajectoryModel.RecordFilter): TrajectoryModel.RecordFilter =
    if (current == target) TrajectoryModel.RecordFilter.ALL else target

private fun recordColor(rec: TrajectoryModel.Record): Color {
    val isRunning = rec.status == "running" || rec.status == "streaming"
    return traceStateColor(isError = rec.isError, isRunning = isRunning)
}

@Composable
private fun StateDotLabel(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(3.dp))
        Text(label, fontSize = 10.sp, color = TextGray)
    }
}

@Composable
private fun ToolbarChip(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (active) LinkBlue.copy(alpha = 0.12f) else SurfaceWhite,
        border = BorderStroke(1.dp, if (active) LinkBlue.copy(alpha = 0.4f) else BorderLight),
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
        ) {
            Icon(icon, contentDescription = label, tint = if (active) LinkBlue else TextGray, modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(4.dp))
            Text(label, fontSize = 12.sp, color = if (active) LinkBlue else TextWhite, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
        }
    }
}

@Composable
private fun LegendFilterPill(
    label: String,
    dotColor: Color?,
    glyph: AgentTraceGlyph?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) SurfaceWhite else Color.Transparent)
            .border(1.dp, if (selected) LinkBlue.copy(alpha = 0.45f) else Color.Transparent, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        if (glyph != null) {
            AgentSvgIcon(
                glyph = glyph,
                tint = dotColor ?: glyph.color,
                modifier = Modifier.size(12.dp),
            )
            Spacer(Modifier.width(4.dp))
        } else if (dotColor != null) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(dotColor))
            Spacer(Modifier.width(5.dp))
        }
        Text(
            text = label,
            fontSize = 11.5.sp,
            color = if (selected) LinkBlue else TextGray,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

@Composable
private fun TurnHeaderCard(
    group: TrajectoryModel.TurnGroup,
    collapsed: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hasRunning = group.records.any { it.status == "running" || it.status == "streaming" }
    val stateColor = traceStateColor(isError = group.errorCount > 0, isRunning = hasRunning)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(ChipBg)
            .clickable(onClick = onToggle)
            .padding(horizontal = 10.dp, vertical = 7.dp),
    ) {
        Icon(
            imageVector = if (collapsed) Icons.AutoMirrored.Filled.KeyboardArrowRight else Icons.Filled.KeyboardArrowDown,
            contentDescription = null,
            tint = TextWhite,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(4.dp))
        Box(Modifier.size(7.dp).clip(CircleShape).background(stateColor))
        Spacer(Modifier.width(6.dp))
        Text(
            text = group.title,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = TextWhite,
            modifier = Modifier.weight(1f),
        )
        val summaryParts = buildList {
            if (hasRunning) add("运行中")
            if (group.callCount > 0) add("${group.callCount}调用")
            if (group.durationMs > 0) add(TrajectoryModel.formatDuration(group.durationMs))
            if (group.errorCount > 0) add("${group.errorCount}错")
        }.joinToString(" · ")
        if (summaryParts.isNotEmpty()) {
            Text(
                text = summaryParts,
                fontSize = 11.sp,
                color = if (group.errorCount > 0 || hasRunning) stateColor else TextGray,
            )
        }
    }
}

@Composable
private fun TrajectoryRecordRow(
    record: TrajectoryModel.Record,
    isLastInTurn: Boolean,
    isExpanded: Boolean,
    isHighlighted: Boolean,
    expandToolInline: Boolean,
    onToggleExpand: () -> Unit,
) {
    val glyph = glyphForTrajectoryRecord(record)
    val isRunning = record.status == "running" || record.status == "streaming"
    val stateColor = traceStateColor(isError = record.isError, isRunning = isRunning)
    val isSubTool = record.kind == TrajectoryModel.RecordKind.SUBTOOL
    val indent = if (isSubTool) 12.dp else 0.dp
    val borderColor = when {
        record.isError -> TraceErrorRed.copy(alpha = 0.45f)
        isRunning -> TraceRunningBlue.copy(alpha = 0.45f)
        isHighlighted || isExpanded -> stateColor.copy(alpha = 0.65f)
        else -> BorderLight.copy(alpha = 0.7f)
    }
    val cardBg = when {
        record.isError -> TraceErrorRed.copy(alpha = 0.05f)
        isRunning -> TraceRunningBlue.copy(alpha = 0.05f)
        else -> SurfaceWhite
    }
    val chevronRot by animateFloatAsState(
        targetValue = if (isExpanded) 180f else 0f,
        animationSpec = tween(200),
        label = "trajCardChevron",
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = indent)
            .height(IntrinsicSize.Min),
    ) {
        // 左侧 28dp SVG 轨迹节点 + 垂直连接时间线（蓝=运行态 / 绿=完成态 / 红=报错）
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .width(28.dp)
                .fillMaxHeight(),
        ) {
            Spacer(Modifier.height(5.dp))
            AgentSvgBadge(
                glyph = glyph,
                overrideColor = stateColor,
                boxSize = if (isSubTool) 24.dp else 28.dp,
                iconSize = if (isSubTool) 13.dp else 15.dp,
                cornerRadius = if (isSubTool) 7.dp else 9.dp,
                activePulse = isRunning,
            )
            if (!isLastInTurn) {
                Spacer(Modifier.height(3.dp))
                Box(
                    modifier = Modifier
                        .width(1.5.dp)
                        .weight(1f)
                        .background(BorderLight.copy(alpha = 0.85f), RoundedCornerShape(1.dp)),
                )
            }
        }

        Spacer(Modifier.width(9.dp))

        // 右侧步骤详情卡片
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = cardBg,
            border = BorderStroke(if (isHighlighted || isExpanded) 1.3.dp else 1.dp, borderColor),
            modifier = Modifier
                .weight(1f)
                .padding(bottom = if (isLastInTurn) 2.dp else 8.dp)
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onToggleExpand),
        ) {
            Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Text(
                                text = "#${record.index}",
                                fontSize = 10.5.sp,
                                fontFamily = FontFamily.Monospace,
                                color = stateColor,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = record.title,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (record.isError) TraceErrorRed else if (isRunning) TraceRunningBlue else TextWhite,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            val durText = TrajectoryModel.formatDuration(record.durationMs)
                            val statusText = when {
                                isRunning -> "运行中"
                                record.isError && durText != "—" -> "报错 · $durText"
                                record.isError -> "报错"
                                durText != "—" -> durText
                                else -> "完成"
                            }
                            Surface(
                                shape = RoundedCornerShape(5.dp),
                                color = stateColor.copy(alpha = 0.12f),
                                border = BorderStroke(1.dp, stateColor.copy(alpha = 0.30f)),
                            ) {
                                Text(
                                    text = statusText,
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = stateColor,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                )
                            }
                        }
                        if (record.summary.isNotBlank()) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = record.summary,
                                fontSize = 11.5.sp,
                                fontFamily = FontFamily.Monospace,
                                color = TextGray,
                                maxLines = if (isExpanded) 3 else 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Spacer(Modifier.width(6.dp))
                    Column(horizontalAlignment = Alignment.End) {
                        val tok = record.outputTokens ?: record.inputTokens
                        if (tok != null && tok > 0) {
                            Text(
                                text = "${TrajectoryModel.formatCompactTokens(tok)}t",
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = TextGray,
                            )
                        }
                        Icon(
                            imageVector = Icons.Filled.KeyboardArrowDown,
                            contentDescription = if (isExpanded) "收起详情" else "展开详情",
                            tint = TextGray,
                            modifier = Modifier
                                .size(15.dp)
                                .graphicsLayer { rotationZ = chevronRot },
                        )
                    }
                }

                if (expandToolInline && !isExpanded && record.isToolCategory && record.inputDetail.isNotBlank()) {
                    Spacer(Modifier.height(5.dp))
                    Text(
                        text = record.inputDetail.take(180),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = TextGray,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .background(CodeBg)
                            .padding(horizontal = 7.dp, vertical = 5.dp),
                    )
                }

                // 点击 # 卡片向下展开显示详细内容
                AnimatedVisibility(
                    visible = isExpanded,
                    enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
                    exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
                ) {
                    InlineTrajectoryDetail(record = record)
                }
            }
        }
    }
}

@Composable
private fun InlineTrajectoryDetail(record: TrajectoryModel.Record) {
    val clipboard = LocalClipboardManager.current
    val initialTab = if (record.inputDetail.isBlank() && (record.outputDetail.isNotBlank() || record.thinkingDetail.isNotBlank())) 1 else 0
    var tab by remember(record.id) { mutableStateOf(initialTab) }
    val tabs = listOf("概述与输入", "输出与思考", "原始 JSON")

    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider(Modifier.padding(vertical = 8.dp), color = BorderLight.copy(alpha = 0.65f))
        Text(
            text = "seq=${record.seq} · 状态=${record.status} · 耗时=${TrajectoryModel.formatDuration(record.durationMs)}",
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            color = TextGray,
        )
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            tabs.forEachIndexed { idx, label ->
                val active = tab == idx
                Surface(
                    shape = RoundedCornerShape(7.dp),
                    color = if (active) LinkBlue.copy(alpha = 0.14f) else ChipBg,
                    modifier = Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .clickable { tab = idx },
                ) {
                    Text(
                        text = label,
                        fontSize = 11.5.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (active) LinkBlue else TextGray,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Column(
            verticalArrangement = Arrangement.spacedBy(7.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 240.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            when (tab) {
                0 -> {
                    DetailMetaRow("类型", record.kind.name)
                    if (record.toolName.isNotBlank()) DetailMetaRow("工具", record.toolName)
                    if (record.callId.isNotBlank()) DetailMetaRow("Call ID", record.callId)
                    if (record.inputTokens != null || record.outputTokens != null) {
                        DetailMetaRow(
                            "Token",
                            "输入 ${record.inputTokens ?: 0} · 缓存读 ${record.cacheReadTokens ?: 0} · 输出 ${record.outputTokens ?: 0} · 思考 ${record.thinkTokens ?: 0}",
                        )
                    }
                    if (record.errorMessage.isNotBlank()) {
                        DetailCodeBox("错误信息", record.errorMessage, isError = true) {
                            clipboard.setText(AnnotatedString(record.errorMessage))
                        }
                    }
                    DetailCodeBox("输入 / 参数", record.inputDetail.ifBlank { "无" }) {
                        clipboard.setText(AnnotatedString(record.inputDetail))
                    }
                }
                1 -> {
                    if (record.thinkingDetail.isNotBlank()) {
                        DetailCodeBox("模型思考", record.thinkingDetail) {
                            clipboard.setText(AnnotatedString(record.thinkingDetail))
                        }
                    }
                    DetailCodeBox("输出 / 结果", record.outputDetail.ifBlank { "无输出" }) {
                        clipboard.setText(AnnotatedString(record.outputDetail))
                    }
                }
                else -> {
                    DetailCodeBox("原始事件 JSON", record.rawJson.ifBlank { "{}" }) {
                        clipboard.setText(AnnotatedString(record.rawJson))
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailMetaRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 11.5.sp, color = TextGray, modifier = Modifier.width(60.dp))
        Text(value, fontSize = 12.sp, color = TextWhite, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun DetailCodeBox(
    label: String,
    body: String,
    isError: Boolean = false,
    onCopy: () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(label, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = if (isError) TrajRed else TextGray, modifier = Modifier.weight(1f))
            Icon(Icons.Filled.ContentCopy, contentDescription = "复制", tint = LinkBlue, modifier = Modifier.size(14.dp).clickable(onClick = onCopy))
        }
        Spacer(Modifier.height(4.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(if (isError) TrajRed.copy(alpha = 0.08f) else CodeBg)
                .padding(8.dp),
        ) {
            val monoSp = (DshTheme.terminalFontSizeSp - 1.5f).coerceIn(10f, 18f)
            Text(
                text = body.take(6000),
                fontSize = monoSp.sp,
                lineHeight = (monoSp + 4.5f).sp,
                fontFamily = FontFamily.Monospace,
                color = if (isError) TrajRed else TextWhite,
            )
        }
    }
}
