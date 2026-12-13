package com.dsh.remote.ui.screens.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** @提及触发识别契约：仅合法边界的 @ 打开抽屉，邮箱用户名中的 @ 不触发。 */
class MentionTriggerTest {

    @Test
    fun `bare at sign at start triggers with empty query`() {
        val m = detectMentionTrigger("@")
        assertEquals(0, m!!.start)
        assertEquals(1, m.end)
        assertEquals("", m.query)
    }

    @Test
    fun `at sign after whitespace triggers with query`() {
        val m = detectMentionTrigger("大家好 @测试Bot")
        assertEquals(4, m!!.start)
        assertEquals("测试Bot", m.query)
    }

    @Test
    fun `at sign with ascii name and hyphen`() {
        val m = detectMentionTrigger("请 @Alice-Chen 看下")
        // 光标在末尾，后面有空格 → 往回收集到空格停止，但 @ 后面是 Alice-Chen 后跟空格，
        // caret 默认在末尾会先撞到空格返回 null。显式把 caret 放到名字后。
        assertNull(m)
        val m2 = detectMentionTrigger("请 @Alice-Chen 看下", caret = "请 @Alice-Chen".length)
        assertEquals("Alice-Chen", m2!!.query)
    }

    @Test
    fun `email at sign does not trigger`() {
        assertNull(detectMentionTrigger("user@example"))
        assertNull(detectMentionTrigger("foo user@example.com"))
    }

    @Test
    fun `at sign in middle of word does not trigger`() {
        assertNull(detectMentionTrigger("abc@def"))
    }

    @Test
    fun `no at sign returns null`() {
        assertNull(detectMentionTrigger("普通文本"))
        assertNull(detectMentionTrigger(""))
    }

    @Test
    fun `caret in middle limits the query`() {
        val text = "@测试Bot 请看"
        val m = detectMentionTrigger(text, caret = "@测试".length)
        assertEquals("", m!!.query.substring(0, 0))
        assertEquals("测试", m.query)
    }

    @Test
    fun `selecting member fills at-name with trailing space`() {
        val text = "请 @测"
        val trig = detectMentionTrigger(text)!!
        val r = applyMentionReplacement(text, trig, "测试Bot")
        assertEquals("请 @测试Bot ", r.text)
        assertEquals(r.text.length, r.caret)
    }

    @Test
    fun `selecting member keeps following text`() {
        val text = "请 @ 看下"
        // caret 放在 @ 后（名字起点），只替换 @ 触发串
        val trig = detectMentionTrigger(text, caret = "请 @".length)!!
        val r = applyMentionReplacement(text, trig, "测试Bot")
        assertEquals("请 @测试Bot 看下", r.text)
    }

    @Test
    fun `replacement does not duplicate trailing space`() {
        val text = "@测 已有空格"
        val trig = detectMentionTrigger(text, caret = "@测".length)!!
        val r = applyMentionReplacement(text, trig, "测试Bot")
        assertEquals("@测试Bot 已有空格", r.text)
    }
}
