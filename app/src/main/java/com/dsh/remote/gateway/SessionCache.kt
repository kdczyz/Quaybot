package com.dsh.remote.gateway

import android.content.Context
import com.dsh.remote.gateway.ChatTranscript.ChatItem
import com.dsh.remote.gateway.ChatTranscript.Kind
import com.dsh.remote.gateway.ChatTranscript.ToolInfo
import com.dsh.remote.gateway.ChatTranscript.ToolStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/**
 * 会话消息本地缓存：把最近打开过的会话消息存到本机文件，下次切会话时先显示
 * 缓存内容（秒开），再由 follow 流拉取最新数据刷新。减少每次切会话都要等
 * 网关回 snapshot 的时间。设置里可开关、可改上限、可清缓存。
 */
class SessionCache(context: Context) {
    private val prefs = context.getSharedPreferences("dsh_cache", Context.MODE_PRIVATE)
    private val dir = File(context.filesDir, "session_cache").apply { mkdirs() }
    private val json = Json { ignoreUnknownKeys = true }

    var isEnabled: Boolean
        get() = prefs.getBoolean("enabled", true)
        set(v) { prefs.edit().putBoolean("enabled", v).apply() }

    var maxSessions: Int
        get() = prefs.getInt("max_sessions", 100)
        set(v) { prefs.edit().putInt("max_sessions", v).apply() }

    fun fileFor(sessionId: String): File = File(dir, sessionId.replace('/', '_') + ".json")

    fun save(sessionId: String, items: List<ChatItem>) {
        if (!isEnabled || sessionId.isBlank() || items.isEmpty()) return
        runCatching {
            val arr = buildJsonArray {
                items.forEach { it ->
                    add(buildJsonObject {
                        put("kind", JsonPrimitive(it.kind.name))
                        put("seq", JsonPrimitive(it.seq))
                        put("key", JsonPrimitive(it.key))
                        put("text", JsonPrimitive(it.text))
                        put("reasoning", JsonPrimitive(it.reasoning))
                        put("interrupted", JsonPrimitive(it.interrupted))
                        it.tool?.let { t ->
                            put("tool", buildJsonObject {
                                put("callId", JsonPrimitive(t.callId))
                                put("name", JsonPrimitive(t.name))
                                put("arguments", JsonPrimitive(t.arguments))
                            })
                        }
                        put("toolStatus", JsonPrimitive(it.toolStatus.name))
                        put("toolResult", JsonPrimitive(it.toolResult))
                        put("toolError", JsonPrimitive(it.toolError))
                        put("images", JsonPrimitive(it.images))
                        put("contextKind", JsonPrimitive(it.contextKind))
                        put("contextDetail", JsonPrimitive(it.contextDetail))
                    })
                }
            }
            fileFor(sessionId).writeText(arr.toString())
            enforceLimit()
        }
    }

    fun load(sessionId: String): List<ChatItem>? {
        if (!isEnabled || sessionId.isBlank()) return null
        val f = fileFor(sessionId)
        if (!f.exists()) return null
        return runCatching {
            val arr = json.parseToJsonElement(f.readText()).jsonArray
            arr.mapNotNull { el ->
                runCatching {
                    val o = el.jsonObject
                    val kind = runCatching { Kind.valueOf(o["kind"]?.jsonPrimitive?.content ?: "Context") }.getOrDefault(Kind.Context)
                    val status = runCatching { ToolStatus.valueOf(o["toolStatus"]?.jsonPrimitive?.content ?: "RUNNING") }.getOrDefault(ToolStatus.RUNNING)
                    val toolObj = o["tool"] as? JsonObject
                    ChatItem(
                        kind = kind,
                        seq = o["seq"]?.jsonPrimitive?.intOrNull ?: 0,
                        key = o["key"]?.jsonPrimitive?.content ?: "",
                        text = o["text"]?.jsonPrimitive?.content ?: "",
                        reasoning = o["reasoning"]?.jsonPrimitive?.content ?: "",
                        streaming = false,
                        interrupted = o["interrupted"]?.jsonPrimitive?.content == "true",
                        tool = toolObj?.let {
                            ToolInfo(
                                callId = it["callId"]?.jsonPrimitive?.content ?: "",
                                name = it["name"]?.jsonPrimitive?.content ?: "",
                                arguments = it["arguments"]?.jsonPrimitive?.content ?: "",
                            )
                        },
                        toolStatus = status,
                        toolResult = o["toolResult"]?.jsonPrimitive?.content ?: "",
                        toolError = o["toolError"]?.jsonPrimitive?.content == "true",
                        images = o["images"]?.jsonPrimitive?.intOrNull ?: 0,
                        contextKind = o["contextKind"]?.jsonPrimitive?.content ?: "",
                        contextDetail = o["contextDetail"]?.jsonPrimitive?.content ?: "",
                    )
                }.getOrNull()
            }.takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    private fun enforceLimit() {
        val max = maxSessions.coerceAtLeast(1)
        val files = dir.listFiles()?.sortedByDescending { it.lastModified() } ?: return
        if (files.size > max) {
            files.drop(max).forEach { runCatching { it.delete() } }
        }
    }

    fun count(): Int = dir.listFiles()?.size ?: 0

    fun sizeBytes(): Long = dir.listFiles()?.sumOf { it.length() } ?: 0L

    fun usageText(): String {
        val bytes = sizeBytes()
        val mb = if (bytes >= 1024 * 1024) "%.1f MB".format(bytes / 1024.0 / 1024.0)
        else if (bytes >= 1024) "${bytes / 1024} KB" else "$bytes B"
        return "$mb · ${count()} 个会话"
    }

    fun clearAll() {
        dir.listFiles()?.forEach { runCatching { it.delete() } }
    }
}
