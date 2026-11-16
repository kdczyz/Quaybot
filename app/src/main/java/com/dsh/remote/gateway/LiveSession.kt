package com.dsh.remote.gateway

import com.dsh.remote.net.DshMux
import com.dsh.remote.net.DshRpc
import com.dsh.remote.net.MemoryCookieJar
import com.dsh.remote.ssh.SshTunnelConnector
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.put
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * 一条可用会话连接：隧道/登录/ready 完成，可收发。
 *
 * 能力：
 * - 历史会话列表（session/list：sessionId/title/cwd/createdAt）
 * - 打开历史会话（session/follow 首帧 snapshot + session/page 补历史）
 * - 实时收发（prompt / cancel / assistant-stream 增量）
 * - 工具调用实时渲染（tool/call 派发、tool/result 结果、错误标记）
 */
class LiveSession(
    val entryId: String,
    val localPort: Int,
    val hostHeader: String,
    val cookieJar: MemoryCookieJar,
    private val tunnel: SshTunnelConnector?,
    /** Remote Gateway 直连基址（可含挂载前缀，如 https://dsh.example.com/dsh）；SSH 隧道为 null。 */
    private val baseUrl: String? = null,
    private val cache: SessionCache? = null,
) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    lateinit var mux: DshMux
    lateinit var rpc: DshRpc

    private val _status = MutableStateFlow("connecting")
    val status: StateFlow<String> = _status

    /** Whole-session stats from DSH projections (session/projections RPC).
     *  Formulas mirror the DSH web StatsPills: speed = decodeTokens/(decodeMs/1000);
     *  cacheHit = cacheRead/(uncached+cacheRead+cacheWrite); total = billed+output. */
    data class SessionUsageStats(
        val turns: Int,
        val steps: Int,
        val speedText: String?,
        val cacheHitText: String?,
        val totalText: String?
    )
    private val _usageFlow = MutableStateFlow<SessionUsageStats?>(null)
    val usageFlow: StateFlow<SessionUsageStats?> = _usageFlow

    // 当前会话权限（DSH permission preset）：read-only / workspace-write /
    // danger-full-access / auto / custom，读 session/projections 的
    // values.permissions.currentValue；缺省（无 permission 服务）为 null，隐藏控件。
    private val _permissionFlow = MutableStateFlow<String?>(null)
    val permissionFlow: StateFlow<String?> = _permissionFlow

    /** DSH model catalog entries (session/modelCatalog). */
    data class ModelOption(
        val provider: String,
        val providerName: String,
        val modelId: String,
        val modelName: String
    )
    data class ModelSelection(val provider: String, val model: String, val modelName: String)
    private val _modelCatalog = MutableStateFlow<List<ModelOption>?>(null)
    val modelCatalog: StateFlow<List<ModelOption>?> = _modelCatalog
    private val _currentModel = MutableStateFlow<ModelSelection?>(null)
    val currentModel: StateFlow<ModelSelection?> = _currentModel

    /** Prompt delivery mode: "queue" (append a turn) or "steer" (interrupt the
     *  running turn). DSH's only session-level behaviour control via RPC. */
    @Volatile var promptMode: String = "queue"
    private var usageRefreshJob: Job? = null

    /** 新 reducer 的渲染行（UI 直接订阅这个 StateFlow）。 */
    private val _itemsFlow = MutableStateFlow<List<ChatTranscript.ChatItem>>(emptyList())
    val itemsFlow: StateFlow<List<ChatTranscript.ChatItem>> = _itemsFlow

    // 兼容旧 UI 的流（reducer 切换完成后可删）：只发一个轻量信号
    private val _chat = MutableSharedFlow<ChatItem>(extraBufferCapacity = 16)
    val chat: SharedFlow<ChatItem> = _chat

    /** 会话目录变化信号（新增/删除/标题/运行状态）→ 选择页据此实时刷新。 */
    private val _catalogDirty = MutableSharedFlow<Unit>(extraBufferCapacity = 16)
    val catalogDirty: SharedFlow<Unit> = _catalogDirty

    /** 手动触发目录刷新信号（重命名/归档/置顶后）。 */
    fun catalogDirtyTrigger() { _catalogDirty.tryEmit(Unit) }

    /** Host 的 Workspace 记账状态：归档集合与有序置顶集合（与桌面 Web 共用同一份数据）。 */
    data class WorkspaceState(
        val archivedIds: Set<String> = emptySet(),
        val pinnedIds: List<String> = emptyList(),
    )

    private val _workspaceState = MutableStateFlow(WorkspaceState())
    val workspaceState: StateFlow<WorkspaceState> = _workspaceState

    /** 会话行菜单动作的统一结果；失败携带 Host 的错误码与可读原因。 */
    sealed class ActionResult {
        data class Ok(val value: String? = null) : ActionResult()
        data class Fail(val code: String, val message: String) : ActionResult() {
            val text: String get() = "$code: $message"
        }
        /** 归档被 Host 以「仍有工作在跑」拒绝；UI 展示活动清单并询问是否停止并归档。 */
        data class Active(val info: ActiveArchive) : ActionResult()
    }

    /** 可能造成归档拒绝的正在进行的工作（Host `workspace/session-active` 的 details.activity）。 */
    data class SessionActivity(
        val kind: String,
        val items: List<String> = emptyList(),
    )

    /** 归档被 Host 拒绝且列出了活动：UI 据此弹「停止并归档」确认。 */
    data class ActiveArchive(
        val sessionId: String,
        val title: String,
        val activity: List<SessionActivity>,
        val text: String,
    )

    /** 外部应用打开：id + 展示名；viaHost=true 走 /open-in-app/open，false 走 session/openWorkspacePath。 */
    data class OpenApp(val id: String, val name: String, val viaHost: Boolean = true)

    @Volatile var sessionId: String = ""
        private set
    @Volatile var sessionCwd: String = ""
        private set

    private val followJobs = mutableListOf<Job>()
    private val seq = AtomicInteger(0)
    private val json = Json { ignoreUnknownKeys = true }

    /** 结构化 reducer（复刻 dsh-Go transcript.dart）：所有事件进它，UI 读 items()。 */
    val transcript = ChatTranscript(showSynthetic = false)

    /** UI 订阅的行变更信号（transcript.items 变化时 emit，携带最新列表）。 */

    data class ToolCard(
        val callId: String,
        val name: String,
        val arguments: String,
        var resultText: String = "",
        var isError: Boolean = false,
    )

    data class ChatItem(
        val role: String,        // user / assistant / tool / system
        val text: String,
        val streaming: Boolean = false,
        val ts: Long = System.currentTimeMillis(),
        // tool 专用
        val toolName: String = "",
        val toolArgs: String = "",
        val toolRunning: Boolean = false,
        val toolError: Boolean = false,
        // 结构化：块 id（turn.step 定位，同 id 覆盖）；reasoning 单独块
        val blockId: String = "",
        val isReasoning: Boolean = false,
    )

    // ------------------------------------------------------------- 会话列表

    data class SessionSummary(
        val sessionId: String,
        val title: String,
        val cwd: String,
        val createdAt: Long,
        val turns: Int,
        val running: Boolean = false,
    )

    /** 历史会话列表：标题/工作目录取自 projections.values（title/workingDirectory/sessionStats.turns）。 */
    suspend fun listSessions(): List<SessionSummary> {
        val v = rpc.call("session/list", buildJsonObject { put("_request", buildJsonObject {}) })
        val items = v["items"] as? kotlinx.serialization.json.JsonArray ?: return emptyList()
        return items.mapNotNull { it0x ->
            val it0 = it0x as? JsonObject ?: return@mapNotNull null
            val sid = it0.str("sessionId") ?: return@mapNotNull null
            val values = ((it0["projections"] as? JsonObject)?.get("values") as? JsonObject)
            val running = it0["running"]?.let { r -> runCatching { r.jsonPrimitive.content == "true" }.getOrNull() } ?: false
            val blank = it0["blank"]?.let { r -> runCatching { r.jsonPrimitive.content == "true" }.getOrNull() } ?: false
            SessionSummary(
                sessionId = sid,
                title = values.str("title")?.takeIf { it.isNotBlank() } ?: (if (blank) "(空会话)" else sid.take(13) + "…"),
                cwd = values.str("workingDirectory") ?: it0.str("cwd") ?: "",
                createdAt = it0.long("updatedAt") ?: 0L,
                turns = values.obj("sessionStats").int("turns") ?: 0,
                running = running,
            )
        }
    }

    private fun JsonObject?.str(key: String): String? =
        this?.get(key)?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }?.takeIf { it.isNotEmpty() && it != "null" }
    private fun JsonObject?.long(key: String): Long? =
        this?.get(key)?.let { runCatching { it.jsonPrimitive.content.toLongOrNull() }.getOrNull() }
    private fun JsonObject?.int(key: String): Int? =
        this?.get(key)?.let { runCatching { it.jsonPrimitive.content.toIntOrNull() }.getOrNull() }
    private fun JsonObject?.obj(key: String): JsonObject? = this?.get(key) as? JsonObject
    private fun JsonObject?.headerStr(key: String): String? = (this?.get("header") as? JsonObject).str(key)
    private fun JsonObject?.headerLong(key: String): Long? = (this?.get("header") as? JsonObject).long(key)

    // ------------------------------------------------------------- 打开会话

    /**
     * 打开一个会话（历史或新建）：
     * - follow 首帧 snapshot：header(cwd) + cursor + records（窗口内历史，含 tool 事件）
     * - hasMore=true 时用 session/page 向前补（maxMessages 限窗口）
     * 然后保持流收增量。
     */
    /** 只建立 ready 代际（不打开具体会话），供会话选择页使用。 */
    suspend fun startReady(): Boolean {
        if (::mux.isInitialized && _generationReady()) return true
        val alreadyInit = ::mux.isInitialized
        if (!alreadyInit) {
            mux = DshMux({ cookieJar.loadAllAsHeader() }, hostHeader, localPort, cookieJar, baseUrl)
            rpc = DshRpc({ cookieJar.loadAllAsHeader() }, hostHeader, localPort, cookieJar, baseUrl)
        }
        if (!::rpc.isInitialized) {
            rpc = DshRpc({ cookieJar.loadAllAsHeader() }, hostHeader, localPort, cookieJar, baseUrl)
        }
        val ready = CompletableDeferred<DshMux.Generation>()
        val sub = scope.launch { mux.onReady.collect { ready.complete(it) } }
        if (!eventsWatching) {
            eventsWatching = true
            scope.launch {
                mux.events.collect { ev ->
                    val kind = ev.str("type")
                    val name = ev.str("event") ?: ""
                    if (kind == "emit" && (name.startsWith("api-session/") || name == "session/title")) {
                        _catalogDirty.tryEmit(Unit)
                    }
                }
            }
        }
        mux.start()
        watchWorkspaceState()
        val gen = try {
            withTimeoutOrNull(20_000) { ready.await() } ?: run {
                _status.value = "mux ready 超时"
                sub.cancel()
                return false
            }
        } catch (e: Exception) {
            sub.cancel()
            _status.value = "ready 失败: ${e.message}"
            return false
        }
        sub.cancel()
        _status.value = "ready: ${gen.home}"
        startRenderPump()
        if (!watchingReconnect) {
            watchingReconnect = true
            scope.launch {
                mux.onReconnected.collect {
                    android.util.Log.i("DshLive", "mux reconnected → resync follow")
                    runCatching { resyncFollow() }
                }
            }
        }
        return true
    }

    @Volatile private var resyncing = AtomicBoolean(false)
    @Volatile private var sessionOpened = false

    /** 重连后重新 follow 当前会话：新代际的 snapshot 会带来断线期间的完整事件。 */
    private suspend fun resyncFollow() {
        if (sessionId.isBlank()) return
        android.util.Log.i("DshLive", "resync follow after reconnect, session=$sessionId")
        val oldJobs = followJobs.toList()
        followJobs.clear()
        oldJobs.forEach { it.cancel() }
        // 直接重新 follow 当前会话（不重走 createSession 分支；mux 已 READY）
        val first = CompletableDeferred<JsonObject>()
        val job = scope.launch {
            val (flow, _) = mux.open("session/follow", buildJsonObject {
                put("request", buildJsonObject {
                    put("address", buildJsonObject { put("kind", "session"); put("sessionId", sessionId) })
                    put("assistantStream", true)
                    put("maxMessages", 120)
                })
            })
            var got = false
            flow.collect { item ->
                if (!got) { got = true; first.complete(item) }
                runCatching { onFollowItem(item) }
            }
        }
        followJobs += job
        withTimeoutOrNull(20_000) { first.await() }
        Unit
    }

    /** 每次回到 READY 时调用：有已打开的会话就补齐断线窗口。 */
    private fun scheduleResyncIfNeeded() {
        if (!sessionOpened || sessionId.isBlank()) return
        if (!resyncing.compareAndSet(false, true)) return
        scope.launch {
            kotlinx.coroutines.delay(800)
            try { resyncFollow() } catch (e: Exception) {
                android.util.Log.w("DshLive", "resync failed: ${e.message}")
            }
            resyncing.set(false)
        }
    }

    private fun _generationReady(): Boolean = mux.state.value == DshMux.State.READY

    suspend fun openSession(sid: String?): Boolean {
        if (!::mux.isInitialized || !_generationReady()) {
            if (!startReady()) return false
        }
        if (sid.isNullOrBlank()) sessionId = createSession() else sessionId = sid

        // 切换会话：先停掉旧会话的 follow（否则旧会话事件继续灌进同一个 transcript，
        // 页面看起来没反应/卡在上一页），并立即清空消息流让 UI 先响应；
        // 新 follow 的 snapshot 会重建 transcript（applySnapshot 非 resync 时清 log）
        val oldJobs = followJobs.toList()
        followJobs.clear()
        oldJobs.forEach { it.cancel() }
        _itemsFlow.value = emptyList()
        _usageFlow.value = null
        _permissionFlow.value = null
        // 先显示本地缓存（秒开），再由 follow 流拉最新数据刷新
        cache?.load(sessionId)?.let { cached ->
            if (cached.isNotEmpty()) _itemsFlow.value = cached
        }

        // follow 超时自动重连：退避重试（1s / 2s），最多 3 次；
        // 每次重试前重建代际再 follow（会话日志较大或 mux 刚断时常见）
        var snap: JsonObject? = null
        var retryDelayMs = 1000L
        for (attempt in 1..3) {
            if (attempt > 1) {
                _status.value = "重连中…(第${attempt}次)"
                kotlinx.coroutines.delay(retryDelayMs)
                retryDelayMs *= 2
                if (!startReady()) break
            }
            val first = CompletableDeferred<JsonObject>()
            val job = scope.launch {
                val (flow, _) = mux.open("session/follow", buildJsonObject {
                    put("request", buildJsonObject {
                        put("address", buildJsonObject { put("kind", "session"); put("sessionId", sessionId) })
                        put("assistantStream", true)
                        put("maxMessages", 120)
                    })
                })
                var gotFirst = false
                flow.collect { item ->
                    if (!gotFirst) {
                        gotFirst = true
                        first.complete(item)
                    }
                    runCatching { onFollowItem(item) }
                }
            }
            followJobs += job
            snap = withTimeoutOrNull(30_000) { first.await() }
            if (snap != null) break
            job.cancel()
            followJobs.remove(job)
        }
        if (snap == null) {
            _status.value = "follow 超时"
            return false
        }

        // 事件已由 onFollowItem 的 snapshot 分支送入 transcript；cwd 从 transcript 取
        sessionCwd = transcript.headerCwd
        _status.value = "ready: $sessionCwd"
        sessionOpened = true
        // 首取一次，随后每 10 秒刷新（会话进行中轮次/token 会变）
        usageRefreshJob?.cancel()
        usageRefreshJob = scope.launch {
            runCatching { refreshProjections() }
            while (!sessionClosed) {
                delay(10_000)
                if (sessionClosed) break
                runCatching { refreshProjections() }
            }
        }
        return true
    }

    /** Fetch whole-session stats + token usage from DSH (session/projections, unary). */
    suspend fun refreshProjections() {
        if (sessionId.isBlank()) return
        runCatching {
            val v = rpc.call("session/projections", buildJsonObject {
                put("request", buildJsonObject { put("sessionId", sessionId) })
            })
            val values = v["values"] as? JsonObject ?: return
            val stats = values["sessionStats"] as? JsonObject
            val usage = values["tokenUsage"] as? JsonObject
            // 当前权限：permissions.currentValue（read-only / workspace-write /
            // danger-full-access / auto / custom）；键缺省 = 无 permission 服务
            (values["permissions"] as? JsonObject)?.get("currentValue")
                ?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }
                ?.takeIf { it.isNotEmpty() }
                ?.let { _permissionFlow.value = it }
            if (stats == null && usage == null) return
            val turns = (stats?.get("turns") as? JsonPrimitive)?.intOrNull ?: 0
            val steps = (stats?.get("steps") as? JsonPrimitive)?.intOrNull ?: 0
            val decodeMs = (stats?.get("decodeMs") as? JsonPrimitive)?.doubleOrNull ?: 0.0
            val decodeTokens = (stats?.get("decodeTokens") as? JsonPrimitive)?.doubleOrNull ?: 0.0
            val uncached = (usage?.get("uncachedInputTokens") as? JsonPrimitive)?.doubleOrNull ?: 0.0
            val cacheRead = (usage?.get("cacheReadTokens") as? JsonPrimitive)?.doubleOrNull ?: 0.0
            val cacheWrite = (usage?.get("cacheWriteTokens") as? JsonPrimitive)?.doubleOrNull ?: 0.0
            val output = (usage?.get("outputTokens") as? JsonPrimitive)?.doubleOrNull ?: 0.0
            val billed = uncached + cacheRead + cacheWrite
            val speedText = if (decodeMs > 0 && decodeTokens > 0) {
                val tps = decodeTokens / (decodeMs / 1000.0)
                val n = if (tps >= 10) tps.toLong().toString() else String.format("%.1f", tps)
                "$n tok/s"
            } else null
            val cacheHitText = if (billed > 0) {
                "缓存命中 ${(cacheRead / billed * 100).toInt()}%"
            } else null
            val total = billed + output
            val totalText = if (total > 0) "${formatTokens(total.toLong())} tok" else null
            _usageFlow.value = SessionUsageStats(turns, steps, speedText, cacheHitText, totalText)
        }
    }

    /** Fetch the model catalog (session/modelCatalog, no args). */
    suspend fun fetchModelCatalog(): Boolean {
        if (sessionId.isBlank()) return false
        return runCatching {
            val v = rpc.call("session/modelCatalog", buildJsonObject {})
            val groups = v["groups"] as? JsonArray ?: return false
            val options = mutableListOf<ModelOption>()
            for (g in groups) {
                val go = g as? JsonObject ?: continue
                val pid = (go["id"] as? JsonPrimitive)?.content ?: continue
                val pname = (go["name"] as? JsonPrimitive)?.content ?: pid
                val models = go["models"] as? JsonArray ?: continue
                for (m in models) {
                    val mo = m as? JsonObject ?: continue
                    val mid = (mo["id"] as? JsonPrimitive)?.content ?: continue
                    val mname = (mo["name"] as? JsonPrimitive)?.content ?: mid
                    options += ModelOption(pid, pname, mid, mname)
                }
            }
            val def = v["default"] as? JsonObject
            val dProvider = (def?.get("provider") as? JsonPrimitive)?.content
            val dModel = (def?.get("model") as? JsonPrimitive)?.content
            if (dProvider != null && dModel != null) {
                val match = options.firstOrNull { it.provider == dProvider && it.modelId == dModel }
                _currentModel.value = ModelSelection(dProvider, dModel, match?.modelName ?: dModel)
            }
            _modelCatalog.value = options
            true
        }.getOrDefault(false)
    }

    /** Switch the session model (session/selectModel). Returns true on success. */
    suspend fun selectModel(provider: String, model: String): Boolean {
        if (sessionId.isBlank()) return false
        return runCatching {
            val v = rpc.call("session/selectModel", buildJsonObject {
                put("request", buildJsonObject {
                    put("sessionId", sessionId)
                    put("provider", provider)
                    put("model", model)
                })
            })
            val selected = v["selected"] as? JsonObject
            val selProvider = (selected?.get("provider") as? JsonPrimitive)?.content ?: provider
            val selModel = (selected?.get("model") as? JsonPrimitive)?.content ?: model
            val name = _modelCatalog.value
                ?.firstOrNull { it.provider == selProvider && it.modelId == selModel }
                ?.modelName ?: selModel
            _currentModel.value = ModelSelection(selProvider, selModel, name)
            true
        }.getOrDefault(false)
    }

    private fun formatTokens(n: Long): String {
        return when {
            n >= 1_000_000 -> {
                val v = n / 1_000_000.0
                if (v == v.toLong().toDouble()) "${v.toLong()}M" else "%.1fM".format(v)
            }
            n >= 1_000 -> {
                val v = n / 1_000.0
                if (v == v.toLong().toDouble()) "${v.toLong()}K" else "%.1fK".format(v)
            }
            else -> "$n"
        }
    }

    private suspend fun createSession(cwd: String? = null): String {
        val args = buildJsonObject {
            put("request", buildJsonObject { cwd?.let { put("cwd", it) } })
        }
        val v = rpc.call("session/create", args)
        return v.str("sessionId") ?: ""
    }

    private val historyBuffer = mutableListOf<ChatItem>()

    // ------------------------------------------------------------- 发送/控制

    /** 一张待发送的图片（base64 内联，DSH 的 image content block）。 */
    data class OutImage(val mediaType: String, val name: String?, val bytes: ByteArray)

    // ------------------------------------------------------------- 会话管理 RPC
    // 端点签名与线参数逐条对齐 DSH 0.2.2-rc.2 的 typert.host.js spec：
    //   session/rename · session/fork · session/openWorkspacePath ·
    //   session/workspacePathApplications · session/canOpenWorkspacePath ·
    //   workspace/pinSession · workspace/unpinSession ·
    //   workspace/archiveSession · workspace/unarchiveSession · workspace/follow
    // 另加 dsh-host-open-in-app 的 webServer 路由 /open-in-app/apps|open。

    private fun sessionRequest(
        sid: String,
        extra: (JsonObjectBuilder.() -> Unit)? = null,
    ) = buildJsonObject {
        put("request", buildJsonObject {
            put("sessionId", sid)
            if (extra != null) extra()
        })
    }

    private fun JsonObject?.stringArray(key: String): List<String> =
        (this?.get(key) as? JsonArray)?.mapNotNull {
            runCatching { it.jsonPrimitive.content }.getOrNull()
        } ?: emptyList()

    private fun applyPinned(v: JsonObject) {
        _workspaceState.value = _workspaceState.value.copy(pinnedIds = v.stringArray("pinnedSessionIds"))
    }

    private fun applyArchived(v: JsonObject) {
        _workspaceState.value = _workspaceState.value.copy(archivedIds = v.stringArray("archivedSessionIds").toSet())
    }

    /** 订阅 workspace/follow：baseline/replace + archived/pinned 增量，置顶与归档完全以 Host 为准。 */
    private fun watchWorkspaceState() {
        if (workspaceWatching.getAndSet(true)) return
        scope.launch {
            var generation = 0
            launch {
                mux.onReconnected.collect { generation++ }
            }
            while (!sessionClosed) {
                if (!::mux.isInitialized || !_generationReady()) {
                    kotlinx.coroutines.delay(400)
                    continue
                }
                val seen = generation
                val (flow, end) = mux.open("workspace/follow", JsonObject(emptyMap()))
                val job = launch { flow.collect { frame -> applyWorkspaceFrame(frame) } }
                // 流结束、Host 报错、代际切换或断线后都重新订阅（对齐 session/follow 的 resync）
                while (!sessionClosed && job.isActive && !end.isCompleted
                    && generation == seen && _generationReady()) {
                    kotlinx.coroutines.delay(400)
                }
                job.cancel()
                kotlinx.coroutines.delay(300)
            }
        }
    }

    private fun applyWorkspaceFrame(frame: JsonObject) {
        when (frame.str("type")) {
            "baseline", "replace" -> {
                val v = frame["value"] as? JsonObject ?: return
                _workspaceState.value = WorkspaceState(
                    archivedIds = v.stringArray("archivedSessionIds").toSet(),
                    pinnedIds = v.stringArray("pinnedSessionIds"),
                )
            }
            "archived" -> applyArchived(frame)
            "pinned" -> applyPinned(frame)
        }
    }

    private fun parseActivity(details: JsonObject): List<SessionActivity> =
        (details["activity"] as? JsonArray)?.mapNotNull { raw ->
            val e = raw as? JsonObject ?: return@mapNotNull null
            SessionActivity(
                kind = e.str("kind") ?: "other",
                items = (e["items"] as? JsonArray)?.mapNotNull { i ->
                    val o = i as? JsonObject ?: return@mapNotNull null
                    o.str("label") ?: o.str("id") ?: ""
                }.orEmpty().filter { it.isNotBlank() },
            )
        } ?: emptyList()

    private fun activityText(list: List<SessionActivity>): String = buildString {
        for (a in list) {
            val n = a.items.size
            val names = a.items.joinToString("、")
            val line = when (a.kind) {
                "turn" -> "进行中的回合"
                "subagent" -> "$n 个运行中的子智能体${if (names.isBlank()) "" else "：$names"}"
                "job" -> "$n 个后台任务${if (names.isBlank()) "" else "：$names"}"
                "schedule" -> "$n 条定时提醒${if (names.isBlank()) "" else "：$names"}"
                else -> "$n 项其他工作（${a.kind}）"
            }
            if (isNotEmpty()) append('\n')
            append("• ").append(line)
        }
    }.ifBlank { "会话仍有正在进行的工作" }

    private inline fun rpcAction(block: () -> ActionResult): ActionResult = try {
        block()
    } catch (e: DshRpc.RpcError) {
        if (e.code == "workspace/session-active") {
            val list = parseActivity(e.details)
            ActionResult.Active(ActiveArchive(
                sessionId = e.details.str("sessionId") ?: "",
                title = "",
                activity = list,
                text = activityText(list),
            ))
        } else {
            ActionResult.Fail(e.code, e.detail)
        }
    } catch (e: Exception) {
        ActionResult.Fail("client/error", e.message ?: e.javaClass.simpleName)
    }

    suspend fun renameSession(sid: String, title: String): ActionResult = rpcAction {
        rpc.call("session/rename", buildJsonObject {
            put("request", buildJsonObject { put("sessionId", sid); put("title", title) })
        })
        catalogDirtyTrigger()
        ActionResult.Ok()
    }

    suspend fun pinSession(sid: String, pin: Boolean): ActionResult = rpcAction {
        val v = rpc.call(
            if (pin) "workspace/pinSession" else "workspace/unpinSession",
            sessionRequest(sid),
        )
        applyPinned(v)
        ActionResult.Ok()
    }

    suspend fun archiveSession(sid: String, stopActivity: Boolean = false): ActionResult = rpcAction {
        val v = rpc.call("workspace/archiveSession", sessionRequest(sid) {
            if (stopActivity) put("stopActivity", true)
        })
        applyArchived(v)
        catalogDirtyTrigger()
        ActionResult.Ok()
    }

    suspend fun unarchiveSession(sid: String): ActionResult = rpcAction {
        val v = rpc.call("workspace/unarchiveSession", sessionRequest(sid))
        applyArchived(v)
        catalogDirtyTrigger()
        ActionResult.Ok()
    }

    /** Fork 后按桌面客户端语义给子会话递增标题（避开已被占用的标题）。 */
    suspend fun forkSession(sid: String): ActionResult = rpcAction {
        val v = rpc.call("session/fork", sessionRequest(sid))
        val child = v.str("sessionId")?.takeIf { it.isNotBlank() }
            ?: return@rpcAction ActionResult.Fail("session/fork", "Host 未返回新会话 id")
        val rows = runCatching { listSessions() }.getOrDefault(emptyList())
        val sourceTitle = rows.firstOrNull { it.sessionId == sid }?.title
        if (!sourceTitle.isNullOrBlank()) {
            val taken = rows.map { it.title }.toSet()
            var next = increasedForkTitle(sourceTitle)
            while (next in taken) next = increasedForkTitle(next)
            runCatching {
                rpc.call("session/rename", buildJsonObject {
                    put("request", buildJsonObject { put("sessionId", child); put("title", next) })
                })
            }
        }
        catalogDirtyTrigger()
        ActionResult.Ok(child)
    }

    private fun increasedForkTitle(title: String): String {
        val ascii = Regex("""^(.*?)\((\d+)\)$""").find(title)
        if (ascii != null) return ascii.groupValues[1] + "(" + (ascii.groupValues[2].toLong() + 1) + ")"
        val full = Regex("""^(.*?)（(\d+)）$""").find(title)
        if (full != null) return full.groupValues[1] + "（" + (full.groupValues[2].toLong() + 1) + "）"
        return "$title (1)"
    }

    // ------------------------------------------------------------- 在应用中打开

    /** 应用 id → 展示名（对齐 dsh-client-ui-open-in-app 的产品名词典）。 */
    private val appNames = mapOf(
        "finder" to "访达", "explorer" to "文件资源管理器", "filemanager" to "文件管理器",
        "cursor" to "Cursor", "vscode" to "VS Code", "vscodeinsiders" to "VS Code Insiders",
        "windsurf" to "Windsurf", "zed" to "Zed", "sublimetext" to "Sublime Text",
        "xcode" to "Xcode", "androidstudio" to "Android Studio", "intellij" to "IntelliJ IDEA",
        "pycharm" to "PyCharm", "webstorm" to "WebStorm", "phpstorm" to "PhpStorm",
        "goland" to "GoLand", "rider" to "Rider", "rustrover" to "RustRover",
        "fork" to "Fork", "sourcetree" to "Sourcetree", "github" to "GitHub Desktop",
        "tower" to "Tower", "gitkraken" to "GitKraken", "smartgit" to "SmartGit",
        "sublimemerge" to "Sublime Merge", "ghostty" to "Ghostty", "warp" to "Warp",
        "iterm" to "iTerm2", "kitty" to "kitty", "terminal" to "Terminal",
        "windowsterminal" to "Windows Terminal", "gitbash" to "Git Bash",
        "gnometerminal" to "GNOME Terminal", "konsole" to "Konsole",
    )

    /** GET /open-in-app/apps；Host 无该路由时回退到 session/workspacePathApplications。 */
    suspend fun openInAppCatalog(cwd: String): List<OpenApp> = withContext(Dispatchers.IO) {
        val hostApps: List<OpenApp> = rpc.httpGet("/open-in-app/apps")?.let { text ->
            runCatching {
                json.parseToJsonElement(text).jsonObject.stringArray("apps")
                    .map { OpenApp(it, appNames[it] ?: it) }
            }.getOrDefault(emptyList())
        }.orEmpty()
        if (hostApps.isNotEmpty()) return@withContext hostApps
        if (cwd.isBlank()) return@withContext emptyList()
        // 桌面原生文件关联：session/canOpenWorkspacePath + session/workspacePathApplications
        runCatching {
            val can = rpc.callRaw("session/canOpenWorkspacePath", JsonObject(emptyMap()))
            if (can.jsonPrimitive.content != "true") return@withContext emptyList<OpenApp>()
            val v = rpc.callRaw("session/workspacePathApplications", buildJsonObject {
                put("request", buildJsonObject { put("path", cwd) })
            })
            (v as? JsonArray)?.mapNotNull { raw ->
                val o = raw as? JsonObject ?: return@mapNotNull null
                val id = o.str("id") ?: return@mapNotNull null
                OpenApp(id, o.str("name") ?: id, viaHost = false)
            }.orEmpty()
        }.getOrDefault(emptyList())
    }

    /** POST /open-in-app/open；OS 关联应用走 session/openWorkspacePath。 */
    suspend fun openInApp(cwd: String, app: OpenApp): ActionResult = rpcAction {
        if (cwd.isBlank()) return@rpcAction ActionResult.Fail("client/error", "会话目录未知")
        if (app.viaHost) {
            val (code, body) = rpc.httpPostJson(
                "/open-in-app/open",
                buildJsonObject { put("app", app.id); put("path", cwd) }.toString(),
            )
            if (code == 200) return@rpcAction ActionResult.Ok()
            val reason = body?.let { text ->
                runCatching {
                    json.parseToJsonElement(text).jsonObject.str("message")
                        ?: json.parseToJsonElement(text).jsonObject.str("code")
                }.getOrNull()
            } ?: "HTTP $code"
            return@rpcAction ActionResult.Fail("open-in-app/open", reason)
        }
        // 该 id 来自桌面文件关联而非 Host 应用目录 → 用 Typert 端点让 Host 打开。
        rpc.call("session/openWorkspacePath", buildJsonObject {
            put("request", buildJsonObject { put("path", cwd); put("application", app.id) })
        })
        ActionResult.Ok()
    }

    suspend fun prompt(text: String, images: List<OutImage> = emptyList()): String {
        // 发送前确认 follow 还活着：切会话/断线后 follow 可能已死，死了就先重建，
        // 否则发出去的消息和回复都收不到（页面上什么都不显示）
        if (sessionId.isNotBlank() && followJobs.none { it.isActive }) {
            resyncFollow()
        }
        val id = "req-${seq.incrementAndGet()}-${UUID.randomUUID()}"
        val b64 = java.util.Base64.getEncoder()
        val args = buildJsonObject {
            put("request", buildJsonObject {
                put("requestId", id)
                put("sessionId", sessionId)
                put("mode", promptMode)
                put("content", buildJsonArray {
                    if (text.isNotBlank()) add(buildJsonObject { put("type", "text"); put("text", text) })
                    for (img in images) {
                        add(buildJsonObject {
                            put("type", "image")
                            put("mediaType", img.mediaType)
                            put("data", b64.encodeToString(img.bytes))
                            img.name?.let { put("name", it) }
                        })
                    }
                })
            })
        }
        rpc.call("session/prompt", args)
        return id
    }

    /** 发送失败：聊天流里给出可见提示（错误原因），用户可重新输入。 */
    suspend fun notifySendFailed(text: String, images: List<OutImage>, reason: String) {
        _chat.emit(ChatItem("system", "⚠ 发送失败：$reason\n（连接可能中断，返回重连后再试）"))
    }

    /**
     * 切换当前会话权限：执行 DSH 斜杠命令 `/permission <preset>`（网页端
     * permission-presets 插件就是这么切的：live.command(`/permission ${preset}`)）。
     * preset: read-only（只读）/ workspace-write（工作区写入）/
     * danger-full-access（完全访问）/ auto（自动）。成功后刷新当前权限。
     */
    suspend fun setPermission(preset: String): Boolean {
        if (sessionId.isBlank()) return false
        val ok = runCatching {
            rpc.call("session/command", buildJsonObject {
                put("request", buildJsonObject {
                    put("sessionId", sessionId)
                    put("line", "/permission $preset")
                })
            })
        }.isSuccess
        if (ok) refreshProjections()
        return ok
    }

    /** 把当前消息列表写进本地缓存（切会话/关闭时调用，下次秒开）。 */
    fun saveCache() {
        val items = _itemsFlow.value
        if (sessionId.isNotBlank() && items.isNotEmpty()) {
            cache?.save(sessionId, items)
        }
    }

    suspend fun cancel() {
        rpc.call("session/cancel", buildJsonObject {
            put("request", buildJsonObject { put("sessionId", sessionId) })
        })
    }

    fun close() {
        saveCache()
        sessionClosed = true
        usageRefreshJob?.cancel()
        followJobs.forEach { it.cancel() }
        if (::mux.isInitialized) mux.close()
        tunnel?.close()
        _status.value = "closed"
    }

    // 流式草稿：attemptId -> (blockIndex -> 草稿块)
    private data class DraftBlock(val type: String) {
        val text = StringBuilder()
        var toolId: String = ""
        var toolName: String = ""
    }
    private val drafts = LinkedHashMap<String, java.util.TreeMap<Int, DraftBlock>>()
    @Volatile private var settled = false
    @Volatile private var eventsWatching = false
    @Volatile private var watchingReconnect = false
    @Volatile private var workspaceWatching = AtomicBoolean(false)
    @Volatile private var sessionClosed = false

    private fun draftFor(attemptId: String) =
        drafts.getOrPut(attemptId) { java.util.TreeMap<Int, DraftBlock>() }

    /**
     * 流式 flush 节流：burst 逐字符 delta 合并，最多每 80ms 发一次 UI 更新。
     * 参照 dsh-Go 官方客户端的行为——不必每帧都触发重组。
     */
    private val pendingFlush = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Job>()

    private fun scheduleStreamFlush(attemptId: String, idx: Int, b: DraftBlock, isReasoning: Boolean) {
        val key = "$attemptId/$idx"
        if (pendingFlush.containsKey(key)) return   // 已有定时器在等，直接累积
        pendingFlush[key] = scope.launch {
            kotlinx.coroutines.delay(80)
            pendingFlush.remove(key)
            val t = b.text.toString()
            if (t.isNotBlank()) {
                _chat.emit(ChatItem("assistant", t, streaming = true, blockId = key, isReasoning = isReasoning))
            }
        }
    }
    // ------------------------------------------------------------- follow 事件路由

    private suspend fun onFollowItem(item: JsonObject) {
        val vType = item.str("type") ?: ""
        when (vType) {
            "snapshot" -> {
                val events = item["records"]?.let { r ->
                    (r as? JsonArray)?.mapNotNull { (it as? JsonObject)?.get("event") as? JsonObject }
                } ?: emptyList()
                val cursor = item.str("cursor")?.toIntOrNull() ?: -1
                val hasMore = item.str("hasMore") == "true"
                val cwd = (item["header"] as? JsonObject).str("cwd") ?: ""
                sessionCwd = cwd
                val evs = events.map { e ->
                    ChatTranscript.Event(
                        seq = e.int("seq") ?: 0,
                        type = e.str("type") ?: "",
                        time = e.long("time") ?: 0L,
                        data = e["data"] as? JsonObject ?: JsonObject(emptyMap()),
                    )
                }
                // 恢复 snapshot 中正在进行的流式 attempt（重进会话时正在生成的回复）
                val active = (item["assistantStream"] as? JsonObject)?.get("activeAttempt") as? JsonObject
                val attemptId = active.str("attemptId")
                val chunks = mutableListOf<Pair<Int, ChatTranscript.StreamChunk>>()
                (active?.get("chunks") as? JsonArray)?.forEachIndexed { i, c ->
                    val idx = (c as? JsonObject).int("index") ?: i
                    chunks += idx to ChatTranscript.parseChunk(c as JsonObject)
                }
                transcript.applySnapshot(
                    evs, cursor, hasMore, cwd, isResync = false,
                    activeAttemptId = attemptId,
                    activeTurn = active.int("turn") ?: 0,
                    activeStep = active.int("step") ?: 0,
                    activeChunks = chunks,
                )
                emitItemsChanged(force = true)
                saveCache()
            }
            "event" -> {
                val ev = item["event"] as? JsonObject ?: return
                val e = ChatTranscript.Event(
                    seq = ev.int("seq") ?: 0,
                    type = ev.str("type") ?: "",
                    time = ev.long("time") ?: 0L,
                    data = ev["data"] as? JsonObject ?: JsonObject(emptyMap()),
                )
                transcript.applyEvent(e)
                emitItemsChanged()
            }
            "assistant-stream" -> {
                val frame = item["frame"] as? JsonObject ?: return
                val attemptId = frame.str("attemptId") ?: return
                val turn = frame.int("turn") ?: 0
                val step = frame.int("step") ?: 0
                when (frame.str("type")) {
                    "start" -> {
                        transcript.applyStreamStarted(attemptId, turn, step)
                        emitItemsChanged()
                    }
                    "chunk" -> {
                        val chunk = ChatTranscript.parseChunk(frame)
                        if (transcript.applyChunk(attemptId, chunk.seqIndex, chunk)) emitItemsChanged()
                    }
                    "end" -> {
                        val outcome = frame["outcome"] as? JsonObject
                        val committed = outcome.str("kind") == "committed"
                        val cseq = outcome.int("seq")
                        transcript.applyStreamEnded(attemptId, committed, cseq)
                        emitItemsChanged(force = true)
                    }
                }
            }
            "session/status" -> {
                transcript.applyStatus(item.str("running") == "true")
                emitItemsChanged()
            }
        }
    }

    /** 渲染脏标记：delta 只置位，零开销。 */
    private val itemsDirty = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * 渲染泵：50ms（20fps）拉取一次 transcript.items() 推给 UI。
     *
     * DSH 的流式是「每字一帧」，实测 100~215 帧/秒。若每帧都更新 StateFlow，
     * Compose 会每秒重组上百次 → 主线程被 snapshot 系统淹没 → 表现为「卡住」。
     * 对齐 dsh-Go 的 StreamController + 帧驱动渲染：事件全收，UI 按帧刷新。
     */
    private fun startRenderPump() {
        if (renderPumpStarted.getAndSet(true)) return
        scope.launch {
            while (true) {
                kotlinx.coroutines.delay(50)
                if (itemsDirty.getAndSet(false)) {
                    runCatching { _itemsFlow.value = transcript.items() }
                }
                // 会话目录信号的旧流（可选保留）
                if (catalogSignalDirty.getAndSet(false)) {
                    _chat.tryEmit(ChatItem("assistant", "__ITEMS__", blockId = "signal"))
                }
            }
        }
    }

    private val renderPumpStarted = java.util.concurrent.atomic.AtomicBoolean(false)
    private val catalogSignalDirty = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * 标记 items 已变化（非阻塞：只置位，不做任何计算/发射）。
     * force=true 立即刷新一次（settle / turn-end 等关键节点，保证不延迟）。
     */
    private fun emitItemsChanged(force: Boolean = false) {
        itemsDirty.set(true)
        catalogSignalDirty.set(true)
        if (force) {
            itemsDirty.set(false)
            _itemsFlow.value = transcript.items()
        }
    }
}
