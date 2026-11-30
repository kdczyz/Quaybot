package com.dsh.remote.net

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * DeepSeek 账号登录回调转发器（手机本地 127.0.0.1 随机端口）。
 *
 * 为什么需要它：DSH 的 `account/startSignIn` 只接受 loopback HTTP origin
 * （`dsh-deepseek-account` 的 `loginOrigin`：localhost / 127.0.0.1 / [::1] + 显式端口），
 * 并把 `${origin}/oauth/callback` 作为 OAuth 的 redirect_uri。手机 App 在「网关直连」
 * 或「局域网桥接」模式下没有 loopback 转发口，直接把 `http://10.0.0.140:3080` 当
 * callbackOrigin 传给网关，会被服务端拒绝成 `gateway/internal: account: protocol`。
 *
 * 这里在手机本地起一个极小的 HTTP/1.1 服务：
 *  1. `startSignIn` 用它作 callbackOrigin（loopback + 显式端口，服务端接受）；
 *  2. 手机浏览器完成平台授权后被 302 到 `http://127.0.0.1:<port>/oauth/callback?...`；
 *  3. 本转发器把该请求原路径转给宿主机 DSH webServer（SSH 隧道口或网关基址），
 *     `/oauth/callback` 在宿主侧不校验 cookie（只校验 state），因此隧道 Host 不影响；
 *  4. 宿主的 302 / 页面原样回写给浏览器，DSH 完成 code 交换并落凭据。
 *
 * 只绑定 127.0.0.1，只放行登录闭环的三个路径（`/oauth/callback` 及 DSH
 * `rewriteBrowserOrigin` 用到的 `/dsh/authorize`、`/dsh/authorized`），
 * 进程内单实例，超时（默认 10 分钟）自动关闭。
 */
class AccountCallbackRelay private constructor(
    private val server: ServerSocket,
    private val targetBase: String,
    private val headerProvider: () -> Map<String, String>,
    private val client: OkHttpClient,
    private val lifetimeMs: Long,
) {

    companion object {
        /** 平台与 DSH 约定的回调路径（`webServer.register({ kind: "exact", path: "/oauth/callback" })`）。 */
        const val CALLBACK_PATH = "/oauth/callback"

        /** 回调 URL 在手机侧的 origin 形态；端口必须显式且非 0。 */
        fun loopbackOrigin(port: Int): String = "http://127.0.0.1:$port"

        /**
         * 与 DSH `loginOrigin` 完全一致的接受度判定：
         * `http://(localhost|127.0.0.1|[::1]):<非 0 端口>`，不接受 https、路径、query、fragment。
         *
         * 用于在本地就把非法 origin 拦下来（例如旧实现会把网关 baseUrl
         * `http://10.0.0.140:3080` 直接传过去，宿主必然回 `account: protocol`）。
         */
        fun isAcceptedCallbackOrigin(value: String): Boolean {
            val match = Regex("^http://(?:localhost|127\\.0\\.0\\.1|\\[::1\\]):([0-9]+)/?$", RegexOption.IGNORE_CASE)
                .matchEntire(value.trim()) ?: return false
            val port = match.groupValues[1].toIntOrNull() ?: return false
            return port in 1..65535
        }

        /**
         * 只放行登录闭环需要的那几个路径，其他一律 404，避免变成通用正向代理。
         *
         * `/dsh/authorize`、`/dsh/authorized` 是为 DSH `rewriteBrowserOrigin`（把平台页
         * 重写到本 origin）保留的分支；当前默认 false，平台授权页是公网 https。
         */
        private val RELAY_PATHS = setOf(CALLBACK_PATH, "/dsh/authorize", "/dsh/authorized")

        fun isRelayablePath(pathAndQuery: String): Boolean =
            pathAndQuery.substringBefore('?') in RELAY_PATHS

        /** 拼接宿主目标 URL：保留网关 baseUrl 的挂载前缀（如 https://host/dsh）。 */
        fun joinTarget(targetBase: String, pathAndQuery: String): String {
            val base = targetBase.trimEnd('/')
            val path = if (pathAndQuery.startsWith("/")) pathAndQuery else "/$pathAndQuery"
            return base + path
        }

        /** 解析请求行，返回 (method, pathAndQuery)；只接受绝对路径形式的 origin-form。 */
        fun parseRequestLine(line: String): Pair<String, String>? {
            val parts = line.trim().split(' ')
            if (parts.size < 2) return null
            val method = parts[0].uppercase(Locale.ROOT)
            val target = parts[1]
            if (!target.startsWith("/")) return null
            return method to target
        }

        /**
         * 启动转发器。
         *
         * @param targetBase 宿主机 DSH web 基址（`http://127.0.0.1:<隧道口>` 或网关 baseUrl）。
         * @param headerProvider 转发时附加的 Host fence / cookie。
         * @param allowInsecureTls 与连接配置一致的自签证书开关。
         */
        fun start(
            targetBase: String,
            headerProvider: () -> Map<String, String> = { emptyMap() },
            allowInsecureTls: Boolean = false,
            lifetimeMs: Long = 10 * 60 * 1000L,
        ): AccountCallbackRelay {
            require(targetBase.startsWith("http://") || targetBase.startsWith("https://")) {
                "targetBase must be an HTTP(S) origin: $targetBase"
            }
            val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
            val builder = OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .followRedirects(false)
            if (allowInsecureTls) {
                val tm = TlsSupport.trustAllManager()
                builder.sslSocketFactory(TlsSupport.trustAllContext(tm).socketFactory, tm)
                builder.hostnameVerifier(TlsSupport.acceptAllHostnames())
            }
            val relay = AccountCallbackRelay(server, targetBase, headerProvider, builder.build(), lifetimeMs)
            relay.startAcceptLoop()
            relay.startLifetimeWatch()
            return relay
        }
    }

    private val closed = AtomicBoolean(false)

    val port: Int get() = server.localPort
    val origin: String get() = loopbackOrigin(port)
    val relayTarget: String get() = targetBase

    /** 关闭监听与在途连接；幂等。 */
    fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { server.close() }
    }

    private fun startAcceptLoop() {
        thread(name = "account-callback-relay", isDaemon = true) {
            while (!closed.get()) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                runCatching { socket.soTimeout = 15_000 }
                runCatching { socket.tcpNoDelay = true }
                thread(name = "account-callback-relay-conn", isDaemon = true) {
                    runCatching { handle(socket) }
                    runCatching { socket.close() }
                }
            }
        }
    }

    private fun startLifetimeWatch() {
        thread(name = "account-callback-relay-ttl", isDaemon = true) {
            val deadline = System.currentTimeMillis() + lifetimeMs
            while (!closed.get() && System.currentTimeMillis() < deadline) {
                Thread.sleep(1_000)
            }
            close()
        }
    }

    private fun handle(socket: Socket) {
        val input = socket.getInputStream()
        val head = readHead(input) ?: run {
            writeSimple(socket.getOutputStream(), 400, "Bad Request")
            return
        }
        val requestLine = head.lineSequence().firstOrNull().orEmpty()
        val parsed = parseRequestLine(requestLine) ?: run {
            writeSimple(socket.getOutputStream(), 400, "Bad Request")
            return
        }
        val (method, target) = parsed
        if (method != "GET" && method != "HEAD") {
            writeSimple(socket.getOutputStream(), 405, "Method Not Allowed")
            return
        }
        if (!isRelayablePath(target)) {
            writeSimple(socket.getOutputStream(), 404, "Not Found")
            return
        }
        if (closed.get()) {
            writeSimple(socket.getOutputStream(), 503, "Relay Closed")
            return
        }

        val requestBuilder = Request.Builder().url(joinTarget(targetBase, target))
        headerProvider().forEach { (name, value) ->
            if (name.isNotBlank() && value.isNotBlank()) runCatching { requestBuilder.header(name, value) }
        }
        val request = if (method == "HEAD") requestBuilder.head().build() else requestBuilder.get().build()

        val response = runCatching { client.newCall(request).execute() }.getOrElse {
            writeSimple(socket.getOutputStream(), 502, "Bad Gateway")
            return
        }
        response.use {
            val body = if (method == "HEAD") null else runCatching { it.body?.bytes() }.getOrNull()
            writeResponse(socket.getOutputStream(), it.code, it.message, it.headers, body)
        }
    }

    /** 读取 HTTP 请求头（遇空行结束，最多 16KB），避免被畸形请求拖住。 */
    private fun readHead(input: InputStream): String? {
        val buffer = ByteArrayOutputStream()
        var last4 = 0
        while (buffer.size() < 16 * 1024) {
            val b = input.read()
            if (b < 0) break
            buffer.write(b)
            last4 = (last4 shl 8) or b
            if (last4 == 0x0D0A0D0A) return buffer.toString(Charsets.ISO_8859_1.name())
        }
        return if (buffer.size() > 0) buffer.toString(Charsets.ISO_8859_1.name()) else null
    }

    private fun writeResponse(
        out: OutputStream,
        code: Int,
        message: String,
        headers: okhttp3.Headers,
        body: ByteArray?,
    ) {
        val writer = out.bufferedWriter(Charsets.ISO_8859_1)
        writer.write("HTTP/1.1 $code ${message.ifBlank { "OK" }}\r\n")
        val skipped = setOf("content-length", "transfer-encoding", "connection", "keep-alive", "date", "server")
        for (i in 0 until headers.size) {
            val name = headers.name(i)
            if (name.lowercase(Locale.ROOT) in skipped) continue
            writer.write("$name: ${headers.value(i)}\r\n")
        }
        val length = body?.size ?: 0
        writer.write("Content-Length: $length\r\n")
        writer.write("Connection: close\r\n\r\n")
        writer.flush()
        if (body != null && body.isNotEmpty()) {
            out.write(body)
            out.flush()
        }
    }

    private fun writeSimple(out: OutputStream, code: Int, message: String) {
        val payload = "$message\n".toByteArray(Charsets.UTF_8)
        val writer = out.bufferedWriter(Charsets.ISO_8859_1)
        writer.write("HTTP/1.1 $code $message\r\n")
        writer.write("Content-Type: text/plain; charset=utf-8\r\n")
        writer.write("Content-Length: ${payload.size}\r\n")
        writer.write("Connection: close\r\n\r\n")
        writer.flush()
        out.write(payload)
        out.flush()
    }
}