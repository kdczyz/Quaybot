package com.dsh.remote.ui.screens.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.TextStyle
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
    val leadGlyph = glyphForActivity(group.leadActivity, isError = hasError)
    val guideColor = if (light) Color(0xFFE5E7EB) else Color(0xFF282C3A)
    val mutedText = if (light) Color(0xFF8C93A1) else Color(0xFF8E95A5)
    val shimmerHighlight = if (light) Color(0xFF1F2937) else Color(0xFFFFFFFF)
    val headerIconTint = if (hasError) TraceErrorRed else mutedText
    val arrowRot by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "processGroupChevron",
    )

    Column(Modifier.fillMaxWidth()) {
        // 轨迹第一行与所有子行均完全悬浮（无背板、无外框），SVG 图标同色无背景盒
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable { onToggle() },
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 2.dp, vertical = 5.dp),
            ) {
                Icon(
                    imageVector = leadGlyph.imageVector,
                    contentDescription = null,
                    tint = headerIconTint,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(8.dp))
                val headerText = buildString {
                    append(group.title)
                    if (isRunning && group.detail.isNotBlank()) {
                        append(" · ").append(group.detail)
                    }
                }
                val termSp = DshTheme.terminalFontSizeSp
                ShimmerSweepText(
                    text = headerText,
                    active = isRunning,
                    baseColor = if (hasError) TraceErrorRed else mutedText,
                    highlightColor = shimmerHighlight,
                    fontSize = termSp.sp,
                    lineHeight = (termSp * 1.46f).sp,
                    fontWeight = if (isRunning || hasError) FontWeight.Medium else FontWeight.Normal,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(6.dp))
                if (hasError) {
                    Text(
                        text = "报错 · ${group.members.size}步",
                        fontSize = 11.sp,
                        color = TraceErrorRed,
                    )
                    Spacer(Modifier.width(4.dp))
                } else if (group.members.size > 1) {
                    Text(
                        text = "${group.members.size}步",
                        fontSize = 11.sp,
                        color = mutedText.copy(alpha = 0.8f),
                    )
                    Spacer(Modifier.width(4.dp))
                }
                Icon(
                    imageVector = Icons.Filled.KeyboardArrowDown,
                    contentDescription = if (expanded) "收起" else "展开",
                    tint = mutedText,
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
                    .padding(start = 2.dp, top = 4.dp, bottom = 4.dp),
            ) {
                group.members.forEachIndexed { idx, member ->
                    val isLast = idx == group.members.lastIndex
                    val (nodeGlyph, isNodeError, isNodeRunning) = when (member) {
                        is GroupMember.Thinking -> Triple(
                            AgentTraceGlyph.THINKING_REASONING,
                            false,
                            member.item.streaming || (isRunning && isLast),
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
                    val nodeIconTint = if (isNodeError) TraceErrorRed else mutedText

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min),
                    ) {
                        // 左侧悬浮无框 SVG 图标（与字体同色）+ 极细连接竖线
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .width(18.dp)
                                .fillMaxHeight(),
                        ) {
                            Spacer(Modifier.height(4.dp))
                            Icon(
                                imageVector = nodeGlyph.imageVector,
                                contentDescription = null,
                                tint = nodeIconTint,
                                modifier = Modifier.size(15.dp),
                            )
                            if (!isLast) {
                                Spacer(Modifier.height(3.dp))
                                Box(
                                    modifier = Modifier
                                        .width(1.dp)
                                        .weight(1f)
                                        .background(guideColor.copy(alpha = 0.65f)),
                                )
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .padding(bottom = if (isLast) 2.dp else 5.dp),
                        ) {
                            when (member) {
                                is GroupMember.Thinking -> DshThinkingRow(member, light, forceRunning = isNodeRunning)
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

/**
 * 淡灰无线条字体与从左到右流光动画：
 * - [active] == true：持续由左向右扫过亮光渐变，提示步骤正在运行；
 * - [active] == false：静止的淡灰文字，无任何动画效果。
 */
@Composable
internal fun ShimmerSweepText(
    text: String,
    active: Boolean,
    baseColor: Color,
    highlightColor: Color,
    fontSize: androidx.compose.ui.unit.TextUnit = 12.5.sp,
    lineHeight: androidx.compose.ui.unit.TextUnit = 18.sp,
    fontWeight: FontWeight = FontWeight.Normal,
    fontFamily: FontFamily = FontFamily.Default,
    maxLines: Int = 1,
    modifier: Modifier = Modifier,
) {
    if (!active) {
        Text(
            text = text,
            fontSize = fontSize,
            lineHeight = lineHeight,
            fontWeight = fontWeight,
            fontFamily = fontFamily,
            color = baseColor,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            modifier = modifier,
        )
        return
    }
    val transition = rememberInfiniteTransition(label = "toolTextShimmer")
    val shift by transition.animateFloat(
        initialValue = -0.3f,
        targetValue = 1.3f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1250, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "shimmerOffset",
    )
    val startX = shift * 620f
    val brush = Brush.linearGradient(
        colors = listOf(baseColor, highlightColor, baseColor),
        start = Offset(startX - 130f, 0f),
        end = Offset(startX + 130f, 0f),
    )
    Text(
        text = text,
        style = TextStyle(
            brush = brush,
            fontSize = fontSize,
            lineHeight = lineHeight,
            fontWeight = fontWeight,
            fontFamily = fontFamily,
        ),
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

@Composable
internal fun DshThinkingRow(member: GroupMember.Thinking, light: Boolean, forceRunning: Boolean = false) {
    var open by remember(member.item.key) { mutableStateOf(false) }
    val muted = if (light) Color(0xFF8C93A1) else Color(0xFF8E95A5)
    val shimmerHighlight = if (light) Color(0xFF1F2937) else Color(0xFFFFFFFF)
    val isRunning = member.item.streaming || forceRunning
    val previewScroll = rememberScrollState()
    LaunchedEffect(member.cleanText.length, isRunning) {
        if (isRunning && member.cleanText.isNotEmpty()) {
            previewScroll.scrollTo(previewScroll.maxValue)
        }
    }
    val chevronRot by animateFloatAsState(
        targetValue = if (open) 180f else 0f,
        animationSpec = tween(200),
        label = "thinkChevron",
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { open = !open }
            .padding(vertical = 3.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            val headerText = buildString {
                append("思考推理")
                if (!isRunning && member.summary.isNotBlank()) append("  ").append(member.summary)
            }
            val termSp = DshTheme.terminalFontSizeSp
            val subTermSp = (termSp - 0.5f).coerceIn(10f, 20f)
            ShimmerSweepText(
                text = headerText,
                active = isRunning,
                baseColor = muted,
                highlightColor = shimmerHighlight,
                fontSize = subTermSp.sp,
                lineHeight = (subTermSp * 1.44f).sp,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            if (!isRunning && member.cleanText.isNotBlank()) {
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
        // 正在思考时自动向下展开三排并滚动刷新；思考结束后自动收起
        AnimatedVisibility(
            visible = isRunning && member.cleanText.isNotBlank(),
            enter = expandVertically(tween(180)) + fadeIn(tween(150)),
            exit = shrinkVertically(tween(180)) + fadeOut(tween(120)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp)
                    .heightIn(max = 56.dp)
                    .verticalScroll(previewScroll),
            ) {
                val thinkSp = (DshTheme.terminalFontSizeSp - 1f).coerceIn(10f, 19f)
                Text(
                    text = member.cleanText,
                    fontSize = thinkSp.sp,
                    lineHeight = (thinkSp * 1.5f).sp,
                    color = muted,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        AnimatedVisibility(visible = !isRunning && open && member.cleanText.isNotBlank()) {
            Column(Modifier.padding(top = 6.dp)) {
                MarkdownBody(member.cleanText, streaming = false)
            }
        }
    }
}

@Composable
internal fun DshContextRow(item: ChatItem, light: Boolean) {
    var open by remember(item.key) { mutableStateOf(false) }
    val muted = if (light) Color(0xFF8C93A1) else Color(0xFF8E95A5)
    val title = if (item.contextKind == "session-reference") "跨会话召回" else "上下文注入"
    val label = item.producerLabel.ifBlank { item.contextKind }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = item.text.isNotBlank()) { open = !open }
            .padding(vertical = 3.dp),
    ) {
        val ctxSp = (DshTheme.terminalFontSizeSp - 0.5f).coerceIn(10f, 20f)
        Text(
            text = buildString {
                append(title)
                if (label.isNotBlank()) append("  ").append(label)
                if (item.contextDetail.isNotBlank()) append(" · ").append(item.contextDetail)
            },
            fontSize = ctxSp.sp,
            lineHeight = (ctxSp * 1.44f).sp,
            color = muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
        AnimatedVisibility(visible = open && item.text.isNotBlank()) {
            Column(Modifier.padding(top = 5.dp)) {
                Text(
                    item.text,
                    fontSize = (ctxSp - 1f).coerceAtLeast(10f).sp,
                    lineHeight = (ctxSp * 1.42f).sp,
                    fontFamily = FontFamily.Monospace,
                    color = muted,
                )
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
    val glyph = glyphForActivity(activity, isError = isErrorState)

    val muted = if (light) Color(0xFF8C93A1) else Color(0xFF8E95A5)
    val shimmerHighlight = if (light) Color(0xFF1F2937) else Color(0xFFFFFFFF)
    val inlineColor = if (isErrorState) TraceErrorRed else muted

    // 仅保留异常/被取消态的精简文字标识；删除“已完成”字样卡片
    val errorInlineTag: String? = when {
        item.toolStatus == ToolStatus.DENIED -> "已拒绝"
        item.toolStatus == ToolStatus.CANCELLED -> "已停止"
        item.toolStatus == ToolStatus.FAILED -> "失败"
        terminal != null && terminal.exitCode != null && terminal.exitCode != 0 -> "退出码 ${terminal.exitCode}"
        terminal != null && terminal.signal != null -> "信号 ${terminal.signal}"
        webFetch?.statusCode != null && webFetch.statusCode >= 400 -> "HTTP ${webFetch.statusCode}"
        else -> null
    }

    val summarySuffix: String? = when {
        search != null && search.isMatches -> {
            val shown = search.files.sumOf { it.matches.size }
            "${shown}处匹配·${search.files.size}文件"
        }
        search != null -> "${search.paths.size}个路径"
        read != null && read.totalLines > 0 -> "${read.lines.size}/${read.totalLines}行"
        else -> null
    }

    val subLine = buildString {
        if (detail.isNotBlank()) append(detail)
        if (summarySuffix != null) {
            if (isNotEmpty()) append(" · ")
            append(summarySuffix)
        }
    }
    // 「运行命令」与命令文本并排单行展示（无线条、无背板、淡灰字；运行中附带左→右字体流光动画）
    val combinedRowText = if (subLine.isNotBlank()) "$title  $subLine" else title

    val chevronRot by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(200),
        label = "toolChevron",
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = (depth * 10).dp)
            .clickable { expandedTools[cardKey] = !expanded }
            .padding(vertical = 3.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (depth > 0) {
                Icon(
                    imageVector = glyph.imageVector,
                    contentDescription = null,
                    tint = inlineColor,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(6.dp))
            }
            val toolRowSp = (DshTheme.terminalFontSizeSp - 0.5f).coerceIn(10f, 20f)
            ShimmerSweepText(
                text = combinedRowText,
                active = isRunningState,
                baseColor = inlineColor,
                highlightColor = shimmerHighlight,
                fontSize = toolRowSp.sp,
                lineHeight = (toolRowSp * 1.44f).sp,
                maxLines = if (expanded) 2 else 1,
                modifier = Modifier.weight(1f),
            )
            if (errorInlineTag != null) {
                Spacer(Modifier.width(6.dp))
                Text(
                    text = errorInlineTag,
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace,
                    color = TraceErrorRed,
                    maxLines = 1,
                )
            }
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

        AnimatedVisibility(visible = expanded) {
            Column(Modifier.padding(top = 6.dp, bottom = 2.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
    val codeSp = DshTheme.codeFontSizeSp
    if (card.isMatches) {
        if (card.files.isEmpty()) {
            Text("无结果", fontSize = codeSp.sp, color = muted)
            return
        }
        card.files.take(20).forEach { fg ->
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(fg.path, fontSize = codeSp.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace, color = textColor)
                fg.matches.take(8).forEach { m ->
                    Text(
                        "${m.lineNumber}: ${m.line.trim()}",
                        fontSize = (codeSp - 0.5f).coerceAtLeast(10f).sp,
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
            Text("无结果", fontSize = codeSp.sp, color = muted)
            return
        }
        card.paths.take(30).forEach { p ->
            Text(p, fontSize = (codeSp - 0.5f).coerceAtLeast(10f).sp, fontFamily = FontFamily.Monospace, color = textColor)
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
    val termSp = DshTheme.terminalFontSizeSp
    val outSp = (termSp - 0.5f).coerceAtLeast(10f)

    if (!card.cwd.isNullOrBlank()) {
        Text("目录: ${card.cwd}", fontSize = (termSp - 1.5f).coerceAtLeast(10f).sp, fontFamily = FontFamily.Monospace, color = muted)
    }
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(cmdBg)
            .horizontalScroll(rememberScrollState())
            .padding(8.dp),
    ) {
        Text("$ ${card.command}", fontSize = termSp.sp, lineHeight = (termSp * 1.45f).sp, fontFamily = FontFamily.Monospace, color = textColor)
    }
    if (card.output.isNotBlank()) {
        val out = if (card.output.length > 3000) card.output.take(3000) + "\n… (已截断)" else card.output
        Box(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
        ) {
            Text(out, fontSize = outSp.sp, lineHeight = (outSp * 1.48f).sp, fontFamily = FontFamily.Monospace, color = muted)
        }
    } else if (!card.running) {
        Text("无输出", fontSize = outSp.sp, color = muted)
    }
}

@Composable
private fun ReadBody(card: DshChatModel.ReadCard, light: Boolean) {
    val textColor = if (light) Color(0xFF1F2329) else Color(0xFFE8E8F0)
    val muted = if (light) Color(0xFF6B7280) else Color(0xFF9BA0AF)
    val codeSp = DshTheme.codeFontSizeSp
    Text("${card.path} · 共 ${card.totalLines} 行", fontSize = (codeSp - 0.5f).coerceAtLeast(10f).sp, fontFamily = FontFamily.Monospace, color = muted)
    Column(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        card.lines.take(40).forEach { ln ->
            Text(
                "${ln.number.toString().padStart(4)}  ${ln.text}",
                fontSize = codeSp.sp,
                lineHeight = (codeSp * 1.48f).sp,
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
    val codeSp = DshTheme.codeFontSizeSp

    hunks.forEach { hunk ->
        Text(hunk.path, fontSize = codeSp.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace, color = muted)
        Column(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            hunk.oldText?.lines()?.take(20)?.forEach { line ->
                Text(
                    "- $line",
                    fontSize = codeSp.sp,
                    lineHeight = (codeSp * 1.48f).sp,
                    fontFamily = FontFamily.Monospace,
                    color = delFg,
                    modifier = Modifier.fillMaxWidth().background(delBg).padding(horizontal = 4.dp),
                )
            }
            hunk.newText.lines().take(25).forEach { line ->
                Text(
                    "+ $line",
                    fontSize = codeSp.sp,
                    lineHeight = (codeSp * 1.48f).sp,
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
    val codeSp = DshTheme.codeFontSizeSp
    val args = item.tool?.arguments
    if (!args.isNullOrBlank()) {
        Text(
            prettyArgs(args),
            fontSize = codeSp.sp,
            lineHeight = (codeSp * 1.48f).sp,
            fontFamily = FontFamily.Monospace,
            color = muted,
        )
    }
    if (item.toolErrorMessage.isNotBlank()) {
        Text(
            item.toolErrorMessage,
            fontSize = codeSp.sp,
            color = if (light) Color(0xFFDC2626) else Color(0xFFEF5350),
        )
    }
    if (item.toolResult.isNotBlank()) {
        if (!args.isNullOrBlank()) HorizontalDivider()
        val res = if (item.toolResult.length > 2500) item.toolResult.take(2500) + "\n… (已截断)" else item.toolResult
        Text(res, fontSize = codeSp.sp, lineHeight = (codeSp * 1.48f).sp, fontFamily = FontFamily.Monospace, color = textColor)
    }
}
