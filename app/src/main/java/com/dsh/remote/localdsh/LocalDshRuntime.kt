package com.dsh.remote.localdsh

import android.content.Context
import android.util.Log
import com.dsh.remote.botscreen.AndroidBotScreenGateway
import com.dsh.remote.botscreen.BotScreenConfig
import com.dsh.remote.device.AndroidMcpHandler
import com.dsh.remote.device.DeviceControlOverlay
import com.dsh.remote.device.DevicePermissionManager
import com.dsh.remote.device.LocalDeviceBridge
import com.dsh.remote.ssh.RemoteShell
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.io.IOException
import java.io.InputStreamReader
import java.util.ArrayDeque

/**
 * 本机自托管 DSH 进程管理器（单实例进程池）。
 *
 * 职责：
 * - 通过 PRoot 在 App 私有 Linux 环境中启动 `dsh web --host 127.0.0.1 --port <port> --no-open`；
 * - 实时消费进程 stdout/stderr，用 [RemoteShell.findLaunchUrl] 提取端口与一次性启动 token；
 * - 进程已存活时幂等复用，避免重复拉起；
 * - 联动 [LocalDshService] 前台服务保活，并维护最近 200 行脱敏日志供 UI 排障。
 */
object LocalDshRuntime {

    private const val TAG = "LocalDshRuntime"
    private const val MAX_LOG_LINES = 200
    private const val START_TIMEOUT_MS = 90_000L

    data class Endpoint(
        val port: Int,
        val token: String,
        val reused: Boolean = false,
    ) {
        val baseUrl: String get() = "http://127.0.0.1:$port"
        val authority: String get() = "127.0.0.1:$port"
    }

    sealed class RuntimeState {
        data object Stopped : RuntimeState()
        data class Starting(val detail: String) : RuntimeState()
        data class Running(val port: Int) : RuntimeState()
        data class Error(val message: String) : RuntimeState()
    }

    private val mutex = Mutex()
    private val logLock = Any()
    private val recentLogs = ArrayDeque<String>(MAX_LOG_LINES)

    @Volatile
    private var process: Process? = null

    @Volatile
    private var currentEndpoint: Endpoint? = null

    @Volatile
    private var outputThread: Thread? = null

    @Volatile
    private var logWriter: BufferedWriter? = null

    private val _state = MutableStateFlow<RuntimeState>(RuntimeState.Stopped)
    val state: StateFlow<RuntimeState> = _state

    /** 返回当前仍在运行的本机 DSH 端点；进程已退出则返回 null。 */
    fun currentEndpointIfAlive(): Endpoint? {
        val p = process ?: return null
        val ep = currentEndpoint ?: return null
        return if (p.isAlive) ep else null
    }

    fun isRunning(): Boolean = process?.isAlive == true && currentEndpoint != null

    /** 获取脱敏后的最近运行日志行。 */
    fun getRecentLogs(): List<String> = synchronized(logLock) { recentLogs.toList() }

    /**
     * 确保本机 DSH 正在运行并返回其 `127.0.0.1:<port>` 与启动 `token`。
     *
     * @param preferredPort 期望端口（0 表示由内核自动分配；非 0 且已被占用时自动回退为 0）
     * @param forceRestart  为 true 时先优雅停止旧进程再重新拉起
     */
    suspend fun ensureRunning(
        context: Context,
        preferredPort: Int = 0,
        forceRestart: Boolean = false,
        onDetail: (String) -> Unit = {},
    ): Endpoint = withContext(Dispatchers.IO) {
        mutex.withLock {
            val appContext = context.applicationContext
            val paths = LocalDshPaths.from(appContext)
            if (!LocalDshEnvironment.isManagedInstalled(paths)) {
                throw IOException("手机本机尚未安装 DSH，请先执行一键部署")
            }

            if (!forceRestart) {
                val alive = currentEndpointIfAlive()
                if (alive != null && LocalDshEnvironment.isTcpOpen("127.0.0.1", alive.port, timeoutMs = 400)) {
                    onDetail("复用已运行的本机 DSH（127.0.0.1:${alive.port}）")
                    _state.value = RuntimeState.Running(alive.port)
                    markRunning(appContext, alive.port)
                    return@withLock alive.copy(reused = true)
                }
            }

            // 重启过程中先不要撤掉前台服务：否则后台恢复时再 startForegroundService
            // 可能触发 Android 12+ 的后台启动前台服务限制。
            stopLocked(appContext, clearDesired = false, stopService = false)
            LocalDshProot.prepareContainerOverlay(paths)

            val desiredPort = if (preferredPort in 1024..65535 && !LocalDshEnvironment.isTcpOpen("127.0.0.1", preferredPort, 200)) {
                preferredPort
            } else {
                0
            }

            val startMsg = if (desiredPort > 0) "正在启动本机 DSH（端口 $desiredPort）…" else "正在启动本机 DSH 网关…"
            _state.value = RuntimeState.Starting(startMsg)
            onDetail(startMsg)

            synchronized(logLock) {
                recentLogs.clear()
                runCatching { logWriter?.close() }
                logWriter = runCatching { BufferedWriter(FileWriter(paths.webLogFile, false)) }.getOrNull()
            }

            val dshEntry = if (paths.dshBinHostFile.exists()) {
                "/usr/local/bin/dsh"
            } else {
                "/usr/local/lib/node_modules/@deepseek-ai/dsh/lib/bin.js"
            }
            val bridgeEp = runCatching { LocalDeviceBridge.ensureStarted(appContext) }.getOrNull()
            val screenEp = runCatching { AndroidBotScreenGateway.ensureStarted(appContext) }.getOrNull()
            val canMountSdcard = DevicePermissionManager.isAllFilesAccessGranted(appContext)
            val attachAndroidMcp = (bridgeEp != null || screenEp != null) &&
                paths.hasDshMcpClientPlugin() &&
                paths.androidMcpPatchHostFile.isFile
            val bridgeEnv = buildMap {
                put("QUAYBOT_ANDROID_APP", "1")
                if (bridgeEp != null) {
                    put("QUAYBOT_DEVICE_BRIDGE_URL", bridgeEp.baseUrl)
                    put("QUAYBOT_DEVICE_BRIDGE_TOKEN", bridgeEp.token)
                }
                if (screenEp != null) {
                    put("BOTSCREEN_GATEWAY", screenEp.baseUrl)
                    put("BOTSCREEN_ADMIN_TOKEN", screenEp.adminToken)
                    put("BOTSCREEN_AUTO_START", "0")
                    put("BOTSCREEN_PLATFORM", BotScreenConfig.BACKEND_ID)
                }
                if (canMountSdcard) {
                    put("QUAYBOT_SDCARD_MOUNTED", "1")
                }
            }
            val guestCmd = buildList {
                add("/usr/local/bin/node")
                add(dshEntry)
                add("web")
                if (attachAndroidMcp) {
                    add("--patch")
                    add(AndroidMcpHandler.GUEST_PATCH_PATH)
                }
                add("--host")
                add("127.0.0.1")
                add("--port")
                add(desiredPort.toString())
                add("--no-open")
            }
            val pb = LocalDshProot.buildProcess(
                paths = paths,
                commandInGuest = guestCmd,
                workingDirInGuest = "/root/Documents/deepseek-harness/default-workspace",
                extraGuestEnv = bridgeEnv,
                mountSdcard = canMountSdcard,
            )

            appendLog(
                "启动命令: ${guestCmd.drop(1).joinToString(" ")} " +
                    "(AndroidMCP=${if (attachAndroidMcp) "on" else "off"}, " +
                    "BotScreen=${if (screenEp != null) "android-native:${screenEp.port}" else "off"}, " +
                    "sdcard=${if (canMountSdcard) "on" else "off"})",
            )
            val proc = pb.start()
            process = proc

            // 事件驱动即时唤醒：读到启动 URL 行 0ms 放行，消除 200ms 轮询延迟
            val readyDeferred = CompletableDeferred<Endpoint>()
            val readerThread = Thread({
                try {
                    BufferedReader(InputStreamReader(proc.inputStream)).use { reader ->
                        while (true) {
                            val line = reader.readLine() ?: break
                            val redacted = RemoteShell.redactTokens(line)
                            appendLog(redacted)
                            if (!readyDeferred.isCompleted) {
                                parseLaunchEndpoint(line)?.let { ep ->
                                    readyDeferred.complete(ep)
                                }
                            }
                        }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "log reader ended: ${e.message}")
                } finally {
                    val exitedCode = runCatching { proc.waitFor() }.getOrDefault(-1)
                    val wasRunning = currentEndpoint != null
                    if (!readyDeferred.isCompleted) {
                        readyDeferred.completeExceptionally(ProcessExitedEarlyException(exitedCode))
                    }
                    if (process === proc) {
                        currentEndpoint = null
                        _state.value = RuntimeState.Stopped
                        if (wasRunning &&
                            LocalDshPrefs.isDesiredRunning(appContext) &&
                            LocalDshEnvironment.isManagedInstalled(LocalDshPaths.from(appContext))
                        ) {
                            // 运行中的 DSH 子进程意外退出：保持前台服务，自动拉起一次。
                            recoverAfterUnexpectedExit(appContext)
                        } else {
                            LocalDshService.stop(appContext)
                        }
                    }
                }
            }, "local-dsh-log").apply {
                isDaemon = true
                start()
            }
            outputThread = readerThread

            val found = try {
                withTimeoutOrNull(START_TIMEOUT_MS) { readyDeferred.await() }
            } catch (ex: ProcessExitedEarlyException) {
                runCatching { readerThread.join(1_500L) }
                val summary = formatStartupFailureSummary(paths, ex.exitCode, getRecentLogs())
                appendLog("--- 诊断摘要 ---")
                summary.lines().forEach { appendLog(it) }
                _state.value = RuntimeState.Error(summary)
                // 启动阶段失败不保留期望运行标记，避免 START_STICKY 反复拉起损坏的部署。
                LocalDshPrefs.setDesiredRunning(appContext, false)
                LocalDshService.stop(appContext)
                throw IOException(summary)
            }

            if (found != null) {
                currentEndpoint = found
                _state.value = RuntimeState.Running(found.port)
                markRunning(appContext, found.port)
                onDetail("本机 DSH 已就绪（127.0.0.1:${found.port}）")
                return@withLock found
            }

            // 超时清理
            stopLocked(appContext)
            val tail = getRecentLogs().takeLast(20).joinToString("\n")
            val err = "本机 DSH 启动超时（${START_TIMEOUT_MS / 1000}s）${if (tail.isNotBlank()) "\n$tail" else ""}"
            _state.value = RuntimeState.Error(err)
            throw IOException(err)
        }
    }

    /** 停止本机托管的 DSH 进程并关闭前台保活服务。 */
    suspend fun stop(context: Context) = withContext(Dispatchers.IO) {
        mutex.withLock {
            stopLocked(context.applicationContext)
        }
    }

    /**
     * 供生命周期回调（`onTaskRemoved` / `onCleared`）调用的快速停止入口：
     * 立即终止 PRoot/Node 子进程并收起前台服务，不依赖即将取消的 ViewModel 协程作用域。
     */
    fun stopNow(context: Context) {
        stopLocked(context.applicationContext)
    }

    /** 标记用户期望本机 DSH 持续运行，并刷新前台保活服务通知。 */
    private fun markRunning(appContext: Context, port: Int) {
        LocalDshPrefs.setDesiredRunning(appContext, true)
        LocalDshPrefs.setLastPort(appContext, port)
        LocalDshService.startOrUpdate(appContext, port)
    }

    /**
     * DSH 子进程在服务存活期间意外退出时，自动重新拉起一次。
     * 若部署损坏或启动失败，ensureRunning 会清除期望运行标记并停服，不会无限循环。
     */
    private fun recoverAfterUnexpectedExit(appContext: Context) {
        Thread({
            if (!LocalDshPrefs.isDesiredRunning(appContext) || isRunning()) return@Thread
            runCatching {
                runBlocking {
                    ensureRunning(
                        context = appContext,
                        preferredPort = LocalDshPrefs.getLastPort(appContext),
                    )
                }
            }.onFailure {
                LocalDshPrefs.setDesiredRunning(appContext, false)
                LocalDshService.stop(appContext)
            }
        }, "local-dsh-recover").apply {
            isDaemon = true
            start()
        }
    }

    private fun stopLocked(
        appContext: Context,
        clearDesired: Boolean = true,
        stopService: Boolean = true,
    ) {
        if (clearDesired) LocalDshPrefs.setDesiredRunning(appContext, false)
        val p = process
        process = null
        currentEndpoint = null
        if (p != null) {
            // 先尝试收集 PRoot 及其子进程（node / dsh）的 PID，优雅发 SIGTERM，
            // 避免只杀掉 PRoot 父进程后子进程短暂残留耗电。
            val rootPid = extractPid(p)
            val descendants = if (rootPid != null) collectDescendantPids(rootPid) else emptyList()
            descendants.forEach { childPid ->
                runCatching { android.system.Os.kill(childPid, android.system.OsConstants.SIGTERM) }
            }
            runCatching { p.destroy() }
            val waitDeadline = System.currentTimeMillis() + 2_500L
            while (p.isAlive && System.currentTimeMillis() < waitDeadline) {
                runCatching { Thread.sleep(100) }
            }
            descendants.forEach { childPid ->
                runCatching { android.system.Os.kill(childPid, android.system.OsConstants.SIGKILL) }
            }
            if (p.isAlive) {
                runCatching { p.destroyForcibly() }
            }
        }
        outputThread = null
        synchronized(logLock) {
            runCatching { logWriter?.close() }
            logWriter = null
        }
        _state.value = RuntimeState.Stopped
        DeviceControlOverlay.hideOverlay()
        AndroidBotScreenGateway.stop()
        LocalDeviceBridge.stop()
        if (stopService) LocalDshService.stop(appContext)
    }

    private class ProcessExitedEarlyException(val exitCode: Int) : Exception()

    private fun extractPid(proc: Process): Int? = runCatching {
        val field = proc.javaClass.getDeclaredField("pid")
        field.isAccessible = true
        field.getInt(proc)
    }.getOrNull()

    /** 通过 `/proc/<pid>/task/.../children` 或扫描同 UID `/proc` 找出 PRoot 派生出的子进程 PID。 */
    private fun collectDescendantPids(rootPid: Int): List<Int> = runCatching {
        val result = LinkedHashSet<Int>()
        val queue = ArrayDeque<Int>()
        queue.add(rootPid)
        val ppidByPid = HashMap<Int, Int>()
        File("/proc").listFiles()?.forEach { dir ->
            val pid = dir.name.toIntOrNull() ?: return@forEach
            val stat = runCatching { File(dir, "stat").readText() }.getOrNull() ?: return@forEach
            val closeIdx = stat.lastIndexOf(')')
            if (closeIdx <= 0) return@forEach
            val parts = stat.substring(closeIdx + 1).trim().split(' ')
            val ppid = parts.getOrNull(1)?.toIntOrNull() ?: return@forEach
            ppidByPid[pid] = ppid
        }
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            for ((pid, ppid) in ppidByPid) {
                if (ppid == cur && pid != rootPid && result.add(pid)) {
                    queue.add(pid)
                }
            }
        }
        result.toList()
    }.getOrDefault(emptyList())

    private fun appendLog(line: String) {
        synchronized(logLock) {
            if (recentLogs.size >= MAX_LOG_LINES) recentLogs.removeFirst()
            recentLogs.addLast(line)
            runCatching {
                logWriter?.apply {
                    write(line)
                    newLine()
                    flush()
                }
            }
        }
    }

    /** 从 `dsh web` 启动行提取端口与 token（忽略 ANSI 转义码）。 */
    internal fun parseLaunchEndpoint(rawLine: String): Endpoint? {
        val clean = rawLine.replace(ANSI_ESCAPE_REGEX, "")
        val url = RemoteShell.findLaunchUrl(clean) ?: return null
        val port = RemoteShell.portOf(url) ?: return null
        val token = RemoteShell.tokenOf(url) ?: return null
        if (port !in 1..65535 || token.isBlank()) return null
        return Endpoint(port = port, token = token, reused = false)
    }

    /**
     * 构造保留根因的启动失败摘要：
     * `dsh` 抛出 StartupError 时，真正报错的核心插件排在输出**最前面**，
     * 后面跟着几十行受牵连的待启动插件；因此优先截取头部报错段落 + 诊断日志中的关键异常原因。
     */
    internal fun formatStartupFailureSummary(
        paths: LocalDshPaths,
        exitCode: Int,
        allLogs: List<String>,
    ): String {
        val useful = allLogs
            .map { it.replace(ANSI_ESCAPE_REGEX, "").trimEnd() }
            .filter { it.isNotBlank() && !it.startsWith("启动命令:") }

        // 1) 若 DSH 输出了诊断文件路径，尝试提取根因插件报错行
        val diagGuestPath = useful
            .firstOrNull { it.contains("Full diagnostics:") }
            ?.substringAfter("Full diagnostics:")
            ?.trim()
        val diagSnippet = diagGuestPath?.let { extractDiagnosticRootCause(paths, it) }.orEmpty()

        // 2) 优先保留最前面 18 行（包含真正失败的核心插件与异常信息），避免被几十行下游 pending 列表挤掉
        val headLines = useful.take(18)
        val body = buildString {
            append("本机 DSH 启动后意外退出（exit=$exitCode）")
            if (headLines.isNotEmpty()) {
                append("\n")
                append(headLines.joinToString("\n"))
                if (useful.size > headLines.size) {
                    append("\n…（另有 ${useful.size - headLines.size} 行输出，展开实时日志查看）")
                }
            }
            if (diagSnippet.isNotBlank()) {
                append("\n\n[诊断根因]\n")
                append(diagSnippet)
            }
        }
        return RemoteShell.redactTokens(body)
    }

    private fun extractDiagnosticRootCause(paths: LocalDshPaths, guestPath: String): String = runCatching {
        if (!guestPath.startsWith("/")) return ""
        val hostFile = File(paths.rootfsDir, guestPath.removePrefix("/"))
        if (!hostFile.isFile) return ""
        val text = hostFile.readText()
        // 从 startup-*.log 中提取报错堆栈/失败项（限制大小，避免撑爆 UI）
        val lines = text.lines()
        val hits = mutableListOf<String>()
        for ((idx, line) in lines.withIndex()) {
            val trimmed = line.trim()
            if (trimmed.startsWith("Error:") ||
                trimmed.startsWith("TypeError:") ||
                trimmed.startsWith("SyntaxError:") ||
                trimmed.contains("kind: 'failed'") ||
                trimmed.contains("Cannot find module") ||
                trimmed.contains("ERR_MODULE_NOT_FOUND") ||
                trimmed.contains("EACCES") ||
                trimmed.contains("ENOENT") ||
                trimmed.contains("EADDRINUSE") ||
                trimmed.contains("ENOSYS") ||
                trimmed.contains("message:")
            ) {
                val start = (idx - 1).coerceAtLeast(0)
                val end = (idx + 3).coerceAtMost(lines.lastIndex)
                for (j in start..end) {
                    val l = lines[j].trimEnd()
                    if (l.isNotBlank() && l !in hits) hits += l
                }
                if (hits.size >= 16) break
            }
        }
        hits.take(16).joinToString("\n").take(1200)
    }.getOrDefault("")

    private val ANSI_ESCAPE_REGEX = Regex("\u001B\\[[;\\d]*[ -/]*[@-~]")
}
