package com.dsh.remote.ui.screens.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 工具参数截断契约（原 ChatScreen 遗留函数，迁移后保持行为）。 */
class ToolArgsTest {

    @Test
    fun `short arguments are unchanged`() {
        assertEquals("""{"path":"a.txt"}""", prettyArgs("""{"path":"a.txt"}"""))
    }

    @Test
    fun `long arguments are truncated with total length note`() {
        val raw = "x".repeat(900)
        val out = prettyArgs(raw)
        assertTrue(out.startsWith("x".repeat(600)))
        assertTrue(out.contains("共 900 字符"))
        assertEquals(600 + "\n… (共 900 字符)".length, out.length)
    }
}