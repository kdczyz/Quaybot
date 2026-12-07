package com.dsh.remote.ui.screens.chat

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dsh.remote.gateway.DshCards

/**
 * 官方对话页交互卡片（一比一对接 DSH）：
 * - 提问卡 ask_user_question：单选/多选 + 自定义输入 + 提交
 * - 计划审查卡 plan-review：计划 markdown + 批准/拒绝
 * - 审批卡 approval：允许/拒绝（固定动作）
 * - 行动卡 actionCards：标题 + brief + 接受/忽略
 * 已结算的卡片渲染为只读回显。
 */
@Composable
fun DshCardView(
    card: DshCards.Card,
    onSubmit: (List<DshCards.AnswerItem>) -> Unit,
    onAct: (String) -> Unit,
    light: Boolean = true,
) {
    // 使用不可变 Set 作为 Map value，确保每次点击选项都会改变 SnapshotStateMap 引用并立即触发重组
    val selected = remember(card.callId) { mutableStateMapOf<String, Set<String>>() }
    val customText = remember(card.callId) { mutableStateMapOf<String, String>() }
    var submitting by remember(card.callId) { mutableStateOf(false) }
    // 防锁死兜底：若外层提交因网络异常回滚或超时，12 秒后自动解锁按钮允许重试
    androidx.compose.runtime.LaunchedEffect(submitting, card.callId) {
        if (submitting) {
            kotlinx.coroutines.delay(12_000L)
            submitting = false
        }
    }

    val accent = if (light) Color(0xFF0A7CFF) else Color(0xFF4C9AFF)
    val titleColor = if (light) Color(0xFF1F2937) else Color(0xFFECEEF4)
    val bodyColor = if (light) Color(0xFF4B5563) else Color(0xFFA0A6B6)
    val cardBg = if (light) Color(0xFFFFFFFF) else Color(0xFF1E2026)
    val optionBg = if (light) Color(0xFFF3F5F8) else Color(0xFF262932)
    val borderColor = if (light) Color(0xFFE2E5EE) else Color(0xFF303440)

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = cardBg,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Column(Modifier.padding(14.dp)) {
            // ---- 标题行 ----
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = when (card.kind) {
                        DshCards.Kind.PLAN_REVIEW -> Icons.Filled.CheckCircle
                        DshCards.Kind.APPROVAL -> Icons.AutoMirrored.Filled.HelpOutline
                        else -> Icons.AutoMirrored.Filled.HelpOutline
                    },
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = card.title.ifBlank { "需要你确认" },
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = titleColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (card.settled) {
                    Spacer(Modifier.width(8.dp))
                    Text("已处理", fontSize = 12.sp, color = bodyColor)
                }
            }

            // ---- 正文（计划 markdown / brief） ----
            if (card.body.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = card.body,
                    fontSize = 13.5.sp,
                    lineHeight = 21.sp,
                    color = bodyColor,
                )
            }

            // ---- 已结算：只读回显答案 ----
            if (card.settled) {
                if (card.answers.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    card.answers.forEach { (qid, ans) ->
                        Text(
                            text = "• $qid：$ans",
                            fontSize = 13.sp,
                            color = bodyColor,
                        )
                    }
                }
                return@Column
            }

            // ---- 待回答：逐题渲染 ----
            card.questions.forEach { q ->
                Spacer(Modifier.height(10.dp))
                if (q.header.isNotBlank() && q.header != q.question) {
                    Text(q.header, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = titleColor)
                    Spacer(Modifier.height(3.dp))
                }
                Text(q.question, fontSize = 14.sp, color = titleColor)
                if (q.detail.isNotBlank() && q.detail != card.body) {
                    Spacer(Modifier.height(4.dp))
                    Text(q.detail, fontSize = 12.5.sp, lineHeight = 19.sp, color = bodyColor)
                }

                if (q.options.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    val sel = selected[q.id].orEmpty()
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        q.options.forEach { opt ->
                            val checked = opt.label in sel
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (checked) accent.copy(alpha = 0.12f) else optionBg,
                                border = BorderStroke(1.dp, if (checked) accent else borderColor),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !submitting) {
                                        val cur = selected[q.id].orEmpty()
                                        selected[q.id] = if (q.multiSelect) {
                                            if (opt.label in cur) cur - opt.label else cur + opt.label
                                        } else {
                                            setOf(opt.label)
                                        }
                                    },
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                                ) {
                                    Icon(
                                        imageVector = if (checked) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                                        contentDescription = null,
                                        tint = if (checked) accent else bodyColor,
                                        modifier = Modifier.size(19.dp),
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            opt.label,
                                            fontSize = 14.sp,
                                            fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Normal,
                                            color = if (checked) accent else titleColor,
                                        )
                                        if (opt.description.isNotBlank()) {
                                            Text(opt.description, fontSize = 12.sp, lineHeight = 18.sp, color = bodyColor)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    // 多选/无选项时给自定义输入
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = customText[q.id] ?: "",
                        onValueChange = { customText[q.id] = it },
                        singleLine = true,
                        placeholder = { Text("其他（自定义回答）", fontSize = 13.sp, color = bodyColor) },
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.5.sp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    // 无固定选项（如计划审查的自由意见）
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = customText[q.id] ?: "",
                        onValueChange = { customText[q.id] = it },
                        placeholder = { Text("输入回答", fontSize = 13.sp, color = bodyColor) },
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.5.sp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                // 行动卡 / 审批卡：接受 + 忽略
                if (card.kind == DshCards.Kind.ACTION_CARD || card.kind == DshCards.Kind.APPROVAL) {
                    TextButton(onClick = { submitting = true; onAct("dismiss") }, enabled = !submitting) {
                        Text(if (submitting) "处理中…" else "忽略", fontSize = 14.sp, color = bodyColor)
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = { submitting = true; onAct("accept") },
                        enabled = !submitting,
                        colors = ButtonDefaults.buttonColors(containerColor = accent),
                        shape = RoundedCornerShape(9.dp),
                    ) { Text(if (submitting) "正在提交…" else "接受", fontSize = 14.sp) }
                } else {
                    // 提问卡 / 计划审查：提交回答
                    Button(
                        onClick = {
                            submitting = true
                            val items = card.questions.map { q ->
                                DshCards.AnswerItem(
                                    id = q.id,
                                    selected = (selected[q.id] ?: emptySet()).toList(),
                                    custom = customText[q.id]?.takeIf { it.isNotBlank() },
                                )
                            }
                            onSubmit(items)
                        },
                        enabled = !submitting,
                        colors = ButtonDefaults.buttonColors(containerColor = accent),
                        shape = RoundedCornerShape(9.dp),
                    ) {
                        Text(
                            if (submitting) "正在提交…"
                            else if (card.kind == DshCards.Kind.PLAN_REVIEW) "提交" else "发送回答",
                            fontSize = 14.sp,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 任务清单（DSH `todos` 投影）——官方对话页的计划进度块。
 * 三条状态：pending（○）/ in_progress（◐ 高亮）/ completed（✓ 删除线）。
 */
@Composable
fun DshTodoList(
    todos: List<DshCards.Todo>,
    light: Boolean = true,
    modifier: Modifier = Modifier,
) {
    if (todos.isEmpty()) return
    val done = todos.count { it.completed }
    val titleColor = if (light) Color(0xFF1F2937) else Color(0xFFE8E8F0)
    val bodyColor = if (light) Color(0xFF6B7280) else Color(0xFF9BA0AF)
    val accent = if (light) Color(0xFF4F46E5) else Color(0xFF8B93FF)
    val cardBg = if (light) Color(0xFFF8F9FC) else Color(0xFF1E1F27)
    val borderColor = if (light) Color(0xFFE2E5EE) else Color(0xFF2E303A)

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = cardBg,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(
                "任务清单 · $done/${todos.size}",
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = bodyColor,
            )
            Spacer(Modifier.height(6.dp))
            todos.forEach { t ->
                Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(vertical = 2.dp)) {
                    Text(
                        text = when {
                            t.completed -> "✓"
                            t.inProgress -> "◐"
                            else -> "○"
                        },
                        fontSize = 12.sp,
                        color = if (t.completed) bodyColor else if (t.inProgress) accent else bodyColor,
                        modifier = Modifier.width(16.dp),
                    )
                    Text(
                        text = t.content,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        color = if (t.completed) bodyColor else titleColor,
                    )
                }
            }
        }
    }
}

/**
 * 工具越权执行审批卡（来自 DSH `$events` `approval/request` waterfall）。
 */
@Composable
fun DshApprovalCard(
    approval: com.dsh.remote.gateway.LiveSession.PendingApproval,
    onRespond: (Boolean) -> Unit,
    light: Boolean = true,
) {
    var submitting by remember(approval.eventId) { mutableStateOf(false) }
    val accent = if (light) Color(0xFF0A7CFF) else Color(0xFF8B93FF)
    val warnColor = if (light) Color(0xFFD97706) else Color(0xFFFBBF24)
    val titleColor = if (light) Color(0xFF1F2937) else Color(0xFFE8E8F0)
    val bodyColor = if (light) Color(0xFF4B5563) else Color(0xFFB9BCC8)
    val cardBg = if (light) Color(0xFFFFFFFF) else Color(0xFF1E1F27)
    val borderColor = if (light) Color(0xFFE2E5EE) else Color(0xFF2E303A)

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = cardBg,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Filled.HelpOutline, contentDescription = null, tint = warnColor, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    "等待审批 · ${approval.toolName}",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = titleColor,
                )
            }
            if (approval.reason.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(approval.reason, fontSize = 13.5.sp, lineHeight = 20.sp, color = bodyColor)
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                TextButton(
                    onClick = { submitting = true; onRespond(false) },
                    enabled = !submitting,
                ) {
                    Text("拒绝", fontSize = 14.sp, color = bodyColor)
                }
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = { submitting = true; onRespond(true) },
                    enabled = !submitting,
                    colors = ButtonDefaults.buttonColors(containerColor = accent),
                    shape = RoundedCornerShape(9.dp),
                ) {
                    Text("允许一次", fontSize = 14.sp)
                }
            }
        }
    }
}
