package com.dsh.remote.gateway

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GatewayRegistryTest {
    @Test
    fun `encode-decode roundtrip preserves entries`() {
        val reg = GatewayRegistry(
            listOf(
                GatewayEntry(id = "1", kind = ConnectionKind.SSH, name = "homelab", sshHost = "u@h:22", dshPath = "/opt/dsh", remotePort = 13080),
                GatewayEntry(id = "2", kind = ConnectionKind.GATEWAY, name = "vps", url = "https://dsh.example.com/dsh/", launchToken = ""),
            )
        )
        val back = GatewayRegistry.decode(reg.encode())
        assertEquals(2, back.entries.size)
        assertEquals(ConnectionKind.SSH, back.entries[0].kind)
        assertEquals("/opt/dsh", back.entries[0].dshPath)
        assertEquals("https://dsh.example.com/dsh/", back.entries[1].url)
    }

    @Test
    fun `decode of garbage yields empty registry`() {
        assertTrue(GatewayRegistry.decode("not json").entries.isEmpty())
    }

    @Test
    fun `name uniqueness is case insensitive on upsert path`() {
        // 模拟 ViewModel.upsert 的过滤逻辑
        val existing = listOf(GatewayEntry(id = "a", kind = ConnectionKind.SSH, name = "Homelab"))
        val incoming = GatewayEntry(id = "b", kind = ConnectionKind.SSH, name = "homelab")
        val merged = existing.filterNot { it.id == incoming.id || it.name.equals(incoming.name, ignoreCase = true) } + incoming
        assertEquals(1, merged.size)
        assertEquals("b", merged[0].id)
    }

    @Test
    fun `launch token cleared entry has no token`() {
        val e = GatewayEntry(id = "3", kind = ConnectionKind.GATEWAY, name = "x", url = "https://a/", launchToken = "tok")
        val cleared = e.copy(launchToken = "")
        assertFalse(cleared.launchToken.isNotBlank())
    }
}
