package com.dsh.remote.gateway

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginBundlesParseTest {

    @Test
    fun `resolveLocalizedText supports plain strings and localized zh objects`() {
        val plain = Json.parseToJsonElement("\"dsh-purge-community\"")
        assertEquals("dsh-purge-community", LiveSession.resolveLocalizedText(plain))

        val localizedObj = Json.parseToJsonElement(
            """{"en":"Voice Input","zh":"语音输入"}""",
        )
        assertEquals("语音输入", LiveSession.resolveLocalizedText(localizedObj, preferZh = true))
        assertEquals("Voice Input", LiveSession.resolveLocalizedText(localizedObj, preferZh = false))
    }

    @Test
    fun `parsePluginBundles filters hidden bundles orders official bundles and keeps user installed plugins`() {
        val raw = Json.parseToJsonElement(
            """
            [
              {
                "name": "@deepseek-ai/dsh-base",
                "official": true,
                "availability": "installation",
                "enabled": true,
                "installed": true,
                "optional": false,
                "removable": false,
                "rows": []
              },
              {
                "name": "@deepseek-ai/dsh-subagent-codex",
                "official": true,
                "availability": "missing",
                "installTarget": { "spec": "@deepseek-ai/dsh-subagent-codex@0.2.2", "version": "0.2.2" },
                "listedByDefault": false,
                "enabled": false,
                "installed": false,
                "optional": true,
                "removable": false,
                "meta": {
                  "title": { "en": "Codex Subagent", "zh": "Codex 子智能体" },
                  "description": { "en": "Delegate to Codex CLI", "zh": "委派给本地 Codex CLI" }
                },
                "rows": []
              },
              {
                "name": "@deepseek-ai/dsh-experimental-voice-input-bundle",
                "official": true,
                "availability": "installation",
                "listedByDefault": true,
                "enabled": false,
                "installed": true,
                "optional": true,
                "removable": false,
                "meta": {
                  "title": { "en": "Voice Input", "zh": "语音输入" },
                  "description": { "en": "Local SenseVoice transcription", "zh": "使用本地 SenseVoice 模型将麦克风语音转写到输入框中" }
                },
                "rows": [
                  { "rowId": "r1", "moduleName": "@deepseek-ai/dsh-voice-input", "entryId": "e1" }
                ]
              },
              {
                "name": "dsh-purge-community",
                "official": false,
                "availability": "profile",
                "version": "1.0.2",
                "description": "Community purge tool for DSH",
                "enabled": true,
                "installed": true,
                "source": "github:kdczyz/dsh-purge",
                "optional": true,
                "removable": true,
                "rows": [
                  { "rowId": "r2", "moduleName": "dsh-purge-community", "entryId": "e2" }
                ]
              }
            ]
            """.trimIndent(),
        )

        val result = LiveSession.parsePluginBundles(raw)

        // @deepseek-ai/dsh-base 必须被过滤隐藏
        assertTrue(result.officialBundles.none { it.id == "@deepseek-ai/dsh-base" })

        // 官方扩展包按 EXTENSION_BUNDLES -> MORE_BUNDLES 排序
        assertEquals(
            listOf(
                "@deepseek-ai/dsh-experimental-voice-input-bundle",
                "@deepseek-ai/dsh-subagent-codex",
            ),
            result.officialBundles.map { it.id },
        )
        val voice = result.officialBundles[0]
        assertEquals("语音输入", voice.name)
        assertTrue(voice.listedByDefault)
        assertTrue("@deepseek-ai/dsh-voice-input" in voice.moduleNames)

        val codex = result.officialBundles[1]
        assertEquals("Codex 子智能体", codex.name)
        assertEquals("missing", codex.availability)
        assertEquals("@deepseek-ai/dsh-subagent-codex@0.2.2", codex.installTargetSpec)
        assertFalse(codex.listedByDefault)

        // 用户已安装第三方插件包（mine 分组）
        assertEquals(1, result.userPlugins.size)
        val userPlg = result.userPlugins.single()
        assertEquals("dsh-purge-community", userPlg.id)
        assertEquals("1.0.2", userPlg.version)
        assertTrue(userPlg.enabled)
        assertTrue(userPlg.removable)
        assertFalse(userPlg.official)
    }
}
