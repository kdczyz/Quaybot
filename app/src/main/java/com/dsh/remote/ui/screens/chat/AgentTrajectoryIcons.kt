package com.dsh.remote.ui.screens.chat

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal val TraceRunningBlue = Color(0xFF3B82F6)
internal val TraceSuccessGreen = Color(0xFF10B981)
internal val TraceErrorRed = Color(0xFFEF4444)

/** 统一按「蓝（运行态）/ 绿（完成态）/ 红（报错）」输出轨迹节点与状态主色。 */
internal fun traceStateColor(
    isError: Boolean,
    isRunning: Boolean,
): Color = when {
    isError -> TraceErrorRed
    isRunning -> TraceRunningBlue
    else -> TraceSuccessGreen
}

/**
 * Agent 执行与回复轨迹 SVG 图标系统（参考 agent_svg.html：统一 24×24 视口、1.8px 圆角端点描边、Linear & Cursor 轨迹美学）。
 *
 * 所有路径均来自 24×24 SVG 矢量标准并按语义配色，统一供主聊天过程组与右侧轨迹时间线使用。
 */
internal enum class AgentTraceGlyph(
    val id: String,
    val zhLabel: String,
    val roleTag: String,
    val color: Color,
    val strokePaths: List<String>,
    val fillPaths: List<String> = emptyList(),
) {
    /** 思考推理（Chain-of-Thought 双脑神经轮廓，来自 agent_svg.html） */
    THINKING_REASONING(
        id = "thinking-reasoning",
        zhLabel = "思考推理",
        roleTag = "REASONING",
        color = Color(0xFFA855F7),
        strokePaths = listOf(
            "M9.5 2A2.5 2.5 0 0 1 12 4.5v15a2.5 2.5 0 0 1-4.96.44 2.5 2.5 0 0 1-2.96-3.08 3 3 0 0 1-.34-5.58 2.5 2.5 0 0 1 1.32-4.24 2.5 2.5 0 0 1 4.44-2.54Z",
            "M14.5 2A2.5 2.5 0 0 0 12 4.5v15a2.5 2.5 0 0 0 4.96.44 2.5 2.5 0 0 0 2.96-3.08 3 3 0 0 0 .34-5.58 2.5 2.5 0 0 0-1.32-4.24 2.5 2.5 0 0 0-4.44-2.54Z",
        ),
    ),

    /** 工具调用（Function Calling / MCP 扳手，来自 agent_svg.html） */
    TOOL_CALLING(
        id = "tool-calling",
        zhLabel = "工具调用",
        roleTag = "FUNCTION / MCP",
        color = Color(0xFF3B82F6),
        strokePaths = listOf(
            "M14.7 6.3a1 1 0 0 0 0 1.4l1.6 1.6a1 1 0 0 0 1.4 0l3.77-3.77a6 6 0 0 1-7.94 7.94l-6.91 6.91a2.12 2.12 0 0 1-3-3l6.91-6.91a6 6 0 0 1 7.94-7.94l-3.76 3.76z",
        ),
    ),

    /** 执行指令（终端容器 >_，来自 agent_svg.html） */
    COMMAND_EXECUTION(
        id = "command-execution",
        zhLabel = "执行指令",
        roleTag = "SHELL / SANDBOX",
        color = Color(0xFF10B981),
        strokePaths = listOf(
            "M6 4 H18 A3 3 0 0 1 21 7 V17 A3 3 0 0 1 18 20 H6 A3 3 0 0 1 3 17 V7 A3 3 0 0 1 6 4 Z",
            "M7 9 L10 12 L7 15",
            "M12 15 H17",
        ),
    ),

    /** 搜索检索（放大镜 + 星芒，来自 agent_svg.html） */
    SEARCH_RETRIEVAL(
        id = "search-retrieval",
        zhLabel = "搜索检索",
        roleTag = "RAG / WEB",
        color = Color(0xFF06B6D4),
        strokePaths = listOf(
            "M18 11 A7 7 0 1 1 4 11 A7 7 0 1 1 18 11",
            "M20 20 L16.2 16.2",
            "M11 8l.65 1.75L13.4 10.4l-1.75.65L11 12.8l-.65-1.75-1.75-.65 1.75-.65L11 8z",
        ),
    ),

    /** 上下文注入（Memory 分层注入，来自 agent_svg.html） */
    CONTEXT_INJECTION(
        id = "context-injection",
        zhLabel = "上下文注入",
        roleTag = "MEMORY / PROMPT",
        color = Color(0xFF6366F1),
        strokePaths = listOf(
            "M12 2.5 V11",
            "M9 8 L12 11 L15 8",
            "M4 13.5 L12 17.3 L20 13.5",
            "M4 17.5 L12 21.3 L20 17.5",
        ),
    ),

    /** 报错异常（告警三角，来自 agent_svg.html） */
    ERROR_EXCEPTION(
        id = "error-exception",
        zhLabel = "报错异常",
        roleTag = "EXCEPTION / RETRY",
        color = Color(0xFFF43F5E),
        strokePaths = listOf(
            "M10.29 3.86 1.82 18a2 2 0 0 0 1.71 3h16.94a2 2 0 0 0 1.71-3L13.71 3.86a2 2 0 0 0-3.42 0z",
            "M12 9 V13",
        ),
        fillPaths = listOf(
            "M12.9 17 A0.9 0.9 0 1 1 11.1 17 A0.9 0.9 0 1 1 12.9 17",
        ),
    ),

    /** 人工审批（Guardrail 护栏盾牌，来自 agent_svg.html） */
    HUMAN_APPROVAL(
        id = "human-approval",
        zhLabel = "人工审批",
        roleTag = "HUMAN-IN-LOOP",
        color = Color(0xFFF59E0B),
        strokePaths = listOf(
            "M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z",
            "M9 12 L11 14 L15 10",
        ),
    ),

    /** 最终回复（对话气泡完成闭环，来自 agent_svg.html） */
    FINAL_RESPONSE(
        id = "final-response",
        zhLabel = "最终回复",
        roleTag = "COMPLETED",
        color = Color(0xFF14B8A6),
        strokePaths = listOf(
            "M21 11.5a8.38 8.38 0 0 1-.9 3.8 8.5 8.5 0 0 1-7.6 4.7 8.38 8.38 0 0 1-3.8-.9L3 21l1.9-5.7a8.38 8.38 0 0 1-.9-3.8 8.5 8.5 0 0 1 4.7-7.6 8.38 8.38 0 0 1 3.8-.9h.5a8.48 8.48 0 0 1 8 8v.5z",
            "M9 12 L11 14 L15 10",
        ),
    ),

    // ---- 同套 24×24 · 1.8px 矢量扩展（适配细分工具/用户/重连/压缩状态） ----

    /** 用户输入节点 */
    USER_PROMPT(
        id = "user-prompt",
        zhLabel = "用户输入",
        roleTag = "USER",
        color = Color(0xFF10B981),
        strokePaths = listOf(
            "M16 7 A4 4 0 1 1 8 7 A4 4 0 1 1 16 7",
            "M5 20 A7 5.5 0 0 1 19 20",
        ),
    ),

    /** 代码沙盒 run_code / PTC 执行 */
    CODE_EXECUTION(
        id = "code-execution",
        zhLabel = "代码执行",
        roleTag = "PTC / CODE",
        color = Color(0xFF3B82F6),
        strokePaths = listOf(
            "M8 7 L3 12 L8 17",
            "M16 7 L21 12 L16 17",
            "M14 5 L10 19",
        ),
    ),

    /** 文件编辑 / 写入（edit / write） */
    FILE_EDIT(
        id = "file-edit",
        zhLabel = "修改文件",
        roleTag = "EDIT / WRITE",
        color = Color(0xFFF59E0B),
        strokePaths = listOf(
            "M12 20 H21",
            "M16.5 3.5a2.12 2.12 0 0 1 3 3L7 19l-4 1 1-4Z",
        ),
    ),

    /** 文件读取（read / read_image） */
    FILE_READ(
        id = "file-read",
        zhLabel = "读取文件",
        roleTag = "READ",
        color = Color(0xFF6366F1),
        strokePaths = listOf(
            "M14 2 H6 A2 2 0 0 0 4 4 V20 A2 2 0 0 0 6 22 H18 A2 2 0 0 0 20 20 V8 Z",
            "M14 2 V8 H20",
            "M8 13 H16",
            "M8 17 H13",
        ),
    ),

    /** 联网浏览（web_search / web_fetch） */
    WEB_BROWSE(
        id = "web-browse",
        zhLabel = "联网访问",
        roleTag = "WEB",
        color = Color(0xFF06B6D4),
        strokePaths = listOf(
            "M21 12 A9 9 0 1 1 3 12 A9 9 0 1 1 21 12",
            "M3 12 H21",
            "M12 3 C14.8 6 14.8 18 12 21 C9.2 18 9.2 6 12 3 Z",
        ),
    ),

    /** 子代理委派 / PTC 嵌套子调用 */
    SUBAGENT_DELEGATION(
        id = "subagent-delegation",
        zhLabel = "子代理调用",
        roleTag = "SUBAGENT",
        color = Color(0xFFA855F7),
        strokePaths = listOf(
            "M12 7 V11",
            "M6 15 V12.5 A1.5 1.5 0 0 1 7.5 11 H16.5 A1.5 1.5 0 0 1 18 12.5 V15",
            "M14.5 4.5 A2.5 2.5 0 1 1 9.5 4.5 A2.5 2.5 0 1 1 14.5 4.5",
            "M8.5 17.5 A2.5 2.5 0 1 1 3.5 17.5 A2.5 2.5 0 1 1 8.5 17.5",
            "M20.5 17.5 A2.5 2.5 0 1 1 15.5 17.5 A2.5 2.5 0 1 1 20.5 17.5",
        ),
    ),

    /** 上下文压缩（Compaction） */
    CONTEXT_COMPACT(
        id = "context-compact",
        zhLabel = "上下文压缩",
        roleTag = "COMPACT",
        color = Color(0xFF06B6D4),
        strokePaths = listOf(
            "M4 12 H20",
            "M12 3 V9",
            "M9 6 L12 9 L15 6",
            "M12 21 V15",
            "M9 18 L12 15 L15 18",
        ),
    ),

    /** 自愈重试循环 */
    RETRY_LOOP(
        id = "retry-loop",
        zhLabel = "自愈重试",
        roleTag = "RETRY",
        color = Color(0xFFF59E0B),
        strokePaths = listOf(
            "M21 12 A9 9 0 1 1 18.36 5.64",
            "M21 3 V8 H16",
        ),
    ),
    ;

    val imageVector: ImageVector by lazy(LazyThreadSafetyMode.PUBLICATION) {
        buildSvgVector(id, strokePaths, fillPaths)
    }
}

private fun buildSvgVector(
    name: String,
    strokePaths: List<String>,
    fillPaths: List<String>,
    strokeWidth: Float = 1.8f,
): ImageVector {
    val builder = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    )
    for (d in strokePaths) {
        builder.addPath(
            pathData = PathParser().parsePathString(d).toNodes(),
            stroke = SolidColor(Color.White),
            strokeLineWidth = strokeWidth,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
    }
    for (d in fillPaths) {
        builder.addPath(
            pathData = PathParser().parsePathString(d).toNodes(),
            fill = SolidColor(Color.White),
        )
    }
    return builder.build()
}

/** 将主对话区 [DshChatModel.ActivityKind] 映射至对应 24×24 SVG 轨迹图标。 */
internal fun glyphForActivity(
    kind: DshChatModel.ActivityKind,
    isError: Boolean = false,
): AgentTraceGlyph {
    if (isError) return AgentTraceGlyph.ERROR_EXCEPTION
    return when (kind) {
        DshChatModel.ActivityKind.THINKING -> AgentTraceGlyph.THINKING_REASONING
        DshChatModel.ActivityKind.COMMANDS -> AgentTraceGlyph.COMMAND_EXECUTION
        DshChatModel.ActivityKind.CODE -> AgentTraceGlyph.CODE_EXECUTION
        DshChatModel.ActivityKind.SEARCH -> AgentTraceGlyph.SEARCH_RETRIEVAL
        DshChatModel.ActivityKind.WEB_SEARCH, DshChatModel.ActivityKind.WEB_FETCH -> AgentTraceGlyph.WEB_BROWSE
        DshChatModel.ActivityKind.EDIT, DshChatModel.ActivityKind.WRITE -> AgentTraceGlyph.FILE_EDIT
        DshChatModel.ActivityKind.READ, DshChatModel.ActivityKind.READ_IMAGE -> AgentTraceGlyph.FILE_READ
        DshChatModel.ActivityKind.SUBAGENTS -> AgentTraceGlyph.SUBAGENT_DELEGATION
        DshChatModel.ActivityKind.QUESTIONS, DshChatModel.ActivityKind.PLAN -> AgentTraceGlyph.HUMAN_APPROVAL
        DshChatModel.ActivityKind.CONTEXT -> AgentTraceGlyph.CONTEXT_INJECTION
        DshChatModel.ActivityKind.TOOLS -> AgentTraceGlyph.TOOL_CALLING
    }
}

/** 将右侧轨迹账本节点 [TrajectoryModel.Record] 智能映射至对应语义 SVG 图标。 */
internal fun glyphForTrajectoryRecord(record: TrajectoryModel.Record): AgentTraceGlyph {
    if (record.isError) return AgentTraceGlyph.ERROR_EXCEPTION
    return when (record.kind) {
        TrajectoryModel.RecordKind.USER -> AgentTraceGlyph.USER_PROMPT
        TrajectoryModel.RecordKind.CONTEXT, TrajectoryModel.RecordKind.SYSTEM -> AgentTraceGlyph.CONTEXT_INJECTION
        TrajectoryModel.RecordKind.COMPACTED -> AgentTraceGlyph.CONTEXT_COMPACT
        TrajectoryModel.RecordKind.MODEL -> {
            // 纯输出结束步使用「最终回复」，思考/工具调度步使用「思考推理」
            val looksLikeFinal = record.outputDetail.isNotBlank() &&
                !record.summary.startsWith("发起工具调用")
            if (looksLikeFinal) AgentTraceGlyph.FINAL_RESPONSE else AgentTraceGlyph.THINKING_REASONING
        }
        TrajectoryModel.RecordKind.SUBTOOL -> {
            val activity = DshChatModel.classifyActivity(record.toolName)
            if (activity == DshChatModel.ActivityKind.TOOLS) AgentTraceGlyph.SUBAGENT_DELEGATION
            else glyphForActivity(activity)
        }
        TrajectoryModel.RecordKind.TOOL -> {
            glyphForActivity(DshChatModel.classifyActivity(record.toolName))
        }
    }
}

/** 渲染纯 24×24 SVG 矢量图标，支持自动继承调色板。 */
@Composable
internal fun AgentSvgIcon(
    glyph: AgentTraceGlyph,
    modifier: Modifier = Modifier.size(16.dp),
    tint: Color = glyph.color,
) {
    Icon(
        imageVector = glyph.imageVector,
        contentDescription = glyph.zhLabel,
        tint = tint,
        modifier = modifier,
    )
}

/**
 * Tinted Badge / Outline 容器风格 SVG 轨迹节点（参考 agent_svg.html 轨迹时间线节点风格）。
 * - [tintedBadge] = true：半透明语义着色圆角徽章 + 1dp 语义描边（默认轨迹样式）
 * - [activePulse] = true：运行中节点启用柔和呼吸缩放，直观体现实时执行态
 */
@Composable
internal fun AgentSvgBadge(
    glyph: AgentTraceGlyph,
    modifier: Modifier = Modifier,
    boxSize: Dp = 28.dp,
    iconSize: Dp = 15.dp,
    cornerRadius: Dp = 9.dp,
    tintedBadge: Boolean = true,
    overrideColor: Color? = null,
    activePulse: Boolean = false,
) {
    val accent = overrideColor ?: glyph.color
    val pulseScaleState = if (activePulse) {
        val transition = rememberInfiniteTransition(label = "agentSvgPulse")
        transition.animateFloat(
            initialValue = 1f,
            targetValue = 1.12f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 850, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "pulseScale",
        )
    } else null

    val bg = if (tintedBadge) accent.copy(alpha = 0.14f) else SurfaceWhite
    val border = if (tintedBadge) accent.copy(alpha = 0.30f) else BorderLight
    val shape = RoundedCornerShape(cornerRadius)

    val iconModifier = if (pulseScaleState != null) {
        Modifier
            .size(iconSize)
            .graphicsLayer {
                val s = pulseScaleState.value
                scaleX = s
                scaleY = s
            }
    } else {
        Modifier.size(iconSize)
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(boxSize)
            .clip(shape)
            .background(bg)
            .border(1.dp, border, shape),
    ) {
        AgentSvgIcon(
            glyph = glyph,
            tint = accent,
            modifier = iconModifier,
        )
    }
}
