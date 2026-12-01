package com.dsh.remote.ui.md

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 注入上下文（记忆召回 / 场景导航 / 运行时提醒）只给模型看，不该出现在对话气泡里。 */
class ContextTextTest {

    @Test
    fun `memory and scene blocks are removed and the typed text survives`() {
        val raw = """
            <relevant-memories>
            以下是当前对话召回的相关记忆（仅作参考）：

            - [fact] 一条内部记忆
            </relevant-memories>

            <scene-navigation>
            Available scenes:
            - Scene: automation/routines
            </scene-navigation>

            清掉 sk
        """.trimIndent()

        assertEquals("清掉 sk", InjectedContext.strip(raw))
    }

    @Test
    fun `an unclosed block from a streaming frame never reaches the bubble`() {
        assertEquals("", InjectedContext.strip("<relevant-memories>\n- [fact] 半截"))
        assertEquals("先说结论", InjectedContext.strip("先说结论\n<scene-navigation>\n- Scene: a"))
    }

    @Test
    fun `plain prose and fenced code stay untouched`() {
        assertEquals("普通回答，没有注入。", InjectedContext.strip("普通回答，没有注入。"))
        val code = "```html\n<relevant-memories>示例</relevant-memories>\n```"
        assertEquals(code, InjectedContext.strip(code))
    }

    @Test
    fun `context-only message reports no visible text`() {
        assertFalse(InjectedContext.hasVisibleText("<scene-navigation>\n- Scene: a\n</scene-navigation>"))
        assertTrue(InjectedContext.hasVisibleText("<user-core>\n- x\n</user-core>\n\n真正的问题"))
    }

    @Test
    fun `markdown parser already drops injected blocks`() {
        val blocks = MdBlocks.parse(
            "<relevant-memories>\n- [fact] x\n</relevant-memories>\n\n## 结论\n正文",
        )
        val text = blocks.joinToString("\n") { it.text }
        assertFalse(text.contains("relevant-memories"))
        assertTrue(blocks.any { it.kind == MdBlocks.Kind.Heading && it.text == "结论" })
    }
}
