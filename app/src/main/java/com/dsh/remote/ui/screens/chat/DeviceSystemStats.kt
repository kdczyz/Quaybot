package com.dsh.remote.ui.screens.chat

import android.app.ActivityManager
import android.content.Context
import android.os.Environment
import android.os.Process
import android.os.StatFs
import android.os.SystemClock
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

/** 实时系统状态快照（CPU、内存、磁盘、开机时长），支持远端 SSH 主机与本地兜底。 */
internal data class DeviceSystemStats(
    val cpuPercent: Int,
    val cpuCores: Int,
    val memoryPercent: Int,
    val memoryUsedBytes: Long,
    val memoryTotalBytes: Long,
    val diskPercent: Int,
    val diskUsedBytes: Long,
    val diskTotalBytes: Long,
    val uptimeMs: Long,
    val hostLabel: String? = null,
    val isRemoteHost: Boolean = false,
)

internal data class ProcStatSample(
    val total: Long,
    val idle: Long,
)

internal data class RemoteHostParseResult(
    val stats: DeviceSystemStats,
    val nextProcStat: ProcStatSample?,
)

internal fun parseProcStatCpu(line: String): ProcStatSample? {
    val trimmed = line.trim()
    if (!trimmed.startsWith("cpu")) return null
    val parts = trimmed.split(Regex("\\s+"))
    if (parts.size < 5) return null
    val values = parts.drop(1).mapNotNull { it.toLongOrNull() }
    if (values.size < 4) return null
    val user = values[0]
    val nice = values[1]
    val system = values[2]
    val idle = values[3]
    val iowait = values.getOrElse(4) { 0L }
    val irq = values.getOrElse(5) { 0L }
    val softirq = values.getOrElse(6) { 0L }
    val steal = values.getOrElse(7) { 0L }
    val idleAll = idle + iowait
    val nonIdle = user + nice + system + irq + softirq + steal
    return ProcStatSample(total = idleAll + nonIdle, idle = idleAll)
}

internal fun computeProcStatPercent(prev: ProcStatSample, curr: ProcStatSample): Int? {
    val totalDelta = curr.total - prev.total
    if (totalDelta <= 0L) return null
    val idleDelta = (curr.idle - prev.idle).coerceAtLeast(0L)
    val busyDelta = (totalDelta - idleDelta).coerceAtLeast(0L)
    return ((busyDelta * 100.0) / totalDelta).roundToInt().coerceIn(0, 100)
}

internal fun parseProcLoadAvg(line: String, coreCount: Int): Int? {
    val firstToken = line.trim().split(Regex("\\s+")).firstOrNull() ?: return null
    val load1 = firstToken.toDoubleOrNull() ?: return null
    if (load1 < 0.0) return null
    val cores = coreCount.coerceAtLeast(1)
    return ((load1 / cores) * 100.0).roundToInt().coerceIn(0, 100)
}

/** 解析 `df -kP` 输出的单行，返回 (percent, usedBytes, totalBytes)。 */
internal fun parseDfPosixLine(line: String): Triple<Int, Long, Long>? {
    val cols = line.trim().split(Regex("\\s+"))
    if (cols.size < 5) return null
    val totalKb = cols[1].toLongOrNull() ?: return null
    val usedKb = cols[2].toLongOrNull() ?: return null
    val capPct = cols[4].removeSuffix("%").toIntOrNull()
    val totalBytes = (totalKb * 1024L).coerceAtLeast(0L)
    val usedBytes = (usedKb * 1024L).coerceAtLeast(0L)
    val percent = (capPct ?: if (totalBytes > 0L) ((usedBytes * 100.0) / totalBytes).roundToInt() else 0)
        .coerceIn(0, 100)
    return Triple(percent, usedBytes, totalBytes)
}

/** 解析远端 SSH 主机（Linux 或 macOS）采样脚本的标准输出。 */
internal fun parseRemoteHostStats(
    output: String,
    prevProcStat: ProcStatSample? = null,
): RemoteHostParseResult? {
    if (output.isBlank()) return null
    val kv = mutableMapOf<String, String>()
    for (rawLine in output.lineSequence()) {
        val idx = rawLine.indexOf('=')
        if (idx <= 0) continue
        val key = rawLine.substring(0, idx).trim()
        val value = rawLine.substring(idx + 1).trim()
        kv[key] = value
    }

    val os = kv["OS"] ?: return null
    val hostRaw = kv["HOST"]?.takeIf { it.isNotBlank() }
    val hostLabel = hostRaw?.removeSuffix(".local")?.ifBlank { hostRaw }
    val cores = (kv["CORES"]?.toIntOrNull() ?: 1).coerceAtLeast(1)
    val (diskPercent, diskUsed, diskTotal) = kv["DISK"]?.let(::parseDfPosixLine) ?: Triple(0, 0L, 0L)

    return when (os) {
        "Linux" -> {
            val stat0 = kv["STAT0"]?.let(::parseProcStatCpu)
            val statCurr = kv["STAT"]?.let(::parseProcStatCpu)
            val cpuPercent = when {
                statCurr != null && prevProcStat != null ->
                    computeProcStatPercent(prevProcStat, statCurr)
                statCurr != null && stat0 != null ->
                    computeProcStatPercent(stat0, statCurr)
                statCurr != null && statCurr.total > 0L -> {
                    val busy = (statCurr.total - statCurr.idle).coerceAtLeast(0L)
                    ((busy * 100.0) / statCurr.total).roundToInt().coerceIn(0, 100)
                }
                else -> 0
            } ?: 0

            val memTotalKb = kv["MEM_MemTotal"]?.toLongOrNull() ?: 0L
            val memAvailKb = kv["MEM_MemAvailable"]?.toLongOrNull()
                ?: run {
                    val free = kv["MEM_MemFree"]?.toLongOrNull() ?: 0L
                    val buffers = kv["MEM_Buffers"]?.toLongOrNull() ?: 0L
                    val cached = kv["MEM_Cached"]?.toLongOrNull() ?: 0L
                    free + buffers + cached
                }
            val memTotalBytes = (memTotalKb * 1024L).coerceAtLeast(0L)
            val memUsedBytes = ((memTotalKb - memAvailKb).coerceAtLeast(0L) * 1024L)
                .coerceIn(0L, memTotalBytes)
            val memPercent = if (memTotalBytes > 0L) {
                ((memUsedBytes * 100.0) / memTotalBytes).roundToInt().coerceIn(0, 100)
            } else {
                0
            }

            val uptimeSec = kv["UPTIME"]?.toDoubleOrNull() ?: 0.0
            val uptimeMs = (uptimeSec * 1000.0).toLong().coerceAtLeast(0L)

            RemoteHostParseResult(
                stats = DeviceSystemStats(
                    cpuPercent = cpuPercent,
                    cpuCores = cores,
                    memoryPercent = memPercent,
                    memoryUsedBytes = memUsedBytes,
                    memoryTotalBytes = memTotalBytes,
                    diskPercent = diskPercent,
                    diskUsedBytes = diskUsed,
                    diskTotalBytes = diskTotal,
                    uptimeMs = uptimeMs,
                    hostLabel = hostLabel,
                    isRemoteHost = true,
                ),
                nextProcStat = statCurr,
            )
        }

        "Darwin" -> {
            val macCpuLine = kv["MACCPU"].orEmpty()
            val idleMatch = Regex("([0-9]+(?:\\.[0-9]+)?)%\\s*idle").find(macCpuLine)
            val cpuPercent = if (idleMatch != null) {
                val idlePct = idleMatch.groupValues[1].toDoubleOrNull() ?: 0.0
                (100.0 - idlePct).roundToInt().coerceIn(0, 100)
            } else {
                val userPct = Regex("([0-9]+(?:\\.[0-9]+)?)%\\s*user").find(macCpuLine)
                    ?.groupValues?.getOrNull(1)?.toDoubleOrNull() ?: 0.0
                val sysPct = Regex("([0-9]+(?:\\.[0-9]+)?)%\\s*sys").find(macCpuLine)
                    ?.groupValues?.getOrNull(1)?.toDoubleOrNull() ?: 0.0
                (userPct + sysPct).roundToInt().coerceIn(0, 100)
            }

            val memTotalBytes = (kv["MEMTOTAL"]?.toLongOrNull() ?: 0L).coerceAtLeast(0L)
            val pageSize = (kv["PAGESIZE"]?.toLongOrNull() ?: 16_384L).coerceAtLeast(1L)
            val appPages = kv["VM_Anonymous_pages"]?.toLongOrNull()
                ?: kv["VM_Pages_active"]?.toLongOrNull()
                ?: 0L
            val wiredPages = kv["VM_Pages_wired_down"]?.toLongOrNull() ?: 0L
            val compressorPages = kv["VM_Pages_occupied_by_compressor"]?.toLongOrNull() ?: 0L
            val memUsedBytes = ((appPages + wiredPages + compressorPages) * pageSize)
                .coerceIn(0L, memTotalBytes)
            val memPercent = if (memTotalBytes > 0L) {
                ((memUsedBytes * 100.0) / memTotalBytes).roundToInt().coerceIn(0, 100)
            } else {
                0
            }

            val bootSec = Regex("sec\\s*=\\s*([0-9]+)").find(kv["BOOTTIME"].orEmpty())
                ?.groupValues?.getOrNull(1)?.toLongOrNull()
            val nowSec = kv["NOW"]?.toLongOrNull()
            val uptimeMs = if (bootSec != null && nowSec != null && nowSec >= bootSec) {
                (nowSec - bootSec) * 1000L
            } else {
                0L
            }

            RemoteHostParseResult(
                stats = DeviceSystemStats(
                    cpuPercent = cpuPercent,
                    cpuCores = cores,
                    memoryPercent = memPercent,
                    memoryUsedBytes = memUsedBytes,
                    memoryTotalBytes = memTotalBytes,
                    diskPercent = diskPercent,
                    diskUsedBytes = diskUsed,
                    diskTotalBytes = diskTotal,
                    uptimeMs = uptimeMs,
                    hostLabel = hostLabel,
                    isRemoteHost = true,
                ),
                nextProcStat = null,
            )
        }

        else -> null
    }
}

internal fun formatBytesCompact(bytes: Long): String {
    val b = bytes.coerceAtLeast(0L)
    val kb = 1024.0
    val mb = kb * 1024.0
    val gb = mb * 1024.0
    return when {
        b >= gb -> String.format(Locale.US, "%.1fG", b / gb)
        b >= mb -> "${(b / mb).roundToInt()}M"
        b >= kb -> "${(b / kb).roundToInt()}K"
        else -> "${b}B"
    }
}

internal fun formatUptimeDuration(ms: Long): String {
    val totalSec = ms.coerceAtLeast(0L) / 1000L
    val days = totalSec / 86_400L
    val hours = (totalSec % 86_400L) / 3_600L
    val minutes = (totalSec % 3_600L) / 60L
    val seconds = totalSec % 60L
    return when {
        days > 0L -> "$days 天 $hours 小时 $minutes 分 $seconds 秒"
        hours > 0L -> "$hours 小时 $minutes 分 $seconds 秒"
        minutes > 0L -> "$minutes 分 $seconds 秒"
        else -> "$seconds 秒"
    }
}

/** 本地 Android 设备兜底采样器（无 SSH 主机时使用）。 */
internal class DeviceSystemStatsSampler(context: Context) {
    private val appContext = context.applicationContext
    private val activityManager = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    private val cpuCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)

    private var prevProcStat: ProcStatSample? = null
    private var prevProcCpuMs: Long? = null
    private var prevWallMs: Long? = null

    fun sample(): DeviceSystemStats {
        val cpuPercent = sampleCpuPercent()
        val (memPercent, memUsed, memTotal) = sampleMemory()
        val (diskPercent, diskUsed, diskTotal) = sampleDisk()
        val uptimeMs = SystemClock.elapsedRealtime().coerceAtLeast(0L)

        return DeviceSystemStats(
            cpuPercent = cpuPercent,
            cpuCores = cpuCores,
            memoryPercent = memPercent,
            memoryUsedBytes = memUsed,
            memoryTotalBytes = memTotal,
            diskPercent = diskPercent,
            diskUsedBytes = diskUsed,
            diskTotalBytes = diskTotal,
            uptimeMs = uptimeMs,
            hostLabel = "本地设备",
            isRemoteHost = false,
        )
    }

    private fun sampleCpuPercent(): Int {
        readFirstLine("/proc/stat")?.let(::parseProcStatCpu)?.let { curr ->
            val prev = prevProcStat
            prevProcStat = curr
            if (prev != null) {
                computeProcStatPercent(prev, curr)?.let { return it }
            }
            if (curr.total > 0L) {
                val busy = (curr.total - curr.idle).coerceAtLeast(0L)
                return ((busy * 100.0) / curr.total).roundToInt().coerceIn(0, 100)
            }
        }

        readFirstLine("/proc/loadavg")?.let { parseProcLoadAvg(it, cpuCores) }?.let { return it }
        sampleCpuFreqPercent()?.let { return it }
        return sampleProcessCpuPercent()
    }

    private fun sampleCpuFreqPercent(): Int? {
        var sumRatio = 0.0
        var count = 0
        for (i in 0 until cpuCores) {
            val base = "/sys/devices/system/cpu/cpu$i"
            val online = readFirstLine("$base/online")?.trim()
            if (online == "0") continue
            val cur = readFirstLine("$base/cpufreq/scaling_cur_freq")?.trim()?.toLongOrNull() ?: continue
            val max = (readFirstLine("$base/cpufreq/cpuinfo_max_freq")
                ?: readFirstLine("$base/cpufreq/scaling_max_freq"))?.trim()?.toLongOrNull() ?: continue
            if (max > 0L && cur >= 0L) {
                sumRatio += (cur.toDouble() / max.toDouble()).coerceIn(0.0, 1.0)
                count++
            }
        }
        if (count == 0) return null
        return ((sumRatio / count) * 100.0).roundToInt().coerceIn(0, 100)
    }

    private fun sampleProcessCpuPercent(): Int {
        val nowWall = SystemClock.elapsedRealtime()
        val nowCpu = Process.getElapsedCpuTime()
        val pWall = prevWallMs
        val pCpu = prevProcCpuMs
        prevWallMs = nowWall
        prevProcCpuMs = nowCpu
        if (pWall == null || pCpu == null) return 0
        val wallDelta = nowWall - pWall
        if (wallDelta <= 0L) return 0
        val cpuDelta = (nowCpu - pCpu).coerceAtLeast(0L)
        val capacity = wallDelta * cpuCores
        return ((cpuDelta * 100.0) / capacity).roundToInt().coerceIn(0, 100)
    }

    private fun sampleMemory(): Triple<Int, Long, Long> {
        val am = activityManager ?: return Triple(0, 0L, 0L)
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        val total = info.totalMem.coerceAtLeast(0L)
        val avail = info.availMem.coerceIn(0L, total)
        val used = (total - avail).coerceAtLeast(0L)
        val percent = if (total > 0L) ((used * 100.0) / total).roundToInt().coerceIn(0, 100) else 0
        return Triple(percent, used, total)
    }

    private fun sampleDisk(): Triple<Int, Long, Long> {
        return runCatching {
            val stat = StatFs(Environment.getDataDirectory().path)
            val total = stat.totalBytes.coerceAtLeast(0L)
            val avail = stat.availableBytes.coerceIn(0L, total)
            val used = (total - avail).coerceAtLeast(0L)
            val percent = if (total > 0L) ((used * 100.0) / total).roundToInt().coerceIn(0, 100) else 0
            Triple(percent, used, total)
        }.getOrElse { Triple(0, 0L, 0L) }
    }

    private fun readFirstLine(path: String): String? = runCatching {
        File(path).bufferedReader().use { it.readLine() }
    }.getOrNull()
}
