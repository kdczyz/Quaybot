package com.dsh.remote.net

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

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
) {
    sealed class WsEvent {
        data class Opened(val response: Response) : WsEvent()
        data class Text(val text: String) : WsEvent()
        data class Closed(val code: Int, val reason: String) : WsEvent()
        data class Failed(val error: Throwable) : WsEvent()
    }

    private val _events = MutableSharedFlow<WsEvent>(
        replay = 0, extraBufferCapacity = 256, onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val events: SharedFlow<WsEvent> = _events

    private var socket: WebSocket? = null

    /** 链路是否处于打开态：onClosed/onFailure/close 都会翻成 false。
     *  DshMux 与前台自愈据此判断是否需要强制重连（不必等 15s ping 探测）。 */
    @Volatile var isOpen: Boolean = false
        private set

    fun connect(): WebSocket {
        val b = Request.Builder().url(url).get()
        if (!hostHeader.isNullOrBlank()) b.header("Host", hostHeader)
        val request = b.build()
        val ws = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                isOpen = true
                _events.tryEmit(WsEvent.Opened(response))
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                _events.tryEmit(WsEvent.Text(text))
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                isOpen = false
                _events.tryEmit(WsEvent.Closed(code, reason))
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                isOpen = false
                android.util.Log.e("DshWs", "ws failure: ${t.javaClass.simpleName}: ${t.message} respCode=${response?.code} respMsg=${response?.message}", t)
                _events.tryEmit(WsEvent.Failed(t))
            }
        })
        socket = ws
        return ws
    }

    fun send(text: String): Boolean = socket?.send(text) ?: false

    fun close() {
        isOpen = false
        runCatching { socket?.close(1000, "client-close") }
        socket = null
        // 不 shutdown executorService：client 可能被后续请求共享；连接池随空闲自动回收
    }

    companion object {
        fun httpClientWithCookies(base: GatewayHttpClient, cookieJar: MemoryCookieJar): OkHttpClient =
            base.client.newBuilder()
                .pingInterval(25, TimeUnit.SECONDS)  // 兼容局域网 Wi-Fi 大帧传输抖动，仍低于 DSH Host ~30s 空闲断链阈值
                .build().also { /* cookieJar 与 base 共享同一实例 */ }
    }
}
