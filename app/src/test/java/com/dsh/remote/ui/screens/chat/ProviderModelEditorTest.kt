package com.dsh.remote.ui.screens.chat

import com.dsh.remote.gateway.LiveSession
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderModelEditorTest {

    @Test
    fun parsesAndFormatsCapacitiesWithKmSuffixes() {
        assertNull(parseCapacityText("   "))
        assertEquals(1_048_576L, parseCapacityText("1048576"))
        assertEquals(256_000L, parseCapacityText("256K"))
        assertEquals(1_500_000L, parseCapacityText("1.5m"))
        assertEquals(-1L, parseCapacityText("abc"))
        assertEquals(-1L, parseCapacityText("0"))

        assertEquals("256K", formatCapacityText(256_000L))
        assertEquals("1M", formatCapacityText(1_000_000L))
        assertEquals("1048576", formatCapacityText(1_048_576L))
        assertEquals("", formatCapacityText(null))
    }

    @Test
    fun preservesUnknownFieldsAndWritesProtocolSpecificInputKey() {
        val raw = Json.parseToJsonElement(
            """
            [
              {
                "id": "deepseek-flash",
                "name": "DeepSeek-V4.1-Flash",
                "contextWindow": 1048576,
                "maxTokens": 256000,
                "inputModalities": ["text", "image"],
                "systemPromptUpdate": "in-history"
              }
            ]
            """.trimIndent(),
        ).jsonArray

        val dsRows = parseModelDraftsFromJson(raw, isDeepSeek = true)
        assertEquals(1, dsRows.size)
        assertTrue(dsRows[0].supportsText)
        assertTrue(dsRows[0].supportsImage)
        assertEquals("256K", dsRows[0].maxTokensText)

        val serialized = serializeModelDrafts(dsRows, isDeepSeek = true)
        val obj = serialized[0].jsonObject
        assertEquals("deepseek-flash", obj["id"]?.jsonPrimitive?.content)
        assertEquals("DeepSeek-V4.1-Flash", obj["name"]?.jsonPrimitive?.content)
        assertEquals("1048576", obj["contextWindow"]?.jsonPrimitive?.content)
        assertEquals("256000", obj["maxTokens"]?.jsonPrimitive?.content)
        assertEquals(listOf("text", "image"), obj["inputModalities"]?.jsonArray?.map { it.jsonPrimitive.content })
        assertNull(obj["input"])
        assertEquals("in-history", obj["systemPromptUpdate"]?.jsonPrimitive?.content)

        // pi-ai 写入 input 与 reasoningEfforts
        val piRows = listOf(
            dsRows[0].copy(
                reasoningEnabled = true,
                reasoningEfforts = listOf("off" to "", "low" to "low", "high" to "high"),
            ),
        )
        val piObj = serializeModelDrafts(piRows, isDeepSeek = false)[0].jsonObject
        assertEquals(listOf("text", "image"), piObj["input"]?.jsonArray?.map { it.jsonPrimitive.content })
        assertNull(piObj["inputModalities"])
        val reObj = piObj["reasoningEfforts"] as JsonObject
        assertEquals(Json.parseToJsonElement("null"), reObj["off"])
        assertEquals("high", (reObj["high"] as JsonPrimitive).content)
    }

    @Test
    fun mergesDiscoveredCandidatesWhilePreservingCustomizedRows() {
        val existing = listOf(
            ModelDraftRow(key = 1, id = "gpt-4o", name = "我的自定义 4o", contextText = "128000", supportsText = true, supportsImage = true),
            ModelDraftRow(key = 2, id = "legacy-local", name = "本地手填", supportsText = true, supportsImage = false),
        )
        val discovered = listOf(
            LiveSession.DiscoveredModel(id = "gpt-4o", name = "GPT-4o Upstream", contextWindow = 64_000L),
            LiveSession.DiscoveredModel(id = "o3-mini", name = "o3 mini", contextWindow = 200_000L, maxTokens = 100_000L, inputModalities = listOf("text", "image")),
        )
        val merged = mergeDiscoveredCandidates(
            currentRows = existing,
            candidates = discovered,
            selectedIds = setOf("gpt-4o", "o3-mini"),
        )
        assertEquals(listOf("gpt-4o", "legacy-local", "o3-mini"), merged.map { it.id })
        assertEquals("我的自定义 4o", merged[0].name)
        assertEquals("128000", merged[0].contextText)
        assertTrue(merged[2].supportsImage)
        assertEquals("100K", merged[2].maxTokensText)

        // 取消勾选 gpt-4o 后移除它，但非上游列表中的手填行 legacy-local 保留
        val trimmed = mergeDiscoveredCandidates(existing, discovered, setOf("o3-mini"))
        assertFalse(trimmed.any { it.id == "gpt-4o" })
        assertTrue(trimmed.any { it.id == "legacy-local" })
    }
}
