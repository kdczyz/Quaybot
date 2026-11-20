package com.dsh.remote.gateway

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 新增字段与旧版注册表 JSON 的向后兼容。 */
class GatewayEntryCompatTest {

    @Test
    fun `legacy gateway json without allowInsecureTls decodes to false`() {
        val legacy = """
            {"entries":[{"id":"2","kind":"gateway","name":"vps","url":"https://dsh.example.com",
            "launchToken":"tok","authCookieJson":"","createdAt":1700000000000,"lastTestedAt":0,"lastTestSummary":""}]}
        """.trimIndent()
        val reg = GatewayRegistry.decode(legacy)
        assertEquals(1, reg.entries.size)
        assertFalse(reg.entries[0].allowInsecureTls)
    }

    @Test
    fun `allowInsecureTls survives roundtrip`() {
        val entry = GatewayEntry(
            id = "3",
            kind = ConnectionKind.GATEWAY,
            name = "self-signed",
            url = "https://192.168.1.10:8443",
            allowInsecureTls = true,
        )
        val back = GatewayRegistry.decode(GatewayRegistry(listOf(entry)).encode())
        assertTrue(back.entries[0].allowInsecureTls)
    }
}