package com.dsh.remote.ui.screens.chat

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dsh.remote.R
import com.dsh.remote.gateway.VaultClient
import com.dsh.remote.ui.md.InjectedContext
import kotlinx.coroutines.delay

/**
 * 单轮回复的 token 口径。
 * - [hasTurnData]=true 时 [turnTokens] 是本轮真实消耗，展示输入/输出/思考细分；
 * - 没有逐轮数据时 [turnTokens]=0，浮层明确标注「会话累计」并展示 [sessionTokens]。
 */
internal data class AssistantTurnUsage(
    val inputTokens: Long = 0,
    val outputTokens: Long = 0,
    val thinkTokens: Long = 0,
    val cacheReadTokens: Long = 0,
    val turnTokens: Long = 0,
    val sessionTokens: Long = 0,
) {
    val hasTurnData: Boolean get() = turnTokens > 0

    /** 按钮上显示的简洁数字：本轮优先，否则会话累计。 */
    val badgeText: String
        get() = formatActionTokens(if (hasTurnData) turnTokens else sessionTokens)
}

/** 与右侧栏 token 展示一致的紧凑格式（1234 -> 1.2K）。 */
internal fun formatActionTokens(n: Long): String = when {
    n >= 1_000_000 -> {
        val v = n / 1_000_000.0
        if (v == v.toLong().toDouble()) "${v.toLong()}M" else "%.1fM".format(v)
    }
    n >= 1_000 -> {
        val v = n / 1_000.0
        if (v == v.toLong().toDouble()) "${v.toLong()}K" else "%.1fK".format(v)
    }
    else -> n.toString()
}

/**
 * 每条最终回复底部的一排操作按钮（SVG 统一风格轻胶囊工具条）：
 * 左侧「复制 / 分支会话」操作胶囊 + 右侧「Token 用量」可展开胶囊。
 *
 * - 复制：把与回答正文一致的纯文本写入系统剪贴板，并即时切换为绿色「已复制」状态反馈；
 * - 分支：回调 [onForkSession] 由上层从当前会话创建分支会话；
 * - token：点击平滑展开明细卡片，本轮优先、无逐轮数据时回退会话累计并明确标注。
 */
@Composable
internal fun AssistantActionRow(
    text: String,
    usage: AssistantTurnUsage,
    light: Boolean,
    onForkSession: () -> Unit,
    onNotice: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val clipboard = LocalClipboardManager.current
    var showUsage by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1800)
            copied = false
        }
    }

    val pillBg = if (light) SurfaceWhite else Color(0xFF1F232C)
    val pillBorder = if (light) BorderLight.copy(alpha = 0.85f) else BorderLight.copy(alpha = 0.72f)
    val fgMuted = if (light) Color(0xFF4B5563) else TextGray.copy(alpha = 0.92f)
    val copiedGreen = Color(0xFF10B981)

    val copyBg by animateColorAsState(
        targetValue = if (copied) copiedGreen.copy(alpha = 0.12f) else pillBg,
        animationSpec = tween(180),
        label = "copyPillBg",
    )
    val copyBorder by animateColorAsState(
        targetValue = if (copied) copiedGreen.copy(alpha = 0.42f) else pillBorder,
        animationSpec = tween(180),
        label = "copyPillBorder",
    )
    val copyTint by animateColorAsState(
        targetValue = if (copied) copiedGreen else fgMuted,
        animationSpec = tween(180),
        label = "copyPillTint",
    )

    val usageBg by animateColorAsState(
        targetValue = if (showUsage) LinkBlue.copy(alpha = if (light) 0.10f else 0.16f) else pillBg,
        animationSpec = tween(180),
        label = "usagePillBg",
    )
    val usageBorder by animateColorAsState(
        targetValue = if (showUsage) LinkBlue.copy(alpha = 0.45f) else pillBorder,
        animationSpec = tween(180),
        label = "usagePillBorder",
    )
    val usageTint by animateColorAsState(
        targetValue = if (showUsage) LinkBlue else fgMuted,
        animationSpec = tween(180),
        label = "usagePillTint",
    )
    val chevronRot by animateFloatAsState(
        targetValue = if (showUsage) 180f else 0f,
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "usageChevronRot",
    )

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            // 1. 复制回答
            ActionPillButton(
                iconRes = if (copied) R.drawable.ic_sb_check else R.drawable.ic_sb_copy,
                label = if (copied) "已复制" else "复制",
                contentDescription = "复制回答",
                background = copyBg,
                borderColor = copyBorder,
                contentColor = copyTint,
                elevationLight = light && !copied,
                onClick = {
                    val plain = InjectedContext.strip(VaultClient.stripMarkers(text))
                    clipboard.setText(AnnotatedString(plain))
                    copied = true
                    onNotice("已复制回答")
                },
            )

            Spacer(Modifier.width(7.dp))

            // 2. 新建分支会话
            ActionPillButton(
                iconRes = R.drawable.ic_sb_fork,
                label = "分支",
                contentDescription = "新建分支会话",
                background = pillBg,
                borderColor = pillBorder,
                contentColor = fgMuted,
                elevationLight = light,
                onClick = onForkSession,
            )

            Spacer(Modifier.weight(1f))

            // 3. 本轮 / 累计 Token 用量胶囊（右对齐，点击展开明细卡片）
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = usageBg,
                border = BorderStroke(if (showUsage) 1.dp else 0.75.dp, usageBorder),
                shadowElevation = if (light && !showUsage) 0.5.dp else 0.dp,
                modifier = Modifier
                    .height(30.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .clickable { showUsage = !showUsage },
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(start = 9.dp, end = 8.dp),
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_action_tokens),
                        contentDescription = "本轮 token 消耗",
                        tint = usageTint,
                        modifier = Modifier.size(13.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = usage.badgeText,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace,
                        color = usageTint,
                    )
                    Spacer(Modifier.width(3.dp))
                    Icon(
                        painter = painterResource(id = R.drawable.ic_sb_chevron_down),
                        contentDescription = null,
                        tint = usageTint.copy(alpha = 0.8f),
                        modifier = Modifier
                            .size(11.dp)
                            .graphicsLayer { rotationZ = chevronRot },
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = showUsage,
            enter = expandVertically(
                animationSpec = tween(220, easing = FastOutSlowInEasing),
                expandFrom = Alignment.Top,
            ) + fadeIn(tween(180)),
            exit = shrinkVertically(
                animationSpec = tween(180, easing = FastOutSlowInEasing),
                shrinkTowards = Alignment.Top,
            ) + fadeOut(tween(140)),
        ) {
            UsageDetailCard(usage = usage, light = light)
        }
    }
}

@Composable
private fun ActionPillButton(
    @DrawableRes iconRes: Int,
    label: String,
    contentDescription: String,
    background: Color,
    borderColor: Color,
    contentColor: Color,
    elevationLight: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = background,
        border = BorderStroke(0.75.dp, borderColor),
        shadowElevation = if (elevationLight) 0.5.dp else 0.dp,
        modifier = Modifier
            .height(30.dp)
            .clip(RoundedCornerShape(999.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 10.dp),
        ) {
            Icon(
                painter = painterResource(id = iconRes),
                contentDescription = contentDescription,
                tint = contentColor,
                modifier = Modifier.size(13.dp),
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = label,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                color = contentColor,
            )
        }
    }
}

@Composable
private fun UsageDetailCard(usage: AssistantTurnUsage, light: Boolean) {
    val title = if (light) Color(0xFF0F172A) else Color(0xFFF5FAFF)
    val muted = if (light) TextGray else TextGray.copy(alpha = 0.85f)
    val cardBg = if (light) SurfaceWhite else Color(0xFF1B1E27)
    val chipBg = if (light) ChipBg else Color(0xFF252934)
    val totalVal = if (usage.hasTurnData) usage.turnTokens else usage.sessionTokens

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = cardBg,
        border = BorderStroke(0.85.dp, BorderLight.copy(alpha = 0.78f)),
        shadowElevation = if (light) 1.dp else 0.dp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
    ) {
        Column(modifier = Modifier.padding(horizontal = 13.dp, vertical = 11.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(22.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(LinkBlue.copy(alpha = 0.12f)),
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_action_tokens),
                        contentDescription = null,
                        tint = LinkBlue,
                        modifier = Modifier.size(12.dp),
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (usage.hasTurnData) "本轮 Token 用量" else "会话累计 Token",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = title,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(LinkBlue.copy(alpha = 0.11f))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = "${formatActionTokens(totalVal)} tok",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace,
                        color = LinkBlue,
                    )
                }
            }

            Spacer(Modifier.height(9.dp))
            HorizontalDivider(thickness = 0.5.dp, color = BorderLight.copy(alpha = 0.65f))
            Spacer(Modifier.height(8.dp))

            if (usage.hasTurnData) {
                val metrics = buildList {
                    add(Triple("输入", usage.inputTokens, Color(0xFF3B82F6)))
                    add(Triple("输出", usage.outputTokens, Color(0xFF10B981)))
                    if (usage.cacheReadTokens > 0) add(Triple("缓存读取", usage.cacheReadTokens, Color(0xFF8B5CF6)))
                    if (usage.thinkTokens > 0) add(Triple("思考", usage.thinkTokens, Color(0xFFF59E0B)))
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    metrics.chunked(2).forEach { pair ->
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            pair.forEach { (label, value, dotColor) ->
                                UsageMetricCell(
                                    label = label,
                                    value = value,
                                    dotColor = dotColor,
                                    bg = chipBg,
                                    titleColor = title,
                                    mutedColor = muted,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (pair.size == 1) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(chipBg)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(LinkBlue),
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = "当前网关未提供逐轮细分，已显示整个会话累计用量",
                        fontSize = 11.sp,
                        color = muted,
                    )
                }
            }
        }
    }
}

@Composable
private fun UsageMetricCell(
    label: String,
    value: Long,
    dotColor: Color,
    bg: Color,
    titleColor: Color,
    mutedColor: Color,
    modifier: Modifier = Modifier,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .padding(horizontal = 9.dp, vertical = 7.dp),
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(dotColor),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            fontSize = 11.sp,
            color = mutedColor,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = formatActionTokens(value),
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace,
            color = titleColor,
        )
    }
}
