package com.dsh.remote.ui.screens.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

class DeviceSystemStatsTest {

    @Test
    fun formatsBytesCompactly() {
        assertEquals("512B", formatBytesCompact(512L))
        assertEquals("4K", formatBytesCompact(4096L))
        assertEquals("256M", formatBytesCompact(256L * 1024L * 1024L))
        assertEquals("7.8G", formatBytesCompact((7.8 * 1024.0 * 1024.0 * 1024.0).toLong()))
    }

    @Test
    fun formatsUptimeDurationAcrossRanges() {
        assertEquals("45 秒", formatUptimeDuration(45_000L))
        assertEquals("12 分 5 秒", formatUptimeDuration((12 * 60 + 5) * 1000L))
        assertEquals("3 小时 15 分", formatUptimeDuration(((3 * 3600) + (15 * 60) + 8) * 1000L))
        assertEquals("2 天 1 小时 0 分", formatUptimeDuration(((2 * 86400) + 3600 + 30) * 1000L))
    }

    @Test
    fun parsesDshHostWrappedGatewaySystemInfo() {
        val raw = """
            {
              "ok": true,
              "system": {
                "available": true,
                "source": "gateway",
                "hostname": "arm.local",
                "platform": "Linux-7.0.0-aarch64",
                "cpu": {
                  "usage_percent": 29.4,
                  "cores": 4,
                  "load_avg": { "1m": 1.57, "5m": 0.79, "15m": 0.57 }
                },
                "memory": {
                  "total_bytes": 25137250304,
                  "used_bytes": 9287507968,
                  "available_bytes": 15849742336,
                  "usage_percent": 36.9
                },
                "disk": {
                  "path": "/",
                  "total_bytes": 154894188544,
                  "used_bytes": 96255504384,
                  "usage_percent": 62.1
                },
                "uptime": {
                  "seconds": 3115068,
                  "formatted": "36天 1小时 17分",
                  "boot_time": "2026-10-22T09:16:38.305988+00:00"
                }
              }
            }
        """.trimIndent()
        val stats = parseGatewaySystemStats(raw).getOrThrow()
        assertEquals("arm", stats.hostLabel)
        assertEquals(29, stats.cpuPercent)
        assertEquals(4, stats.cpuCores)
        assertEquals(1.57, stats.loadAvg1m ?: 0.0, 0.001)
        assertEquals(37, stats.memoryPercent)
        assertEquals(9287507968L, stats.memoryUsedBytes)
        assertEquals(25137250304L, stats.memoryTotalBytes)
        assertEquals(62, stats.diskPercent)
        assertEquals("/", stats.diskPath)
        assertEquals(3_115_068_000L, stats.uptimeMs)
        assertEquals("36天 1小时 17分", stats.uptimeFormatted)
        assertEquals("2026-10-22 17:16", formatBootTimeLocal(stats.bootTimeIso, ZoneOffset.ofHours(8), compact = false))
        assertEquals("10-22 17:16", formatBootTimeLocal(stats.bootTimeIso, ZoneOffset.ofHours(8), compact = true))
    }

    @Test
    fun parsesDirectBotscreenGatewaySystemInfo() {
        val raw = """
            {
              "ok": true,
              "source": "gateway",
              "hostname": "prod-node-01",
              "cpu": { "usage_percent": 66.6, "cores": 8 },
              "memory": { "total_mb": 16384, "used_mb": 12288 },
              "disk": {
                "mounts": [
                  { "path": "/data", "total_gb": 100.0, "used_gb": 53.0, "usage_percent": 53.0, "ok": true }
                ]
              },
              "uptime": { "seconds": 90061, "boot_time": "2026-11-26T00:00:00Z" }
            }
        """.trimIndent()
        val stats = parseGatewaySystemStats(raw).getOrThrow()
        assertEquals("prod-node-01", stats.hostLabel)
        assertEquals(67, stats.cpuPercent)
        assertEquals(8, stats.cpuCores)
        assertEquals(75, stats.memoryPercent)
        assertEquals(53, stats.diskPercent)
        assertEquals("/data", stats.diskPath)
        assertEquals(90_061_000L, stats.uptimeMs)
        assertEquals("2026-11-26 00:00", formatBootTimeLocal(stats.bootTimeIso, ZoneOffset.UTC))
    }

    @Test
    fun rejectsUnavailableGatewaySystemPayload() {
        val raw = """{"ok":true,"system":{"available":false,"error":"BotScreen 网关离线"}}"""
        val res = parseGatewaySystemStats(raw)
        assertTrue(res.isFailure)
        assertTrue(res.exceptionOrNull()?.message.orEmpty().contains("离线"))
        assertNull(formatBootTimeLocal("not-a-timestamp"))
    }
}
