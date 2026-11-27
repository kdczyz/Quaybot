package com.dsh.remote.ssh

import com.jcraft.jsch.ChannelDirectTCPIP
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 本机 `127.0.0.1:<临时端口>` → 远端 `127.0.0.1:<gatewayPort>`（对齐 dsh-Go `LocalForwarder`）。
 *
 * 为什么不直接用 jsch 的 setPortForwardingL：
 * - 监听器生命周期要独立于单条 SSH 会话（SSH 抖动后端口不变，客户端 baseUrl 不用改）；
 * - 每条本地连接单独开一条 direct-tcpip channel，慢流不互相阻塞；
 * - 新连接在 SSH 未就绪时可以等待 [opener] 返回可用 session，而不是直接失败。
 */
class LocalForwarder private constructor(
    private val server: ServerSocket,
    private val opener: suspend () -> Target,
    private val onChannelError: ((Throwable) -> Unit)? = null,
) {
    data class Target(
        val session: SshSession,
        val host: String = "127.0.0.1",
        val port: Int,
    )

    companion object {
        suspend fun bind(
            onChannelError: ((Throwable) -> Unit)? = null,
            opener: suspend () -> Target,
        ): LocalForwarder {
            val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
            return LocalForwarder(server, opener, onChannelError).also { it.startAcceptLoop() }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val live = ConcurrentHashMap<Socket, Boolean>()
    private val closed = AtomicBoolean(false)

    val port: Int get() = server.localPort
    val activeConnections: Int get() = live.size

    private fun startAcceptLoop() {
        scope.launch {
            while (!closed.get()) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                runCatching { socket.tcpNoDelay = true }
                live[socket] = true
                scope.launch { pump(socket) }
            }
        }
    }

    private suspend fun pump(local: Socket) {
        if (closed.get()) { runCatching { local.close() }; live.remove(local); return }
        runCatching { local.tcpNoDelay = true }
        val target = try {
            opener()
        } catch (e: Exception) {
            runCatching { local.close() }; live.remove(local); return
        }
        val (session, remoteHost, remotePort) = target
        val remoteIn: java.io.InputStream
        val remoteOut: java.io.OutputStream
        val channel = try {
            (session.session.openChannel("direct-tcpip") as ChannelDirectTCPIP).apply {
                setHost(remoteHost.ifBlank { "127.0.0.1" })
                setPort(remotePort)
                // JSch 规范：getInputStream/getOutputStream 必须在 connect() 之前调用，
                // 否则 connect() 瞬间到达的首包会因 io.out 为 null 被丢弃。
                remoteIn = inputStream
                remoteOut = outputStream
                connect(15_000)
            }
        } catch (e: Exception) {
            onChannelError?.invoke(e)
            runCatching { local.close() }; live.remove(local); return
        }

        try {
            val localIn = local.getInputStream()
            val localOut = local.getOutputStream()

            val up = Thread {
                runCatching {
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val n = localIn.read(buf)
                        if (n <= 0) break
                        remoteOut.write(buf, 0, n)
                        remoteOut.flush()
                    }
                }
                runCatching { remoteOut.close() }
            }
            up.isDaemon = true
            up.start()

            runCatching {
                val buf = ByteArray(32 * 1024)
                while (true) {
                    val n = remoteIn.read(buf)
                    if (n <= 0) break
                    localOut.write(buf, 0, n)
                    localOut.flush()
                }
            }
        } finally {
            live.remove(local)
            runCatching { channel.disconnect() }
            runCatching { local.close() }
        }
    }

    /** SSH 断开时砍掉在途连接，让上层立刻感知而不是等下一次写失败。 */
    fun dropConnections() {
        for (k in live.keys.toList()) runCatching { k.close() }
        live.clear()
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        dropConnections()
        runCatching { server.close() }
        scope.cancel()
    }
}
