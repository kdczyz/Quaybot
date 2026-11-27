package com.dsh.remote.ssh

import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 远端 DSH 引导（对齐 dsh-Go `remote_bootstrap.dart`）。
 *
 * 状态目录 `~/.dsh-app-remote/`（mode 700）：
 * - `web.pid`  dsh web 的 pid
 * - `web.st`   pid 的 start-time（防 pid 复用）
 * - `web.log`  stdout/stderr，每次启动清空 → 最后一行 token 必属当前进程
 * - `web.cmd`  启动命令；同一 pid 但命令变了要求显式重启
 *
 * 启动形态固定为 `<command> --host 127.0.0.1 --port 0 --no-open`：
 * 端口 0 让 OS 挑，真实端口从启动行读；进程用 nohup 脱离 SSH 会话。
 */
class RemoteDshBootstrap(
    private val shell: SshSession,
    private val launchCommand: String = DEFAULT_LAUNCH_COMMAND,
    private val workingDirectory: String? = null,
    private val environment: Map<String, String> = emptyMap(),
    private val startTimeoutSec: Int = 60,
) {
    companion object {
        const val DEFAULT_LAUNCH_COMMAND = "dsh web"
        /** 远端状态目录 */
        const val STATE_DIR = "\$HOME/.dsh-app-remote"
        /** 结构化输出前缀，登录 banner 不会被误认 */
        private const val TAG = "DSHAPP"
    }

    data class Endpoint(
        /** 远端网关端口 */
        val port: Int,
        /** 启动行里的 token，只在该进程生命周期内有效 */
        val token: String,
        val pid: Int? = null,
        val reused: Boolean = false,
        val home: String? = null,
        val dshPath: String? = null,
        /** 远端网关监听地址（如 127.0.0.1 或 10.0.0.140） */
        val host: String = "127.0.0.1",
    ) {
        /** DSH fence 认可的 Host 头 */
        val authority: String get() = "${host.ifBlank { "127.0.0.1" }}:$port"
    }

    data class Probe(
        val home: String? = null,
        val pid: Int? = null,
        val sameCommand: Boolean = false,
        val launchLine: String? = null,
        /** 远端存在桌面端 desktop profile 配置但 web profile 为空，需要同步并重启一次。 */
        val needSync: Boolean = false,
    ) {
        val reusable: Boolean
            get() = pid != null && sameCommand && !needSync && RemoteShell.tokenOf(launchLine ?: "") != null
    }

    class BootstrapException(message: String, val detail: String? = null) : Exception(message)

    private fun prelude(): String = buildString {
        appendLine("umask 077")
        for ((k, v) in environment) {
            if (!Regex("^[A-Za-z_][A-Za-z0-9_]*$").matches(k)) continue
            appendLine("$k=${RemoteShell.shQuote(v)}; export $k")
        }
        appendLine("D=\"$STATE_DIR\"")
        // pid 重启后可能被复用：用进程 start-time 绑定归属
        appendLine(
            """
            _st() {
              if [ -r "/proc/${'$'}1/stat" ]; then
                S=${'$'}(cat "/proc/${'$'}1/stat" 2>/dev/null) || return 1
                S=${'$'}{S##*) }
                set -- ${'$'}S
                [ "${'$'}#" -ge 20 ] || return 1
                shift 19
                printf '%s\n' "${'$'}1"
              else
                ps -p "${'$'}1" -o lstart= 2>/dev/null
              fi
            }
            ours() {
              kill -0 "${'$'}1" 2>/dev/null || return 1
              if [ -f "${'$'}D/web.st" ]; then
                A=${'$'}(_st "${'$'}1") || return 1
                B=${'$'}(cat "${'$'}D/web.st" 2>/dev/null) || return 1
                [ -n "${'$'}A" ] && [ -n "${'$'}B" ] && [ "${'$'}A" = "${'$'}B" ]
                return ${'$'}?
              fi
              A=${'$'}(ps -p "${'$'}1" -o args= 2>/dev/null) || return 1
              case "${'$'}A" in
                *'--host 127.0.0.1 --port 0 --no-open'*) return 0;;
                *) return 1;;
              esac
            }
            _desktop_host() {
              DPID=${'$'}(ps -eo pid=,args= 2>/dev/null | grep 'dsh-desktop-host/lib/index.js' | grep -v grep | awk '{print ${'$'}1}' | head -n 1)
              [ -n "${'$'}DPID" ] || return 1
              DPORT=""
              LSOF_BIN=""
              if command -v lsof >/dev/null 2>&1; then LSOF_BIN="lsof"; elif [ -x /usr/sbin/lsof ]; then LSOF_BIN="/usr/sbin/lsof"; fi
              if [ -n "${'$'}LSOF_BIN" ]; then
                DPORT=${'$'}("${'$'}LSOF_BIN" -Pan -p "${'$'}DPID" -iTCP -sTCP:LISTEN 2>/dev/null | sed -n 's/.*127\.0\.0\.1:\([0-9][0-9]*\).*/\1/p' | head -n 1)
              fi
              if [ -z "${'$'}DPORT" ] && command -v ss >/dev/null 2>&1; then
                DPORT=${'$'}(ss -lntp 2>/dev/null | grep "pid=${'$'}DPID," | sed -n 's/.*127\.0\.0\.1:\([0-9][0-9]*\).*/\1/p' | head -n 1)
              fi
              [ -n "${'$'}DPORT" ] || return 1
              DSEC=""
              for cf in "${'$'}HOME/.dsh/.credentials.yaml" "${'$'}HOME/.dsh/credentials.yaml"; do
                if [ -f "${'$'}cf" ]; then
                  DSEC=${'$'}(awk '/client-connection\/browser-session/{f=1} f && /secret:/{print ${'$'}2; exit}' "${'$'}cf" 2>/dev/null | tr -d '\r"'\''')
                  [ -n "${'$'}DSEC" ] && break
                fi
              done
              [ -n "${'$'}DSEC" ] || return 1
              DNOW=${'$'}(date +%s 2>/dev/null || printf '0')
              printf '%s %s %s %s\n' "${'$'}DPID" "${'$'}DPORT" "${'$'}DSEC" "${'$'}DNOW"
              return 0
            }
            _existing_web() {
              OWN_PID=""
              if [ -f "${'$'}D/web.pid" ]; then OWN_PID=${'$'}(cat "${'$'}D/web.pid" 2>/dev/null); fi
              PIDS=${'$'}(ps -eo pid=,args= 2>/dev/null | awk '/dsh/ && / web/ && !/awk/ && !/grep/ {print ${'$'}1}')
              for P in ${'$'}PIDS; do
                [ -n "${'$'}P" ] || continue
                [ "${'$'}P" = "${'$'}OWN_PID" ] && continue
                ARGS=${'$'}(ps -p "${'$'}P" -o args= 2>/dev/null) || continue
                EPORT=${'$'}(printf '%s\n' "${'$'}ARGS" | sed -nE 's/.*--port[[:space:]]+([0-9]+).*/\1/p')
                if [ -z "${'$'}EPORT" ] || [ "${'$'}EPORT" = "0" ]; then
                  if command -v ss >/dev/null 2>&1; then
                    EPORT=${'$'}(ss -lntp 2>/dev/null | grep "pid=${'$'}P," | sed -nE 's/.*:([0-9]+)[[:space:]].*/\1/p' | head -n 1)
                  fi
                fi
                if [ -z "${'$'}EPORT" ] || [ "${'$'}EPORT" = "0" ]; then
                  if command -v lsof >/dev/null 2>&1; then
                    EPORT=${'$'}(lsof -Pan -p "${'$'}P" -iTCP -sTCP:LISTEN 2>/dev/null | sed -nE 's/.*:([0-9]+)[[:space:]]+\(LISTEN\).*/\1/p' | head -n 1)
                  fi
                fi
                [ -n "${'$'}EPORT" ] && [ "${'$'}EPORT" != "0" ] || continue
                EURL=""
                for lf in "${'$'}HOME/logs/dsh-web.log" "${'$'}HOME/.dsh/logs/dsh-web.log" "${'$'}HOME/dsh-web.log"; do
                  [ -f "${'$'}lf" ] || continue
                  EURL=${'$'}(grep -aoE "https?://[^[:space:]]*:${'$'}{EPORT}/\\?token=[A-Za-z0-9_-]+" "${'$'}lf" 2>/dev/null | tail -n 1)
                  [ -n "${'$'}EURL" ] && break
                done
                if [ -z "${'$'}EURL" ] && command -v journalctl >/dev/null 2>&1; then
                  EURL=${'$'}(journalctl --user -u dsh-web.service -n 80 --no-pager 2>/dev/null | grep -aoE "https?://[^[:space:]]*:${'$'}{EPORT}/\\?token=[A-Za-z0-9_-]+" | tail -n 1)
                fi
                if [ -n "${'$'}EURL" ]; then
                  printf '%s %s\n' "${'$'}P" "${'$'}EURL"
                  return 0
                fi
              done
              return 1
            }
            """.trimIndent()
        )
    }

    private fun probeScript(): String = buildString {
        append(prelude())
        appendLine("printf '$TAG home %s\\n' \"\$HOME\"")
        // 若远端正在运行 DeepSeek Harness 桌面客户端（dsh-desktop-host），直接接入该进程端口与内存态，
        // 并关掉可能残留的独立 dsh web 副本，保证手机端与桌面客户端会话列表、工作区和消息 100% 实时同步。
        appendLine("DH=\$(_desktop_host)")
        appendLine("if [ -n \"\$DH\" ]; then")
        append(stopOldScript())
        appendLine("  set -- \$DH")
        appendLine("  printf '$TAG alive %s\\n' \"\$1\"")
        appendLine("  printf '$TAG samecmd\\n'")
        appendLine("  printf '$TAG url http://127.0.0.1:%s/?token=secret_%s_%s\\n' \"\$2\" \"\$4\" \"\$3\"")
        appendLine("  exit 0")
        appendLine("fi")
        // 优先检索并复用远端已启动的 dsh web 网关（如 dsh-web.service），避免重复拉起多个网关实例。
        appendLine("EW=\$(_existing_web)")
        appendLine("if [ -n \"\$EW\" ]; then")
        append(stopOldScript())
        appendLine("  set -- \$EW")
        appendLine("  printf '$TAG alive %s\\n' \"\$1\"")
        appendLine("  printf '$TAG samecmd\\n'")
        appendLine("  printf '$TAG url %s\\n' \"\$2\"")
        appendLine("  exit 0")
        appendLine("fi")
        appendLine("if grep -qE '^[[:space:]]*-[[:space:]]+id:' \"\$HOME/.dsh/profiles/desktop/cordis.patch.yml\" 2>/dev/null; then")
        appendLine("  if ! grep -qE '^[[:space:]]*-[[:space:]]+id:' \"\$HOME/.dsh/profiles/web/cordis.patch.yml\" 2>/dev/null; then")
        appendLine("    printf '$TAG needsync\\n'")
        appendLine("  fi")
        appendLine("fi")
        appendLine("if [ -f \"\$D/web.pid\" ]; then")
        appendLine("  P=\$(cat \"\$D/web.pid\" 2>/dev/null)")
        appendLine("  if [ -n \"\$P\" ] && ours \"\$P\"; then")
        appendLine("    printf '$TAG alive %s\\n' \"\$P\"")
        appendLine("    if [ \"\$(cat \"\$D/web.cmd\" 2>/dev/null)\" = ${RemoteShell.shQuote(launchCommand)} ]; then printf '$TAG samecmd\\n'; fi")
        appendLine("    L=\$(grep -E 'https?://[^ ]*[?&]token=' \"\$D/web.log\" 2>/dev/null | tail -n 1)")
        appendLine("    printf '$TAG url %s\\n' \"\$L\"")
        appendLine("  else")
        appendLine("    rm -f \"\$D/web.pid\"")
        appendLine("  fi")
        appendLine("fi")
        appendLine("true")
    }

    private fun stopOldScript(): String = buildString {
        appendLine("if [ -f \"\$D/web.pid\" ]; then")
        appendLine("  P=\$(cat \"\$D/web.pid\" 2>/dev/null)")
        appendLine("  if [ -n \"\$P\" ] && ours \"\$P\"; then")
        appendLine("    if command -v pkill >/dev/null 2>&1; then pkill -TERM -P \"\$P\" 2>/dev/null; fi")
        appendLine("    kill \"\$P\" 2>/dev/null")
        appendLine("    i=0; while kill -0 \"\$P\" 2>/dev/null && [ \$i -lt 10 ]; do sleep 1; i=\$((i+1)); done")
        appendLine("    ours \"\$P\" && kill -9 \"\$P\" 2>/dev/null")
        appendLine("  fi")
        appendLine("  rm -f \"\$D/web.pid\"")
        appendLine("fi")
    }

    /** 与 SshSession.buildDshResolveSnippet 保持一致：自动查找 CLI 与桌面客户端内置 dsh。 */
    private val dshSearchScript: String = SshSession.buildDshResolveSnippet(TAG)

    private fun startScript(forceRestart: Boolean): String = buildString {
        val seconds = startTimeoutSec.coerceIn(5, 600)
        append(prelude())
        appendLine("printf '$TAG home %s\\n' \"\$HOME\"")
        appendLine("mkdir -p \"\$D\" || { printf '$TAG nodir\\n'; exit 70; }")
        appendLine("chmod 700 \"\$D\" 2>/dev/null")
        if (forceRestart) {
            append(stopOldScript())
        } else {
            appendLine("if [ -f \"\$D/web.pid\" ]; then")
            appendLine("  P=\$(cat \"\$D/web.pid\" 2>/dev/null)")
            appendLine("  if [ -n \"\$P\" ] && ours \"\$P\"; then printf '$TAG shared\\n'; exit 73; fi")
            appendLine("fi")
        }
        // 若远端安装了 DeepSeek Harness 桌面客户端（配置保存在 desktop profile），且 web profile 为空，自动同步过去
        appendLine("if grep -qE '^[[:space:]]*-[[:space:]]+id:' \"\$HOME/.dsh/profiles/desktop/cordis.patch.yml\" 2>/dev/null; then")
        appendLine("  if ! grep -qE '^[[:space:]]*-[[:space:]]+id:' \"\$HOME/.dsh/profiles/web/cordis.patch.yml\" 2>/dev/null; then")
        appendLine("    mkdir -p \"\$HOME/.dsh/profiles/web\" 2>/dev/null")
        appendLine("    cp \"\$HOME/.dsh/profiles/desktop/cordis.patch.yml\" \"\$HOME/.dsh/profiles/web/cordis.patch.yml\" 2>/dev/null || true")
        appendLine("  fi")
        appendLine("fi")
        if (launchCommand.trim() == DEFAULT_LAUNCH_COMMAND) append(dshSearchScript)
        val cwd = workingDirectory?.trim().orEmpty()
        if (cwd.isNotEmpty()) {
            appendLine("cd ${RemoteShell.pathExpr(cwd)} 2>/dev/null || printf '$TAG nocwd\\n'")
        }
        appendLine("printf '%s' ${RemoteShell.shQuote(launchCommand)} > \"\$D/web.cmd\"")
        appendLine(": > \"\$D/web.log\"")
        appendLine("NO_COLOR=1; export NO_COLOR")
        appendLine("N=\"\"; if command -v nohup >/dev/null 2>&1; then N=nohup; fi")
        appendLine("\$N $launchCommand --host 127.0.0.1 --port 0 --no-open </dev/null >>\"\$D/web.log\" 2>&1 &")
        appendLine("P=\$!")
        appendLine("_st \"\$P\" > \"\$D/web.st\"")
        appendLine("printf '%s\\n' \"\$P\" > \"\$D/web.pid\"")
        appendLine("printf '$TAG started %s\\n' \"\$P\"")
        appendLine("i=0")
        appendLine("while [ \$i -lt $seconds ]; do")
        appendLine("  L=\$(grep -E 'https?://[^ ]*[?&]token=' \"\$D/web.log\" 2>/dev/null | tail -n 1)")
        appendLine("  if [ -n \"\$L\" ]; then printf '$TAG url %s\\n' \"\$L\"; exit 0; fi")
        appendLine("  if ! kill -0 \"\$P\" 2>/dev/null; then")
        appendLine("    printf '$TAG exited\\n'; tail -n 20 \"\$D/web.log\" 2>/dev/null | sed 's/^/$TAG log /'; exit 1")
        appendLine("  fi")
        appendLine("  sleep 1; i=\$((i+1))")
        appendLine("done")
        appendLine("printf '$TAG timeout\\n'; tail -n 20 \"\$D/web.log\" 2>/dev/null | sed 's/^/$TAG log /'; exit 1")
    }

    // ---------------------------------------------------------------- 解析

    private fun tagged(stdout: String): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        for (raw in stdout.split('\n')) {
            val line = raw.trimEnd()
            if (!line.startsWith("$TAG ")) continue
            val rest = line.substring(TAG.length + 1)
            val sp = rest.indexOf(' ')
            out += if (sp < 0) rest to "" else rest.substring(0, sp) to rest.substring(sp + 1)
        }
        return out
    }

    private fun parseProbe(stdout: String): Probe {
        var home: String? = null
        var pid: Int? = null
        var same = false
        var url: String? = null
        var needSync = false
        for ((k, v) in tagged(stdout)) {
            when (k) {
                "home" -> home = v.takeIf { it.isNotEmpty() }
                "alive" -> pid = v.trim().toIntOrNull()
                "samecmd" -> same = true
                "needsync" -> needSync = true
                // 日志行形如 "dsh web: http://127.0.0.1:3080/?token=…"——先抽出纯 URL 再存
                "url" -> url = RemoteShell.findLaunchUrl(v)
            }
        }
        return Probe(home, pid, same, url, needSync)
    }

    private fun parseStart(result: SshSession.ExecResult): Endpoint {
        var home: String? = null
        var dsh: String? = null
        var pid: Int? = null
        var url: String? = null
        var noDsh = false
        var exited = false
        var timedOut = false
        var shared = false
        val log = mutableListOf<String>()

        for ((k, v) in tagged(result.stdout)) {
            when (k) {
                "home" -> home = v.takeIf { it.isNotEmpty() }
                "dsh" -> dsh = v.trim()
                "started" -> pid = v.trim().toIntOrNull()
                "url" -> url = RemoteShell.findLaunchUrl(v)   // 同 parseProbe：抽纯 URL
                "shared" -> shared = true
                "nodsh" -> noDsh = true
                "exited" -> exited = true
                "timeout" -> timedOut = true
                "log" -> log += v
            }
        }
        if (shared) throw BootstrapException(
            "远端已有本次启动的 DSH 实例（状态目录被占用）；可先复用或显式重启。"
        )
        val parsedToken = url?.let { RemoteShell.tokenOf(it) }
        val parsedPort = url?.let { RemoteShell.portOf(it) }
        val parsedHost = url?.let { RemoteShell.hostOf(it) } ?: "127.0.0.1"
        if (parsedToken != null && parsedPort != null) {
            return Endpoint(parsedPort, parsedToken, pid, false, home, dsh, host = parsedHost)
        }
        val tail = RemoteShell.redactTokens(log.joinToString("\n")).trim()
        if (noDsh || (exited && Regex("command not found|not found|No such file|ENOENT", RegexOption.IGNORE_CASE).containsMatchIn(tail))) {
            throw BootstrapException(
                "远端没有 dsh 可执行文件。",
                listOf(
                    "npm install -g @deepseek-ai/dsh",
                    "也可以启动命令改成绝对路径，如 /usr/local/bin/dsh web",
                    tail,
                ).filter { it.isNotBlank() }.joinToString("\n")
            )
        }
        if (timedOut) throw BootstrapException("dsh web 启动超时。", tail.ifEmpty { null })
        if (exited) throw BootstrapException("dsh web 启动后退出。", tail.ifEmpty { null })
        val stderr = result.stderr.trim()
        throw BootstrapException(
            "dsh web 启动失败。",
            listOfNotNull(result.exitCode?.let { "exit=$it" }, stderr.takeIf { it.isNotEmpty() }?.lines()?.take(6)?.joinToString("\n"), tail.ifEmpty { null })
                .joinToString("\n")
        )
    }

    // ---------------------------------------------------------------- 对外

    /**
     * 复用健康实例，否则启动一个。
     *
     * @param adopt 接管模式：远端存在**用别的命令启动**的实例时（例如命令行参数变了、
     *              或早期版本用裸 `dsh web` 起的），不再直接报错，而是接管它：
     *              从它自己的启动日志里取端口与 token，直接复用，进程不重启 → 会话不中断。
     *              只有日志里确实没有 token 时，才退化为重启该实例。
     */
    suspend fun ensureRunning(
        forceRestart: Boolean = false,
        adopt: Boolean = false,
        onDetail: (String) -> Unit = {},
    ): Endpoint {
        if (!forceRestart) {
            val p = probe()
            if (p.reusable) {
                val url = p.launchLine!!
                val port = RemoteShell.portOf(url)!!
                val token = RemoteShell.tokenOf(url)!!
                val host = RemoteShell.hostOf(url) ?: "127.0.0.1"
                onDetail("复用远端实例 $host:$port")
                return Endpoint(port, token, p.pid, reused = true, home = p.home, host = host)
            }
            if (p.pid != null) {
                if (p.needSync) {
                    onDetail("正在同步桌面客户端配置并重启远端网关 …")
                    return start(forceRestart = true)
                }
                // ~/.dsh-app-remote 是本 App 专属状态目录，ours() 已校验进程归属：
                // 优先免重启复用（保住远端正在运行的会话），若日志无可用 token 再自动重启。
                val url = p.launchLine
                val port = url?.let { RemoteShell.portOf(it) }
                val token = url?.let { RemoteShell.tokenOf(it) }
                val host = url?.let { RemoteShell.hostOf(it) } ?: "127.0.0.1"
                if (port != null && token != null) {
                    onDetail(if (adopt) "接管远端已有实例 $host:$port" else "复用远端实例 $host:$port")
                    return Endpoint(port, token, p.pid, reused = true, home = p.home, host = host)
                }
                onDetail("远端实例缺少启动 token，正在重启 …")
                return start(forceRestart = true)
            }
        }
        onDetail("正在远端启动 dsh web …")
        return start(forceRestart)
    }

    suspend fun probe(): Probe {
        val r = shell.run(probeScript(), 25_000)
        return parseProbe(r.stdout)
    }

    suspend fun start(forceRestart: Boolean = false): Endpoint {
        val r = shell.runBootstrap(startScript(forceRestart), (startTimeoutSec + 20) * 1000L)
        return parseStart(r)
    }

    /** 停掉本 App 托管的实例（断连时不调用：服务要活得比手机连接久）。 */
    suspend fun stop() {
        shell.run(prelude() + stopOldScript() + "true\n", 15_000)
    }
}
