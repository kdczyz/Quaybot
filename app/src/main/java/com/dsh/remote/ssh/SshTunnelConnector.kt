package com.dsh.remote.ssh

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * SSH 连接器（对齐 dsh-Go `SshHostLink` 的连接编排，去掉 UI/重连状态机部分）：
 *
 *   connect → 解析 dsh → ensureRunning（复用/启动，端口 0）→ 等端口就绪
 *           → LocalForwarder 绑定本机临时端口 → 返回 (localPort, remotePort)
 *
 * 关键设计（均来自 dsh-Go 实测经验）：
 * 1. 网关照 `--host 127.0.0.1 --port 0 --no-open` 启动，端口由 OS 分配后从启动行读取——
 *    不猜端口、不撞别人的 3080；
 * 2. token 永远从「本次启动的 web.log 最后一行」取，日志每次启动清空，所以不会抓到旧进程的 token；
 * 3. 复用判断绑定 pid 的 start-time（`/proc/<pid>/stat` 第 22 字段），避免 pid 复用误判；
 * 4. 本机监听用自写 LocalForwarder，端口在 SSH 重连前后保持不变；
 * 5. 所有远端脚本走 `sh -lc`（登录 shell），非交互 PATH 缺 dsh 的问题由 _dshSearch 兜底。
 */
class SshTunnelConnector(
    private val sshHost: String,          // user@host:port
    private val dshPath: String = "",     // 显式路径，可空
    private val remotePortRequested: Int = 0, // 0 = 自动（推荐）；>0 表示接管已运行的实例
    private val password: String = "",
    private val keyName: String = "",
    private val launchCommand: String = RemoteDshBootstrap.DEFAULT_LAUNCH_COMMAND,
    private val workingDirectory: String? = null,
    private val forceRestart: Boolean = false,
) {
    private var shell: SshSession? = null
    private var forwarder: LocalForwarder? = null
    private var endpoint: RemoteDshBootstrap.Endpoint? = null

    /** 最近一次操作的诊断信息（原文），供 UI 展示。 */
    @Volatile var lastFetchDebug: String = ""
        private set

    class SshTunnelException(message: String, val detail: String? = null) : Exception(message)

    private fun parse(): Triple<String, String, Int> {
        val at = sshHost.indexOf('@')
        val user = if (at >= 0) sshHost.substring(0, at) else System.getProperty("user.name") ?: "root"
        val rest = if (at >= 0) sshHost.substring(at + 1) else sshHost
        val colon = rest.lastIndexOf(':')
        return if (colon >= 0 && !rest.contains(']')) {
            Triple(user, rest.substring(0, colon), rest.substring(colon + 1).toIntOrNull() ?: 22)
        } else Triple(user, rest, 22)
    }

    private suspend fun open(): SshSession {
        val (user, host, port) = parse()
        return SshSession.connect(user, host, port, password, keyName)
    }

    /** 远端 dsh 定位；找不到返回 null。 */
    suspend fun probeRemoteDsh(): String? = withContext(Dispatchers.IO) {
        val s = open()
        try {
            s.resolveDsh(dshPath)
        } finally {
            s.disconnect()
        }
    }

    /**
     * 建立连接：解析 dsh → 复用或启动网关 → 绑定本地转发。
     * @return (本地端口, 远端端口)
     */
    suspend fun establishTunnel(onLog: (String) -> Unit = {}): Pair<Int, Int> = withContext(Dispatchers.IO) {
        val (_, host, _) = parse()
        val s = open()
        shell = s

        val resolved = s.resolveDsh(dshPath)
            ?: throw SshTunnelException(
                "远端未找到 dsh 可执行文件",
                "试试在远端 npm install -g @deepseek-ai/dsh，或在连接里手填 dsh 路径"
            )
        onLog("dsh resolved: $resolved")

        val ep = if (remotePortRequested > 0) {
            // 接管已有实例：端口固定，token 由调用方提供（或从该实例日志取）
            onLog("attach mode: 127.0.0.1:$remotePortRequested")
            RemoteDshBootstrap.Endpoint(remotePortRequested, token = "")
        } else {
            try {
                // 显式 dsh 路径优先：把探测到的路径写进启动命令
                val cmd = if (launchCommand.trim() == RemoteDshBootstrap.DEFAULT_LAUNCH_COMMAND && !resolved.startsWith("/usr/")) {
                    launchCommand
                } else if (launchCommand.trim() == RemoteDshBootstrap.DEFAULT_LAUNCH_COMMAND) {
                    "${RemoteShell.shQuote(resolved)} web"
                } else launchCommand
                RemoteDshBootstrap(
                    shell = s,
                    launchCommand = cmd,
                    workingDirectory = workingDirectory,
                ).ensureRunning(forceRestart) { onLog(it) }
            } catch (e: RemoteDshBootstrap.BootstrapException) {
                throw SshTunnelException(e.message ?: "远端网关启动失败", e.detail)
            }
        }
        endpoint = ep
        onLog(if (ep.reused) "reusing existing gateway on :${ep.port}" else "gateway started on :${ep.port}")
        lastFetchDebug = "port=${ep.port} tokenLen=${ep.token.length}"

        // 本地转发：监听器随 connector 存活，opener 每次拿当前 session
        val fwd = forwarder ?: LocalForwarder.bind { (shell ?: throw IllegalStateException("ssh closed")) to ep.port }
        forwarder = fwd
        onLog("tunnel up: 127.0.0.1:${fwd.port} -> $host:${ep.port} (via ssh)")
        fwd.port to ep.port
    }

    /** 启动行里的 token（进程生命周期有效）。attach 模式下从远端实例日志里找。 */
    suspend fun fetchLaunchToken(remotePort: Int): String? = withContext(Dispatchers.IO) {
        endpoint?.token?.takeIf { it.isNotEmpty() }?.let { return@withContext it }
        val s = shell ?: run {
            lastFetchDebug = "no ssh session"
            return@withContext null
        }
        val r = s.run(
            "for f in \"$STATE_DIR_LOG\" ~/logs/dsh-web.log ~/dsh-web.log; do " +
                "[ -f \"\$f\" ] && grep -oE 'https?://[^ ]*[?&]token=' \"\$f\" 2>/dev/null | tail -1 && break; done",
            15_000
        )
        val line = r.stdout.lineSequence().lastOrNull { it.contains("token=") }
        lastFetchDebug = "scanned logs: ${line?.let { RemoteShell.redactTokens(it) } ?: "(none)"}"
        line?.let { RemoteShell.tokenOf(it) }
    }

    fun localPort(): Int? = forwarder?.port

    fun close() {
        forwarder?.close()
        forwarder = null
        shell?.disconnect()
        shell = null
        endpoint = null
    }

    private companion object {
        /** 我们托管的实例日志（与 RemoteDshBootstrap.STATE_DIR 对应） */
        const val STATE_DIR_LOG = "\$HOME/.dsh-app-remote/web.log"
    }
}
