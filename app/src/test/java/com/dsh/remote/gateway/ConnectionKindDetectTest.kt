package com.dsh.remote.gateway

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 自动识别连接类型：一个输入框同时支持「客户端托管 SSH 隧道」与「本地部署直连」。
 *
 * 判定规则：
 * - http(s)://… → GATEWAY（本地部署版 / 反代地址）
 * - ssh://…     → SSH
 * - user@host[:port] → SSH
 * - 裸 host[:port] / host → SSH（默认按主机处理）
 */
class ConnectionKindDetectTest {

    @Test
    fun `http and https urls are gateway`() {
        assertEquals(ConnectionKind.GATEWAY, detectConnectionKind("http://192.168.1.173:58967"))
        assertEquals(ConnectionKind.GATEWAY, detectConnectionKind("https://dsh.example.com/dsh/"))
        assertEquals(ConnectionKind.GATEWAY, detectConnectionKind("HTTP://LOCALHOST:3080"))
    }

    @Test
    fun `user at host is ssh`() {
        assertEquals(ConnectionKind.SSH, detectConnectionKind("a1412@192.168.1.173:22"))
        assertEquals(ConnectionKind.SSH, detectConnectionKind("root@example.com"))
        assertEquals(ConnectionKind.SSH, detectConnectionKind("ubuntu@161.33.207.91:22"))
    }

    @Test
    fun `explicit ssh scheme is ssh`() {
        assertEquals(ConnectionKind.SSH, detectConnectionKind("ssh://a1412@192.168.1.173:22"))
    }

    @Test
    fun `bare host or host port is ssh`() {
        assertEquals(ConnectionKind.SSH, detectConnectionKind("192.168.1.173:22"))
        assertEquals(ConnectionKind.SSH, detectConnectionKind("my-mac.local"))
        assertEquals(ConnectionKind.SSH, detectConnectionKind("  a1412@mac  "))
    }

    @Test
    fun `gateway url with path is gateway`() {
        assertEquals(ConnectionKind.GATEWAY, detectConnectionKind("https://app.example/ui/"))
        assertEquals(ConnectionKind.GATEWAY, detectConnectionKind("http://10.0.0.7:3080/dsh/"))
    }
}
