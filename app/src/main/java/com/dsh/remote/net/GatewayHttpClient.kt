package com.dsh.remote.net

import okhttp3.OkHttpClient
import okhttp3.Request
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
                val trustAll = object : javax.net.ssl.X509TrustManager {
                    override fun checkClientTrusted(chain: Array<java.security.cert.X509Certificate>?, authType: String?) {}
                    override fun checkServerTrusted(chain: Array<java.security.cert.X509Certificate>?, authType: String?) {}
                    override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = arrayOf()
                }
                val ssl = javax.net.ssl.SSLContext.getInstance("TLS").apply {
                    init(null, arrayOf(trustAll), java.security.SecureRandom())
                }
                sslSocketFactory(ssl.socketFactory, trustAll)
                hostnameVerifier { _, _ -> true }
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
        return runCatching {
            client.newCall(build("$base/?token=$launchToken").build()).execute().use { resp: Response ->
                android.util.Log.i("DshHttp", "exchange: code=${resp.code} reqUrl=${resp.request.url} reqHost=${resp.request.headers("Host")} setCookie=${resp.headers.values("Set-Cookie").size}")
                val setCookie = resp.headers.values("Set-Cookie")
                val mintedNames = setCookie.filter { it.startsWith("dsh-auth-") }
                if (mintedNames.isEmpty()) return@use false
                // CookieJar 已按请求 URL 存了一份；隧道场景权威键是远端 authority，补存一份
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

    /** 健康检查：拿到 cookie 后 GET / 期待 200（对齐 checkHealth）。 */
    fun checkHealth(url: String, authority: String? = hostHeader): Boolean = runCatching {
        client.newCall(build(url.trimEnd('/') + "/").build()).execute().use { it.isSuccessful }
    }.getOrElse { false }
}
