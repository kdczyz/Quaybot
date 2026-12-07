package com.dsh.remote.gateway

import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** transcript 的显示上限：接收全量不丢，显示按帧推进，落定一次放开。 */
class ChatTranscriptDisplayGateTest {

    private fun chunk(type: String, index: Int, text: String) =
        JsonObject(emptyMap()).let {
            // 用 parseChunk 的宽松解析：直接构造带 chunk 对象的帧
            kotlinx.serialization.json.buildJsonObject {
                put("index", kotlinx.serialization.json.JsonPrimitive(index))
                put("chunk", kotlinx.serialization.json.buildJsonObject {
                    put("type", kotlinx.serialization.json.JsonPrimitive(type))
                    put("index", kotlinx.serialization.json.JsonPrimitive(0))
                    put("text", kotlinx.serialization.json.JsonPrimitive(text))
                })
            }
        }.let { ChatTranscript.parseChunk(it) }

    @Test
    fun receivedTextGrowsButDisplayStaysGated() {
        val t = ChatTranscript()
        t.applyStreamStarted("a1", 1, 1)
        t.applyChunk("a1", 0, chunk("text-delta", 0, "是一段很长的回复内容"))
        assertEquals(10, t.receivedTextChars("a1"))
        assertEquals(0, t.displayedTextChars("a1"))
        assertTrue(t.advanceDisplay("a1", 3))
        assertEquals(3, t.displayedTextChars("a1"))
        assertTrue(t.advanceDisplay("a1", 100)) // 不超过已接收
        assertEquals(10, t.displayedTextChars("a1"))
    }

    @Test
    fun settleReleasesAllText() {
        val t = ChatTranscript()
        t.applyStreamStarted("a1", 1, 1)
        t.applyChunk("a1", 0, chunk("text-delta", 0, "abcdef"))
        t.advanceDisplay("a1", 2)
        assertEquals(2, t.displayedTextChars("a1"))
        t.settleDisplay("a1")
        assertEquals(6, t.displayedTextChars("a1"))
    }

    @Test
    fun visibleItemTextRespectsDisplayCap() {
        val t = ChatTranscript()
        t.applyStreamStarted("a1", 1, 1)
        t.applyChunk("a1", 0, chunk("text-delta", 0, "你好世界"))
        t.advanceDisplay("a1", 2)
        val visible = t.items().first { it.key == "d:a1" }.text
        assertEquals("你好", visible)
        t.settleDisplay("a1")
        assertEquals("你好世界", t.items().first { it.key == "d:a1" }.text)
    }
}
