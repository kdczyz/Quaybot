package com.dsh.remote.gateway

import kotlin.math.max
import kotlin.math.min

/**
 * 流式显示队列 —— 把「到达不均」的 token 变成「显示匀速」。
 *
 * 模型/网关 streaming 是突发的（实测 100~215 帧/秒且抖动大）；直接把每个 chunk 推给 UI
 * 会得到「一顿一顿」的观感。这里对齐 Web 端 rAF 匀速吐字的做法：
 * - 收到 chunk 先入队，**不**直接触发 UI 刷新；
 * - 显示端按固定节拍从队列取出；每一帧取多少由队列长度自适应：
 *   - 队列 > 200：加速追赶（最多 8× 基准速率），避免越积越多、回答结束后还在慢慢吐；
 *   - 队列 < 50：放慢到基准速率，避免来一帧吐一帧的碎片感；
 *   - 50~200：线性插值，整体保持匀速。
 * - 非文本块（block-start/end、工具调用、reasoning、结束帧）不参与匀速化：它们代表状态变化，
 *   立即通过 [drainUrgent] 放行，保证工具轨迹/思考块/结束态不延迟。
 *
 * 纯 Kotlin 无 Android 依赖，便于单测锁定节拍与追赶行为。
 */
internal class StreamDisplayQueue {

    /** 一个待显示的单元：普通文本 delta 或需要立即放行的状态帧。 */
    data class Item(
        val text: String,
        val urgent: Boolean = false,
    )

    private val lock = Any()
    private val queue = java.util.ArrayDeque<Item>()
    /** 已经入队但还没吐出的普通文本字符数（队列长度的工作口径）。 */
    private var pendingChars = 0

    /** 基准速率：每帧吐出的字符数。默认 2 字/帧 × 60fps ≈ 120 字/秒，接近自然阅读速度。 */
    var charsPerFrameBase: Int = 2

    fun enqueue(text: String) {
        if (text.isEmpty()) return
        synchronized(lock) {
            queue.addLast(Item(text))
            pendingChars += text.length
        }
    }

    /** 状态帧：插到队首，下一帧无条件放行，不被积压的文本挡住。 */
    fun enqueueUrgent() {
        synchronized(lock) { queue.addFirst(Item("", urgent = true)) }
    }

    val pending: Int get() = synchronized(lock) { pendingChars }

    val isEmpty: Boolean get() = synchronized(lock) { queue.isEmpty() }

    /**
     * 一个显示帧：返回本帧应显示的文本，以及是否包含紧急状态变化。
     * 调用方（渲染泵）按显示刷新率调用；队列越长吐得越快。
     */
    fun drainFrame(): Frame {
        synchronized(lock) {
            if (queue.isEmpty()) return Frame("", false)
            // 自适应速率：队列积压越多，每帧吐得越多。
            val speed = when {
                pendingChars > 200 -> charsPerFrameBase * 8
                pendingChars > 50 -> charsPerFrameBase + (pendingChars - 50) * (charsPerFrameBase * 7) / 150
                else -> charsPerFrameBase
            }
            val budget = max(1, speed)
            val sb = StringBuilder(budget + 8)
            var urgent = false
            var taken = 0
            while (queue.isNotEmpty() && taken < budget) {
                val head = queue.peekFirst()!!
                if (head.urgent) {
                    queue.pollFirst()
                    urgent = true
                    continue // 紧急帧不消耗字符预算
                }
                val room = budget - taken
                if (head.text.length <= room) {
                    sb.append(head.text)
                    pendingChars -= head.text.length
                    queue.pollFirst()
                    taken += head.text.length
                } else {
                    sb.append(head.text, 0, room)
                    queue.pollFirst()
                    queue.addFirst(Item(head.text.substring(room)))
                    pendingChars -= room
                    taken = budget
                }
            }
            return Frame(sb.toString(), urgent)
        }
    }

    data class Frame(val text: String, val urgent: Boolean)

    /** 清空（切会话/重连时调用，防止上一会话的残留 token 吐到新会话）。 */
    fun clear() {
        synchronized(lock) {
            queue.clear()
            pendingChars = 0
        }
    }

    /**
     * 队列积压的纯函数速率表（单测用）：给定积压字符数，返回本帧吐字速率。
     */
    internal fun speedFor(pendingChars: Int): Int = when {
        pendingChars > 200 -> charsPerFrameBase * 8
        pendingChars > 50 -> charsPerFrameBase + (pendingChars - 50) * (charsPerFrameBase * 7) / 150
        else -> charsPerFrameBase
    }.let { max(1, min(it, charsPerFrameBase * 8)) }
}
