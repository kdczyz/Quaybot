package com.dsh.remote.net

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * DSH `/api/remote.mux` 多路复用客户端（对齐 dsh-Go `DshMux` 线协议）。
 *
 * 帧（JSON 文本，每条 WS 消息一帧）：
 *   client→host  {"type":"open","streamId":"<uuid>","endpoint":"…","payload":{"args":{…}}}
 *                {"type":"item","streamId":..,"value":..}      上行 item
 *                {"type":"end","streamId":..}                  上行半关
 *                {"type":"cancel","streamId":..}
 *   host→client  {"type":"item","streamId":..,"value":..}
 *                {"type":"end","streamId":..}
 *                {"type":"error","streamId":..,"error":{code,message,details}}
 *
 * 每个连接代际先 open `$events`（args={}），其第一个 item 必须是
 * {"type":"ready","clientId":..,"host":{"home":..}}——收到即代际建立。
 */
class DshMux(
    private val cookieProvider: () -> String?,
    private val hostHeader: String,
    private val localPort: Int,
    private val cookieJar: MemoryCookieJar,
    /** Remote Gateway 直连基址（可含挂载前缀）；SSH 隧道为 null。 */
    private val baseUrl: String? = null,
) {
    companion object {
        const val EVENTS = "\$events"
        val json = Json { ignoreUnknownKeys = true }
    }

    enum class State { IDLE, CONNECTING, READY, RECONNECTING, CLOSED }

    data class Generation(val number: Int, val clientId: String, val home: String)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(State.IDLE)
    val state: StateFlow<State> = _state
    private val _generation = MutableStateFlow<Generation?>(null)
    val generation: StateFlow<Generation?> = _generation

    private val _events = MutableSharedFlow<JsonObject>(extraBufferCapacity = 512)
    val events: SharedFlow<JsonObject> = _events

    private val _ready = MutableSharedFlow<Generation>(extraBufferCapacity = 8, replay = 1)
    val onReady: SharedFlow<Generation> = _ready

    /** 每次重连成功（第二个及之后的 READY 代际）都会发出；UI/LiveSession 据此 resync。 */
    private val _reconnected = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    val onReconnected: SharedFlow<Unit> = _reconnected

    private var ws: GatewayWebSocket? = null
    private var eventsStreamId: String? = null
    private var genCounter = 0
    private var connectJob: Job? = null
    @Volatile private var closed = false

    /** 逻辑流的 item 按流分发 */
    private val streamItems = ConcurrentHashMap<String, MutableSharedFlow<JsonObject>>()
    private val streamEnds = ConcurrentHashMap<String, CompletableDeferred<JsonObject?>>()

    @Volatile private var attempt = 0
    @Volatile private var stopping = false

    fun start() {
        if (connectJob?.isActive == true) return
        stopping = false
        connectJob = scope.launch { reconnectLoop() }
    }

    /** 断线自动重连：指数退避（0.5s→1→2→4→8→10 上限），成功后清零。 */
    private suspend fun reconnectLoop() {
        while (!closed && !stopping) {
            val ok = try { connectOnce() } catch (e: Exception) {
                android.util.Log.w("DshMux", "connect failed: ${e.message}")
                false
            }
            if (ok) { attempt = 0 }
            if (closed || stopping) break
            val cap = listOf(500L, 1000L, 2000L, 4000L, 8000L, 10000L)[minOf(attempt, 5)]
            attempt++
            _state.value = State.RECONNECTING
            android.util.Log.i("DshMux", "reconnect in ${cap}ms (attempt $attempt)")
            kotlinx.coroutines.delay(cap + (0..300L).random())
        }
    }

    private suspend fun connectOnce(): Boolean {
        if (closed) return false
        _state.value = State.CONNECTING
        val base = baseUrl?.trimEnd('/')
        val wsBase = base
            ?.replaceFirst("https://", "wss://")
            ?.replaceFirst("http://", "ws://")
            ?: "ws://127.0.0.1:$localPort"
        val url = "$wsBase/api/remote.mux"
        val tunnelHttp = GatewayHttpClient(cookieJar, hostHeader = hostHeader)
        val socket = GatewayWebSocket(GatewayWebSocket.httpClientWithCookies(tunnelHttp, cookieJar), url, hostHeader)
        ws = socket
        val opened = CompletableDeferred<Boolean>()
        val eventsDone = CompletableDeferred<Generation?>()

        val collector = scope.launch {
            socket.events.collect { ev ->
                when (ev) {
                    is GatewayWebSocket.WsEvent.Opened -> {
                        opened.complete(true)
                        eventsStreamId = UUID.randomUUID().toString()
                        val open = buildJsonObject {
                            put("type", "open")
                            put("streamId", eventsStreamId!!)
                            put("endpoint", EVENTS)
                            put("payload", buildJsonObject { put("args", buildJsonObject {}) })
                        }
                        socket.send(open.toString())
                    }
                    is GatewayWebSocket.WsEvent.Text -> handleFrame(ev.text, eventsDone)
                    is GatewayWebSocket.WsEvent.Closed -> {
                        opened.complete(false)
                        eventsDone.complete(null)
                    }
                    is GatewayWebSocket.WsEvent.Failed -> {
                        opened.complete(false)
                        eventsDone.complete(null)
                    }
                }
            }
        }

        try {
            socket.connect()
            val ok = withTimeoutOrNull(15_000) { opened.await() } ?: false
            if (!ok) {
                runCatching { socket.close() }
                _state.value = State.RECONNECTING
                return false
            }
            val gen = withTimeoutOrNull(15_000) { eventsDone.await() }
            if (gen == null) {
                runCatching { socket.close() }
                _state.value = State.RECONNECTING
                return false
            }
            genCounter += 1
            val g = Generation(genCounter, gen.clientId, gen.home)
            _generation.value = g
            _state.value = State.READY
            _ready.emit(g)
            if (genCounter > 1) _reconnected.emit(Unit)   // 重连成功信号
            // 保持长连：collect 一直挂着收 host 帧；断开时 join 返回 → 交给 reconnectLoop
            collector.join()
            _state.value = State.RECONNECTING
            _generation.value = null
            return true
        } catch (e: Exception) {
            runCatching { socket.close() }
            _state.value = State.RECONNECTING
            return false
        }
    }

    private fun handleFrame(text: String, eventsDone: CompletableDeferred<Generation?>) {
        val frame = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
        val type = frame["type"]?.jsonPrimitive?.content ?: return
        val streamId = frame["streamId"]?.jsonPrimitive?.content
        when (type) {
            "item" -> {
                val value = frame["value"] as? JsonObject ?: JsonObject(emptyMap())
                if (streamId == eventsStreamId) {
                    val t = value["type"]?.jsonPrimitive?.content
                    if (t == "ready") {
                        eventsDone.complete(
                            Generation(
                                genCounter + 1,
                                value["clientId"]?.jsonPrimitive?.content ?: "",
                                (value["host"] as? JsonObject)?.get("home")?.jsonPrimitive?.content ?: ""
                            )
                        )
                    } else {
                        _events.tryEmit(value)
                    }
                } else {
                    streamItems[streamId]?.tryEmit(value)
                }
            }
            "end" -> {
                if (streamId == eventsStreamId) {
                    eventsDone.complete(null)
                } else {
                    streamEnds[streamId]?.complete(null)
                }
            }
            "error" -> {
                val err = frame["error"] as? JsonObject
                if (streamId == eventsStreamId) {
                    eventsDone.complete(null)
                } else {
                    streamEnds[streamId]?.complete(err)
                }
            }
        }
    }

    /** 打开一个逻辑流，返回 item 流与结束帧。 */
    fun open(endpoint: String, args: JsonObject): Pair<SharedFlow<JsonObject>, CompletableDeferred<JsonObject?>> {
        val streamId = UUID.randomUUID().toString()
        val flow = MutableSharedFlow<JsonObject>(extraBufferCapacity = 4096)
        streamItems[streamId] = flow
        val end = CompletableDeferred<JsonObject?>()
        streamEnds[streamId] = end
        val open = buildJsonObject {
            put("type", "open")
            put("streamId", streamId)
            put("endpoint", endpoint)
            put("payload", buildJsonObject { put("args", args) })
        }
        ws?.send(open.toString())
        // 清理：流结束后移除登记
        scope.launch {
            end.await()
            streamItems.remove(streamId)
            streamEnds.remove(streamId)
        }
        return flow to end
    }

    fun cancelStream(streamId: String) {
        val f = buildJsonObject {
            put("type", "cancel")
            put("streamId", streamId)
        }
        ws?.send(f.toString())
    }

    /** 上行半关（end）。 */
    fun endStream(streamId: String) {
        val f = buildJsonObject { put("type", "end"); put("streamId", streamId) }
        ws?.send(f.toString())
    }

    fun close() {
        closed = true
        stopping = true
        connectJob?.cancel()
        ws?.close()
        _state.value = State.CLOSED
    }
}
