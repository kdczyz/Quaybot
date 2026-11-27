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

        /**
         * DeepSeek Harness 桌面客户端（macOS .app / Linux 安装包）内置的 dsh CLI 候选路径。
         * 注意包含空格，在 shell 脚本中必须加双引号遍历。
         */
        val DSH_DESKTOP_APP_BINARIES = listOf(
            "/Applications/DeepSeek Harness.app/Contents/Resources/runtime/cli/bin/dsh",
            "\$HOME/Applications/DeepSeek Harness.app/Contents/Resources/runtime/cli/bin/dsh",
            "/Applications/DSH.app/Contents/Resources/runtime/cli/bin/dsh",
            "\$HOME/Applications/DSH.app/Contents/Resources/runtime/cli/bin/dsh",
            "/opt/DeepSeek Harness/resources/runtime/cli/bin/dsh",
            "/opt/deepseek-harness/resources/runtime/cli/bin/dsh",
            "/usr/lib/deepseek-harness/resources/runtime/cli/bin/dsh",
            "\$HOME/.local/share/deepseek-harness/runtime/cli/bin/dsh",
            "\$HOME/.dsh/bin/dsh",
        )

        /** 构建通用的远端 dsh 自动检索 POSIX shell 片段（覆盖 PATH、CLI 包管理器、macOS/Linux 桌面客户端及 Spotlight/进程反推）。 */
        fun buildDshResolveSnippet(tagPrefix: String): String = buildString {
            appendLine("_find_dsh() {")
            // 1. 先加载用户常用 shell profile（macOS 默认 zsh，sh -lc 不会自动读 ~/.zprofile / ~/.zshrc）
            appendLine("  for pf in \"\$HOME/.profile\" \"\$HOME/.bash_profile\" \"\$HOME/.bashrc\" \"\$HOME/.zprofile\" \"\$HOME/.zshrc\"; do")
            appendLine("    [ -f \"\$pf\" ] && . \"\$pf\" >/dev/null 2>&1 || true")
            appendLine("  done")
            appendLine("  if command -v dsh >/dev/null 2>&1; then")
            appendLine("    P=\$(command -v dsh)")
            appendLine("    [ -f \"\$P\" ] && [ -x \"\$P\" ] && { printf '%s\\n' \"\$P\"; return 0; }")
            appendLine("  fi")
            // 2. 扫描常见 CLI 包管理器目录
            appendLine("  for c in ${DSH_SEARCH_DIRS.joinToString(" ")}; do")
            appendLine("    if [ -f \"\$c/dsh\" ] && [ -x \"\$c/dsh\" ]; then printf '%s\\n' \"\$c/dsh\"; return 0; fi")
            appendLine("  done")
            // 3. 扫描 DeepSeek Harness 桌面客户端（macOS .app / Linux）内置的 runtime/cli/bin/dsh
            val quotedAppBins = DSH_DESKTOP_APP_BINARIES.joinToString(" ") { "\"$it\"" }
            appendLine("  for b in $quotedAppBins; do")
            appendLine("    if [ -f \"\$b\" ] && [ -x \"\$b\" ]; then printf '%s\\n' \"\$b\"; return 0; fi")
            appendLine("  done")
            // 4. macOS Spotlight (mdfind) 动态检索安装在任意位置的 DeepSeek Harness.app
            appendLine("  if command -v mdfind >/dev/null 2>&1; then")
            appendLine("    APP=\$(mdfind \"kMDItemFSName == 'DeepSeek Harness.app'\" 2>/dev/null | head -n 1)")
            appendLine("    if [ -n \"\$APP\" ] && [ -f \"\$APP/Contents/Resources/runtime/cli/bin/dsh\" ] && [ -x \"\$APP/Contents/Resources/runtime/cli/bin/dsh\" ]; then")
            appendLine("      printf '%s\\n' \"\$APP/Contents/Resources/runtime/cli/bin/dsh\"; return 0")
            appendLine("    fi")
            appendLine("  fi")
            // 5. 从正在运行的 DeepSeek Harness 桌面客户端进程反推内置 dsh 路径
            appendLine("  PROC_APP=\$(ps -eo args= 2>/dev/null | sed -n 's|^\\(/.*\\.app\\)/Contents/MacOS/.*|\\1|p' | grep -i -E 'DeepSeek|DSH' | head -n 1)")
            appendLine("  if [ -n \"\$PROC_APP\" ] && [ -f \"\$PROC_APP/Contents/Resources/runtime/cli/bin/dsh\" ] && [ -x \"\$PROC_APP/Contents/Resources/runtime/cli/bin/dsh\" ]; then")
            appendLine("    printf '%s\\n' \"\$PROC_APP/Contents/Resources/runtime/cli/bin/dsh\"; return 0")
            appendLine("  fi")
            // 6. 从本 App 之前成功启动过的 ~/.dsh-app-remote/web.cmd 中提取
            appendLine("  if [ -f \"\$HOME/.dsh-app-remote/web.cmd\" ]; then")
            appendLine("    OLD=\$(sed -n \"s/^'\\([^']*\\)' web$/\\1/p\" \"\$HOME/.dsh-app-remote/web.cmd\" 2>/dev/null | head -n 1)")
            appendLine("    if [ -n \"\$OLD\" ] && [ -f \"\$OLD\" ] && [ -x \"\$OLD\" ]; then printf '%s\\n' \"\$OLD\"; return 0; fi")
            appendLine("  fi")
            appendLine("  return 1")
            appendLine("}")
            appendLine("DSH_BIN=\$(_find_dsh)")
            appendLine("if [ -z \"\$DSH_BIN\" ]; then printf '$tagPrefix nodsh\\n'; exit 127; fi")
            appendLine("PATH=\"\$(dirname \"\$DSH_BIN\"):\$PATH\"; export PATH")
            appendLine("printf '$tagPrefix dsh %s\\n' \"\$DSH_BIN\"")
        }

        suspend fun connect(
            user: String,
            host: String,
            port: Int,
            password: String,
            keyName: String,
            knownHosts: String? = null,
        ): SshSession = withContext(Dispatchers.IO) {
            val jsch = JSch()
            // 主机密钥固定（TOFU）：首次连接信任并写入 App 私有 known_hosts，
            // 之后同名主机的公钥变化会被 JSch 直接拒绝，避免中间人。
            val knownHostsPath = knownHosts?.takeIf { it.isNotBlank() } ?: KnownHostsStore.path()
            runCatching { jsch.setKnownHosts(knownHostsPath) }
            // 私钥只在内存/临时文件中解密：materialize 到私有 cacheDir，认证结束立即删除。
            val keyNames = if (keyName.isNotBlank()) {
                listOf(keyName)
            } else {
                SshKeyStore.listKeys().map { it.name }
            }
            val tempKeys = keyNames.mapNotNull { n ->
                runCatching { SshKeyStore.materialize(n) }.getOrNull()
            }
            try {
                tempKeys.forEach { f -> runCatching { jsch.addIdentity(f.absolutePath) } }
                val s = jsch.getSession(user, host, port)
                if (password.isNotBlank()) s.setPassword(password)
                s.setConfig(
                    "PreferredAuthentications",
                    if (password.isNotBlank()) "publickey,password,keyboard-interactive" else "publickey"
                )
                // 调用方显式指定的 known_hosts 视为严格校验；默认的 TOFU 文件允许首次写入。
                s.setConfig(
                    "StrictHostKeyChecking",
                    if (knownHosts.isNullOrBlank()) "accept-new" else "yes",
                )
                // 调大 JSch Channel 输入管道缓冲区（默认仅 32KB，大历史快照可达 1~2MB+，设为 16MB 防阻塞）
                s.setConfig("max_input_buffer_size", (16 * 1024 * 1024).toString())
                s.serverAliveInterval = 15_000
                s.serverAliveCountMax = 3
                s.timeout = 15_000
                s.connect()
                SshSession(s)
            } finally {
                tempKeys.forEach { runCatching { it.delete() } }
            }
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

    /** 从解析出的 dsh 路径探测（支持 CLI 部署路径与 macOS/Linux DeepSeek Harness 客户端路径自动检索）。 */
    suspend fun resolveDsh(configured: String): String? {
        val trimCfg = configured.trim()
        if (trimCfg.isNotBlank()) {
            val q = RemoteShell.shQuote(trimCfg)
            val checkCfg = buildString {
                appendLine("C=$q")
                // 支持用户直接填可执行文件、填 .app 包路径或填所在目录
                appendLine("for cand in \"\$C\" \"\$C/Contents/Resources/runtime/cli/bin/dsh\" \"\$C/dsh\" \"\$C/bin/dsh\"; do")
                appendLine("  if [ -f \"\$cand\" ] && [ -x \"\$cand\" ]; then printf 'DSHAPP-dsh %s\\n' \"\$cand\"; exit 0; fi")
                appendLine("done")
                appendLine("echo NO")
            }
            val r = run(checkCfg, 15_000)
            r.stdout.lineSequence()
                .firstOrNull { it.startsWith("DSHAPP-dsh ") }
                ?.removePrefix("DSHAPP-dsh ")?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let { return it }
        }
        val script = buildDshResolveSnippet("DSHAPP")
        val r = run(script, 20_000)
        return r.stdout.lineSequence()
            .firstOrNull { it.startsWith("DSHAPP dsh ") }
            ?.removePrefix("DSHAPP dsh ")?.trim()
            ?.takeIf { it.isNotEmpty() }
    }

    /** 探测远端指定 host:port 是否已监听（复用判断在 bootstrap 里）。 */
    suspend fun probeLocalPort(remotePort: Int, remoteHost: String = "127.0.0.1"): Boolean {
        val safeHost = remoteHost.trim().takeIf { it.matches(Regex("^[0-9A-Za-z._-]+$")) } ?: "127.0.0.1"
        // jsch 不暴露裸 direct-tcpip，用 nc/ss 探测更稳
        return runCatching {
            val r = run(
                "if command -v ss >/dev/null 2>&1; then ss -lnt 2>/dev/null | grep -q \":$remotePort \" && echo OPEN || echo CLOSED; " +
                    "elif command -v nc >/dev/null 2>&1; then nc -z $safeHost $remotePort >/dev/null 2>&1 && echo OPEN || echo CLOSED; " +
                    "else (exec 3<>/dev/tcp/$safeHost/$remotePort) 2>/dev/null && echo OPEN || echo CLOSED; fi",
                8000
            )
            r.stdout.contains("OPEN")
        }.getOrDefault(false)
    }

    /** SSH 会话是否仍可用（jsch Session 未断开）。 */
    fun isAlive(): Boolean = runCatching { session.isConnected }.getOrDefault(false)

    fun disconnect() {
        runCatching { session.disconnect() }
    }
}
