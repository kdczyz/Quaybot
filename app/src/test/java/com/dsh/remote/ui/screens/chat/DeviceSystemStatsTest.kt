package com.dsh.remote.ui.screens.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeviceSystemStatsTest {

    @Test
    fun parsesProcStatAndComputesCpuDeltaPercent() {
        val prev = parseProcStatCpu("cpu  1000 100 300 8000 200 10 20 0 0 0")
        val curr = parseProcStatCpu("cpu  1250 100 450 8200 200 10 20 0 0 0")
        checkNotNull(prev)
        checkNotNull(curr)
        // totalDelta = (1250-1000) + (450-300) + (8200-8000) = 250 + 150 + 200 = 600
        // idleDelta = 200 -> busy = 400 -> 400 / 600 = 67%
        assertEquals(67, computeProcStatPercent(prev, curr))
        assertNull(computeProcStatPercent(curr, curr))
        assertNull(parseProcStatCpu("intr 123 456"))
    }

    @Test
    fun parsesProcLoadAvgWithCoreCount() {
        assertEquals(50, parseProcLoadAvg("2.00 1.50 1.00 1/256 9999", coreCount = 4))
        assertEquals(100, parseProcLoadAvg("8.00 4.00 2.00 4/256 9999", coreCount = 4))
        assertNull(parseProcLoadAvg("invalid", coreCount = 4))
    }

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
        assertEquals("3 小时 15 分 8 秒", formatUptimeDuration(((3 * 3600) + (15 * 60) + 8) * 1000L))
        assertEquals("2 天 1 小时 0 分 30 秒", formatUptimeDuration(((2 * 86400) + 3600 + 30) * 1000L))
    }

    @Test
    fun parsesLinuxRemoteHostStatsWithDelta() {
        val output = """
            OS=Linux
            HOST=prod-node-01
            CORES=8
            STAT0=cpu  1000 100 300 8000 200 10 20 0 0 0
            STAT=cpu  1250 100 450 8200 200 10 20 0 0 0
            MEM_MemTotal=16777216
            MEM_MemAvailable=4194304
            DISK=/dev/sda1 104857600 52428800 47185920 53% /
            UPTIME=90061.5
        """.trimIndent()
        val parsed = parseRemoteHostStats(output, prevProcStat = null)
        checkNotNull(parsed)
        val s = parsed.stats
        assertEquals(true, s.isRemoteHost)
        assertEquals("prod-node-01", s.hostLabel)
        assertEquals(8, s.cpuCores)
        assertEquals(67, s.cpuPercent)
        assertEquals(75, s.memoryPercent)
        assertEquals(53, s.diskPercent)
        assertEquals(90_061_500L, s.uptimeMs)
    }

    @Test
    fun parsesDarwinRemoteHostStats() {
        val output = """
            OS=Darwin
            HOST=1412deMacBook-Air.local
            CORES=8
            MEMTOTAL=8589934592
            BOOTTIME={ sec = 1794642173, usec = 429210 } Sat Nov 14 15:42:53 2026
            NOW=1794941811
            DISK=/dev/disk3s1   482797652 250065544 185210088    58%    /System/Volumes/Data
            MACCPU=CPU usage: 15.0% user, 17.50% sys, 67.50% idle
            PAGESIZE=16384
            VM_Pages_wired_down=134739
            VM_Anonymous_pages=103135
            VM_Pages_occupied_by_compressor=192229
        """.trimIndent()
        val parsed = parseRemoteHostStats(output, prevProcStat = null)
        checkNotNull(parsed)
        val s = parsed.stats
        assertEquals(true, s.isRemoteHost)
        assertEquals("1412deMacBook-Air", s.hostLabel)
        assertEquals(8, s.cpuCores)
        assertEquals(33, s.cpuPercent)
        assertEquals(82, s.memoryPercent)
        assertEquals(58, s.diskPercent)
        assertEquals((1794941811L - 1794642173L) * 1000L, s.uptimeMs)
    }
}
