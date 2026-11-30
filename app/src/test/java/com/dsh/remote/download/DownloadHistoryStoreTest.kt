package com.dsh.remote.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 下载完成态跨会话 / 跨页面重建恢复的回归测试。 */
class DownloadHistoryStoreTest {

    @Test
    fun `已保存任务经过历史编码恢复后仍可打开`() {
        val saved = SavedDownload(
            location = "下载/QuayBot 调试.apk",
            uriString = "content://media/external/downloads/42",
            fileName = "QuayBot 调试.apk",
            mimeType = "application/vnd.android.package-archive",
            sizeBytes = 26_602_158L,
        )
        val original = DownloadTaskState(
            key = presentedDownloadKey("/workspace/dist/QuayBot 调试.apk"),
            fileName = saved.fileName,
            phase = DownloadPhase.DONE,
            bytesReceived = saved.sizeBytes,
            bytesTotal = saved.sizeBytes,
            saved = saved,
            startedAt = 1_764_000_000_000L,
        )

        val restored = DownloadHistoryCodec.decode(
            DownloadHistoryCodec.encode(mapOf(original.key to original)),
        )

        assertEquals(mapOf(original.key to original), restored)
        assertTrue(restored.getValue(original.key).isFinished)
        assertEquals(saved.uriString, restored.getValue(original.key).saved?.uriString)
    }

    @Test
    fun `历史只恢复已完成任务并容忍损坏数据`() {
        val running = DownloadTaskState(key = "presented:/running", fileName = "running.bin")
        val failed = running.copy(key = "presented:/failed", phase = DownloadPhase.FAILED, error = "network")

        assertTrue(DownloadHistoryCodec.encode(mapOf(running.key to running, failed.key to failed)).isEmpty())
        assertTrue(DownloadHistoryCodec.decode("").isEmpty())
        assertTrue(DownloadHistoryCodec.decode("not-json").isEmpty())
    }
}
