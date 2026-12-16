package com.dsh.remote.botscreen

import android.content.ComponentCallbacks2
import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.WebView
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Android 原生 Bot 虚拟屏管理器（统筹全部 Bot 的离屏实例、租约、L1/L2 冻结、LRU 并发门禁、
 * `onTrimMemory` 紧急释放与本机直通快路径订阅）。
 */
class AndroidBotScreenManager(
    private val context: Context?,
    private val dataRoot: File,
    val config: BotScreenConfig = BotScreenConfig(),
    private val surfaceFactory: (botId: String, downloadsDir: File) -> ScreenBackendSurface = { botId, downloadsDir ->
        ChromiumBotBrowserSurface(
            context = requireNotNull(context) { "Android Context is required for ChromiumBotBrowserSurface" },
            botId = botId,
            width = config.width,
            height = config.height,
            densityDpi = config.densityDpi,
            downloadsDir = downloadsDir,
        )
    },
    private val memoryProvider: () -> AndroidSystemMetrics.MemorySnapshot = {
        if (context != null) {
            AndroidSystemMetrics.readMemory(context)
        } else {
            AndroidSystemMetrics.MemorySnapshot(
                totalBytes = 8L * 1024 * 1024 * 1024,
                availableBytes = 4L * 1024 * 1024 * 1024,
                usedBytes = 4L * 1024 * 1024 * 1024,
                lowMemory = false,
                thresholdBytes = 256L * 1024 * 1024,
            )
        }
    },
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val enableWebViewGlobalTimerControl: Boolean = (context != null),
) {
    companion object {
        private const val TAG = "AndroidBotScreenMgr"
        private val SAFE_BOT_ID_REGEX = Regex("[^A-Za-z0-9._-]")
    }

    /** 进程内直通帧回调：QuayBot 本机侧栏可直接消费 Bitmap，跳过回环 WebP 编解码。 */
    fun interface DirectFrameListener {
        fun onBitmap(bitmap: Bitmap, width: Int, height: Int, state: BotScreenLifecycleState)
    }

    /** 远程 / WS 增量流订阅者。 */
    class TileSubscriber(
        val format: String,
        val onPacket: (Dsh1TileEncoder.EncodedPacket) -> Unit,
    ) {
        @Volatile var needsKeyframe: Boolean = true
    }

    data class PreviewResult(
        val bytes: ByteArray,
        val mime: String,
        val etag: String,
        val width: Int,
        val height: Int,
        val frozen: Boolean,
    )

    data class WakeResult(
        val resumedFromLongFreeze: Boolean,
        val state: BotScreenLifecycleState,
    )

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val workers = ConcurrentHashMap<String, BotWorker>()
    private val humanTokens = ConcurrentHashMap<String, String>() // token -> botId
    private val globalTimersPaused = AtomicBoolean(false)

    @Volatile var frameRate: Int = BotScreenConfig.DEFAULT_FRAME_RATE
        private set

    @Volatile var qualityMode: String = BotScreenConfig.DEFAULT_QUALITY_MODE
        private set

    @Volatile var systemConfigDiskPaths: List<String> = listOf("/data")
    @Volatile var systemConfigStreamIntervalSec: Double = 2.0

    private val reaperExecutor: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "botscreen-reaper").apply { isDaemon = true }
    }

    init {
        dataRoot.mkdirs()
        reaperExecutor.scheduleWithFixedDelay({
            runCatching { sweepIdleScreens() }
        }, 10L, 10L, TimeUnit.SECONDS)
    }

    fun updateRuntimeSettings(newFrameRate: Int? = null, newQualityMode: String? = null) {
        if (newFrameRate != null) frameRate = BotScreenConfig.normalizeFrameRate(newFrameRate)
        if (newQualityMode != null) qualityMode = BotScreenConfig.normalizeQualityMode(newQualityMode)
    }

    fun systemConfigJson(): JsonObject = buildJsonObject {
        put("enabled", true)
        put("disk_paths", buildJsonArray { systemConfigDiskPaths.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } })
        put("stream_interval_sec", systemConfigStreamIntervalSec)
        put("frame_rate", frameRate)
        put("quality_mode", qualityMode)
        put("push_url", "")
        put("push_interval_sec", 0)
        put("has_push_token", false)
    }

    fun collectHostSystemJson(diskPaths: List<String>? = null): JsonObject {
        val ctx = context
        return if (ctx != null) {
            AndroidSystemMetrics.collectJson(
                context = ctx,
                config = config,
                diskPaths = diskPaths ?: systemConfigDiskPaths,
                systemConfig = systemConfigJson(),
            )
        } else {
            val mem = memoryProvider()
            buildJsonObject {
                put("ok", true)
                put("available", true)
                put("degraded", false)
                put("source", "gateway")
                put("backend", BotScreenConfig.BACKEND_ID)
                put("hostname", "Android-Test")
                put("os", "Android")
                put("arch", "arm64-v8a")
                put("platform", "android-arm64-v8a")
                put("cgroup", false)
                put("available_mb", mem.availableMb)
                put("limit_mb", mem.totalMb)
                put("min_free_mb", config.minFreeMemoryMb)
                put("cpu", buildJsonObject { put("usage_percent", 5.0); put("cores", 8) })
                put("memory", buildJsonObject {
                    put("total_mb", mem.totalMb)
                    put("used_mb", mem.usedMb)
                    put("available_mb", mem.availableMb)
                    put("usage_percent", mem.usagePercent)
                })
                put("disk", buildJsonObject {
                    put("path", "/data")
                    put("total_gb", 128.0)
                    put("used_gb", 40.0)
                    put("free_gb", 88.0)
                    put("usage_percent", 31.3)
                })
                put("uptime", buildJsonObject { put("seconds", 3600); put("formatted", "1小时 0分") })
                put("config", systemConfigJson())
            }
        }
    }

    fun ensure(botId: String, autoStart: Boolean = false): BotWorker {
        val safeId = sanitizeBotId(botId)
        val worker = workers.computeIfAbsent(safeId) { id ->
            val botDir = File(dataRoot, id).apply { mkdirs() }
            BotWorker(id, botDir)
        }
        if (autoStart && worker.lock.state == BotScreenLifecycleState.STOPPED) {
            start(safeId, null)
        }
        return worker
    }

    fun get(botId: String): BotWorker? = workers[sanitizeBotId(botId)]

    fun listScreensJson(): JsonObject = buildJsonObject {
        put("backend", BotScreenConfig.BACKEND_ID)
        put("screens", buildJsonArray {
            for (w in workers.values.sortedBy { it.botId }) {
                add(w.statusJson())
            }
        })
        put("host", collectHostSystemJson())
    }

    fun start(botId: String, initialUrl: String? = null): JsonObject {
        val worker = ensure(botId)
        synchronized(worker.opLock) {
            enforceMemoryAndConcurrencyBudget(excludeBotId = worker.botId)
            resumeGlobalWebViewTimersIfNeeded()
            worker.startLocked(initialUrl)
        }
        return worker.statusJson()
    }

    fun stop(botId: String): JsonObject {
        val worker = ensure(botId)
        synchronized(worker.opLock) {
            worker.stopLocked()
        }
        maybePauseGlobalWebViewTimers()
        return worker.statusJson()
    }

    fun freeze(botId: String, deep: Boolean = false): JsonObject {
        val worker = ensure(botId)
        synchronized(worker.opLock) {
            worker.freezeLocked(deep = deep, reason = "manual_freeze")
        }
        maybePauseGlobalWebViewTimers()
        return worker.statusJson()
    }

    fun thaw(botId: String): JsonObject {
        val worker = ensure(botId)
        synchronized(worker.opLock) {
            ensureAwakeLocked(worker)
        }
        return worker.statusJson()
    }

    fun takeover(botId: String, reason: String = "human"): JsonObject {
        val worker = ensure(botId)
        synchronized(worker.opLock) {
            ensureAwakeLocked(worker)
            worker.lock.transition(BotScreenLifecycleState.HUMAN_TAKEOVER, nextHolder = "human", why = reason)
        }
        val token = generateRandomHex(16)
        humanTokens[token] = worker.botId
        worker.audit.record("takeover", worker.lock.state, mapOf("reason" to reason))
        return buildJsonObject {
            put("bot_id", worker.botId)
            put("state", worker.lock.state.name)
            put("epoch", worker.lock.epoch)
            put("token", token)
            put("stream_url", "/api/screens/${worker.botId}/stream?bin=1&fmt=webp")
            put("ws_stream_url", "/ws/screens/${worker.botId}/stream?token=$token&bin=1&fmt=webp")
        }
    }

    fun release(botId: String): JsonObject {
        val worker = ensure(botId)
        synchronized(worker.opLock) {
            worker.lock.transition(BotScreenLifecycleState.AGENT_ACTIVE, nextHolder = "agent", why = "human_release")
        }
        worker.audit.record("release", worker.lock.state)
        return worker.statusJson()
    }

    fun brake(botId: String): JsonObject {
        val worker = ensure(botId)
        synchronized(worker.opLock) {
            worker.stopLocked()
            worker.rotateAgentToken()
        }
        humanTokens.entries.removeIf { it.value == worker.botId }
        worker.audit.record("brake", worker.lock.state, mapOf("by" to "human"))
        maybePauseGlobalWebViewTimers()
        return buildJsonObject {
            put("bot_id", worker.botId)
            put("state", worker.lock.state.name)
            put("token_rotated", true)
        }
    }

    fun brakeAll(): JsonObject {
        val ids = workers.keys.toList()
        for (id in ids) {
            runCatching { brake(id) }
        }
        humanTokens.clear()
        return buildJsonObject {
            put("ok", true)
            put("stopped", ids.size)
        }
    }

    fun purge(botId: String): JsonObject {
        val safeId = sanitizeBotId(botId)
        val worker = workers.remove(safeId)
        if (worker != null) {
            synchronized(worker.opLock) {
                worker.stopLocked()
            }
            worker.botDir.deleteRecursively()
        }
        humanTokens.entries.removeIf { it.value == safeId }
        maybePauseGlobalWebViewTimers()
        return buildJsonObject { put("deleted", safeId) }
    }

    fun checkHumanToken(botId: String, token: String?): Boolean {
        if (token.isNullOrBlank()) return false
        return humanTokens[token] == sanitizeBotId(botId)
    }

    fun verifyAgentToken(botId: String, token: String?): BotWorker? {
        val worker = ensure(botId)
        if (token.isNullOrBlank() || token != worker.agentToken) return null
        return worker
    }

    /** 响应 Android 系统内存压力回调：立即深度冻结所有无观看者的虚拟屏，避免 LMKD 杀 PRoot。 */
    @Suppress("DEPRECATION")
    fun onTrimMemory(level: Int) {
        if (level < ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE) return
        runCatching { Log.i(TAG, "onTrimMemory(level=$level): deep-freezing idle virtual screens") }
        val aggressive = level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW
        for (w in workers.values) {
            synchronized(w.opLock) {
                if (w.viewerCount() == 0 && w.lock.state != BotScreenLifecycleState.STOPPED) {
                    if (aggressive || w.lock.state == BotScreenLifecycleState.FROZEN) {
                        w.freezeLocked(deep = true, reason = "trim_memory_$level")
                    }
                }
            }
        }
        maybePauseGlobalWebViewTimers()
    }

    fun shutdown() {
        runCatching { reaperExecutor.shutdownNow() }
        for (w in workers.values) {
            runCatching {
                synchronized(w.opLock) { w.stopLocked() }
            }
        }
        workers.clear()
        humanTokens.clear()
    }

    /** 定时扫描闲置屏：45s L1 轻冻结（释放显存）、180s L2 深冻结（销毁 WebView）。 */
    fun sweepIdleScreens(nowMs: Long = clockMs()) {
        for (w in workers.values) {
            synchronized(w.opLock) {
                if (w.viewerCount() > 0) return@synchronized
                val st = w.lock.state
                if (st == BotScreenLifecycleState.STOPPED) return@synchronized
                val idleMs = w.lock.idleDurationMs(nowMs)
                if (st == BotScreenLifecycleState.FROZEN) {
                    if (w.lock.freezeDepth == FreezeDepth.LIGHT && idleMs >= config.deepFreezeIdleMs) {
                        w.freezeLocked(deep = true, reason = "idle_deep")
                    }
                } else if (st == BotScreenLifecycleState.AGENT_ACTIVE || st == BotScreenLifecycleState.HUMAN_TAKEOVER) {
                    if (idleMs >= config.deepFreezeIdleMs) {
                        w.freezeLocked(deep = true, reason = "idle_deep")
                    } else if (idleMs >= config.lightFreezeIdleMs) {
                        w.freezeLocked(deep = false, reason = "idle_light")
                    }
                }
            }
        }
        maybePauseGlobalWebViewTimers()
    }

    /** 检查可用内存门禁 + LRU 并发上限：超限时自动深冻结最久未活跃的屏。 */
    private fun enforceMemoryAndConcurrencyBudget(excludeBotId: String) {
        val mem = memoryProvider()
        val maxActive = config.maxActiveScreensOverride
            ?: BotScreenConfig.recommendedMaxActiveScreens(mem.totalMb)

        // 先对超出并发上限的活跃屏执行 LRU L2 深冻结（不报错、无感省内存）
        val activeOthers = workers.values
            .filter { it.botId != excludeBotId && it.isUsingActiveSurface() }
            .sortedBy { it.lock.idleDurationMs() }
            .reversed() // 最久未活跃的排前面

        var activeCount = activeOthers.size
        for (victim in activeOthers) {
            if (activeCount < maxActive) break
            if (victim.viewerCount() > 0) continue
            synchronized(victim.opLock) {
                if (victim.isUsingActiveSurface() && victim.viewerCount() == 0) {
                    runCatching { Log.i(TAG, "LRU deep-freezing ${victim.botId} to stay within maxActive=$maxActive") }
                    victim.freezeLocked(deep = true, reason = "lru_evict")
                    activeCount -= 1
                }
            }
        }

        // 最终硬门禁：可用内存仍低于阈值且处于系统 lowMemory 时拒绝拉起，保护 PRoot DSH 进程
        val afterMem = memoryProvider()
        if (config.minFreeMemoryMb > 0L &&
            afterMem.totalMb > 0L &&
            (afterMem.lowMemory || afterMem.availableMb < config.minFreeMemoryMb)
        ) {
            throw MemoryBlockedException(
                availableMb = afterMem.availableMb,
                limitMb = afterMem.totalMb,
                minFreeMb = config.minFreeMemoryMb,
            )
        }
    }

    fun ensureAwake(worker: BotWorker): WakeResult = synchronized(worker.opLock) {
        ensureAwakeLocked(worker)
    }

    private fun ensureAwakeLocked(worker: BotWorker): WakeResult {
        val wasFrozenMs = worker.lock.frozenDurationMs()
        val longFreeze = wasFrozenMs >= config.longFreezeThresholdMs
        when (worker.lock.state) {
            BotScreenLifecycleState.STOPPED -> {
                enforceMemoryAndConcurrencyBudget(excludeBotId = worker.botId)
                resumeGlobalWebViewTimersIfNeeded()
                worker.startLocked(null)
            }
            BotScreenLifecycleState.FROZEN -> {
                enforceMemoryAndConcurrencyBudget(excludeBotId = worker.botId)
                resumeGlobalWebViewTimersIfNeeded()
                worker.thawLocked()
            }
            else -> {
                if (!worker.surfaceAlive()) {
                    enforceMemoryAndConcurrencyBudget(excludeBotId = worker.botId)
                    resumeGlobalWebViewTimersIfNeeded()
                    worker.startLocked(null)
                }
            }
        }
        return WakeResult(resumedFromLongFreeze = longFreeze, state = worker.lock.state)
    }

    private fun resumeGlobalWebViewTimersIfNeeded() {
        if (!enableWebViewGlobalTimerControl) return
        if (globalTimersPaused.compareAndSet(true, false)) {
            Handler(Looper.getMainLooper()).post {
                runCatching { WebView(context!!).resumeTimers() }
            }
        }
    }

    private fun maybePauseGlobalWebViewTimers() {
        if (!enableWebViewGlobalTimerControl) return
        val anyActive = workers.values.any { it.isUsingActiveSurface() }
        if (!anyActive && globalTimersPaused.compareAndSet(false, true)) {
            Handler(Looper.getMainLooper()).post {
                runCatching { WebView(context!!).pauseTimers() }
            }
        }
    }

    private fun sanitizeBotId(raw: String): String =
        raw.trim().replace(SAFE_BOT_ID_REGEX, "_").ifBlank { "bot_default" }.take(64)

    private fun generateRandomHex(numBytes: Int): String {
        val bytes = ByteArray(numBytes)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    // ---- 单 Bot Worker ----

    inner class BotWorker(
        val botId: String,
        val botDir: File,
    ) {
        val opLock = Any()
        val downloadsDir = File(botDir, "downloads").apply { mkdirs() }
        val runtimeDir = File(botDir, "runtime").apply { mkdirs() }
        val auditDir = File(botDir, "audit").apply { mkdirs() }
        val snapshotFile = File(runtimeDir, "snapshot.json")
        val previewCacheFile = File(runtimeDir, "preview.webp")
        val tokenFile = File(runtimeDir, "token.json")

        val lock = BotScreenLeaseLock(
            botId = botId,
            leaseFile = File(runtimeDir, "lease.json"),
            screenshotFailClosed = config.screenshotFailClosed,
            clockMs = clockMs,
        )
        val audit = BotScreenAuditLog(File(auditDir, "actions.jsonl"))
        val encoder = Dsh1TileEncoder(
            tileSize = config.tileSize,
            fullDirtyRatio = config.fullDirtyRatio,
        )

        @Volatile var agentToken: String = loadOrCreateToken()
            private set

        @Volatile private var surface: ScreenBackendSurface? = null
        @Volatile private var lastPreviewBytes: ByteArray? = loadCachedPreview()
        @Volatile private var lastPreviewMime: String = "image/webp"
        @Volatile private var lastPreviewEtag: String = computeEtag(lastPreviewBytes)

        private val tileSubscribers = CopyOnWriteArrayList<TileSubscriber>()
        private val directListeners = CopyOnWriteArrayList<DirectFrameListener>()
        private val framePushPending = AtomicBoolean(false)
        private val frameSeqCounter = AtomicInteger(0)

        fun viewerCount(): Int {
            val fg = if (surface?.asBrowserController()?.uiState?.value?.attachedToForeground == true) 1 else 0
            return tileSubscribers.size + directListeners.size + fg
        }

        fun surfaceAlive(): Boolean = surface?.isAlive == true

        fun isUsingActiveSurface(): Boolean =
            surface?.isAlive == true &&
                lock.state != BotScreenLifecycleState.STOPPED &&
                lock.state != BotScreenLifecycleState.FROZEN

        fun rotateAgentToken(): String {
            val next = generateRandomHex(24)
            agentToken = next
            runCatching {
                tokenFile.parentFile?.mkdirs()
                tokenFile.writeText("""{"token":"$next"}""")
            }
            return next
        }

        private fun loadOrCreateToken(): String {
            if (tokenFile.isFile) {
                runCatching {
                    val m = Regex(""""token"\s*:\s*"([^"]+)"""").find(tokenFile.readText())
                    val tok = m?.groupValues?.getOrNull(1)?.trim()
                    if (!tok.isNullOrBlank()) return tok
                }
            }
            return rotateAgentToken()
        }

        private fun loadCachedPreview(): ByteArray? = runCatching {
            if (previewCacheFile.isFile) previewCacheFile.readBytes().takeIf { it.isNotEmpty() } else null
        }.getOrNull()

        private fun loadSnapshot(): VirtualScreenSnapshot? = runCatching {
            if (!snapshotFile.isFile) return null
            json.decodeFromString<VirtualScreenSnapshot>(snapshotFile.readText())
        }.getOrNull()

        private fun saveSnapshot(snap: VirtualScreenSnapshot) {
            runCatching {
                snapshotFile.parentFile?.mkdirs()
                snapshotFile.writeText(json.encodeToString(snap))
            }
        }

        internal fun startLocked(initialUrl: String?) {
            val s = surface ?: surfaceFactory(botId, downloadsDir).also { created ->
                created.setOnFrameAvailable { scheduleFrameDispatch() }
                surface = created
            }
            val snap = loadSnapshot()
            s.start(snap, initialUrl)
            encoder.reset()
            if (lock.state == BotScreenLifecycleState.STOPPED || lock.state == BotScreenLifecycleState.FROZEN) {
                lock.transition(BotScreenLifecycleState.AGENT_ACTIVE, nextHolder = "agent", why = "start")
            }
            lock.touchAgent()
            audit.record("start", lock.state, mapOf("url" to (initialUrl ?: snap?.activeUrl)))
            scheduleFrameDispatch(forceFull = true)
        }

        internal fun thawLocked() {
            val s = surface
            if (lock.freezeDepth == FreezeDepth.LIGHT && s != null && s.isAlive) {
                s.resumeFromLight()
            } else {
                startLocked(null)
            }
            val targetState = if (lock.holder == "human") {
                BotScreenLifecycleState.HUMAN_TAKEOVER
            } else {
                BotScreenLifecycleState.AGENT_ACTIVE
            }
            lock.transition(targetState, nextHolder = lock.holder, why = "thaw", depth = FreezeDepth.NONE)
            audit.record("thaw", lock.state)
            scheduleFrameDispatch(forceFull = true)
        }

        internal fun freezeLocked(deep: Boolean, reason: String) {
            val s = surface
            if (s != null && s.isAlive) {
                // 冻结前刷新并落盘最后一张预览图，供控制面板只读展示
                s.captureBitmap()?.let { bmp ->
                    try {
                        updateCachedPreview(bmp, "webp", 50)
                    } finally {
                        bmp.recycle()
                    }
                }
                if (deep) {
                    val snap = s.saveSnapshotAndDestroy()
                    saveSnapshot(snap)
                    surface = null
                } else {
                    s.pauseLight()
                }
            }
            val depth = if (deep) FreezeDepth.DEEP else FreezeDepth.LIGHT
            if (lock.state != BotScreenLifecycleState.FROZEN) {
                lock.transition(BotScreenLifecycleState.FROZEN, nextHolder = lock.holder, why = reason, depth = depth)
            } else {
                lock.setFreezeDepth(depth)
            }
            audit.record(if (deep) "freeze_deep" else "freeze_light", lock.state, mapOf("reason" to reason))
        }

        internal fun stopLocked() {
            val s = surface
            if (s != null) {
                if (s.isAlive) {
                    val snap = s.saveSnapshotAndDestroy()
                    saveSnapshot(snap)
                } else {
                    s.destroyNow()
                }
                surface = null
            }
            encoder.reset()
            lock.transition(BotScreenLifecycleState.STOPPED, nextHolder = "agent", why = "stop", depth = FreezeDepth.NONE)
            audit.record("stop", lock.state)
        }

        fun subscribeTiles(format: String, onPacket: (Dsh1TileEncoder.EncodedPacket) -> Unit): TileSubscriber {
            val sub = TileSubscriber(format, onPacket)
            tileSubscribers.add(sub)
            ensureAwake(this)
            scheduleFrameDispatch(forceFull = true)
            return sub
        }

        fun unsubscribeTiles(sub: TileSubscriber) {
            tileSubscribers.remove(sub)
        }

        /** 本机直通订阅（供 QuayBot 侧栏在同进程内零编解码渲染）。 */
        fun subscribeDirect(listener: DirectFrameListener) {
            directListeners.add(listener)
            ensureAwake(this)
            scheduleFrameDispatch(forceFull = true)
        }

        fun unsubscribeDirect(listener: DirectFrameListener) {
            directListeners.remove(listener)
        }

        /** 确保浏览器已唤醒并返回应用内原生 Chromium 控制器（供 QuayBot 前台无缝接管）。 */
        fun obtainBrowserController(): BotBrowserController? {
            ensureAwake(this)
            return surface?.asBrowserController()
        }

        /** 仅返回已存在的控制器而不主动唤醒。 */
        fun currentBrowserController(): BotBrowserController? = surface?.asBrowserController()

        fun notifyInput() {
            scheduleFrameDispatch()
        }

        fun captureScreenshot(format: String = "jpeg", quality: Int = 82): PreviewResult {
            val s = surface
            if (s == null || !s.isAlive) {
                val cached = lastPreviewBytes
                    ?: throw IllegalStateException("screen is not running and no cached preview")
                return PreviewResult(
                    bytes = cached,
                    mime = lastPreviewMime,
                    etag = lastPreviewEtag,
                    width = config.width,
                    height = config.height,
                    frozen = lock.state == BotScreenLifecycleState.FROZEN,
                )
            }
            val bmp = s.captureBitmap()
                ?: throw IllegalStateException("failed to capture frame from surface")
            return try {
                val (bytes, mime) = Dsh1TileEncoder.encodeSingleImage(bmp, format, quality)
                val etag = computeEtag(bytes)
                lastPreviewBytes = bytes
                lastPreviewMime = mime
                lastPreviewEtag = etag
                PreviewResult(
                    bytes = bytes,
                    mime = mime,
                    etag = etag,
                    width = bmp.width,
                    height = bmp.height,
                    frozen = false,
                )
            } finally {
                bmp.recycle()
            }
        }

        fun preview(cached: Boolean = true, onlyCached: Boolean = false): PreviewResult? {
            if (onlyCached || lock.state == BotScreenLifecycleState.FROZEN || lock.state == BotScreenLifecycleState.STOPPED) {
                val bytes = lastPreviewBytes ?: return null
                return PreviewResult(
                    bytes = bytes,
                    mime = lastPreviewMime,
                    etag = lastPreviewEtag,
                    width = config.width,
                    height = config.height,
                    frozen = lock.state == BotScreenLifecycleState.FROZEN,
                )
            }
            if (cached && lastPreviewBytes != null && surface?.isAlive != true) {
                return PreviewResult(
                    bytes = lastPreviewBytes!!,
                    mime = lastPreviewMime,
                    etag = lastPreviewEtag,
                    width = config.width,
                    height = config.height,
                    frozen = false,
                )
            }
            return runCatching { captureScreenshot("jpeg", 75) }.getOrNull() ?: lastPreviewBytes?.let {
                PreviewResult(it, lastPreviewMime, lastPreviewEtag, config.width, config.height, lock.state == BotScreenLifecycleState.FROZEN)
            }
        }

        fun applyAction(block: (ScreenBackendSurface) -> Unit) {
            val s = surface ?: throw IllegalStateException("screen surface not started")
            block(s)
            scheduleFrameDispatch()
        }

        /** 执行内置 Chromium 语义 DOM 操作（严格校验人类接管 423 互斥锁并自动唤醒冻结浏览器）。 */
        fun <T> runSemanticBrowserOp(mutating: Boolean, block: (ScreenBackendSurface) -> T): T {
            lock.guardAgent(screenshot = !mutating)
            ensureAwake(this)
            lock.guardAgent(screenshot = !mutating)
            val s = surface ?: throw IllegalStateException("browser surface not started")
            lock.touchAgent()
            val out = block(s)
            if (mutating) {
                scheduleFrameDispatch()
            }
            return out
        }

        fun focusedWindowJson(): JsonObject =
            surface?.focusedWindowInfo() ?: buildJsonObject { put("app", "none"); put("title", "") }

        fun listWindowsJson(): List<JsonObject> =
            surface?.listWindowsInfo().orEmpty()

        fun statusJson(): JsonObject = buildJsonObject {
            put("bot_id", botId)
            put("backend", BotScreenConfig.BACKEND_ID)
            put("state", lock.state.name)
            put("freeze_depth", lock.freezeDepth.name)
            put("holder", lock.holder)
            put("epoch", lock.epoch)
            put("healthy", surface?.isAlive == true)
            put("width", config.width)
            put("height", config.height)
            put("viewers", viewerCount())
            put("memory_bytes", surface?.estimateMemoryBytes() ?: 0L)
            put("idle_seconds", lock.idleDurationMs() / 1000.0)
            put("help_reason", lock.helpReason)
            put("focused_window", focusedWindowJson())
        }

        private fun scheduleFrameDispatch(forceFull: Boolean = false) {
            if (viewerCount() == 0) return
            if (!forceFull && !framePushPending.compareAndSet(false, true)) return
            val delayMs = (1000L / frameRate.coerceAtLeast(5)).coerceIn(16L, 200L)
            reaperExecutor.schedule({
                framePushPending.set(false)
                dispatchOneFrame(forceFull)
            }, if (forceFull) 0L else delayMs, TimeUnit.MILLISECONDS)
        }

        private fun dispatchOneFrame(forceFull: Boolean) {
            if (viewerCount() == 0) return
            val s = surface ?: return
            if (!s.isAlive) return
            val bmp = s.captureBitmap() ?: return
            try {
                // 1) 本机直通监听（零编解码）
                for (listener in directListeners) {
                    val copy = bmp.copy(Bitmap.Config.RGB_565, false)
                    runCatching { listener.onBitmap(copy, bmp.width, bmp.height, lock.state) }
                }
                // 2) 远程 / WS 增量瓦片订阅（DSH1）
                if (tileSubscribers.isNotEmpty()) {
                    val anyNeedsKey = forceFull || tileSubscribers.any { it.needsKeyframe }
                    val fmt = tileSubscribers.firstOrNull()?.format ?: "webp"
                    val pkt = encoder.encodeBitmap(
                        bitmap = bmp,
                        format = fmt,
                        qualityMode = qualityMode,
                        forceFull = anyNeedsKey,
                    )
                    if (pkt != null) {
                        for (sub in tileSubscribers) {
                            sub.needsKeyframe = false
                            runCatching { sub.onPacket(pkt) }
                        }
                    }
                }
                // 每 20 帧顺手更新一次内存缓存预览图
                if (frameSeqCounter.incrementAndGet() % 20 == 1) {
                    updateCachedPreview(bmp, "webp", 48, writeDisk = false)
                }
            } finally {
                bmp.recycle()
            }
        }

        private fun updateCachedPreview(bmp: Bitmap, fmt: String, quality: Int, writeDisk: Boolean = true) {
            val (bytes, mime) = Dsh1TileEncoder.encodeSingleImage(bmp, fmt, quality)
            lastPreviewBytes = bytes
            lastPreviewMime = mime
            lastPreviewEtag = computeEtag(bytes)
            if (writeDisk) {
                runCatching {
                    previewCacheFile.parentFile?.mkdirs()
                    previewCacheFile.writeBytes(bytes)
                }
            }
        }

        private fun computeEtag(bytes: ByteArray?): String {
            if (bytes == null || bytes.isEmpty()) return ""
            val digest = MessageDigest.getInstance("SHA-1").digest(bytes)
            val shortHex = digest.take(8).joinToString("") { "%02x".format(it) }
            return "\"$shortHex\""
        }
    }
}
