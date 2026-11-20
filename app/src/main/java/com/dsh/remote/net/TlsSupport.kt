package com.dsh.remote.net

import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * 自签 / 内网证书的显式信任开关（对应 `GatewayEntry.allowInsecureTls`，默认关闭）。
 *
 * 只对用户在连接里显式勾选的网关生效；不做全局静默降级。
 */
object TlsSupport {

    private class TrustAllManager : X509TrustManager {
        override fun checkClientTrusted(chain: Array<X509Certificate>?, authType: String?) = Unit
        override fun checkServerTrusted(chain: Array<X509Certificate>?, authType: String?) = Unit
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    fun trustAllManager(): X509TrustManager = TrustAllManager()

    fun trustAllContext(manager: X509TrustManager = TrustAllManager()): SSLContext =
        SSLContext.getInstance("TLS").apply {
            init(null, arrayOf<TrustManager>(manager), SecureRandom())
        }

    fun acceptAllHostnames(): HostnameVerifier = HostnameVerifier { _, _ -> true }
}