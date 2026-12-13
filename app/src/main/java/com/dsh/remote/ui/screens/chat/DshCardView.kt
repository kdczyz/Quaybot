package com.dsh.remote.ui.screens.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.VerifiedUser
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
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
    var done by remember(card.callId) { mutableStateOf<Pair<String, Boolean>?>(null) }
    // 防锁死兜底：若外层提交因网络异常回滚或超时，12 秒后自动解锁按钮允许重试
    androidx.compose.runtime.LaunchedEffect(submitting, card.callId) {
        if (submitting) {
            kotlinx.coroutines.delay(12_000L)
            submitting = false
        }
    }

    // 新卡片样式：中性黑白灰 + 14dp 圆角 + 灰底内容块 + 黑主按钮/描边次按钮/文字按钮。
    val cardBg = if (light) Color(0xFFFFFFFF) else Color(0xFF1B1B1E)
    val borderCol = if (light) Color(0xFFE2E2E6) else Color(0xFF2E2E33)
    val textCol = if (light) Color(0xFF17171A) else Color(0xFFF5F5F7)
    val secondaryCol = if (light) Color(0xFF8B8B91) else Color(0xFF98989F)
    val boardCol = if (light) Color(0xFFF2F2F4) else Color(0xFF29292E)
    val outlineCol = if (light) Color(0xFFD8D8DE) else Color(0xFF3A3A40)
    val primaryBg = if (light) Color(0xFF17171A) else Color(0xFFF5F5F7)
    val primaryText = if (light) Color(0xFFFFFFFF) else Color(0xFF17171A)
    val successCol = if (light) Color(0xFF1A7F4B) else Color(0xFF4CC38A)
    val dangerCol = if (light) Color(0xFFB3261E) else Color(0xFFFF8A80)

    val isApproval = card.kind == DshCards.Kind.APPROVAL || card.kind == DshCards.Kind.ACTION_CARD
    val iconVector = when {
        card.kind == DshCards.Kind.APPROVAL || card.kind == DshCards.Kind.ACTION_CARD -> Icons.Filled.VerifiedUser
        else -> Icons.Filled.Forum
    }
    val hintText = when (card.kind) {
        DshCards.Kind.APPROVAL, DshCards.Kind.ACTION_CARD -> "Agent 想执行命令"
        DshCards.Kind.PLAN_REVIEW -> "需要你确认"
        else -> "Agent 需要你回答"
    }
    val titleText = card.title.ifBlank { "需要你确认" }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = cardBg,
        border = BorderStroke(1.dp, borderCol),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            // ---- 标题行 ----
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(iconVector, contentDescription = null, tint = textCol, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(8.dp))
                Text(titleText, color = textCol, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text(hintText, color = secondaryCol, fontSize = 13.sp, maxLines = 1)
            }

            // ---- 内容区（灰底块）：正文 / 审批命令 ----
            if (card.body.isNotBlank()) {
                Spacer(Modifier.height(14.dp))
                Surface(shape = RoundedCornerShape(14.dp), color = boardCol, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        card.body,
                        color = textCol,
                        fontSize = 14.sp,
                        fontFamily = if (isApproval) FontFamily.Monospace else FontFamily.Default,
                        lineHeight = 20.sp,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    )
                }
            }

            val settled = card.settled || done != null
            if (settled) {
                // ---- 已结算：结果态 ----
                Spacer(Modifier.height(16.dp))
                val result = done
                if (result != null) {
                    SimpleResultRow(result.first, result.second, successCol, dangerCol)
                } else {
                    SimpleResultRow("已处理", true, successCol, dangerCol)
                }
                if (card.answers.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    card.answers.forEach { (qid, ans) ->
                        Surface(shape = RoundedCornerShape(14.dp), color = boardCol, modifier = Modifier.fillMaxWidth()) {
                            Text("$qid：$ans", color = secondaryCol, fontSize = 13.sp,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                }
            } else {
                // ---- 待回答：逐题渲染 ----
                card.questions.forEach { q ->
                    Spacer(Modifier.height(14.dp))
                    if (q.header.isNotBlank() && q.header != q.question) {
                        Text(q.header, color = textCol, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(6.dp))
                    }
                    Text(q.question, color = textCol, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, lineHeight = 21.sp)
                    if (q.detail.isNotBlank() && q.detail != card.body) {
                        Spacer(Modifier.height(4.dp))
                        Text(q.detail, color = secondaryCol, fontSize = 12.5.sp, lineHeight = 18.sp)
                    }
                    if (q.options.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        val sel = selected[q.id].orEmpty()
                        q.options.forEach { opt ->
                            val checked = opt.label in sel
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = if (checked) boardCol else Color.Transparent,
                                border = BorderStroke(1.dp, if (checked) textCol else outlineCol),
                                modifier = Modifier.fillMaxWidth().clickable(enabled = !submitting) {
                                    val cur = selected[q.id].orEmpty()
                                    selected[q.id] = if (q.multiSelect) {
                                        if (opt.label in cur) cur - opt.label else cur + opt.label
                                    } else {
                                        setOf(opt.label)
                                    }
                                },
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                                    Box(
                                        modifier = Modifier.size(16.dp)
                                            .border(1.5.dp, if (checked) textCol else secondaryCol,
                                                if (q.multiSelect) RoundedCornerShape(3.dp) else CircleShape)
                                            .background(if (checked) textCol else Color.Transparent,
                                                if (q.multiSelect) RoundedCornerShape(3.dp) else CircleShape),
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(opt.label, color = textCol, fontSize = 14.sp,
                                            fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Normal,
                                            lineHeight = 19.sp)
                                        if (opt.description.isNotBlank()) {
                                            Text(opt.description, color = secondaryCol, fontSize = 12.sp, lineHeight = 17.sp)
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                        }
                    }
                    OutlinedTextField(
                        value = customText[q.id] ?: "",
                        onValueChange = { customText[q.id] = it },
                        singleLine = true,
                        placeholder = {
                            Text(
                                if (q.options.isNotEmpty()) "手动输入…" else "输入你的回答…",
                                color = secondaryCol, fontSize = 14.sp,
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                Spacer(Modifier.height(16.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (isApproval) {
                        CardPrimaryBtn("允许", primaryBg, primaryText, outlineCol, Modifier.weight(1f), !submitting) {
                            submitting = true; done = "已允许" to true; onAct("accept")
                        }
                        Spacer(Modifier.width(10.dp))
                        CardOutlineBtn("忽略", outlineCol, textCol, Modifier.weight(1f), !submitting) {
                            submitting = true; done = "已忽略" to false; onAct("dismiss")
                        }
                    } else {
                        CardPrimaryBtn(
                            if (card.kind == DshCards.Kind.PLAN_REVIEW) "提交" else "发送回答",
                            primaryBg, primaryText, outlineCol, Modifier.weight(1f), !submitting,
                        ) {
                            submitting = true
                            val items = card.questions.map { q ->
                                DshCards.AnswerItem(
                                    id = q.id,
                                    selected = (selected[q.id] ?: emptySet()).toList(),
                                    custom = customText[q.id]?.takeIf { it.isNotBlank() },
                                )
                            }
                            onSubmit(items)
                            done = "已提交" to true
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CardPrimaryBtn(
    label: String, bg: Color, fg: Color, borderCol: Color,
    modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp), color = bg, border = BorderStroke(1.dp, borderCol),
        modifier = modifier.height(40.dp).clip(RoundedCornerShape(14.dp))
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(label, color = fg, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
}

@Composable
private fun CardOutlineBtn(
    label: String, outlineCol: Color, textCol: Color,
    modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp), color = Color.Transparent, border = BorderStroke(1.dp, outlineCol),
        modifier = modifier.height(40.dp).clip(RoundedCornerShape(14.dp))
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(label, color = textCol, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
}

@Composable
private fun SimpleResultRow(text: String, ok: Boolean, successCol: Color, dangerCol: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(40.dp)) {
        Icon(if (ok) Icons.Filled.CheckCircle else Icons.Filled.Close, contentDescription = null,
            tint = if (ok) successCol else dangerCol, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, color = if (ok) successCol else dangerCol, fontSize = 14.sp, fontWeight = FontWeight.Medium)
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
    var decided by remember(approval.eventId) { mutableStateOf<Pair<String, Boolean>?>(null) }
    val cardBg = if (light) Color(0xFFFFFFFF) else Color(0xFF1B1B1E)
    val borderCol = if (light) Color(0xFFE2E2E6) else Color(0xFF2E2E33)
    val textCol = if (light) Color(0xFF17171A) else Color(0xFFF5F5F7)
    val secondaryCol = if (light) Color(0xFF8B8B91) else Color(0xFF98989F)
    val boardCol = if (light) Color(0xFFF2F2F4) else Color(0xFF29292E)
    val outlineCol = if (light) Color(0xFFD8D8DE) else Color(0xFF3A3A40)
    val primaryBg = if (light) Color(0xFF17171A) else Color(0xFFF5F5F7)
    val primaryText = if (light) Color(0xFFFFFFFF) else Color(0xFF17171A)
    val successCol = if (light) Color(0xFF1A7F4B) else Color(0xFF4CC38A)
    val dangerCol = if (light) Color(0xFFB3261E) else Color(0xFFFF8A80)

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = cardBg,
        border = BorderStroke(1.dp, borderCol),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.VerifiedUser, contentDescription = null, tint = textCol, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(8.dp))
                Text("请求权限", color = textCol, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f))
                Text("Agent 想执行命令", color = secondaryCol, fontSize = 13.sp, maxLines = 1)
            }
            Spacer(Modifier.height(14.dp))
            Surface(shape = RoundedCornerShape(14.dp), color = boardCol, modifier = Modifier.fillMaxWidth()) {
                Text(approval.toolName.ifBlank { "（未指定命令）" }, color = textCol,
                    fontSize = 14.sp, fontFamily = FontFamily.Monospace, lineHeight = 20.sp,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp))
            }
            if (approval.reason.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(approval.reason, color = secondaryCol, fontSize = 12.5.sp, lineHeight = 18.sp)
            }
            Spacer(Modifier.height(16.dp))
            val cur = decided
            if (cur == null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CardPrimaryBtn("允许一次", primaryBg, primaryText, outlineCol, Modifier.weight(1f)) {
                        decided = "已允许" to true; onRespond(true)
                    }
                    Spacer(Modifier.width(10.dp))
                    CardOutlineBtn("拒绝", outlineCol, textCol, Modifier.weight(1f)) {
                        decided = "已拒绝" to false; onRespond(false)
                    }
                }
            } else {
                SimpleResultRow(cur.first, cur.second, successCol, dangerCol)
            }
        }
    }
}
