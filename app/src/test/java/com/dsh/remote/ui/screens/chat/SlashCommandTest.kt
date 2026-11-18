package com.dsh.remote.ui.screens.chat

import com.dsh.remote.gateway.LiveSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SlashCommandTest {

    @Test
    fun `detectSlashTrigger handles start of line, space boundary, and URL carveouts`() {
        val leading = detectSlashTrigger("/")
        assertNotNull(leading)
        assertEquals("", leading!!.query)
        assertTrue(leading.isLeading)

        val queryMatch = detectSlashTrigger("/pl")
        assertNotNull(queryMatch)
        assertEquals("pl", queryMatch!!.query)
        assertEquals(0, queryMatch.start)

        // URL 中的 // 与 :// 不触发斜杠菜单
        assertNull(detectSlashTrigger("https://"))
        assertNull(detectSlashTrigger("https://example.com/path"))
        assertNull(detectSlashTrigger("foo/bar"))

        // 空白后作为行内触发
        val inline = detectSlashTrigger("帮我看看 /comp")
        assertNotNull(inline)
        assertEquals("comp", inline!!.query)
        assertEquals(false, inline.isLeading)
    }

    @Test
    fun `buildSlashMenuEntries sections Add and Commands in official order and includes dynamic commands`() {
        val host = listOf(
            LiveSession.SlashCommandOption("goal", "Set goal", inputHint = "[<objective>]"),
            LiveSession.SlashCommandOption("plan", "Plan mode", inputHint = "[off|message]"),
            LiveSession.SlashCommandOption("feedback", "Feedback", inputHint = "<text>"),
            LiveSession.SlashCommandOption("compact", "Compact history"),
            LiveSession.SlashCommandOption("permission", "Switch permission"),
            LiveSession.SlashCommandOption("custom-skill", "Run custom skill"),
        )
        val entries = buildSlashMenuEntries(host, query = "", isLeading = true)
        assertEquals(
            listOf("file", "goal", "plan", "feedback", "compact", "permission", "model", "custom-skill"),
            entries.map { it.name },
        )
        assertEquals(SlashSection.ADD, entries[0].section)
        assertEquals("文件", entries[0].label)
        assertEquals(SlashSection.ADD, entries[3].section)
        assertEquals(SlashSection.COMMANDS, entries[4].section)
        assertEquals("压缩", entries[4].label)
        assertEquals(SlashSection.COMMANDS, entries.last().section)
        assertEquals("custom-skill", entries.last().name)
    }

    @Test
    fun `buildSlashMenuEntries filters by English name, Chinese label, and description`() {
        val entriesByZh = buildSlashMenuEntries(emptyList(), query = "压缩", isLeading = true)
        assertEquals(listOf("compact"), entriesByZh.map { it.name })

        val entriesByEn = buildSlashMenuEntries(emptyList(), query = "mod", isLeading = true)
        assertEquals(listOf("model"), entriesByEn.map { it.name })
    }

    @Test
    fun `resolveCanonicalSlashCommand maps Chinese command aliases cleanly`() {
        assertEquals("/goal 完成单元测试", resolveCanonicalSlashCommand("/目标 完成单元测试"))
        assertEquals("/plan off", resolveCanonicalSlashCommand("/计划 off"))
        assertEquals("/compact", resolveCanonicalSlashCommand("/压缩"))
        assertEquals("/feedback 响应很快", resolveCanonicalSlashCommand("/反馈 响应很快"))
        assertEquals("/custom arg", resolveCanonicalSlashCommand("/custom arg"))
    }
}
