package com.dsh.remote.device

import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.BufferedInputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.Executors

/**
 * 本机 DSH 设备桥接与标准 MCP 服务（仅监听 `127.0.0.1` 随机端口 + 随机一次性 Token）。
 *
 * 同时提供两套入口：
 * 1. **标准 MCP Streamable HTTP 服务端（`/mcp`）**：
 *    由本机 DSH 的 `@deepseek-ai/dsh-mcp-client` 自动接入，向模型原生暴露 15 项 `mcp__android__*` 控机工具；
 * 2. **轻量 REST 接口（`/device/...`）**：兼容容器内命令行/脚本直接调试。
 */
object LocalDeviceBridge {

    private const val TAG = "LocalDeviceBridge"
    private const val MAX_BODY_BYTES = 1024 * 1024
    private val json = Json { ignoreUnknownKeys = true }
    private val executor = Executors.newCachedThreadPool()

    data class Endpoint(val port: Int, val token: String) {
        val baseUrl: String get() = "http://127.0.0.1:$port"
        val mcpUrl: String get() = "$baseUrl/mcp"
    }

    private val lock = Any()
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var endpoint: Endpoint? = null
    @Volatile private var appContext: Context? = null
    @Volatile private var mcpSessionId: String = ""

    fun isRunning(): Boolean = serverSocket?.isClosed == false && endpoint != null

    fun ensureStarted(context: Context): Endpoint = synchronized(lock) {
        val cur = endpoint
        val ss = serverSocket
        if (cur != null && ss != null && !ss.isClosed) return cur

        appContext = context.applicationContext
        val token = generateToken()
        mcpSessionId = generateToken().take(24)
        val socket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val ep = Endpoint(port = socket.localPort, token = token)
        serverSocket = socket
        endpoint = ep

        Thread({
            while (!socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                executor.execute { handleClient(client, token) }
            }
        }, "quay-device-bridge").apply {
            isDaemon = true
            start()
        }
        Log.i(TAG, "LocalDeviceBridge started on ${ep.baseUrl} (MCP: ${ep.mcpUrl})")
        ep
    }

    fun stop() = synchronized(lock) {
        runCatching { serverSocket?.close() }
        serverSocket = null
        endpoint = null
    }

    private fun handleClient(socket: Socket, expectedToken: String) {
        socket.use { s ->
            s.soTimeout = 30_000
            val input = BufferedInputStream(s.getInputStream())
            val output = s.getOutputStream()
            val headerBytes = readUntilHeaderEnd(input) ?: return
            val headerText = String(headerBytes, Charsets.UTF_8)
            val lines = headerText.split("\r\n")
            val requestLine = lines.firstOrNull()?.split(' ') ?: return
            if (requestLine.size < 2) return
            val method = requestLine[0].uppercase()
            val path = requestLine[1].substringBefore('?')

            val headers = HashMap<String, String>()
            for (i in 1 until lines.size) {
                val idx = lines[i].indexOf(':')
                if (idx > 0) {
                    headers[lines[i].substring(0, idx).trim().lowercase()] = lines[i].substring(idx + 1).trim()
                }
            }

            // 强制令牌校验（防同机未授权进程访问）
            val authToken = headers["x-quay-token"]
                ?: headers["authorization"]?.removePrefix("Bearer ")?.trim()
            if (authToken != expectedToken) {
                writeJson(output, 401, buildJsonObject { put("ok", false); put("error", "unauthorized") })
                return
            }

            val contentLength = headers["content-length"]?.toIntOrNull()?.coerceIn(0, MAX_BODY_BYTES) ?: 0
            val bodyText = if (contentLength > 0) {
                val buf = ByteArray(contentLength)
                var read = 0
                while (read < contentLength) {
                    val n = input.read(buf, read, contentLength - read)
                    if (n <= 0) break
                    read += n
                }
                String(buf, 0, read, Charsets.UTF_8)
            } else {
                ""
            }

            val ctx = appContext
            if (ctx == null) {
                writeJson(output, 503, buildJsonObject { put("ok", false); put("error", "bridge_not_ready") })
                return
            }

            // 1) 标准 MCP Streamable HTTP 端点：/mcp
            if (path == "/mcp" || path == "/mcp/") {
                val reply = AndroidMcpHandler.handleHttp(
                    method = method,
                    rawBody = bodyText,
                    sessionId = mcpSessionId.ifEmpty { "quaybot-mcp" },
                    executor = AndroidMcpHandler.AndroidToolExecutor(ctx),
                )
                writeHttpReply(output, reply)
                return
            }

            // 2) 兼容轻量 REST 接口：/device/*
            val (status, resp) = route(ctx, method, path, bodyText)
            writeJson(output, status, resp)
        }
    }

    private fun route(context: Context, method: String, path: String, bodyText: String): Pair<Int, JsonObject> {
        val body = runCatching {
            if (bodyText.isBlank()) null else json.parseToJsonElement(bodyText) as? JsonObject
        }.getOrNull()

        return when {
            method == "GET" && path == "/device/status" -> {
                val st = DevicePermissionManager.inspect(context)
                200 to buildJsonObject {
                    put("ok", true)
                    put("accessibility", st.accessibilityEnabled)
                    put("allFilesAccess", st.allFilesAccess)
                    put("ignoreBatteryOptimizations", st.ignoreBatteryOptimizations)
                    put("overlay", st.overlayAllowed)
                    put("notificationListener", st.notificationListenerEnabled)
                    put("usageStats", st.usageStatsAllowed)
                    put("writeSettings", st.writeSettingsAllowed)
                    put("installPackages", st.installPackagesAllowed)
                    put("exactAlarm", st.exactAlarmAllowed)
                    put("shizukuInstalled", st.shizukuInstalled)
                }
            }
            method == "GET" && path == "/device/ui-tree" -> {
                val svc = QuayAccessibilityService.instance
                    ?: return 403 to buildJsonObject { put("ok", false); put("error", "accessibility_not_enabled") }
                200 to buildJsonObject {
                    put("ok", true)
                    put("tree", svc.dumpUiTree())
                }
            }
            method == "POST" && path == "/device/tap" -> {
                if (DeviceControlOverlay.isEmergencyStopped()) {
                    return 423 to buildJsonObject { put("ok", false); put("error", "user_emergency_stopped") }
                }
                val svc = QuayAccessibilityService.instance
                    ?: return 403 to buildJsonObject { put("ok", false); put("error", "accessibility_not_enabled") }
                val x = body?.get("x")?.jsonPrimitive?.floatOrNull
                val y = body?.get("y")?.jsonPrimitive?.floatOrNull
                if (x == null || y == null) {
                    return 400 to buildJsonObject { put("ok", false); put("error", "missing_x_or_y") }
                }
                val dur = body["durationMs"]?.jsonPrimitive?.longOrNull ?: 60L
                DeviceControlOverlay.showAction(context, "点击 (${x.toInt()}, ${y.toInt()})")
                val ok = svc.performTap(x, y, dur)
                200 to buildJsonObject { put("ok", ok) }
            }
            method == "POST" && path == "/device/swipe" -> {
                if (DeviceControlOverlay.isEmergencyStopped()) {
                    return 423 to buildJsonObject { put("ok", false); put("error", "user_emergency_stopped") }
                }
                val svc = QuayAccessibilityService.instance
                    ?: return 403 to buildJsonObject { put("ok", false); put("error", "accessibility_not_enabled") }
                val x1 = body?.get("x1")?.jsonPrimitive?.floatOrNull
                val y1 = body?.get("y1")?.jsonPrimitive?.floatOrNull
                val x2 = body?.get("x2")?.jsonPrimitive?.floatOrNull
                val y2 = body?.get("y2")?.jsonPrimitive?.floatOrNull
                if (x1 == null || y1 == null || x2 == null || y2 == null) {
                    return 400 to buildJsonObject { put("ok", false); put("error", "missing_swipe_coords") }
                }
                val dur = body["durationMs"]?.jsonPrimitive?.longOrNull ?: 300L
                DeviceControlOverlay.showAction(context, "滑动屏幕")
                val ok = svc.performSwipe(x1, y1, x2, y2, dur)
                200 to buildJsonObject { put("ok", ok) }
            }
            method == "POST" && path == "/device/input-text" -> {
                if (DeviceControlOverlay.isEmergencyStopped()) {
                    return 423 to buildJsonObject { put("ok", false); put("error", "user_emergency_stopped") }
                }
                val svc = QuayAccessibilityService.instance
                    ?: return 403 to buildJsonObject { put("ok", false); put("error", "accessibility_not_enabled") }
                val text = body?.get("text")?.jsonPrimitive?.contentOrNull ?: ""
                DeviceControlOverlay.showAction(context, "输入文本")
                val res = svc.inputTextToFocused(text)
                200 to buildJsonObject {
                    put("ok", res.ok)
                    put("method", res.method)
                    if (res.error != null) put("error", res.error)
                }
            }
            method == "POST" && path == "/device/global-action" -> {
                if (DeviceControlOverlay.isEmergencyStopped()) {
                    return 423 to buildJsonObject { put("ok", false); put("error", "user_emergency_stopped") }
                }
                val svc = QuayAccessibilityService.instance
                    ?: return 403 to buildJsonObject { put("ok", false); put("error", "accessibility_not_enabled") }
                val action = body?.get("action")?.jsonPrimitive?.contentOrNull.orEmpty()
                DeviceControlOverlay.showAction(context, "系统按键: $action")
                val ok = svc.performNamedGlobalAction(action)
                200 to buildJsonObject { put("ok", ok) }
            }
            method == "GET" && path == "/device/notifications" -> {
                if (!DevicePermissionManager.isNotificationListenerEnabled(context)) {
                    return 403 to buildJsonObject { put("ok", false); put("error", "notification_listener_not_enabled") }
                }
                val items = QuayNotificationListenerService.snapshot(30)
                200 to buildJsonObject {
                    put("ok", true)
                    put("items", buildJsonArray {
                        for (n in items) {
                            add(buildJsonObject {
                                put("packageName", n.packageName)
                                put("title", n.title)
                                put("text", n.text)
                                put("postTime", n.postTime)
                            })
                        }
                    })
                }
            }
            method == "POST" && path == "/device/launch-app" -> {
                val pkg = body?.get("packageName")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (pkg.isBlank()) {
                    return 400 to buildJsonObject { put("ok", false); put("error", "missing_packageName") }
                }
                val intent = context.packageManager.getLaunchIntentForPackage(pkg)
                    ?: return 404 to buildJsonObject { put("ok", false); put("error", "app_not_found") }
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val ok = runCatching { context.startActivity(intent); true }.getOrDefault(false)
                200 to buildJsonObject { put("ok", ok) }
            }
            else -> 404 to buildJsonObject { put("ok", false); put("error", "not_found") }
        }
    }

    private fun readUntilHeaderEnd(input: BufferedInputStream): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        var matched = 0
        val sep = byteArrayOf('\r'.code.toByte(), '\n'.code.toByte(), '\r'.code.toByte(), '\n'.code.toByte())
        while (out.size() < 16 * 1024) {
            val b = input.read()
            if (b == -1) return null
            out.write(b)
            matched = if (b.toByte() == sep[matched]) matched + 1 else if (b.toByte() == sep[0]) 1 else 0
            if (matched == sep.size) return out.toByteArray()
        }
        return null
    }

    private fun writeHttpReply(output: OutputStream, reply: AndroidMcpHandler.HttpReply) {
        val bodyBytes = reply.body?.toByteArray(Charsets.UTF_8) ?: ByteArray(0)
        val reason = httpReason(reply.statusCode)
        val sb = StringBuilder()
        sb.append("HTTP/1.1 ").append(reply.statusCode).append(' ').append(reason).append("\r\n")
        if (bodyBytes.isNotEmpty()) {
            sb.append("Content-Type: application/json; charset=utf-8\r\n")
        }
        sb.append("Content-Length: ").append(bodyBytes.size).append("\r\n")
        for ((k, v) in reply.extraHeaders) {
            sb.append(k).append(": ").append(v).append("\r\n")
        }
        sb.append("Connection: close\r\n\r\n")
        output.write(sb.toString().toByteArray(Charsets.US_ASCII))
        if (bodyBytes.isNotEmpty()) {
            output.write(bodyBytes)
        }
        output.flush()
    }

    private fun writeJson(output: OutputStream, status: Int, obj: JsonObject) {
        writeHttpReply(output, AndroidMcpHandler.HttpReply(statusCode = status, body = obj.toString()))
    }

    private fun httpReason(status: Int): String = when (status) {
        200 -> "OK"
        202 -> "Accepted"
        204 -> "No Content"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        403 -> "Forbidden"
        404 -> "Not Found"
        405 -> "Method Not Allowed"
        423 -> "Locked"
        503 -> "Service Unavailable"
        else -> "Error"
    }

    private fun generateToken(): String {
        val bytes = ByteArray(24)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
