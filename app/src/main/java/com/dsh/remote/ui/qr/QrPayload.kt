package com.dsh.remote.ui.qr

import com.dsh.remote.gateway.ConnectionKind
import com.dsh.remote.gateway.buildSshHost
import com.dsh.remote.gateway.normalizeGatewayUrlAndToken
import com.dsh.remote.gateway.parseConnectLink
import com.dsh.remote.gateway.parseSshHostParts

/**
 * 二维码承载的「连接串」：要么是网关启动链接（URL + token），要么是 SSH 连接串。
 *
 * 设计约束：
 * - 纯 Kotlin，不引用任何 Android 类型，方便 JVM 单测；
 * - 解析结果与 `detectConnectionKind` / `normalizeGatewayUrlAndToken` 的既有行为保持一致，
 *   扫出来的内容直接可用于「添加设备」表单，无需二次清洗。
 */
data class QrPayload(
    /** 识别出的连接类型：GATEWAY = 网关直连，SSH = SSH 隧道 */
    val kind: ConnectionKind,
    /** 已规范化的网关地址（不含 token 查询参数，也不含末尾 `/`） */
    val gatewayUrl: String = "",
    /** 启动 token；可能来自 `?token=` 或 `#k=`，也可能为空 */
    val token: String = "",
    /** 已规范化的 `user@host[:port]` SSH 连接串 */
    val sshHost: String = "",
    /**
     * 链接里的凭证来自 `#k=` 片段（dsh-remote 端到端加密链接）。
     * 这种链接只能在浏览器里由加密 shim 使用，不能当作网关启动 token 兑换。
     */
    val encrypted: Boolean = false,
    /**
     * 自托管 connect 链接携带的连接密码（`/__dsh/connect?password=`）。
     * 非空时 App 应弹密码输入框（以此预填），用密码而非 token 兑换会话。
     */
    val connectPassword: String = "",
    /** 是否为自托管 connect 链接。 */
    val isConnect: Boolean = false,
) {
    /** 完整启动链接：网关 = URL + token，SSH = 连接串本身。 */
    val launchLink: String
        get() = if (kind == ConnectionKind.GATEWAY) linkOf(gatewayUrl, token) else sshHost

    val isGateway: Boolean get() = kind == ConnectionKind.GATEWAY

    companion object {
        /** 与顶层 [parse] 等价的入口，便于 `QrPayload.parse(...)` 调用。 */
        fun parse(text: String): QrPayload? = com.dsh.remote.ui.qr.parse(text)

        /** 与顶层 [linkOf] 等价的入口。 */
        fun linkOf(url: String, token: String): String = com.dsh.remote.ui.qr.linkOf(url, token)
    }
}

/** `?token=` / `&token=` / 开头的 `token=` */
private val TOKEN_PARAM = Regex("""(?:[?&]|^)token=([^&#\s]+)""")

/** 分享链接里的短 token 片段：`#k=` / `?k=` / `&k=` */
private val FRAGMENT_KEY_PARAM = Regex("""(?:[#&?]|^)k=([^&#\s]+)""")

/** `user@host:port` / `user@host` */
private val USER_HOST = Regex("""^([^@\s/]+)@([^@\s/]+)""" + "$")

/** 裸 `host:port`（含 IPv6 方括号写法），端口必须是数字 */
private val BARE_HOST_PORT = Regex(
    """^(?:[A-Za-z0-9](?:[A-Za-z0-9._-]*[A-Za-z0-9])?|\[[0-9A-Fa-f:.]+\]):(\d{1,5})$""",
)

/**
 * 解析扫码 / 粘贴进来的文本：
 * 1. `http(s)://...?token=...`
 * 2. `http(s)://.../#k=...`
 * 3. `ssh://user@host:port`
 * 4. `user@host:port`
 *
 * 识别不了（空白、纯文字、非法端口、缺 host）→ `null`，由 UI 侧给出提示。
 */
fun parse(text: String): QrPayload? {
    // 二维码里偶尔带换行/首尾空白，取第一段非空内容即可
    val s = text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: return null

    if (s.startsWith("http://", ignoreCase = true) || s.startsWith("https://", ignoreCase = true)) {
        return parseGateway(s)
    }
    if (s.startsWith("ssh://", ignoreCase = true)) {
        val body = s.substringAfter("://").substringBefore('/').substringBefore('?').trim()
        return sshPayload(body)
    }
    if (USER_HOST.matches(s)) return sshPayload(s)
    if (BARE_HOST_PORT.matches(s)) return sshPayload(s)
    return null
}

/** 把 token 拼进 URL 的 `?token=`，保留已有 query，且绝不重复拼接。 */
fun linkOf(url: String, token: String): String {
    val (cleanUrl, embeddedToken) = normalizeGatewayUrlAndToken(url, token)
    if (cleanUrl.isBlank()) return ""
    val effectiveToken = embeddedToken.trim().ifBlank { fragmentKeyOf(url) }
    if (effectiveToken.isBlank()) return cleanUrl
    val separator = if (cleanUrl.contains('?')) "&" else "?"
    return "$cleanUrl${separator}token=$effectiveToken"
}

private fun parseGateway(raw: String): QrPayload? {
    // 自托管 connect 链接优先：https://TUNNEL/__dsh/connect?password=XXX
    parseConnectLink(raw)?.let { (rootUrl, password) ->
        return QrPayload(
            kind = ConnectionKind.GATEWAY,
            gatewayUrl = rootUrl,
            token = "",
            connectPassword = password,
            isConnect = true,
        )
    }
    // 先做结构校验：`https://` 后面必须有非空 authority（host[:port]），否则视为非法
    val body = raw.substringAfter("://")
    val authority = body.substringBefore('/').substringBefore('?').substringBefore('#').trim()
    val hostPart = authority.substringAfterLast('@').substringBefore(':').trim()
    if (authority.isEmpty() || authority.contains(' ') || hostPart.isEmpty()) return null

    val queryToken = TOKEN_PARAM.find(raw)?.groupValues?.getOrNull(1)?.trim().orEmpty()
    val fragmentKey = fragmentKeyOf(raw)
    val token = queryToken.ifBlank { fragmentKey }
    val (cleanUrl, _) = normalizeGatewayUrlAndToken(raw)
    if (cleanUrl.isBlank() || !cleanUrl.contains("://")) return null
    return QrPayload(
        kind = ConnectionKind.GATEWAY,
        gatewayUrl = cleanUrl,
        token = token,
        encrypted = queryToken.isBlank() && fragmentKey.isNotBlank(),
    )
}

private fun sshPayload(hostPart: String): QrPayload? {
    val part = hostPart.trim()
    if (part.isEmpty()) return null
    val (user, host, port) = parseSshHostParts(part)
    if (host.isBlank() || host.any { it.isWhitespace() }) return null
    if (host == ":" || host.startsWith(':')) return null
    if (port.isNotBlank() && (port.toIntOrNull() == null || port.toInt() !in 1..65535)) return null
    // 纯 host（既无 user 也无 port）会让「添加设备」无法判定意图，按非法处理
    if (user.isBlank() && port.isBlank()) return null
    val sshHost = buildSshHost(user, host, port)
    if (sshHost.isBlank()) return null
    return QrPayload(kind = ConnectionKind.SSH, sshHost = sshHost)
}

/** 扫码重连错误类别（UI 侧据此给出中文提示）。 */
enum class ReconnectScanError { INVALID, SSH, ENCRYPTED }

/**
 * 扫码重连回填的凭证。**刻意不含设备名**：编辑页拿到它只更新 URL / Token / 连接密码，
 * 设备名保留用户当前正在编辑的值（结构层面杜绝扫码覆盖设备名）。
 */
data class ReconnectPrefill(
    val gatewayUrl: String,
    val launchToken: String,
    val connectPassword: String,
)

/**
 * 把扫码文本映射为「重连回填」。成功返回 (回填, null)，失败返回 (null, 错误类别)。
 * 纯 Kotlin，便于 JVM 单测；SSH / 端到端加密链接一律拒绝用于网关重连。
 */
fun parseReconnectScan(text: String): Pair<ReconnectPrefill?, ReconnectScanError?> {
    val payload = QrPayload.parse(text) ?: return null to ReconnectScanError.INVALID
    if (payload.kind == ConnectionKind.SSH) return null to ReconnectScanError.SSH
    if (payload.encrypted) return null to ReconnectScanError.ENCRYPTED
    return ReconnectPrefill(
        gatewayUrl = payload.gatewayUrl.trim(),
        launchToken = payload.token.trim(),
        connectPassword = payload.connectPassword.trim(),
    ) to null
}

private fun fragmentKeyOf(raw: String): String =
    FRAGMENT_KEY_PARAM.find(raw)?.groupValues?.getOrNull(1)?.trim().orEmpty()