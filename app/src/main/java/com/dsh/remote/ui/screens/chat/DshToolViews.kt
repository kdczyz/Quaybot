package com.dsh.remote.ui.screens.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dsh.remote.gateway.ChatTranscript.ChatItem
import com.dsh.remote.gateway.ChatTranscript.ToolStatus
import com.dsh.remote.ui.md.MarkdownBody
import com.dsh.remote.ui.screens.chat.DshChatModel.GroupMember
import com.dsh.remote.ui.screens.prettyArgs
import java.net.URI

/** DSH 过程组：参考 agent_svg.html 的 SVG 节点 + 垂直连线轨迹卡片，采用蓝（运行态）/ 绿（完成态）/ 红（报错）三色语义。 */
@Composable
internal fun DshProcessGroupRow(
    group: DshChatModel.FlowEntry.ProcessGroup,
    expanded: Boolean,
    onToggle: () -> Unit,
    expandedTools: MutableMap<String, Boolean>,
    light: Boolean,
) {
    val mutedColor = if (light) Color(0xFF6B7280) else MaterialTheme.colorScheme.onSurfaceVariant
    val hasError = remember(group.members) {
        group.members.any { m ->
            if (m !is GroupMember.Tool) false
            else {
                val st = m.item.toolStatus
                val term = DshChatModel.terminalCard(m.item)
                val fetch = DshChatModel.webFetchCard(m.item)
                st == ToolStatus.FAILED ||
                    st == ToolStatus.DENIED ||
                    (term != null && ((term.exitCode != null && term.exitCode != 0) || term.signal != null)) ||
                    (fetch?.statusCode != null && fetch.statusCode >= 400)
            }
        }
    }
    val isRunning = !group.closed
    val stateColor = traceStateColor(isError = hasError, isRunning = isRunning)
    val stateLabel = when {
        hasError -> "报错"
        isRunning -> "运行中"
        else -> "已完成"
    }
    val leadGlyph = glyphForActivity(group.leadActivity, isError = hasError)
    val guideColor = if (light) Color(0xFFE2E6F0) else Color(0xFF282C3A)
    val headerBg = if (expanded || isRunning || hasError) {
        if (hasError) TraceErrorRed.copy(alpha = if (light) 0.04f else 0.06f)
        else if (isRunning) TraceRunningBlue.copy(alpha = if (light) 0.04f else 0.06f)
        else if (light) Color(0xFFFAFBFD) else Color(0xFF151821)
    } else Color.Transparent
    val headerBorder = when {
        hasError -> TraceErrorRed.copy(alpha = 0.35f)
        isRunning -> TraceRunningBlue.copy(alpha = 0.35f)
        expanded -> if (light) Color(0xFFE5E7EB) else Color(0xFF272B38)
        else -> Color.Transparent
    }
    val arrowRot by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "processGroupChevron",
    )

    Column(Modifier.fillMaxWidth()) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = headerBg,
            border = if (headerBorder != Color.Transparent) BorderStroke(1.dp, headerBorder) else null,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable { onToggle() },
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 5.dp),
            ) {
                AgentSvgBadge(
                    glyph = leadGlyph,
                    overrideColor = stateColor,
                    boxSize = 26.dp,
                    iconSize = 14.dp,
                    cornerRadius = 8.dp,
                    activePulse = isRunning,
                )
                Spacer(Modifier.width(9.dp))
                Text(
                    text = buildString {
                        append(group.title)
                        if (isRunning && group.detail.isNotBlank()) {
                            append(" · ").append(group.detail)
                        }
                    },
                    fontSize = 13.5.sp,
                    lineHeight = 20.sp,
                    fontWeight = if (isRunning || hasError) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (isRunning || hasError) stateColor else if (light) Color(0xFF374151) else Color(0xFFD5D8E2),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(6.dp))
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = stateColor.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, stateColor.copy(alpha = 0.28f)),
                ) {
                    Text(
                        text = if (group.members.size > 1) "$stateLabel · ${group.members.size} 步" else stateLabel,
                        fontSize = 10.5.sp,
                        fontFamily = FontFamily.Monospace,
                        color = stateColor,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                    )
                }
                Spacer(Modifier.width(6.dp))
                Icon(
                    imageVector = Icons.Filled.KeyboardArrowDown,
                    contentDescription = if (expanded) "收起" else "展开",
                    tint = mutedColor,
                    modifier = Modifier
                        .size(16.dp)
                        .graphicsLayer { rotationZ = arrowRot },
                )
            }
        }

        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(expandFrom = Alignment.Top, animationSpec = tween(220, easing = FastOutSlowInEasing)) + fadeIn(tween(180)),
            exit = shrinkVertically(shrinkTowards = Alignment.Top, animationSpec = tween(180, easing = FastOutSlowInEasing)) + fadeOut(tween(130)),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 6.dp, top = 6.dp, bottom = 4.dp),
            ) {
                group.members.forEachIndexed { idx, member ->
                    val isLast = idx == group.members.lastIndex
                    val (nodeGlyph, isNodeError, isNodeRunning) = when (member) {
                        is GroupMember.Thinking -> Triple(
                            AgentTraceGlyph.THINKING_REASONING,
                            false,
                            member.item.streaming,
                        )
                        is GroupMember.Context -> Triple(
                            AgentTraceGlyph.CONTEXT_INJECTION,
                            false,
                            false,
                        )
                        is GroupMember.Tool -> {
                            val st = member.item.toolStatus
                            val term = DshChatModel.terminalCard(member.item)
                            val fetch = DshChatModel.webFetchCard(member.item)
                            val err = st == ToolStatus.FAILED ||
                                st == ToolStatus.DENIED ||
                                (term != null && ((term.exitCode != null && term.exitCode != 0) || term.signal != null)) ||
                                (fetch?.statusCode != null && fetch.statusCode >= 400)
                            val run = st == ToolStatus.RUNNING || st == ToolStatus.STREAMING
                            Triple(
                                glyphForActivity(DshChatModel.classifyActivity(member.item.tool?.name.orEmpty()), isError = err),
                                err,
                                run,
                            )
                        }
                    }
                    val nodeStateColor = traceStateColor(isError = isNodeError, isRunning = isNodeRunning)

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min),
                    ) {
                        // 左侧 SVG 轨迹节点 + 垂直连接时间线
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .width(26.dp)
                                .fillMaxHeight(),
                        ) {
                            Spacer(Modifier.height(4.dp))
                            AgentSvgBadge(
                                glyph = nodeGlyph,
                                overrideColor = nodeStateColor,
                                boxSize = 24.dp,
                                iconSize = 13.dp,
                                cornerRadius = 7.dp,
                                activePulse = isNodeRunning,
                            )
                            if (!isLast) {
                                Spacer(Modifier.height(3.dp))
                                Box(
                                    modifier = Modifier
                                        .width(1.5.dp)
                                        .weight(1f)
                                        .background(guideColor, RoundedCornerShape(1.dp)),
                                )
                            }
                        }
                        Spacer(Modifier.width(9.dp))
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .padding(bottom = if (isLast) 2.dp else 7.dp),
                        ) {
                            when (member) {
                                is GroupMember.Thinking -> DshThinkingRow(member, light)
                                is GroupMember.Tool -> DshToolRow(
                                    item = member.item,
                                    expandedTools = expandedTools,
                                    light = light,
                                )
                                is GroupMember.Context -> DshContextRow(member.item, light)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun DshThinkingRow(member: GroupMember.Thinking, light: Boolean) {
    var open by remember(member.item.key) { mutableStateOf(false) }
    val muted = if (light) Color(0xFF6B7280) else MaterialTheme.colorScheme.onSurfaceVariant
    val isRunning = member.item.streaming
    val stateColor = traceStateColor(isError = false, isRunning = isRunning)
    val bodyBg = if (isRunning) {
        stateColor.copy(alpha = if (light) 0.04f else 0.06f)
    } else if (light) Color.White else Color(0xFF171A23)
    val border = if (isRunning) stateColor.copy(alpha = 0.35f) else if (light) Color(0xFFE5E7EB) else Color(0xFF2B2F3D)
    val chevronRot by animateFloatAsState(
        targetValue = if (open) 180f else 0f,
        animationSpec = tween(200),
        label = "thinkChevron",
    )

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = bodyBg,
        border = BorderStroke(1.dp, border),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable { open = !open },
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = buildString {
                        append("思考推理")
                        if (member.summary.isNotBlank()) append(" · ").append(member.summary)
                    },
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    color = if (light) Color(0xFF374151) else Color(0xFFE2E4ED),
                    maxLines = if (open) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(6.dp))
                Surface(
                    shape = RoundedCornerShape(5.dp),
                    color = stateColor.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, stateColor.copy(alpha = 0.25f)),
                ) {
                    Text(
                        text = if (isRunning) "思考中" else "已完成",
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = stateColor,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
                Spacer(Modifier.width(4.dp))
                Icon(
                    imageVector = Icons.Filled.KeyboardArrowDown,
                    contentDescription = null,
                    tint = muted,
                    modifier = Modifier
                        .size(15.dp)
                        .graphicsLayer { rotationZ = chevronRot },
                )
            }
            AnimatedVisibility(visible = open) {
                Column {
                    HorizontalDivider(Modifier.padding(vertical = 7.dp), color = border.copy(alpha = 0.7f))
                    MarkdownBody(member.cleanText, streaming = false)
                }
            }
        }
    }
}

@Composable
internal fun DshContextRow(item: ChatItem, light: Boolean) {
    var open by remember(item.key) { mutableStateOf(false) }
    val muted = if (light) Color(0xFF6B7280) else MaterialTheme.colorScheme.onSurfaceVariant
    val title = if (item.contextKind == "session-reference") "跨会话召回" else "上下文注入"
    val label = item.producerLabel.ifBlank { item.contextKind }
    val cardBg = if (light) Color.White else Color(0xFF171A23)
    val border = if (light) Color(0xFFE5E7EB) else Color(0xFF2B2F3D)

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = cardBg,
        border = BorderStroke(1.dp, border),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = item.text.isNotBlank()) { open = !open },
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = buildString {
                        append(title)
                        if (label.isNotBlank()) append(" · ").append(label)
                        if (item.contextDetail.isNotBlank()) append(" · ").append(item.contextDetail)
                    },
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    color = muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(6.dp))
                Surface(
                    shape = RoundedCornerShape(5.dp),
                    color = TraceSuccessGreen.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, TraceSuccessGreen.copy(alpha = 0.25f)),
                ) {
                    Text(
                        text = "已注入",
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = TraceSuccessGreen,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
            }
            AnimatedVisibility(visible = open && item.text.isNotBlank()) {
                Column {
                    HorizontalDivider(Modifier.padding(vertical = 7.dp), color = border.copy(alpha = 0.7f))
                    Text(
                        item.text,
                        fontSize = 11.5.sp,
                        lineHeight = 17.sp,
                        fontFamily = FontFamily.Monospace,
                        color = muted,
                    )
                }
            }
        }
    }
}

@Composable
internal fun DshToolRow(
    item: ChatItem,
    expandedTools: MutableMap<String, Boolean>,
    light: Boolean,
    depth: Int = 0,
) {
    val info = item.tool ?: return
    val cardKey = "${item.key}:$depth"
    val expanded = expandedTools[cardKey] ?: false
    val activity = DshChatModel.classifyActivity(info.name)
    val title = DshChatModel.toolDisplayTitle(info.name)
    val detail = DshChatModel.liveToolDetail(info.name, info.arguments)

    val webSearch = remember(item) { DshChatModel.webSearchCard(item) }
    val webFetch = remember(item) { DshChatModel.webFetchCard(item) }
    val search = remember(item) { DshChatModel.searchCard(item) }
    val terminal = remember(item) { DshChatModel.terminalCard(item) }
    val read = remember(item) { DshChatModel.readCard(item) }
    val diffs = remember(item) { DshChatModel.diffHunks(item) }

    val isErrorState = item.toolStatus == ToolStatus.FAILED ||
        item.toolStatus == ToolStatus.DENIED ||
        (terminal != null && terminal.exitCode != null && terminal.exitCode != 0) ||
        (terminal != null && terminal.signal != null) ||
        (webFetch?.statusCode != null && webFetch.statusCode >= 400)
    val isRunningState = item.toolStatus == ToolStatus.RUNNING || item.toolStatus == ToolStatus.STREAMING
    val stateColor = traceStateColor(isError = isErrorState, isRunning = isRunningState)
    val glyph = glyphForActivity(activity, isError = isErrorState)

    val muted = if (light) Color(0xFF6B7280) else MaterialTheme.colorScheme.onSurfaceVariant
    val titleColor = when {
        isErrorState -> TraceErrorRed
        isRunningState -> TraceRunningBlue
        else -> if (light) Color(0xFF1F2329) else Color(0xFFE8EAF2)
    }

    val statusBadge: Pair<String, Color> = when {
        item.toolStatus == ToolStatus.STREAMING -> "准备中" to TraceRunningBlue
        item.toolStatus == ToolStatus.RUNNING -> "运行中" to TraceRunningBlue
        item.toolStatus == ToolStatus.DENIED -> "已拒绝" to TraceErrorRed
        item.toolStatus == ToolStatus.CANCELLED -> "已停止" to TraceErrorRed
        item.toolStatus == ToolStatus.FAILED -> "失败" to TraceErrorRed
        terminal != null && terminal.exitCode != null && terminal.exitCode != 0 ->
            "退出码 ${terminal.exitCode}" to TraceErrorRed
        terminal != null && terminal.signal != null ->
            "信号 ${terminal.signal}" to TraceErrorRed
        webFetch?.statusCode != null && webFetch.statusCode >= 400 ->
            "HTTP ${webFetch.statusCode}" to TraceErrorRed
        webFetch?.statusCode != null ->
            "HTTP ${webFetch.statusCode}" to TraceSuccessGreen
        else -> "已完成" to TraceSuccessGreen
    }

    val summarySuffix: String? = when {
        search != null && search.isMatches -> {
            val shown = search.files.sumOf { it.matches.size }
            "${shown} 处匹配 · ${search.files.size} 个文件"
        }
        search != null -> "${search.paths.size} 个路径"
        read != null && read.totalLines > 0 -> "显示 ${read.lines.size} / ${read.totalLines} 行"
        else -> null
    }

    val cardBg = when {
        isErrorState -> TraceErrorRed.copy(alpha = if (light) 0.04f else 0.06f)
        isRunningState -> TraceRunningBlue.copy(alpha = if (light) 0.04f else 0.06f)
        light -> Color.White
        else -> Color(0xFF171A23)
    }
    val border = when {
        isErrorState -> TraceErrorRed.copy(alpha = 0.36f)
        isRunningState -> TraceRunningBlue.copy(alpha = 0.36f)
        light -> Color(0xFFE2E5EE)
        else -> Color(0xFF2B2F3D)
    }
    val chevronRot by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(200),
        label = "toolChevron",
    )

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = cardBg,
        border = BorderStroke(1.dp, border),
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = (depth * 10).dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable { expandedTools[cardKey] = !expanded },
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (depth > 0) {
                    AgentSvgBadge(
                        glyph = glyph,
                        overrideColor = stateColor,
                        boxSize = 20.dp,
                        iconSize = 11.dp,
                        cornerRadius = 6.dp,
                        activePulse = isRunningState,
                    )
                    Spacer(Modifier.width(7.dp))
                }
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = title,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = titleColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    if (statusBadge.first.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(5.dp),
                            color = statusBadge.second.copy(alpha = 0.12f),
                            border = BorderStroke(1.dp, statusBadge.second.copy(alpha = 0.25f)),
                        ) {
                            Text(
                                statusBadge.first,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = statusBadge.second,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                            )
                        }
                    }
                    }
                    val subLine = buildString {
                        if (detail.isNotBlank()) append(detail)
                        if (summarySuffix != null) {
                            if (isNotEmpty()) append(" · ")
                            append(summarySuffix)
                        }
                    }
                    if (subLine.isNotBlank()) {
                        Text(
                            text = subLine,
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace,
                            color = muted,
                            maxLines = if (expanded) 3 else 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(6.dp))
                Icon(
                    imageVector = Icons.Filled.KeyboardArrowDown,
                    contentDescription = null,
                    tint = muted,
                    modifier = Modifier
                        .size(15.dp)
                        .graphicsLayer { rotationZ = chevronRot },
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    HorizontalDivider(color = border)
                    when {
                        webSearch != null -> WebSearchBody(webSearch, item.toolResult, light)
                        webFetch != null -> WebFetchBody(webFetch, item.toolResult, light)
                        search != null -> SearchBody(search, light)
                        terminal != null -> TerminalBody(terminal, light)
                        read != null -> ReadBody(read, light)
                        diffs.isNotEmpty() -> DiffBody(diffs, light)
                        else -> GenericToolBody(item, light)
                    }
                    if (item.subCalls.isNotEmpty()) {
                        HorizontalDivider(color = border)
                        Text("嵌套调用 (${item.subCalls.size})", fontSize = 11.5.sp, color = muted)
                        item.subCalls.forEach { sub ->
                            DshToolRow(
                                item = sub,
                                expandedTools = expandedTools,
                                light = light,
                                depth = depth + 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WebSearchBody(card: DshChatModel.WebSearchCard, fallbackText: String, light: Boolean) {
    val uriHandler = LocalUriHandler.current
    val textColor = if (light) Color(0xFF1F2329) else Color(0xFFE8E8F0)
    val muted = if (light) Color(0xFF6B7280) else Color(0xFF9BA0AF)
    val linkColor = if (light) Color(0xFF0A7CFF) else Color(0xFF8B93FF)
    val sourceBg = if (light) Color(0xFFF6F7FA) else Color(0xFF232633)

    if (card.queries.isNotEmpty()) {
        Text(
            "搜索词：${card.queries.joinToString(" / ")}",
            fontSize = 12.sp,
            color = muted,
        )
    }
    if (!card.answer.isNullOrBlank()) {
        MarkdownBody(card.answer, streaming = false)
    }
    if (card.sources.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            card.sources.forEach { src ->
                val host = runCatching { URI(src.url).host ?: src.url }.getOrDefault(src.url)
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(sourceBg)
                        .clickable { runCatching { uriHandler.openUri(src.url) } }
                        .padding(8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            src.title?.takeIf { it.isNotBlank() } ?: host,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = linkColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, tint = linkColor, modifier = Modifier.size(13.dp))
                    }
                    Text(
                        buildString {
                            append(host)
                            if (!src.publishedAt.isNullOrBlank()) append(" · ").append(src.publishedAt)
                        },
                        fontSize = 11.sp,
                        color = muted,
                    )
                    if (!src.snippet.isNullOrBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(src.snippet, fontSize = 12.sp, lineHeight = 17.sp, color = textColor, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        if (card.truncated) {
            Text("来源列表已截断", fontSize = 11.sp, color = muted)
        }
    } else if (card.answer.isNullOrBlank()) {
        Text(fallbackText.ifBlank { "未找到结果" }, fontSize = 12.sp, color = muted)
    }
}

@Composable
private fun WebFetchBody(card: DshChatModel.WebFetchCard, contentText: String, light: Boolean) {
    val uriHandler = LocalUriHandler.current
    val linkColor = if (light) Color(0xFF0A7CFF) else Color(0xFF8B93FF)
    val muted = if (light) Color(0xFF6B7280) else Color(0xFF9BA0AF)
    val textColor = if (light) Color(0xFF1F2329) else Color(0xFFE8E8F0)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.clickable { runCatching { uriHandler.openUri(card.url) } },
    ) {
        Text(
            card.url,
            fontSize = 12.5.sp,
            color = linkColor,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(6.dp))
        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, tint = linkColor, modifier = Modifier.size(14.dp))
    }
    if (contentText.isNotBlank()) {
        val preview = if (contentText.length > 2000) contentText.take(2000) + "\n… (已截断)" else contentText
        Text(preview, fontSize = 12.sp, lineHeight = 18.sp, color = textColor)
    }
    if (card.truncated) {
        Text("内容已截断", fontSize = 11.sp, color = muted)
    }
}

@Composable
private fun SearchBody(card: DshChatModel.SearchCard, light: Boolean) {
    val textColor = if (light) Color(0xFF1F2329) else Color(0xFFE8E8F0)
    val muted = if (light) Color(0xFF6B7280) else Color(0xFF9BA0AF)
    if (card.isMatches) {
        if (card.files.isEmpty()) {
            Text("无结果", fontSize = 12.sp, color = muted)
            return
        }
        card.files.take(20).forEach { fg ->
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(fg.path, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace, color = textColor)
                fg.matches.take(8).forEach { m ->
                    Text(
                        "${m.lineNumber}: ${m.line.trim()}",
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                        color = muted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    } else {
        if (card.paths.isEmpty()) {
            Text("无结果", fontSize = 12.sp, color = muted)
            return
        }
        card.paths.take(30).forEach { p ->
            Text(p, fontSize = 11.5.sp, fontFamily = FontFamily.Monospace, color = textColor)
        }
    }
    if (card.truncated) {
        Text("结果已截断（共 ${card.total} 项）", fontSize = 11.sp, color = muted)
    }
}

@Composable
private fun TerminalBody(card: DshChatModel.TerminalCard, light: Boolean) {
    val textColor = if (light) Color(0xFF1F2329) else Color(0xFFE8E8F0)
    val muted = if (light) Color(0xFF6B7280) else Color(0xFF9BA0AF)
    val cmdBg = if (light) Color(0xFFF3F4F6) else Color(0xFF12141C)

    if (!card.cwd.isNullOrBlank()) {
        Text("目录: ${card.cwd}", fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = muted)
    }
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(cmdBg)
            .horizontalScroll(rememberScrollState())
            .padding(8.dp),
    ) {
        Text("$ ${card.command}", fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = textColor)
    }
    if (card.output.isNotBlank()) {
        val out = if (card.output.length > 3000) card.output.take(3000) + "\n… (已截断)" else card.output
        Box(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
        ) {
            Text(out, fontSize = 11.5.sp, lineHeight = 17.sp, fontFamily = FontFamily.Monospace, color = muted)
        }
    } else if (!card.running) {
        Text("无输出", fontSize = 11.5.sp, color = muted)
    }
}

@Composable
private fun ReadBody(card: DshChatModel.ReadCard, light: Boolean) {
    val textColor = if (light) Color(0xFF1F2329) else Color(0xFFE8E8F0)
    val muted = if (light) Color(0xFF6B7280) else Color(0xFF9BA0AF)
    Text("${card.path} · 共 ${card.totalLines} 行", fontSize = 11.5.sp, fontFamily = FontFamily.Monospace, color = muted)
    Column(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        card.lines.take(40).forEach { ln ->
            Text(
                "${ln.number.toString().padStart(4)}  ${ln.text}",
                fontSize = 11.5.sp,
                lineHeight = 17.sp,
                fontFamily = FontFamily.Monospace,
                color = textColor,
            )
        }
    }
}

@Composable
private fun DiffBody(hunks: List<DshChatModel.DiffHunk>, light: Boolean) {
    val delBg = Color(0xFFC62828).copy(alpha = 0.14f)
    val addBg = Color(0xFF2E7D32).copy(alpha = 0.14f)
    val delFg = if (light) Color(0xFFB91C1C) else Color(0xFFE57373)
    val addFg = if (light) Color(0xFF15803D) else Color(0xFF81C784)
    val muted = if (light) Color(0xFF6B7280) else Color(0xFF9BA0AF)

    hunks.forEach { hunk ->
        Text(hunk.path, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace, color = muted)
        Column(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            hunk.oldText?.lines()?.take(20)?.forEach { line ->
                Text(
                    "- $line",
                    fontSize = 11.5.sp,
                    lineHeight = 17.sp,
                    fontFamily = FontFamily.Monospace,
                    color = delFg,
                    modifier = Modifier.fillMaxWidth().background(delBg).padding(horizontal = 4.dp),
                )
            }
            hunk.newText.lines().take(25).forEach { line ->
                Text(
                    "+ $line",
                    fontSize = 11.5.sp,
                    lineHeight = 17.sp,
                    fontFamily = FontFamily.Monospace,
                    color = addFg,
                    modifier = Modifier.fillMaxWidth().background(addBg).padding(horizontal = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun GenericToolBody(item: ChatItem, light: Boolean) {
    val muted = if (light) Color(0xFF6B7280) else Color(0xFF9BA0AF)
    val textColor = if (light) Color(0xFF1F2329) else Color(0xFFE8E8F0)
    val args = item.tool?.arguments
    if (!args.isNullOrBlank()) {
        Text(
            prettyArgs(args),
            fontSize = 11.5.sp,
            lineHeight = 17.sp,
            fontFamily = FontFamily.Monospace,
            color = muted,
        )
    }
    if (item.toolErrorMessage.isNotBlank()) {
        Text(
            item.toolErrorMessage,
            fontSize = 12.sp,
            color = if (light) Color(0xFFDC2626) else Color(0xFFEF5350),
        )
    }
    if (item.toolResult.isNotBlank()) {
        if (!args.isNullOrBlank()) HorizontalDivider()
        val res = if (item.toolResult.length > 2500) item.toolResult.take(2500) + "\n… (已截断)" else item.toolResult
        Text(res, fontSize = 11.5.sp, lineHeight = 17.sp, fontFamily = FontFamily.Monospace, color = textColor)
    }
}
