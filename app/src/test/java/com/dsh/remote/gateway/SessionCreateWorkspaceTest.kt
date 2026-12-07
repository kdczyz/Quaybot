package com.dsh.remote.gateway

import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 新建会话必须把会话真正归入所选工作区。
 *
 * 服务端 `session/create` 的规则：workspaceId 与 cwd 互斥；只有传了 workspaceId 才 attachSession。
 * 之前客户端只传 cwd，导致会话 header 有 cwd 却没进任何工作区的 sessionIds，
 * 服务端判为 Ungrouped，而手机端靠本地 cwd 兜底显示成 a 工作区——正是“显示 a、归属未分组”的根因。
 */
class SessionCreateWorkspaceTest {

    @Test
    fun `workspaceId present sends workspaceId and omits cwd so server attaches`() {
        val req = sessionCreateRequest(
            cwd = "/home/a",
            workspaceId = "ws-a",
            agentPreset = "standard",
            reuseId = "session-1",
        )
        assertEquals("ws-a", (req["workspaceId"] as JsonPrimitive).content)
        assertFalse("workspaceId 与 cwd 互斥：传了 workspaceId 不能再带 cwd", req.containsKey("cwd"))
        assertEquals("standard", (req["agentPreset"] as JsonPrimitive).content)
        assertEquals("session-1", (req["sessionId"] as JsonPrimitive).content)
    }

    @Test
    fun `no workspaceId falls back to cwd for plain new session`() {
        val req = sessionCreateRequest(cwd = "/home/a", workspaceId = null, agentPreset = null, reuseId = "")
        assertEquals("/home/a", (req["cwd"] as JsonPrimitive).content)
        assertFalse(req.containsKey("workspaceId"))
        assertFalse(req.containsKey("agentPreset"))
        assertFalse(req.containsKey("sessionId"))
    }

    @Test
    fun `blank workspaceId is treated as absent and cwd wins`() {
        val req = sessionCreateRequest(cwd = "/home/a", workspaceId = "   ", agentPreset = null, reuseId = "")
        assertFalse(req.containsKey("workspaceId"))
        assertEquals("/home/a", (req["cwd"] as JsonPrimitive).content)
    }

    @Test
    fun `blank cwd with no workspaceId sends neither location key`() {
        val req = sessionCreateRequest(cwd = "  ", workspaceId = null, agentPreset = null, reuseId = "")
        assertFalse(req.containsKey("cwd"))
        assertFalse(req.containsKey("workspaceId"))
        assertTrue(req.isEmpty())
    }
}
