package com.dsh.remote.ui.qr

import com.dsh.remote.gateway.ConnectionKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class QrPayloadTest {

    @Test
    fun parsesGatewayLinkWithToken() {
        val payload = requirePayload("https://dsh.example.com:8443/?token=abc123")
        assertEquals(ConnectionKind.GATEWAY, payload.kind)
        assertEquals("https://dsh.example.com:8443", payload.gatewayUrl)
        assertEquals("abc123", payload.token)
        assertEquals("https://dsh.example.com:8443?token=abc123", payload.launchLink)
    }

    @Test
    fun parsesGatewayLinkWithFragmentKey() {
        val payload = requirePayload("https://gateway.example.com/#k=secret-token")
        assertEquals(ConnectionKind.GATEWAY, payload.kind)
        assertEquals("https://gateway.example.com", payload.gatewayUrl)
        assertEquals("secret-token", payload.token)
        assertEquals("https://gateway.example.com?token=secret-token", payload.launchLink)
    }

    @Test
    fun parsesGatewayLinkKeepingOtherQueryParams() {
        val payload = requirePayload("http://192.168.1.10:8080/dsh/?foo=1&token=t9&bar=2")
        assertEquals(ConnectionKind.GATEWAY, payload.kind)
        assertEquals("http://192.168.1.10:8080/dsh?foo=1&bar=2", payload.gatewayUrl)
        assertEquals("t9", payload.token)
        assertEquals("http://192.168.1.10:8080/dsh?foo=1&bar=2&token=t9", payload.launchLink)
    }

    @Test
    fun parsesGatewayUrlWithoutToken() {
        val payload = requirePayload("https://plain.example.com/")
        assertEquals(ConnectionKind.GATEWAY, payload.kind)
        assertEquals("https://plain.example.com", payload.gatewayUrl)
        assertEquals("", payload.token)
        // 无 token 时二维码内容就是 URL 本身
        assertEquals("https://plain.example.com", payload.launchLink)
    }

    @Test
    fun parsesSshUri() {
        val payload = requirePayload("ssh://ubuntu@10.0.0.5:2222")
        assertEquals(ConnectionKind.SSH, payload.kind)
        assertEquals("ubuntu@10.0.0.5:2222", payload.sshHost)
        assertEquals("ubuntu@10.0.0.5:2222", payload.launchLink)
    }

    @Test
    fun parsesBareSshString() {
        val withPort = requirePayload("root@203.0.113.7:22")
        assertEquals(ConnectionKind.SSH, withPort.kind)
        // 端口 22 是默认值，按既有 buildSshHost 规则会被省略
        assertEquals("root@203.0.113.7", withPort.sshHost)

        val withoutPort = requirePayload("root@203.0.113.7")
        assertEquals(ConnectionKind.SSH, withoutPort.kind)
        assertEquals("root@203.0.113.7", withoutPort.sshHost)
    }

    @Test
    fun parsesBareHostPortAsSsh() {
        val payload = requirePayload("10.0.0.5:2222")
        assertEquals(ConnectionKind.SSH, payload.kind)
        assertEquals("10.0.0.5:2222", payload.sshHost)
    }

    @Test
    fun toleratesSurroundingWhitespaceAndNewlines() {
        val payload = requirePayload("\n  https://dsh.example.com:8443/?token=abc  \n")
        assertEquals(ConnectionKind.GATEWAY, payload.kind)
        assertEquals("abc", payload.token)
    }

    @Test
    fun rejectsInvalidInput() {
        assertNull(QrPayload.parse(""))
        assertNull(QrPayload.parse("     "))
        assertNull(QrPayload.parse("hello world"))
        assertNull(QrPayload.parse("这是一段普通文字"))
        assertNull(QrPayload.parse("https://"))
        assertNull(QrPayload.parse("https:///?token=x"))
        assertNull(QrPayload.parse("https://:8443/?token=x"))
        assertNull(QrPayload.parse("foo:bar"))
        assertNull(QrPayload.parse("ftp://example.com/file"))
    }

    @Test
    fun linkOfJoinsSeparateTokenAndUrl() {
        assertEquals(
            "https://dsh.example.com:8443?token=tok123",
            QrPayload.linkOf("https://dsh.example.com:8443", "tok123"),
        )
        // 末尾带 `/` 的地址会被规范化掉，保证不会拼出非法路径
        assertEquals(
            "https://dsh.example.com:8443?token=tok123",
            QrPayload.linkOf("https://dsh.example.com:8443/", "tok123"),
        )
    }

    @Test
    fun linkOfKeepsExistingQuery() {
        assertEquals(
            "https://gateway.example.com?a=1&b=2&token=t",
            QrPayload.linkOf("https://gateway.example.com/?a=1&b=2", "t"),
        )
    }

    @Test
    fun linkOfDoesNotDuplicateToken() {
        val replaced = QrPayload.linkOf("https://gateway.example.com/?token=old", "new")
        assertEquals("https://gateway.example.com?token=new", replaced)
        assertEquals(1, Regex("token=").findAll(replaced).count())

        val kept = QrPayload.linkOf("https://gateway.example.com/?token=same", "")
        assertEquals("https://gateway.example.com?token=same", kept)
        assertEquals(1, Regex("token=").findAll(kept).count())

        // 参数里已经带 token= 的整串也不会被拼成两份
        val fromFullLink = QrPayload.linkOf("https://gateway.example.com/?token=abc", "abc")
        assertEquals("https://gateway.example.com?token=abc", fromFullLink)
        assertTrue(Regex("token=").findAll(fromFullLink).count() == 1)
    }

    @Test
    fun linkOfRecoversTokenFromFragmentKey() {
        assertEquals(
            "https://gateway.example.com?token=abc",
            QrPayload.linkOf("https://gateway.example.com/#k=abc", ""),
        )
    }

    /** 小工具：等价于 parse(text)!!，让断言更短。 */
    private fun requirePayload(text: String) = requireNotNull(QrPayload.parse(text)) { "无法解析：$text" }

    @Test
    fun `fragment key marks link as encrypted`() {
        val payload = QrPayload.parse("https://abc.trycloudflare.com/#k=ZhSqpB9V1fn9dUh4ZISA7c8IG")
        assertNotNull(payload)
        assertEquals(ConnectionKind.GATEWAY, payload!!.kind)
        assertTrue(payload.encrypted)
        assertEquals("ZhSqpB9V1fn9dUh4ZISA7c8IG", payload.token)
    }

    @Test
    fun `query token is not encrypted`() {
        val payload = QrPayload.parse("https://gw.example.com/?token=abc123")
        assertNotNull(payload)
        assertFalse(payload!!.encrypted)
    }

}