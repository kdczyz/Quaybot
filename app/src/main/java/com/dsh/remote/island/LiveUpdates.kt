package com.dsh.remote.island

import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationCompat

/**
 * Android 16 原生 Live Updates / ColorOS 16 流体云的"上岛"字段注入。
 *
 * 关键：项目使用的 androidx.core 1.13.1 **没有** setRequestPromotedOngoing /
 * setShortCriticalText 方法，靠反射调用永远失败。这里直接用 NotificationCompat.Builder
 * 的 addExtras() 写入系统认识的两个 extra key（等价于官方 EXTRA_REQUEST_PROMOTED_ONGOING），
 * 任何 core 版本都能编译和生效。
 *
 * 官方要求（Live Updates 准入）：
 * - ongoing（setOngoing true）
 * - 有 contentTitle
 * - 富样式（BigTextStyle 合格）
 * - 渠道非 IMPORTANCE_MIN
 * - 请求提升：android.requestPromotedOngoing = true
 * - 状态栏胶囊文本：android.shortCriticalText（≤7 字为佳）
 */
object LiveUpdates {

    private const val EXTRA_PROMOTED = "android.requestPromotedOngoing"
    private const val EXTRA_SHORT_CRITICAL = "android.shortCriticalText"

    /** 把 promoted + 胶囊文本写入通知 extras。低版本系统会忽略这些 extra，无副作用。 */
    fun apply(builder: NotificationCompat.Builder, chip: String, requestPromotion: Boolean) {
        val extras = Bundle().apply {
            putBoolean(EXTRA_PROMOTED, requestPromotion)
            putString(EXTRA_SHORT_CRITICAL, chip)
        }
        builder.addExtras(extras)
    }

    /** 设备是否支持原生 Live Updates 胶囊（Android 16 / API 36+）。 */
    fun supportsChip(): Boolean = Build.VERSION.SDK_INT >= 36
}
