package com.dsh.remote.device

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.ArrayDeque

/**
 * QuayBot 通知读取服务（非 Root 权限，需用户在系统「通知使用权」页面手动开启）。
 * 在内存保留最近 50 条通知摘要，供本机 DSH 通过本地受保护回环桥接读取（如验证码、重要提醒）。
 */
class QuayNotificationListenerService : NotificationListenerService() {

    data class CapturedNotification(
        val key: String,
        val packageName: String,
        val title: String,
        val text: String,
        val postTime: Long,
    )

    override fun onListenerConnected() {
        super.onListenerConnected()
        isConnected = true
        runCatching {
            activeNotifications?.forEach { record(it) }
        }
    }

    override fun onListenerDisconnected() {
        isConnected = false
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn != null) record(sbn)
    }

    private fun record(sbn: StatusBarNotification) {
        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString()?.trim().orEmpty()
        if (title.isBlank() && text.isBlank()) return
        val item = CapturedNotification(
            key = sbn.key.orEmpty(),
            packageName = sbn.packageName.orEmpty(),
            title = title.take(120),
            text = text.take(400),
            postTime = sbn.postTime,
        )
        synchronized(lock) {
            recent.removeAll { it.key == item.key }
            if (recent.size >= MAX_RECENT) recent.removeFirst()
            recent.addLast(item)
        }
    }

    companion object {
        private const val MAX_RECENT = 50
        private val lock = Any()
        private val recent = ArrayDeque<CapturedNotification>(MAX_RECENT)

        @Volatile
        var isConnected: Boolean = false
            private set

        fun snapshot(limit: Int = 20): List<CapturedNotification> = synchronized(lock) {
            recent.toList().takeLast(limit.coerceIn(1, MAX_RECENT)).reversed()
        }
    }
}
