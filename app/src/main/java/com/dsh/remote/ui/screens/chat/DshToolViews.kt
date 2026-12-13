package com.dsh.remote.ui.screens.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.ui.draw.drawBehind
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

/**
 * DSH 过程组：参考 agent_svg.html 的 SVG 节点 + 垂直连线轨迹卡片，采用蓝（运行态）/ 绿（完成态）/ 红（报错）三色语义。
 *
 * 「工作步骤展示」三档在这里落地（策略见 [DshChatModel.TranscriptViewMode]）：
 * - 简洁：折叠态只剩最新 1 条步骤，点标题才铺开全部；
 * - 标准：折叠态最多铺 3 条步骤行，点标题补上其余；
 * - 详细：运行中铺开全部步骤，隐藏思考与工具详情；历史流程可点标题展开。
 *
 * 第四档「不展示工具调用」在 [DshChatModel.buildFlowEntries] 里就把整组去掉，这个组件不会被调用。
 */
@Composable
internal fun DshProcessGroupRow(
    group: DshChatModel.FlowEntry.ProcessGroup,
    expanded: Boolean,
    onToggle: () -> Unit,
    expandedTools: MutableMap<String, Boolean>,
    light: Boolean,
    view: String = DshChatModel.TranscriptViewMode.COMPACT,
    /**
     * 本轮已结束、且当前是收起态：整组收成**一行摘要**（标题 + 工具调用次数），
     * 一条步骤行都不铺；点开才按 [view] 档位铺行。见
     * [DshChatModel.TranscriptViewMode.collapsesToSummary]。
     */
    collapseToSummary: Boolean = false,
) {
    val policy = DshChatModel.TranscriptViewMode.normalize(view)
    val autoExpandTool = DshChatModel.TranscriptViewMode.autoExpandsToolDetail(policy)
    // 收起为一行摘要：会话结束后只看结果，过程不占位（对齐 dsh-Go 的 TurnProcessRow）。
    val summaryOnly = collapseToSummary && !expanded
    // 详细档按要求不渲染思考行；简洁 / 标准保留（简洁档折叠态看不到，展开后可见）。
    val visibleMembers = remember(group.members, policy) {
        if (DshChatModel.TranscriptViewMode.showsThinkingRows(policy)) group.members
        else group.members.filterNot { it is GroupMember.Thinking }
    }
    // 折叠态只铺「最新的 N 条」窗口（简洁 1 / 标准 3），实时轨迹永远贴最新；
    // 展开后更早的步骤在窗口上方补出来，最新窗口位置不动。
    // 详细 limit 为 MAX，窗口即全部、earlierRows 为空。
    val windowRows = if (group.closed) {
        DshChatModel.TranscriptViewMode.latestWindow(visibleMembers, policy)
    } else {
        // 运行中的长轨迹（工具循环几百步）：一个过程组是 LazyColumn 的一个条目，
        // 条目内部不做虚拟化 —— 只铺尾部窗口，剩下的点开再看。
        DshChatModel.TranscriptViewMode.liveWindow(visibleMembers, policy)
    }
    val earlierRows = visibleMembers.dropLast(windowRows.size)
    val showAll = expanded
    // 摘要行上的计数只在收起态出现：展开后步骤行自己说明了有多少次调用。
    val summarySuffix = remember(group.members) { DshChatModel.toolCallSummarySuffix(group.members) }

    val hasError = remember(group.members) {
        group.members.any { m -> m is GroupMember.Tool && DshChatModel.toolHasError(m.item) }
    }
    val isRunning = !group.closed
    val leadGlyph = glyphForActivity(group.leadActivity, isError = hasError)
    val mutedText = if (light) Color(0xFF8C93A1) else Color(0xFF8E95A5)
    val shimmerHighlight = if (light) Color(0xFF1F2937) else Color(0xFFFFFFFF)
    val headerIconTint = if (hasError) TraceErrorRed else mutedText
    val arrowRot by animateFloatAsState(
        targetValue = if (showAll) 180f else 0f,
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "processGroupChevron",
    )

    Column(Modifier.fillMaxWidth()) {
        // 折叠标签：无背板悬浮（仅文字 + 点阵思考动画），展开内容在下方 Column，保持不动。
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
                // 胶囊左侧：运行/报错态用思考动效（跟随个性化选择）；完成态保留原语义 SVG 图标。
                if (isRunning || hasError) {
                    ThinkingEffectCanvas(
                        presetId = ThinkingEffectPrefs.presetId.value,
                        active = isRunning,
                        modifier = Modifier.size(18.dp),
                        colorOverride = if (hasError) TraceErrorRed else null,
                    )
                } else {
                    Icon(
                        imageVector = leadGlyph.imageVector,
                        contentDescription = null,
                        tint = headerIconTint,
                        modifier = Modifier.size(16.dp),
                    )
                }
                Spacer(Modifier.width(8.dp))
                val headerText = buildString {
                    append(group.title)
                    when {
                        // 收起态：标题 + 「· N 次工具调用」，一行说清这轮干了什么、几次调用。
                        summaryOnly -> append(summarySuffix)
                        isRunning && group.detail.isNotBlank() -> append(" · ").append(group.detail)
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
                } else if (group.members.size > 1 && !summaryOnly) {
                    // 折叠时把「更早还有几步没铺出来」写在标题旁；全铺开/收成摘要时不再重复计数
                    val hiddenSteps = if (showAll) 0 else earlierRows.size
                    val countText = if (hiddenSteps in 1 until group.members.size) {
                        "${group.members.size}步 · 还有${hiddenSteps}步"
                    } else {
                        "${group.members.size}步"
                    }
                    Text(
                        text = countText,
                        fontSize = 11.sp,
                        color = mutedText.copy(alpha = 0.8f),
                    )
                    Spacer(Modifier.width(4.dp))
                }
                Icon(
                    imageVector = Icons.Filled.KeyboardArrowDown,
                    contentDescription = if (expanded) "收起" else "展开",
                    tint = mutedText.copy(alpha = 0.9f),
                    modifier = Modifier
                        .size(16.dp)
                        .graphicsLayer { rotationZ = arrowRot },
                )
            }
        }

        // 长轨迹（成员 > 8）用纯淡入淡出，避免 expandVertically 逐帧测量上百个子节点导致掉帧；
        // 短轨迹保留高度展开动画，观感不变。
        val longGroup = group.members.size > 8
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 2.dp),
        ) {
            // 更早的步骤：默认收起；展开时从底边向上铺开（expandFrom=Bottom），
            // 顶边向上延伸、下方最新窗口位置不动 —— 视觉是「向上展开」，符合收起/展开方向直觉。
            if (earlierRows.isNotEmpty()) {
                AnimatedVisibility(
                    visible = showAll,
                    enter = if (longGroup) fadeIn(tween(140)) else
                        expandVertically(expandFrom = Alignment.Bottom, animationSpec = tween(220, easing = FastOutSlowInEasing)) + fadeIn(tween(180)),
                    exit = if (longGroup) fadeOut(tween(120)) else
                        shrinkVertically(shrinkTowards = Alignment.Bottom, animationSpec = tween(180, easing = FastOutSlowInEasing)) + fadeOut(tween(130)),
                ) {
                    Column(Modifier.fillMaxWidth()) {
                        earlierRows.forEach { member ->
                            ProcessMemberRow(
                                member = member,
                                // 不是整组最后一行，竖线继续向下接到最新窗口
                                isLast = false,
                                groupRunning = isRunning,
                                autoExpandTool = autoExpandTool,
                                expandedTools = expandedTools,
                                light = light,
                            )
                        }
                    }
                }
            }
            // 最新窗口：折叠态 1 / 3 条，永远跟着实时轨迹往下滚。
            // 收成一行摘要时窗口整体不铺（少 1~3 个步骤行节点的测量与排版，长轨迹尤其明显）。
            if (windowRows.isNotEmpty() && !summaryOnly) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = if (earlierRows.isEmpty()) 4.dp else 0.dp, bottom = 4.dp),
                ) {
                    windowRows.forEachIndexed { idx, member ->
                        ProcessMemberRow(
                            member = member,
                            // 窗口末行就是整组最后一步，连线在此收尾
                            isLast = idx == windowRows.lastIndex,
                            groupRunning = isRunning,
                            autoExpandTool = autoExpandTool,
                            expandedTools = expandedTools,
                            light = light,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 过程组内的一行轨迹：左侧图标 + 竖线，右侧按成员类型渲染思考 / 工具 / 上下文。
 * 抽出来供「折叠态已铺行」与「展开后缀行」共用，保证连线与状态色一致。
 */
@Composable
private fun ProcessMemberRow(
    member: GroupMember,
    isLast: Boolean,
    groupRunning: Boolean,
    autoExpandTool: Boolean,
    expandedTools: MutableMap<String, Boolean>,
    light: Boolean,
) {
    val mutedText = if (light) Color(0xFF8C93A1) else Color(0xFF8E95A5)
    val guideColor = if (light) Color(0xFFE5E7EB) else Color(0xFF282C3A)
    val (nodeGlyph, isNodeError, isNodeRunning) = when (member) {
        is GroupMember.Thinking -> Triple(
            AgentTraceGlyph.THINKING_REASONING,
            false,
            member.item.streaming || (groupRunning && isLast),
        )
        is GroupMember.Context -> Triple(
            AgentTraceGlyph.CONTEXT_INJECTION,
            false,
            false,
        )
        is GroupMember.Tool -> {
            val st = member.item.toolStatus
            val err = DshChatModel.toolHasError(member.item)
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
            .fillMaxWidth(),
    ) {
        // 左侧图标 + 连接线：用 drawBehind 画整列竖线，替代 height(IntrinsicSize.Min)。
        // IntrinsicSize.Min 会对组内每个 member 做两次完整 intrinsic 测量，
        // 长轨迹展开时是 O(n) × 2 的昂贵操作 —— 直接导致展开卡顿掉帧。
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .width(18.dp)
                .drawBehind {
                    if (!isLast) {
                        drawLine(
                            color = guideColor.copy(alpha = 0.65f),
                            start = Offset(size.width / 2f, 0f),
                            end = Offset(size.width / 2f, size.height),
                            strokeWidth = 1f,
                        )
                    }
                },
        ) {
            Spacer(Modifier.height(4.dp))
            Icon(
                imageVector = nodeGlyph.imageVector,
                contentDescription = null,
                tint = nodeIconTint,
                modifier = Modifier.size(15.dp),
            )
            if (!isLast) Spacer(Modifier.height(3.dp))
        }
        Spacer(Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .weight(1f)
                .padding(bottom = if (isLast) 2.dp else 5.dp),
        ) {
            when (member) {
                is GroupMember.Thinking -> DshThinkingRow(
                    member = member,
                    light = light,
                    forceRunning = isNodeRunning,
                    autoOpen = autoExpandTool,
                )
                is GroupMember.Tool -> DshToolRow(
                    item = member.item,
                    expandedTools = expandedTools,
                    light = light,
                    autoExpand = autoExpandTool,
                )
                is GroupMember.Context -> DshContextRow(member.item, light)
            }
        }
    }
}

/**
 * 淡灰无线条字体 + 从左到右流光。
 *
 * 性能关键：流光只走「绘制阶段」，不触发 Text 的重组/重排。
 * 旧实现用 rememberInfiniteTransition 每帧改 Brush 喂给 Text.style，
 * 长轨迹里多个 running 行同时逐帧重组 Text（重新 measure/排版）→ 展开卡顿掉帧。
 * 现在文字本身是静态的，动画值在 draw 阶段读取，逐帧只重绘一层渐变蒙版。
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
    // 性能优化：running 行不再逐帧改 Brush 喂给 Text.style（那会对每个可见 running 行
    // 每帧重组 + 重新 measure 排版，是长轨迹展开掉帧的主因）。
    // 文字静态渲染，运行态靠调用方传入的 baseColor / 箭头区分即可。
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
}

/**
 * 思考行：运行时只露「最新三行」并随流式滚动刷新（高度锁死 3 行，始终停在文字末尾），
 * 点一下展开成全高滚动 / 结束后展开成 Markdown 全文；完全展开档自动打开。
 */
@Composable
internal fun DshThinkingRow(
    member: GroupMember.Thinking,
    light: Boolean,
    forceRunning: Boolean = false,
    autoOpen: Boolean = false,
) {
    var open by remember(member.item.key) { mutableStateOf(false) }
    val expanded = open || autoOpen
    val muted = if (light) Color(0xFF8C93A1) else Color(0xFF8E95A5)
    val shimmerHighlight = if (light) Color(0xFF1F2937) else Color(0xFFFFFFFF)
    val isRunning = member.item.streaming || forceRunning
    val previewScroll = rememberScrollState()
    // 长思考只把尾部送进布局：滚动窗口只需要最新内容，截断尾部之外的字符，
    // 可以把每帧的 Text 测量成本压到常数级，长轨迹展开不掉帧。
    val previewTail = remember(member.cleanText) {
        if (member.cleanText.length > 1200) member.cleanText.takeLast(1200) else member.cleanText
    }
    LaunchedEffect(previewTail.length, isRunning, expanded) {
        if (isRunning && previewTail.isNotEmpty()) {
            previewScroll.scrollTo(previewScroll.maxValue)
        }
    }
    val chevronRot by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(200),
        label = "thinkChevron",
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = member.cleanText.isNotBlank()) { open = !open }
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
            if (member.cleanText.isNotBlank()) {
                Spacer(Modifier.width(4.dp))
                Icon(
                    imageVector = Icons.Filled.KeyboardArrowDown,
                    contentDescription = if (expanded) "收起思考" else "展开思考",
                    tint = muted.copy(alpha = 0.8f),
                    modifier = Modifier
                        .size(15.dp)
                        .graphicsLayer { rotationZ = chevronRot },
                )
            }
        }
        // 正在思考：固定三行高的滚动窗口（展开后放开到 240dp），滚动条始终贴底 → 只看到最新三行
        AnimatedVisibility(
            visible = isRunning && member.cleanText.isNotBlank(),
            enter = expandVertically(tween(180)) + fadeIn(tween(150)),
            exit = shrinkVertically(tween(180)) + fadeOut(tween(120)),
        ) {
            val thinkSp = (DshTheme.terminalFontSizeSp - 1f).coerceIn(10f, 19f)
            val lineHeight = thinkSp * 1.5f
            val windowMax = if (expanded) 240.dp else (lineHeight * 3f).dp
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp)
                    .heightIn(max = windowMax)
                    .verticalScroll(previewScroll),
            ) {
                Text(
                    text = previewTail,
                    fontSize = thinkSp.sp,
                    lineHeight = lineHeight.sp,
                    color = muted,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        AnimatedVisibility(visible = !isRunning && expanded && member.cleanText.isNotBlank()) {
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
    autoExpand: Boolean = false,
) {
    val info = item.tool ?: return
    val cardKey = "${item.key}:$depth"
    // 完全展开档默认把每条工具详情铺开；用户单条点收后仍以手动状态为准
    val expanded = expandedTools[cardKey] ?: autoExpand
    val activity = DshChatModel.classifyActivity(info.name)
    val title = DshChatModel.toolDisplayTitle(info.name)

    // 标题副行的 detail 必须实时：流式 tool-call 的 arguments 每帧追加，副行文字要跟着更新。
    // liveToolDetail 内部已有 parseJsonObj LRU 缓存，成本低，不做外层 remember。
    val detail = DshChatModel.liveToolDetail(info.name, info.arguments)
    // 错误标识 / 匹配摘要用的卡片较重（会解析整段 output / 匹配数组），用逻辑内容做 key 缓存；
    // arguments.length 纳入 key —— 流式追加参数时重算，避免副行停在旧摘要。
    val cardKeySuffix = "${item.key}|${item.toolStatus}|${item.toolResult.length}|${info.arguments.length}"
    val terminalSub = remember(cardKeySuffix) { DshChatModel.terminalCard(item) }
    val webFetchSub = remember(cardKeySuffix) { DshChatModel.webFetchCard(item) }
    val searchSub = remember(cardKeySuffix) { DshChatModel.searchCard(item) }
    val readSub = remember(cardKeySuffix) { DshChatModel.readCard(item) }
    // 错误态只用轻量判定，避免为折叠行构造完整卡片（连带解析整段 arguments 与 output）。
    val isErrorState = DshChatModel.toolHasError(item)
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
        terminalSub != null && terminalSub.exitCode != null && terminalSub.exitCode != 0 -> "退出码 ${terminalSub.exitCode}"
        terminalSub != null && terminalSub.signal != null -> "信号 ${terminalSub.signal}"
        webFetchSub != null && webFetchSub.statusCode != null && webFetchSub.statusCode >= 400 -> "HTTP ${webFetchSub.statusCode}"
        else -> null
    }

    val summarySuffix: String? = when {
        searchSub != null && searchSub.isMatches -> {
            val shown = searchSub.files.sumOf { it.matches.size }
            "${shown}处匹配·${searchSub.files.size}文件"
        }
        searchSub != null -> "${searchSub.paths.size}个路径"
        readSub != null && readSub.totalLines > 0 -> "${readSub.lines.size}/${readSub.totalLines}行"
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
            // 正文卡片只在展开时解析；webFetch/search/terminal/read 复用副行已算好的结果，
            // 这里只多解析 webSearch 与 diffs。折叠态完全不进这个分支。
            val webSearch = remember(item) { DshChatModel.webSearchCard(item) }
            val diffs = remember(item) { DshChatModel.diffHunks(item) }
            Column(Modifier.padding(top = 6.dp, bottom = 2.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    webSearch != null -> WebSearchBody(webSearch, item.toolResult, light)
                    webFetchSub != null -> WebFetchBody(webFetchSub, item.toolResult, light)
                    searchSub != null -> SearchBody(searchSub, light)
                    terminalSub != null -> TerminalBody(terminalSub, light)
                    readSub != null -> ReadBody(readSub, light)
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
                            autoExpand = autoExpand,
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
