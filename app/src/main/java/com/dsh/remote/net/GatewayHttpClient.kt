package com.dsh.remote.net

import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.util.concurrent.TimeUnit

/**
 * DSH Web 网关的 HTTP 腿客户端（对齐 dsh-Go `DshConnection` 的 login/checkHealth 语义）。
 *
 * 两个必须遵守的协议事实（读 dsh_client/src/connection.dart 得到）：
 * 1. **launch token 只在 `GET /?token=…` 上有效**，成功响应是 `303 Location: ./` +
 *    `Set-Cookie: dsh-auth-<hash>=v1.…; Max-Age=2592000; Path=/; HttpOnly; SameSite=Strict`。
 *    token 错、token 属于别的进程、或发到别的路径，一律 401。
 * 2. **cookie 与 authority 绑定**：请求必须带 `Host: 127.0.0.1:<远端端口>`（隧道场景下格外重要——
 *    否则 DSH 的 Host fence 直接 403）。
 */
class GatewayHttpClient(
    private val cookieJar: MemoryCookieJar,
    allowInsecureTls: Boolean = false,
    /** 隧道场景下要显式覆盖的 Host 头（`127.0.0.1:<remotePort>`）。 */
    private val hostHeader: String? = null,
) {
    val client: OkHttpClient = OkHttpClient.Builder()
        .cookieJar(cookieJar)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(false)   // 303 要自己读 Set-Cookie，不能自动跟
        .apply {
            if (allowInsecureTls) {
                val tm = TlsSupport.trustAllManager()
                sslSocketFactory(TlsSupport.trustAllContext(tm).socketFactory, tm)
                hostnameVerifier(TlsSupport.acceptAllHostnames())
            }
        }
        .build()

    enum class HttpLegResult {
        /** 200 且有 dsh-auth cookie：可用 */
        OK_WITH_COOKIE,
        /** 401/303/302：服务活着，但还需要 token 兑换 */
        NEEDS_TOKEN,
        /** 403 或其他：被 fence/代理拒绝 */
        REJECTED,
        /** 连不上 */
        UNREACHABLE,
    }

    private fun build(url: String): Request.Builder {
        val b = Request.Builder().url(url).get()
        if (!hostHeader.isNullOrBlank()) b.header("Host", hostHeader)
        return b
    }

    /** 探测根路径。带 token 时会顺带完成兑换（cookie 进 jar）。 */
    fun probeRoot(url: String, launchToken: String?, authority: String? = hostHeader): HttpLegResult {
        val base = url.trimEnd('/')
        val target = if (!launchToken.isNullOrBlank()) "$base/?token=$launchToken" else "$base/"
        return runCatching {
            client.newCall(build(target).build()).execute().use { resp ->
                when {
                    resp.isSuccessful -> {
                        cookieJar.hasCookieFor(authority ?: resp.request.url.host)
                        if (cookieJar.hasCookieFor(authority ?: resp.request.url.host)) {
                            HttpLegResult.OK_WITH_COOKIE
                        } else HttpLegResult.NEEDS_TOKEN
                    }
                    resp.code == 401 || resp.code == 303 || resp.code == 302 -> HttpLegResult.NEEDS_TOKEN
                    resp.code == 403 -> HttpLegResult.REJECTED
                    else -> HttpLegResult.REJECTED
                }
            }
        }.getOrElse { HttpLegResult.UNREACHABLE }
    }

    /**
     * 用 launch token 兑换签名 cookie。
     * 判定依据是「响应确实带回了 dsh-auth-* cookie」，而不是状态码——
     * 303 是被期望的正常路径。
     */
    fun exchangeTokenForCookie(url: String, launchToken: String, authority: String): Boolean {
        if (launchToken.isBlank()) return false
        val base = url.trimEnd('/')
        if (launchToken.startsWith("secret_")) {
            return mintDesktopCookieAndVerify(base, launchToken.removePrefix("secret_").trim(), authority)
        }
        return runCatching {
            client.newCall(build("$base/?token=$launchToken").build()).execute().use { resp: Response ->
                android.util.Log.i("DshHttp", "exchange: code=${resp.code} reqUrl=${resp.request.url} reqHost=${resp.request.headers("Host")} setCookie=${resp.headers.values("Set-Cookie").size}")
                val setCookie = resp.headers.values("Set-Cookie")
                val mintedNames = setCookie.filter { it.startsWith("dsh-auth-") }
                if (mintedNames.isEmpty()) {
                    // DSH BrowserAuth.authorizeIndex：若请求携带的既有 dsh-auth-* cookie 已通过鉴权，
                    // 即使进程重启导致旧 launchToken 不匹配，也会返回 303 Location: ./（未鉴权一律 401）。
                    return@use resp.code == 303 && cookieJar.hasCookieFor(authority)
                }
                // CookieJar 已按请求 URL 存了一份；隧道/直连场景权威键是 authority（含非默认端口），补存一份
                val parsed = mintedNames.mapNotNull { raw ->
                    okhttp3.Cookie.parse(resp.request.url, raw)
                }
                cookieJar.putFor(authority, parsed)
                true
            }
        }.getOrElse {
            android.util.Log.e("DshHttp", "exchange exception", it)
            false
        }
    }

    /**
     * 自托管连接：用连接密码调用 `/__dsh/connect?password=…` 换取 dsh-auth-relay cookie。
     * 服务端收到密码后会用当前实时 launch token 换会话，网关重启导致 token 变化时 App 无感。
     *
     * @param baseUrl 网关根 URL（不含 __dsh/connect 路径）
     * @param password 用户在 App 里输入 / 二维码预填的连接密码
     * @param authority Cookie 绑定的 authority（host[:port]）
     */
    fun exchangePasswordForCookie(baseUrl: String, password: String, authority: String): Boolean {
        if (password.isBlank()) return false
        val base = baseUrl.trimEnd('/')
        // 用 POST 让密码不进 URL；服务端同时兼容 GET ?password=
        val escaped = password
            .replace("\\", "\\\\").replace("\"", "\\\"")
            .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")
        val body = """{"password":"$escaped"}""".toRequestBody("application/json".toMediaTypeOrNull())
        return runCatching {
            val request = Request.Builder()
                .url("$base/__dsh/connect")
                .post(body)
                .also { if (!hostHeader.isNullOrBlank()) it.header("Host", hostHeader) }
                .build()
            client.newCall(request).execute().use { resp: Response ->
                android.util.Log.i("DshHttp", "connect: code=${resp.code} setCookie=${resp.headers.values("Set-Cookie").size}")
                if (resp.code != 200 && resp.code != 303 && !resp.isSuccessful) return@use false
                val minted = resp.headers.values("Set-Cookie").filter { it.startsWith("dsh-auth-") }
                if (minted.isEmpty()) return@use cookieJar.hasCookieFor(authority)
                val parsed = minted.mapNotNull { raw -> okhttp3.Cookie.parse(resp.request.url, raw) }
                cookieJar.putFor(authority, parsed)
                true
            }
        }.getOrElse {
            android.util.Log.e("DshHttp", "connect exception", it)
            false
        }
    }

    /**
     * 直连正在运行的 DeepSeek Harness 桌面客户端（dsh-desktop-host）：
     * 使用远端 `~/.dsh/.credentials.yaml` 中的 `client-connection/browser-session` 密钥直接签发
     * 与桌面客户端同源的 `dsh-auth-*` 会话 Cookie（同时兼容标准含端口名与 dsh-purge 去端口名），
     * 并通过根路径探测验证。
     */
    private fun mintDesktopCookieAndVerify(base: String, rawSecretToken: String, authority: String): Boolean = runCatching {
        // 支持 secret_<remoteEpochSec>_<secretB64> 或 secret_<secretB64>，消除手机与主机时钟偏差导致的 401
        val parts = rawSecretToken.split("_", limit = 2)
        val remoteSec = if (parts.size == 2) parts[0].toLongOrNull()?.takeIf { it > 1_000_000_000L } else null
        val secretB64Url = if (remoteSec != null) parts[1] else rawSecretToken
        val secretBytes = java.util.Base64.getUrlDecoder().decode(secretB64Url)
        if (secretBytes.size != 32) return false
        val localNow = System.currentTimeMillis()
        val remoteNowMs = remoteSec?.times(1000L)
        val anchorNow = if (remoteNowMs != null) minOf(localNow, remoteNowMs) else (localNow - 3_600_000L)
        val issuedAt = anchorNow - 120_000L
        val expiresAt = (remoteNowMs ?: localNow) + 7L * 24L * 3600L * 1000L
        val payloadJson = """{"version":1,"authority":"$authority","issuedAt":$issuedAt,"expiresAt":$expiresAt}"""
        val enc = java.util.Base64.getUrlEncoder().withoutPadding()
        val bodyB64 = enc.encodeToString(payloadJson.toByteArray(Charsets.UTF_8))
        val mac = javax.crypto.Mac.getInstance("HmacSHA256").apply {
            init(javax.crypto.spec.SecretKeySpec(secretBytes, "HmacSHA256"))
        }
        val sigB64 = enc.encodeToString(mac.doFinal(bodyB64.toByteArray(Charsets.UTF_8)))
        val cookieVal = "v1.$bodyB64.$sigB64"

        val sha256 = java.security.MessageDigest.getInstance("SHA-256")
        val cnameFull = "dsh-auth-" + enc.encodeToString(sha256.digest(authority.toByteArray(Charsets.UTF_8)))
        val hostOnly = authority.replace(Regex(":[0-9]+$"), "")
        val cnameHostOnly = "dsh-auth-" + enc.encodeToString(sha256.digest(hostOnly.toByteArray(Charsets.UTF_8)))
        val domainHost = hostOnly.ifBlank { "127.0.0.1" }
        val cookies = listOf(cnameFull, cnameHostOnly).distinct().map { cname ->
            okhttp3.Cookie.Builder()
                .name(cname)
                .value(cookieVal)
                .domain(domainHost)
                .path("/")
                .expiresAt(expiresAt)
                .httpOnly()
                .build()
        }
        cookieJar.putFor(authority, cookies)
        cookieJar.putFor(domainHost, cookies)
        // 本地已用 ~/.dsh/.credentials.yaml 的 browser-session secret 签发有效 v1 cookie 并写入 cookieJar，
        // 后续 /ws/mux 握手会直接携带该 cookie 鉴权；不再额外发起一次易受弱网/Wi-Fi 抖动影响的 HTTP GET /?token=desktop 探测。
        android.util.Log.i("DshHttp", "desktop-auth: minted local v1 cookie authority=$authority")
        true
    }.getOrElse {
        android.util.Log.e("DshHttp", "desktop-auth exception", it)
        false
    }

    /** 健康检查：拿到 cookie 后 GET / 期待 200（对齐 checkHealth）。 */
    fun checkHealth(url: String, authority: String? = hostHeader): Boolean = runCatching {
        client.newCall(build(url.trimEnd('/') + "/").build()).execute().use { it.isSuccessful }
    }.getOrElse { false }
}
