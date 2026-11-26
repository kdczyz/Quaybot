package com.dsh.remote.ui.screens.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `/` 输入分派回归测试。
 *
 * 背景：用户装了 skill 之后输入 `/skill 名称` 发不出去 —— 旧实现把所有 `/x` 都塞进
 * `commands/execute`，而 skill 是「用户消息里的 skill 引用」，必须走 `session/prompt`；
 * 目录里没有的 token 也应像官方客户端一样按普通消息发出，而不是报「未知指令」卡住。
 */
class SlashDispatchTest {

    private val commands = setOf("botmode", "compact", "export", "feedback", "goal", "permission", "plan", "skills")
    private val skills = setOf("wxmp-article-harvester", "leadbook")

    @Test
    fun `plain text is a message`() {
        val d = SlashDispatch.classify("帮我看下日志")
        assertEquals(SlashRoute.MESSAGE, d.route)
        assertEquals("帮我看下日志", d.line)
    }

    @Test
    fun `server command resolves to command route`() {
        val d = SlashDispatch.classify("/skills list", commands, skills)
        assertEquals(SlashRoute.COMMAND, d.route)
        assertEquals("skills", d.name)
        assertTrue(d.hasArgs)
        assertEquals("/skills list", d.line)
    }

    @Test
    fun `zh alias maps to canonical command`() {
        val d = SlashDispatch.classify("/目标 上线 v1")
        assertEquals(SlashRoute.COMMAND, d.route)
        assertEquals("goal", d.name)
        assertEquals("/goal 上线 v1", d.line)
    }

    @Test
    fun `local ui commands never touch the server`() {
        assertEquals(SlashRoute.LOCAL_UI, SlashDispatch.classify("/权限").route)
        assertEquals("permission", SlashDispatch.classify("/权限").name)
        assertEquals(SlashRoute.LOCAL_UI, SlashDispatch.classify("/model").route)
        assertEquals(SlashRoute.LOCAL_UI, SlashDispatch.classify("/feedback 很好").route)
    }

    @Test
    fun `user invocable skill is sent as a message`() {
        // 这是本次的核心修复：skill 不是 commands/list 里的指令，必须走 session/prompt。
        val d = SlashDispatch.classify("/leadbook 写一本白皮书", commands, skills)
        assertEquals(SlashRoute.MESSAGE, d.route)
        assertEquals("leadbook", d.name)
        assertEquals("/leadbook 写一本白皮书", d.line)
    }

    @Test
    fun `skill match is case insensitive and keeps catalog spelling`() {
        val d = SlashDispatch.classify("/LeadBook", commands, skills)
        assertEquals(SlashRoute.MESSAGE, d.route)
        assertEquals("leadbook", d.name)
        assertEquals("/leadbook", d.line)
    }

    @Test
    fun `unknown token still goes out as a message`() {
        // 官方 matchEnter 未命中时落到普通发送；这里不能卡成「未知指令」。
        val d = SlashDispatch.classify("/不存在的指令 hi", commands, skills)
        assertEquals(SlashRoute.MESSAGE, d.route)
        assertEquals("/不存在的指令 hi", d.line)
    }

    @Test
    fun `command wins over a same-named skill`() {
        val d = SlashDispatch.classify("/skills", commands, setOf("skills"))
        assertEquals(SlashRoute.COMMAND, d.route)
    }

    @Test
    fun `core commands still execute when the catalog has not loaded yet`() {
        val d = SlashDispatch.classify("/compact", emptySet(), emptySet())
        assertEquals(SlashRoute.COMMAND, d.route)
        assertEquals("compact", d.name)
    }

    @Test
    fun `argument completion heuristic only triggers for usage-like failures`() {
        assertTrue(SlashDispatch.wantsArgumentCompletion("用法：/permission <preset>"))
        assertTrue(SlashDispatch.wantsArgumentCompletion("missing argument: objective"))
        assertFalse(SlashDispatch.wantsArgumentCompletion("preset read-only"))
        assertFalse(SlashDispatch.wantsArgumentCompletion(""))
    }
}