package com.dsh.remote.ui

import com.dsh.remote.ui.screens.chat.ChatMode
import org.junit.Assert.assertEquals
import org.junit.Test

/** 模式持久化解析：退出重进后恢复上次的 BOT / 标准模式。 */
class ChatModePreferenceTest {

    @Test
    fun savedBotModeIsRestoredFromEnumNameOrLegacyLabel() {
        assertEquals(ChatMode.BOT, parseSavedChatMode("BOT"))
        assertEquals(ChatMode.BOT, parseSavedChatMode("bot"))
    }

    @Test
    fun savedHarnessModeAndInvalidValuesFallBackToHarness() {
        assertEquals(ChatMode.HARNESS, parseSavedChatMode("HARNESS"))
        assertEquals(ChatMode.HARNESS, parseSavedChatMode("harness"))
        assertEquals(ChatMode.HARNESS, parseSavedChatMode(""))
        assertEquals(ChatMode.HARNESS, parseSavedChatMode("unknown"))
        assertEquals(ChatMode.HARNESS, parseSavedChatMode(null))
    }
}
