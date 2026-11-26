package com.dsh.remote.gateway

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 斜杠指令端点适配的回归测试。
 *
 * 背景：0.2.x 网关没有 `session/command`（只有 `commands/execute`），打过去 carrier 回
 * `HTTP 404 … not found`，表现为「指令失败：HTTP404 from /api/session/command: not found」。
 */
class CommandRpcTest {

    private fun obj(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test
    fun `new endpoint args use flat agentId line submittedAttachments`() {
        val args = CommandRpc.newArgs("sess-1", "/plan 重构登录", listOf("rcpt-1", "rcpt-2"))
        assertEquals("commands/execute", CommandRpc.ENDPOINT_NEW)
        assertEquals("sess-1", args["agentId"]!!.jsonPrimitive.content)
        assertEquals("/plan 重构登录", args["line"]!!.jsonPrimitive.content)
        assertNull(args["request"])
        val atts = Json.parseToJsonElement(args["submittedAttachments"].toString())
        val first = (atts as kotlinx.serialization.json.JsonArray)[0].jsonObject
        assertEquals("file", first["type"]!!.jsonPrimitive.content)
        assertEquals("rcpt-1", first["receiptId"]!!.jsonPrimitive.content)
    }

    @Test
    fun `new endpoint args always carry submittedAttachments because the descriptor requires it`() {
        val args = CommandRpc.newArgs("sess-1", "/help", emptyList())
        // 省略会得到 gateway/arguments-invalid: missing "submittedAttachments"。
        val atts = args["submittedAttachments"] as kotlinx.serialization.json.JsonArray
        assertTrue(atts.isEmpty())
        assertEquals(3, args.size)
    }

    @Test
    fun `legacy endpoint args keep the request envelope`() {
        val args = CommandRpc.legacyArgs("sess-2", "/permission read-only", listOf("rcpt-9"))
        val request = args["request"]!!.jsonObject
        assertEquals("sess-2", request["sessionId"]!!.jsonPrimitive.content)
        assertEquals("/permission read-only", request["line"]!!.jsonPrimitive.content)
        val atts = request["attachments"] as kotlinx.serialization.json.JsonArray
        assertEquals(1, atts.size)
        assertEquals("rcpt-9", atts[0].jsonObject["receiptId"]!!.jsonPrimitive.content)
    }

    @Test
    fun `http 404 counts as a missing endpoint`() {
        assertTrue(CommandRpc.isEndpointMissing(404, null, "HTTP 404 from /api/session/command: not found"))
    }

    @Test
    fun `gateway error code counts as a missing endpoint`() {
        assertTrue(CommandRpc.isEndpointMissing(null, "typert/not-found", "typert gateway: commands/execute: missing"))
        assertTrue(CommandRpc.isEndpointMissing(null, "unknown-endpoint", null))
    }

    @Test
    fun `business failures never trigger an endpoint switch`() {
        // 参数校验失败：不能切端点，否则真实错误被吞掉。
        assertFalse(CommandRpc.isEndpointMissing(null, "validation/error", "line: Expected string"))
        // 实测报文：descriptor 必填字段缺失（曾因省略 submittedAttachments 触发）。
        assertFalse(
            CommandRpc.isEndpointMissing(
                httpStatus = 200,
                errorCode = "gateway/arguments-invalid",
                message = "typert gateway: commands/execute: args fields do not match the descriptor: missing \"submittedAttachments\"",
            )
        )
        // 指令 handler 自己报错：同样不切。
        assertFalse(CommandRpc.isEndpointMissing(null, "command/failed", "commands/execute: /plan handler threw"))
        // 只有 404 才算；502/504 属于链路问题，由 DshRpc 的重连逻辑处理。
        assertFalse(CommandRpc.isEndpointMissing(502, null, "HTTP 502 from /api/commands/execute: gateway down"))
    }

    @Test
    fun `parseHttpStatus reads the carrier message`() {
        assertEquals(404, CommandRpc.parseHttpStatus("HTTP 404 from /api/session/command: not found"))
        assertEquals(502, CommandRpc.parseHttpStatus("RPC /api/commands/execute 连接失败/超时: HTTP 502 Bad Gateway"))
        assertNull(CommandRpc.parseHttpStatus("unknown error"))
        assertNull(CommandRpc.parseHttpStatus(null))
    }

    @Test
    fun `parse understands the new command value shape`() {
        val value = obj("""{"commandId":"cmd-1","result":{"kind":"success","text":"已切换到只读模式"}}""")
        val outcome = CommandRpc.parse(value)
        assertTrue(outcome.resolved)
        assertEquals("success", outcome.kind)
        assertEquals("已切换到只读模式", outcome.text)
    }

    @Test
    fun `parse understands the flat and legacy value shapes`() {
        val flat = CommandRpc.parse(obj("""{"kind":"success","text":"ok"}"""))
        assertTrue(flat.resolved)
        assertEquals("ok", flat.text)

        val legacy = CommandRpc.parse(obj("""{"result":{"kind":"error","text":"参数不合法"}}"""))
        assertTrue(legacy.resolved)
        assertEquals("error", legacy.kind)
        assertEquals("参数不合法", legacy.text)
    }

    @Test
    fun `undefined value means the command name never resolved`() {
        val outcome = CommandRpc.parse(obj("{}"))
        assertFalse(outcome.resolved)
        assertEquals("", outcome.text)
    }
}