package com.dsh.remote.localdsh

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * 本机 DSH 后台部署状态中枢。
 *
 * 下载、安装与启动流程由 [LocalDshDeployService] 前台服务承载，不再绑定到弹窗的
 * Composition 生命周期：用户关闭部署页面后任务继续执行，页面重新打开时可直接
 * 订阅同一份状态恢复进度展示，同时由系统通知持续展示下载部署进度。
 */
object LocalDshDeployManager {

    enum class Phase {
        IDLE,
        INSTALLING,
        STARTING,
        SUCCESS,
        FAILED,
        CANCELLED,
    }

    data class State(
        val phase: Phase = Phase.IDLE,
        val generation: Long = 0L,
        val progress: LocalDshInstallProgress? = null,
        val detail: String = "",
        val error: String? = null,
        val meta: LocalDshMeta? = null,
        val endpoint: LocalDshRuntime.Endpoint? = null,
        val logs: List<String> = emptyList(),
    ) {
        val isActive: Boolean
            get() = phase == Phase.INSTALLING || phase == Phase.STARTING
    }

    private const val MAX_LOGS = 150

    private val lock = Any()
    private val recentLogs = ArrayDeque<String>()
    private var generationCounter = 0L

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    /** 启动后台部署；已有部署进行中时复用当前任务并返回 false。 */
    fun start(context: Context): Boolean {
        val app = context.applicationContext
        val generation: Long
        synchronized(lock) {
            if (_state.value.isActive) return false
            generationCounter += 1
            generation = generationCounter
            recentLogs.clear()
            _state.value = State(
                phase = Phase.INSTALLING,
                generation = generation,
                progress = LocalDshInstallProgress(
                    step = LocalDshInstallStep.CHECKING,
                    detail = "正在启动后台部署服务…",
                    fraction = 0f,
                ),
                detail = "正在启动后台部署服务…",
            )
        }
        val started = LocalDshDeployService.start(app, generation)
        if (!started) {
            markFailed(generation, "无法启动后台部署服务")
        }
        return started
    }

    /** 取消当前后台部署（用户主动点击「取消部署」）。 */
    fun cancel(context: Context) {
        LocalDshDeployService.cancel(context.applicationContext)
    }

    internal fun updateProgress(generation: Long, progress: LocalDshInstallProgress) {
        synchronized(lock) {
            val cur = _state.value
            if (cur.generation != generation || cur.phase != Phase.INSTALLING) return
            _state.value = cur.copy(
                progress = progress,
                detail = progress.detail,
            )
        }
    }

    internal fun appendLog(generation: Long, line: String) {
        synchronized(lock) {
            val cur = _state.value
            if (cur.generation != generation) return
            if (recentLogs.size >= MAX_LOGS) recentLogs.removeFirst()
            recentLogs.addLast(line)
            _state.value = cur.copy(logs = recentLogs.toList())
        }
    }

    internal fun markStarting(
        generation: Long,
        meta: LocalDshMeta,
        detail: String = "正在启动本机 DSH 服务…",
    ) {
        synchronized(lock) {
            val cur = _state.value
            if (cur.generation != generation) return
            _state.value = cur.copy(
                phase = Phase.STARTING,
                meta = meta,
                detail = detail,
                progress = LocalDshInstallProgress(
                    step = LocalDshInstallStep.VERIFYING,
                    detail = detail,
                    fraction = 1f,
                ),
            )
        }
    }

    internal fun updateStartingDetail(generation: Long, detail: String) {
        synchronized(lock) {
            val cur = _state.value
            if (cur.generation != generation || cur.phase != Phase.STARTING) return
            _state.value = cur.copy(
                detail = detail,
                progress = LocalDshInstallProgress(
                    step = LocalDshInstallStep.VERIFYING,
                    detail = detail,
                    fraction = 1f,
                ),
            )
        }
    }

    internal fun markSuccess(
        generation: Long,
        meta: LocalDshMeta,
        endpoint: LocalDshRuntime.Endpoint,
    ) {
        synchronized(lock) {
            val cur = _state.value
            if (cur.generation != generation) return
            val detail = "本机 DSH 已就绪（127.0.0.1:${endpoint.port}）"
            _state.value = cur.copy(
                phase = Phase.SUCCESS,
                meta = meta,
                endpoint = endpoint,
                detail = detail,
                progress = LocalDshInstallProgress(
                    step = LocalDshInstallStep.VERIFYING,
                    detail = detail,
                    fraction = 1f,
                ),
            )
        }
    }

    internal fun markFailed(generation: Long, error: String) {
        synchronized(lock) {
            val cur = _state.value
            if (cur.generation != generation) return
            _state.value = cur.copy(
                phase = Phase.FAILED,
                error = error,
                detail = error,
            )
        }
    }

    internal fun markCancelled(generation: Long) {
        synchronized(lock) {
            val cur = _state.value
            if (cur.generation != generation || !cur.isActive) return
            _state.value = cur.copy(
                phase = Phase.CANCELLED,
                detail = "已取消部署",
            )
        }
    }
}
