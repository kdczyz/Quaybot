package com.dsh.remote.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * 账号登录回调转发器回归：
 * - origin 必须是 DSH `loginOrigin` 接受的 loopback + 显式端口形态；
 * - 只转发 `/oauth/callback`，不能变成通用代理；
 * - 宿主的 302（location 指向平台授权完成页）必须原样回给手机浏览器。
 */
class AccountCallbackRelayTest {

    @Test
    fun originIsLoopbackWithExplicitPort() {
        assertEquals("http://127.0.0.1:41234", AccountCallbackRelay.loopbackOrigin(41234))
        assertTrue(AccountCallbackRelay.loopbackOrigin(41234).startsWith("http://127.0.0.1:"))
    }

    @Test
    fun onlyLoopbackHttpOriginsAreAccepted() {
        // 与 DSH loginOrigin 对齐：SSH 隧道口与本地转发器都合法
        assertTrue(AccountCallbackRelay.isAcceptedCallbackOrigin("http://127.0.0.1:41234"))
        assertTrue(AccountCallbackRelay.isAcceptedCallbackOrigin("http://localhost:8080"))
        assertTrue(AccountCallbackRelay.isAcceptedCallbackOrigin("http://[::1]:9000"))
        assertTrue(AccountCallbackRelay.isAcceptedCallbackOrigin("http://127.0.0.1:41234/"))
        // 旧实现传的网关 baseUrl 就是被拒的那一类
        assertFalse(AccountCallbackRelay.isAcceptedCallbackOrigin("http://10.0.0.140:3080"))
        assertFalse(AccountCallbackRelay.isAcceptedCallbackOrigin("https://127.0.0.1:41234"))
        assertFalse(AccountCallbackRelay.isAcceptedCallbackOrigin("https://survivor-tutorial-electricity-leave.trycloudflare.com"))
        assertFalse(AccountCallbackRelay.isAcceptedCallbackOrigin("http://127.0.0.1:0"))
        assertFalse(AccountCallbackRelay.isAcceptedCallbackOrigin("http://127.0.0.1:41234/dsh"))
    }

    @Test
    fun onlyCallbackPathIsRelayed() {
        assertTrue(AccountCallbackRelay.isRelayablePath("/oauth/callback"))
        assertTrue(AccountCallbackRelay.isRelayablePath("/oauth/callback?code=abc&state=xyz"))
        assertTrue(AccountCallbackRelay.isRelayablePath("/dsh/authorize?authorize_id=x"))
        assertTrue(AccountCallbackRelay.isRelayablePath("/dsh/authorized?login_source=web"))
        assertFalse(AccountCallbackRelay.isRelayablePath("/api/account/startSignIn"))
        assertFalse(AccountCallbackRelay.isRelayablePath("/oauth/callback/extra"))
        assertFalse(AccountCallbackRelay.isRelayablePath("/dsh/authorize/extra"))
        assertFalse(AccountCallbackRelay.isRelayablePath("/"))
    }

    @Test
    fun targetKeepsGatewayMountPrefix() {
        val url = AccountCallbackRelay.joinTarget(
            targetBase = "https://dsh.example.com/dsh",
            pathAndQuery = "/oauth/callback?code=abc&state=xyz",
        )
        assertEquals("https://dsh.example.com/dsh/oauth/callback?code=abc&state=xyz", url)

        val tunnel = AccountCallbackRelay.joinTarget(
            targetBase = "http://127.0.0.1:34567/",
            pathAndQuery = "/oauth/callback",
        )
        assertEquals("http://127.0.0.1:34567/oauth/callback", tunnel)
    }

    @Test
    fun parsesOnlyOriginFormRequests() {
        assertEquals("GET" to "/oauth/callback?code=a", AccountCallbackRelay.parseRequestLine("GET /oauth/callback?code=a HTTP/1.1"))
        assertEquals("HEAD" to "/oauth/callback", AccountCallbackRelay.parseRequestLine("head /oauth/callback HTTP/1.1"))
        assertNull(AccountCallbackRelay.parseRequestLine("CONNECT dsh.example.com:443 HTTP/1.1"))
        assertNull(AccountCallbackRelay.parseRequestLine("garbage"))
    }

    @Test
    fun relaysCallbackAndPassesThroughRedirect() {
        // 假宿主：模拟 DSH webServer 的 /oauth/callback 行为（302 到平台完成页）
        val host = ServerSocket(0, 10, java.net.InetAddress.getByName("127.0.0.1"))
        val hostSawCookie = java.util.concurrent.atomic.AtomicReference("")
        val done = CountDownLatch(1)
        thread(isDaemon = true) {
            while (!host.isClosed) {
                val socket = runCatching { host.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    val input = socket.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                    val requestLine = input.readLine().orEmpty()
                    var cookie = ""
                    while (true) {
                        val line = input.readLine() ?: break
                        if (line.isEmpty()) break
                        if (line.startsWith("Cookie:", ignoreCase = true)) cookie = line.substringAfter(':').trim()
                    }
                    hostSawCookie.set(cookie)
                    val location = if (requestLine.startsWith("GET ")) {
                        "https://platform.deepseek.com/dsh/authorized?login_source=web"
                    } else {
                        "https://platform.deepseek.com/dsh/authorized?login_source=web"
                    }
                    val body = ""
                    val out = socket.getOutputStream()
                    out.write(
                        (
                            "HTTP/1.1 302 Found\r\n" +
                                "location: $location\r\n" +
                                "cache-control: no-store\r\n" +
                                "content-length: 0\r\n" +
                                "connection: close\r\n\r\n"
                            ).toByteArray(Charsets.ISO_8859_1),
                    )
                    out.flush()
                    runCatching { socket.close() }
                }
            }
            done.countDown()
        }

        val relay = AccountCallbackRelay.start(
            targetBase = "http://127.0.0.1:${host.localPort}",
            headerProvider = { mapOf("Cookie" to "dsh-auth-test=1") },
            lifetimeMs = 30_000,
        )
        try {
            val origin = relay.origin
            assertTrue(origin.startsWith("http://127.0.0.1:"))
            assertTrue(relay.port > 0)

            val conn = java.net.URL("$origin/oauth/callback?code=abc&state=xyz").openConnection() as java.net.HttpURLConnection
            conn.instanceFollowRedirects = false
            val code = conn.responseCode
            val location = conn.getHeaderField("location")
            conn.disconnect()

            assertEquals(302, code)
            assertEquals("https://platform.deepseek.com/dsh/authorized?login_source=web", location)
            assertTrue(hostSawCookie.get().contains("dsh-auth-test=1"))
        } finally {
            relay.close()
            host.close()
            assertTrue(done.await(2, TimeUnit.SECONDS))
        }
    }
}