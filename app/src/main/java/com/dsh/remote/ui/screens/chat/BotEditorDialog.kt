package com.dsh.remote.ui.screens.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.dsh.remote.gateway.BotModeModels

internal fun parseBotColor(hex: String, fallback: Color = Color(0xFF4D6BFE)): Color {
    val clean = hex.trim().removePrefix("#")
    if (clean.length != 6) return fallback
    val parsed = clean.toLongOrNull(16) ?: return fallback
    return Color((0xFF000000L or parsed).toInt())
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BotEditorDialog(
    initialBot: BotModeModels.BotInfo? = null,
    sections: List<BotModeModels.BotSection>,
    modelCatalog: BotModeModels.BotModelCatalog?,
    onSave: (botId: String?, draft: BotModeModels.BotDraft) -> Unit,
    onDismiss: () -> Unit,
) {
    val isEdit = initialBot != null
    val effectiveSections = remember(sections) {
        sections.ifEmpty { listOf(BotModeModels.BotSection("general", "General", "常规", 0)) }
    }

    var name by remember { mutableStateOf(initialBot?.name.orEmpty()) }
    var role by remember { mutableStateOf(initialBot?.role.orEmpty()) }
    var instructions by remember { mutableStateOf(initialBot?.instructions.orEmpty()) }
    var color by remember {
        mutableStateOf(
            initialBot?.color?.takeIf { it.isNotBlank() }
                ?: BotModeModels.PRESET_COLORS.first(),
        )
    }
    var sectionId by remember {
        mutableStateOf(
            initialBot?.sectionId?.takeIf { sid -> effectiveSections.any { it.id == sid } }
                ?: effectiveSections.first().id,
        )
    }
    var useCustomModel by remember { mutableStateOf(initialBot?.model?.isCustom == true) }
    var provider by remember { mutableStateOf(initialBot?.model?.provider.orEmpty()) }
    var modelId by remember { mutableStateOf(initialBot?.model?.model.orEmpty()) }
    var reasoningEffort by remember { mutableStateOf(initialBot?.model?.reasoningEffort.orEmpty()) }
    var approvalPolicy by remember { mutableStateOf(initialBot?.approvalPolicy ?: "ask") }

    val groups = modelCatalog?.groups.orEmpty()
    val currentGroup = groups.firstOrNull { it.id == provider }
    val currentModelEntry = currentGroup?.models?.firstOrNull { it.id == modelId }
    val efforts = currentModelEntry?.reasoningEfforts.orEmpty()

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = TextWhite,
        unfocusedTextColor = TextWhite,
        focusedBorderColor = LinkBlue,
        unfocusedBorderColor = BorderLight,
        focusedLabelColor = LinkBlue,
        unfocusedLabelColor = TextGray,
        cursorColor = LinkBlue,
    )

    val canSubmit = name.trim().isNotEmpty() && (!useCustomModel || (provider.isNotBlank() && modelId.isNotBlank()))

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SurfaceWhite,
        titleContentColor = TextWhite,
        textContentColor = TextWhite,
        title = {
            Text(
                text = if (isEdit) "编辑 BOT" else "新建 BOT",
                color = TextWhite,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    text = "每个 BOT 拥有独立工作目录、SOUL/MEMORY 人格记忆、永久私聊会话和专属虚拟屏幕。",
                    fontSize = 12.sp,
                    color = TextGray,
                    lineHeight = 17.sp,
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    label = { Text("名称 *") },
                    placeholder = { Text("例如：研究员 / 运维助手", color = TextGray.copy(alpha = 0.6f)) },
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = role,
                    onValueChange = { role = it },
                    singleLine = true,
                    label = { Text("角色定位") },
                    placeholder = { Text("例如：资料检索与网页操作", color = TextGray.copy(alpha = 0.6f)) },
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = instructions,
                    onValueChange = { instructions = it },
                    minLines = 2,
                    maxLines = 4,
                    label = { Text("常驻指令 (SOUL)") },
                    placeholder = { Text("描述职责、工作习惯与约束条件…", color = TextGray.copy(alpha = 0.6f)) },
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )

                // 分组选择
                Text("分组", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = TextGray)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    effectiveSections.forEach { sec ->
                        val selected = sec.id == sectionId
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = if (selected) LinkBlue.copy(alpha = 0.16f) else ChipBg,
                            border = BorderStroke(1.dp, if (selected) LinkBlue else BorderLight.copy(alpha = 0.6f)),
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable { sectionId = sec.id },
                        ) {
                            Text(
                                text = sec.displayName,
                                fontSize = 12.sp,
                                color = if (selected) LinkBlue else TextWhite,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                }

                // 主题色
                Text("标识颜色", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = TextGray)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                ) {
                    BotModeModels.PRESET_COLORS.forEach { hex ->
                        val selected = hex.equals(color, ignoreCase = true)
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(parseBotColor(hex))
                                .then(
                                    if (selected) Modifier.border(2.dp, TextWhite, CircleShape)
                                    else Modifier,
                                )
                                .clickable { color = hex },
                        ) {
                            if (selected) {
                                Icon(Icons.Filled.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                            }
                        }
                    }
                }

                // 模型来源
                Text("模型绑定", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = TextGray)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(false to "跟随 DSH 默认", true to "指定模型").forEach { (custom, label) ->
                        val selected = useCustomModel == custom
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (selected) LinkBlue.copy(alpha = 0.16f) else ChipBg,
                            border = BorderStroke(1.dp, if (selected) LinkBlue else BorderLight.copy(alpha = 0.6f)),
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    useCustomModel = custom
                                    if (!custom) {
                                        provider = ""
                                        modelId = ""
                                        reasoningEffort = ""
                                    } else if (provider.isBlank() && groups.isNotEmpty()) {
                                        val def = modelCatalog?.defaultSelection
                                        val g = def?.let { d -> groups.firstOrNull { it.id == d.provider } } ?: groups.first()
                                        provider = g.id
                                        modelId = def?.takeIf { it.provider == g.id }?.model
                                            ?: g.models.firstOrNull()?.id.orEmpty()
                                        reasoningEffort = def?.takeIf { it.provider == g.id && it.model == modelId }?.reasoningEffort.orEmpty()
                                    }
                                },
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 8.dp)) {
                                Text(label, fontSize = 12.5.sp, color = if (selected) LinkBlue else TextWhite)
                            }
                        }
                    }
                }

                if (!useCustomModel) {
                    val def = modelCatalog?.defaultSelection
                    if (def != null) {
                        Text(
                            text = "当前默认：${def.provider}/${def.model}",
                            fontSize = 11.5.sp,
                            color = TextGray,
                        )
                    }
                } else {
                    if (groups.isNotEmpty()) {
                        Text("服务商", fontSize = 11.5.sp, color = TextGray)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            groups.forEach { g ->
                                val selected = g.id == provider
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (selected) LinkBlue.copy(alpha = 0.16f) else ChipBg,
                                    border = BorderStroke(1.dp, if (selected) LinkBlue else BorderLight.copy(alpha = 0.5f)),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable {
                                            provider = g.id
                                            modelId = g.models.firstOrNull()?.id.orEmpty()
                                            reasoningEffort = ""
                                        },
                                ) {
                                    Text(
                                        text = g.name,
                                        fontSize = 11.5.sp,
                                        color = if (selected) LinkBlue else TextWhite,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                }
                            }
                        }
                        if (currentGroup != null && currentGroup.models.isNotEmpty()) {
                            Text("模型", fontSize = 11.5.sp, color = TextGray)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                currentGroup.models.forEach { m ->
                                    val selected = m.id == modelId
                                    val suffix = if (m.vision == true) " · 识图" else ""
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (selected) LinkBlue.copy(alpha = 0.16f) else ChipBg,
                                        border = BorderStroke(1.dp, if (selected) LinkBlue else BorderLight.copy(alpha = 0.5f)),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable {
                                                modelId = m.id
                                                reasoningEffort = ""
                                            },
                                    ) {
                                        Text(
                                            text = "${m.name}$suffix",
                                            fontSize = 11.5.sp,
                                            color = if (selected) LinkBlue else TextWhite,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        )
                                    }
                                }
                            }
                        }
                        if (efforts.isNotEmpty()) {
                            Text("思考档位", fontSize = 11.5.sp, color = TextGray)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (reasoningEffort.isBlank()) LinkBlue.copy(alpha = 0.16f) else ChipBg,
                                    border = BorderStroke(1.dp, if (reasoningEffort.isBlank()) LinkBlue else BorderLight.copy(alpha = 0.5f)),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { reasoningEffort = "" },
                                ) {
                                    Text("默认", fontSize = 11.5.sp, color = if (reasoningEffort.isBlank()) LinkBlue else TextWhite, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                                }
                                efforts.forEach { eff ->
                                    val selected = eff.id == reasoningEffort
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (selected) LinkBlue.copy(alpha = 0.16f) else ChipBg,
                                        border = BorderStroke(1.dp, if (selected) LinkBlue else BorderLight.copy(alpha = 0.5f)),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable { reasoningEffort = eff.id },
                                    ) {
                                        Text(eff.name, fontSize = 11.5.sp, color = if (selected) LinkBlue else TextWhite, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                                    }
                                }
                            }
                        }
                    } else {
                        OutlinedTextField(
                            value = provider,
                            onValueChange = { provider = it },
                            singleLine = true,
                            label = { Text("Provider ID") },
                            colors = fieldColors,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = modelId,
                            onValueChange = { modelId = it },
                            singleLine = true,
                            label = { Text("Model ID") },
                            colors = fieldColors,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                // 审批策略
                Text("工具审批策略", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = TextGray)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("ask" to "每次询问", "always" to "始终允许", "never" to "始终拒绝").forEach { (policy, label) ->
                        val selected = approvalPolicy == policy
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (selected) LinkBlue.copy(alpha = 0.16f) else ChipBg,
                            border = BorderStroke(1.dp, if (selected) LinkBlue else BorderLight.copy(alpha = 0.5f)),
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { approvalPolicy = policy },
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 7.dp)) {
                                Text(label, fontSize = 12.sp, color = if (selected) LinkBlue else TextWhite)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = canSubmit,
                onClick = {
                    onSave(
                        initialBot?.id,
                        BotModeModels.BotDraft(
                            name = name.trim(),
                            role = role.trim(),
                            instructions = instructions.trim(),
                            color = color,
                            sectionId = sectionId,
                            model = if (useCustomModel) {
                                BotModeModels.BotModelBinding(provider.trim(), modelId.trim(), reasoningEffort.trim())
                            } else {
                                BotModeModels.BotModelBinding()
                            },
                            approvalPolicy = approvalPolicy,
                        ),
                    )
                },
            ) {
                Text(if (isEdit) "保存" else "创建 BOT", color = if (canSubmit) LinkBlue else TextGray, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = TextGray)
            }
        },
    )
}

@Composable
internal fun BotActionCardDialog(
    bot: BotModeModels.BotInfo,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    onStop: () -> Unit,
    onCopySessionId: () -> Unit,
    onDelete: () -> Unit,
) {
    var confirmingDelete by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = SurfaceWhite,
            border = BorderStroke(1.dp, BorderLight.copy(alpha = 0.7f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(parseBotColor(bot.color)),
                    ) {
                        Text(
                            text = bot.name.take(1).uppercase(),
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = bot.name,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = TextWhite,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (bot.role.isNotBlank()) {
                            Text(
                                text = bot.role,
                                fontSize = 12.sp,
                                color = TextGray,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (bot.dir.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = bot.dir,
                        fontSize = 11.sp,
                        color = TextGray,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(10.dp))
                HorizontalDivider(color = BorderLight.copy(alpha = 0.5f))
                Spacer(Modifier.height(6.dp))

                if (confirmingDelete) {
                    Text(
                        text = "确认删除 BOT「${bot.name}」？其目录与虚拟屏幕将被清理。",
                        fontSize = 13.sp,
                        color = Color(0xFFEF4444),
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                    Row(
                        horizontalArrangement = Arrangement.End,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        TextButton(onClick = { confirmingDelete = false }) {
                            Text("取消", color = TextGray)
                        }
                        TextButton(onClick = onDelete) {
                            Text("确认删除", color = Color(0xFFEF4444), fontWeight = FontWeight.SemiBold)
                        }
                    }
                } else {
                    ActionCardItem(
                        icon = Icons.Filled.Edit,
                        label = "编辑 BOT 设置",
                        onClick = onEdit,
                    )
                    if (bot.running) {
                        ActionCardItem(
                            icon = Icons.Filled.Stop,
                            label = "停止当前运行",
                            tint = Color(0xFFF59E0B),
                            onClick = onStop,
                        )
                    }
                    if (bot.sessionId.isNotBlank()) {
                        ActionCardItem(
                            icon = Icons.Filled.ContentCopy,
                            label = "复制 Session ID",
                            onClick = onCopySessionId,
                        )
                    }
                    ActionCardItem(
                        icon = Icons.Filled.Delete,
                        label = "删除 BOT",
                        tint = Color(0xFFEF4444),
                        onClick = { confirmingDelete = true },
                    )
                }
            }
        }
    }
}
