package com.dsh.remote.dev

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Build
import android.util.Log
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 开发者包专用：把本机 logcat（本进程日志）实时上传到开发机接收端。
 *
 * 只在可调试构建（debuggable）里启动，正式包不进入这条路径。
 *
 * - 采集：`logcat -v threadtime -T 1` 子进程，逐行过滤与网关/连接相关的关键字；
 * - 传输：OkHttp POST 纯文本批次到接收端 `/ingest?dev=...&seq=...`，失败自动换下一个候选端点；
 * - 批次：默认 1.2 秒或 120 行冲一次，另有 15 秒心跳，便于判断「链路断」还是「进程死」；
 * - 兜底：接收端全不可达时只在本机 logcat 打一行状态（不回传，避免自我回环）。
 *
 * 候选端点可用启动 Intent 覆盖：`devlog_endpoint=http://10.0.0.140:8799`（多个用逗号分隔）。
 *
 * 公网通道：局域网/公网 HTTPS 端点都不可达时，改走「连接用的同一条链路」——
 * 以产物文件形式 POST `/botmode/api/artifacts`，随连接一起过公网中继，
 * 落盘在宿主 `~/.dsh/botmode/screens/<botId>/artifacts/`，无需任何端口或隧道。
 */
object DevLogUploader {
    private const val TAG = "DevLogUp"
    private const val DEFAULT_ENDPOINTS = "http://10.0.0.140:8799,http://10.0.0.228:8799"

    /** 命中任一关键字即上传；刻意不含本对象自己的 TAG，防止回环。 */
    private val KEYWORDS = listOf(
        "DshMux", "DshWs", "DshLive", "DshVM", "DshRpc", "DshPush", "DshKeepAlive",
        "DshWsStream", "ScreenWs", "BotMode", "E2EE", "E2eSession",
        "com.dsh.remote", "AndroidRuntime", "FATAL EXCEPTION", "ANR in",
    )

    /** 公网兜底通道：由 GatewayViewModel 注入，走 App 已有连接（产物上传），不依赖局域网。 */
    interface RelaySink {
        suspend fun publish(name: String, bytes: ByteArray): Boolean
    }

    @Volatile
    var relaySink: (() -> RelaySink?)? = null

    private val started = AtomicBoolean(false)
    private val buffer = ArrayList<String>(256)
    private val lock = Any()
    @Volatile private var seq = 0
    @Volatile private var workingBase: String? = null

    private val client = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .writeTimeout(8, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()

    private val textPlain = "text/plain; charset=utf-8".toMediaType()

    /** 从 MainActivity 调用；正式包（不可调试）直接返回。 */
    fun startIfEnabled(context: Context, intent: Intent? = null) {
        // 只有「日志采集版」（DEV_LOG=true）才启动；正式版/测试版这里直接返回。
        if (!com.dsh.remote.BuildConfig.DEV_LOG) return
        val debuggable = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!debuggable) return
        val override = intent?.getStringExtra("devlog_endpoint").orEmpty().trim()
        val endpoints = (if (override.isNotEmpty()) override else DEFAULT_ENDPOINTS)
            .split(',')
            .map { it.trim().trimEnd('/') }
            .filter { it.isNotEmpty() }
        if (endpoints.isEmpty()) return
        if (!started.compareAndSet(false, true)) return

        val device = "${Build.MANUFACTURER}/${Build.MODEL} sdk${Build.VERSION.SDK_INT}"
        Thread({ runLogcat(device) }, "devlog-logcat").apply {
            isDaemon = true
            start()
        }
        Thread({ flushLoop(device, endpoints) }, "devlog-flush").apply {
            isDaemon = true
            start()
        }
        Log.i(TAG, "devlog uploader started, endpoints=$endpoints device=$device")
    }

    private fun runLogcat(device: String) {
        try {
            enqueue("### devlog session start dev=$device at=${System.currentTimeMillis()} ###")
            val process = ProcessBuilder("logcat", "-v", "threadtime", "-T", "1")
                .redirectErrorStream(true)
                .start()
            BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    if (KEYWORDS.any { line.contains(it) }) enqueue(line)
                }
            }
            enqueue("### logcat stream ended at=${System.currentTimeMillis()} ###")
        } catch (t: Throwable) {
            // 部分机型禁止应用侧 exec logcat：只打一行本机日志，便于区分「采集失败」与「上传失败」
            Log.w(TAG, "logcat unavailable: ${t.javaClass.simpleName}: ${t.message}")
        }
    }

    private fun enqueue(line: String) {
        synchronized(lock) {
            buffer.add(line)
            // 上限保护：接收端长时间不可达时丢最旧的，绝不让上传拖垮 App
            if (buffer.size > 20_000) {
                while (buffer.size > 10_000) buffer.removeAt(0)
            }
        }
    }

    private fun drain(): String? {
        synchronized(lock) {
            if (buffer.isEmpty()) return null
            val out = buffer.joinToString("\n")
            buffer.clear()
            return out
        }
    }

    /** 直连端点失联后的冷却期：期间不再尝试局域网/HTTPS 直连，把带宽和时间全给公网通道。 */
    @Volatile private var directDownUntil = 0L

    private fun flushLoop(device: String, endpoints: List<String>) {
        var sinceHeartbeat = 0L
        while (true) {
            try {
                Thread.sleep(1_200L)
                sinceHeartbeat += 1_200L
                val isHeartbeat = sinceHeartbeat >= 15_000L
                val body = drain() ?: if (isHeartbeat) {
                    "# heartbeat t=${System.currentTimeMillis()} threads=${Thread.activeCount()}"
                } else null
                if (isHeartbeat) sinceHeartbeat = 0L
                if (body != null) {
                    val directAllowed = endpoints.isNotEmpty() &&
                        System.currentTimeMillis() >= directDownUntil
                    val direct = directAllowed && post(body, device, endpoints)
                    if (direct) {
                        directDownUntil = 0L
                    } else {
                        // 局域网/公网 HTTPS 直连不通：放回缓冲，转走与连接同一条链路的公网通道
                        // 直连连续不通：进入 60 秒冷却，之后每批只走公网通道，避免每批白等 4~8 秒
                        if (directAllowed) directDownUntil = System.currentTimeMillis() + 60_000L
                        synchronized(lock) { buffer.add(0, body) }
                        tryRelay()
                        Thread.sleep(600L)
                    }
                } else if (tryRelay()) {
                    // 心跳也走公网通道，便于区分「链路断」与「进程被冻结」
                }
            } catch (t: Throwable) {
                Log.w(TAG, "flush loop: ${t.javaClass.simpleName}: ${t.message}")
                runCatching { Thread.sleep(2_500L) }
            }
        }
    }

    @Volatile private var lastRelayAt = 0L
    @Volatile private var relaySeq = 0

    /**
     * 公网兜底：把当前缓冲整批作为一份产物文件，走 App 已建立的加密连接上传。
     * 宿主侧落盘为 `~/.dsh/botmode/screens/<botId>/artifacts/devlog-*.txt`。
     * 每 8 秒最多一份，避免产物列表被刷爆。
     */
    private fun tryRelay(force: Boolean = false): Boolean {
        val sinkProvider = relaySink ?: return false
        val now = System.currentTimeMillis()
        if (!force && now - lastRelayAt < 8_000L) return false
        val sink = runCatching { sinkProvider() }.getOrNull() ?: return false
        val text = drain() ?: return false
        lastRelayAt = now
        val ts = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date(now))
        val name = "devlog-$ts-${++relaySeq}.txt"
        val ok = runCatching {
            kotlinx.coroutines.runBlocking { sink.publish(name, text.toByteArray(Charsets.UTF_8)) }
        }.getOrDefault(false)
        if (ok) {
            Log.i(TAG, "relay flush ok: $name (${text.length} chars)")
        } else {
            synchronized(lock) { buffer.add(0, text) }
        }
        return ok
    }

    private fun post(body: String, device: String, endpoints: List<String>): Boolean {
        val order = buildList {
            workingBase?.let { add(it) }
            endpoints.filter { it != workingBase }.forEach { add(it) }
        }
        for (base in order) {
            val n = ++seq
            val url = "$base/ingest?dev=${android.net.Uri.encode(device)}&seq=$n"
            val req = Request.Builder()
                .url(url)
                .post(body.toByteArray(Charsets.UTF_8).toRequestBody(textPlain))
                .header("X-Devlog-Device", device)
                .build()
            val ok = runCatching {
                client.newCall(req).execute().use { it.isSuccessful }
            }.getOrDefault(false)
            if (ok) {
                workingBase = base
                return true
            }
        }
        return false
    }
}
