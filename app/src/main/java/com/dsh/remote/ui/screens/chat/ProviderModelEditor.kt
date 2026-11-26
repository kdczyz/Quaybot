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
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
    replaceUnlisted: Boolean = false,
    seedKeyStart: Int = 1000,
): List<ModelDraftRow> {
    val listedIds = candidates.mapTo(HashSet()) { it.id }
    val kept = currentRows.filter { row ->
        val id = row.id.trim()
        id.isNotEmpty() && (if (replaceUnlisted) id in selectedIds else (id !in listedIds || id in selectedIds))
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

internal fun inferProtocolFromProvider(
    provider: String,
    baseUrl: String,
    fallback: String = "openai-completions",
): String {
    val p = provider.lowercase()
    val u = baseUrl.lowercase()
    return when {
        "anthropic" in p || "claude" in p || "anthropic" in u -> "anthropic-messages"
        "google" in p || "gemini" in p || "generativelanguage" in u -> "google-generative-ai"
        else -> fallback.ifBlank { "openai-completions" }
    }
}

/**
 * 同步上游模型发现策略：
 * - 对于 `dsh-llm-pi-ai` 内置目录提供商（如 openai/anthropic/google），宿主 `llm/discoverModels` 在收到 `provider`
 *   后会直接返回静态 npm 内置列表而忽略 `baseURL`；因此点击「同步上游模型」或填写自定义地址时，必须剥离 `provider`
 *   直接探测 `effectiveUrl`（`<baseURL>/models`），以拉取最新真实上游模型，避免返回过时内置表。
 * - 若官方渠道未填代理地址且未填新密钥，直连返回 401 时可回退到宿主目录；若填了自定义地址则直接提示明确错误，不拿旧目录糊弄。
 */
internal suspend fun discoverModelsSmart(
    onDiscoverModels: suspend (settingsNs: String, provider: String?, baseUrl: String?, api: String?, apiKey: String?) -> Result<List<LiveSession.DiscoveredModel>>,
    settingsNs: String,
    provider: String?,
    isDeepSeek: Boolean,
    isDeclaredCustom: Boolean,
    customBaseUrl: String,
    defaultBaseUrl: String,
    protocol: String?,
    apiKey: String,
    forceLiveUpstream: Boolean,
): Result<List<LiveSession.DiscoveredModel>> {
    val cleanBase = customBaseUrl.trim()
    val cleanKey = apiKey.trim().ifBlank { null }
    val cleanProv = provider?.trim()?.ifBlank { null }
    if (isDeepSeek) {
        return onDiscoverModels(settingsNs, cleanProv, cleanBase.ifBlank { null }, null, cleanKey)
    }
    val effectiveUrl = cleanBase.ifBlank { defaultBaseUrl.trim() }
    val inferredApi = inferProtocolFromProvider(cleanProv.orEmpty(), effectiveUrl, protocol.orEmpty())

    if (isDeclaredCustom || cleanProv == null) {
        return onDiscoverModels(settingsNs, cleanProv, effectiveUrl.ifBlank { null }, inferredApi, cleanKey)
    }

    val shouldProbeUrl = effectiveUrl.isNotBlank() && (forceLiveUpstream || cleanBase.isNotBlank() || cleanKey != null)
    if (shouldProbeUrl) {
        val liveRes = onDiscoverModels(settingsNs, null, effectiveUrl, inferredApi, cleanKey)
        if (liveRes.isSuccess) return liveRes
        // 仅当用户既没填自定义地址、又没重新输入 API Key 时（依赖服务端已存密钥），回退到宿主内置目录
        if (cleanBase.isBlank() && cleanKey == null) {
            val fallbackRes = onDiscoverModels(settingsNs, cleanProv, null, null, null)
            if (fallbackRes.isSuccess) return fallbackRes
        }
        return liveRes
    }
    return onDiscoverModels(settingsNs, cleanProv, null, null, cleanKey)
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
    val effectiveModelsJson = initialUserModels ?: initialEffectiveModels
    val effectiveModelsFingerprint = remember(effectiveModelsJson) { effectiveModelsJson?.toString() }

    val modelRows = remember(provider.provider) {
        mutableStateListOf<ModelDraftRow>().apply {
            addAll(parseModelDraftsFromJson(effectiveModelsJson, isDeepSeek))
        }
    }
    var syncedFingerprint by remember(provider.provider) { mutableStateOf(effectiveModelsFingerprint) }
    var modelsTouched by remember(provider.provider) { mutableStateOf(false) }
    var resetModelsRequested by remember(provider.provider) { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    var initialPrefilling by remember(provider.provider) { mutableStateOf(false) }

    // 无感后台同步：远端配置推送更新且用户尚未手动改动模型目录时，平滑合并最新配置
    LaunchedEffect(effectiveModelsFingerprint) {
        if (!modelsTouched && !resetModelsRequested && effectiveModelsFingerprint != syncedFingerprint) {
            syncedFingerprint = effectiveModelsFingerprint
            val fresh = parseModelDraftsFromJson(effectiveModelsJson, isDeepSeek)
            modelRows.clear()
            modelRows.addAll(fresh)
        }
    }

    // 针对尚未自定义 models 的适配器，按需静默拉取可用模型列表以便用户直接查看和点开编辑
    LaunchedEffect(provider.provider, dsh.connected) {
        if (modelRows.isEmpty() && dsh.connected && provider.settingsNs.isNotBlank() && !modelsTouched) {
            initialPrefilling = true
            discoverModelsSmart(
                onDiscoverModels = onDiscoverModels,
                settingsNs = provider.settingsNs,
                provider = provider.provider,
                isDeepSeek = isDeepSeek,
                isDeclaredCustom = isDeclaredCustom,
                customBaseUrl = baseUrl,
                defaultBaseUrl = provider.defaultBaseUrl,
                protocol = protocol,
                apiKey = apiKey,
                forceLiveUpstream = false,
            ).onSuccess { list ->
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
            initialPrefilling = false
        }
    }

    val scope = rememberCoroutineScope()
    var discovering by remember(provider.provider) { mutableStateOf(false) }
    var discoverError by remember(provider.provider) { mutableStateOf<String?>(null) }
    var discoveredCandidates by remember(provider.provider) { mutableStateOf<List<LiveSession.DiscoveredModel>?>(null) }

    discoveredCandidates?.let { candidates ->
        DiscoverModelsPickerDialog(
            candidates = candidates,
            existingRows = modelRows,
            onConfirm = { selectedIds, replaceUnlisted ->
                val merged = mergeDiscoveredCandidates(
                    currentRows = modelRows.toList(),
                    candidates = candidates,
                    selectedIds = selectedIds,
                    replaceUnlisted = replaceUnlisted,
                )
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
                    discovering = discovering || initialPrefilling,
                    discoverError = discoverError,
                    validationError = validationError,
                    canFetchUpstream = dsh.connected && (isDeepSeek || provider.provider.isNotBlank() || baseUrl.isNotBlank() || provider.defaultBaseUrl.isNotBlank()),
                    onFetchUpstream = {
                        scope.launch {
                            discovering = true
                            discoverError = null
                            discoverModelsSmart(
                                onDiscoverModels = onDiscoverModels,
                                settingsNs = provider.settingsNs,
                                provider = provider.provider,
                                isDeepSeek = isDeepSeek,
                                isDeclaredCustom = isDeclaredCustom,
                                customBaseUrl = baseUrl,
                                defaultBaseUrl = provider.defaultBaseUrl,
                                protocol = protocol,
                                apiKey = apiKey,
                                forceLiveUpstream = true,
                            ).onSuccess { list ->
                                if (list.isEmpty()) {
                                    discoverError = "该提供商未返回任何可用模型，请手动添加"
                                } else {
                                    discoveredCandidates = list
                                }
                            }.onFailure { err ->
                                discoverError = "同步失败：${err.message ?: "请检查地址与密钥"}"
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
                    onBatchDeepSeekThinking = if (isDeepSeek) { enabled, effort ->
                        dsThinkingEnabled = enabled
                        if (enabled && effort.isNotBlank()) dsEffort = effort
                    } else null,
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
    var isCustomMode by remember { mutableStateOf(catalogOptions.isEmpty()) }
    var selectedCatalog by remember { mutableStateOf(catalogOptions.firstOrNull()) }
    LaunchedEffect(catalogOptions) {
        if (catalogOptions.isEmpty()) {
            selectedCatalog = null
            if (!isCustomMode) isCustomMode = true
        } else {
            val curId = selectedCatalog?.provider
            val matched = curId?.let { id -> catalogOptions.firstOrNull { it.provider == id } }
            if (matched != null) {
                selectedCatalog = matched
            } else if (selectedCatalog == null || catalogOptions.none { it.provider == curId }) {
                selectedCatalog = catalogOptions.firstOrNull()
            }
        }
    }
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
    var initialCatalogLoading by remember { mutableStateOf(false) }
    var discoverError by remember { mutableStateOf<String?>(null) }
    var discoveredCandidates by remember { mutableStateOf<List<LiveSession.DiscoveredModel>?>(null) }

    // 切换内置提供商或模式时，清理旧通道的弹窗/报错状态，并按需静默预填全部可用模型
    LaunchedEffect(selectedCatalog?.provider, isCustomMode, connected) {
        discoverError = null
        discoveredCandidates = null
        if (!isCustomMode && selectedCatalog != null && !catalogModelsEdited && connected) {
            val cat = selectedCatalog!!
            initialCatalogLoading = true
            discoverModelsSmart(
                onDiscoverModels = onDiscoverModels,
                settingsNs = cat.settingsNs,
                provider = cat.provider,
                isDeepSeek = cat.settingsNs == "llm-deepseek",
                isDeclaredCustom = cat.declared,
                customBaseUrl = catalogUrl,
                defaultBaseUrl = cat.defaultBaseUrl,
                protocol = null,
                apiKey = catalogKey,
                forceLiveUpstream = false,
            ).onSuccess { list ->
                if (!catalogModelsEdited && selectedCatalog?.provider == cat.provider && list.isNotEmpty()) {
                    catalogRows.clear()
                    var nextKey = 1
                    catalogRows.addAll(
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
            initialCatalogLoading = false
        }
    }

    discoveredCandidates?.let { candidates ->
        DiscoverModelsPickerDialog(
            candidates = candidates,
            existingRows = activeRows,
            onConfirm = { selectedIds, replaceUnlisted ->
                val merged = mergeDiscoveredCandidates(
                    currentRows = activeRows.toList(),
                    candidates = candidates,
                    selectedIds = selectedIds,
                    replaceUnlisted = replaceUnlisted,
                )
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
                    discovering = discovering || initialCatalogLoading,
                    discoverError = discoverError,
                    validationError = if (catalogModelsEdited) validateModelDrafts(catalogRows) else null,
                    canFetchUpstream = connected && selectedCatalog != null,
                    onFetchUpstream = {
                        val cat = selectedCatalog ?: return@ModelCatalogSection
                        scope.launch {
                            discovering = true
                            discoverError = null
                            discoverModelsSmart(
                                onDiscoverModels = onDiscoverModels,
                                settingsNs = cat.settingsNs,
                                provider = cat.provider,
                                isDeepSeek = cat.settingsNs == "llm-deepseek",
                                isDeclaredCustom = cat.declared,
                                customBaseUrl = catalogUrl,
                                defaultBaseUrl = cat.defaultBaseUrl,
                                protocol = null,
                                apiKey = catalogKey,
                                forceLiveUpstream = true,
                            ).onSuccess { list ->
                                if (list.isEmpty()) discoverError = "未获取到模型列表，可点击下方手动添加"
                                else discoveredCandidates = list
                            }.onFailure { err ->
                                discoverError = "同步失败：${err.message ?: "请检查地址与密钥"}"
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
                            discoverModelsSmart(
                                onDiscoverModels = onDiscoverModels,
                                settingsNs = "llm-pi-ai",
                                provider = null,
                                isDeepSeek = false,
                                isDeclaredCustom = true,
                                customBaseUrl = customBaseUrl,
                                defaultBaseUrl = "",
                                protocol = customProtocol,
                                apiKey = customKey,
                                forceLiveUpstream = true,
                            ).onSuccess { list ->
                                if (list.isEmpty()) discoverError = "上游未列出可用模型，请手动添加"
                                else discoveredCandidates = list
                            }.onFailure { err ->
                                discoverError = "同步失败：${err.message ?: "请检查地址与密钥"}"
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
    onBatchDeepSeekThinking: ((enabled: Boolean, effort: String) -> Unit)? = null,
    onChanged: () -> Unit,
) {
    val expandedKeys = remember { mutableStateMapOf<Int, Boolean>() }
    var showBatchConfigDialog by remember { mutableStateOf(false) }
    var showDeleteAllConfirm by remember { mutableStateOf(false) }

    if (showDeleteAllConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteAllConfirm = false },
            containerColor = SurfaceWhite,
            titleContentColor = TextWhite,
            textContentColor = TextWhite,
            title = { Text("一键删除所有模型？", color = TextWhite, fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Text(
                    "将清空当前列表中的全部 ${rows.size} 个模型。清空后可重新点击「同步上游模型」或「添加模型」，点击右上角保存后生效。",
                    fontSize = 13.sp,
                    color = TextGray,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteAllConfirm = false
                        rows.clear()
                        expandedKeys.clear()
                        onChanged()
                    },
                ) {
                    Text("确认删除全部", color = Color(0xFFEF4444), fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteAllConfirm = false }) { Text("取消", color = LinkBlue) }
            },
        )
    }

    if (showBatchConfigDialog) {
        BatchConfigureModelsDialog(
            modelCount = rows.size,
            isDeepSeek = isDeepSeek,
            allowPerModelReasoning = allowPerModelReasoning,
            canConfigureDeepSeekThinking = onBatchDeepSeekThinking != null,
            onApply = { thinkingMode, selectedEfforts, dsEffortPick, visionMode ->
                if (isDeepSeek && onBatchDeepSeekThinking != null && thinkingMode != BatchToggleChoice.KEEP) {
                    onBatchDeepSeekThinking(thinkingMode == BatchToggleChoice.ENABLE, dsEffortPick)
                }
                val effortsOrdered = REASONING_LEVEL_OPTIONS.mapNotNull { (k, _) ->
                    if (k in selectedEfforts) k to (if (k == "off") "" else k) else null
                }
                val updated = rows.map { row ->
                    var next = row
                    if (!isDeepSeek && allowPerModelReasoning && thinkingMode != BatchToggleChoice.KEEP) {
                        next = if (thinkingMode == BatchToggleChoice.ENABLE) {
                            next.copy(
                                reasoningEnabled = true,
                                reasoningEfforts = effortsOrdered.ifEmpty {
                                    listOf("off" to "", "low" to "low", "medium" to "medium", "high" to "high")
                                },
                            )
                        } else {
                            next.copy(reasoningEnabled = false)
                        }
                    }
                    when (visionMode) {
                        BatchToggleChoice.ENABLE -> next = next.copy(supportsText = true, supportsImage = true)
                        BatchToggleChoice.DISABLE -> next = next.copy(supportsText = true, supportsImage = false)
                        BatchToggleChoice.KEEP -> Unit
                    }
                    next
                }
                rows.clear()
                rows.addAll(updated)
                onChanged()
                showBatchConfigDialog = false
            },
            onDismiss = { showBatchConfigDialog = false },
        )
    }

    SettingsCard {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("模型目录", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextWhite)
                    if (rows.isNotEmpty()) {
                        Spacer(Modifier.width(6.dp))
                        Surface(
                            shape = RoundedCornerShape(99.dp),
                            color = ChipBg,
                            border = BorderStroke(1.dp, BorderLight.copy(alpha = 0.7f)),
                        ) {
                            Text(
                                "${rows.size}",
                                fontSize = 11.sp,
                                color = TextGray,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 1.dp),
                            )
                        }
                    }
                }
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
                        Text("同步中…", fontSize = 12.sp, color = LinkBlue, fontWeight = FontWeight.Medium)
                    } else {
                        Icon(Icons.Filled.Refresh, contentDescription = null, tint = if (canFetchUpstream) LinkBlue else TextGray, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("同步上游模型", fontSize = 12.sp, color = if (canFetchUpstream) LinkBlue else TextGray, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }

        // 一键配置 / 一键删除工具栏
        Spacer(Modifier.height(10.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            val hasRows = rows.isNotEmpty()
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (hasRows) LinkBlue.copy(alpha = 0.10f) else ChipBg.copy(alpha = 0.6f),
                border = BorderStroke(1.dp, if (hasRows) LinkBlue.copy(alpha = 0.36f) else BorderLight.copy(alpha = 0.6f)),
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(enabled = hasRows) { showBatchConfigDialog = true },
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    Icon(
                        Icons.Filled.AutoAwesome,
                        contentDescription = null,
                        tint = if (hasRows) LinkBlue else TextGray,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        "一键配置全部",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (hasRows) LinkBlue else TextGray,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (hasRows) Color(0xFFDC2626).copy(alpha = 0.08f) else ChipBg.copy(alpha = 0.6f),
                border = BorderStroke(1.dp, if (hasRows) Color(0xFFDC2626).copy(alpha = 0.30f) else BorderLight.copy(alpha = 0.6f)),
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(enabled = hasRows) { showDeleteAllConfirm = true },
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    Icon(
                        Icons.Filled.DeleteOutline,
                        contentDescription = null,
                        tint = if (hasRows) Color(0xFFEF4444) else TextGray,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        "一键删除全部",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (hasRows) Color(0xFFEF4444) else TextGray,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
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
                    if (discovering) {
                        "正在无感同步模型列表…"
                    } else {
                        "暂无显式配置模型，可点击右上角“同步上游模型”或下方“+ 添加模型”。"
                    },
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

            // 收起态精简摘要与快捷能力开关条（显示名称/容量 + 可点击的思考与视图能力胶囊）
            if (!expanded) {
                Spacer(Modifier.height(7.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 34.dp),
                ) {
                    val metaParts = buildList {
                        val trimmedName = row.name.trim()
                        if (trimmedName.isNotEmpty() && trimmedName != row.id.trim()) add(trimmedName)
                        val ctx = row.contextText.trim()
                        val maxT = row.maxTokensText.trim()
                        if (ctx.isNotEmpty() || maxT.isNotEmpty()) {
                            add(listOfNotNull(ctx.ifEmpty { null }, maxT.ifEmpty { null }).joinToString(" / "))
                        }
                    }.joinToString(" · ")
                    if (metaParts.isNotEmpty()) {
                        Text(
                            metaParts,
                            fontSize = 11.5.sp,
                            color = TextGray,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                    if (metaParts.isNotEmpty()) {
                        Spacer(Modifier.weight(1f))
                    }
                    if (allowReasoning) {
                        Surface(
                            shape = RoundedCornerShape(99.dp),
                            color = if (row.reasoningEnabled) LinkBlue.copy(alpha = 0.14f) else SurfaceWhite,
                            border = BorderStroke(
                                1.dp,
                                if (row.reasoningEnabled) LinkBlue.copy(alpha = 0.55f) else BorderLight.copy(alpha = 0.8f),
                            ),
                            modifier = Modifier
                                .clip(RoundedCornerShape(99.dp))
                                .clickable { onUpdate(row.copy(reasoningEnabled = !row.reasoningEnabled)) },
                        ) {
                            Text(
                                text = if (row.reasoningEnabled) "思考 开" else "思考 关",
                                fontSize = 11.sp,
                                fontWeight = if (row.reasoningEnabled) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (row.reasoningEnabled) LinkBlue else TextGray,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(99.dp),
                        color = if (row.supportsImage) Color(0xFF10B981).copy(alpha = 0.14f) else SurfaceWhite,
                        border = BorderStroke(
                            1.dp,
                            if (row.supportsImage) Color(0xFF10B981).copy(alpha = 0.55f) else BorderLight.copy(alpha = 0.8f),
                        ),
                        modifier = Modifier
                            .clip(RoundedCornerShape(99.dp))
                            .clickable {
                                val nextImg = !row.supportsImage
                                onUpdate(row.copy(supportsImage = nextImg, supportsText = true))
                            },
                    ) {
                        Text(
                            text = if (row.supportsImage) "视图 开" else "视图 关",
                            fontSize = 11.sp,
                            fontWeight = if (row.supportsImage) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (row.supportsImage) Color(0xFF10B981) else TextGray,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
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

private enum class BatchToggleChoice(val label: String) {
    KEEP("保持不变"),
    ENABLE("全部开启"),
    DISABLE("全部关闭"),
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BatchConfigureModelsDialog(
    modelCount: Int,
    isDeepSeek: Boolean,
    allowPerModelReasoning: Boolean,
    canConfigureDeepSeekThinking: Boolean,
    onApply: (
        thinkingMode: BatchToggleChoice,
        selectedEfforts: Set<String>,
        dsEffort: String,
        visionMode: BatchToggleChoice,
    ) -> Unit,
    onDismiss: () -> Unit,
) {
    val showThinkingSection = (!isDeepSeek && allowPerModelReasoning) || canConfigureDeepSeekThinking
    var thinkingMode by remember { mutableStateOf(BatchToggleChoice.KEEP) }
    var selectedEfforts by remember {
        mutableStateOf(setOf("off", "low", "medium", "high"))
    }
    var dsEffort by remember { mutableStateOf("high") }
    var visionMode by remember { mutableStateOf(BatchToggleChoice.KEEP) }

    val hasAnyChange = (showThinkingSection && thinkingMode != BatchToggleChoice.KEEP) ||
        visionMode != BatchToggleChoice.KEEP

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SurfaceWhite,
        titleContentColor = TextWhite,
        textContentColor = TextWhite,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = LinkBlue, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("一键配置所有模型 ($modelCount)", color = TextWhite, fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold)
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (showThinkingSection) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = if (isDeepSeek) "思考能力（DeepSeek 提供商级深度思考）" else "思考能力（全部模型推理开关与档位）",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = TextWhite,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                            BatchToggleChoice.entries.forEach { choice ->
                                val picked = thinkingMode == choice
                                Surface(
                                    shape = RoundedCornerShape(9.dp),
                                    color = if (picked) LinkBlue.copy(alpha = 0.14f) else ChipBg,
                                    border = BorderStroke(1.dp, if (picked) LinkBlue else BorderLight),
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(9.dp))
                                        .clickable { thinkingMode = choice },
                                ) {
                                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 8.dp)) {
                                        Text(
                                            choice.label,
                                            fontSize = 12.sp,
                                            fontWeight = if (picked) FontWeight.SemiBold else FontWeight.Normal,
                                            color = if (picked) LinkBlue else TextWhite,
                                        )
                                    }
                                }
                            }
                        }
                        if (thinkingMode == BatchToggleChoice.ENABLE) {
                            if (isDeepSeek) {
                                Text("默认推理强度", fontSize = 12.sp, color = TextGray)
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                    listOf("low" to "低", "high" to "高", "max" to "极高").forEach { (id, lbl) ->
                                        val picked = dsEffort == id
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = if (picked) LinkBlue.copy(alpha = 0.14f) else ChipBg,
                                            border = BorderStroke(1.dp, if (picked) LinkBlue else BorderLight),
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable { dsEffort = id },
                                        ) {
                                            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 6.dp)) {
                                                Text(lbl, fontSize = 12.sp, color = if (picked) LinkBlue else TextGray)
                                            }
                                        }
                                    }
                                }
                            } else {
                                Text("启用推理档位", fontSize = 12.sp, color = TextGray)
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    REASONING_LEVEL_OPTIONS.forEach { (lvlId, lvlLabel) ->
                                        val picked = lvlId in selectedEfforts
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = if (picked) LinkBlue.copy(alpha = 0.14f) else ChipBg,
                                            border = BorderStroke(1.dp, if (picked) LinkBlue else BorderLight),
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable {
                                                    val next = HashSet(selectedEfforts)
                                                    if (picked) {
                                                        val after = next - lvlId
                                                        if (after.any { it != "off" }) selectedEfforts = after
                                                    } else {
                                                        next.add(lvlId)
                                                        selectedEfforts = next
                                                    }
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
                    HorizontalDivider(color = BorderLight.copy(alpha = 0.6f))
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("视图能力（多模态图片输入）", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = TextWhite)
                    Text("开启后全部模型同时支持文本与图片输入；关闭后仅保留文本输入。", fontSize = 11.5.sp, color = TextGray)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        BatchToggleChoice.entries.forEach { choice ->
                            val picked = visionMode == choice
                            val accent = if (choice == BatchToggleChoice.ENABLE) Color(0xFF10B981) else LinkBlue
                            Surface(
                                shape = RoundedCornerShape(9.dp),
                                color = if (picked) accent.copy(alpha = 0.14f) else ChipBg,
                                border = BorderStroke(1.dp, if (picked) accent else BorderLight),
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(9.dp))
                                    .clickable { visionMode = choice },
                            ) {
                                Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 8.dp)) {
                                    Text(
                                        choice.label,
                                        fontSize = 12.sp,
                                        fontWeight = if (picked) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (picked) accent else TextWhite,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onApply(thinkingMode, selectedEfforts, dsEffort, visionMode) },
                enabled = hasAnyChange,
                colors = ButtonDefaults.buttonColors(containerColor = LinkBlue),
            ) {
                Text("应用到全部")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = TextGray) }
        },
    )
}

@Composable
private fun DiscoverModelsPickerDialog(
    candidates: List<LiveSession.DiscoveredModel>,
    existingRows: List<ModelDraftRow>,
    onConfirm: (selectedIds: Set<String>, replaceUnlisted: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val listedIds = remember(candidates) { candidates.mapTo(HashSet()) { it.id } }
    val configuredIds = remember(existingRows) {
        existingRows.mapNotNull { it.id.trim().takeIf(String::isNotEmpty) }.toSet()
    }
    val staleOldCount = remember(configuredIds, listedIds) {
        configuredIds.count { it !in listedIds }
    }
    val initialChecked = remember(candidates, configuredIds) {
        val overlap = candidates.filter { it.id in configuredIds }.mapTo(HashSet()) { it.id }
        if (configuredIds.isEmpty() || overlap.isEmpty()) candidates.mapTo(HashSet()) { it.id }
        else overlap
    }
    var selectedIds by remember(candidates) { mutableStateOf(initialChecked) }
    var replaceUnlisted by remember(candidates, staleOldCount) { mutableStateOf(staleOldCount > 0) }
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
        title = {
            Text("同步上游模型 (${candidates.size})", color = TextWhite, fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold)
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text("已从上游获取最新可用模型，勾选需要保留或加入目录的模型：", fontSize = 12.5.sp, color = TextGray)
                if (staleOldCount > 0) {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(ChipBg)
                            .clickable { replaceUnlisted = !replaceUnlisted }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                    ) {
                        Checkbox(
                            checked = replaceUnlisted,
                            onCheckedChange = { replaceUnlisted = it },
                            colors = CheckboxDefaults.colors(checkedColor = LinkBlue, checkmarkColor = Color.White),
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "移除 $staleOldCount 个不在本次上游列表中的旧模型",
                            fontSize = 12.sp,
                            color = TextWhite,
                        )
                    }
                }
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
                                    val sub = buildList {
                                        if (cand.name.isNotBlank() && cand.name != cand.id) add(cand.name)
                                        cand.contextWindow?.takeIf { it > 0L }?.let { add(formatCapacityText(it)) }
                                        if (cand.inputModalities?.contains("image") == true) add("视觉")
                                    }.joinToString(" · ")
                                    if (sub.isNotBlank()) {
                                        Text(sub, fontSize = 11.5.sp, color = TextGray, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                onClick = { onConfirm(selectedIds, replaceUnlisted) },
                enabled = selectedIds.isNotEmpty() || existingRows.isEmpty() || replaceUnlisted,
                colors = ButtonDefaults.buttonColors(containerColor = LinkBlue),
            ) {
                Text("同步列表 (${selectedIds.size})")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = TextGray) }
        },
    )
}
