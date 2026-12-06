package com.dsh.remote.island

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * 岛的发布器：节流 / 指纹去重 / 抢占 / 30s 统计刷新。
 * 只做时间策略，内容由 IslandArbiter 决定。
 */
class IslandPublisher(
    private val context: Context,
    private val scope: CoroutineScope,
    private val source: IslandSource,
) {
    private val _snapshot = MutableStateFlow<IslandSnapshot?>(null)
    val snapshot: StateFlow<IslandSnapshot?> = _snapshot

    private val renderer = IslandRenderer(context)
    private var mergeJob: Job? = null
    private var tickerJob: Job? = null
    private var lastFingerprint = ""
    private var lastPendingSignature = ""

    fun start() {
        source.startTracking()
        tickerJob?.cancel()
        tickerJob = scope.launch(Dispatchers.IO) {
            while (true) {
                delay(30_000L)
                publishInternal(force = false, fromTicker = true)
            }
        }
        publishInternal(force = true, fromTicker = false)
    }

    /** App 退出/进程回收：停止计时器与收集，但保留岛通知（前台服务常驻）。 */
    fun detach() {
        mergeJob?.cancel()
        tickerJob?.cancel()
        mergeJob = null
        tickerJob = null
        lastFingerprint = ""
        lastPendingSignature = ""
        _snapshot.value = null
        // 注意：不调用 renderer.clearAll()，岛由前台服务依据持久化 spec 继续显示
    }

    /** 显式断开/关闭：停止计时器并撤销岛通知。 */
    fun stop() {
        mergeJob?.cancel()
        tickerJob?.cancel()
        mergeJob = null
        tickerJob = null
        renderer.clearAll()
        lastFingerprint = ""
        lastPendingSignature = ""
        _snapshot.value = null
    }

    /** 审批/提问、turn 起止：立刻穿透节流。 */
    fun flushNow() {
        publishInternal(force = true, fromTicker = false)
    }

    /** 工具步进 / 计数变化：900ms 合并窗口，取最后一条。 */
    fun scheduleMerge() {
        mergeJob?.cancel()
        mergeJob = scope.launch(Dispatchers.IO) {
            delay(900L)
            publishInternal(force = false, fromTicker = false)
        }
    }

    fun setForeground(foreground: Boolean, activeSid: String, forceRefresh: Boolean = true) {
        source.appForeground = foreground
        source.activeSid = activeSid
        if (forceRefresh) publishInternal(force = true, fromTicker = false)
    }

    fun setActiveSid(sid: String) {
        source.activeSid = sid
        publishInternal(force = false, fromTicker = false)
    }

    /** 连接设备名 / 在线状态变化：立即刷新静止态胶囊。 */
    fun setDevice(name: String, online: Boolean) {
        source.deviceName = name
        source.deviceOnline = online
        publishInternal(force = true, fromTicker = false)
    }

    /** 岛被划掉：记录冷却时间戳（5 分钟），随后静默。 */
    fun onDismissed() {
        source.dismissedAt = System.currentTimeMillis()
        renderer.clearAll()
    }

    private fun publishInternal(force: Boolean, fromTicker: Boolean) {
        val input = source.buildInput()
        val snap = IslandArbiter.reduce(input)

        // 待办签名：审批/提问出现或消失 → 抢占穿透（无论节流）
        val pendingSig = when (val p = snap.panel) {
            is PanelView.Pending -> p.items.joinToString("|") { "${it.kind}:${it.actions.firstOrNull()?.op}:${it.body}" }
            else -> "stats"
        }
        val pendingChanged = pendingSig != lastPendingSignature
        lastPendingSignature = pendingSig

        if (!force && !pendingChanged && snap.fingerprint == lastFingerprint) return
        // ticker 只在今日统计有变化时刷新（fingerprint 已含 stats 文本）
        if (fromTicker && snap.fingerprint == lastFingerprint) return

        val finalSnap = if (snap.fingerprint == lastFingerprint && !pendingChanged) {
            snap.copy(fingerprint = snap.fingerprint + ":r" + (snap.updatedAt / 1000))
        } else snap

        lastFingerprint = finalSnap.fingerprint
        _snapshot.value = finalSnap
        renderer.render(finalSnap)

        // 有待办时主动展开面板（A 档需要白名单；B/C 档展开通知）
        if (pendingChanged && snap.panel is PanelView.Pending && snap.panel.items.isNotEmpty()) {
            renderer.requestPanel()
        }
    }
}
