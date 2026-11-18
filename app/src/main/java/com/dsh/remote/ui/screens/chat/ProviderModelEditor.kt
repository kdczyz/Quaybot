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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dsh.remote.gateway.DshSettingsSnapshot
import com.dsh.remote.gateway.LiveSession
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.abs
import kotlin.math.roundToLong

private val CAPACITY_REGEX = Regex("""^(\d+(?:\.\d+)?)([km])?$""", RegexOption.IGNORE_CASE)
private const val SCALE_K = 1_000L
private const val SCALE_M = 1_000_000L

/**
 * 解析容量文本（支持纯数字以及 K / M 十进制后缀，对齐 `DeepSeekModelsEditor.parseCapacity`）：
 * - 空串返回 `null`（表示未自定义/继承默认）
 * - 非法格式或非正整数返回 `-1L`
 */
internal fun parseCapacityText(raw: String): Long? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    val match = CAPACITY_REGEX.matchEntire(trimmed) ?: return -1L
    val num = match.groupValues[1].toDoubleOrNull() ?: return -1L
    val suffix = match.groupValues[2].lowercase()
    val scale = when (suffix) {
        "k" -> SCALE_K.toDouble()
        "m" -> SCALE_M.toDouble()
        else -> 1.0
    }
    val scaled = num * scale
    val rounded = scaled.roundToLong()
    if (abs(scaled - rounded) >= 1e-6 || rounded <= 0L) return -1L
    return rounded
}

/** 格式化已存容量数字为紧凑 K/M 或整数文本（如 `256000 -> "256K"`, `1000000 -> "1M"`, `1048576 -> "1048576"`）。 */
internal fun formatCapacityText(value: Long?): String {
    if (value == null || value <= 0L) return ""
    if (value % SCALE_M == 0L) return "${value / SCALE_M}M"
    if (value % SCALE_K == 0L) return "${value / SCALE_K}K"
    return value.toString()
}

internal data class ModelDraftRow(
    val key: Int,
    val id: String = "",
    val name: String = "",
    val contextText: String = "",
    val maxTokensText: String = "",
    val supportsText: Boolean = true,
    val supportsImage: Boolean = false,
    val reasoningEnabled: Boolean = false,
    val reasoningEfforts: List<Pair<String, String>> = listOf("off" to "", "low" to "low", "medium" to "medium", "high" to "high"),
    val extraFields: Map<String, JsonElement> = emptyMap(),
)

private val MANAGED_MODEL_KEYS = setOf(
    "id", "name", "contextWindow", "maxTokens", "inputModalities", "input", "reasoningEfforts",
)

internal fun parseModelDraftsFromJson(
    arr: JsonArray?,
    isDeepSeek: Boolean,
    seedKeyStart: Int = 1,
): List<ModelDraftRow> {
    if (arr == null) return emptyList()
    val inputKey = if (isDeepSeek) "inputModalities" else "input"
    var nextKey = seedKeyStart
    return arr.mapNotNull { el ->
        val obj = el as? JsonObject ?: return@mapNotNull null
        val id = (obj["id"] as? JsonPrimitive)?.content.orEmpty()
        val name = (obj["name"] as? JsonPrimitive)?.content.orEmpty()
        val ctx = (obj["contextWindow"] as? JsonPrimitive)?.content?.toDoubleOrNull()?.toLong()
        val maxTok = (obj["maxTokens"] as? JsonPrimitive)?.content?.toDoubleOrNull()?.toLong()
        val mods = (obj[inputKey] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.content }
            ?.toSet()
            .orEmpty()
        val hasText = if (mods.isEmpty()) true else "text" in mods
        val hasImg = "image" in mods

        val reObj = obj["reasoningEfforts"] as? JsonObject
        val effortsList = if (reObj != null) {
            reObj.entries.map { (lvl, v) ->
                val wire = if (v is JsonNull) "" else (v as? JsonPrimitive)?.content.orEmpty()
                lvl to wire
            }
        } else {
            listOf("off" to "", "low" to "low", "medium" to "medium", "high" to "high")
        }

        val extras = obj.filterKeys { it !in MANAGED_MODEL_KEYS }
        ModelDraftRow(
            key = nextKey++,
            id = id,
            name = name,
            contextText = if (ctx != null && ctx > 0L) ctx.toString() else "",
            maxTokensText = formatCapacityText(maxTok),
            supportsText = hasText,
            supportsImage = hasImg,
            reasoningEnabled = reObj != null,
            reasoningEfforts = effortsList,
            extraFields = extras,
        )
    }
}

internal fun serializeModelDrafts(
    rows: List<ModelDraftRow>,
    isDeepSeek: Boolean,
): JsonArray {
    val inputKey = if (isDeepSeek) "inputModalities" else "input"
    return buildJsonArray {
        for (row in rows) {
            val trimmedId = row.id.trim()
            if (trimmedId.isEmpty()) continue
            add(
                buildJsonObject {
                    for ((k, v) in row.extraFields) {
                        if (k !in MANAGED_MODEL_KEYS) put(k, v)
                    }
                    put("id", JsonPrimitive(trimmedId))
                    val trimmedName = row.name.trim()
                    if (trimmedName.isNotEmpty()) put("name", JsonPrimitive(trimmedName))

                    val ctx = parseCapacityText(row.contextText)
                    if (ctx != null && ctx > 0L) put("contextWindow", JsonPrimitive(ctx))

                    val maxTok = parseCapacityText(row.maxTokensText)
                    if (maxTok != null && maxTok > 0L) put("maxTokens", JsonPrimitive(maxTok))

                    val mods = buildList {
                        if (row.supportsText) add("text")
                        if (row.supportsImage) add("image")
                    }.ifEmpty { listOf("text") }
                    put(inputKey, buildJsonArray { mods.forEach { add(JsonPrimitive(it)) } })

                    if (!isDeepSeek && row.reasoningEnabled && row.reasoningEfforts.isNotEmpty()) {
                        put(
                            "reasoningEfforts",
                            buildJsonObject {
                                row.reasoningEfforts.forEach { (lvl, wire) ->
                                    if (lvl == "off" && wire.isBlank()) {
                                        put(lvl, JsonNull)
                                    } else {
                                        put(lvl, JsonPrimitive(wire.ifBlank { lvl }))
                                    }
                                }
                            },
                        )
                    }
                },
            )
        }
    }
}

internal fun validateModelDrafts(rows: List<ModelDraftRow>): String? {
    val seen = HashSet<String>()
    for ((idx, row) in rows.withIndex()) {
        val pos = idx + 1
        val id = row.id.trim()
        if (id.isEmpty()) return "第 $pos 个模型的模型 ID 不能为空"
        if (!seen.add(id)) return "模型 ID「$id」存在重复"
        val ctx = parseCapacityText(row.contextText)
        if (ctx != null && ctx <= 0L) return "第 $pos 个模型的上下文窗口格式无效（如 1048576、256K 或 1M）"
        val maxTok = parseCapacityText(row.maxTokensText)
        if (maxTok != null && maxTok <= 0L) return "第 $pos 个模型的最大输出 token 数格式无效（如 8192 或 256K）"
    }
    return null
}

/**
 * 合并上游发现的模型候选项到本地草稿列表（对齐官方 `ModelListEditor.adoptPicked`）：
 * - 已存在于草稿且本次仍被勾选的行：保持用户手调好的参数不动
 * - 已存在且出现在候选中、本次被取消勾选的行：移除
 * - 新增勾选的候选项：带入披露的 `name`/`contextWindow`/`maxTokens`/`inputModalities`
 */
internal fun mergeDiscoveredCandidates(
    currentRows: List<ModelDraftRow>,
    candidates: List<LiveSession.DiscoveredModel>,
    selectedIds: Set<String>,
    seedKeyStart: Int = 1000,
): List<ModelDraftRow> {
    val listedIds = candidates.mapTo(HashSet()) { it.id }
    val kept = currentRows.filter { row ->
        val id = row.id.trim()
        id.isEmpty() || id !in listedIds || id in selectedIds
    }
    val keptIds = kept.mapTo(HashSet()) { it.id.trim() }
    var nextKey = (currentRows.maxOfOrNull { it.key } ?: seedKeyStart) + 1
    val added = candidates
        .filter { it.id in selectedIds && it.id !in keptIds }
        .map { cand ->
            val mods = cand.inputModalities.orEmpty()
            ModelDraftRow(
                key = nextKey++,
                id = cand.id,
                name = cand.name,
                contextText = cand.contextWindow?.takeIf { it > 0L }?.toString() ?: "",
                maxTokensText = formatCapacityText(cand.maxTokens),
                supportsText = mods.isEmpty() || "text" in mods,
                supportsImage = "image" in mods,
            )
        }
    return kept + added
}

internal fun resolveJsonObject(root: JsonObject?, path: List<String>): JsonObject? {
    var cur: JsonElement? = root
    for (seg in path) cur = (cur as? JsonObject)?.get(seg)
    return cur as? JsonObject
}

private fun protocolDisplayLabel(proto: String): String = when (proto) {
    "openai-completions" -> "OpenAI 对话接口"
    "openai-responses" -> "OpenAI 响应接口"
    "anthropic-messages" -> "Anthropic 消息接口"
    "google-generative-ai" -> "Gemini API"
    else -> proto.ifBlank { "默认协议" }
}

private val REASONING_LEVEL_OPTIONS = listOf(
    "off" to "关闭",
    "minimal" to "极简",
    "low" to "低",
    "medium" to "中",
    "high" to "高",
)

@Composable
internal fun ProviderEditorPage(
    provider: AddedProviderCardModel,
    dsh: DshSettingsUiState,
    embedded: Boolean = false,
    onDiscoverModels: suspend (settingsNs: String, provider: String?, baseUrl: String?, api: String?, apiKey: String?) -> Result<List<LiveSession.DiscoveredModel>>,
    onSave: (
        apiKey: String,
        clearKey: Boolean,
        baseUrl: String,
        displayName: String?,
        protocol: String?,
        modelsArray: JsonArray?,
        resetModels: Boolean,
        deepSeekThinkingEnabled: Boolean?,
        deepSeekEffort: String?,
    ) -> Unit,
    onRemove: () -> Unit,
    onBack: () -> Unit,
) {
    val nsEntry = dsh.settings?.find(provider.settingsNs)
    val userProfile = resolveJsonObject(nsEntry?.user, provider.settingsPath)
    val valProfile = resolveJsonObject(nsEntry?.value, provider.settingsPath)
    val credStatus = dsh.credentials[provider.credRef]
    val isDeepSeek = provider.settingsNs == "llm-deepseek"
    val isDeclaredCustom = !isDeepSeek && (
        dsh.providerDirectory.firstOrNull { it.provider == provider.provider }?.declared == true ||
            provider.settingsPath.firstOrNull() == "providers" && (valProfile?.get("api") != null)
        )

    var apiKey by remember(provider.provider) { mutableStateOf("") }
    var revealKey by remember(provider.provider) { mutableStateOf(false) }
    var baseUrl by remember(provider.provider) { mutableStateOf(provider.baseUrl) }
    var displayName by remember(provider.provider) {
        mutableStateOf((valProfile?.get("displayName") as? JsonPrimitive)?.content ?: provider.displayName)
    }
    var protocol by remember(provider.provider) {
        mutableStateOf((valProfile?.get("api") as? JsonPrimitive)?.content ?: "openai-completions")
    }
    var dsThinkingEnabled by remember(provider.provider) {
        val t = (valProfile?.get("thinking") as? JsonPrimitive)?.content
        mutableStateOf(t != "disabled")
    }
    var dsEffort by remember(provider.provider) {
        mutableStateOf((valProfile?.get("reasoningEffort") as? JsonPrimitive)?.content ?: "high")
    }

    val initialUserModels = userProfile?.get("models") as? JsonArray
    val initialEffectiveModels = valProfile?.get("models") as? JsonArray
    val modelsOverriddenInitially = initialUserModels != null

    val modelRows = remember(provider.provider) {
        mutableStateListOf<ModelDraftRow>().apply {
            addAll(parseModelDraftsFromJson(initialUserModels ?: initialEffectiveModels, isDeepSeek))
        }
    }
    var modelsTouched by remember(provider.provider) { mutableStateOf(false) }
    var resetModelsRequested by remember(provider.provider) { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }

    // 针对尚未自定义 models 的适配器，按需静默拉取适配器内置模型列表以便用户直接查看和点开编辑
    LaunchedEffect(provider.provider) {
        if (modelRows.isEmpty() && dsh.connected && provider.settingsNs.isNotBlank()) {
            onDiscoverModels(provider.settingsNs, provider.provider, baseUrl.ifBlank { null }, null, null)
                .onSuccess { list ->
                    if (modelRows.isEmpty() && list.isNotEmpty() && !modelsTouched) {
                        var nextKey = 1
                        modelRows.addAll(
                            list.map { m ->
                                val mods = m.inputModalities.orEmpty()
                                ModelDraftRow(
                                    key = nextKey++,
                                    id = m.id,
                                    name = m.name,
                                    contextText = m.contextWindow?.toString() ?: "",
                                    maxTokensText = formatCapacityText(m.maxTokens),
                                    supportsText = mods.isEmpty() || "text" in mods,
                                    supportsImage = "image" in mods,
                                )
                            },
                        )
                    }
                }
        }
    }

    val scope = rememberCoroutineScope()
    var discovering by remember { mutableStateOf(false) }
    var discoverError by remember { mutableStateOf<String?>(null) }
    var discoveredCandidates by remember { mutableStateOf<List<LiveSession.DiscoveredModel>?>(null) }

    discoveredCandidates?.let { candidates ->
        DiscoverModelsPickerDialog(
            candidates = candidates,
            existingRows = modelRows,
            onConfirm = { selectedIds ->
                val merged = mergeDiscoveredCandidates(modelRows.toList(), candidates, selectedIds)
                modelRows.clear()
                modelRows.addAll(merged)
                modelsTouched = true
                resetModelsRequested = false
                discoveredCandidates = null
            },
            onDismiss = { discoveredCandidates = null },
        )
    }

    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            containerColor = SurfaceWhite,
            titleContentColor = TextWhite,
            textContentColor = TextWhite,
            title = { Text("删除 ${provider.displayName}？", color = TextWhite) },
            text = { Text("删除后将移除该提供商的自定义配置与模型列表。", color = TextGray, fontSize = 13.5.sp) },
            confirmButton = {
                TextButton(onClick = { confirmRemove = false; onRemove() }) {
                    Text("确认删除", color = Color(0xFFDC2626))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmRemove = false }) { Text("取消", color = LinkBlue) }
            },
        )
    }

    val validationError = remember(modelRows.toList(), modelsTouched) {
        if (modelsTouched) validateModelDrafts(modelRows) else null
    }

    Column(
        modifier = if (embedded) {
            Modifier
                .fillMaxSize()
                .imePadding()
        } else {
            Modifier
                .fillMaxSize()
                .background(BgBlack)
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        },
    ) {
        // 顶栏
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = SurfaceWhite,
                border = BorderStroke(1.dp, BorderLight.copy(alpha = 0.85f)),
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onBack),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = TextWhite, modifier = Modifier.size(20.dp))
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("编辑 ${provider.displayName}", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = TextWhite, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    text = if (provider.keyConfigured || credStatus?.configured == true) "密钥已就绪" else "未配置密钥",
                    fontSize = 12.sp,
                    color = if (provider.keyConfigured || credStatus?.configured == true) Color(0xFF22C55E) else Color(0xFFF59E0B),
                )
            }
            Button(
                onClick = {
                    val modelsArr = if (modelsTouched && !resetModelsRequested) {
                        serializeModelDrafts(modelRows, isDeepSeek)
                    } else null
                    onSave(
                        apiKey,
                        false,
                        baseUrl,
                        if (isDeclaredCustom) displayName else null,
                        if (isDeclaredCustom) protocol else null,
                        modelsArr,
                        resetModelsRequested,
                        if (isDeepSeek) dsThinkingEnabled else null,
                        if (isDeepSeek) dsEffort else null,
                    )
                },
                enabled = validationError == null && !discovering,
                colors = ButtonDefaults.buttonColors(containerColor = LinkBlue),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text("保存", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 1. 认证与接口连接卡片
            SettingsCard {
                Text("接口与密钥", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextWhite)
                Spacer(Modifier.height(10.dp))

                if (isDeclaredCustom) {
                    OutlinedTextField(
                        value = displayName,
                        onValueChange = { displayName = it },
                        label = { Text("显示名称") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(10.dp))
                    Text("接口协议", fontSize = 12.5.sp, color = TextGray)
                    Spacer(Modifier.height(6.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    ) {
                        listOf("openai-completions", "openai-responses", "anthropic-messages", "google-generative-ai").forEach { proto ->
                            val sel = protocol == proto
                            Surface(
                                shape = RoundedCornerShape(9.dp),
                                color = if (sel) LinkBlue.copy(alpha = 0.14f) else ChipBg,
                                border = BorderStroke(1.dp, if (sel) LinkBlue else BorderLight),
                                modifier = Modifier.clip(RoundedCornerShape(9.dp)).clickable { protocol = proto },
                            ) {
                                Text(
                                    protocolDisplayLabel(proto),
                                    fontSize = 12.sp,
                                    color = if (sel) LinkBlue else TextWhite,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                }

                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text("API 密钥") },
                    placeholder = {
                        Text(
                            if (provider.keyConfigured || credStatus?.configured == true) {
                                val mask = credStatus?.masked?.takeIf { it.isNotBlank() }?.let { "（$it）" } ?: ""
                                "留空保持现有密钥不变$mask"
                            } else "输入 API 密钥",
                        )
                    },
                    singleLine = true,
                    visualTransformation = if (revealKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        TextButton(onClick = { revealKey = !revealKey }) {
                            Text(if (revealKey) "隐藏" else "显示", fontSize = 12.sp, color = LinkBlue)
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )

                if (provider.settingsNs.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = baseUrl,
                        onValueChange = { baseUrl = it },
                        label = { Text("接口地址（可选）") },
                        placeholder = { Text(provider.defaultBaseUrl.ifBlank { "留空使用默认接口地址" }) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (credStatus?.configured == true && credStatus.writable) {
                    Spacer(Modifier.height(6.dp))
                    TextButton(
                        onClick = {
                            onSave("", true, baseUrl, null, null, null, false, null, null)
                        },
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        Text("清除已保存密钥", color = Color(0xFFDC2626), fontSize = 13.sp)
                    }
                }
            }

            // 2. DeepSeek 默认思考与推理开关卡片
            if (isDeepSeek) {
                SettingsCard {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.weight(1f)) {
                            Text("思考模式", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = TextWhite)
                            Text("允许对话中开启模型深度思考推演", fontSize = 12.sp, color = TextGray)
                        }
                        Switch(
                            checked = dsThinkingEnabled,
                            onCheckedChange = { dsThinkingEnabled = it },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = LinkBlue),
                        )
                    }
                    if (dsThinkingEnabled) {
                        Spacer(Modifier.height(10.dp))
                        Text("默认推理强度", fontSize = 13.sp, color = TextGray)
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            listOf("off" to "关闭", "low" to "低", "high" to "高", "max" to "极高").forEach { (id, label) ->
                                val sel = dsEffort == id
                                Surface(
                                    shape = RoundedCornerShape(9.dp),
                                    color = if (sel) LinkBlue.copy(alpha = 0.14f) else ChipBg,
                                    border = BorderStroke(1.dp, if (sel) LinkBlue else BorderLight),
                                    modifier = Modifier.weight(1f).clip(RoundedCornerShape(9.dp)).clickable { dsEffort = id },
                                ) {
                                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 8.dp)) {
                                        Text(label, fontSize = 13.sp, fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal, color = if (sel) LinkBlue else TextWhite)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 3. 模型目录卡片（对齐用户截图样式：ID/显示名称/上下文窗口/最大输出 token/输入类型/推理等级/排序/删除 + 获取可用模型 + 添加模型）
            if (provider.settingsNs.isNotBlank()) {
                ModelCatalogSection(
                    rows = modelRows,
                    isDeepSeek = isDeepSeek,
                    allowPerModelReasoning = !isDeepSeek,
                    overridden = (modelsOverriddenInitially || modelsTouched) && !resetModelsRequested,
                    discovering = discovering,
                    discoverError = discoverError,
                    validationError = validationError,
                    canFetchUpstream = dsh.connected && (isDeepSeek || provider.provider.isNotBlank() || baseUrl.isNotBlank()),
                    onFetchUpstream = {
                        scope.launch {
                            discovering = true
                            discoverError = null
                            onDiscoverModels(
                                provider.settingsNs,
                                provider.provider.ifBlank { null },
                                baseUrl.ifBlank { null },
                                if (isDeclaredCustom) protocol else null,
                                apiKey.trim().ifBlank { null },
                            ).onSuccess { list ->
                                if (list.isEmpty()) {
                                    discoverError = "该提供商未返回任何可用模型，请手动添加"
                                } else {
                                    discoveredCandidates = list
                                }
                            }.onFailure { err ->
                                discoverError = "获取失败：${err.message ?: "请检查地址与密钥"}"
                            }
                            discovering = false
                        }
                    },
                    onResetDefaults = {
                        resetModelsRequested = true
                        modelsTouched = false
                        val fallback = initialEffectiveModels
                        modelRows.clear()
                        modelRows.addAll(parseModelDraftsFromJson(fallback, isDeepSeek))
                    },
                    onChanged = {
                        modelsTouched = true
                        resetModelsRequested = false
                    },
                )
            }

            if (provider.removable) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0xFFDC2626).copy(alpha = 0.08f),
                    border = BorderStroke(1.dp, Color(0xFFDC2626).copy(alpha = 0.28f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { confirmRemove = true },
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 13.dp)) {
                        Text("删除该模型提供商", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = Color(0xFFEF4444))
                    }
                }
            }
            Spacer(Modifier.height(if (embedded) 94.dp else 24.dp))
        }
    }
}

@Composable
internal fun AddProviderPage(
    catalogOptions: List<LiveSession.ProviderDirectoryItem>,
    connected: Boolean,
    embedded: Boolean = false,
    onDiscoverModels: suspend (settingsNs: String, provider: String?, baseUrl: String?, api: String?, apiKey: String?) -> Result<List<LiveSession.DiscoveredModel>>,
    onAddCatalog: (
        item: LiveSession.ProviderDirectoryItem,
        apiKey: String,
        baseUrl: String,
        modelsArray: JsonArray?,
    ) -> Unit,
    onAddCustom: (
        displayName: String,
        protocol: String,
        baseUrl: String,
        apiKey: String,
        modelsArray: JsonArray,
    ) -> Unit,
    onBack: () -> Unit,
) {
    var isCustomMode by remember(catalogOptions) { mutableStateOf(catalogOptions.isEmpty()) }
    var selectedCatalog by remember(catalogOptions) { mutableStateOf(catalogOptions.firstOrNull()) }
    var catalogKey by remember { mutableStateOf("") }
    var catalogUrl by remember { mutableStateOf("") }

    var customName by remember { mutableStateOf("") }
    var customProtocol by remember { mutableStateOf("openai-completions") }
    var customBaseUrl by remember { mutableStateOf("") }
    var customKey by remember { mutableStateOf("") }

    val customRows = remember {
        mutableStateListOf(
            ModelDraftRow(
                key = 1,
                id = "",
                name = "",
                supportsText = true,
                supportsImage = false,
            ),
        )
    }
    val catalogRows = remember { mutableStateListOf<ModelDraftRow>() }
    var catalogModelsEdited by remember { mutableStateOf(false) }

    val activeRows = if (isCustomMode) customRows else catalogRows
    val scope = rememberCoroutineScope()
    var discovering by remember { mutableStateOf(false) }
    var discoverError by remember { mutableStateOf<String?>(null) }
    var discoveredCandidates by remember { mutableStateOf<List<LiveSession.DiscoveredModel>?>(null) }

    // 切换内置提供商时自动带出其内置目录（只在不冲突时预填）
    LaunchedEffect(selectedCatalog?.provider, isCustomMode) {
        if (!isCustomMode && selectedCatalog != null && !catalogModelsEdited && connected) {
            val cat = selectedCatalog!!
            onDiscoverModels(cat.settingsNs, cat.provider, null, null, null)
                .onSuccess { list ->
                    if (!catalogModelsEdited && list.isNotEmpty()) {
                        catalogRows.clear()
                        var nextKey = 1
                        catalogRows.addAll(
                            list.take(12).map { m ->
                                val mods = m.inputModalities.orEmpty()
                                ModelDraftRow(
                                    key = nextKey++,
                                    id = m.id,
                                    name = m.name,
                                    contextText = m.contextWindow?.toString() ?: "",
                                    maxTokensText = formatCapacityText(m.maxTokens),
                                    supportsText = mods.isEmpty() || "text" in mods,
                                    supportsImage = "image" in mods,
                                )
                            },
                        )
                    }
                }
        }
    }

    discoveredCandidates?.let { candidates ->
        DiscoverModelsPickerDialog(
            candidates = candidates,
            existingRows = activeRows,
            onConfirm = { selectedIds ->
                val merged = mergeDiscoveredCandidates(activeRows.toList(), candidates, selectedIds)
                activeRows.clear()
                activeRows.addAll(merged)
                if (!isCustomMode) catalogModelsEdited = true
                discoveredCandidates = null
            },
            onDismiss = { discoveredCandidates = null },
        )
    }

    val customValidErr = if (isCustomMode) validateModelDrafts(customRows) else null
    val canSave = if (!isCustomMode) {
        selectedCatalog != null && catalogKey.isNotBlank() && (!catalogModelsEdited || validateModelDrafts(catalogRows) == null)
    } else {
        customBaseUrl.isNotBlank() && customRows.any { it.id.isNotBlank() } && customValidErr == null
    }

    Column(
        modifier = if (embedded) {
            Modifier
                .fillMaxSize()
                .imePadding()
        } else {
            Modifier
                .fillMaxSize()
                .background(BgBlack)
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        },
    ) {
        // 顶栏
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = SurfaceWhite,
                border = BorderStroke(1.dp, BorderLight.copy(alpha = 0.85f)),
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onBack),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = TextWhite, modifier = Modifier.size(20.dp))
                }
            }
            Spacer(Modifier.width(12.dp))
            Text("添加模型提供商", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = TextWhite, modifier = Modifier.weight(1f))
            Button(
                onClick = {
                    val cat = selectedCatalog
                    if (!isCustomMode && cat != null) {
                        val arr = if (catalogModelsEdited) serializeModelDrafts(catalogRows, cat.settingsNs == "llm-deepseek") else null
                        onAddCatalog(cat, catalogKey, catalogUrl, arr)
                    } else {
                        val arr = serializeModelDrafts(customRows, isDeepSeek = false)
                        onAddCustom(customName.ifBlank { "自定义模型" }, customProtocol, customBaseUrl, customKey, arr)
                    }
                },
                enabled = canSave && !discovering,
                colors = ButtonDefaults.buttonColors(containerColor = LinkBlue),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text("创建并保存", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 方式切换
            SettingsCard {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    if (catalogOptions.isNotEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (!isCustomMode) LinkBlue.copy(alpha = 0.14f) else ChipBg,
                            border = BorderStroke(1.dp, if (!isCustomMode) LinkBlue else BorderLight),
                            modifier = Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).clickable {
                                isCustomMode = false
                                discoverError = null
                            },
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 10.dp)) {
                                Text("第三方模型提供商", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = if (!isCustomMode) LinkBlue else TextWhite)
                            }
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (isCustomMode) LinkBlue.copy(alpha = 0.14f) else ChipBg,
                        border = BorderStroke(1.dp, if (isCustomMode) LinkBlue else BorderLight),
                        modifier = Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).clickable {
                            isCustomMode = true
                            discoverError = null
                        },
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 10.dp)) {
                            Text("自定义模型接口", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = if (isCustomMode) LinkBlue else TextWhite)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (!isCustomMode) {
                        "从内置目录中选择服务商，填入 API 密钥并按需拉取或编辑模型目录。"
                    } else {
                        "连接中转站或自部署 OpenAI / Anthropic / Gemini 兼容服务，支持直接拉取上游模型。"
                    },
                    fontSize = 12.sp,
                    color = TextGray,
                )
            }

            if (!isCustomMode && selectedCatalog != null) {
                SettingsCard {
                    Text("选择提供商", fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = TextWhite)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                        catalogOptions.forEach { opt ->
                            val sel = selectedCatalog?.provider == opt.provider
                            Surface(
                                shape = RoundedCornerShape(9.dp),
                                color = if (sel) LinkBlue.copy(alpha = 0.14f) else ChipBg,
                                border = BorderStroke(1.dp, if (sel) LinkBlue else BorderLight),
                                modifier = Modifier.clip(RoundedCornerShape(9.dp)).clickable {
                                    selectedCatalog = opt
                                    catalogModelsEdited = false
                                    catalogRows.clear()
                                },
                            ) {
                                Text(opt.displayName.ifBlank { opt.provider }, fontSize = 12.5.sp, color = if (sel) LinkBlue else TextWhite, modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp))
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = catalogKey,
                        onValueChange = { catalogKey = it },
                        label = { Text("API 密钥") },
                        placeholder = { Text("填入该提供商的 API 密钥") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = catalogUrl,
                        onValueChange = { catalogUrl = it },
                        label = { Text("接口地址（可选）") },
                        placeholder = { Text(selectedCatalog?.defaultBaseUrl?.ifBlank { "留空使用官方默认地址" } ?: "留空使用默认地址") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                ModelCatalogSection(
                    rows = catalogRows,
                    isDeepSeek = selectedCatalog?.settingsNs == "llm-deepseek",
                    allowPerModelReasoning = selectedCatalog?.settingsNs != "llm-deepseek",
                    overridden = catalogModelsEdited,
                    discovering = discovering,
                    discoverError = discoverError,
                    validationError = if (catalogModelsEdited) validateModelDrafts(catalogRows) else null,
                    canFetchUpstream = connected && selectedCatalog != null,
                    onFetchUpstream = {
                        val cat = selectedCatalog ?: return@ModelCatalogSection
                        scope.launch {
                            discovering = true
                            discoverError = null
                            onDiscoverModels(
                                cat.settingsNs,
                                cat.provider,
                                catalogUrl.trim().ifBlank { null },
                                null,
                                catalogKey.trim().ifBlank { null },
                            ).onSuccess { list ->
                                if (list.isEmpty()) discoverError = "未获取到模型列表，可点击下方手动添加"
                                else discoveredCandidates = list
                            }.onFailure { err ->
                                discoverError = "获取失败：${err.message ?: "请检查地址与密钥"}"
                            }
                            discovering = false
                        }
                    },
                    onResetDefaults = {
                        catalogModelsEdited = false
                        catalogRows.clear()
                    },
                    onChanged = { catalogModelsEdited = true },
                )
            } else {
                SettingsCard {
                    OutlinedTextField(
                        value = customName,
                        onValueChange = { customName = it },
                        label = { Text("显示名称") },
                        placeholder = { Text("例如：我的中转站 / 自建模型") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(10.dp))
                    Text("接口协议", fontSize = 12.5.sp, color = TextGray)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                        listOf("openai-completions", "openai-responses", "anthropic-messages", "google-generative-ai").forEach { proto ->
                            val sel = customProtocol == proto
                            Surface(
                                shape = RoundedCornerShape(9.dp),
                                color = if (sel) LinkBlue.copy(alpha = 0.14f) else ChipBg,
                                border = BorderStroke(1.dp, if (sel) LinkBlue else BorderLight),
                                modifier = Modifier.clip(RoundedCornerShape(9.dp)).clickable { customProtocol = proto },
                            ) {
                                Text(protocolDisplayLabel(proto), fontSize = 12.sp, color = if (sel) LinkBlue else TextWhite, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = customBaseUrl,
                        onValueChange = { customBaseUrl = it },
                        label = { Text("接口地址") },
                        placeholder = {
                            Text(
                                when (customProtocol) {
                                    "anthropic-messages" -> "https://gateway.example"
                                    "google-generative-ai" -> "https://gateway.example/v1beta"
                                    else -> "https://gateway.example/v1"
                                },
                            )
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = customKey,
                        onValueChange = { customKey = it },
                        label = { Text("API 密钥（可选）") },
                        placeholder = { Text("填写鉴权密钥") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                ModelCatalogSection(
                    rows = customRows,
                    isDeepSeek = false,
                    allowPerModelReasoning = true,
                    overridden = true,
                    discovering = discovering,
                    discoverError = discoverError,
                    validationError = customValidErr,
                    canFetchUpstream = connected && customBaseUrl.isNotBlank(),
                    onFetchUpstream = {
                        scope.launch {
                            discovering = true
                            discoverError = null
                            onDiscoverModels(
                                "llm-pi-ai",
                                null,
                                customBaseUrl.trim(),
                                customProtocol,
                                customKey.trim().ifBlank { null },
                            ).onSuccess { list ->
                                if (list.isEmpty()) discoverError = "上游未列出可用模型，请手动添加"
                                else discoveredCandidates = list
                            }.onFailure { err ->
                                discoverError = "获取失败：${err.message ?: "请检查地址与密钥"}"
                            }
                            discovering = false
                        }
                    },
                    onResetDefaults = null,
                    onChanged = {},
                )
            }
            Spacer(Modifier.height(if (embedded) 94.dp else 24.dp))
        }
    }
}

@Composable
private fun ModelCatalogSection(
    rows: MutableList<ModelDraftRow>,
    isDeepSeek: Boolean,
    allowPerModelReasoning: Boolean,
    overridden: Boolean,
    discovering: Boolean,
    discoverError: String?,
    validationError: String?,
    canFetchUpstream: Boolean,
    onFetchUpstream: () -> Unit,
    onResetDefaults: (() -> Unit)?,
    onChanged: () -> Unit,
) {
    val expandedKeys = remember { mutableStateMapOf<Int, Boolean>() }

    SettingsCard {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text("模型目录", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextWhite)
                Text(
                    text = if (overridden) "已自定义模型目录" else "正在使用适配器默认模型",
                    fontSize = 12.sp,
                    color = TextGray,
                )
            }
            if (overridden && onResetDefaults != null) {
                TextButton(onClick = onResetDefaults, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
                    Text("恢复默认", fontSize = 12.5.sp, color = TextGray)
                }
            }
            Surface(
                shape = RoundedCornerShape(9.dp),
                color = if (canFetchUpstream) LinkBlue.copy(alpha = 0.14f) else ChipBg,
                border = BorderStroke(1.dp, if (canFetchUpstream) LinkBlue.copy(alpha = 0.45f) else BorderLight),
                modifier = Modifier
                    .clip(RoundedCornerShape(9.dp))
                    .clickable(enabled = canFetchUpstream && !discovering, onClick = onFetchUpstream),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    if (discovering) {
                        CircularProgressIndicator(modifier = Modifier.size(13.dp), strokeWidth = 1.6.dp, color = LinkBlue)
                        Spacer(Modifier.width(6.dp))
                        Text("获取中…", fontSize = 12.sp, color = LinkBlue, fontWeight = FontWeight.Medium)
                    } else {
                        Icon(Icons.Filled.Refresh, contentDescription = null, tint = if (canFetchUpstream) LinkBlue else TextGray, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("获取可用模型", fontSize = 12.sp, color = if (canFetchUpstream) LinkBlue else TextGray, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }

        if (!discoverError.isNullOrBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(discoverError, fontSize = 12.sp, color = Color(0xFFEF4444))
        }
        if (!validationError.isNullOrBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(validationError, fontSize = 12.sp, color = Color(0xFFEF4444))
        }

        Spacer(Modifier.height(10.dp))

        if (rows.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(ChipBg)
                    .padding(14.dp),
            ) {
                Text(
                    "暂无显式配置模型，可点击右上角“获取可用模型”或下方“+ 添加模型”。",
                    fontSize = 12.5.sp,
                    color = TextGray,
                )
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                rows.forEachIndexed { idx, row ->
                    val expanded = expandedKeys[row.key] ?: false
                    ModelCatalogRowCard(
                        row = row,
                        index = idx,
                        total = rows.size,
                        expanded = expanded,
                        allowReasoning = allowPerModelReasoning && !isDeepSeek,
                        onToggleExpand = { expandedKeys[row.key] = !expanded },
                        onMoveUp = {
                            if (idx > 0) {
                                val moved = rows.removeAt(idx)
                                rows.add(idx - 1, moved)
                                onChanged()
                            }
                        },
                        onMoveDown = {
                            if (idx < rows.lastIndex) {
                                val moved = rows.removeAt(idx)
                                rows.add(idx + 1, moved)
                                onChanged()
                            }
                        },
                        onUpdate = { next ->
                            rows[idx] = next
                            onChanged()
                        },
                        onRemove = {
                            rows.removeAt(idx)
                            onChanged()
                        },
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        Surface(
            shape = RoundedCornerShape(11.dp),
            color = ChipBg,
            border = BorderStroke(1.dp, BorderLight),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(11.dp))
                .clickable {
                    val newKey = (rows.maxOfOrNull { it.key } ?: 0) + 1
                    rows.add(ModelDraftRow(key = newKey))
                    expandedKeys[newKey] = true
                    onChanged()
                },
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier.padding(vertical = 10.dp),
            ) {
                Icon(Icons.Filled.Add, contentDescription = null, tint = TextWhite, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("添加模型", fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = TextWhite)
            }
        }
    }
}

@Composable
private fun ModelCatalogRowCard(
    row: ModelDraftRow,
    index: Int,
    total: Int,
    expanded: Boolean,
    allowReasoning: Boolean,
    onToggleExpand: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onUpdate: (ModelDraftRow) -> Unit,
    onRemove: () -> Unit,
) {
    var showReorderMenu by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = ChipBg.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, BorderLight),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp)) {
            // 顶行：≡ 排序按钮 + 模型 ID 输入框 + 展开/收起 + 删除
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box {
                    IconButton(onClick = { if (total > 1) showReorderMenu = !showReorderMenu else onToggleExpand() }, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Filled.DragHandle, contentDescription = "调整顺序", tint = TextGray, modifier = Modifier.size(17.dp))
                    }
                    if (showReorderMenu) {
                        androidx.compose.material3.DropdownMenu(
                            expanded = showReorderMenu,
                            onDismissRequest = { showReorderMenu = false },
                        ) {
                            androidx.compose.material3.DropdownMenuItem(
                                text = { Text("上移一行") },
                                enabled = index > 0,
                                leadingIcon = { Icon(Icons.Filled.ArrowUpward, contentDescription = null) },
                                onClick = { showReorderMenu = false; onMoveUp() },
                            )
                            androidx.compose.material3.DropdownMenuItem(
                                text = { Text("下移一行") },
                                enabled = index < total - 1,
                                leadingIcon = { Icon(Icons.Filled.ArrowDownward, contentDescription = null) },
                                onClick = { showReorderMenu = false; onMoveDown() },
                            )
                        }
                    }
                }
                Spacer(Modifier.width(4.dp))
                CompactDarkInput(
                    value = row.id,
                    onValueChange = { onUpdate(row.copy(id = it)) },
                    placeholder = "模型 ID（如 deepseek-chat）",
                    monospace = true,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(4.dp))
                IconButton(onClick = onToggleExpand, modifier = Modifier.size(32.dp)) {
                    Icon(
                        if (expanded) Icons.Filled.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = if (expanded) "收起选项" else "展开选项",
                        tint = TextGray,
                        modifier = Modifier.size(20.dp),
                    )
                }
                IconButton(onClick = onRemove, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Filled.DeleteOutline, contentDescription = "删除模型", tint = TextGray, modifier = Modifier.size(18.dp))
                }
            }

            if (expanded) {
                Spacer(Modifier.height(10.dp))
                Text("显示名称", fontSize = 12.sp, color = TextGray)
                Spacer(Modifier.height(4.dp))
                CompactDarkInput(
                    value = row.name,
                    onValueChange = { onUpdate(row.copy(name = it)) },
                    placeholder = "留空时使用模型 ID",
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) {
                        Text("上下文窗口", fontSize = 12.sp, color = TextGray)
                        Spacer(Modifier.height(4.dp))
                        CompactDarkInput(
                            value = row.contextText,
                            onValueChange = { onUpdate(row.copy(contextText = it)) },
                            placeholder = "1048576 / 1M",
                            monospace = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Column(Modifier.weight(1f)) {
                        Text("最大输出 token 数", fontSize = 12.sp, color = TextGray)
                        Spacer(Modifier.height(4.dp))
                        CompactDarkInput(
                            value = row.maxTokensText,
                            onValueChange = { onUpdate(row.copy(maxTokensText = it)) },
                            placeholder = "256K",
                            monospace = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))
                Text("输入类型", fontSize = 12.sp, color = TextGray)
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(enabled = row.supportsImage || !row.supportsText) {
                                onUpdate(row.copy(supportsText = !row.supportsText))
                            }
                            .padding(end = 6.dp),
                    ) {
                        Checkbox(
                            checked = row.supportsText,
                            onCheckedChange = { checked ->
                                if (checked || row.supportsImage) onUpdate(row.copy(supportsText = checked))
                            },
                            colors = CheckboxDefaults.colors(checkedColor = TextWhite, checkmarkColor = BgBlack),
                            modifier = Modifier.size(22.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("文本", fontSize = 13.5.sp, color = TextWhite)
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(enabled = row.supportsText || !row.supportsImage) {
                                onUpdate(row.copy(supportsImage = !row.supportsImage))
                            }
                            .padding(end = 6.dp),
                    ) {
                        Checkbox(
                            checked = row.supportsImage,
                            onCheckedChange = { checked ->
                                if (checked || row.supportsText) onUpdate(row.copy(supportsImage = checked))
                            },
                            colors = CheckboxDefaults.colors(checkedColor = TextWhite, checkmarkColor = BgBlack),
                            modifier = Modifier.size(22.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("图片", fontSize = 13.5.sp, color = TextWhite)
                    }
                }

                if (allowReasoning) {
                    Spacer(Modifier.height(10.dp))
                    HorizontalDivider(color = BorderLight.copy(alpha = 0.6f))
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.weight(1f)) {
                            Text("思考与推理等级", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = TextWhite)
                            Text("声明后对话页滑块即可按档位调节此模型思考强度", fontSize = 11.sp, color = TextGray)
                        }
                        Switch(
                            checked = row.reasoningEnabled,
                            onCheckedChange = { enabled -> onUpdate(row.copy(reasoningEnabled = enabled)) },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = LinkBlue),
                        )
                    }
                    if (row.reasoningEnabled) {
                        Spacer(Modifier.height(6.dp))
                        val enabledLevels = row.reasoningEfforts.map { it.first }.toSet()
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        ) {
                            REASONING_LEVEL_OPTIONS.forEach { (lvlId, lvlLabel) ->
                                val picked = lvlId in enabledLevels
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (picked) LinkBlue.copy(alpha = 0.14f) else SurfaceWhite,
                                    border = BorderStroke(1.dp, if (picked) LinkBlue else BorderLight),
                                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                                        val nextList = if (picked) {
                                            val filtered = row.reasoningEfforts.filterNot { it.first == lvlId }
                                            if (filtered.none { it.first != "off" }) row.reasoningEfforts else filtered
                                        } else {
                                            val updated = row.reasoningEfforts + (lvlId to if (lvlId == "off") "" else lvlId)
                                            REASONING_LEVEL_OPTIONS.mapNotNull { (k, _) ->
                                                updated.firstOrNull { it.first == k }
                                            } + updated.filter { it.first !in REASONING_LEVEL_OPTIONS.map { opt -> opt.first } }
                                        }
                                        onUpdate(row.copy(reasoningEfforts = nextList))
                                    },
                                ) {
                                    Text(
                                        lvlLabel,
                                        fontSize = 12.sp,
                                        color = if (picked) LinkBlue else TextGray,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactDarkInput(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    monospace: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = SurfaceWhite,
        border = BorderStroke(1.dp, BorderLight),
        modifier = modifier,
    ) {
        Box(
            contentAlignment = Alignment.CenterStart,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
        ) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                cursorBrush = SolidColor(LinkBlue),
                textStyle = TextStyle(
                    color = TextWhite,
                    fontSize = 13.5.sp,
                    fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
                ),
                decorationBox = { inner ->
                    if (value.isEmpty()) {
                        Text(placeholder, fontSize = 13.sp, color = TextGray, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    inner()
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun DiscoverModelsPickerDialog(
    candidates: List<LiveSession.DiscoveredModel>,
    existingRows: List<ModelDraftRow>,
    onConfirm: (selectedIds: Set<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val configuredIds = remember(existingRows) {
        existingRows.mapNotNull { it.id.trim().takeIf(String::isNotEmpty) }.toSet()
    }
    val initialChecked = remember(candidates, configuredIds) {
        if (configuredIds.isEmpty()) candidates.mapTo(HashSet()) { it.id }
        else candidates.filter { it.id in configuredIds }.mapTo(HashSet()) { it.id }
    }
    var selectedIds by remember(candidates) { mutableStateOf(initialChecked) }
    var query by remember { mutableStateOf("") }

    val filtered = remember(candidates, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) candidates
        else candidates.filter {
            it.id.lowercase().contains(q) || it.name.lowercase().contains(q)
        }
    }
    val allVisibleSelected = filtered.isNotEmpty() && filtered.all { it.id in selectedIds }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SurfaceWhite,
        titleContentColor = TextWhite,
        textContentColor = TextWhite,
        title = { Text("选择模型", color = TextWhite, fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text("以下是该提供商返回的可用模型，勾选的模型将进入模型目录：", fontSize = 12.5.sp, color = TextGray)
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CompactDarkInput(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = "搜索模型 ID 或名称",
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        enabled = filtered.isNotEmpty(),
                        onClick = {
                            val next = HashSet(selectedIds)
                            if (allVisibleSelected) {
                                filtered.forEach { next.remove(it.id) }
                            } else {
                                filtered.forEach { next.add(it.id) }
                            }
                            selectedIds = next
                        },
                        contentPadding = PaddingValues(horizontal = 6.dp),
                    ) {
                        Text(if (allVisibleSelected) "取消全选" else "全选", color = LinkBlue, fontSize = 12.5.sp)
                    }
                }
                Spacer(Modifier.height(8.dp))
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 300.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (filtered.isEmpty()) {
                        item {
                            Text("没有匹配的模型。", fontSize = 12.5.sp, color = TextGray, modifier = Modifier.padding(vertical = 12.dp))
                        }
                    } else {
                        itemsIndexed(filtered, key = { _, m -> m.id }) { _, cand ->
                            val checked = cand.id in selectedIds
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        val next = HashSet(selectedIds)
                                        if (checked) next.remove(cand.id) else next.add(cand.id)
                                        selectedIds = next
                                    }
                                    .padding(horizontal = 6.dp, vertical = 6.dp),
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = null,
                                    colors = CheckboxDefaults.colors(checkedColor = LinkBlue, checkmarkColor = Color.White),
                                    modifier = Modifier.size(20.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(cand.id, fontSize = 13.sp, fontFamily = FontFamily.Monospace, color = TextWhite, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (cand.name.isNotBlank() && cand.name != cand.id) {
                                        Text(cand.name, fontSize = 11.5.sp, color = TextGray, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(selectedIds) },
                enabled = selectedIds.isNotEmpty() || existingRows.isEmpty(),
                colors = ButtonDefaults.buttonColors(containerColor = LinkBlue),
            ) {
                Text("更新列表 (${selectedIds.size})")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = TextGray) }
        },
    )
}
