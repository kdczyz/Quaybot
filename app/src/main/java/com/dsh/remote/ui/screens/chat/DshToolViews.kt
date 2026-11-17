package com.dsh.remote.ui.screens.chat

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
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoveToInbox
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SmartToy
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
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dsh.remote.gateway.ChatTranscript.ChatItem
import com.dsh.remote.gateway.ChatTranscript.ToolStatus
import com.dsh.remote.ui.md.MarkdownBody
import com.dsh.remote.ui.screens.chat.DshChatModel.ActivityKind
import com.dsh.remote.ui.screens.chat.DshChatModel.GroupMember
import com.dsh.remote.ui.screens.prettyArgs
import java.net.URI

/** DSH 过程组：标题栏（图标 + 类别摘要/实时任务）+ 可折叠内部成员列表。 */
@Composable
internal fun DshProcessGroupRow(
    group: DshChatModel.FlowEntry.ProcessGroup,
    expanded: Boolean,
    onToggle: () -> Unit,
    expandedTools: MutableMap<String, Boolean>,
    light: Boolean,
) {
    val mutedColor = if (light) Color(0xFF6B7280) else MaterialTheme.colorScheme.onSurfaceVariant
    val activeColor = if (light) Color(0xFF0A7CFF) else MaterialTheme.colorScheme.primary
    val titleColor = if (!group.closed) activeColor else mutedColor
    val guideColor = if (light) Color(0xFFD8DCE6) else Color(0xFF2E3240)

    Column(Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable { onToggle() }
                .padding(vertical = 5.dp, horizontal = 2.dp),
        ) {
            ActivityIcon(group.leadActivity, tint = titleColor)
            Spacer(Modifier.width(7.dp))
            Text(
                text = buildString {
                    append(group.title)
                    if (!group.closed && group.detail.isNotBlank()) {
                        append(" · ").append(group.detail)
                    }
                },
                fontSize = 13.5.sp,
                lineHeight = 20.sp,
                color = titleColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Spacer(Modifier.width(4.dp))
            Icon(
                imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                contentDescription = if (expanded) "收起" else "展开",
                tint = mutedColor,
                modifier = Modifier.size(16.dp),
            )
        }

        if (expanded) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min)
                    .padding(start = 7.dp, top = 2.dp, bottom = 4.dp),
            ) {
                Box(
                    Modifier
                        .width(1.5.dp)
                        .fillMaxHeight()
                        .background(guideColor, RoundedCornerShape(1.dp))
                )
                Spacer(Modifier.width(10.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    group.members.forEach { member ->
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

@Composable
private fun ActivityIcon(kind: ActivityKind, tint: Color) {
    if (kind == ActivityKind.COMMANDS) {
        Text(
            text = ">_",
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold,
            color = tint,
        )
        return
    }
    val vec = when (kind) {
        ActivityKind.THINKING -> Icons.Filled.Psychology
        ActivityKind.READ, ActivityKind.READ_IMAGE -> Icons.Filled.Description
        ActivityKind.SEARCH -> Icons.Filled.Search
        ActivityKind.WRITE, ActivityKind.EDIT -> Icons.Filled.Edit
        ActivityKind.CODE -> Icons.Filled.Code
        ActivityKind.WEB_SEARCH, ActivityKind.WEB_FETCH -> Icons.Filled.Public
        ActivityKind.SUBAGENTS -> Icons.Filled.SmartToy
        ActivityKind.PLAN -> Icons.Filled.Checklist
        ActivityKind.QUESTIONS -> Icons.AutoMirrored.Filled.HelpOutline
        ActivityKind.CONTEXT -> Icons.Filled.MoveToInbox
        ActivityKind.TOOLS, ActivityKind.COMMANDS -> Icons.Filled.AutoAwesome
    }
    Icon(vec, contentDescription = null, tint = tint, modifier = Modifier.size(15.dp))
}

@Composable
internal fun DshThinkingRow(member: GroupMember.Thinking, light: Boolean) {
    var open by remember(member.item.key) { mutableStateOf(false) }
    val muted = if (light) Color(0xFF6B7280) else MaterialTheme.colorScheme.onSurfaceVariant
    val bodyBg = if (light) Color.White else Color(0xFF1A1C24)
    val border = if (light) Color(0xFFE5E7EB) else Color(0xFF2D3140)

    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { open = !open }
                .padding(vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Psychology, contentDescription = "思考", tint = muted, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                text = buildString {
                    append("思考")
                    if (member.summary.isNotBlank()) append(" · ").append(member.summary)
                },
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = muted,
                maxLines = if (open) 2 else 1,
                overflow = TextOverflow.Ellipsis,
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
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 3.dp, bottom = 4.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(bodyBg)
                    .border(1.dp, border, RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                MarkdownBody(member.cleanText, streaming = false)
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
    val cardBg = if (light) Color.White else Color(0xFF1A1C24)
    val border = if (light) Color(0xFFE5E7EB) else Color(0xFF2D3140)

    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { open = !open }
                .padding(vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.MoveToInbox, contentDescription = title, tint = muted, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                text = buildString {
                    append(title)
                    if (label.isNotBlank()) append(" · ").append(label)
                    if (item.contextDetail.isNotBlank()) append(" · ").append(item.contextDetail)
                },
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        if (open && item.text.isNotBlank()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 3.dp, bottom = 4.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(cardBg)
                    .border(1.dp, border, RoundedCornerShape(8.dp))
                    .padding(8.dp),
            ) {
                Text(
                    item.text,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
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

    val muted = if (light) Color(0xFF6B7280) else MaterialTheme.colorScheme.onSurfaceVariant
    val primary = if (light) Color(0xFF0A7CFF) else MaterialTheme.colorScheme.primary
    val errorColor = if (light) Color(0xFFDC2626) else MaterialTheme.colorScheme.error
    val titleColor = when (item.toolStatus) {
        ToolStatus.FAILED, ToolStatus.DENIED -> errorColor
        ToolStatus.RUNNING, ToolStatus.STREAMING -> primary
        else -> if (light) Color(0xFF374151) else MaterialTheme.colorScheme.onSurfaceVariant
    }

    val statusBadge: Pair<String, Color>? = when {
        item.toolStatus == ToolStatus.STREAMING -> "准备中" to primary
        item.toolStatus == ToolStatus.RUNNING -> "运行中" to primary
        item.toolStatus == ToolStatus.DENIED -> "已拒绝" to errorColor
        item.toolStatus == ToolStatus.CANCELLED -> "已停止" to muted
        item.toolStatus == ToolStatus.FAILED -> "失败" to errorColor
        terminal != null && terminal.exitCode != null && terminal.exitCode != 0 ->
            "退出码 ${terminal.exitCode}" to errorColor
        terminal != null && terminal.signal != null ->
            "信号 ${terminal.signal}" to errorColor
        webFetch?.statusCode != null && webFetch.statusCode >= 400 ->
            "HTTP ${webFetch.statusCode}" to errorColor
        webFetch?.statusCode != null ->
            "HTTP ${webFetch.statusCode}" to muted
        else -> null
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

    Column(
        Modifier
            .fillMaxWidth()
            .padding(start = (depth * 14).dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .clickable { expandedTools[cardKey] = !expanded }
                .padding(vertical = 3.dp, horizontal = 2.dp),
        ) {
            ActivityIcon(activity, tint = titleColor)
            Spacer(Modifier.width(7.dp))
            Text(
                text = buildString {
                    append(title)
                    if (detail.isNotBlank()) append(" · ").append(detail)
                    if (summarySuffix != null) append(" · ").append(summarySuffix)
                },
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = titleColor,
                maxLines = if (expanded) 3 else 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (statusBadge != null) {
                Spacer(Modifier.width(6.dp))
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = statusBadge.second.copy(alpha = 0.12f),
                ) {
                    Text(
                        statusBadge.first,
                        fontSize = 11.sp,
                        color = statusBadge.second,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                    )
                }
            }
            Spacer(Modifier.width(4.dp))
            Icon(
                if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
                tint = muted,
                modifier = Modifier.size(15.dp),
            )
        }

        if (expanded) {
            val cardBg = if (light) Color.White else Color(0xFF1A1C24)
            val border = if (light) Color(0xFFE2E5EE) else Color(0xFF2D3140)
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = cardBg,
                border = BorderStroke(1.dp, border),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 3.dp, bottom = 5.dp),
            ) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
