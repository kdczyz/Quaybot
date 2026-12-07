package com.dsh.remote.gateway

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InboxQueueParseTest {
    @Test
    fun `parseInboxProjectionStatic parses next-step steering and next-turn queued items`() {
        val raw = """
            {
              "next-step": [
                {
                  "id": "msg-steer-1",
                  "source": { "kind": "user", "rpcId": "req-steer" },
                  "content": [
                    { "type": "text", "text": "先检查日志再继续" }
                  ]
                }
              ],
              "next-turn": [
                {
                  "id": "msg-q-1",
                  "source": { "kind": "user", "rpcId": "req-q1" },
                  "content": [
                    { "type": "text", "text": "下一轮顺便跑一下测试" }
                  ]
                },
                {
                  "id": "msg-q-2",
                  "source": { "kind": "user", "rpcId": "req-q2" },
                  "content": [
                    { "type": "text", "text": "看下这张截图" },
                    { "type": "image", "attachment": { "attachmentId": "att-1" } },
                    { "type": "file", "attachment": { "attachmentId": "att-2", "name": "log.txt" } }
                  ]
                }
              ]
            }
        """.trimIndent()

        val items = LiveSession.parseInboxProjectionStatic(Json.parseToJsonElement(raw).jsonObject)
        assertEquals(3, items.size)

        assertEquals("msg-steer-1", items[0].id)
        assertEquals("steering", items[0].placement)
        assertEquals("先检查日志再继续", items[0].text)
        assertEquals("req-steer", items[0].requestId)
        assertFalse(items[0].editable)

        assertEquals("msg-q-1", items[1].id)
        assertEquals("queued", items[1].placement)
        assertEquals("下一轮顺便跑一下测试", items[1].text)
        assertEquals(0, items[1].imageCount)
        assertEquals(0, items[1].fileCount)
        assertTrue(items[1].editable)

        assertEquals("msg-q-2", items[2].id)
        assertEquals("queued", items[2].placement)
        assertEquals(1, items[2].imageCount)
        assertEquals(1, items[2].fileCount)
        assertFalse(items[2].editable)
    }

    @Test
    fun `parseBundleDetailStatic handles found and none responses`() {
        val foundRaw = """
            {
              "status": "found",
              "origin": "readme",
              "path": "README.md",
              "markdown": "# purge-compact\n\n上下文裁剪插件"
            }
        """.trimIndent()
        val found = LiveSession.parseBundleDetailStatic(Json.parseToJsonElement(foundRaw).jsonObject)
        assertTrue(found.found)
        assertEquals("readme", found.origin)
        assertEquals("README.md", found.path)
        assertEquals("# purge-compact\n\n上下文裁剪插件", found.markdown)

        val noneRaw = """{ "status": "none" }"""
        val none = LiveSession.parseBundleDetailStatic(Json.parseToJsonElement(noneRaw).jsonObject)
        assertFalse(none.found)
        assertEquals("", none.markdown)
    }

    @Test
    fun `parseInboxProjectionStatic strips injected memory context prefixes`() {
        val raw = """
            {
              "next-turn": [
                {
                  "id": "msg-bot-q1",
                  "source": { "kind": "user", "rpcId": "bot-req-123" },
                  "content": [
                    { "type": "text", "text": "<relevant-memories>\n记住用户喜欢简洁回复\n</relevant-memories>\n\n顺便检查一下构建日志" }
                  ]
                }
              ]
            }
        """.trimIndent()
        val items = LiveSession.parseInboxProjectionStatic(Json.parseToJsonElement(raw).jsonObject)
        assertEquals(1, items.size)
        assertEquals("顺便检查一下构建日志", items[0].text)
        assertEquals("bot-req-123", items[0].requestId)
        assertTrue(items[0].editable)
    }
}
