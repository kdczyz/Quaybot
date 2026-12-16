package com.dsh.remote.notify

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationPreferencesTest {

    @Test
    fun `BOT pending kinds are allowed by default`() {
        val prefs = NotificationPreferences()
        assertTrue(prefs.allows(NotificationEventKind.BOT_APPROVAL))
        assertTrue(prefs.allows(NotificationEventKind.BOT_QUESTION))
        assertTrue(prefs.allows(NotificationEventKind.BOT_TAKEOVER))
        assertTrue(prefs.allows(NotificationEventKind.APP_UPDATE))
    }

    @Test
    fun `app update kind honors its own switch and master switch`() {
        val disabled = NotificationPreferences(notifyAppUpdate = false)
        assertFalse(disabled.allows(NotificationEventKind.APP_UPDATE))
        assertTrue(disabled.allows(NotificationEventKind.COMPLETED))

        val masterOff = NotificationPreferences(enabled = false, notifyAppUpdate = true)
        assertFalse(masterOff.allows(NotificationEventKind.APP_UPDATE))
    }

    @Test
    fun `BOT pending kinds honor their own switches`() {
        val prefs = NotificationPreferences(
            notifyBotApproval = false,
            notifyBotQuestion = false,
            notifyBotTakeover = false,
        )
        assertFalse(prefs.allows(NotificationEventKind.BOT_APPROVAL))
        assertFalse(prefs.allows(NotificationEventKind.BOT_QUESTION))
        assertFalse(prefs.allows(NotificationEventKind.BOT_TAKEOVER))
        // 标准模式通知不受 BOT 开关影响
        assertTrue(prefs.allows(NotificationEventKind.COMPLETED))
        assertTrue(prefs.allows(NotificationEventKind.APPROVAL))
    }

    @Test
    fun `master switch gates BOT pending kinds`() {
        val prefs = NotificationPreferences(enabled = false)
        assertFalse(prefs.allows(NotificationEventKind.BOT_APPROVAL))
        assertFalse(prefs.allows(NotificationEventKind.BOT_QUESTION))
        assertFalse(prefs.allows(NotificationEventKind.BOT_TAKEOVER))
    }
}
