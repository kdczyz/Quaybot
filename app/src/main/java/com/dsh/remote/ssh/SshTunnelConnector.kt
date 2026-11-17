package com.dsh.remote.ssh

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    /** 接管已有实例：远端那个用别的命令启动的实例也照样复用，不报错、尽量不重启。 */
    private val adopt: Boolean = false,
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

    /** 是否接管了远端已存在的实例（此时没有 token 来源，只能复用其 cookie/日志）。 */
    @Volatile var attached: Boolean = false
        private set

    /** 局域网直连分片桥接端点（同局域网可达时启用，绕开 SSH/TCP 单连接 40KB 断流）。 */
    @Volatile var lanBridge: com.dsh.remote.net.LanBridgeEndpoint? = null
        private set

    private suspend fun setupLanBridge(s: SshSession, host: String, remotePort: Int, onLog: (String) -> Unit) {
        val prev = lanBridge
        if (prev != null && prev.targetPort == remotePort &&
            com.dsh.remote.net.LanMuxSocket.isReachable(prev.baseUrl)
        ) {
            return
        }
        val res = runCatching {
            s.run(com.dsh.remote.net.LanMuxSocket.ensureServerScript(), 10_000)
        }.onFailure {
            android.util.Log.w("DshLan", "ensureServerScript failed: ${it.message}")
        }.getOrNull() ?: return
        val line = res.stdout.lineSequence().firstOrNull { it.startsWith("LAN_BRIDGE=") } ?: run {
            android.util.Log.w("DshLan", "ensureServerScript no LAN_BRIDGE line: rc=${res.exitCode} out=${res.stdout.take(120)} err=${res.stderr.take(120)}")
            return
        }
        val payload = line.removePrefix("LAN_BRIDGE=").trim()
        val idx = payload.indexOf(':')
        if (idx <= 0) {
            lanBridge = null
            return
        }
        val port = payload.substring(0, idx).toIntOrNull() ?: return
        val token = payload.substring(idx + 1).trim()
        if (port <= 0 || token.isEmpty()) return
        val baseUrl = "http://$host:$port"
        if (com.dsh.remote.net.LanMuxSocket.isReachable(baseUrl)) {
            lanBridge = com.dsh.remote.net.LanBridgeEndpoint(baseUrl, token, remotePort)
            onLog("lan bridge ready: $baseUrl -> 127.0.0.1:$remotePort")
            android.util.Log.i("DshLan", "lan bridge ready: $baseUrl -> 127.0.0.1:$remotePort")
        } else {
            lanBridge = null
            android.util.Log.i("DshLan", "lan bridge $baseUrl not directly reachable, using ssh forwarder")
        }
    }

    /**
     * 组装远端启动命令。
     *
     * 关键：只要用默认命令，就**必须**把探测到的绝对路径写进去。
     * 远端登录 shell 的 PATH 经常没有 dsh——macOS 上 dsh 只存在于 .app 包内，
     * `~/.local/bin` 等目录里也没有；此时裸 `dsh web` 会 exit 127（nodsh）。
     * 旧实现只在路径以 `/usr/` 开头时才用绝对路径，导致 macOS 必然失败。
     */
    private fun resolveLaunchCommand(resolved: String): String =
        if (launchCommand.trim() == RemoteDshBootstrap.DEFAULT_LAUNCH_COMMAND) {
            "${RemoteShell.shQuote(resolved)} web"
        } else launchCommand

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
            // 接管已有实例：端口固定。该实例的 token 只存在于它自己的启动日志里，
            // 我们无法凭空取得 —— 标记 attached，让上层给出可操作的诊断。
            attached = true
            onLog("attach mode: 127.0.0.1:$remotePortRequested")
            RemoteDshBootstrap.Endpoint(remotePortRequested, token = "")
        } else {
            attached = false
            try {
                RemoteDshBootstrap(
                    shell = s,
                    launchCommand = resolveLaunchCommand(resolved),
                    workingDirectory = workingDirectory,
                ).ensureRunning(forceRestart, adopt) { onLog(it) }
            } catch (e: RemoteDshBootstrap.BootstrapException) {
                throw SshTunnelException(e.message ?: "远端网关启动失败", e.detail)
            }
        }
        endpoint = ep
        onLog(if (ep.reused) "reusing existing gateway on :${ep.port}" else "gateway started on :${ep.port}")
        lastFetchDebug = "port=${ep.port} tokenLen=${ep.token.length}"

        // 本地转发：监听器随 connector 存活，opener 每次读取当前 shell + 当前 endpoint
        // （SSH 重连后 endpoint 会更新，端口跟随新实例，但本地监听端口保持不变）
        suspectDead = false
        val fwd = forwarder ?: LocalForwarder.bind(
            onChannelError = { err ->
                // direct-tcpip 打开失败（常见于退后台后 SSH 半开/远端网关进程重启），标记会话需探测重建
                android.util.Log.w("DshSsh", "direct-tcpip channel error: ${err.message}")
                suspectDead = true
            }
        ) {
            (shell ?: throw IllegalStateException("ssh closed")) to (endpoint?.port ?: ep.port)
        }
        forwarder = fwd
        setupLanBridge(s, host, ep.port, onLog)
        onLog("tunnel up: 127.0.0.1:${fwd.port} -> $host:${ep.port} (via ssh)")
        fwd.port to ep.port
    }

    /**
     * 启动行里的 token（进程生命周期有效）。attach 模式下从远端实例日志里找。
     *
     * 修复：原来的 grep 正则 `...[?&]token=` 只匹配到 "token=" 就停，
     * 输出 `http://...?token=`（无值），导致 tokenOf() 永远拿到空串 → (none)。
     * 现在直接抓到完整 token 值（base64url 字符），并兼容 & 后续参数。
     */
    suspend fun fetchLaunchToken(remotePort: Int): String? = withContext(Dispatchers.IO) {
        // 正常启动路径：endpoint 在 establishTunnel 时已从「dsh web:」启动行解析出完整 token。
        endpoint?.token?.takeIf { it.isNotEmpty() }?.let { return@withContext it }
        val s = shell ?: run {
            lastFetchDebug = "no ssh session"
            return@withContext null
        }
        // attach 模式或 endpoint 无 token：从远端日志里抓完整 URL（含 token 值）。
        // 优先读我们托管实例的 web.log（每次启动清空，最后一行必属当前进程），再退回用户日志。
        val script = buildString {
            append("for f in \"\$HOME/.dsh-app-remote/web.log\" \"\$HOME/logs/dsh-web.log\" \"\$HOME/dsh-web.log\"; do ")
            append("[ -f \"\$f\" ] || continue; ")
            // token 为 base64url：[A-Za-z0-9_-]+；抓整段 URL，& 后若有其它参数也一并保留。
            append("L=\$(grep -oE 'https?://[^ ]*[?&]token=[A-Za-z0-9_-]+' \"\$f\" 2>/dev/null | tail -1); ")
            append("[ -n \"\$L\" ] && { printf '%s\\n' \"\$L\"; break; }; ")
            append("done")
        }
        val r = s.run(script, 15_000)
        val line = r.stdout.lineSequence().lastOrNull { it.contains("token=") }
        lastFetchDebug = when {
            line != null -> "scanned logs: ${RemoteShell.redactTokens(line)}"
            attached ->
                "接管模式端口 $remotePort：该实例不是本 App 启动的，拿不到它的启动 token。" +
                    "把「远端端口」改成 0，让 App 自己在远端拉起网关"
            else -> "scanned logs: (none)（$remotePort 上没有找到 dsh web 启动行）"
        }
        line?.let { RemoteShell.tokenOf(it) }
    }

    fun localPort(): Int? = forwarder?.port

    /**
     * SSH 会话与端点是否都还在：WS 断线时据此判断是否需要重建隧道。
     * 纯 WebSocket 断开时 SSH 往往仍有效：此时应沿用现有 cookie，
     * 不要重新兑换 token（会挥霍凭证并可能造成重连死循环）。
     * 但若 LocalForwarder 已观测到 direct-tcpip 打开失败（suspectDead），则视为失效以触发重连。
     */
    fun isAlive(): Boolean = !suspectDead && endpoint != null && shell?.isAlive() == true

    /** 标记当前隧道可疑（例如上层连续收到连接重置或 401/403），下次 ensureAlive 将做真实探活或重连。 */
    fun markSuspectDead() {
        suspectDead = true
    }

    @Volatile private var suspectDead = false
    private val restoreMutex = Mutex()

    /** 本地转发端口（跨 SSH 重连保持不变）。 */
    fun boundLocalPort(): Int = forwarder?.port ?: 0

    /**
     * 链路自愈：SSH 会话在后台被系统回收 / 网络切换后会失效，旧 cookie 也随之作废。
     * 检测会话存活，失效则重新建隧道并刷新 endpoint（端口/token），forwarder 端口不变。
     * 使用 Mutex 保证并发重连请求排队等待同一次恢复结果，而非误判已恢复直接放行。
     * @return true = 链路可用（原本就活着或已恢复）
     */
    suspend fun ensureAlive(onLog: (String) -> Unit = {}): Boolean = withContext(Dispatchers.IO) {
        if (isAlive()) return@withContext true
        restoreMutex.withLock {
            if (isAlive()) return@withContext true
            // 若仅是 suspectDead 但 jsch session 表面还连着，先用快速 probe 验证是否真的活着且远端网关端口还在
            val existingShell = shell
            val existingEp = endpoint
            if (existingShell != null && existingShell.isAlive() && existingEp != null) {
                val portOk = runCatching { existingShell.probeLocalPort(existingEp.port) }.getOrDefault(false)
                if (portOk) {
                    suspectDead = false
                    return@withContext true
                }
            }
            try {
                onLog("SSH 会话或远端端口失效，正在重连…")
                // 先斩断所有挂在死会话上的半开连接，让阻塞中的请求立刻唤醒重来
                forwarder?.dropConnections()
                runCatching { shell?.disconnect() }
                shell = null
                val s = open()
                shell = s
                val (_, host, _) = parse()
                val ep = if (remotePortRequested > 0) {
                    attached = true
                    RemoteDshBootstrap.Endpoint(remotePortRequested, token = "")
                } else {
                    attached = false
                    val resolved = s.resolveDsh(dshPath)
                        ?: throw SshTunnelException("远端未找到 dsh 可执行文件")
                    RemoteDshBootstrap(
                        shell = s,
                        launchCommand = resolveLaunchCommand(resolved),
                        workingDirectory = workingDirectory,
                    ).ensureRunning(false, adopt) { onLog(it) }
                }
                endpoint = ep
                suspectDead = false
                lastFetchDebug = "restored port=${ep.port} tokenLen=${ep.token.length}"
                // forwarder 的 opener 闭包会重新读取 shell/endpoint，无需重建监听
                val fwd = forwarder ?: LocalForwarder.bind(
                    onChannelError = { err ->
                        android.util.Log.w("DshSsh", "direct-tcpip channel error: ${err.message}")
                        suspectDead = true
                    }
                ) { (shell ?: throw IllegalStateException("ssh closed")) to endpoint!!.port }
                forwarder = fwd
                setupLanBridge(s, host, ep.port, onLog)
                onLog("SSH 重连完成: 127.0.0.1:${fwd.port} -> $host:${ep.port}")
                true
            } catch (e: Exception) {
                suspectDead = true
                lastFetchDebug = "ensureAlive failed: ${e.message}"
                onLog("SSH 重连失败: ${e.message}")
                false
            }
        }
    }

    /** 取当前网关端口（重连后可能变化）；优先用 endpoint，其次请求端口。 */
    fun currentRemotePort(): Int = endpoint?.port ?: remotePortRequested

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
