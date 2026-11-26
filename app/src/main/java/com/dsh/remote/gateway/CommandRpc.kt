package com.dsh.remote.gateway

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 斜杠指令的 Typert Remote 端点适配（纯逻辑，可单测）。
 *
 * DSH 0.2.x 内核把指令执行拆进独立 `commands` 插件：
 * - 目录：`commands/list` → `{ agentId }`
 * - 执行：`commands/execute` → `{ agentId, line, submittedAttachments[] }`
 *
 * 只有更早的内核（以及部分分支）才提供 `session/command`，参数是 `{ request: { sessionId, line, attachments[] } }`。
 * 对 0.2.2 网关打 `session/command`，Typert 找不到注册端点，HTTP carrier 直接回 `404 not found`，
 * 客户端看到的就是 “HTTP 404 from /api/session/command: not found”，指令因此发不出去。
 * 这里把两代端点的参数形状、端点缺失判定与返回值解析收敛到一处，供 [LiveSession] 自适应调用。
 */
object CommandRpc {

    /** 0.2.x 内核：独立 `commands` 插件的执行端点。 */
    const val ENDPOINT_NEW: String = "commands/execute"

    /** 旧内核：`sessionController` 上的执行端点。 */
    const val ENDPOINT_OLD: String = "session/command"

    /**
     * 新端点参数：`{ agentId, line, submittedAttachments[] }`（附件是文件回执）。
     *
     * `submittedAttachments` 在该端点的 descriptor 里是**必填**字段：省略会被网关拒绝成
     * `gateway/arguments-invalid: args fields do not match the descriptor: missing "submittedAttachments"`，
     * 所以无附件时也必须发空数组。
     */
    fun newArgs(agentId: String, line: String, receiptIds: List<String>): JsonObject = buildJsonObject {
        put("agentId", agentId)
        put("line", line)
        put("submittedAttachments", attachments(receiptIds))
    }

    /** 旧端点参数：`{ request: { sessionId, line, attachments[] } }`。 */
    fun legacyArgs(sessionId: String, line: String, receiptIds: List<String>): JsonObject = buildJsonObject {
        put("request", buildJsonObject {
            put("sessionId", sessionId)
            put("line", line)
            if (receiptIds.isNotEmpty()) put("attachments", attachments(receiptIds))
        })
    }

    private fun attachments(receiptIds: List<String>): JsonArray = buildJsonArray {
        receiptIds.forEach { id ->
            add(buildJsonObject {
                put("type", "file")
                put("receiptId", id)
            })
        }
    }

    /**
     * 只有「端点不存在」才允许切换端点重试一次：
     * - Typert 未注册端点 → carrier 回 HTTP 404（正文 `not found`）；
     * - 网关自己也可能回带 `not-found` / `unknown-endpoint` 一类错误码的失败信封。
     * 业务失败（指令 handler 报错、参数校验失败）绝不能触发切换，否则会把真实错误吞掉。
     */
    fun isEndpointMissing(httpStatus: Int?, errorCode: String?, message: String?): Boolean {
        if (httpStatus == 404) return true
        val code = errorCode?.lowercase().orEmpty()
        if (code.isNotEmpty() &&
            (code.contains("not-found") || code.contains("notfound") ||
                code.contains("unknown-endpoint") || code.contains("missing-endpoint"))
        ) {
            return true
        }
        val msg = message?.lowercase().orEmpty()
        if (msg.isEmpty()) return false
        val mentionsEndpoint = msg.contains("/api/$ENDPOINT_NEW") || msg.contains("/api/$ENDPOINT_OLD") ||
            msg.contains(ENDPOINT_NEW) || msg.contains(ENDPOINT_OLD)
        if (!mentionsEndpoint) return false
        return msg.contains("not found") || msg.contains("notfound") || msg.contains("404")
    }

    /** 从 `HTTP 404 from /api/…: not found` 这类文案里取状态码。 */
    fun parseHttpStatus(message: String?): Int? {
        if (message.isNullOrBlank()) return null
        val m = Regex("""HTTP\s*(\d{3})""").find(message) ?: return null
        return m.groupValues.getOrNull(1)?.toIntOrNull()
    }

    /**
     * Host 返回的 `value` 解析结果。
     * @property kind 服务端归一化结果类别：`success` / `error`；空串表示没拿到结果类别。
     * @property text 面向用户的结果文案。
     * @property resolved 服务端是否真的解析到指令（`commands/execute` 对未知名字/语法返回 `undefined`）。
     */
    data class Outcome(val kind: String, val text: String, val resolved: Boolean)

    /**
     * 解析 `commands/execute` 的返回值：
     * - 新端点：`{ commandId, result: { kind, text, sourceEventSeq? } }`
     * - 旧端点：可能是 `{ result: { kind, text } }`，也可能直接是 `{ kind, text }`
     * - `value` 为空对象 = 服务端返回了 `undefined`（指令名或语法没命中），属于解析失败而不是执行成功。
     */
    fun parse(value: JsonObject): Outcome {
        if (value.isEmpty()) return Outcome(kind = "", text = "", resolved = false)
        val result = value["result"] as? JsonObject ?: value
        val kind = (result["kind"] as? JsonPrimitive)?.content.orEmpty()
        val text = (result["text"] as? JsonPrimitive)?.content
            ?: (value["message"] as? JsonPrimitive)?.content
            ?: ""
        return Outcome(kind = kind, text = text, resolved = true)
    }
}