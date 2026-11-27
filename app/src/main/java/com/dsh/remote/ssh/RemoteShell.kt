package com.dsh.remote.ssh

/**
 * POSIX sh 引号与远端路径处理（对齐 dsh-Go `remote_shell.dart`）。
 */
object RemoteShell {

    /** Single-quote [value] for POSIX sh. */
    fun shQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    /**
     * `sh -lc '<script>'`：登录 shell 跑脚本，让 ~/.profile / ~/.bashrc 的 PATH 生效，
     * 同时兼容 bash/zsh/fish/busybox 账号。
     *
     * 注意：fish 会解释单引号内的 `\\` 和 `\'`，所以把反斜杠和引号挪到引号外。
     */
    fun loginShell(script: String): String {
        val escaped = script.replace(Regex("['\\\\]")) { m -> "'\\${m.value}'" }
        return "sh -lc '$escaped'"
    }

    /** `token=…` 值打码，日志尾部可安全展示。 */
    fun redactTokens(text: String): String =
        text.replace(Regex("token=[^\\s&#]+", RegexOption.IGNORE_CASE), "token=•••")

    /** 远端路径里 `~` 由远端 shell 展开。 */
    fun pathExpr(path: String): String {
        val p = path.trim()
        return when {
            p == "~" -> "\$HOME"
            p.startsWith("~/") -> "\$HOME/" + shQuote(p.substring(2))
            else -> shQuote(p)
        }
    }

    /** 把 `~` 按已知的远端 home 展开为绝对路径。 */
    fun absolutePath(path: String?, home: String?): String? {
        val p = path?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val h = home?.trim()?.takeIf { it.isNotEmpty() } ?: return p
        return when {
            p == "~" -> h
            p.startsWith("~/") -> h.trimEnd('/') + "/" + p.substring(2)
            else -> p
        }
    }

    /** 从 `dsh web: http://127.0.0.1:3080/?token=xxx` 这类行里抽 URL。 */
    fun findLaunchUrl(text: String): String? =
        Regex("https?://\\S+").find(text)?.value?.trim()

    /** 从 URL 抽 host（0.0.0.0 / :: 归为 127.0.0.1）。 */
    fun hostOf(url: String): String? = runCatching {
        val raw = java.net.URI(url).host?.trim()?.removePrefix("[")?.removeSuffix("]")
        when {
            raw.isNullOrEmpty() -> null
            raw == "0.0.0.0" || raw == "::" -> "127.0.0.1"
            else -> raw
        }
    }.getOrNull()

    /** 从 URL 抽 port（缺省 80/443）。 */
    fun portOf(url: String): Int? {
        return runCatching { java.net.URI(url).let { u -> if (u.port > 0) u.port else if (u.scheme == "https") 443 else 80 } }
            .getOrNull()
    }

    /** 从 URL 抽 token 查询参数。 */
    fun tokenOf(url: String): String? = runCatching {
        val q = java.net.URI(url).rawQuery ?: return null
        q.split('&').firstOrNull { it.startsWith("token=") }?.substringAfter("token=")?.takeIf { it.isNotEmpty() }
    }.getOrNull()
}
