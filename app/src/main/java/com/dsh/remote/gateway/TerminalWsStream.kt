package com.dsh.remote.gateway

import com.dsh.remote.net.E2eSession
import com.dsh.remote.net.E2eWebSocket
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.atomic.AtomicBoolean

private val TERMINAL_JSON = Json { ignoreUnknownKeys = true }

/** 宿主终端 `ready` 帧：cwd 为 Bot 工作区目录，cols/rows 为 PTY 实际尺寸。 */
data class TerminalReadyInfo(
    val cwd: String = "",
    val sessionId: String = "",
    val cols: Int = 0,
    val rows: Int = 0,
    val fallback: Boolean = false,
)

/** 宿主终端 WebSocket 的文本协议帧。 */
internal sealed interface TerminalWsMessage {
    data class Data(val data: String) : TerminalWsMessage
    data class Ready(val info: TerminalReadyInfo) : TerminalWsMessage
    data class Exit(val exitCode: Int?, val signal: String?) : TerminalWsMessage
    object Pong : TerminalWsMessage
    object Ignored : TerminalWsMessage
}

/** 解析宿主 `modules/terminal/host.js` 发送的 JSON 文本帧；未知类型/坏帧返回 null。 */
internal fun parseTerminalWsMessage(raw: String): TerminalWsMessage? {
    val obj = try {
        TERMINAL_JSON.parseToJsonElement(raw).jsonObject
    } catch (_: Throwable) {
        return null
    }
    return when (obj.str("type")) {
        "data" -> {
            val data = obj.str("data")
            if (data.isNullOrEmpty()) TerminalWsMessage.Ignored else TerminalWsMessage.Data(data)
        }
        "ready" -> TerminalWsMessage.Ready(
            TerminalReadyInfo(
                cwd = obj.str("cwd").orEmpty(),
                sessionId = obj.str("sessionId").orEmpty(),
                cols = obj.int("cols") ?: 0,
                rows = obj.int("rows") ?: 0,
                fallback = obj.bool("fallback") ?: false,
            ),
        )
        "exit" -> TerminalWsMessage.Exit(obj.int("exitCode"), obj.str("signal"))
        "pong" -> TerminalWsMessage.Pong
        else -> null
    }
}

/** 宿主终端 WebSocket 回调。所有回调都可能来自网络线程，UI 层需切回主线程再更新状态。 */
data class TerminalWsCallbacks(
    val onData: (String) -> Unit = {},
    val onReady: (TerminalReadyInfo) -> Unit = {},
    val onExit: (Int?, String?) -> Unit = { _, _ -> },
    val onState: (Boolean) -> Unit = {},
    val onError: (String) -> Unit = {},
)

/**
 * Bot 工作区终端 WebSocket：连接宿主 `/botmode/api/terminal/ws?botId=..&sessionId=..`。
 *
 * 与虚拟屏流完全独立：不下发画面帧，只传输宿主 PTY 的文本帧。
 * 下行 `{type:'data'|'ready'|'exit'|'pong'}`，上行 `{type:'input'|'resize'|'ping'}`。
 * 支持直连/隧道（Host fence + signed cookie）以及端到端加密通道。
 */
class TerminalWsStream(
    private val client: OkHttpClient,
    private val wsUrl: String,
    private val headers: Map<String, String>,
    private val callbacks: TerminalWsCallbacks,
    private val e2eSession: E2eSession? = null,
) {
    private val closed = AtomicBoolean(false)
    private val open = AtomicBoolean(false)
    private val closeNotified = AtomicBoolean(false)

    @Volatile
    private var socket: WebSocket? = null

    @Volatile
    private var e2eSocket: E2eWebSocket? = null

    private fun notifyClosed(code: Int, reason: String) {
        open.set(false)
        if (!closeNotified.compareAndSet(false, true)) return
        callbacks.onState(false)
        if (!closed.get() && code != 1000) {
            callbacks.onError(reason.ifBlank { "ws closed ($code)" })
        }
    }

    private fun notifyFailure(error: Throwable) {
        open.set(false)
        if (!closeNotified.compareAndSet(false, true)) return
        callbacks.onState(false)
        if (!closed.get()) callbacks.onError(error.message ?: "ws failure")
    }

    private fun handleText(text: String) {
        if (closed.get()) return
        when (val msg = parseTerminalWsMessage(text)) {
            is TerminalWsMessage.Data -> callbacks.onData(msg.data)
            is TerminalWsMessage.Ready -> callbacks.onReady(msg.info)
            is TerminalWsMessage.Exit -> callbacks.onExit(msg.exitCode, msg.signal)
            else -> Unit
        }
    }

    fun connect() {
        if (closed.get()) return
        val e2e = e2eSession
        val relPath = e2e?.wsRelativePath(wsUrl)
        if (e2e != null && relPath != null) {
            val hostHdr = headers["Host"] ?: headers["host"]
            val bridge = E2eWebSocket(
                client = client,
                e2eSession = e2e,
                targetPathAndQuery = relPath,
                hostHeader = hostHdr,
                extraHeaders = headers,
                listener = object : E2eWebSocket.Listener {
                    override fun onOpen(response: Response) {
                        if (closed.get()) return
                        open.set(true)
                        callbacks.onState(true)
                    }

                    override fun onText(text: String) {
                        handleText(text)
                    }

                    override fun onClosed(code: Int, reason: String) {
                        notifyClosed(code, reason)
                    }

                    override fun onFailure(error: Throwable, response: Response?) {
                        notifyFailure(error)
                    }
                },
            )
            e2eSocket = bridge
            socket = bridge.connect()
            if (socket == null) {
                notifyFailure(IllegalStateException("终端连接建立失败"))
            }
            return
        }

        val builder = Request.Builder().url(wsUrl)
        headers.forEach { (k, v) -> builder.header(k, v) }
        socket = client.newWebSocket(builder.build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (closed.get()) {
                    runCatching { webSocket.close(1000, "client-close") }
                    return
                }
                open.set(true)
                callbacks.onState(true)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                handleText(text)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                notifyClosed(code, reason)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                notifyClosed(code, reason)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                notifyFailure(t)
            }
        })
    }

    private fun sendText(text: String): Boolean {
        if (closed.get() || !open.get()) return false
        return try {
            e2eSocket?.sendText(text) ?: socket?.send(text) ?: false
        } catch (_: Throwable) {
            false
        }
    }

    private fun sendJson(obj: JsonObject): Boolean = sendText(obj.toString())

    fun sendInput(data: String): Boolean {
        if (data.isEmpty()) return true
        return sendJson(buildJsonObject {
            put("type", "input")
            put("data", data)
        })
    }

    fun sendResize(cols: Int, rows: Int): Boolean {
        if (cols <= 0 || rows <= 0) return false
        return sendJson(buildJsonObject {
            put("type", "resize")
            put("cols", cols)
            put("rows", rows)
        })
    }

    fun sendPing(): Boolean = sendJson(buildJsonObject { put("type", "ping") })

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        open.set(false)
        runCatching { e2eSocket?.close(1000, "client-close") }
        e2eSocket = null
        runCatching { socket?.close(1000, "client-close") }
        socket = null
    }
}

private fun JsonObject.str(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.int(key: String): Int? =
    (this[key] as? JsonPrimitive)?.intOrNull

private fun JsonObject.bool(key: String): Boolean? =
    (this[key] as? JsonPrimitive)?.booleanOrNull
