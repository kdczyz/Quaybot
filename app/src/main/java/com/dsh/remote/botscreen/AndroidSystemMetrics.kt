package com.dsh.remote.botscreen

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.StatFs
import android.os.SystemClock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.time.Instant
import kotlin.math.roundToInt

/**
 * 采集 Android 真机硬件与运行指标，供 `/api/system` 与 `/api/screens` 节点 `host` 字段返回。
 *
 * 彻底解决 PRoot 内 `/proc/stat` / `/proc/uptime` 为合成静态值的问题：
 * DSH 与 QuayBot 监控面板看到的均为真实手机内存、存储、开机时长、核心数、电量与热状态。
 */
object AndroidSystemMetrics {

    private const val MIB = 1024L * 1024L
    private const val GIB = 1024.0 * 1024.0 * 1024.0

    data class MemorySnapshot(
        val totalBytes: Long,
        val availableBytes: Long,
        val usedBytes: Long,
        val lowMemory: Boolean,
        val thresholdBytes: Long,
    ) {
        val totalMb: Long get() = totalBytes / MIB
        val availableMb: Long get() = availableBytes / MIB
        val usedMb: Long get() = usedBytes / MIB
        val usagePercent: Double
            get() = if (totalBytes > 0L) {
                ((usedBytes * 1000.0) / totalBytes).roundToInt() / 10.0
            } else {
                0.0
            }
    }

    fun readMemory(context: Context): MemorySnapshot {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val mi = ActivityManager.MemoryInfo()
        if (am != null) {
            runCatching { am.getMemoryInfo(mi) }
        }
        val total = mi.totalMem.coerceAtLeast(0L)
        val avail = mi.availMem.coerceIn(0L, total.coerceAtLeast(0L))
        val used = (total - avail).coerceAtLeast(0L)
        return MemorySnapshot(
            totalBytes = total,
            availableBytes = avail,
            usedBytes = used,
            lowMemory = mi.lowMemory,
            thresholdBytes = mi.threshold,
        )
    }

    fun collectJson(
        context: Context,
        config: BotScreenConfig = BotScreenConfig(),
        diskPaths: List<String> = listOf("/data"),
        systemConfig: JsonObject? = null,
    ): JsonObject {
        val mem = readMemory(context)
        val minFreeMb = config.minFreeMemoryMb
        val blocker = if (minFreeMb > 0L && (mem.lowMemory || (mem.totalMb > 0L && mem.availableMb < minFreeMb))) {
            "内存不足，暂不拉起虚拟屏：可用 ${mem.availableMb} MB / 限额 ${mem.totalMb} MB，需要至少 $minFreeMb MB。"
        } else {
            null
        }

        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val cpuPct = estimateCpuPercent(cores)
        val uptimeMs = SystemClock.elapsedRealtime().coerceAtLeast(0L)
        val uptimeSec = uptimeMs / 1000L
        val bootIso = Instant.ofEpochMilli((System.currentTimeMillis() - uptimeMs).coerceAtLeast(0L)).toString()
        val days = uptimeSec / 86_400L
        val hours = (uptimeSec % 86_400L) / 3_600L
        val mins = (uptimeSec % 3_600L) / 60L
        val secs = uptimeSec % 60L
        val formattedZh = buildString {
            if (days > 0) append("${days}天 ")
            if (hours > 0 || days > 0) append("${hours}小时 ")
            append("${mins}分")
            if (days == 0L && hours == 0L) append(" ${secs}秒")
        }.trim()
        val formattedEn = buildString {
            if (days > 0) append("${days}d ")
            if (hours > 0 || days > 0) append("${hours}h ")
            append("${mins}m")
            if (days == 0L && hours == 0L) append(" ${secs}s")
        }.trim()

        val dataDir = context.filesDir ?: File("/data")
        val resolvedPaths = diskPaths.ifEmpty { listOf("/data") }
        val mounts = resolvedPaths.map { rawPath ->
            val target = when {
                rawPath == "/" || rawPath == "/data" -> dataDir
                File(rawPath).exists() -> File(rawPath)
                else -> dataDir
            }
            readDiskMount(rawPath, target)
        }
        val primaryDisk = mounts.firstOrNull { it.ok } ?: mounts.first()
        val battery = readBattery(context)
        val hostName = listOfNotNull(
            Build.BRAND?.takeIf { it.isNotBlank() },
            Build.MODEL?.takeIf { it.isNotBlank() },
        ).distinct().joinToString("-").ifBlank { "Android" }
        val abi = Build.SUPPORTED_ABIS?.firstOrNull().orEmpty().ifBlank { "arm64-v8a" }

        return buildJsonObject {
            put("ok", true)
            put("available", true)
            put("degraded", false)
            put("source", "gateway")
            put("backend", BotScreenConfig.BACKEND_ID)
            put("hostname", hostName)
            put("os", "Android")
            put("arch", abi)
            put("kernel", "Android ${Build.VERSION.RELEASE ?: ""} (API ${Build.VERSION.SDK_INT})".trim())
            put("platform", "android-$abi")
            put("cgroup", false)
            put("timestamp", System.currentTimeMillis() / 1000.0)
            put("collected_at", Instant.now().toString())
            put("available_mb", mem.availableMb)
            put("limit_mb", mem.totalMb)
            put("min_free_mb", minFreeMb)
            if (blocker != null) put("blocker", blocker) else put("blocker", kotlinx.serialization.json.JsonNull)
            put("cpu", buildJsonObject {
                put("usage_percent", cpuPct)
                put("cores", cores)
                put("load_avg", buildJsonObject {
                    put("1m", 0.0)
                    put("5m", 0.0)
                    put("15m", 0.0)
                })
                put("estimated", true)
            })
            put("memory", buildJsonObject {
                put("total_bytes", mem.totalBytes)
                put("used_bytes", mem.usedBytes)
                put("available_bytes", mem.availableBytes)
                put("free_bytes", mem.availableBytes)
                put("total_mb", mem.totalMb)
                put("used_mb", mem.usedMb)
                put("available_mb", mem.availableMb)
                put("limit_mb", mem.totalMb)
                put("usage_percent", mem.usagePercent)
                put("low_memory", mem.lowMemory)
                put("min_free_mb", minFreeMb)
                put("cgroup_limited", false)
                put("source", "android-activity-manager")
            })
            put("disk", buildJsonObject {
                put("path", primaryDisk.path)
                put("total_bytes", primaryDisk.totalBytes)
                put("used_bytes", primaryDisk.usedBytes)
                put("free_bytes", primaryDisk.freeBytes)
                put("total_gb", primaryDisk.totalGb)
                put("used_gb", primaryDisk.usedGb)
                put("free_gb", primaryDisk.freeGb)
                put("usage_percent", primaryDisk.usagePercent)
                put("mounts", buildJsonArray {
                    for (m in mounts) {
                        add(buildJsonObject {
                            put("path", m.path)
                            put("total_bytes", m.totalBytes)
                            put("used_bytes", m.usedBytes)
                            put("free_bytes", m.freeBytes)
                            put("total_gb", m.totalGb)
                            put("used_gb", m.usedGb)
                            put("free_gb", m.freeGb)
                            put("usage_percent", m.usagePercent)
                            put("ok", m.ok)
                        })
                    }
                })
            })
            put("uptime", buildJsonObject {
                put("seconds", uptimeSec)
                put("days", days)
                put("hours", hours)
                put("minutes", mins)
                put("secs", secs)
                put("formatted", formattedZh)
                put("formatted_en", formattedEn)
                put("boot_time", bootIso)
            })
            if (battery != null) {
                put("battery", battery)
            }
            if (systemConfig != null) {
                put("config", systemConfig)
            }
        }
    }

    private data class DiskMount(
        val path: String,
        val totalBytes: Long,
        val usedBytes: Long,
        val freeBytes: Long,
        val ok: Boolean,
    ) {
        val totalGb: Double get() = ((totalBytes / GIB) * 100.0).roundToInt() / 100.0
        val usedGb: Double get() = ((usedBytes / GIB) * 100.0).roundToInt() / 100.0
        val freeGb: Double get() = ((freeBytes / GIB) * 100.0).roundToInt() / 100.0
        val usagePercent: Double
            get() = if (totalBytes > 0L) ((usedBytes * 1000.0) / totalBytes).roundToInt() / 10.0 else 0.0
    }

    private fun readDiskMount(label: String, dir: File): DiskMount = runCatching {
        val stat = StatFs(dir.absolutePath)
        val total = stat.totalBytes.coerceAtLeast(0L)
        val free = stat.availableBytes.coerceIn(0L, total)
        val used = (total - free).coerceAtLeast(0L)
        DiskMount(label, total, used, free, true)
    }.getOrElse {
        DiskMount(label, 0L, 0L, 0L, false)
    }

    private fun readBattery(context: Context): JsonObject? = runCatching {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val tempTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1)
        buildJsonObject {
            if (level >= 0) put("percent", ((level * 100.0) / scale).roundToInt())
            put("charging", status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL)
            if (tempTenths > 0) put("temperature_c", tempTenths / 10.0)
        }
    }.getOrNull()

    /** 供通知栏等轻量场景直接读取整机 CPU 占用百分比（0–100）。 */
    fun readCpuPercent(): Int {
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        return estimateCpuPercent(cores).roundToInt().coerceIn(0, 100)
    }

    /** 通过 /sys/devices/system/cpu/cpuN/cpufreq 的相对频比估算整机负载，避免触碰 SELinux 受限的 /proc/stat。 */
    private fun estimateCpuPercent(cores: Int): Double = runCatching {
        var sumRatio = 0.0
        var sampled = 0
        for (i in 0 until cores.coerceAtMost(16)) {
            val cur = File("/sys/devices/system/cpu/cpu$i/cpufreq/scaling_cur_freq")
                .takeIf { it.canRead() }?.readText()?.trim()?.toDoubleOrNull() ?: continue
            val max = File("/sys/devices/system/cpu/cpu$i/cpufreq/cpuinfo_max_freq")
                .takeIf { it.canRead() }?.readText()?.trim()?.toDoubleOrNull() ?: continue
            if (max > 0.0) {
                sumRatio += (cur / max).coerceIn(0.0, 1.0)
                sampled += 1
            }
        }
        if (sampled > 0) {
            ((sumRatio / sampled) * 1000.0).roundToInt() / 10.0
        } else {
            0.0
        }
    }.getOrDefault(0.0)
}
