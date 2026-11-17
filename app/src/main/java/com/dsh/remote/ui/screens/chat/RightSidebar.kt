package com.dsh.remote.ui.screens.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.UnfoldLess
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dsh.remote.gateway.ChatTranscript

private val TrajGreen = Color(0xFF10B981)
private val TrajPurple = Color(0xFF8B5CF6)
private val TrajOrange = Color(0xFFF59E0B)
private val TrajCyan = Color(0xFF06B6D4)
private val TrajRed = Color(0xFFEF4444)
private val TrajSlate = Color(0xFF6B7280)

/**
 * 右侧边栏：DSH 官方原版「轨迹 (Trajectory)」视图的移动端完整复刻：
 * - 工具栏：时长（比例/等宽切换）、轮次折叠、调用展开、子调用展开、实时搜索
 * - 图例过滤与横向轨迹时间线缩略条（点击任意色块直接定位并弹出详情）
 * - 顶部「加载更早的历史」分页入口（接入 `session/page`）
 * - 分轮次账本：每行展示 `#序号`、角色图标、摘要、4 维指标（输入 / 输出 / 思考 / 时间）与状态点
 * - 完整事件详情检查器：概述 / 输入与参数 / 思考 / 输出与结果 / 用量 / 原始 JSON，支持复制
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
) {
    val ledger = remember(events, items) { TrajectoryModel.build(events, items) }
    var actualDuration by remember { mutableStateOf(true) }
    var searchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var activeFilter by remember { mutableStateOf(TrajectoryModel.RecordFilter.ALL) }
    var allTurnsCollapsed by remember { mutableStateOf(false) }
    var expandToolsInline by remember { mutableStateOf(false) }
    var showSubCalls by remember { mutableStateOf(true) }
    val turnCollapsedOverrides = remember { mutableStateMapOf<Int, Boolean>() }
    var inspectingRecord by remember { mutableStateOf<TrajectoryModel.Record?>(null) }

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

    inspectingRecord?.let { rec ->
        TrajectoryDetailDialog(record = rec, onDismiss = { inspectingRecord = null })
    }

    Column(
        modifier = modifier
            .fillMaxWidth(0.84f)
            .fillMaxHeight()
            .background(Color.Transparent)
            .padding(start = 18.dp, end = 14.dp, top = 8.dp, bottom = 14.dp),
    ) {
        // 1. 官方 TrajectoryToolbar：时长 / 轮次 / 调用 / 子调用 / 搜索
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
        ) {
            ToolbarChip(
                icon = Icons.Filled.Schedule,
                label = "时长",
                active = actualDuration,
                onClick = { actualDuration = !actualDuration },
            )
            ToolbarChip(
                icon = if (allTurnsCollapsed) Icons.Filled.UnfoldMore else Icons.Filled.UnfoldLess,
                label = "轮次",
                active = allTurnsCollapsed,
                onClick = {
                    allTurnsCollapsed = !allTurnsCollapsed
                    turnCollapsedOverrides.clear()
                },
            )
            ToolbarChip(
                icon = Icons.Filled.Build,
                label = "调用",
                active = expandToolsInline,
                onClick = { expandToolsInline = !expandToolsInline },
            )
            ToolbarChip(
                icon = Icons.Filled.KeyboardArrowRight,
                label = "子调用",
                active = showSubCalls,
                onClick = { showSubCalls = !showSubCalls },
            )
            ToolbarChip(
                icon = Icons.Filled.Search,
                label = "搜索",
                active = searchOpen || searchQuery.isNotBlank(),
                onClick = { searchOpen = !searchOpen },
            )
        }

        if (searchOpen || searchQuery.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(SurfaceWhite)
                    .border(1.dp, BorderLight, RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 7.dp),
            ) {
                Icon(Icons.Filled.Search, contentDescription = null, tint = TextGray, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(6.dp))
                BasicTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    singleLine = true,
                    cursorBrush = SolidColor(LinkBlue),
                    textStyle = TextStyle(color = TextWhite, fontSize = 13.sp),
                    modifier = Modifier.weight(1f),
                    decorationBox = { inner ->
                        if (searchQuery.isEmpty()) Text("搜索工具、参数、思考或 #序号…", color = TextGray, fontSize = 13.sp)
                        inner()
                    },
                )
                if (searchQuery.isNotEmpty()) {
                    Icon(
                        Icons.Filled.Close,
                        contentDescription = "清空",
                        tint = TextGray,
                        modifier = Modifier.size(16.dp).clickable { searchQuery = "" },
                    )
                }
            }
        }

        // 2. 类别图例兼筛选器（对齐 DSH：输入 / 模型 / 工具 / 错误 / 压缩）
        Spacer(Modifier.height(8.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
        ) {
            LegendFilterPill("全部", null, activeFilter == TrajectoryModel.RecordFilter.ALL) {
                activeFilter = TrajectoryModel.RecordFilter.ALL
            }
            LegendFilterPill("输入", TrajGreen, activeFilter == TrajectoryModel.RecordFilter.INPUT) {
                activeFilter = toggleFilter(activeFilter, TrajectoryModel.RecordFilter.INPUT)
            }
            LegendFilterPill("模型", TrajPurple, activeFilter == TrajectoryModel.RecordFilter.MODEL) {
                activeFilter = toggleFilter(activeFilter, TrajectoryModel.RecordFilter.MODEL)
            }
            LegendFilterPill("工具", TrajOrange, activeFilter == TrajectoryModel.RecordFilter.TOOL) {
                activeFilter = toggleFilter(activeFilter, TrajectoryModel.RecordFilter.TOOL)
            }
            if (ledger.errorCount > 0) {
                LegendFilterPill("错误 (${ledger.errorCount})", TrajRed, activeFilter == TrajectoryModel.RecordFilter.ERROR) {
                    activeFilter = toggleFilter(activeFilter, TrajectoryModel.RecordFilter.ERROR)
                }
            }
            if (ledger.records.any { it.isCompactCategory }) {
                LegendFilterPill("压缩", TrajCyan, activeFilter == TrajectoryModel.RecordFilter.COMPACT) {
                    activeFilter = toggleFilter(activeFilter, TrajectoryModel.RecordFilter.COMPACT)
                }
            }
        }

        // 3. 官方横向轨迹时间线（TrajectoryTimeline：比例 vs 等宽彩色块，点击打开详情）
        if (timelineRecords.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = SurfaceWhite,
                border = BorderStroke(1.dp, BorderLight),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(horizontal = 8.dp, vertical = 7.dp)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier.fillMaxWidth().height(12.dp),
                    ) {
                        val shown = timelineRecords.takeLast(40)
                        shown.forEach { rec ->
                            val w = if (actualDuration) {
                                ((rec.durationMs ?: 120L).coerceIn(100L, 12000L)).toFloat()
                            } else 1f
                            Box(
                                modifier = Modifier
                                    .weight(w)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(recordColor(rec))
                                    .clickable { inspectingRecord = rec },
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            text = if (actualDuration) "时间线（按耗时比例）" else "时间线（等宽操作）",
                            fontSize = 10.5.sp,
                            color = TextGray,
                        )
                        Text(
                            text = "共 ${timelineRecords.size} 项 · ${TrajectoryModel.formatDuration(ledger.totalDurationMs)}",
                            fontSize = 10.5.sp,
                            color = TextGray,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // 4. 分轮次事件账本（LazyColumn）
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (hasMoreHistory) {
                item(key = "traj-load-older") {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = SurfaceWhite,
                        border = BorderStroke(1.dp, BorderLight),
                        modifier = Modifier
                            .fillMaxWidth()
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
                    )
                }
                if (!collapsed) {
                    itemsIndexed(tg.records, key = { idx, r -> "${r.id}#$idx" }) { _, rec ->
                        TrajectoryRecordRow(
                            record = rec,
                            expandToolInline = expandToolsInline,
                            onClick = { inspectingRecord = rec },
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // 5. 底部真实汇总统计栏（轮次 / 步数 / 调用 / 错误 / 速率 / 命中率 / 总 Token）
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            val effectiveTurns = maxOf(turns, ledger.turns.count { it.turn != null })
            val line1 = buildString {
                append("$effectiveTurns 轮 $steps 步 · ${ledger.callCount} 调用")
                if (ledger.subCallCount > 0) append(" (${ledger.subCallCount} 子调用)")
                if (ledger.errorCount > 0) append(" · ${ledger.errorCount} 失败")
            }
            Text(line1, color = TextGray, fontSize = 11.5.sp)
            val line2 = listOfNotNull(speedText, totalText, cacheHitText).joinToString(" · ")
            if (line2.isNotEmpty()) {
                Text(line2, color = TextGray, fontSize = 11.5.sp)
            }
        }
    }
}

private fun toggleFilter(current: TrajectoryModel.RecordFilter, target: TrajectoryModel.RecordFilter): TrajectoryModel.RecordFilter =
    if (current == target) TrajectoryModel.RecordFilter.ALL else target

private fun recordColor(rec: TrajectoryModel.Record): Color = when {
    rec.isError -> TrajRed
    rec.kind == TrajectoryModel.RecordKind.USER || rec.kind == TrajectoryModel.RecordKind.CONTEXT -> TrajGreen
    rec.kind == TrajectoryModel.RecordKind.MODEL -> TrajPurple
    rec.kind == TrajectoryModel.RecordKind.TOOL || rec.kind == TrajectoryModel.RecordKind.SUBTOOL -> TrajOrange
    rec.kind == TrajectoryModel.RecordKind.COMPACTED -> TrajCyan
    else -> TrajSlate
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
        if (dotColor != null) {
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
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFFEBEEF3))
            .clickable(onClick = onToggle)
            .padding(horizontal = 10.dp, vertical = 7.dp),
    ) {
        Icon(
            imageVector = if (collapsed) Icons.Filled.KeyboardArrowRight else Icons.Filled.KeyboardArrowDown,
            contentDescription = null,
            tint = TextWhite,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = group.title,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = TextWhite,
            modifier = Modifier.weight(1f),
        )
        val summaryParts = buildList {
            if (group.callCount > 0) add("${group.callCount}调用")
            if (group.durationMs > 0) add(TrajectoryModel.formatDuration(group.durationMs))
            if (group.errorCount > 0) add("${group.errorCount}错")
        }.joinToString(" · ")
        if (summaryParts.isNotEmpty()) {
            Text(summaryParts, fontSize = 11.sp, color = TextGray)
        }
    }
}

@Composable
private fun TrajectoryRecordRow(
    record: TrajectoryModel.Record,
    expandToolInline: Boolean,
    onClick: () -> Unit,
) {
    val accent = recordColor(record)
    val icon = when (record.kind) {
        TrajectoryModel.RecordKind.USER -> Icons.Filled.Person
        TrajectoryModel.RecordKind.CONTEXT -> Icons.Filled.Info
        TrajectoryModel.RecordKind.MODEL -> Icons.Filled.AutoAwesome
        TrajectoryModel.RecordKind.TOOL, TrajectoryModel.RecordKind.SUBTOOL -> Icons.Filled.Build
        TrajectoryModel.RecordKind.COMPACTED -> Icons.Filled.Compress
        TrajectoryModel.RecordKind.SYSTEM -> Icons.Filled.Settings
    }
    val indent = if (record.kind == TrajectoryModel.RecordKind.SUBTOOL) 14.dp else 0.dp
    Surface(
        shape = RoundedCornerShape(11.dp),
        color = SurfaceWhite,
        border = BorderStroke(1.dp, if (record.isError) TrajRed.copy(alpha = 0.4f) else BorderLight.copy(alpha = 0.6f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = indent)
            .clip(RoundedCornerShape(11.dp))
            .clickable(onClick = onClick),
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(accent.copy(alpha = 0.14f)),
                ) {
                    Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(13.dp))
                }
                Spacer(Modifier.width(7.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text("#${record.index}", fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, color = TextGray)
                        Text(
                            text = record.title,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (record.isError) TrajRed else TextWhite,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (record.summary.isNotBlank()) {
                        Text(
                            text = record.summary,
                            fontSize = 12.sp,
                            color = TextGray,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(6.dp))
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = TrajectoryModel.formatDuration(record.durationMs),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = if (record.status == "running") LinkBlue else TextGray,
                    )
                    val tok = record.outputTokens ?: record.inputTokens
                    if (tok != null && tok > 0) {
                        Text(
                            text = "${TrajectoryModel.formatCompactTokens(tok)}t",
                            fontSize = 10.5.sp,
                            fontFamily = FontFamily.Monospace,
                            color = TextGray,
                        )
                    }
                }
            }

            if (expandToolInline && record.isToolCategory && record.inputDetail.isNotBlank()) {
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
                        .background(Color(0xFFF6F7FA))
                        .padding(horizontal = 7.dp, vertical = 5.dp),
                )
            }
        }
    }
}

@Composable
private fun TrajectoryDetailDialog(
    record: TrajectoryModel.Record,
    onDismiss: () -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    var tab by remember(record.id) { mutableStateOf(0) }
    val tabs = listOf("概述与输入", "输出与思考", "原始 JSON")

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SurfaceWhite,
        titleContentColor = TextWhite,
        textContentColor = TextWhite,
        title = {
            Column {
                Text("#${record.index} · ${record.title}", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextWhite)
                Text(
                    text = "seq=${record.seq} · 状态=${record.status} · 耗时=${TrajectoryModel.formatDuration(record.durationMs)}",
                    fontSize = 11.5.sp,
                    color = TextGray,
                )
            }
        },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    tabs.forEachIndexed { idx, label ->
                        val active = tab == idx
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (active) LinkBlue.copy(alpha = 0.14f) else Color(0xFFF3F5F8),
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { tab = idx },
                        ) {
                            Text(
                                text = label,
                                fontSize = 12.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (active) LinkBlue else TextGray,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(300.dp)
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
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭", color = LinkBlue) }
        },
    )
}

@Composable
private fun DetailMetaRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 12.sp, color = TextGray, modifier = Modifier.width(64.dp))
        Text(value, fontSize = 12.5.sp, color = TextWhite, fontFamily = FontFamily.Monospace)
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
            Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = if (isError) TrajRed else TextGray, modifier = Modifier.weight(1f))
            Icon(Icons.Filled.ContentCopy, contentDescription = "复制", tint = LinkBlue, modifier = Modifier.size(14.dp).clickable(onClick = onCopy))
        }
        Spacer(Modifier.height(4.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(if (isError) TrajRed.copy(alpha = 0.08f) else Color(0xFFF6F7FA))
                .padding(8.dp),
        ) {
            Text(
                text = body.take(6000),
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                fontFamily = FontFamily.Monospace,
                color = if (isError) TrajRed else TextWhite,
            )
        }
    }
}
