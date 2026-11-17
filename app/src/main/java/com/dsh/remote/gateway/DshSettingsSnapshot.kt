package com.dsh.remote.gateway

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * DSH 设置页投影与 Schemastery schema 解析器。
 *
 * 线协议来自 `settings/describe`（`@deepseek-ai/dsh-api-settings-controller`）：
 * - writable / hasDocument
 * - namespaces[]：ns / autoGenerate / schema ({ uid, refs }) / value / base / user / applies / secrets / revision
 */
object DshSettingsSnapshot {
    data class SecretSlot(val path: List<String>, val set: Boolean)

    data class SchemaField(
        val key: String,
        val path: List<String>,
        val type: String, // boolean / number / integer / string / union / object / array / dict / const / unknown
        val description: String = "",
        val role: String = "",
        val defaultValue: JsonElement? = null,
        val min: Double? = null,
        val max: Double? = null,
        val step: Double? = null,
        val constValue: JsonElement? = null,
        val enumOptions: List<String> = emptyList(),
        val children: Map<String, SchemaField> = emptyMap(),
        val deprecated: Boolean = false,
        val experimental: Boolean = false,
    ) {
        val isSecret: Boolean get() = role.equals("secret", ignoreCase = true)
    }

    enum class TabSection(val id: String, val label: String) {
        GENERAL("general", "通用"),
        ACCOUNT("account", "账号"),
        MODELS("models", "模型"),
        AGENT("agent", "Agent 与工具"),
        PLUGINS("plugins", "插件与 MCP"),
        ALL("all", "全部配置"),
    }

    data class Namespace(
        val ns: String,
        val displayName: String,
        val autoGenerate: Boolean,
        val applies: String,
        val revision: Long,
        val secrets: List<SecretSlot>,
        val value: JsonObject,
        val base: JsonObject?,
        val user: JsonObject?,
        val rootSchema: SchemaField? = null,
        val section: TabSection = classifySection(ns),
    )

    data class Value(
        val writable: Boolean,
        val hasDocument: Boolean,
        val namespaces: List<Namespace>,
        val updatedAt: Long = System.currentTimeMillis(),
    ) {
        fun find(ns: String): Namespace? = namespaces.firstOrNull { it.ns == ns }

        /** DSH 官方 `ui-conversation.busyEnter`（排队发送 queue / 插话发送 steer）。 */
        fun busyEnterMode(): String? =
            find("ui-conversation")?.value?.str("busyEnter")?.takeIf { it == "queue" || it == "steer" }

        /** DSH 官方 `permission-presets.defaultPreset`。 */
        fun defaultPermissionPreset(): String? =
            find("permission-presets")?.value?.str("defaultPreset")?.takeIf { it.isNotBlank() }
    }

    fun parse(value: JsonElement): Value {
        if (value !is JsonObject) return Value(false, false, emptyList())
        val writable = value.bool("writable") ?: false
        val hasDocument = value.bool("hasDocument") ?: false
        val namespaces = (value["namespaces"] as? JsonArray).orEmpty().mapNotNull { raw ->
            val o = raw as? JsonObject ?: return@mapNotNull null
            val ns = o.str("ns").orEmpty()
            if (ns.isBlank()) return@mapNotNull null
            val parsedSchema = parseRootSchema(o["schema"])
            Namespace(
                ns = ns,
                displayName = friendlyName(ns),
                autoGenerate = o.bool("autoGenerate") ?: false,
                applies = o.str("applies") ?: "live",
                revision = o.num("revision")?.toLong() ?: 0L,
                secrets = (o["secrets"] as? JsonArray).orEmpty().mapNotNull { s ->
                    val so = s as? JsonObject ?: return@mapNotNull null
                    val path = (so["path"] as? JsonArray).orEmpty().mapNotNull { p ->
                        runCatching { p.jsonPrimitive.content }.getOrNull()
                    }
                    if (path.isEmpty()) null else SecretSlot(path, so.bool("set") ?: false)
                },
                value = o["value"] as? JsonObject ?: JsonObject(emptyMap()),
                base = o["base"] as? JsonObject,
                user = o["user"] as? JsonObject,
                rootSchema = parsedSchema,
                section = classifySection(ns),
            )
        }
        return Value(writable, hasDocument, namespaces)
    }

    /** 解析 Schemastery 序列化格式 `{ uid, refs: { "id": { type, meta, dict, list, inner, value } } }`。 */
    internal fun parseRootSchema(raw: JsonElement?): SchemaField? {
        val obj = raw as? JsonObject ?: return null
        val uid = obj["uid"]?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }
        val refs = obj["refs"] as? JsonObject
        if (uid != null && refs != null) {
            return resolveRef(uid, refs, key = "", path = emptyList(), depth = 0)
        }
        return resolveNode(obj, refs, key = "", path = emptyList(), depth = 0)
    }

    private fun resolveRef(
        uid: String,
        refs: JsonObject,
        key: String,
        path: List<String>,
        depth: Int,
    ): SchemaField? {
        if (depth > 8) return null
        val node = refs[uid] as? JsonObject ?: return null
        return resolveNode(node, refs, key, path, depth)
    }

    private fun resolveNode(
        node: JsonObject,
        refs: JsonObject?,
        key: String,
        path: List<String>,
        depth: Int,
    ): SchemaField {
        val type = node.str("type") ?: "unknown"
        val meta = node["meta"] as? JsonObject
        val desc = meta.str("description") ?: ""
        val role = meta.str("role") ?: ""
        val defaultVal = meta?.get("default")
        val min = meta?.num("min")
        val max = meta?.num("max")
        val step = meta?.num("step")
        val badges = (meta?.get("badges") as? JsonArray).orEmpty().mapNotNull {
            (it as? JsonObject).str("text")
        }

        if (type == "object") {
            val dict = node["dict"] as? JsonObject ?: JsonObject(emptyMap())
            val children = linkedMapOf<String, SchemaField>()
            for ((k, v) in dict) {
                val childPath = path + k
                val child = when {
                    v is JsonPrimitive && refs != null -> resolveRef(v.content, refs, k, childPath, depth + 1)
                    v is JsonObject -> resolveNode(v, refs, k, childPath, depth + 1)
                    else -> null
                }
                if (child != null) children[k] = child
            }
            return SchemaField(
                key = key,
                path = path,
                type = type,
                description = desc,
                role = role,
                defaultValue = defaultVal,
                children = children,
                deprecated = "deprecated" in badges,
                experimental = "experimental" in badges,
            )
        }

        if (type == "union") {
            val listArr = node["list"] as? JsonArray ?: JsonArray(emptyList())
            val enumOpts = mutableListOf<String>()
            var resolvedType = "union"
            for (entry in listArr) {
                val sub = when {
                    entry is JsonPrimitive && refs != null -> resolveRef(entry.content, refs, key, path, depth + 1)
                    entry is JsonObject -> resolveNode(entry, refs, key, path, depth + 1)
                    else -> null
                }
                if (sub != null) {
                    if (sub.type == "const" && sub.constValue is JsonPrimitive) {
                        enumOpts += sub.constValue.content
                    } else if (sub.type != "null" && resolvedType == "union") {
                        resolvedType = sub.type
                    }
                }
            }
            return SchemaField(
                key = key,
                path = path,
                type = if (enumOpts.isNotEmpty()) "union" else resolvedType,
                description = desc,
                role = role,
                defaultValue = defaultVal,
                min = min,
                max = max,
                step = step,
                enumOptions = enumOpts,
                deprecated = "deprecated" in badges,
                experimental = "experimental" in badges,
            )
        }

        return SchemaField(
            key = key,
            path = path,
            type = type,
            description = desc,
            role = role,
            defaultValue = defaultVal,
            min = min,
            max = max,
            step = step,
            constValue = node["value"],
            deprecated = "deprecated" in badges,
            experimental = "experimental" in badges,
        )
    }

    fun classifySection(ns: String): TabSection = when {
        ns == "settings" || ns == "ui-conversation" || ns == "permission-presets" ||
            ns == "developer-tools" || ns.startsWith("session-log") || ns == "i18n" ||
            ns == "locale" || ns.startsWith("ui-settings") -> TabSection.GENERAL
        ns.contains("account") -> TabSection.ACCOUNT
        ns.startsWith("llm") || ns.contains("default-model") -> TabSection.MODELS
        ns in setOf(
            "agent-loop", "agent-preset-registry", "agent-instructions",
            "subagent", "subagent-model-selection", "shell",
            "web-search", "web-fetch", "compaction", "plan-mode",
        ) || ns.startsWith("dsh-tool-") || ns.startsWith("tool-") -> TabSection.AGENT
        ns.contains("plugin") || ns.contains("mcp") || ns.contains("market") -> TabSection.PLUGINS
        else -> TabSection.ALL
    }

    /** 常见 ns → 中文设置分类；未知 ns 原样显示，避免编造名称。 */
    private fun friendlyName(ns: String): String = when {
        ns.equals("ui-conversation", true) -> "对话与投递"
        ns.equals("permission-presets", true) -> "默认权限预设"
        ns.equals("developer-tools", true) -> "代码工作视图"
        ns.equals("session-log-deepseek", true) -> "Session Log 上传"
        ns.equals("llm-deepseek", true) -> "DeepSeek API 提供方"
        ns.equals("llm-deepseek-account", true) -> "DeepSeek 账号模型"
        ns.equals("llm-pi-ai", true) -> "第三方 / 自定义模型"
        ns.equals("agent-default-model", true) -> "默认模型配置"
        ns.equals("deepseek-account", true) -> "DeepSeek 账号"
        ns.equals("onboarding-settings", true) || ns.equals("account-onboarding", true) -> "账号引导设置"
        ns.equals("agent-preset-registry", true) -> "Agent 预设"
        ns.equals("agent-loop", true) -> "Agent 循环"
        ns.equals("agent-instructions", true) -> "项目指令"
        ns.equals("subagent", true) -> "子智能体限制"
        ns.equals("subagent-model-selection", true) -> "子智能体可用模型"
        ns.equals("shell", true) -> "终端 (Shell)"
        ns.equals("web-search", true) -> "网页搜索"
        ns.equals("web-fetch", true) -> "网页获取"
        ns.equals("plugin-manager", true) -> "插件管理"
        ns.equals("mcp-manager", true) -> "MCP 服务"
        ns.equals("api-gateway", true) -> "网关传输"
        ns.equals("settings", true) -> "通用设置"
        else -> ns
    }

    /** 从 DSH value 中找第一个可读标量，供摘要展示。 */
    fun summary(ns: Namespace, keys: List<String>): String? {
        for (key in keys) {
            val v = ns.value[key] ?: continue
            scalar(v)?.let { return it }
        }
        return null
    }

    fun scalar(v: JsonElement?): String? = when (v) {
        is JsonPrimitive -> when {
            v.isString -> v.content.takeIf { it.isNotEmpty() }
            else -> v.content
        }
        is JsonArray -> v.joinToString(", ") { scalar(it) ?: "•" }.takeIf { it.isNotBlank() }
        is JsonObject -> v.entries.take(3).joinToString(", ") { (k, value) ->
            "$k=${scalar(value) ?: "…"}"
        }.takeIf { it.isNotBlank() }
        else -> null
    }

    private fun JsonObject?.str(key: String): String? =
        this?.get(key)?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }

    private fun JsonObject?.bool(key: String): Boolean? =
        this?.get(key)?.let { runCatching { it.jsonPrimitive.booleanOrNull }.getOrNull() }

    private fun JsonObject?.num(key: String): Double? =
        this?.get(key)?.let { runCatching { it.jsonPrimitive.doubleOrNull }.getOrNull() }
}
