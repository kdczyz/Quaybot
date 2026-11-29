package com.dsh.remote.gateway

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 虚拟屏 WebSocket 双向流：下行 DSH1 增量帧 + 上行键鼠输入共用一条连接。
 *
 * 相比「HTTP 长连接取帧 + 独立 HTTP POST 输入」：
 * - 少一跳握手/转发，输入与画面共用连接，服务端收到输入即 notify_input 立即回帧；
 * - 上行覆盖式单飞（[sendInput]）：指针位移只保留最新终点，离散事件走小队列，在途只 1 条，
 *   慢链路下延迟上限 = 1×RTT，不会像每输入一协程那样堆积。
 *
 * 帧协议与 [Dsh1] 完全一致（"DSH1" + uint32 LE 头长 + JSON 头 + tile 负载拼接）。
 * 服务端经插件 /botmode/api/screen/ws 代理直连 Python 网关 /ws/screens/<bot>/stream。
 */
class ScreenWsStream(
    private val client: OkHttpClient,
    private val wsUrl: String,
    private val headers: Map<String, String>,
    private val onFrame: (Dsh1.Frame) -> Unit,
    private val onState: (open: Boolean) -> Unit = {},
    private val onError: (String) -> Unit = {},
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }
    private val closed = AtomicBoolean(false)

    @Volatile private var socket: WebSocket? = null
    @Volatile private var inputInFlight = false
    private val pendingQueue = java.util.concurrent.ConcurrentLinkedQueue<String>()
    @Volatile private var pendingMove: String? = null

    fun connect() {
        if (closed.get()) return
        val req = Request.Builder().url(wsUrl)
        headers.forEach { (k, v) -> req.header(k, v) }
        req.header("Accept", "application/octet-stream")
        socket = client.newWebSocket(req.build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                onState(true)
            }
            override fun onMessage(webSocket: WebSocket, bytes: okio.ByteString) {
                scope.launch { parseFrame(bytes.toByteArray()) }
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                // 文本通道的 meta/ping 忽略
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                onState(false)
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                onState(false)
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                onState(false)
                onError(t.message ?: "ws failure")
            }
        })
    }

    /** 覆盖式单飞输入：move 只保留最新终点，离散事件排队；同一时刻在途仅 1 条。 */
    fun sendRaw(jsonString: String, overwriteMove: Boolean) {
        if (overwriteMove) {
            pendingMove = jsonString
        } else {
            pendingQueue.add(jsonString)
            if (pendingQueue.size > 24) pendingQueue.poll()
        }
        pump()
    }

    private fun pump() {
        if (inputInFlight) return
        val next = pendingQueue.poll() ?: pendingMove.also { pendingMove = null } ?: return
        val ws = socket ?: return
        inputInFlight = true
        val ok = ws.send(next)
        if (!ok) {
            inputInFlight = false
            return
        }
        // OkHttp send 是异步写；以极短延迟释放单飞，避免严格串行等待 RTT 反而拖慢离散事件。
        // move 覆盖语义保证中间态不堆积，离散事件顺序由队列保证。
        scope.launch {
            kotlinx.coroutines.delay(12)
            inputInFlight = false
            if (pendingMove != null || !pendingQueue.isEmpty()) pump()
        }
    }

    private fun parseFrame(data: ByteArray) {
        if (data.size < 8) return
        val tag = String(data, 0, 4, Charsets.US_ASCII)
        if (tag == "DSHK") return
        if (tag != "DSH1") return
        val hlen = ByteBuffer.wrap(data, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
        if (hlen <= 0 || 8 + hlen > data.size) return
        val header = try {
            json.decodeFromString(Dsh1.Header.serializer(), String(data, 8, hlen, Charsets.UTF_8))
        } catch (_: Exception) { return }
        val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
        val tiles = ArrayList<Pair<Dsh1.TileMeta, Bitmap>>(header.tiles.size)
        var off = 8 + hlen
        for (meta in header.tiles) {
            if (meta.l <= 0 || off + meta.l > data.size) break
            val bmp = try {
                BitmapFactory.decodeByteArray(data, off, meta.l, opts)
            } catch (_: Exception) { null }
            off += meta.l
            if (bmp != null) tiles.add(meta to bmp)
        }
        onFrame(Dsh1.Frame(full = header.full, width = header.w, height = header.h, tiles = tiles))
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        socket?.close(1000, "client-close")
        socket = null
        scope.cancel()
    }
}
