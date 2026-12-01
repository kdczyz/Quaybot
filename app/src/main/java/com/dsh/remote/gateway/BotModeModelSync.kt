package com.dsh.remote.gateway

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * BOT 模式与 `dsh-bot`（`dsh-quay-bot`）控制面之间的纯逻辑对齐层：
 * - 解析 BOT 当前真实生效模型（`bot.model` 绑定优先，空值跟随 `botModelCatalog.defaultSelection` / DSH 默认）
 * - 把 `/botmode/api/models` 目录映射为统一 `ModelOption` 列表（保留识图标记、思考档位，并关联 contextWindow）
 * - 统一 BOT 审批策略文案（`ask` / `always` / `never`）
 * - 构造符合 `dsh-bot` `approvals.decideQuestion` 契约的提问回答 JSON（`{ answers: [{ id, selected, custom? }] }`）
 */
object BotModeModelSync {

    data class EffectiveBotModel(
        val selection: LiveSession.ModelSelection?,
        val isFollowingDefault: Boolean,
        val displayLabel: String,
    )

    /** 将 `dsh-bot` `/botmode/api/models` 与普通 `session/modelCatalog` 融合，保留完整推理档位与上下文窗口。 */
    fun toModelOptions(
        botCatalog: BotModeModels.BotModelCatalog?,
        liveCatalog: List<LiveSession.ModelOption>?,
    ): List<LiveSession.ModelOption>? {
        val groups = botCatalog?.groups.orEmpty()
        if (groups.isEmpty()) return liveCatalog
        val liveByKey = liveCatalog.orEmpty().associateBy { "${it.provider}/${it.modelId}" }
        val out = mutableListOf<LiveSession.ModelOption>()
        for (group in groups) {
            for (entry in group.models) {
                val liveMatch = liveByKey["${group.id}/${entry.id}"]
                val efforts = if (entry.reasoningEfforts.isNotEmpty()) {
                    entry.reasoningEfforts.map { e ->
                        LiveSession.ReasoningEffort(id = e.id, name = e.name)
                    }
                } else {
                    liveMatch?.efforts.orEmpty()
                }
                val defaultEffort = entry.defaultEffort.takeIf { it.isNotBlank() }
                    ?: liveMatch?.defaultEffort
                    ?: efforts.firstOrNull()?.id
                out += LiveSession.ModelOption(
                    provider = group.id,
                    providerName = group.name.ifBlank { liveMatch?.providerName ?: group.id },
                    modelId = entry.id,
                    modelName = entry.name.ifBlank { liveMatch?.modelName ?: entry.id },
                    efforts = efforts,
                    defaultEffort = defaultEffort,
                    contextWindow = liveMatch?.contextWindow,
                )
            }
        }
        return out
    }

    /** 解析 `dsh-bot` 当前默认模型（优先 `/botmode/api/models` 的 `default`，其次普通目录 `defaultModel`）。 */
    fun resolveDefaultModel(
        botCatalog: BotModeModels.BotModelCatalog?,
        liveCatalog: List<LiveSession.ModelOption>?,
        liveDefault: LiveSession.ModelSelection?,
    ): LiveSession.ModelSelection? {
        val options = toModelOptions(botCatalog, liveCatalog).orEmpty()
        val def = botCatalog?.defaultSelection
        if (def != null && def.isCustom) {
            val match = options.firstOrNull { it.provider == def.provider && it.modelId == def.model }
            return LiveSession.ModelSelection(
                provider = def.provider,
                model = def.model,
                modelName = match?.modelName ?: def.model,
                reasoningEffort = def.reasoningEffort.takeIf { it.isNotBlank() } ?: match?.defaultEffort,
            )
        }
        return liveDefault
    }

    /**
     * 解析指定 BOT 的真实有效模型：
     * - 若 `bot.model.isCustom`，返回该 BOT 绑定的模型（`isFollowingDefault = false`）；
     * - 否则跟随 DSH 默认模型（`isFollowingDefault = true`）。
     */
    fun resolveEffectiveModel(
        bot: BotModeModels.BotInfo?,
        botCatalog: BotModeModels.BotModelCatalog?,
        liveCatalog: List<LiveSession.ModelOption>?,
        liveDefault: LiveSession.ModelSelection?,
    ): EffectiveBotModel {
        val options = toModelOptions(botCatalog, liveCatalog).orEmpty()
        val defSel = resolveDefaultModel(botCatalog, liveCatalog, liveDefault)
        val binding = bot?.model
        if (binding != null && binding.isCustom) {
            val match = options.firstOrNull { it.provider == binding.provider && it.modelId == binding.model }
            val name = match?.modelName ?: binding.model
            val effort = binding.reasoningEffort.takeIf { it.isNotBlank() } ?: match?.defaultEffort
            val sel = LiveSession.ModelSelection(
                provider = binding.provider,
                model = binding.model,
                modelName = name,
                reasoningEffort = effort,
            )
            return EffectiveBotModel(
                selection = sel,
                isFollowingDefault = false,
                displayLabel = name,
            )
        }
        val label = if (defSel != null) "默认 · ${defSel.modelName}" else "DSH 默认"
        return EffectiveBotModel(
            selection = defSel,
            isFollowingDefault = true,
            displayLabel = label,
        )
    }

    /** 解析 `/model <arg>` 中的模型参数（支持 `default` / `默认` 或 `provider/model` 或按 modelId 匹配）。 */
    sealed class ParsedModelSlashArg {
        data object FollowDefault : ParsedModelSlashArg()
        data class Exact(val provider: String, val model: String, val effort: String? = null) : ParsedModelSlashArg()
    }

    fun parseModelSlashArg(
        rawArg: String,
        catalog: List<LiveSession.ModelOption>,
    ): ParsedModelSlashArg? {
        val trimmed = rawArg.trim()
        if (trimmed.isEmpty()) return null
        val parts = trimmed.split(Regex("\\s+")).filter { it.isNotBlank() }
        val head = parts.firstOrNull()?.trim().orEmpty()
        val effort = parts.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
        if (head.equals("default", ignoreCase = true) || head == "默认" || head == "跟随默认") {
            return ParsedModelSlashArg.FollowDefault
        }
        if ('/' in head) {
            val provider = head.substringBefore('/').trim()
            val model = head.substringAfter('/').trim()
            if (provider.isNotEmpty() && model.isNotEmpty()) {
                return ParsedModelSlashArg.Exact(provider, model, effort)
            }
        }
        val matched = catalog.firstOrNull {
            it.modelId.equals(head, ignoreCase = true) || it.modelName.equals(head, ignoreCase = true)
        }
        return matched?.let { ParsedModelSlashArg.Exact(it.provider, it.modelId, effort) }
    }

    /** BOT 工具审批策略归一化（与 `dsh-bot` `host/store.js` 保持一致：`ask` / `always` / `never`）。 */
    fun normalizeApprovalPolicy(raw: String?): String = when (raw?.trim()?.lowercase()) {
        "always", "auto" -> "always"
        "never", "deny" -> "never"
        else -> "ask"
    }

    fun approvalPolicyLabel(raw: String?): String = when (normalizeApprovalPolicy(raw)) {
        "always" -> "始终允许"
        "never" -> "始终拒绝"
        else -> "每次询问"
    }

    fun approvalPolicyDescription(raw: String?): String = when (normalizeApprovalPolicy(raw)) {
        "always" -> "单聊工具调用自动放行，不再弹窗确认（群聊高危操作仍按群规则确认）"
        "never" -> "拒绝所有需要审批的工具调用，只允许只读与安全操作"
        else -> "需要审批的工具调用会推送确认卡片，由你逐次决定"
    }

    /**
     * 构造符合 `dsh-bot` `host/approvals.js:decideQuestion` 契约的 JSON 载荷：
     * `{ "answers": [{ "id": "...", "selected": ["..."], "custom": "..." }] }`
     */
    fun buildQuestionAnswersPayload(
        items: List<BotModeModels.BotQuestionItem>,
        selectedByItemId: Map<String, List<String>>,
        customByItemId: Map<String, String> = emptyMap(),
    ): JsonObject = buildJsonObject {
        put("answers", buildJsonArray {
            items.forEach { item ->
                val selected = selectedByItemId[item.id]
                    .orEmpty()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()
                val custom = customByItemId[item.id]?.trim().orEmpty()
                add(buildJsonObject {
                    put("id", item.id)
                    put("selected", buildJsonArray {
                        selected.forEach { add(JsonPrimitive(it)) }
                    })
                    if (custom.isNotEmpty()) {
                        put("custom", custom)
                    }
                })
            }
        })
    }
}
