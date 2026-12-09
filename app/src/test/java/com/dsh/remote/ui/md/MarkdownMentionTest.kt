package com.dsh.remote.ui.md

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * @提及胶囊契约：
 * 1) @中文/英文/数字/下划线/连字符识别为 mention，生成注解 + inlineContent 占位；
 * 2) 邮箱 a@b.com 不被误判为 mention；
 * 3) mentionNamesIn 去重且保持顺序；
 * 4) mention 与既有链接 / 行内代码互不干扰。
 */
class MarkdownMentionTest {

    private val rendered = { src: String ->
        inlineMarkdown(src = src, codeBg = Color.DarkGray, linkColor = Color.Blue, onLinkClick = {})
    }

    @Test
    fun `chinese mention gets annotation and inline content placeholder`() {
        val a = rendered("大家好我是 @测试Bot ，请指教")
        val anns = a.getStringAnnotations(MARKDOWN_MENTION_TAG, 0, a.length)
        assertEquals(1, anns.size)
        assertEquals("测试Bot", anns.single().item)
        val inlineAnns = a.getStringAnnotations("androidx.compose.foundation.text.inlineContent", 0, a.length)
        assertTrue("应生成 inlineContent 占位", inlineAnns.any { it.item.startsWith("mention:") })
        assertTrue(a.toString().contains("@测试Bot"))
    }

    @Test
    fun `ascii mention with underscore and hyphen`() {
        val a = rendered("请 @Alice_Chen-2 看一下")
        val anns = a.getStringAnnotations(MARKDOWN_MENTION_TAG, 0, a.length)
        assertEquals(1, anns.size)
        assertEquals("Alice_Chen-2", anns.single().item)
    }

    @Test
    fun `multiple mentions are captured in order`() {
        val a = rendered("@aaa 和 @测试Bot 一起 @ccc")
        val anns = a.getStringAnnotations(MARKDOWN_MENTION_TAG, 0, a.length)
        assertEquals(listOf("aaa", "测试Bot", "ccc"), anns.map { it.item })
    }

    @Test
    fun `email is not a mention`() {
        val a = rendered("联系 user@example.com 或 test@mail.com")
        assertEquals(0, a.getStringAnnotations(MARKDOWN_MENTION_TAG, 0, a.length).size)
    }

    @Test
    fun `mentionNamesIn dedups and keeps order`() {
        assertEquals(
            listOf("测试Bot", "aaa"),
            mentionNamesIn("我是 @测试Bot ，@aaa 也在，再次 @测试Bot"),
        )
    }

    @Test
    fun `mentionNamesIn ignores email`() {
        assertTrue(mentionNamesIn("foo@bar.com 与 a@b.cn").isEmpty())
    }

    @Test
    fun `mention and link coexist`() {
        val a = rendered("请 @测试Bot 看下 [文档](https://example.com)")
        val linkAnns = a.getStringAnnotations(MARKDOWN_LINK_TAG, 0, a.length)
        val mentionAnns = a.getStringAnnotations(MARKDOWN_MENTION_TAG, 0, a.length)
        assertEquals(1, linkAnns.size)
        assertEquals("https://example.com", linkAnns.single().item)
        assertEquals(1, mentionAnns.size)
        assertEquals("测试Bot", mentionAnns.single().item)
    }
}
