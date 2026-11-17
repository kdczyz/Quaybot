package com.dsh.remote.ui.screens.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dsh.remote.gateway.DshAccountSnapshot
import com.dsh.remote.gateway.DshSettingsSnapshot
import com.dsh.remote.gateway.DshSettingsSnapshot.SchemaField
import com.dsh.remote.gateway.DshSettingsSnapshot.TabSection
import com.dsh.remote.gateway.LiveSession
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive

data class SettingsModelChoice(
    val provider: String,
    val model: String,
    val name: String,
    val providerName: String,
)

/** 官方 DSH 设置中心聚合状态。 */
data class DshSettingsUiState(
    val settings: DshSettingsSnapshot.Value? = null,
    val account: DshAccountSnapshot.Value? = null,
    val credentials: Map<String, LiveSession.CredentialStatus> = emptyMap(),
    val syncStatus: String = "未连接网关",
    val connected: Boolean = false,
    val saving: Boolean = false,
    val changedElsewhere: Boolean = false,
    val currentModel: LiveSession.ModelSelection? = null,
    val defaultModel: LiveSession.ModelSelection? = null,
    val modelCatalog: List<LiveSession.ModelOption> = emptyList(),
    val permission: String = "",
    val permissionCatalog: List<LiveSession.PermissionOption> = emptyList(),
    val promptMode: String = "queue",
    val hostTitle: String = "",
    val liveStatus: String = "",
    val sessionId: String = "",
    val sessionCwd: String = "",
)

/**
 * 官方 DeepSeek Harness 设置中心（移动端重设计，100% 由 DSH 服务端状态与 Schemastery Schema 驱动）：
 * - 分区对应 DSH 桌面端设置结构：通用 / 账号 / 模型 / Agent 与工具 / 插件与 MCP / 全部配置
 * - 所有配置开关、下拉选项、数字与文本字段均直接经 `settings/mutate` 写入服务端配置文档
 * - 凭据槽位经 `credentials/describe` / `credentials/set` / `credentials/unset` 安全管理
 */
@Composable
internal fun SettingsScreen(
    dsh: DshSettingsUiState,
    onClose: () -> Unit,
    onDisconnect: () -> Unit,
    onRefresh: () -> Unit,
    onAcknowledgeChange: () -> Unit,
    onOpenDocument: () -> Unit,
    onMutateSetting: (ns: String, path: List<String>, value: JsonElement?, unset: Boolean) -> Unit,
    onSetPromptMode: (String) -> Unit,
    onSelectModel: (provider: String, model: String, effort: String?) -> Unit,
    onSetPermission: (String) -> Unit,
    onSaveCredential: (ref: String, secret: String) -> Unit,
    onClearCredential: (ref: String) -> Unit,
) {
    var activeTab by remember { mutableStateOf(TabSection.GENERAL) }
    var searchQuery by remember { mutableStateOf("") }
    var confirmDisconnect by remember { mutableStateOf(false) }
    var editingTextField by remember { mutableStateOf<Triple<DshSettingsSnapshot.Namespace, SchemaField, String>?>(null) }
    var editingCredRef by remember { mutableStateOf<String?>(null) }

    val settings = dsh.settings
    val writable = settings?.writable == true

    if (confirmDisconnect) {
        AlertDialog(
            onDismissRequest = { confirmDisconnect = false },
            containerColor = SurfaceWhite,
            titleContentColor = TextWhite,
            textContentColor = TextWhite,
            title = { Text("断开网关连接", color = TextWhite) },
            text = { Text("确定要断开当前网关连接并返回列表吗？", color = TextGray, fontSize = 14.sp) },
            confirmButton = {
                TextButton(onClick = { confirmDisconnect = false; onDisconnect() }) {
                    Text("断开", color = Color(0xFFDC2626))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDisconnect = false }) { Text("取消", color = LinkBlue) }
            },
        )
    }

    editingTextField?.let { (ns, field, initialVal) ->
        FieldEditDialog(
            title = field.key,
            description = field.description,
            initialValue = initialVal,
            numeric = field.type == "number" || field.type == "integer",
            isSecret = field.isSecret,
            onSave = { raw ->
                val el: JsonElement = if (field.type == "number" || field.type == "integer") {
                    val num = raw.toDoubleOrNull()
                    if (num != null) JsonPrimitive(if (field.type == "integer" || raw.toLongOrNull() != null) num.toLong() else num)
                    else JsonPrimitive(raw)
                } else {
                    JsonPrimitive(raw)
                }
                onMutateSetting(ns.ns, field.path, el, false)
                editingTextField = null
            },
            onDismiss = { editingTextField = null },
        )
    }

    editingCredRef?.let { ref ->
        CredentialEditDialog(
            ref = ref,
            status = dsh.credentials[ref],
            onSave = { secret -> onSaveCredential(ref, secret); editingCredRef = null },
            onClear = { onClearCredential(ref); editingCredRef = null },
            onDismiss = { editingCredRef = null },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BgBlack)
            .statusBarsPadding(),
    ) {
        // 1. 顶部标题与操作栏
        Surface(color = SurfaceWhite, shadowElevation = 0.dp) {
            Column {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp),
                ) {
                    IconButton(onClick = onClose) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = TextWhite)
                    }
                    Column(Modifier.weight(1f)) {
                        Text("设置", color = TextWhite, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Text(
                            text = buildString {
                                append(dsh.syncStatus)
                                if (settings != null && !writable) append(" · 只读")
                            },
                            color = TextGray,
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = onRefresh, enabled = dsh.connected) {
                        Icon(Icons.Filled.Refresh, contentDescription = "刷新设置", tint = if (dsh.connected) LinkBlue else TextGray)
                    }
                    if (settings?.hasDocument == true) {
                        IconButton(onClick = onOpenDocument) {
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = "在宿主机打开配置文件", tint = TextWhite)
                        }
                    }
                    if (dsh.connected) {
                        IconButton(onClick = { confirmDisconnect = true }) {
                            Icon(Icons.Filled.PowerSettingsNew, contentDescription = "断开网关", tint = Color(0xFFDC2626))
                        }
                    }
                }
                if (dsh.saving) {
                    LinearProgressIndicator(
                        color = LinkBlue,
                        trackColor = LinkBlue.copy(alpha = 0.15f),
                        modifier = Modifier.fillMaxWidth().height(2.dp),
                    )
                }

                // 2. 官方 6 大设置分区页签
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    TabSection.entries.forEach { tab ->
                        val selected = activeTab == tab
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = if (selected) LinkBlue else Color(0xFFF0F2F5),
                            modifier = Modifier
                                .clip(RoundedCornerShape(18.dp))
                                .clickable { activeTab = tab },
                        ) {
                            Text(
                                text = tab.label,
                                fontSize = 13.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) Color.White else TextWhite,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            )
                        }
                    }
                }
                HorizontalDivider(color = BorderLight.copy(alpha = 0.7f))
            }
        }

        if (dsh.changedElsewhere) {
            Surface(
                color = Color(0xFFEAF2FF),
                border = BorderStroke(1.dp, LinkBlue.copy(alpha = 0.35f)),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Text("宿主机配置已在别处更新", fontSize = 13.sp, color = TextWhite, modifier = Modifier.weight(1f))
                    TextButton(onClick = { onRefresh(); onAcknowledgeChange() }) {
                        Text("重新加载", color = LinkBlue, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // 3. 主体滚动内容区
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!dsh.connected) {
                item(key = "offline-notice") {
                    SettingsCard(title = "连接提示") {
                        Text(
                            "当前未连接到 DeepSeek Harness 宿主机。连接网关后将自动拉取并实时同步官方设置面板、模型目录、账号余额与插件配置。",
                            color = TextGray,
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                        )
                    }
                }
            }

            when (activeTab) {
                TabSection.GENERAL -> {
                    item(key = "gen-controls") {
                        SettingsCard(title = "交互与默认行为") {
                            val uiConvNs = settings?.find("ui-conversation")
                            val busyEnter = dsh.promptMode
                            SettingSegmentRow(
                                title = "运行中发送方式 (ui-conversation.busyEnter)",
                                subtitle = "当 Agent 正在执行当前回合时，发送新消息的默认行为",
                                options = listOf("queue" to "排队发送", "steer" to "插话发送"),
                                selectedId = busyEnter,
                                enabled = dsh.connected && (uiConvNs == null || writable),
                                onSelect = onSetPromptMode,
                            )

                            val presets = if (dsh.permissionCatalog.isNotEmpty()) dsh.permissionCatalog else listOf(
                                LiveSession.PermissionOption("read-only", "只读", "只能读取文件"),
                                LiveSession.PermissionOption("workspace-write", "工作区写入", "工作区内可读写及运行命令"),
                                LiveSession.PermissionOption("danger-full-access", "完全访问", "高风险：完全访问"),
                                LiveSession.PermissionOption("auto", "自动", "按需自动审核"),
                            )
                            val defaultPermNs = settings?.find("permission-presets")
                            val currentDefaultPerm = settings?.defaultPermissionPreset() ?: dsh.permission
                            if (defaultPermNs != null || presets.isNotEmpty()) {
                                HorizontalDivider(Modifier.padding(vertical = 10.dp), color = BorderLight.copy(alpha = 0.6f))
                                SettingChipPickerRow(
                                    title = "新会话默认权限 (permission-presets.defaultPreset)",
                                    subtitle = "新建会话时自动应用的沙箱与审批预设",
                                    options = presets.map { it.value to it.name.ifBlank { it.value } },
                                    selectedId = currentDefaultPerm,
                                    enabled = dsh.connected && writable && defaultPermNs != null,
                                    onSelect = { preset ->
                                        onMutateSetting("permission-presets", listOf("defaultPreset"), JsonPrimitive(preset), false)
                                    },
                                )
                            }

                            if (dsh.sessionId.isNotBlank()) {
                                HorizontalDivider(Modifier.padding(vertical = 10.dp), color = BorderLight.copy(alpha = 0.6f))
                                SettingChipPickerRow(
                                    title = "当前会话即时权限 (/permission)",
                                    subtitle = "立即生效于当前打开的会话 ${dsh.sessionId.take(12)}",
                                    options = presets.map { it.value to it.name.ifBlank { it.value } },
                                    selectedId = dsh.permission,
                                    enabled = dsh.connected,
                                    onSelect = onSetPermission,
                                )
                            }
                        }
                    }

                    val generalNs = settings?.namespaces.orEmpty().filter {
                        it.section == TabSection.GENERAL && it.ns != "ui-conversation" && it.ns != "permission-presets"
                    }
                    items(generalNs, key = { "ns-gen#${it.ns}" }) { ns ->
                        SchemaNamespaceCard(
                            ns = ns,
                            writable = writable,
                            credentials = dsh.credentials,
                            onMutate = onMutateSetting,
                            onEditText = { f, cur -> editingTextField = Triple(ns, f, cur) },
                            onEditCredential = { editingCredRef = it },
                        )
                    }

                    item(key = "gen-host-info") {
                        SettingsCard(title = "宿主机连接信息") {
                            InfoKVRow("网关名称", dsh.hostTitle.ifBlank { "—" })
                            InfoKVRow("连接状态", dsh.liveStatus.ifBlank { dsh.syncStatus })
                            if (dsh.sessionCwd.isNotBlank()) InfoKVRow("工作区", dsh.sessionCwd)
                            if (dsh.sessionId.isNotBlank()) InfoKVRow("会话 ID", dsh.sessionId)
                        }
                    }
                }

                TabSection.ACCOUNT -> {
                    item(key = "acc-overview") {
                        val acc = dsh.account
                        SettingsCard(title = "DeepSeek 账号与额度") {
                            if (acc == null) {
                                Text(
                                    text = if (dsh.connected) "尚未获取到账号信息，可点击右上角刷新" else "连接网关后可查看账号登录态与余额",
                                    color = TextGray,
                                    fontSize = 13.sp,
                                )
                            } else {
                                InfoKVRow("登录状态", if (acc.signedIn) "已登录" else "未登录")
                                InfoKVRow("账号名称", acc.displayName)
                                InfoKVRow("联系方式", acc.displayContact)
                                if (acc.recharge.isEmpty() && acc.bonus.isEmpty()) {
                                    InfoKVRow("钱包余额", "—")
                                } else {
                                    acc.recharge.forEach { w ->
                                        val sym = if (w.currency.equals("USD", true)) "$" else "¥"
                                        InfoKVRow("充值钱包 (${w.currency})", "$sym${w.balance}")
                                    }
                                    acc.bonus.forEach { w ->
                                        val sym = if (w.currency.equals("USD", true)) "$" else "¥"
                                        InfoKVRow("赠送余额 (${w.currency})", "$sym${w.balance}")
                                    }
                                }
                            }
                        }
                    }
                    val accNs = settings?.namespaces.orEmpty().filter { it.section == TabSection.ACCOUNT }
                    items(accNs, key = { "ns-acc#${it.ns}" }) { ns ->
                        SchemaNamespaceCard(
                            ns = ns,
                            writable = writable,
                            credentials = dsh.credentials,
                            onMutate = onMutateSetting,
                            onEditText = { f, cur -> editingTextField = Triple(ns, f, cur) },
                            onEditCredential = { editingCredRef = it },
                        )
                    }
                }

                TabSection.MODELS -> {
                    item(key = "mod-current") {
                        SettingsCard(title = "当前会话模型与默认策略") {
                            InfoKVRow("当前模型", dsh.currentModel?.let { "${it.modelName} (${it.provider}/${it.model})" } ?: "未选择")
                            dsh.currentModel?.reasoningEffort?.let { InfoKVRow("思考程度", it) }
                            InfoKVRow("服务端默认", dsh.defaultModel?.let { "${it.modelName} (${it.provider}/${it.model})" } ?: "—")
                            if (dsh.modelCatalog.isNotEmpty()) {
                                HorizontalDivider(Modifier.padding(vertical = 8.dp), color = BorderLight.copy(alpha = 0.6f))
                                Text("快速切换会话模型 (${dsh.modelCatalog.size} 个可用)", fontSize = 12.5.sp, color = TextGray)
                                Spacer(Modifier.height(6.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    dsh.modelCatalog.take(12).forEach { opt ->
                                        val sel = dsh.currentModel?.provider == opt.provider && dsh.currentModel.model == opt.modelId
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(if (sel) LinkBlue.copy(alpha = 0.1f) else Color(0xFFF6F7FA))
                                                .clickable { onSelectModel(opt.provider, opt.modelId, opt.defaultEffort) }
                                                .padding(horizontal = 10.dp, vertical = 8.dp),
                                        ) {
                                            Column(Modifier.weight(1f)) {
                                                Text(opt.modelName, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = TextWhite)
                                                Text("${opt.providerName} · ${opt.modelId}", fontSize = 11.5.sp, color = TextGray)
                                            }
                                            if (sel) Icon(Icons.Filled.Check, contentDescription = null, tint = LinkBlue, modifier = Modifier.size(18.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                    val modelNs = settings?.namespaces.orEmpty().filter { it.section == TabSection.MODELS }
                    items(modelNs, key = { "ns-mod#${it.ns}" }) { ns ->
                        SchemaNamespaceCard(
                            ns = ns,
                            writable = writable,
                            credentials = dsh.credentials,
                            onMutate = onMutateSetting,
                            onEditText = { f, cur -> editingTextField = Triple(ns, f, cur) },
                            onEditCredential = { editingCredRef = it },
                        )
                    }
                }

                TabSection.AGENT -> {
                    val agentNs = settings?.namespaces.orEmpty().filter { it.section == TabSection.AGENT }
                    if (agentNs.isEmpty()) {
                        item { EmptySectionHint("当前宿主机未公开 Agent / 工具运行配置命名空间") }
                    }
                    items(agentNs, key = { "ns-agent#${it.ns}" }) { ns ->
                        SchemaNamespaceCard(
                            ns = ns,
                            writable = writable,
                            credentials = dsh.credentials,
                            onMutate = onMutateSetting,
                            onEditText = { f, cur -> editingTextField = Triple(ns, f, cur) },
                            onEditCredential = { editingCredRef = it },
                        )
                    }
                }

                TabSection.PLUGINS -> {
                    val pluginNs = settings?.namespaces.orEmpty().filter { it.section == TabSection.PLUGINS }
                    if (pluginNs.isEmpty()) {
                        item { EmptySectionHint("当前宿主机未公开插件 / MCP 配置命名空间") }
                    }
                    items(pluginNs, key = { "ns-plug#${it.ns}" }) { ns ->
                        SchemaNamespaceCard(
                            ns = ns,
                            writable = writable,
                            credentials = dsh.credentials,
                            onMutate = onMutateSetting,
                            onEditText = { f, cur -> editingTextField = Triple(ns, f, cur) },
                            onEditCredential = { editingCredRef = it },
                        )
                    }
                }

                TabSection.ALL -> {
                    item(key = "all-search") {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(SurfaceWhite)
                                .border(1.dp, BorderLight, RoundedCornerShape(12.dp))
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                        ) {
                            Icon(Icons.Filled.Search, contentDescription = null, tint = TextGray, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                singleLine = true,
                                cursorBrush = SolidColor(LinkBlue),
                                textStyle = TextStyle(color = TextWhite, fontSize = 14.sp),
                                modifier = Modifier.weight(1f),
                                decorationBox = { inner ->
                                    if (searchQuery.isEmpty()) Text("筛选命名空间或配置键…", color = TextGray, fontSize = 14.sp)
                                    inner()
                                },
                            )
                        }
                    }
                    val q = searchQuery.trim()
                    val allNs = settings?.namespaces.orEmpty().filter { ns ->
                        q.isEmpty() || ns.ns.contains(q, true) || ns.displayName.contains(q, true) ||
                            ns.value.keys.any { it.contains(q, true) }
                    }
                    if (allNs.isEmpty()) {
                        item { EmptySectionHint(if (settings == null) "尚未加载服务端配置描述" else "无匹配的配置命名空间") }
                    }
                    items(allNs, key = { "ns-all#${it.ns}" }) { ns ->
                        SchemaNamespaceCard(
                            ns = ns,
                            writable = writable,
                            credentials = dsh.credentials,
                            defaultExpanded = allNs.size <= 3,
                            onMutate = onMutateSetting,
                            onEditText = { f, cur -> editingTextField = Triple(ns, f, cur) },
                            onEditCredential = { editingCredRef = it },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SchemaNamespaceCard(
    ns: DshSettingsSnapshot.Namespace,
    writable: Boolean,
    credentials: Map<String, LiveSession.CredentialStatus>,
    defaultExpanded: Boolean = true,
    onMutate: (ns: String, path: List<String>, value: JsonElement?, unset: Boolean) -> Unit,
    onEditText: (SchemaField, String) -> Unit,
    onEditCredential: (String) -> Unit,
) {
    var expanded by remember(ns.ns) { mutableStateOf(defaultExpanded) }
    val nestedExpanded = remember(ns.ns) { mutableStateMapOf<String, Boolean>() }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = SurfaceWhite,
        border = BorderStroke(1.dp, BorderLight.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded },
            ) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(ns.displayName, fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold, color = TextWhite)
                        if (ns.user != null && ns.user.isNotEmpty()) {
                            Text(
                                "已自定义",
                                fontSize = 10.5.sp,
                                color = LinkBlue,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(LinkBlue.copy(alpha = 0.1f))
                                    .padding(horizontal = 5.dp, vertical = 1.dp),
                            )
                        }
                    }
                    Text("${ns.ns} · r${ns.revision}", fontSize = 11.5.sp, color = TextGray, fontFamily = FontFamily.Monospace)
                }
                Icon(
                    imageVector = if (expanded) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = TextGray,
                )
            }

            if (expanded) {
                Spacer(Modifier.height(10.dp))
                val fields = ns.rootSchema?.children.orEmpty()
                if (fields.isEmpty() && ns.value.isEmpty() && ns.secrets.isEmpty()) {
                    Text("无已配置字段", fontSize = 12.5.sp, color = TextGray)
                } else if (fields.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        fields.values.forEach { field ->
                            RenderSchemaField(
                                ns = ns,
                                field = field,
                                valueEl = ns.value[field.key],
                                userEl = ns.user?.get(field.key),
                                writable = writable,
                                credentials = credentials,
                                nestedExpanded = nestedExpanded,
                                onMutate = onMutate,
                                onEditText = onEditText,
                                onEditCredential = onEditCredential,
                            )
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        ns.value.entries.forEach { (k, v) ->
                            val isOverridden = ns.user?.containsKey(k) == true
                            InfoKVRow(if (isOverridden) "$k *" else k, DshSettingsSnapshot.scalar(v) ?: "—")
                        }
                    }
                }

                // 密钥槽位单独摘要（从不传输明文）
                if (ns.secrets.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    HorizontalDivider(color = BorderLight.copy(alpha = 0.5f))
                    Spacer(Modifier.height(6.dp))
                    ns.secrets.forEach { slot ->
                        val p = slot.path.joinToString(".")
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Filled.Key, contentDescription = null, tint = if (slot.set) Color(0xFF10B981) else TextGray, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(p, fontSize = 12.5.sp, color = TextWhite, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                            Text(
                                text = if (slot.set) "已配置" else "未配置",
                                fontSize = 12.sp,
                                color = if (slot.set) Color(0xFF10B981) else TextGray,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RenderSchemaField(
    ns: DshSettingsSnapshot.Namespace,
    field: SchemaField,
    valueEl: JsonElement?,
    userEl: JsonElement?,
    writable: Boolean,
    credentials: Map<String, LiveSession.CredentialStatus>,
    nestedExpanded: MutableMap<String, Boolean>,
    onMutate: (ns: String, path: List<String>, value: JsonElement?, unset: Boolean) -> Unit,
    onEditText: (SchemaField, String) -> Unit,
    onEditCredential: (String) -> Unit,
) {
    val overridden = userEl != null
    val rawValStr = (valueEl as? JsonPrimitive)?.content ?: ""

    // 若字段为 Env 引用名且凭据库里有记录，展示凭据管理入口
    val credStatus = if (rawValStr.isNotBlank()) credentials[rawValStr] else null

    if (field.type == "object" && field.children.isNotEmpty()) {
        val objVal = valueEl as? JsonObject
        val objUser = userEl as? JsonObject
        val pathKey = field.path.joinToString(".")
        val isOpen = nestedExpanded[pathKey] ?: true
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0xFFF7F8FA))
                .padding(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().clickable { nestedExpanded[pathKey] = !isOpen },
            ) {
                Text(field.key, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = TextWhite, modifier = Modifier.weight(1f))
                if (field.description.isNotBlank()) {
                    Text(field.description, fontSize = 11.sp, color = TextGray, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Icon(
                    if (isOpen) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = TextGray,
                    modifier = Modifier.size(16.dp),
                )
            }
            if (isOpen) {
                Spacer(Modifier.height(6.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    field.children.values.forEach { child ->
                        RenderSchemaField(
                            ns = ns,
                            field = child,
                            valueEl = objVal?.get(child.key),
                            userEl = objUser?.get(child.key),
                            writable = writable,
                            credentials = credentials,
                            nestedExpanded = nestedExpanded,
                            onMutate = onMutate,
                            onEditText = onEditText,
                            onEditCredential = onEditCredential,
                        )
                    }
                }
            }
        }
        return
    }

    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(field.key, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = TextWhite)
                    if (overridden) {
                        Box(Modifier.size(6.dp).clip(CircleShape).background(LinkBlue))
                    }
                    if (field.experimental) {
                        Text("实验性", fontSize = 10.sp, color = Color(0xFFD97706))
                    }
                }
                if (field.description.isNotBlank()) {
                    Text(field.description, fontSize = 11.5.sp, color = TextGray, lineHeight = 16.sp)
                }
            }
            if (overridden && writable) {
                IconButton(
                    onClick = { onMutate(ns.ns, field.path, null, true) },
                    modifier = Modifier.size(30.dp),
                ) {
                    Icon(Icons.Filled.RestartAlt, contentDescription = "恢复默认", tint = LinkBlue, modifier = Modifier.size(17.dp))
                }
            }

            when (field.type) {
                "boolean" -> {
                    val checked = (valueEl as? JsonPrimitive)?.booleanOrNull ?: false
                    Switch(
                        checked = checked,
                        enabled = writable,
                        onCheckedChange = { v -> onMutate(ns.ns, field.path, JsonPrimitive(v), false) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = LinkBlue,
                            uncheckedThumbColor = Color.White,
                            uncheckedTrackColor = Color(0xFFD1D5DB),
                        ),
                    )
                }
                else -> Unit
            }
        }

        if (field.type == "union" && field.enumOptions.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            ) {
                field.enumOptions.forEach { opt ->
                    val selected = rawValStr == opt
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (selected) LinkBlue.copy(alpha = 0.14f) else Color(0xFFF3F5F8),
                        border = BorderStroke(1.dp, if (selected) LinkBlue else BorderLight),
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(enabled = writable) {
                                onMutate(ns.ns, field.path, JsonPrimitive(opt), false)
                            },
                    ) {
                        Text(
                            text = opt,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (selected) LinkBlue else TextWhite,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }
            }
        } else if (field.type != "boolean") {
            val preview = when {
                field.isSecret -> if (ns.secrets.any { it.path == field.path && it.set }) "••••••（已保存）" else "未配置"
                valueEl != null -> DshSettingsSnapshot.scalar(valueEl) ?: "—"
                field.defaultValue != null -> "默认：${DshSettingsSnapshot.scalar(field.defaultValue) ?: "—"}"
                else -> "—"
            }
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = preview,
                    fontSize = 12.5.sp,
                    color = if (field.isSecret) TextGray else TextWhite,
                    fontFamily = if (field.type == "number" || field.type == "integer") FontFamily.Monospace else FontFamily.Default,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (writable && field.type in setOf("string", "number", "integer") && !field.isSecret) {
                    IconButton(
                        onClick = { onEditText(field, rawValStr) },
                        modifier = Modifier.size(30.dp),
                    ) {
                        Icon(Icons.Filled.Edit, contentDescription = "修改", tint = LinkBlue, modifier = Modifier.size(16.dp))
                    }
                }
                if (credStatus != null || field.key.equals("apiKeyEnv", ignoreCase = true) && rawValStr.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (credStatus?.configured == true) Color(0xFF10B981).copy(alpha = 0.12f) else LinkBlue.copy(alpha = 0.1f),
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onEditCredential(rawValStr) },
                    ) {
                        Text(
                            text = if (credStatus?.configured == true) "凭据已存 · 管理" else "设置凭据",
                            fontSize = 11.sp,
                            color = if (credStatus?.configured == true) Color(0xFF047857) else LinkBlue,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsCard(
    title: String,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = SurfaceWhite,
        border = BorderStroke(1.dp, BorderLight.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(title, fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold, color = TextWhite)
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
private fun SettingSegmentRow(
    title: String,
    subtitle: String,
    options: List<Pair<String, String>>,
    selectedId: String,
    enabled: Boolean,
    onSelect: (String) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = TextWhite)
        Text(subtitle, fontSize = 12.sp, color = TextGray, lineHeight = 17.sp)
        Spacer(Modifier.height(8.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            options.forEach { (id, label) ->
                val selected = selectedId == id
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (selected) LinkBlue.copy(alpha = 0.14f) else Color(0xFFF3F5F8),
                    border = BorderStroke(1.dp, if (selected) LinkBlue else BorderLight),
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(enabled = enabled) { onSelect(id) },
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 9.dp)) {
                        Text(
                            text = label,
                            fontSize = 13.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (selected) LinkBlue else TextWhite,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingChipPickerRow(
    title: String,
    subtitle: String,
    options: List<Pair<String, String>>,
    selectedId: String,
    enabled: Boolean,
    onSelect: (String) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = TextWhite)
        Text(subtitle, fontSize = 12.sp, color = TextGray, lineHeight = 17.sp)
        Spacer(Modifier.height(8.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        ) {
            options.forEach { (id, label) ->
                val selected = selectedId == id
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (selected) LinkBlue.copy(alpha = 0.14f) else Color(0xFFF3F5F8),
                    border = BorderStroke(1.dp, if (selected) LinkBlue else BorderLight),
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(enabled = enabled) { onSelect(id) },
                ) {
                    Text(
                        text = label,
                        fontSize = 12.5.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) LinkBlue else TextWhite,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun InfoKVRow(label: String, value: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
    ) {
        Text(label, fontSize = 13.sp, color = TextGray, modifier = Modifier.width(120.dp))
        Text(value, fontSize = 13.sp, color = TextWhite, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun EmptySectionHint(text: String) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = SurfaceWhite,
        border = BorderStroke(1.dp, BorderLight.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(text, fontSize = 13.sp, color = TextGray, modifier = Modifier.padding(16.dp))
    }
}

@Composable
private fun FieldEditDialog(
    title: String,
    description: String,
    initialValue: String,
    numeric: Boolean,
    isSecret: Boolean,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember(title, initialValue) { mutableStateOf(initialValue) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SurfaceWhite,
        titleContentColor = TextWhite,
        textContentColor = TextWhite,
        title = { Text("修改 $title", color = TextWhite, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Column {
                if (description.isNotBlank()) {
                    Text(description, fontSize = 12.5.sp, color = TextGray)
                    Spacer(Modifier.height(8.dp))
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { if (!numeric || it.isEmpty() || it.matches(Regex("^-?\\d*(\\.\\d*)?$"))) text = it },
                    singleLine = true,
                    visualTransformation = if (isSecret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(text) },
                colors = ButtonDefaults.buttonColors(containerColor = LinkBlue),
            ) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = TextGray) }
        },
    )
}

@Composable
private fun CredentialEditDialog(
    ref: String,
    status: LiveSession.CredentialStatus?,
    onSave: (String) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    var secret by remember(ref) { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SurfaceWhite,
        titleContentColor = TextWhite,
        textContentColor = TextWhite,
        title = { Text("凭据管理 · $ref", color = TextWhite, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = if (status?.configured == true) {
                        "当前已配置（${status.source.ifBlank { "local" }}）${if (status.masked.isNotBlank()) "：${status.masked}" else ""}"
                    } else "当前未保存服务端凭据值",
                    fontSize = 12.5.sp,
                    color = TextGray,
                )
                OutlinedTextField(
                    value = secret,
                    onValueChange = { secret = it },
                    placeholder = { Text("输入新的 API Key（单向加密发送）") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { if (secret.isNotBlank()) onSave(secret) },
                enabled = secret.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = LinkBlue),
            ) { Text("保存") }
        },
        dismissButton = {
            Row {
                if (status?.configured == true && status.writable) {
                    TextButton(onClick = onClear) { Text("清除", color = Color(0xFFDC2626)) }
                }
                TextButton(onClick = onDismiss) { Text("关闭", color = TextGray) }
            }
        },
    )
}
