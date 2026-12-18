package com.dsh.remote.localdsh

import android.content.Context
import android.net.TrafficStats
import android.os.Build
import android.os.SystemClock
import com.dsh.remote.botscreen.AndroidSystemMetrics
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 本机 DSH 后台常驻通知展示的主机运行快照。
 */
data class LocalDshStats(
    val hostName: String,
    val cpuPercent: Int,
    val memoryUsedMb: Long,
    val memoryTotalMb: Long,
    val memoryPercent: Int,
    val networkRxBytesPerSec: Long,
    val networkTxBytesPerSec: Long,
) {
    val memorySummary: String
        get() = "${formatMemoryMb(memoryUsedMb)}/${formatMemoryMb(memoryTotalMb)} ($memoryPercent%)"

    val networkSummary: String
        get() = "↑ ${formatSpeed(networkTxBytesPerSec)}  ↓ ${formatSpeed(networkRxBytesPerSec)}"

    companion object {
        fun formatMemoryMb(mb: Long): String {
            val value = mb.coerceAtLeast(0L)
            return if (value >= 1024L) {
                String.format(Locale.US, "%.1fG", value / 1024.0)
            } else {
                "${value}M"
            }
        }

        fun formatSpeed(bytesPerSec: Long): String {
            val b = bytesPerSec.coerceAtLeast(0L)
            return when {
                b >= 1024L * 1024L -> String.format(Locale.US, "%.2f MB/s", b / (1024.0 * 1024.0))
                b >= 1024L -> String.format(Locale.US, "%.1f KB/s", b / 1024.0)
                else -> "$b B/s"
            }
        }
    }
}

/**
 * 采样手机整机 CPU / 内存 / 网络上下传速率，用于本机 DSH 后台常驻通知。
 *
 * CPU 优先读取 `/proc/stat` 两次采样的时间差；受限设备回退到 cpufreq 频率估算。
 * 网络使用 Android 官方 [TrafficStats] 全机累计字节数计算实时速率。
 */
class LocalDshStatsSampler(
    private val context: Context,
) {
    private var lastRxBytes: Long = -1L
    private var lastTxBytes: Long = -1L
    private var lastSampleAtMs: Long = 0L
    private var lastCpuTotal: Long = -1L
    private var lastCpuIdle: Long = -1L

    fun next(): LocalDshStats {
        val appContext = context.applicationContext
        val memory = AndroidSystemMetrics.readMemory(appContext)
        val now = SystemClock.elapsedRealtime()

        val rx = TrafficStats.getTotalRxBytes().takeIf { it >= 0L } ?: 0L
        val tx = TrafficStats.getTotalTxBytes().takeIf { it >= 0L } ?: 0L
        val elapsedMs = if (lastSampleAtMs > 0L) (now - lastSampleAtMs).coerceAtLeast(1L) else 0L
        val rxRate = if (elapsedMs > 0L && lastRxBytes >= 0L && rx >= lastRxBytes) {
            ((rx - lastRxBytes) * 1000L) / elapsedMs
        } else {
            0L
        }
        val txRate = if (elapsedMs > 0L && lastTxBytes >= 0L && tx >= lastTxBytes) {
            ((tx - lastTxBytes) * 1000L) / elapsedMs
        } else {
            0L
        }
        lastRxBytes = rx
        lastTxBytes = tx
        lastSampleAtMs = now

        return LocalDshStats(
            hostName = hostName(),
            cpuPercent = readCpuPercent(),
            memoryUsedMb = memory.usedMb,
            memoryTotalMb = memory.totalMb,
            memoryPercent = memory.usagePercent.roundToInt().coerceIn(0, 100),
            networkRxBytesPerSec = rxRate,
            networkTxBytesPerSec = txRate,
        )
    }

    private fun hostName(): String = listOfNotNull(
        Build.BRAND?.takeIf { it.isNotBlank() },
        Build.MODEL?.takeIf { it.isNotBlank() },
    ).distinct().joinToString(" ").ifBlank { "Android" }

    private fun readCpuPercent(): Int {
        val procStat = runCatching {
            File("/proc/stat").useLines { lines ->
                lines.firstOrNull { it.startsWith("cpu ") }
            }
        }.getOrNull()
        if (!procStat.isNullOrBlank()) {
            val values = procStat.trim().split(Regex("\\s+"))
                .drop(1)
                .mapNotNull { it.toLongOrNull() }
            if (values.size >= 4) {
                val idle = values[3] + (values.getOrNull(4) ?: 0L)
                val total = values.sum()
                val prevTotal = lastCpuTotal
                val prevIdle = lastCpuIdle
                lastCpuTotal = total
                lastCpuIdle = idle
                if (prevTotal >= 0L && total > prevTotal) {
                    val deltaTotal = total - prevTotal
                    val deltaIdle = (idle - prevIdle).coerceIn(0L, deltaTotal)
                    return (((deltaTotal - deltaIdle) * 100.0) / deltaTotal)
                        .roundToInt()
                        .coerceIn(0, 100)
                }
            }
        }
        return AndroidSystemMetrics.readCpuPercent()
    }
}
