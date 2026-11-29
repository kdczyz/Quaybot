package com.dsh.remote.ui.screens.chat

import org.junit.Assert.assertEquals
import org.junit.Test

class RemoteDirectInputTest {

    private fun List<DirectInputOp>.asPairs(): List<Pair<String, String>> = map {
        when (it) {
            is DirectInputOp.Key -> "key" to it.combo
            is DirectInputOp.Text -> "text" to it.text
        }
    }

    @Test
    fun `连续输入英文逐字符进画面`() {
        assertEquals(
            listOf("text" to "h"),
            diffDirectInput("", "h").asPairs(),
        )
        assertEquals(
            listOf("text" to "i"),
            diffDirectInput("h", "hi").asPairs(),
        )
        assertEquals(
            listOf("text" to " hello"),
            diffDirectInput("hi", "hi hello").asPairs(),
        )
    }

    @Test
    fun `退格次数等于删掉的字符数`() {
        assertEquals(
            listOf("key" to "BackSpace"),
            diffDirectInput("abc", "ab").asPairs(),
        )
        assertEquals(
            listOf("key" to "BackSpace", "key" to "BackSpace", "key" to "BackSpace"),
            diffDirectInput("abc", "").asPairs(),
        )
    }

    @Test
    fun `中间改字先退格再输入`() {
        // abc -> axc：公共前缀 a，退掉 bc 两个字符，再输入 xc
        assertEquals(
            listOf("key" to "BackSpace", "key" to "BackSpace", "text" to "xc"),
            diffDirectInput("abc", "axc").asPairs(),
        )
    }

    @Test
    fun `中文一次提交整段进画面`() {
        assertEquals(
            listOf("text" to "你好"),
            diffDirectInput("", "你好").asPairs(),
        )
    }

    @Test
    fun `回车翻译成 Return 而不是粘贴换行`() {
        assertEquals(
            listOf("text" to "ls", "key" to "Return"),
            diffDirectInput("", "ls\n").asPairs(),
        )
        assertEquals(
            listOf("text" to "ls", "key" to "Return", "text" to "pwd"),
            diffDirectInput("", "ls\npwd").asPairs(),
        )
    }

    @Test
    fun `组词中的拼音不产生任何操作由调用方拦截`() {
        // composition != null 时调用方直接 return，这里只保证纯文本不重复发
        assertEquals(emptyList<DirectInputOp>(), diffDirectInput("abc", "abc"))
    }

    @Test
    fun `超过长度上限才裁剪且保留末尾`() {
        assertEquals(null, trimDirectField("a".repeat(48)))
        val long = "a".repeat(40) + "1234567890abcdef"
        assertEquals("1234567890abcdef", trimDirectField(long))
    }

    @Test
    fun `裁剪之后继续输入仍能正确 diff`() {
        val trimmed = trimDirectField("x".repeat(40) + "1234567890abcdef")!!
        assertEquals(
            listOf("text" to "g"),
            diffDirectInput(trimmed, trimmed + "g").asPairs(),
        )
    }
}
