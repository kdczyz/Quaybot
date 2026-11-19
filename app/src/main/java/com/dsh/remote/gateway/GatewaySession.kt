package com.dsh.remote.gateway

import com.dsh.remote.net.GatewayHttpClient
import com.dsh.remote.net.GatewayWebSocket
import com.dsh.remote.net.MemoryCookieJar
import com.dsh.remote.ssh.SshTunnelConnector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.concurrent.atomic.AtomicInteger

/**
 * 会话连接管理器：网关 × 会话的运行态。
 * 连接状态机 + \$events 代际（ready 帧）判定 + 简单 JSON 帧收发。
 */
class GatewaySession(
    val entry: GatewayEntry,
) {
    enum class State { IDLE, CONNECTING, CONNECTED, RECONNECTING, FAILED }

    @Serializable
    data class ReadyFrame(val t: String? = null, val v: Int? = null, val home: String? = null) {
        companion object { val json = Json { ignoreUnknownKeys = true } }
        fun parse(text: String): ReadyFrame? = runCatching { json.decodeFromString<ReadyFrame>(text) }.getOrNull()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cookieJar = MemoryCookieJar()
    private val seq = AtomicInteger(0)

    private val _state = MutableStateFlow(State.IDLE)
    val state: StateFlow<State> = _state

    private val _incoming = MutableStateFlow<String?>(null)
    val incoming: StateFlow<String?> = _incoming

    private val _home = MutableStateFlow<String?>(null)
    val home: StateFlow<String?> = _home

    private var ws: GatewayWebSocket? = null
    private var tunnel: SshTunnelConnector? = null
    private var collectJob: Job? = null
    private var localPort: Int = 0
    private var wsHostHeader: String? = null

    /** 供 mux 建连时复用（同一 cookieJar + Host 头）。 */
    fun httpClientForMux(cookieProvider: () -> String?): okhttp3.OkHttpClient {
        val base = GatewayHttpClient(cookieJar, hostHeader = lastHostHeader)
        return GatewayWebSocket.httpClientWithCookies(base, cookieJar)
    }

    @Volatile private var lastHostHeader: String? = null

    suspend fun connect() {
        _state.value = State.CONNECTING
        try {
            val http: GatewayHttpClient
            val wsUrl: String
            when (entry.kind) {
                ConnectionKind.SSH -> {
                    val connector = SshTunnelConnector(
                        sshHost = entry.sshHost,
                        dshPath = entry.dshPath,
                        remotePortRequested = entry.remotePort,
                        password = entry.password,
                        keyName = entry.keyName,
                    )
                    tunnel = connector
                    val (lp, remotePort) = connector.establishTunnel()
                    localPort = lp
                    val hostHeader = "127.0.0.1:$remotePort"
                    lastHostHeader = hostHeader
                    val token = connector.fetchLaunchToken(remotePort)
                    http = GatewayHttpClient(cookieJar, hostHeader = hostHeader)
                    if (token != null) http.exchangeTokenForCookie("http://127.0.0.1:$lp", token, hostHeader)
                    wsUrl = "ws://127.0.0.1:$lp/api/remote.mux"
                    wsHostHeader = hostHeader
                }
                ConnectionKind.GATEWAY -> {
                    val (cleanUrl, effectiveToken) = normalizeGatewayUrlAndToken(entry.url, entry.launchToken)
                    val authority = gatewayAuthority(cleanUrl)
                    lastHostHeader = authority
                    if (entry.authCookieJson.isNotBlank()) {
                        cookieJar.importJson(entry.authCookieJson, authority)
                    }
                    http = GatewayHttpClient(cookieJar, hostHeader = authority)
                    if (effectiveToken.isNotBlank()) {
                        http.exchangeTokenForCookie(cleanUrl, effectiveToken, authority)
                    }
                    wsUrl = cleanUrl.trimEnd('/').replaceFirst("https://", "wss://").replaceFirst("http://", "ws://") + "/api/remote.mux"
                    wsHostHeader = authority
                }
            }
            openWs(http, wsUrl)
        } catch (e: Exception) {
            _state.value = State.FAILED
        }
    }

    private fun openWs(http: GatewayHttpClient, wsUrl: String) {
        val client = GatewayWebSocket.httpClientWithCookies(http, cookieJar)
        val socket = GatewayWebSocket(client, wsUrl, wsHostHeader)
        ws = socket
        collectJob?.cancel()
        collectJob = scope.launch {
            socket.events.collect { ev ->
                when (ev) {
                    is GatewayWebSocket.WsEvent.Opened -> _state.value = State.CONNECTED
                    is GatewayWebSocket.WsEvent.Text -> {
                        val ready = ReadyFrame().parse(ev.text)
                        if (ev.text.contains("\"ready\"") || ready?.t == "ready") {
                            _home.value = ready?.home
                            _state.value = State.CONNECTED
                        }
                        _incoming.value = ev.text
                    }
                    is GatewayWebSocket.WsEvent.Closed -> {
                        _state.value = if (ev.code == 1000) State.IDLE else State.RECONNECTING
                    }
                    is GatewayWebSocket.WsEvent.Failed -> _state.value = State.RECONNECTING
                }
            }
        }
        socket.connect()
    }

    fun send(json: String): Boolean = ws?.send(json) ?: false

    fun nextId(): String = "req-${seq.incrementAndGet()}-${System.currentTimeMillis()}"

    fun disconnect() {
        collectJob?.cancel()
        ws?.close()
        tunnel?.close()
        cookieJar.clear()
        _state.value = State.IDLE
    }
}
