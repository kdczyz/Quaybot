package com.dsh.remote.ssh

import com.dsh.remote.SshKeyStore
import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 远端 SSH 会话：一条已认证连接上的命令执行。
 *
 * 对齐 dsh-Go 的 `SshTransport` + `RemoteShell`：
 * - 所有脚本经 `sh -lc` 跑，让登录 shell 的 PATH 生效；
 * - ChannelExec 用独立 channel，执行完毕即弃，session 复用；
 * - stdout/stderr 全量收集（有上限），超时强制关 channel。
 */
class SshSession private constructor(val session: Session) {

    data class ExecResult(val exitCode: Int?, val stdout: String, val stderr: String) {
        val ok: Boolean get() = exitCode == 0
    }

    companion object {
        /** 与 dsh-Go 一致：把 dsh 放在这些目录里的包管理器都照顾到。 */
        val DSH_SEARCH_DIRS = listOf(
            "\$HOME/.local/bin", "\$HOME/.npm-global/bin", "\$HOME/.npm/bin",
            "\$HOME/.volta/bin", "\$HOME/.bun/bin", "\$HOME/.local/share/pnpm",
            "\$HOME/Library/pnpm", "/usr/local/bin", "/opt/homebrew/bin",
            "\$HOME/.nvm/versions/node/*/bin",
            "\$HOME/.local/share/fnm/node-versions/*/installation/bin",
        )

        suspend fun connect(
            user: String,
            host: String,
            port: Int,
            password: String,
            keyName: String,
            knownHosts: String? = null,
        ): SshSession = withContext(Dispatchers.IO) {
            val jsch = JSch()
            if (!knownHosts.isNullOrBlank()) jsch.setKnownHosts(knownHosts)
            val keyDir = java.io.File(SshKeyStore.keysDir())
            if (keyName.isNotBlank()) {
                val f = java.io.File(keyDir, keyName)
                if (f.exists()) jsch.addIdentity(f.absolutePath)
            } else {
                keyDir.listFiles()?.filter { it.isFile }?.forEach { f ->
                    runCatching { jsch.addIdentity(f.absolutePath) }
                }
            }
            val s = jsch.getSession(user, host, port)
            if (password.isNotBlank()) s.setPassword(password)
            s.setConfig(
                "PreferredAuthentications",
                if (password.isNotBlank()) "publickey,password,keyboard-interactive" else "publickey"
            )
            if (knownHosts.isNullOrBlank()) s.setConfig("StrictHostKeyChecking", "accept-new")
            s.serverAliveInterval = 15_000
            s.serverAliveCountMax = 3
            s.timeout = 15_000
            s.connect()
            SshSession(s)
        }
    }

    /** 跑一段 POSIX sh（经登录 shell），默认 60s 超时。 */
    suspend fun run(script: String, timeoutMs: Long = 60_000): ExecResult = withContext(Dispatchers.IO) {
        val ch = session.openChannel("exec") as ChannelExec
        val out = java.io.ByteArrayOutputStream()
        val err = java.io.ByteArrayOutputStream()
        try {
            ch.setCommand(RemoteShell.loginShell(script))
            ch.setOutputStream(out)
            ch.setErrStream(err)
            ch.connect(15_000)
            val deadline = System.currentTimeMillis() + timeoutMs
            while (!ch.isClosed && System.currentTimeMillis() < deadline) Thread.sleep(50)
            val timedOut = !ch.isClosed
            val code = if (timedOut) null else ch.exitStatus
            ExecResult(
                exitCode = if (timedOut) -1 else code,
                stdout = out.toString("UTF-8"),
                stderr = err.toString("UTF-8"),
            )
        } finally {
            runCatching { ch.disconnect() }
        }
    }

    /**
     * 启动脚本专用：后台子进程不释放会话时也要能正常返回。
     * dsh-Go 用 `runBootstrap` 区分；这里用「不等待 exitStatus」+ 较长静默窗口实现。
     */
    suspend fun runBootstrap(script: String, timeoutMs: Long = 90_000): ExecResult = withContext(Dispatchers.IO) {
        val ch = session.openChannel("exec") as ChannelExec
        val out = java.io.ByteArrayOutputStream()
        val err = java.io.ByteArrayOutputStream()
        try {
            ch.setCommand(RemoteShell.loginShell(script))
            ch.setOutputStream(out)
            ch.setErrStream(err)
            ch.connect(15_000)
            val deadline = System.currentTimeMillis() + timeoutMs
            var lastSize = -1
            var quietSince = System.currentTimeMillis()
            while (System.currentTimeMillis() < deadline) {
                Thread.sleep(120)
                val size = out.size() + err.size()
                if (size != lastSize) {
                    lastSize = size
                    quietSince = System.currentTimeMillis()
                }
                if (ch.isClosed) break
                // 已出现 url 行 + 静默 800ms：认为脚本已给完结论
                val text = out.toString("UTF-8")
                if (text.contains("DSHAPP url") && System.currentTimeMillis() - quietSince > 800) break
            }
            ExecResult(
                exitCode = if (ch.isClosed) ch.exitStatus else 0,
                stdout = out.toString("UTF-8"),
                stderr = err.toString("UTF-8"),
            )
        } finally {
            runCatching { ch.disconnect() }
        }
    }

    /** 从解析出的 dsh 路径探测（对齐 dsh-Go `_dshSearch`）。 */
    suspend fun resolveDsh(configured: String): String? {
        if (configured.isNotBlank()) {
            val r = run("[ -x ${RemoteShell.shQuote(configured)} ] && echo OK || echo NO")
            if (r.stdout.contains("OK")) return configured
        }
        val script = buildString {
            appendLine("if ! command -v dsh >/dev/null 2>&1; then")
            appendLine("  F=\"\"")
            appendLine("  for c in ${DSH_SEARCH_DIRS.joinToString(" ")}; do")
            appendLine("    if [ -x \"\$c/dsh\" ]; then F=\"\$c\"; fi")
            appendLine("  done")
            appendLine("  if [ -n \"\$F\" ]; then PATH=\"\$F:\$PATH\"; export PATH; fi")
            appendLine("fi")
            appendLine("if ! command -v dsh >/dev/null 2>&1; then echo DSHAPP-nodsh; exit 127; fi")
            appendLine("echo \"DSHAPP-dsh \$(command -v dsh)\"")
        }
        val r = run(script, 20000)
        return r.stdout.lineSequence()
            .firstOrNull { it.startsWith("DSHAPP-dsh ") }
            ?.removePrefix("DSHAPP-dsh ")?.trim()
            ?.takeIf { it.isNotEmpty() }
    }

    /** 探测远端 loopback 端口是否已监听（端口 0 之前用；复用判断在 bootstrap 里）。 */
    suspend fun probeLocalPort(remotePort: Int): Boolean {
        // jsch 不暴露裸 direct-tcpip，用 nc/ss 探测更稳
        return runCatching {
            val r = run(
                "if command -v ss >/dev/null 2>&1; then ss -lnt 2>/dev/null | grep -q \":$remotePort \" && echo OPEN || echo CLOSED; " +
                    "elif command -v nc >/dev/null 2>&1; then nc -z 127.0.0.1 $remotePort >/dev/null 2>&1 && echo OPEN || echo CLOSED; " +
                    "else (exec 3<>/dev/tcp/127.0.0.1/$remotePort) 2>/dev/null && echo OPEN || echo CLOSED; fi",
                8000
            )
            r.stdout.contains("OPEN")
        }.getOrDefault(false)
    }

    fun disconnect() {
        runCatching { session.disconnect() }
    }
}
