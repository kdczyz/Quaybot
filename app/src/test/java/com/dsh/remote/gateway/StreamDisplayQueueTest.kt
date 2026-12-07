package com.dsh.remote.gateway

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 匀速吐字队列：接收不均 → 显示匀速，积压自动追赶。 */
class StreamDisplayQueueTest {

    @Test
    fun baseRateDrainsTwoCharsPerFrame() {
        val q = StreamDisplayQueue().apply { enqueue("你好世界abcdef") } // 10 字
        assertEquals(2, q.drainFrame().text.length) // "你好"
        assertEquals(2, q.drainFrame().text.length) // "世界"
        assertEquals(2, q.drainFrame().text.length)
        assertEquals(2, q.drainFrame().text.length)
        assertEquals(2, q.drainFrame().text.length)
        assertTrue(q.isEmpty)
    }

    @Test
    fun backlogSpeedsUpToCatchUp() {
        val q = StreamDisplayQueue().apply { enqueue("x".repeat(1000)) }
        // >200 积压 → 8× 基准（默认 2/帧）= 16 字/帧
        assertEquals(16, q.drainFrame().text.length)
        assertEquals(16, q.speedFor(1000))
        // 队列降到 50 以下 → 回落到基准 2
        assertEquals(2, q.speedFor(49))
    }

    @Test
    fun urgentFramePassesRegardlessOfBacklog() {
        val q = StreamDisplayQueue().apply {
            enqueue("x".repeat(300))
            enqueueUrgent()
        }
        val frame = q.drainFrame()
        assertTrue(frame.urgent)
        assertTrue(frame.text.isNotEmpty())
    }

    @Test
    fun clearDropsEverything() {
        val q = StreamDisplayQueue().apply {
            enqueue("abc")
            enqueueUrgent()
        }
        q.clear()
        assertTrue(q.isEmpty)
        assertEquals("", q.drainFrame().text)
    }
}
