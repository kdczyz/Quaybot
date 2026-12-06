package com.dsh.remote.island

import androidx.core.app.NotificationCompat
import org.junit.Assert.*
import org.junit.Test

/**
 * Live Updates 上岛字段注入测试。
 * 回归点：项目 core 1.13.1 没有 setRequestPromotedOngoing/setShortCriticalText，
 * 必须走 addExtras 写系统 key，反射方案在本项目上永远失败。
 */
class LiveUpdatesExtraTest {

    @Test
    fun `注入的 extras 使用系统认可的 key`() {
        // 验证常量与 core 1.17 / 平台 EXTRA_REQUEST_PROMOTED_ONGOING 一致
        // 通过反射读取私有常量避免与真实 Build 环境耦合
        val cls = LiveUpdates::class.java
        val promotedKey = cls.getDeclaredField("EXTRA_PROMOTED").apply { isAccessible = true }.get(null) as String
        val chipKey = cls.getDeclaredField("EXTRA_SHORT_CRITICAL").apply { isAccessible = true }.get(null) as String
        assertEquals("android.requestPromotedOngoing", promotedKey)
        assertEquals("android.shortCriticalText", chipKey)
    }

    @Test
    fun `core 1 13 1 不存在 setRequestPromotedOngoing 方法 - 证明反射方案不可用`() {
        val hasMethod = runCatching {
            NotificationCompat.Builder::class.java.getMethod("setRequestPromotedOngoing", Boolean::class.javaPrimitiveType)
            true
        }.getOrDefault(false)
        // 当前依赖 core 1.13.1：该方法不存在，反射恒失败 → 必须用 addExtras
        assertFalse("若此项失败说明 core 已升级，可改用官方方法", hasMethod)
    }
}
