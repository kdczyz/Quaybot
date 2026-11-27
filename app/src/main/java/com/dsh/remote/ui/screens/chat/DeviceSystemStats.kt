package com.dsh.remote.ui.screens.chat

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 宿主机实时系统信息快照（CPU、内存、磁盘、开机时长与电脑启动时间），
 * 统一经由 DSH / BotScreen 网关系统信息接口传输（`/botmode/api/system` 或 `/api/system`）。
 */
data class DeviceSystemStats(
    val cpuPercent: Int,
    val cpuCores: Int,
    val loadAvg1m: Double? = null,
    val memoryPercent: Int,
    val memoryUsedBytes: Long,
    val memoryTotalBytes: Long,
    val diskPercent: Int,
    val diskUsedBytes: Long,
    val diskTotalBytes: Long,
    val diskPath: String = "/",
    val uptimeMs: Long,
    val bootTimeIso: String? = null,
    val uptimeFormatted: String? = null,
    val hostLabel: String? = null,
    val platform: String? = null,
    val source: String = "gateway",
)

private val GatewayStatsJson = Json { ignoreUnknownKeys = true }
private val BootTimeFormatterFull: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US)
private val BootTimeFormatterShort: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.US)

private const val BYTES_PER_MIB = 1024L * 1024L
private const val BYTES_PER_GIB = 1024.0 * 1024.0 * 1024.0

private fun JsonObject.str(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }

private fun JsonObject.dbl(key: String): Double? =
    (this[key] as? JsonPrimitive)?.doubleOrNull

private fun JsonObject.lng(key: String): Long? =
    (this[key] as? JsonPrimitive)?.longOrNull

private fun JsonObject.intVal(key: String): Int? =
    (this[key] as? JsonPrimitive)?.intOrNull

private fun JsonObject.boolVal(key: String): Boolean? =
    (this[key] as? JsonPrimitive)?.booleanOrNull

/**
 * 解析网关 `/botmode/api/system` 或 `/api/system` 返回的 JSON 文本。
 * 兼容以下两种响应格式：
 * 1. DSH Host 代理封装：`{ "ok": true, "system": { "available": true, "hostname": ..., "cpu": {...}, "memory": {...}, "disk": {...}, "uptime": {...} } }`
 * 2. BotScreen 网关直出：`{ "ok": true, "source": "gateway", "hostname": ..., "cpu": {...}, "memory": {...}, "disk": {...}, "uptime": {...} }`
 */
internal fun parseGatewaySystemStats(rawJson: String): Result<DeviceSystemStats> = runCatching {
    if (rawJson.isBlank()) throw IllegalStateException("网关返回空响应")
    val root = GatewayStatsJson.parseToJsonElement(rawJson).jsonObject
    parseGatewaySystemStats(root).getOrThrow()
}

internal fun parseGatewaySystemStats(root: JsonObject): Result<DeviceSystemStats> = runCatching {
    if (root.boolVal("ok") == false) {
        throw IllegalStateException(root.str("error") ?: root.str("detail") ?: "网关系统信息接口返回失败")
    }
    val payload = (root["system"] as? JsonObject) ?: root
    if (payload.boolVal("available") == false || payload.boolVal("ok") == false) {
        throw IllegalStateException(payload.str("error") ?: "网关系统信息暂不可用")
    }

    val cpuObj = payload["cpu"] as? JsonObject
        ?: throw IllegalStateException("网关系统信息缺少 cpu 字段")
    val memObj = payload["memory"] as? JsonObject
        ?: throw IllegalStateException("网关系统信息缺少 memory 字段")
    val diskObj = payload["disk"] as? JsonObject
        ?: throw IllegalStateException("网关系统信息缺少 disk 字段")
    val uptimeObj = payload["uptime"] as? JsonObject
        ?: throw IllegalStateException("网关系统信息缺少 uptime 字段")

    val cpuPercent = (cpuObj.dbl("usage_percent") ?: 0.0).roundToInt().coerceIn(0, 100)
    val cpuCores = (cpuObj.intVal("cores") ?: 1).coerceAtLeast(1)
    val loadAvg1m = (cpuObj["load_avg"] as? JsonObject)?.dbl("1m")

    val memTotalBytes = (
        memObj.lng("total_bytes")
            ?: memObj.lng("total_mb")?.let { it * BYTES_PER_MIB }
            ?: memObj.lng("limit_mb")?.let { it * BYTES_PER_MIB }
            ?: 0L
        ).coerceAtLeast(0L)
    val memAvailBytes = (
        memObj.lng("available_bytes")
            ?: memObj.lng("available_mb")?.let { it * BYTES_PER_MIB }
        )?.coerceIn(0L, memTotalBytes)
    val memUsedBytes = (
        memObj.lng("used_bytes")
            ?: memObj.lng("used_mb")?.let { it * BYTES_PER_MIB }
            ?: memAvailBytes?.let { (memTotalBytes - it).coerceAtLeast(0L) }
            ?: 0L
        ).coerceIn(0L, memTotalBytes.coerceAtLeast(0L))
    val memPercent = (
        memObj.dbl("usage_percent")?.roundToInt()
            ?: if (memTotalBytes > 0L) ((memUsedBytes * 100.0) / memTotalBytes).roundToInt() else 0
        ).coerceIn(0, 100)

    val primaryMount = (diskObj["mounts"] as? JsonArray)
        ?.mapNotNull { it as? JsonObject }
        ?.firstOrNull { it.boolVal("ok") != false }
    val diskSource = if (diskObj.lng("total_bytes") != null || diskObj.dbl("total_gb") != null) {
        diskObj
    } else {
        primaryMount ?: diskObj
    }
    val diskPath = diskSource.str("path") ?: diskObj.str("path") ?: "/"
    val diskTotalBytes = (
        diskSource.lng("total_bytes")
            ?: diskSource.dbl("total_gb")?.let { (it * BYTES_PER_GIB).toLong() }
            ?: 0L
        ).coerceAtLeast(0L)
    val diskUsedBytes = (
        diskSource.lng("used_bytes")
            ?: diskSource.dbl("used_gb")?.let { (it * BYTES_PER_GIB).toLong() }
            ?: 0L
        ).coerceIn(0L, diskTotalBytes.coerceAtLeast(0L))
    val diskPercent = (
        diskSource.dbl("usage_percent")?.roundToInt()
            ?: if (diskTotalBytes > 0L) ((diskUsedBytes * 100.0) / diskTotalBytes).roundToInt() else 0
        ).coerceIn(0, 100)

    val uptimeSeconds = (uptimeObj.dbl("seconds") ?: 0.0).coerceAtLeast(0.0)
    val uptimeMs = (uptimeSeconds * 1000.0).toLong().coerceAtLeast(0L)
    val bootTimeIso = uptimeObj.str("boot_time")
    val uptimeFormatted = uptimeObj.str("formatted")

    val hostRaw = payload.str("hostname")
    val hostLabel = hostRaw?.removeSuffix(".local")?.ifBlank { hostRaw }

    DeviceSystemStats(
        cpuPercent = cpuPercent,
        cpuCores = cpuCores,
        loadAvg1m = loadAvg1m,
        memoryPercent = memPercent,
        memoryUsedBytes = memUsedBytes,
        memoryTotalBytes = memTotalBytes,
        diskPercent = diskPercent,
        diskUsedBytes = diskUsedBytes,
        diskTotalBytes = diskTotalBytes,
        diskPath = diskPath,
        uptimeMs = uptimeMs,
        bootTimeIso = bootTimeIso,
        uptimeFormatted = uptimeFormatted,
        hostLabel = hostLabel,
        platform = payload.str("platform"),
        source = payload.str("source") ?: "gateway",
    )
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
        days > 0L -> "$days 天 $hours 小时 $minutes 分"
        hours > 0L -> "$hours 小时 $minutes 分"
        minutes > 0L -> "$minutes 分 $seconds 秒"
        else -> "$seconds 秒"
    }
}

/**
 * 将网关下发的 ISO-8601 `boot_time`（或根据 uptimeMs 推算的开机时刻）格式化为本地时区可读启动时间。
 */
internal fun formatBootTimeLocal(
    bootTimeIso: String?,
    zoneId: ZoneId = ZoneId.systemDefault(),
    compact: Boolean = false,
): String? {
    val raw = bootTimeIso?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val instant = runCatching { OffsetDateTime.parse(raw).toInstant() }
        .recoverCatching { Instant.parse(raw) }
        .getOrNull() ?: return null
    val zdt = instant.atZone(zoneId)
    return if (compact) BootTimeFormatterShort.format(zdt) else BootTimeFormatterFull.format(zdt)
}
