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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import com.dsh.remote.gateway.BotModeClient
import com.dsh.remote.gateway.BotModeModels

internal fun parseBotColor(hex: String, fallback: Color = Color(0xFF4D6BFE)): Color {
    val clean = hex.trim().removePrefix("#")
    if (clean.length != 6) return fallback
    val parsed = clean.toLongOrNull(16) ?: return fallback
    return Color((0xFF000000L or parsed).toInt())
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun BotEditorDialog(
    initialBot: BotModeModels.BotInfo? = null,
    sections: List<BotModeModels.BotSection>,
    modelCatalog: BotModeModels.BotModelCatalog?,
    avatarCatalog: BotModeModels.BotAvatarCatalogInfo? = null,
    onSave: (botId: String?, draft: BotModeModels.BotDraft) -> Unit,
    onDismiss: () -> Unit,
) {
    val isEdit = initialBot != null
    val effectiveSections = remember(sections) {
        sections.ifEmpty { listOf(BotModeModels.BotSection("general", "General", "常规", 0)) }
    }

    var name by remember(initialBot?.id) { mutableStateOf(initialBot?.name.orEmpty()) }
    var role by remember(initialBot?.id) { mutableStateOf(initialBot?.role.orEmpty()) }
    var instructions by remember(initialBot?.id) { mutableStateOf(initialBot?.instructions.orEmpty()) }
    var color by remember(initialBot?.id) {
        mutableStateOf(
            initialBot?.avatar?.color?.takeIf { it.isNotBlank() }
                ?: initialBot?.color?.takeIf { it.isNotBlank() }
                ?: BotModeModels.PRESET_COLORS.first(),
        )
    }
    var avatarPrefs by remember(initialBot?.id) {
        mutableStateOf(
            initialBot?.effectiveAvatarPrefs()
                ?: BotAvatarPrefs(
                    avatarId = avatarCatalog?.defaultAvatarId ?: BotAvatarCatalog.DEFAULT_ID,
                    color = color,
                    eyeColor = BotModeClient.autoEyeColorFor(color),
                    material = "clay",
                    clay = true,
                ),
        )
    }
    var avatarRandom by remember(initialBot?.id) { mutableStateOf(!isEdit) }
    var avatarCustomized by remember(initialBot?.id) { mutableStateOf(isEdit && initialBot?.avatar != null) }
    var showAvatarCustomizer by remember(initialBot?.id) { mutableStateOf(false) }
    var sectionId by remember(initialBot?.id) {
        mutableStateOf(
            initialBot?.sectionId?.takeIf { sid -> effectiveSections.any { it.id == sid } }
                ?: effectiveSections.first().id,
        )
    }
    var useCustomModel by remember(initialBot?.id) { mutableStateOf(initialBot?.model?.isCustom == true) }
    var provider by remember(initialBot?.id) { mutableStateOf(initialBot?.model?.provider.orEmpty()) }
    var modelId by remember(initialBot?.id) { mutableStateOf(initialBot?.model?.model.orEmpty()) }
    var reasoningEffort by remember(initialBot?.id) { mutableStateOf(initialBot?.model?.reasoningEffort.orEmpty()) }
    var approvalPolicy by remember(initialBot?.id) {
        mutableStateOf(com.dsh.remote.gateway.BotModeModelSync.normalizeApprovalPolicy(initialBot?.approvalPolicy))
    }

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

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SurfaceWhite,
        contentColor = TextWhite,
        dragHandle = {
            Box(
                Modifier
                    .padding(top = 10.dp, bottom = 6.dp)
                    .size(width = 38.dp, height = 4.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xFFC9CFD8)),
            )
        },
    ) {
        // 标题栏
        Text(
            text = if (isEdit) "编辑 BOT" else "新建 BOT",
            color = TextWhite,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 8.dp),
        )

        // 内容区（独立滚动，锁死底层穿透）
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .heightIn(max = 520.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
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

                // BOT 形象（与服务端 12 字段契约同步）
                Text("BOT 形象", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = TextGray)
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = ChipBg,
                    border = BorderStroke(1.dp, BorderLight.copy(alpha = 0.6f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    ) {
                        Box(modifier = Modifier.size(42.dp), contentAlignment = Alignment.Center) {
                            BotAvatarView(
                                prefs = avatarPrefs,
                                stateKey = "idle",
                                animated = false,
                                modifier = Modifier.size(42.dp),
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (avatarRandom) "自动随机（避重配色）" else avatarPrefs.displayName,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = TextWhite,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = if (avatarRandom) "保存时由本机服务端随机分配" else "${avatarPrefs.color} · ${
                                    when (normalizeMaterial(avatarPrefs.material, if (avatarPrefs.clay) "clay" else "flat")) {
                                        "clay" -> "黏土"
                                        "plush" -> "毛绒"
                                        else -> "平面"
                                    }
                                }",
                                fontSize = 11.sp,
                                color = TextGray,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = LinkBlue.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, LinkBlue.copy(alpha = 0.4f)),
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { showAvatarCustomizer = true },
                        ) {
                            Text(
                                text = "自定义",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = LinkBlue,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (avatarRandom) LinkBlue.copy(alpha = 0.16f) else SurfaceWhite,
                            border = BorderStroke(1.dp, if (avatarRandom) LinkBlue else BorderLight.copy(alpha = 0.6f)),
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    avatarRandom = !avatarRandom
                                    if (!avatarRandom) avatarCustomized = true
                                },
                        ) {
                            Text(
                                text = "随机",
                                fontSize = 11.5.sp,
                                color = if (avatarRandom) LinkBlue else TextGray,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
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
                                .clickable {
                                    color = hex
                                    avatarPrefs = avatarPrefs.copy(
                                        color = hex,
                                        eyeColor = BotModeClient.autoEyeColorFor(hex),
                                    )
                                    if (!avatarRandom) avatarCustomized = true
                                },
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

            // 底部动作栏（避让系统手势条与软键盘，触控热区 ≥48dp）
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
        ) {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp),
            ) {
                Text("取消", color = TextGray, fontSize = 14.sp)
            }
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
                            avatar = if (!avatarRandom && avatarCustomized) avatarPrefs.toAvatarConfig() else null,
                            avatarRandom = avatarRandom,
                        ),
                    )
                },
                modifier = Modifier
                    .weight(2f)
                    .height(48.dp),
            ) {
                Text(
                    if (isEdit) "保存" else "创建 BOT",
                    color = if (canSubmit) LinkBlue else TextGray,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                )
            }
        }
    }

    if (showAvatarCustomizer) {
        BotAvatarCustomizerDialog(
            initialPrefs = avatarPrefs,
            title = if (name.isNotBlank()) "自定义形象 · ${name.trim()}" else "自定义 BOT 形象",
            subtitle = "保存 BOT 时将一并同步至本机与虚拟屏",
            remoteCatalog = avatarCatalog,
            resetDefaultPrefs = BotAvatarPrefs(clay = true),
            onPrefsCommit = { next ->
                avatarPrefs = next
                color = next.color
                avatarRandom = false
                avatarCustomized = true
            },
            onDismiss = { showAvatarCustomizer = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BotActionCardDialog(
    bot: BotModeModels.BotInfo,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    onCustomizeAvatar: () -> Unit = {},
    onRandomizeAvatar: () -> Unit = {},
    onStop: () -> Unit,
    onCopySessionId: () -> Unit,
    onArchiveChat: () -> Unit = {},
    onDeleteChat: () -> Unit = {},
    onDelete: () -> Unit,
) {
    var confirmingDelete by remember { mutableStateOf(false) }
    // 聊天内容的归档/删除 confirmation，独立于「删除 BOT」。
    var chatAction by remember { mutableStateOf<String?>(null) } // "archive" | "delete"

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SurfaceWhite,
        contentColor = TextWhite,
        dragHandle = {
            Box(
                Modifier
                    .padding(top = 10.dp, bottom = 6.dp)
                    .size(width = 38.dp, height = 4.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xFFC9CFD8)),
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.size(36.dp),
                    ) {
                        BotAvatarView(
                            prefs = bot.effectiveAvatarPrefs(),
                            stateKey = "idle",
                            animated = false,
                            modifier = Modifier.size(36.dp),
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

                if (chatAction != null || confirmingDelete) {
                    when {
                        chatAction == "archive" -> {
                            Text(
                                text = "归档「${bot.name}」的聊天内容？历史会保存到宿主的归档记录，可随时追溯；BOT 的记忆与技能保留。",
                                fontSize = 13.sp,
                                color = TextWhite,
                                modifier = Modifier.padding(vertical = 8.dp),
                            )
                            Row(
                                horizontalArrangement = Arrangement.End,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                TextButton(onClick = { chatAction = null }) {
                                    Text("取消", color = TextGray)
                                }
                                TextButton(onClick = onArchiveChat) {
                                    Text("确认归档", color = LinkBlue, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                        chatAction == "delete" -> {
                            Text(
                                text = "永久删除「${bot.name}」的聊天内容？此操作不可恢复；BOT 的记忆与技能保留。",
                                fontSize = 13.sp,
                                color = Color(0xFFEF4444),
                                modifier = Modifier.padding(vertical = 8.dp),
                            )
                            Row(
                                horizontalArrangement = Arrangement.End,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                TextButton(onClick = { chatAction = null }) {
                                    Text("取消", color = TextGray)
                                }
                                TextButton(onClick = onDeleteChat) {
                                    Text("确认删除", color = Color(0xFFEF4444), fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                        else -> {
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
                        }
                    }
                } else {
                    ActionCardItem(
                        icon = Icons.Filled.Face,
                        label = "自定义 BOT 形象",
                        onClick = onCustomizeAvatar,
                    )
                    ActionCardItem(
                        icon = Icons.Filled.Casino,
                        label = "随机更换形象",
                        onClick = onRandomizeAvatar,
                    )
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
                        icon = Icons.Filled.Archive,
                        label = "归档聊天内容（保留记忆）",
                        onClick = { chatAction = "archive" },
                    )
                    ActionCardItem(
                        icon = Icons.Filled.DeleteForever,
                        label = "删除聊天内容（保留记忆）",
                        tint = Color(0xFFF59E0B),
                        onClick = { chatAction = "delete" },
                    )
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
