package com.dsh.remote.net

import com.dsh.remote.gateway.extractFragmentPsk
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class E2eCryptoTest {

    @Test
    fun accountBindProofMatchesNodeVector() {
        // ticket → bindKey=SHA256(ticket) → auth=account 的独立 context，须与宿主机 dsh-quay-bot crypto.mjs 逐字节一致
        val ticket = "user@example.com|acct111/remote1|1799999999999|nonce123"
        val bindKey = E2eCrypto.sha256(ticket.toByteArray(Charsets.US_ASCII))
        assertEquals("SgGdp7ADnG0gJmCdIOUjKX39sidTW5-ZlVtIcmuHZ6U", E2eCrypto.b64u(bindKey))
        val proof = E2eCrypto.bindProof(
            bindKey,
            "a1b2c3d4e5f60708",
            "c2VydmVyLXNwa2ktZGVtby1ieXRlcy0wMTIzNDU2Nzg5",
            "Y2xpZW50LXNwa2ktZGVtby1ieXRlcy05ODc2NTQzMjEw",
            "MDEyMzQ1Njc4OWFiY2RlZg",
            tunnelId = "acct111/remote1",
            auth = "account",
        )
        assertEquals("1ym_beWjKloe_NREZzbWC8uiVZjiCF53BftUXXRTWHc", E2eCrypto.b64u(proof))
        // account 与 psk/password 用不同 context，proof 绝不相等（防跨模式重放）
        assertNotEquals(
            E2eCrypto.b64u(E2eCrypto.bindProof(bindKey, "a1b2c3d4e5f60708", "c2VydmVyLXNwa2ktZGVtby1ieXRlcy0wMTIzNDU2Nzg5", "Y2xpZW50LXNwa2ktZGVtby1ieXRlcy05ODc2NTQzMjEw", "MDEyMzQ1Njc4OWFiY2RlZg", tunnelId = "acct111/remote1", auth = "psk")),
            E2eCrypto.b64u(proof),
        )
    }

    @Test
    fun matchesNodeCryptoV2TestVectorsByteForByte() {
        val tunnelId = "he912d48a5077e8a4"
        val kid = "a1b2c3d4e5f60708"
        val spk = "c2VydmVyLXNwa2ktZGVtby1ieXRlcy0wMTIzNDU2Nzg5"
        val cpk = "Y2xpZW50LXNwa2ktZGVtby1ieXRlcy05ODc2NTQzMjEw"
        val nonce = "MDEyMzQ1Njc4OWFiY2RlZg"
        val sid = E2eCrypto.unb64u("ZmVkY2JhOTg3NjU0MzIxMA")
        val secret = ByteArray(32) { 0x5a }

        val pwKey = E2eCrypto.derivePasswordKey("MySuperSecret#2026", tunnelId, 100_000)
        assertEquals("qIn0W-2NKU38Qmn4k-BXnBz8JzTQuK8k5Kv7wgb3qWo", E2eCrypto.b64u(pwKey))

        val proofPw = E2eCrypto.bindProof(pwKey, kid, spk, cpk, nonce, tunnelId = tunnelId, auth = "password")
        assertEquals("DwR2aGJ3Olfs9wXHKuVzJV8DDFKN2k7sZtQJs66aCN4", E2eCrypto.b64u(proofPw))

        val psk = ByteArray(32) { 0x33 }
        val proofPsk = E2eCrypto.bindProof(psk, kid, spk, cpk, nonce, tunnelId = tunnelId, auth = "psk")
        assertEquals("DVpnKHMQY70GMcI47yoThpgDIw68W8Qbxw16fiqV1Us", E2eCrypto.b64u(proofPsk))

        val derived = E2eCrypto.deriveKeys(
            secret = secret,
            salt = E2eCrypto.unb64u(nonce),
            kid = kid,
            spk = spk,
            cpk = cpk,
            sessionId = sid,
            tunnelId = tunnelId,
        )
        assertEquals("UwAjNFM9ZlsJyvef3A6YQfoK-U7OtLXa5DcS2j3H0a4", E2eCrypto.b64u(derived.c2s))
        assertEquals("6BZEzfvOU23LIq0dQA6yzD3GUnLA6oDhua9-UoQD3lQ", E2eCrypto.b64u(derived.s2c))

        val aad = E2eCrypto.frameAadExtra("c2s", tunnelId)
        val nodeFrame = E2eCrypto.unb64u("AQEAAAAqgkhd1Z_nQvHDVHOprtkbAhF6G65ZRvOwaVtFrkuLcQ")
        val opened = E2eCrypto.openFrame(derived.c2s, sid, nodeFrame, aad)
        assertEquals(42L, opened.seq)
        assertEquals(E2eCrypto.FRAME_DATA, opened.type)
        assertEquals("你好 E2EE v2!", String(opened.plaintext, Charsets.UTF_8))

        // Kotlin 端封出的密文帧必须与 Node 完全一致
        val kotlinFrame = E2eCrypto.sealFrame(
            key = derived.c2s,
            sid = sid,
            seq = 42L,
            type = E2eCrypto.FRAME_DATA,
            plaintext = "你好 E2EE v2!".toByteArray(Charsets.UTF_8),
            aadExtra = aad,
        )
        assertArrayEquals(nodeFrame, kotlinFrame)

        // 跨隧道隔离：更换 tunnelId 必须解密失败
        val otherTunnelAad = E2eCrypto.frameAadExtra("c2s", "h9f4734ca17fb42dc")
        assertThrows(Exception::class.java) {
            E2eCrypto.openFrame(derived.c2s, sid, nodeFrame, otherTunnelAad)
        }
    }

    @Test
    fun ecdhKeyAgreementAndTunnelIsolation() {
        val server = E2eCrypto.generateEcKeyPair()
        val client = E2eCrypto.generateEcKeyPair()
        val s1 = E2eCrypto.sharedSecret(server.private, E2eCrypto.spkiB64u(client))
        val s2 = E2eCrypto.sharedSecret(client.private, E2eCrypto.spkiB64u(server))
        assertArrayEquals(s1, s2)
        assertEquals(32, s1.size)

        val salt = ByteArray(16) { 7 }
        val sid = ByteArray(16) { 9 }
        val keysA = E2eCrypto.deriveKeys(s1, salt, "kid1", E2eCrypto.spkiB64u(server), E2eCrypto.spkiB64u(client), sid, "htunnelA")
        val keysB = E2eCrypto.deriveKeys(s1, salt, "kid1", E2eCrypto.spkiB64u(server), E2eCrypto.spkiB64u(client), sid, "htunnelB")
        assertNotEquals(E2eCrypto.b64u(keysA.c2s), E2eCrypto.b64u(keysB.c2s))
        assertNotEquals(E2eCrypto.b64u(keysA.s2c), E2eCrypto.b64u(keysB.s2c))

        val pwA = E2eCrypto.derivePasswordKey("same-pass", "htunnelA", 10_000)
        val pwB = E2eCrypto.derivePasswordKey("same-pass", "htunnelB", 10_000)
        assertNotEquals(E2eCrypto.b64u(pwA), E2eCrypto.b64u(pwB))
    }

    @Test
    fun frameDecoderAndReplayWindow() {
        val key = ByteArray(32) { 1 }
        val sid = ByteArray(16) { 2 }
        val f1 = E2eCrypto.sealFrame(key, sid, 0L, E2eCrypto.FRAME_DATA, "one".toByteArray())
        val f2 = E2eCrypto.sealFrame(key, sid, 1L, E2eCrypto.FRAME_DATA, "two".toByteArray())
        val wire = E2eCrypto.encodeLengthPrefixed(f1) + E2eCrypto.encodeLengthPrefixed(f2)

        val dec = E2eCrypto.FrameDecoder()
        assertTrue(dec.push(wire.copyOfRange(0, 7)).isEmpty())
        val frames = dec.push(wire.copyOfRange(7, wire.size))
        assertEquals(2, frames.size)
        assertEquals("one", String(E2eCrypto.openFrame(key, sid, frames[0]).plaintext))
        assertEquals("two", String(E2eCrypto.openFrame(key, sid, frames[1]).plaintext))

        val win = E2eCrypto.ReplayWindow(8)
        assertTrue(win.accept(0))
        assertFalse(win.accept(0))
        assertTrue(win.accept(3))
        assertTrue(win.accept(2))
        assertFalse(win.accept(2))
        assertTrue(win.accept(20))
        assertFalse(win.accept(5))

        // 模拟大文件下载并发推进 3000 帧后，旧并发 WebSocket 帧仍在大窗口内被正常接收
        val largeWin = E2eCrypto.ReplayWindow(65536)
        assertTrue(largeWin.accept(100))
        for (s in 105L..3200L) {
            assertTrue(largeWin.accept(s))
        }
        assertTrue(largeWin.accept(101))
        assertFalse(largeWin.accept(101))
    }

    @Test
    fun extractFragmentPskParsesHashKey() {
        assertEquals(
            "ZhSqpB9V1fn9dUh4ZISA7c8IG",
            extractFragmentPsk("https://he912d48a5077e8a4.mibaot.us.ci/#k=ZhSqpB9V1fn9dUh4ZISA7c8IG"),
        )
        assertEquals("", extractFragmentPsk("https://he912d48a5077e8a4.mibaot.us.ci/?token=abc"))
    }

    @Test
    fun bulkTransferRequestsRouteToBulkLane() {
        val homeDownloadReq = okhttp3.Request.Builder()
            .url("https://demo.example.com/botmode/api/home-files/download?path=app.apk")
            .build()
        assertTrue(E2eHttpInterceptor.isBulkTransferRequest(homeDownloadReq, "/botmode/api/home-files/download?path=app.apk"))

        val explicitBulkReq = okhttp3.Request.Builder()
            .url("https://demo.example.com/api/custom")
            .header(E2eHttpInterceptor.HEADER_BULK_TRANSFER, "1")
            .build()
        assertTrue(E2eHttpInterceptor.isBulkTransferRequest(explicitBulkReq, "/api/custom"))

        val stateReq = okhttp3.Request.Builder()
            .url("https://demo.example.com/botmode/api/state")
            .build()
        assertFalse(E2eHttpInterceptor.isBulkTransferRequest(stateReq, "/botmode/api/state"))
    }
}
