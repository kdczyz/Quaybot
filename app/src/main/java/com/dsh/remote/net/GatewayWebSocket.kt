package com.dsh.remote.net

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * DSH Web 网关的 WebSocket 腿。
 *
 * 连接目标：ws(s)://<host>/api/remote.mux（带签名 cookie 与 Host fence）。
 * 连接代际语义（已验证）：`$events` 逻辑流的 ready 帧携带 Host home 并确立 generation，
 * 之后控制器才开始 baseline 读 —— App 以收到首个 ready 帧作为"WS 腿通"的判定。
 */
class GatewayWebSocket(
    private val client: OkHttpClient,
    private val url: String,
    /** 显式 Host 头（隧道场景下 = 远端 authority，DSH fence 校验用）。 */
    private val hostHeader: String? = null,
    /** 可选端到端加密会话：非空时自动走 `wss://<gateway>/__dsh/ws` 密文隧道。 */
    private val e2eSession: E2eSession? = null,
) {
    sealed class WsEvent {
        data class Opened(val response: Response) : WsEvent()
        data class Text(val text: String) : WsEvent()
        data class Closed(val code: Int, val reason: String) : WsEvent()
        data class Failed(val error: Throwable) : WsEvent()
    }

    /**
     * WS 帧总线：容量放大到 1024，满时**挂起发射**而不是丢弃。
     *
     * 历史 bug：`extraBufferCapacity=256, DROP_OLDEST`。DSH 流式是「每字一帧」，实测 100~215 帧/秒，
     * OkHttp 的 onMessage 在 IO 线程连续到达，UI 稍卡或瞬时 burst 超过 256 帧就会静默丢中间的
     * token 帧 —— 表现就是文字「一段一段蹦」。流式 token 一帧都不能丢（审批/状态帧更不能丢），
     * 这里把溢出策略改成 SUSPEND：收集端在独立协程里只做轻量的 JSON 分发，永不阻塞 IO 线程。
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val emitScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val _events = MutableSharedFlow<WsEvent>(
        replay = 0, extraBufferCapacity = 1024, onBufferOverflow = BufferOverflow.SUSPEND
    )
    val events: SharedFlow<WsEvent> = _events

    /** 无丢帧投递：缓冲区满时挂起当前发射协程（IO 线程），一条不丢。 */
    private fun emit(event: WsEvent) {
        if (!_events.tryEmit(event)) emitScope.launch { _events.emit(event) }
    }

    private var socket: WebSocket? = null
    private var e2eSocket: E2eWebSocket? = null

    /** 终态事件只发一次：即使底层 OkHttp/E2E 关闭回调缺失或迟到，DshMux 的采集协程也必须能退出。 */
    private val terminalEmitted = AtomicBoolean(false)

    private fun emitTerminal(event: WsEvent) {
        if (terminalEmitted.compareAndSet(false, true)) {
            isOpen = false
            emit(event)
        }
    }

    /** 链路是否处于打开态：onClosed/onFailure/close 都会翻成 false。
     *  DshMux 与前台自愈据此判断是否需要强制重连（不必等 15s ping 探测）。 */
    @Volatile var isOpen: Boolean = false
        private set

    /** 若当前走端到端加密 WS，返回绑定的 E2EE sid；明文 WS 为 null。 */
    val e2eSid: String?
        get() = e2eSocket?.currentSid()

    /** 主动探活：E2EE 模式下发加密 control ping 等待宿主机回 pong；非 E2EE 返回链路打开态。 */
    suspend fun probeAlive(timeoutMs: Long = 4_000L): Boolean {
        if (!isOpen) return false
        val bridge = e2eSocket
        return if (bridge != null) bridge.probeAlive(timeoutMs) else isOpen
    }

    fun connect(): WebSocket? {
        val e2e = e2eSession
        val relPath = e2e?.wsRelativePath(url)
        if (e2e != null && relPath != null) {
            val bridge = E2eWebSocket(
                client = client,
                e2eSession = e2e,
                targetPathAndQuery = relPath,
                hostHeader = hostHeader,
                listener = object : E2eWebSocket.Listener {
                    override fun onOpen(response: Response) {
                        isOpen = true
                        emit(WsEvent.Opened(response))
                    }
                    override fun onText(text: String) {
                        emit(WsEvent.Text(text))
                    }
                    override fun onClosed(code: Int, reason: String) {
                        android.util.Log.i("DshWs", "e2e ws closed code=$code reason=$reason")
                        emitTerminal(WsEvent.Closed(code, reason))
                    }
                    override fun onFailure(error: Throwable, response: Response?) {
                        android.util.Log.e("DshWs", "e2e ws failure: ${error.javaClass.simpleName}: ${error.message} respCode=${response?.code}", error)
                        emitTerminal(WsEvent.Failed(error))
                    }
                },
            )
            e2eSocket = bridge
            socket = bridge.connect()
            return socket
        }

        val b = Request.Builder().url(url).get()
        if (!hostHeader.isNullOrBlank()) b.header("Host", hostHeader)
        val request = b.build()
        val ws = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                isOpen = true
                emit(WsEvent.Opened(response))
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                emit(WsEvent.Text(text))
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                android.util.Log.i("DshWs", "ws closed code=$code reason=$reason")
                emitTerminal(WsEvent.Closed(code, reason))
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                android.util.Log.e("DshWs", "ws failure: ${t.javaClass.simpleName}: ${t.message} respCode=${response?.code} respMsg=${response?.message}", t)
                emitTerminal(WsEvent.Failed(t))
            }
        })
        socket = ws
        return ws
    }

    fun send(text: String): Boolean = e2eSocket?.sendText(text) ?: socket?.send(text) ?: false

    fun close() {
        isOpen = false
        val bridge = e2eSocket
        val plain = socket
        e2eSocket = null
        socket = null
        // E2eWebSocket.close 会同步回调 onClosed；明文 WS 的 onClosed 可能异步/永不回调。
        // 这里不依赖底层回调，直接补发一次幂等终态，保证 DshMux 的 connectOnce 一定能退出。
        runCatching { bridge?.close(1000, "client-close") }
        runCatching { plain?.close(1000, "client-close") }
        emitTerminal(WsEvent.Closed(1000, "client-close"))
        // 不 shutdown executorService：client 可能被后续请求共享；连接池随空闲自动回收
    }

    companion object {
        fun httpClientWithCookies(base: GatewayHttpClient, cookieJar: MemoryCookieJar): OkHttpClient =
            base.client.newBuilder()
                .pingInterval(15, TimeUnit.SECONDS)
                .build().also { /* cookieJar 与 base 共享同一实例 */ }
    }
}
