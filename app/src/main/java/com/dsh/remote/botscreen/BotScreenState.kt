package com.dsh.remote.botscreen

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.io.FileWriter
import java.util.ArrayDeque
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 与桌面版 BotScreen 完全对齐的状态机定义。
 */
enum class BotScreenLifecycleState {
    STOPPED,
    STARTING,
    FROZEN,
    AGENT_ACTIVE,
    HUMAN_TAKEOVER,
    NEED_HUMAN,
}

/**
 * Android 端替代 cgroup v2 freeze 的分级资源释放深度。
 */
enum class FreezeDepth {
    /** L0 活跃：VirtualDisplay + Presentation + WebView 全部在线 */
    NONE,
    /** L1 轻冻：释放 VirtualDisplay / ImageReader 显存，WebView.onPause()，保留页面内存快速唤醒 */
    LIGHT,
    /** L2 深冻：序列化标签/URL/滚动快照后彻底销毁 WebView 与 Presentation，内存 < 1 MB，CPU 0% */
    DEEP,
}

class HumanInControlException(
    val botId: String,
    val state: BotScreenLifecycleState,
    val blocked: String = "input",
    val hint: String = "等待人类点击『交还给 Agent』或超时重试",
) : RuntimeException("Human in control ($state)")

class StaleLeaseException(
    val botId: String,
    val expectedEpoch: Long,
    val currentEpoch: Long,
) : RuntimeException("Lease epoch changed: expected=$expectedEpoch current=$currentEpoch")

class MemoryBlockedException(
    val availableMb: Long,
    val limitMb: Long,
    val minFreeMb: Long,
) : RuntimeException(
    "内存不足，暂不拉起虚拟屏：可用 ${availableMb} MB / 限额 ${limitMb} MB，需要至少 ${minFreeMb} MB。",
)

@Serializable
data class LeaseRecord(
    val bot_id: String,
    val holder: String = "agent",
    val state: String = BotScreenLifecycleState.STOPPED.name,
    val epoch: Long = 1L,
    val since: Double = 0.0,
    val reason: String = "init",
    val pid: Int = 0,
)

/**
 * 单 Bot 控制权租约锁（对齐桌面版 `runtime/lease.json` + epoch + fail-closed 机制）。
 */
class BotScreenLeaseLock(
    val botId: String,
    private val leaseFile: File?,
    private val screenshotFailClosed: Boolean = true,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Volatile var state: BotScreenLifecycleState = BotScreenLifecycleState.STOPPED
        private set

    @Volatile var holder: String = "agent"
        private set

    @Volatile var epoch: Long = 1L
        private set

    @Volatile var reason: String = "init"
        private set

    @Volatile var freezeDepth: FreezeDepth = FreezeDepth.NONE
        private set

    @Volatile var frozenSinceMs: Long = 0L
        private set

    @Volatile var lastAgentAtMs: Long = clockMs()
        private set

    @Volatile var lastHumanAtMs: Long = 0L
        private set

    @Volatile var helpReason: String = ""
        private set

    private val releaseWaiters = mutableListOf<CountDownLatch>()

    init {
        loadFromDiskFailClosed()
    }

    @Synchronized
    private fun loadFromDiskFailClosed() {
        val f = leaseFile ?: return
        if (!f.exists()) return
        try {
            val rec = json.decodeFromString<LeaseRecord>(f.readText())
            epoch = rec.epoch.coerceAtLeast(1L)
            holder = if (rec.holder == "human") "human" else "agent"
            reason = rec.reason
            val parsedState = runCatching { BotScreenLifecycleState.valueOf(rec.state) }
                .getOrDefault(BotScreenLifecycleState.STOPPED)
            // 进程重启后原本运行中的离屏窗口需要重新拉起，仅保留人类接管/求助保护语义
            state = when (parsedState) {
                BotScreenLifecycleState.HUMAN_TAKEOVER -> BotScreenLifecycleState.HUMAN_TAKEOVER
                BotScreenLifecycleState.NEED_HUMAN -> BotScreenLifecycleState.NEED_HUMAN
                else -> BotScreenLifecycleState.STOPPED
            }
        } catch (_e: Exception) {
            // fail-closed：租约文件存在但不可读/损坏时一律当人类持有，保护凭据输入
            holder = "human"
            state = BotScreenLifecycleState.HUMAN_TAKEOVER
            reason = "corrupted_lease_fail_closed"
            epoch += 1L
        }
    }

    @Synchronized
    private fun persistLocked() {
        val f = leaseFile ?: return
        runCatching {
            f.parentFile?.mkdirs()
            val rec = LeaseRecord(
                bot_id = botId,
                holder = holder,
                state = state.name,
                epoch = epoch,
                since = clockMs() / 1000.0,
                reason = reason,
                pid = runCatching { android.os.Process.myPid() }.getOrDefault(0),
            )
            val tmp = File(f.parentFile, "${f.name}.tmp")
            tmp.writeText(json.encodeToString(rec))
            if (!tmp.renameTo(f)) {
                f.writeText(json.encodeToString(rec))
                tmp.delete()
            }
        }
    }

    @Synchronized
    fun transition(
        nextState: BotScreenLifecycleState,
        nextHolder: String = if (nextState == BotScreenLifecycleState.HUMAN_TAKEOVER) "human" else "agent",
        why: String = "",
        depth: FreezeDepth = if (nextState == BotScreenLifecycleState.FROZEN) FreezeDepth.LIGHT else FreezeDepth.NONE,
    ) {
        val prevState = state
        val prevHolder = holder
        state = nextState
        holder = nextHolder
        reason = why.ifBlank { nextState.name.lowercase() }
        freezeDepth = depth
        val now = clockMs()
        if (nextState == BotScreenLifecycleState.FROZEN && prevState != BotScreenLifecycleState.FROZEN) {
            frozenSinceMs = now
        } else if (nextState != BotScreenLifecycleState.FROZEN) {
            frozenSinceMs = 0L
        }
        if (nextState == BotScreenLifecycleState.AGENT_ACTIVE) {
            lastAgentAtMs = now
            helpReason = ""
        }
        if (nextState == BotScreenLifecycleState.HUMAN_TAKEOVER) {
            lastHumanAtMs = now
        }
        if (nextState == BotScreenLifecycleState.NEED_HUMAN && why.isNotBlank()) {
            helpReason = why
        }
        if (prevState != nextState || prevHolder != nextHolder) {
            epoch += 1L
            persistLocked()
        }
        if (nextState == BotScreenLifecycleState.AGENT_ACTIVE) {
            releaseWaiters.forEach { it.countDown() }
        }
    }

    @Synchronized
    fun setFreezeDepth(depth: FreezeDepth) {
        freezeDepth = depth
        if (state == BotScreenLifecycleState.FROZEN && frozenSinceMs == 0L) {
            frozenSinceMs = clockMs()
        }
    }

    @Synchronized
    fun touchAgent() {
        lastAgentAtMs = clockMs()
    }

    @Synchronized
    fun touchHuman(reason: String = "human_input") {
        lastHumanAtMs = clockMs()
        if (state != BotScreenLifecycleState.HUMAN_TAKEOVER) {
            transition(BotScreenLifecycleState.HUMAN_TAKEOVER, nextHolder = "human", why = reason)
        }
    }

    @Synchronized
    fun idleDurationMs(nowMs: Long = clockMs()): Long {
        val lastActivity = maxOf(lastAgentAtMs, lastHumanAtMs)
        return (nowMs - lastActivity).coerceAtLeast(0L)
    }

    @Synchronized
    fun frozenDurationMs(nowMs: Long = clockMs()): Long {
        if (state != BotScreenLifecycleState.FROZEN || frozenSinceMs <= 0L) return 0L
        return (nowMs - frozenSinceMs).coerceAtLeast(0L)
    }

    /**
     * 校验 Agent 是否有权执行操作：
     * - `HUMAN_TAKEOVER`：键鼠一律拒绝；`screenshotFailClosed=true` 时连截图一并拒绝；
     * - `NEED_HUMAN`：允许截图（观察人是否处理完），拒绝键鼠。
     */
    @Synchronized
    fun guardAgent(screenshot: Boolean = false) {
        when (state) {
            BotScreenLifecycleState.HUMAN_TAKEOVER -> {
                if (!screenshot || screenshotFailClosed) {
                    throw HumanInControlException(
                        botId = botId,
                        state = state,
                        blocked = if (screenshot) "screenshot" else "input",
                    )
                }
            }
            BotScreenLifecycleState.NEED_HUMAN -> {
                if (!screenshot) {
                    throw HumanInControlException(
                        botId = botId,
                        state = state,
                        blocked = "input",
                        hint = "当前处于求助等待人类处理状态（NEED_HUMAN），等待人类交还控制权",
                    )
                }
            }
            else -> Unit
        }
    }

    @Synchronized
    fun checkExpectedEpoch(expectedEpochHeader: String?) {
        val raw = expectedEpochHeader?.trim().orEmpty()
        if (raw.isEmpty()) return
        val expected = raw.toLongOrNull() ?: return
        if (expected != epoch) {
            throw StaleLeaseException(botId, expected, epoch)
        }
    }

    /** 阻塞等待人类交还控制权（供 `/api/agent/{bot}/wait_release` 使用）。 */
    fun waitForRelease(timeoutMs: Long): Boolean {
        val deadline = clockMs() + timeoutMs.coerceIn(500L, 300_000L)
        val latch = CountDownLatch(1)
        synchronized(this) {
            if (state == BotScreenLifecycleState.AGENT_ACTIVE) return true
            releaseWaiters.add(latch)
        }
        try {
            while (clockMs() < deadline) {
                if (state == BotScreenLifecycleState.AGENT_ACTIVE) return true
                val remain = (deadline - clockMs()).coerceAtMost(500L)
                if (remain <= 0L) break
                runCatching { latch.await(remain, TimeUnit.MILLISECONDS) }
            }
            return state == BotScreenLifecycleState.AGENT_ACTIVE
        } finally {
            synchronized(this) { releaseWaiters.remove(latch) }
        }
    }
}

@Serializable
data class AuditEntry(
    val ts: Double,
    val action: String,
    val state: String,
    val meta: Map<String, String> = emptyMap(),
)

/**
 * 极轻量审计日志（内存环形缓冲 200 条 + 追加落盘 `audit/actions.jsonl`）。
 */
class BotScreenAuditLog(
    private val logFile: File?,
    private val maxInMemory: Int = 200,
) {
    private val json = Json { encodeDefaults = true }
    private val entries = ArrayDeque<AuditEntry>(maxInMemory)

    @Synchronized
    fun record(action: String, state: BotScreenLifecycleState, meta: Map<String, Any?> = emptyMap()) {
        val cleanMeta = meta.entries
            .filter { it.value != null }
            .associate { it.key to it.value.toString().take(200) }
        val entry = AuditEntry(
            ts = System.currentTimeMillis() / 1000.0,
            action = action,
            state = state.name,
            meta = cleanMeta,
        )
        if (entries.size >= maxInMemory) entries.removeFirst()
        entries.addLast(entry)
        val f = logFile ?: return
        runCatching {
            f.parentFile?.mkdirs()
            FileWriter(f, true).use { fw ->
                fw.write(json.encodeToString(entry))
                fw.write("\n")
            }
        }
    }

    @Synchronized
    fun tail(limit: Int = 30): JsonObject {
        val n = limit.coerceIn(1, maxInMemory)
        val slice = entries.toList().takeLast(n)
        return buildJsonObject {
            put("items", buildJsonArray {
                for (item in slice) {
                    add(buildJsonObject {
                        put("ts", item.ts)
                        put("action", item.action)
                        put("state", item.state)
                        put("meta", buildJsonObject {
                            for ((k, v) in item.meta) put(k, v)
                        })
                    })
                }
            })
        }
    }
}

/**
 * L2 深冻结落盘快照：保留 Bot 的标签、当前 URL、滚动位置和终端历史，销毁 WebView 释放全部内存。
 */
@Serializable
data class VirtualScreenSnapshot(
    val activeMode: String = "chrome",
    val activeUrl: String = "about:blank",
    val title: String = "BotScreen",
    val tabs: List<String> = emptyList(),
    val activeTabIndex: Int = 0,
    val scrollX: Int = 0,
    val scrollY: Int = 0,
    val desktopUa: Boolean = true,
    val savedAtMs: Long = 0L,
)
