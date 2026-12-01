package com.dsh.remote.gateway

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BotModeModelSyncTest {

    private val botCatalog = BotModeModels.BotModelCatalog(
        defaultSelection = BotModeModels.BotModelBinding(
            provider = "qodercn",
            model = "kimi-k3.1-pro",
            reasoningEffort = "medium",
        ),
        groups = listOf(
            BotModeModels.BotModelGroup(
                id = "qodercn",
                name = "Qoder CN",
                models = listOf(
                    BotModeModels.BotModelEntry(
                        id = "kimi-k3.1-pro",
                        name = "Kimi K3.1 Pro",
                        vision = true,
                        reasoningEfforts = listOf(
                            BotModeModels.BotReasoningEffort("low", "低"),
                            BotModeModels.BotReasoningEffort("medium", "中"),
                            BotModeModels.BotReasoningEffort("high", "高"),
                        ),
                        defaultEffort = "medium",
                    ),
                ),
            ),
            BotModeModels.BotModelGroup(
                id = "ymd",
                name = "YMD",
                models = listOf(
                    BotModeModels.BotModelEntry(
                        id = "deepseek-v4.1",
                        name = "DeepSeek V4.1",
                        vision = false,
                        reasoningEfforts = listOf(
                            BotModeModels.BotReasoningEffort("low", "轻度"),
                            BotModeModels.BotReasoningEffort("high", "深度"),
                        ),
                        defaultEffort = "high",
                    ),
                ),
            ),
        ),
    )

    private val liveCatalog = listOf(
        LiveSession.ModelOption(
            provider = "ymd",
            providerName = "YMD",
            modelId = "deepseek-v4.1",
            modelName = "DeepSeek V4.1",
            contextWindow = 128_000L,
        ),
        LiveSession.ModelOption(
            provider = "qodercn",
            providerName = "Qoder CN",
            modelId = "kimi-k3.1-pro",
            modelName = "Kimi K3.1 Pro",
            contextWindow = 256_000L,
        ),
    )

    @Test
    fun `pinned bot model overrides default and resolves display name and effort`() {
        val bot = BotModeModels.BotInfo(
            id = "bot_1",
            name = "助手",
            model = BotModeModels.BotModelBinding(
                provider = "ymd",
                model = "deepseek-v4.1",
                reasoningEffort = "high",
            ),
        )
        val effective = BotModeModelSync.resolveEffectiveModel(bot, botCatalog, liveCatalog, null)
        assertFalse(effective.isFollowingDefault)
        assertEquals("DeepSeek V4.1", effective.displayLabel)
        assertEquals("ymd", effective.selection?.provider)
        assertEquals("deepseek-v4.1", effective.selection?.model)
        assertEquals("high", effective.selection?.reasoningEffort)
    }

    @Test
    fun `empty bot model follows dsh default selection`() {
        val bot = BotModeModels.BotInfo(
            id = "bot_2",
            name = "默认助手",
            model = BotModeModels.BotModelBinding(),
        )
        val effective = BotModeModelSync.resolveEffectiveModel(bot, botCatalog, liveCatalog, null)
        assertTrue(effective.isFollowingDefault)
        assertEquals("默认 · Kimi K3.1 Pro", effective.displayLabel)
        assertEquals("qodercn", effective.selection?.provider)
        assertEquals("kimi-k3.1-pro", effective.selection?.model)
        assertEquals("medium", effective.selection?.reasoningEffort)
    }

    @Test
    fun `toModelOptions merges bot catalog reasoning with live context window`() {
        val merged = BotModeModelSync.toModelOptions(botCatalog, liveCatalog)
        assertNotNull(merged)
        assertEquals(2, merged!!.size)
        val deepseek = merged.first { it.provider == "ymd" && it.modelId == "deepseek-v4.1" }
        assertEquals(128_000L, deepseek.contextWindow)
        assertEquals(2, deepseek.efforts.size)
        assertEquals("high", deepseek.defaultEffort)

        val fallback = BotModeModelSync.toModelOptions(null, liveCatalog)
        assertEquals(liveCatalog, fallback)
    }

    @Test
    fun `parseModelSlashArg handles default exact and effort arguments`() {
        val options = BotModeModelSync.toModelOptions(botCatalog, liveCatalog).orEmpty()
        assertEquals(
            BotModeModelSync.ParsedModelSlashArg.FollowDefault,
            BotModeModelSync.parseModelSlashArg("default", options),
        )
        assertEquals(
            BotModeModelSync.ParsedModelSlashArg.FollowDefault,
            BotModeModelSync.parseModelSlashArg("默认", options),
        )
        assertEquals(
            BotModeModelSync.ParsedModelSlashArg.Exact("ymd", "deepseek-v4.1", "high"),
            BotModeModelSync.parseModelSlashArg("ymd/deepseek-v4.1 high", options),
        )
        assertEquals(
            BotModeModelSync.ParsedModelSlashArg.Exact("ymd", "deepseek-v4.1", null),
            BotModeModelSync.parseModelSlashArg("deepseek-v4.1", options),
        )
        assertNull(BotModeModelSync.parseModelSlashArg("", options))
    }

    @Test
    fun `approvalPolicy normalization matches dsh-bot values`() {
        assertEquals("ask", BotModeModelSync.normalizeApprovalPolicy("ask"))
        assertEquals("always", BotModeModelSync.normalizeApprovalPolicy("always"))
        assertEquals("never", BotModeModelSync.normalizeApprovalPolicy("never"))
        assertEquals("always", BotModeModelSync.normalizeApprovalPolicy("auto"))
        assertEquals("never", BotModeModelSync.normalizeApprovalPolicy("deny"))
        assertEquals("每次询问", BotModeModelSync.approvalPolicyLabel("ask"))
        assertEquals("始终允许", BotModeModelSync.approvalPolicyLabel("always"))
        assertEquals("始终拒绝", BotModeModelSync.approvalPolicyLabel("never"))
    }

    @Test
    fun `buildQuestionAnswersPayload matches dsh-bot decideQuestion contract`() {
        val items = listOf(
            BotModeModels.BotQuestionItem(id = "env", question = "环境？", multiSelect = false),
            BotModeModels.BotQuestionItem(id = "tags", question = "标签？", multiSelect = true),
        )
        val payload = BotModeModelSync.buildQuestionAnswersPayload(
            items = items,
            selectedByItemId = mapOf(
                "env" to listOf("ap-shanghai"),
                "tags" to listOf("fast", "safe", "fast"),
            ),
            customByItemId = mapOf("tags" to "优先级高"),
        )
        val answers = payload["answers"]!!.jsonArray
        assertEquals(2, answers.size)

        val first = answers[0].jsonObject
        assertEquals("env", first["id"]!!.jsonPrimitive.content)
        assertEquals(listOf("ap-shanghai"), first["selected"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertNull(first["custom"])

        val second = answers[1].jsonObject
        assertEquals("tags", second["id"]!!.jsonPrimitive.content)
        assertEquals(listOf("fast", "safe"), second["selected"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals("优先级高", second["custom"]!!.jsonPrimitive.content)
    }
}
