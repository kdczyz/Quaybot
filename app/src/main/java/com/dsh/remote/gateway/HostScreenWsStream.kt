package com.dsh.remote.gateway

import android.graphics.Bitmap
import android.view.Surface
import com.dsh.remote.net.E2eSession
import com.dsh.remote.net.E2eWebSocket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

data class HostScreenStreamState(
    val connected: Boolean = false,
    val activeProfile: String = "",
    val codecName: String = "",
    val isHardware: Boolean = false,
    val width: Int = 1920,
    val height: Int = 1080,
    val fps: Int = 30,
    val takenOver: Boolean = false,
    val holderLabel: String = "",
    val conflictHolderLabel: String? = null,
    val cursorX: Float = 0.5f,
    val cursorY: Float = 0.5f,
    val cursorVisible: Boolean = true,
    val cursorBitmap: Bitmap? = null,
    val cursorHotspotX: Int = 0,
    val cursorHotspotY: Int = 0,
    val errorMessage: String? = null,
)

/**
 * 物理主屏幕 WebSocket 双向流客户端：
 * - 解析 `DSHV` 二进制协议（VIDEO_FRAME / CURSOR_SHAPE / CURSOR_POS / CTRL_JSON）
 * - 将视频负载直接送入 [HostScreenDecoder]（MediaCodec -> TextureView Surface）
 * - 独立缓存系统光标位图并驱动本地指针叠层，支持覆盖式单飞输入注入
 */
internal class HostScreenWsStream(
    private val client: OkHttpClient,
    private val wsUrl: String,
    private val headers: Map<String, String>,
    private val clientId: String,
    private val onStateChange: (HostScreenStreamState) -> Unit,
    private val e2eSession: E2eSession? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }
    private val closed = AtomicBoolean(false)
    @Volatile private var disconnected = false
    @Volatile private var streamPaused = false
    private val cursorCache = ConcurrentHashMap<Long, CursorShapeEntry>()

    private data class CursorShapeEntry(
        val bitmap: Bitmap,
        val hx: Int,
        val hy: Int,
    )

    @Volatile private var state = HostScreenStreamState()
    @Volatile private var socket: WebSocket? = null
    @Volatile private var e2eSocket: E2eWebSocket? = null
    private val inputPump = RemoteInputPump(scope, minIntervalMs = 12L, maxEntries = 128) { sendControlJson(it) }
    @Volatile private var droppedFrames = 0L
    @Volatile private var lastKeyframeRequestMs = 0L

    private val decoder = HostScreenDecoder(
        onDecodeError = { profile, unsupported, reason ->
            updateState { copy(errorMessage = "解码切换中 ($reason)") }
            sendControlJson(
                buildJsonObject {
                    put("type", "decode_error")
                    put("codec", profile)
                    put("unsupported", unsupported)
                }.toString(),
            )
        },
        onNeedKeyframe = {
            sendControlJson("""{"type":"request_keyframe"}""")
        },
    )

    private val frames = kotlinx.coroutines.channels.Channel<ByteArray>(capacity = 4)
    private val pumpJob = scope.launch {
        for (bytes in frames) {
            parsePacket(bytes)
        }
    }

    private fun updateState(transform: HostScreenStreamState.() -> HostScreenStreamState) {
        val next = state.transform()
        state = next
        onStateChange(next)
    }

    fun isUsable(): Boolean = !closed.get() && !disconnected

    fun attachSurface(surface: Surface?) {
        decoder.attachSurface(surface)
    }

    fun detachSurface(surface: Surface) {
        decoder.detachSurface(surface)
    }

    fun setStreamPaused(paused: Boolean) {
        if (streamPaused == paused) return
        streamPaused = paused
        if (!closed.get() && !disconnected) {
            sendControlJson("""{"type":"stream_pause","paused":$paused}""")
        }
    }

    fun connect() {
        if (closed.get()) return
        val e2e = e2eSession
        val relPath = e2e?.wsRelativePath(wsUrl)
        if (e2e != null && relPath != null) {
            val hostHdr = headers["Host"] ?: headers["host"]
            val extra = LinkedHashMap(headers)
            extra["Accept"] = "application/octet-stream"
            val bridge = E2eWebSocket(
                client = client,
                e2eSession = e2e,
                targetPathAndQuery = relPath,
                hostHeader = hostHdr,
                extraHeaders = extra,
                listener = object : E2eWebSocket.Listener {
                    override fun onOpen(response: Response) {
                        onWsOpen()
                    }
                    override fun onBinary(bytes: ByteArray) {
                        if (!closed.get()) offerFrame(bytes)
                    }
                    override fun onClosed(code: Int, reason: String) {
                        disconnected = true
                        updateState { copy(connected = false) }
                    }
                    override fun onFailure(error: Throwable, response: Response?) {
                        disconnected = true
                        updateState { copy(connected = false, errorMessage = error.message ?: "主屏流连接中断") }
                    }
                },
            )
            e2eSocket = bridge
            socket = bridge.connect()
            return
        }

        val req = Request.Builder().url(wsUrl)
        headers.forEach { (k, v) -> req.header(k, v) }
        req.header("Accept", "application/octet-stream")
        socket = client.newWebSocket(req.build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                onWsOpen()
            }
            override fun onMessage(webSocket: WebSocket, bytes: okio.ByteString) {
                if (!closed.get()) offerFrame(bytes.toByteArray())
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                disconnected = true
                updateState { copy(connected = false) }
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                disconnected = true
                updateState { copy(connected = false, errorMessage = t.message ?: "主屏流连接中断") }
            }
        })
    }

    private fun onWsOpen() {
        updateState { copy(connected = true, errorMessage = null) }
        val caps = HostScreenDecoder.probeSupportedProfiles()
        val hello = buildJsonObject {
            put("type", "hello")
            put("codecs", buildJsonArray { caps.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } })
        }.toString()
        sendControlJson(hello)
        if (streamPaused) {
            sendControlJson("""{"type":"stream_pause","paused":true}""")
        }
    }

    private fun sendControlJson(text: String): Boolean =
        e2eSocket?.sendText(text) ?: socket?.send(text) ?: false

    /**
     * 视频帧背压：队列满时丢弃当前帧并限频请求关键帧。
     * 标准模式是 H.264/HEVC/VP9 帧间编码，丢一帧后必须靠 IDR 才能恢复；
     * 不能静默丢帧等解码器花屏。
     */
    private fun offerFrame(bytes: ByteArray) {
        if (frames.trySend(bytes).isSuccess) return
        droppedFrames += 1
        val now = System.currentTimeMillis()
        if (now - lastKeyframeRequestMs >= 500L) {
            lastKeyframeRequestMs = now
            sendControlJson("""{"type":"request_keyframe"}""")
        }
    }

    fun requestTakeover(force: Boolean = false) {
        sendControlJson(
            buildJsonObject {
                put("type", "takeover")
                put("label", android.os.Build.MODEL ?: "Android")
                put("force", force)
            }.toString(),
        )
    }

    fun releaseTakeover() {
        sendControlJson("""{"type":"release"}""")
    }

    fun dismissConflict() {
        updateState { copy(conflictHolderLabel = null) }
    }

    fun sendInput(input: JsonObject, overwriteMove: Boolean = false) {
        val wrapped = buildJsonObject {
            put("type", "input")
            input.forEach { (k, v) -> if (k != "type") put(k, v) }
        }.toString()
        inputPump.enqueue(wrapped, coalesce = overwriteMove)
    }

    private fun parsePacket(data: ByteArray) {
        if (data.size < 16) return
        if (data[0] != 0x44.toByte() || data[1] != 0x53.toByte() ||
            data[2] != 0x48.toByte() || data[3] != 0x56.toByte()
        ) return

        val bb = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val msgType = data[5].toInt() and 0xff
        val payloadLen = bb.getInt(12)
        if (payloadLen < 0 || 16 + payloadLen > data.size) return

        when (msgType) {
            0x01 -> { // VIDEO_FRAME
                if (payloadLen <= 8) return
                if (state.errorMessage != null) updateState { copy(errorMessage = null) }
                val frameFlags = data[17].toInt() and 0xff
                val isKey = (frameFlags and 1) != 0
                val ptsMs = bb.getInt(20).toLong() and 0xffffffffL
                val payload = data.copyOfRange(24, 16 + payloadLen)
                decoder.submitFrame(payload, ptsMs, isKey)
            }
            0x02 -> { // CURSOR_SHAPE
                if (payloadLen < 20) return
                val cid = bb.getLong(16)
                val w = bb.getShort(24).toInt() and 0xffff
                val h = bb.getShort(26).toInt() and 0xffff
                val hx = bb.getShort(28).toInt()
                val hy = bb.getShort(30).toInt()
                val rgbaLen = w * h * 4
                if (w > 0 && h > 0 && 36 + rgbaLen <= 16 + payloadLen) {
                    val pixels = IntArray(w * h)
                    var off = 36
                    for (i in pixels.indices) {
                        val r = data[off].toInt() and 0xff
                        val g = data[off + 1].toInt() and 0xff
                        val b = data[off + 2].toInt() and 0xff
                        val a = data[off + 3].toInt() and 0xff
                        pixels[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
                        off += 4
                    }
                    val bmp = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
                    val entry = CursorShapeEntry(bmp, hx, hy)
                    cursorCache[cid] = entry
                    updateState {
                        copy(
                            cursorBitmap = entry.bitmap,
                            cursorHotspotX = entry.hx,
                            cursorHotspotY = entry.hy,
                        )
                    }
                }
            }
            0x03 -> { // CURSOR_POS
                if (payloadLen < 13) return
                val nx = bb.getFloat(16).coerceIn(0f, 1f)
                val ny = bb.getFloat(20).coerceIn(0f, 1f)
                val vis = data[28].toInt() != 0
                updateState { copy(cursorX = nx, cursorY = ny, cursorVisible = vis) }
            }
            0x10 -> { // CTRL_JSON
                val text = String(data, 16, payloadLen, Charsets.UTF_8)
                val obj = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return
                val type = obj["type"]?.jsonPrimitive?.content.orEmpty()
                when (type) {
                    "hello_ack" -> {
                        val w = obj["width"]?.jsonPrimitive?.intOrNull ?: state.width
                        val h = obj["height"]?.jsonPrimitive?.intOrNull ?: state.height
                        val fps = obj["fps"]?.jsonPrimitive?.intOrNull ?: state.fps
                        updateState { copy(width = w, height = h, fps = fps, errorMessage = null) }
                    }
                    "codec_switch" -> {
                        val profile = obj["profile"]?.jsonPrimitive?.content.orEmpty()
                        val codecName = obj["codec"]?.jsonPrimitive?.content.orEmpty()
                        val hw = obj["hw"]?.jsonPrimitive?.booleanOrNull ?: false
                        val w = obj["width"]?.jsonPrimitive?.intOrNull ?: state.width
                        val h = obj["height"]?.jsonPrimitive?.intOrNull ?: state.height
                        val fps = obj["fps"]?.jsonPrimitive?.intOrNull ?: state.fps
                        decoder.configure(profile, codecName, w, h)
                        updateState {
                            copy(
                                activeProfile = profile,
                                codecName = codecName,
                                isHardware = hw,
                                width = w,
                                height = h,
                                fps = fps,
                                errorMessage = null,
                            )
                        }
                    }
                    "takeover_state" -> {
                        val holderObj = obj["holder"] as? JsonObject
                        val holderId = holderObj?.get("clientId")?.jsonPrimitive?.content.orEmpty()
                        val holderLbl = holderObj?.get("label")?.jsonPrimitive?.content.orEmpty()
                        val mine = holderId.isNotEmpty() && holderId == clientId
                        updateState {
                            copy(
                                takenOver = mine,
                                holderLabel = holderLbl,
                                conflictHolderLabel = if (mine) null else conflictHolderLabel,
                            )
                        }
                    }
                    "takeover_denied" -> {
                        val holderObj = obj["holder"] as? JsonObject
                        val holderLbl = holderObj?.get("label")?.jsonPrimitive?.content ?: "其他端"
                        updateState { copy(conflictHolderLabel = holderLbl) }
                    }
                    "takeover_required" -> {
                        updateState { copy(takenOver = false, errorMessage = "请先点击「接管」获取控制权") }
                    }
                    "capture_error" -> {
                        val msg = obj["message"]?.jsonPrimitive?.content.orEmpty()
                        if (msg.isNotBlank()) {
                            updateState { copy(errorMessage = msg) }
                        }
                    }
                }
            }
        }
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        inputPump.close()
        decoder.release()
        e2eSocket?.close(1000, "client-close")
        e2eSocket = null
        socket?.close(1000, "client-close")
        socket = null
        frames.close()
        pumpJob.cancel()
        scope.cancel()
    }
}
