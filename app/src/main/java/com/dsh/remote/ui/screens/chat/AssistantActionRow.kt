package com.dsh.remote.ui.screens.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DataObject
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dsh.remote.gateway.VaultClient
import com.dsh.remote.ui.md.InjectedContext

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
 * 每条助手回复底部的一排操作按钮（对齐官方客户端会话卡片底部动作栏）：
 * 复制 / 新建分支会话 / 本轮 token 消耗。三个按钮都接实体功能。
 *
 * - 复制：把与回答正文一致的纯文本写入系统剪贴板；
 * - 分支：回调 [onForkSession] 由上层从当前会话创建分支会话；
 * - token：点击展开明细浮层，本轮优先、无逐轮数据时回退会话累计并明确标注。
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
    val iconTint = if (light) TextGray.copy(alpha = 0.9f) else TextGray.copy(alpha = 0.85f)

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Start,
            modifier = Modifier.fillMaxWidth(),
        ) {
            // 复制
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = Color.Transparent,
                modifier = Modifier
                    .size(20.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .clickable {
                        val plain = InjectedContext.strip(VaultClient.stripMarkers(text))
                        clipboard.setText(AnnotatedString(plain))
                        onNotice("已复制回答")
                    },
            ) {
                Icon(
                    Icons.Filled.ContentCopy,
                    contentDescription = "复制回答",
                    tint = iconTint,
                    modifier = Modifier.size(10.dp),
                )
            }

            Spacer(Modifier.width(7.dp))

            // 新建分支会话
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = Color.Transparent,
                modifier = Modifier
                    .size(20.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClick = onForkSession),
            ) {
                Icon(
                    Icons.Filled.AccountTree,
                    contentDescription = "新建分支会话",
                    tint = iconTint,
                    modifier = Modifier.size(11.dp),
                )
            }

            Spacer(Modifier.width(7.dp))

            // 本轮 token 消耗：chip 显示简洁数字，点击展开明细
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = if (showUsage) LinkBlue.copy(alpha = 0.14f) else ChipBg.copy(alpha = 0.55f),
                border = BorderStroke(
                    1.dp,
                    if (showUsage) LinkBlue.copy(alpha = 0.5f) else BorderLight.copy(alpha = 0.7f),
                ),
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .clickable { showUsage = !showUsage },
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                ) {
                    Icon(
                        Icons.Filled.DataObject,
                        contentDescription = "本轮 token 消耗",
                        tint = if (showUsage) LinkBlue else iconTint,
                        modifier = Modifier.size(9.dp),
                    )
                    Spacer(Modifier.width(3.dp))
                    Text(
                        usage.badgeText,
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (showUsage) LinkBlue else iconTint,
                    )
                }
            }
        }

        AnimatedVisibility(visible = showUsage) {
            UsageDetailCard(usage = usage, light = light)
        }
    }
}

@Composable
private fun UsageDetailCard(usage: AssistantTurnUsage, light: Boolean) {
    val title = if (light) Color(0xFF0F172A) else Color(0xFFF5FAFF)
    val muted = if (light) TextGray else TextGray.copy(alpha = 0.85f)
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (light) Color.White.copy(alpha = 0.9f) else Color(0xFF1B1E27),
        border = BorderStroke(1.dp, BorderLight.copy(alpha = 0.6f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp),
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
            Text(
                if (usage.hasTurnData) "本轮消耗" else "本轮明细不可用 · 会话累计",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = title,
            )
            Spacer(Modifier.height(6.dp))
            if (usage.hasTurnData) {
                UsageLine("输入", usage.inputTokens, muted)
                UsageLine("输出", usage.outputTokens, muted)
                if (usage.cacheReadTokens > 0) UsageLine("缓存读取", usage.cacheReadTokens, muted)
                if (usage.thinkTokens > 0) UsageLine("思考", usage.thinkTokens, muted)
                Spacer(Modifier.height(3.dp))
                UsageLine("合计", usage.turnTokens, title, bold = true)
            } else {
                UsageLine("累计 token", usage.sessionTokens, title, bold = true)
                Text(
                    "当前网关未提供逐轮 token，显示整个会话累计值。",
                    fontSize = 10.5.sp,
                    color = muted,
                    modifier = Modifier.padding(top = 3.dp),
                )
            }
        }
    }
}

@Composable
private fun UsageLine(label: String, value: Long, color: androidx.compose.ui.graphics.Color, bold: Boolean = false) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 1.dp),
    ) {
        Text(label, fontSize = 11.5.sp, color = color, modifier = Modifier.weight(1f))
        Text(
            "${formatActionTokens(value)} tok",
            fontSize = 11.5.sp,
            color = color,
            fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}
