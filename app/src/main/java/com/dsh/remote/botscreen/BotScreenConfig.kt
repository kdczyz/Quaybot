package com.dsh.remote.botscreen

/**
 * Android 原生低资源 Bot 虚拟屏配置（Android Track A1）。
 *
 * 相比桌面版 1280×720（921,600 像素），移动端默认采用 960×540（518,400 像素，16:9）：
 * - 显存、抓帧缓冲与脏块比对像素量减少 44%；
 * - 仍保持清晰可读的桌面级布局，兼容 VLM 视觉模型与侧栏 16:9 等比缩放。
 */
data class BotScreenConfig(
    val width: Int = DEFAULT_WIDTH,
    val height: Int = DEFAULT_HEIGHT,
    val densityDpi: Int = DEFAULT_DPI,
    val tileSize: Int = TILE_SIZE,
    val fullDirtyRatio: Double = FULL_DIRTY_RATIO,
    val lightFreezeIdleMs: Long = DEFAULT_LIGHT_FREEZE_IDLE_MS,
    val deepFreezeIdleMs: Long = DEFAULT_DEEP_FREEZE_IDLE_MS,
    val longFreezeThresholdMs: Long = DEFAULT_LONG_FREEZE_THRESHOLD_MS,
    val minFreeMemoryMb: Long = DEFAULT_MIN_FREE_MEMORY_MB,
    val maxActiveScreensOverride: Int? = null,
    val screenshotFailClosed: Boolean = true,
) {
    companion object {
        const val BACKEND_ID = "android-native"
        const val GATEWAY_API_VERSION = 4

        const val DEFAULT_WIDTH = 1280
        const val DEFAULT_HEIGHT = 720
        const val DEFAULT_DPI = 160
        const val TILE_SIZE = 32
        const val FULL_DIRTY_RATIO = 0.85

        /** 闲置 45s 且无观看者 → L1 轻冻结（释放 VirtualDisplay/ImageReader 显存 + WebView.onPause） */
        const val DEFAULT_LIGHT_FREEZE_IDLE_MS = 45_000L
        /** 闲置 180s 且无观看者 → L2 深冻结（落盘状态快照后销毁 WebView，内存压至 < 1 MB） */
        const val DEFAULT_DEEP_FREEZE_IDLE_MS = 180_000L
        /** 超过该冻结时长再唤醒时，在截图响应头附带 X-Resumed-From-Long-Freeze: true */
        const val DEFAULT_LONG_FREEZE_THRESHOLD_MS = 300_000L
        /** 低于该可用内存时不拉起新活跃屏（避免触发 LMKD 误杀本机 PRoot DSH） */
        const val DEFAULT_MIN_FREE_MEMORY_MB = 384L

        const val DEFAULT_FRAME_RATE = 20
        const val DEFAULT_QUALITY_MODE = "medium"

        /**
         * 根据设备总物理内存动态计算同时允许处于 L0 活跃态（持有 GPU/WebView）的虚拟屏数量。
         * 超出上限时自动将最久未活跃的屏降级为 L2 深冻结，而不是粗暴报错。
         */
        fun recommendedMaxActiveScreens(totalRamMb: Long): Int = when {
            totalRamMb <= 0L -> 1
            totalRamMb <= 8_192L -> 1
            totalRamMb <= 14_336L -> 2
            else -> 3
        }

        fun qualityToCompression(qualityMode: String, isFullFrame: Boolean): Int = when (qualityMode.lowercase()) {
            "low" -> if (isFullFrame) 36 else 42
            "high" -> if (isFullFrame) 64 else 72
            else -> if (isFullFrame) 46 else 56
        }

        fun normalizeFrameRate(fps: Int): Int = when {
            fps <= 10 -> 10
            fps <= 15 -> 15
            fps <= 20 -> 20
            fps <= 30 -> 30
            else -> 60
        }

        fun normalizeQualityMode(mode: String?): String = when (mode?.trim()?.lowercase()) {
            "low", "medium", "high" -> mode.trim().lowercase()
            else -> DEFAULT_QUALITY_MODE
        }
    }
}
