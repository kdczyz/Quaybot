package com.dsh.remote.ui.screens.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.MoveToInbox
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material3.Icon
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dsh.remote.gateway.LiveSession
import com.dsh.remote.ui.screens.contextLabel
import com.dsh.remote.ui.screens.prettyArgs
import com.dsh.remote.ui.screens.toolDisplayName
import com.dsh.remote.ui.screens.toolSummary

// remote 原 ChatScreen.kt 里的消息列表，原样抽出，ChatScreen 和复刻入口共用：
// 会话格式与气泡沿用 remote 的 —— 用户气泡（primaryContainer 右气泡）、
// 流式纯文本 + ▍光标、MarkdownBody 最终回复、💭 思考、> 工具卡、📥 上下文注入、Notice。
// 数据直接订阅 live.itemsFlow（ChatTranscript.ChatItem，按 kind 渲染，不走旧 mergeRows）。
// contentPadding：ChatScreen 用默认（顶栏/输入栏在 Scaffold/Column 里）；
// 复刻入口顶栏/输入栏是悬浮覆盖层，传 top=88dp/bottom=100dp 避开。
// light：复刻入口的浅色页（true）——整个列表包一层浅色主题（黑字，行内代码/表格/代码块都变浅底黑字），
// 助手消息套灰色气泡底（#E9EBEE），用户气泡用浅蓝底（#DCEBFE）黑字；
// ChatScreen（false）保持 remote 原来的深色渲染，不动。
// 注意：光包 lightColorScheme 不够 —— MainActivity 的 Surface 会提供浅色的 LocalContentColor，
// MarkdownBody 的正文/列表/流式文本都没写死颜色，全靠继承它，所以 v5 里正文还是发白。
// 这里在 light 模式下显式把 LocalContentColor 提供成黑色，正文才真正变黑。
@Composable
internal fun RemoteMessageList(
    live: LiveSession,
    listState: LazyListState,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    light: Boolean = false,
) {
    if (light) {
        MaterialTheme(colorScheme = lightColorScheme()) {
            CompositionLocalProvider(LocalContentColor provides Color.Black) {
                RemoteMessageListContent(live, listState, modifier, contentPadding, light = true)
            }
        }
    } else {
        RemoteMessageListContent(live, listState, modifier, contentPadding, light = false)
    }
}

@Composable
private fun RemoteMessageListContent(
    live: LiveSession,
    listState: LazyListState,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    light: Boolean = false,
) {
    val items by live.itemsFlow.collectAsState()
    val expandedTools = remember(live) { mutableStateMapOf<String, Boolean>() }
    var autoFollow by remember { mutableStateOf(true) }

    // 用户手动上滚 → 暂停跟随；回到底部 → 恢复
    LaunchedEffect(listState, items.size) {
        snapshotFlow {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= items.size - 2
        }.collect { autoFollow = it }
    }
    LaunchedEffect(items.size) {
        if (autoFollow) listState.scrollToItem((items.size - 1).coerceAtLeast(0))
    }

    // 切换会话时 items 会先被清空（LiveSession.openSession），此时恢复自动跟随，
    // 新会话消息一到就自动滚到底部，不会卡在旧的滚动位置
    LaunchedEffect(items.isEmpty()) {
        if (items.isEmpty()) autoFollow = true
    }

    LazyColumn(
        // 键盘跟随走入口的 dispatchRawDelta + 动态底部 contentPadding（见 ChatReplicaScreen），
        // 这里不再挂 imeNestedScroll（1.7.2 上它推不动列表，还会跟 dispatchRawDelta 打架）
        modifier = modifier.padding(horizontal = 10.dp),
        state = listState,
        contentPadding = contentPadding,
    ) {
        itemsIndexed(
            items = items,
            key = { i, it -> "${it.key}#$i" },
            contentType = { _, it -> it.kind.name },
        ) { _, item ->
            when (item.kind) {
                com.dsh.remote.gateway.ChatTranscript.Kind.User -> UserBubble(
                    item.text,
                    light = light,
                    images = item.images,
                )
                com.dsh.remote.gateway.ChatTranscript.Kind.Assistant ->
                    if (item.streaming) {
                        if (light) GrayBubble { StreamingPlainText(item.text) }
                        else StreamingPlainText(item.text)
                    } else {
                        if (light) GrayBubble { MarkdownBlock(item.text, streaming = false) }
                        else MarkdownBlock(item.text, streaming = false)
                    }
                com.dsh.remote.gateway.ChatTranscript.Kind.Thinking -> {
                    // 思考轨迹：💭 思考 · <首行摘要>（点击展开全文）
                    var open by remember(item.key) { mutableStateOf(false) }
                    val summary = item.text.trim().lineSequence().firstOrNull { it.isNotBlank() } ?: ""
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable { open = !open }
                            .padding(vertical = 5.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Icon(
                            Icons.Filled.Psychology,
                            contentDescription = "思考",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            buildString {
                                append("思考")
                                if (summary.isNotBlank()) append(" · ").append(summary)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = if (open) 40 else 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                com.dsh.remote.gateway.ChatTranscript.Kind.Tool -> {
                    // 执行轨迹：>_ <工具中文名> · <摘要>（点击展开参数与结果）
                    val cardKey = item.key
                    val expanded = expandedTools[cardKey] ?: false
                    val statusMark = when (item.toolStatus) {
                        com.dsh.remote.gateway.ChatTranscript.ToolStatus.SUCCEEDED -> ""
                        com.dsh.remote.gateway.ChatTranscript.ToolStatus.FAILED -> "  ✗ 失败"
                        com.dsh.remote.gateway.ChatTranscript.ToolStatus.DENIED -> "  ⊘ 已拒绝"
                        com.dsh.remote.gateway.ChatTranscript.ToolStatus.CANCELLED -> "  — 已取消"
                        com.dsh.remote.gateway.ChatTranscript.ToolStatus.AWAITING_APPROVAL -> "  ⏳ 待批准"
                        com.dsh.remote.gateway.ChatTranscript.ToolStatus.RUNNING -> "  …"
                        else -> ""
                    }
                    Column(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable { expandedTools[cardKey] = !expanded }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text(
                                ">_", fontSize = 12.sp, fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(end = 8.dp)
                            )
                            Text(
                                buildString {
                                    append(toolDisplayName(item.tool?.name ?: "tool"))
                                    val sum = toolSummary(item.tool?.name ?: "", item.tool?.arguments ?: "")
                                    if (sum.isNotBlank()) append(" · ").append(sum)
                                    append(statusMark)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (item.toolStatus == com.dsh.remote.gateway.ChatTranscript.ToolStatus.FAILED)
                                    MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = if (expanded) 60 else 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (expanded) {
                            Column(
                                Modifier.fillMaxWidth()
                                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(6.dp))
                                    .padding(8.dp),
                            ) {
                                if (!item.tool?.arguments.isNullOrBlank()) {
                                    Text(
                                        prettyArgs(item.tool.arguments),
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (item.toolResult.isNotBlank()) {
                                    if (!item.tool?.arguments.isNullOrBlank())
                                        HorizontalDivider(Modifier.padding(vertical = 6.dp))
                                    Text(
                                        item.toolResult,
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                                    )
                                }
                            }
                        }
                    }
                }
                com.dsh.remote.gateway.ChatTranscript.Kind.Context -> {
                    // 上下文注入轨迹：📥 上下文注入 · <类型> · <摘要>
                    val label = item.contextKind.ifBlank { contextLabel(item.text).first }
                    val detail = item.contextDetail.ifBlank { contextLabel(item.text).second }
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 3.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Icon(
                            Icons.Filled.MoveToInbox,
                            contentDescription = "上下文注入",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            buildString {
                                append("上下文注入")
                                if (label.isNotBlank()) append(" · ").append(label)
                                if (detail.isNotBlank()) append(" · ").append(detail)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                com.dsh.remote.gateway.ChatTranscript.Kind.Notice -> Text(
                    item.text,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                )
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

// 浅色页：助手消息的灰色气泡底（#E9EBEE，复刻 AI 气泡的色），里面的 Markdown 在浅色主题下是黑字
@Composable
private fun GrayBubble(content: @Composable () -> Unit) {
    Box(
        Modifier.fillMaxWidth()
            .background(BubbleGray, RoundedCornerShape(16.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) { content() }
}

@Composable
private fun UserBubble(text: String, light: Boolean = false, images: Int = 0) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Surface(
            color = if (light) BubbleBlue else MaterialTheme.colorScheme.primaryContainer,
            shape = MaterialTheme.shapes.medium,
        ) {
            // 浅色页用黑字（复刻用户气泡的浅蓝底 #DCEBFE）；深色页沿用 remote 的默认文字色
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(10.dp)
            ) {
                Text(text, color = if (light) Color.Black else Color.Unspecified)
                if (images > 0) {
                    Spacer(Modifier.width(6.dp))
                    Icon(
                        Icons.Filled.Image,
                        contentDescription = "图片",
                        tint = if (light) Color.Black else LocalContentColor.current,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(2.dp))
                    Text("$images", color = if (light) Color.Black else Color.Unspecified, fontSize = 13.sp)
                }
            }
        }
    }
}

/**
 * 流式中的 assistant 文本：**不做任何 Markdown 解析**。
 *
 * DSH 每字一帧（实测 100~215 fps）× Markdown 全文重解析 = 主线程被正则编译打满（实测 ANR 25s）。
 * 流式期间用纯 Text 渲染，settle 后再交给 MarkdownBody 解析一次。
 */
@Composable
private fun StreamingPlainText(text: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
        Column(Modifier.fillMaxWidth()) {
            Text(
                text,
                fontSize = 15.5.sp,
                lineHeight = 26.sp,
            )
            Text("▍", color = MaterialTheme.colorScheme.primary, fontSize = 15.sp)
        }
    }
}

@Composable
private fun MarkdownBlock(text: String, streaming: Boolean) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
        Column(Modifier.fillMaxWidth()) {
            com.dsh.remote.ui.md.MarkdownBody(text, streaming = streaming)
            if (streaming) Text("▍", color = MaterialTheme.colorScheme.primary, fontSize = 15.sp)
        }
    }
}
