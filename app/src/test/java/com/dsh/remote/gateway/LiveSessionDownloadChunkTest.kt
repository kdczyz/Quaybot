package com.dsh.remote.gateway

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveSessionDownloadChunkTest {

    @Test
    fun `empty file produces no ranges`() {
        assertTrue(LiveSession.downloadChunkRanges(0L).isEmpty())
        assertTrue(LiveSession.downloadChunkRanges(-1L).isEmpty())
    }

    @Test
    fun `small file is a single range`() {
        assertEquals(
            listOf(0L to 123L),
            LiveSession.downloadChunkRanges(123L),
        )
    }

    @Test
    fun `apk sized file tiles into 1 MiB ranges with a short tail`() {
        val total = 37_967_222L
        val ranges = LiveSession.downloadChunkRanges(total)
        assertEquals(37, ranges.size)
        var expectedOffset = 0L
        for ((offset, length) in ranges) {
            assertEquals(expectedOffset, offset)
            assertTrue(length in 1L..LiveSession.DOWNLOAD_CHUNK_BYTES)
            expectedOffset += length
        }
        assertEquals(total, expectedOffset)
        assertEquals(218_486L, ranges.last().second)
    }
}
