package com.dsh.remote.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.dsh.remote.SshKeyStore
import com.dsh.remote.gateway.ConnectionKind
import com.dsh.remote.gateway.ConnectionTester
import com.dsh.remote.gateway.detectConnectionKind
import com.dsh.remote.gateway.DshAccountSnapshot
import com.dsh.remote.gateway.DshSettingsSnapshot
import com.dsh.remote.gateway.GatewayEntry
import com.dsh.remote.gateway.GatewayRegistry
import com.dsh.remote.gateway.GatewaySession
import com.dsh.remote.gateway.LiveSession
import com.dsh.remote.net.GatewayHttpClient
import com.dsh.remote.net.MemoryCookieJar
import com.dsh.remote.ssh.SshTunnelConnector
import com.dsh.remote.store.SecureGatewayStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class GatewayViewModel(app: Application) : AndroidViewModel(app) {
    private val store = SecureGatewayStore(app)
    private val tester = ConnectionTester()
    private val prefs = app.getSharedPreferences("dsh-remote", android.content.Context.MODE_PRIVATE)

    /** 会话消息本地缓存（设置页可开关/改上限/清除） */
    val sessionCache = com.dsh.remote.gateway.SessionCache(app.applicationContext)

    var registry by mutableStateOf(store.load())
        private set

    var testReport by mutableStateOf<Map<String, ConnectionTester.TestReport>>(emptyMap())
        private set

    var testing by mutableStateOf<String?>(null)   // 正在测试的 entryId
        private set

    var activeSession by mutableStateOf<GatewaySession?>(null)
        private set

    /** 聊天页的活跃会话（隧道/登录/ready 全部完成） */
    var activeLive by mutableStateOf<LiveSession?>(null)
        private set

    /** 当前聊天页对应的连接名 */
    var activeEntryName by mutableStateOf("")
        private set

    /** 聊天页是否可见 */
    var inChat by mutableStateOf(false)
        private set

    /** 会话选择页可见 */
    var showPicker by mutableStateOf(false)
        private set

    /** 连接中的状态提示 */
    var connectingStatus by mutableStateOf<String?>(null)
        private set

    fun addSsh(
        name: String,
        sshHost: String,
        dshPath: String,
        remotePort: Int,
        localPort: Int,
        password: String = "",
        keyName: String = "",
        adopt: Boolean = false,
    ) {
        val entry = GatewayEntry(
            id = UUID.randomUUID().toString(),
            kind = ConnectionKind.SSH,
            name = name.trim(),
            sshHost = sshHost.trim(),
            dshPath = dshPath.trim(),
            remotePort = remotePort,
            localPort = localPort,
            password = password,
            keyName = keyName,
            adopt = adopt,
        )
        upsert(entry)
    }

    fun addGateway(name: String, url: String, launchToken: String) {
        val entry = GatewayEntry(
            id = UUID.randomUUID().toString(),
            kind = ConnectionKind.GATEWAY,
            name = name.trim(),
            url = url.trim(),
            launchToken = launchToken.trim(),
        )
        upsert(entry)
    }

    /**
     * 自动识别连接：填入一个地址，按形态判断是 SSH 网关还是 GATEWAY 直连，
     * 构造对应条目并持久化。返回新建条目，UI 可据此立即测试/连接。
     *
     * - http(s)://… / host:port/path       → GATEWAY（本地部署版）
     * - user@host[:port] / ssh://… / host  → SSH（客户端托管隧道版）
     */
    fun addAuto(name: String, input: String, launchToken: String = "", adopt: Boolean = false): GatewayEntry {
        val raw = input.trim()
        val kind = detectConnectionKind(raw)
        val entry = when (kind) {
            ConnectionKind.GATEWAY -> {
                val url = if (raw.startsWith("http://", true) || raw.startsWith("https://", true)) raw else "http://$raw"
                GatewayEntry(
                    id = UUID.randomUUID().toString(),
                    kind = ConnectionKind.GATEWAY,
                    name = name.trim().ifBlank { url },
                    url = url,
                    launchToken = launchToken.trim(),
                )
            }
            ConnectionKind.SSH -> {
                var s = raw.removePrefix("ssh://")
                // 分离可选的用户名/主机/端口；保留 user@host:port 原样给 sshHost
                val sshHost = s
                GatewayEntry(
                    id = UUID.randomUUID().toString(),
                    kind = ConnectionKind.SSH,
                    name = name.trim().ifBlank { sshHost },
                    sshHost = sshHost,
                    adopt = adopt,
                )
            }
        }
        upsert(entry)
        return entry
    }

    fun update(entry: GatewayEntry) = upsert(entry)

    fun delete(id: String) {
        registry = GatewayRegistry(registry.entries.filterNot { it.id == id })
        persist()
        if (activeLive?.entryId == id) leaveChat()
    }

    fun runTest(entry: GatewayEntry) {
        viewModelScope.launch {
            testing = entry.id
            val report = when (entry.kind) {
                ConnectionKind.SSH -> tester.testSsh(entry)
                ConnectionKind.GATEWAY -> tester.testGateway(entry)
            }
            testReport = testReport + (entry.id to report)
            testing = null
            upsert(entry.copy(lastTestedAt = System.currentTimeMillis(), lastTestSummary = report.summary))
        }
    }

    /**
     * 连接并进入聊天：SSH → 隧道+token→cookie；Gateway → token→cookie。
     * 全部成功后建 LiveSession（mux ready + follow）。
     */
    fun connectAndChat(entry: GatewayEntry, freshSession: Boolean = true) {
        // 已连上就不重复连；但只有「已就绪」才算，正在连/连接卡死时允许重入：
        // 否则启动时的自动重连一旦挂住（SSH 无响应），点“连接”会永久没反应。
        if (activeLive != null) return
        connectJob?.cancel()
        connectingStatus = "连接中…"
        activeEntryName = entry.name
        inChat = true
        connectJob = viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                var localPort = 0
                var hostHeader = ""
                var baseUrl: String? = null
                val cookieJar = MemoryCookieJar()
                cookieJarHolder = cookieJar
                var tunnel: SshTunnelConnector? = null
                when (entry.kind) {
                    ConnectionKind.SSH -> {
                        val connector = SshTunnelConnector(
                            sshHost = entry.sshHost,
                            dshPath = entry.dshPath,
                            remotePortRequested = entry.remotePort,
                            password = entry.password,
                            keyName = entry.keyName,
                            adopt = entry.adopt,
                        )
                        tunnel = connector
                        connectingStatus = "SSH 隧道建立中…"
                        val (lp, remotePort) = connector.establishTunnel()
                        localPort = lp
                        hostHeader = "127.0.0.1:$remotePort"
                        connectingStatus = "token 兑换中…"
                        val token = connector.fetchLaunchToken(remotePort)
                        val http = GatewayHttpClient(cookieJar, hostHeader = hostHeader)
                        if (token == null || !http.exchangeTokenForCookie("http://127.0.0.1:$lp", token, hostHeader)) {
                            connectingStatus = "token 兑换失败：${connector.lastFetchDebug}"
                            connector.close()
                            kotlinx.coroutines.delay(2500)
                            inChat = false
                            connectingStatus = null
                            return@launch
                        }
                    }
                    ConnectionKind.GATEWAY -> {
                        val host = java.net.URI(entry.url).host ?: ""
                        hostHeader = host
                        baseUrl = entry.url.trim().trimEnd('/')
                        val http = GatewayHttpClient(cookieJar)
                        connectingStatus = "token 兑换中…"
                        if (entry.launchToken.isBlank() ||
                            !http.exchangeTokenForCookie(entry.url, entry.launchToken, host)) {
                            connectingStatus = "token 兑换失败（过期则重新获取启动 URL）"
                            kotlinx.coroutines.delay(2500)
                            inChat = false
                            connectingStatus = null
                            return@launch
                        }
                        update(entry.copy(launchToken = ""))   // 落盘 token 即刻清空
                        runtimeLaunchToken = entry.launchToken  // 仅内存保留，供本次会话内自动重连重兑；不落盘
                    }
                }
                connectingStatus = "建立会话…"
                // 先声明再赋值：refreshLink 里需要回头更新 live.hostHeader（端口变化时）
                lateinit var live: LiveSession
                live = LiveSession(
                    entry.id, localPort, hostHeader, cookieJar, tunnel, baseUrl, sessionCache,
                    refreshLink = refreshLink@{
                        when (entry.kind) {
                            ConnectionKind.SSH -> {
                                val connector = tunnel ?: return@refreshLink false
                                val remotePortBefore = connector.currentRemotePort()
                                // 只有 SSH 会话真的死了才需要重建隧道 + 重新拿 token。
                                // 纯 WS 断开（EOF/ping 超时）情况下 SSH 和 cookie 都还有效，
                                // 此时再兑换一次 token 反而会挥霍凭证 → beforeReconnect 失败 → 重连死循环。
                                val wasAlive = connector.isAlive()
                                if (!connector.ensureAlive { /* 状态由 status 流展示 */ }) {
                                    return@refreshLink false
                                }
                                // 网关可能已经重启并换了端口（旧 cookie 绑定的 authority 随之失效）。
                                // 端口变了 → 必须重新拉 token 并用新的 Host 头兑换 cookie。
                                val portChanged = connector.currentRemotePort() != remotePortBefore
                                if (wasAlive && !portChanged) return@refreshLink true   // SSH 没死且端口没变：沿用现有 cookie
                                val token = connector.fetchLaunchToken(connector.currentRemotePort())
                                if (token.isNullOrBlank()) {
                                    // 拿不到新 token 时不要贸然继续：沿用旧 cookie 只会得到 403
                                    connectingStatus = "网关 token 不可用，正在重试…"
                                    return@refreshLink portChanged.not()
                                }
                                val newHostHeader = "127.0.0.1:${connector.currentRemotePort()}"
                                // hostHeader 是构造参数（val），端口变了要用新的 authority 头
                                val http = GatewayHttpClient(cookieJar, hostHeader = newHostHeader)
                                if (!http.exchangeTokenForCookie(
                                        "http://127.0.0.1:${connector.boundLocalPort()}",
                                        token, newHostHeader,
                                    )
                                ) {
                                    return@refreshLink false
                                }
                                // mux/rpc 每次建连都读 hostHeader，端口变了必须同步，
                                // 否则 Host fence 会用旧 authority 校验 → 403
                                if (live.hostHeader != newHostHeader) {
                                    android.util.Log.i("DshVM", "remote port changed → hostHeader=$newHostHeader")
                                    live.hostHeader = newHostHeader
                                }
                                true
                            }
                            ConnectionKind.GATEWAY -> {
                                val host = java.net.URI(entry.url).host ?: ""
                                val http = GatewayHttpClient(cookieJar)
                                // launchToken 用完即清（不落盘），这里用内存副本尝试重兑；
                                // 网关重启导致 token 失效时，提示用户重新获取（无持久化 token 可用）
                                val token = runtimeLaunchToken
                                if (token.isNullOrBlank()) return@refreshLink true // 沿用未过期 cookie
                                val ok = http.exchangeTokenForCookie(entry.url, token, host)
                                if (!ok) {
                                    connectingStatus = "会话凭证已失效，请重新获取 token"
                                }
                                ok
                            }
                        }
                    },
                )
                // 由 LiveSession.startReady 统一按 baseUrl 构造 rpc（GATEWAY 直连需保留挂载前缀）
                // 仅建 ready 代际（不打开具体会话）：mux.start + ready 等待
                // startReady 失败自动重试一次（mux 刚起时偶发未就绪），再失败才退出
                var ok = live.startReady()
                if (!ok) {
                    connectingStatus = "连接重试中…"
                    kotlinx.coroutines.delay(2000)
                    ok = live.startReady()
                }
                if (!ok) {
                    connectingStatus = live.status.value
                    live.close()
                    kotlinx.coroutines.delay(2500)
                    inChat = false
                    connectingStatus = null
                    return@launch
                }
                activeLive = live
                prefs.edit().putString("lastEntryId", entry.id).apply()
                _lastEntry = entry
                showPicker = false
                // 若上次打开的会话已有本地缓存，先秒开展示（0 等待消掉 connectingStatus），后台再校验列表与增量
                val savedSid = prefs.getString("lastSessionId_${entry.id}", null)
                if (!savedSid.isNullOrBlank() && live.hasCachedSession(savedSid)) {
                    connectingStatus = null
                    val openedCached = withTimeoutOrNull(25_000) {
                        live.openSession(savedSid, onLocalReady = { connectingStatus = null })
                    } ?: false
                    if (openedCached && live.sessionId.isNotBlank()) {
                        refreshPermission()
                    }
                } else {
                    connectingStatus = null
                    val list = runCatching { live.listSessions() }.getOrDefault(emptyList())
                    val archivedIds = live.workspaceState.value.archivedIds
                    val activeList = list.filter { it.sessionId !in archivedIds }
                    val savedSummary = if (!savedSid.isNullOrBlank()) list.firstOrNull { it.sessionId == savedSid } else null
                    val targetSid = when {
                        savedSummary != null && !savedSummary.blank && (savedSummary.turns > 0 || activeList.none { it.turns > 0 }) -> savedSid
                        else -> activeList.firstOrNull { !it.blank && it.turns > 0 }?.sessionId
                            ?: activeList.firstOrNull { !it.blank }?.sessionId
                            ?: activeList.firstOrNull()?.sessionId
                            ?: list.firstOrNull()?.sessionId
                    }
                    val opened = withTimeoutOrNull(25_000) {
                        live.openSession(targetSid, onLocalReady = { connectingStatus = null })
                    } ?: false
                    if (opened && live.sessionId.isNotBlank()) {
                        prefs.edit().putString("lastSessionId_${entry.id}", live.sessionId).apply()
                        refreshPermission()
                    }
                }
                connectingStatus = null
                // 模型目录、权限预设与服务端会话配置在后台静默拉取
                viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    if (live.fetchModelCatalog()) {
                        modelCatalog.value = live.modelCatalog.value
                        defaultModel.value = live.defaultModel.value
                        currentModel.value = live.currentModel.value
                    }
                    runCatching { live.fetchPermissionCatalog() }
                    live.fetchDshSettings()?.let { raw ->
                        val parsed = DshSettingsSnapshot.parse(raw)
                        dshSettings = parsed
                        parsed.busyEnterMode()?.let { promptMode = it }
                    }
                }
            } catch (e: Exception) {
                connectingStatus = "连接失败：${e.message ?: e.javaClass.simpleName}"
                kotlinx.coroutines.delay(3000)
                inChat = false
                connectingStatus = null
            }
        }
    }

    @Volatile private var cookieJarHolder: MemoryCookieJar? = null
    /** 当前连接尝试的 job：重复点“连接”时取消上一次，避免旧尝试把状态写回去。 */
    private var connectJob: Job? = null
    /** GATEWAY 启动 token 的内存副本（仅本次会话，绝不落盘）：断线重连时重兑 cookie 用。 */
    @Volatile private var runtimeLaunchToken: String? = null

    /** 菜单动作的一次性反馈（成功/失败原因），选择页以 toast 显示。 */
    var actionMessage by mutableStateOf<String?>(null)
        private set
    /** 反馈里带「撤销」时指向的会话 id（归档后恢复用）。 */
    var actionUndo by mutableStateOf<String?>(null)
        private set

    /** 归档被「仍有工作在跑」拒绝时，交给选择页弹「停止并归档」确认。 */
    var archiveConfirm by mutableStateOf<LiveSession.ActiveArchive?>(null)
        private set
    var archiveConfirmBusy by mutableStateOf(false)
        private set

    fun clearActionMessage() { actionMessage = null; actionUndo = null }

    fun showCopiedSessionId() { actionMessage = "Session ID 已复制"; actionUndo = null }

    /** 统一处理 Host 返回的 ActionResult（失败提示 / 活动确认）。 */
    private fun report(
        result: LiveSession.ActionResult,
        okMessage: String? = null,
        undoSessionId: String? = null,
    ) {
        when (result) {
            is LiveSession.ActionResult.Ok -> {
                actionMessage = okMessage
                actionUndo = if (okMessage != null) undoSessionId else null
            }
            is LiveSession.ActionResult.Fail -> {
                actionMessage = result.text
                actionUndo = null
            }
            is LiveSession.ActionResult.Active -> archiveConfirm = result.info
        }
    }

    fun renameSession(sid: String, title: String) {
        val live = activeLive ?: return
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            report(live.renameSession(sid, title))
        }
    }

    fun setPinned(sid: String, pin: Boolean) {
        val live = activeLive ?: return
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            report(live.pinSession(sid, pin), if (pin) "已置顶" else "已取消置顶")
        }
    }

    /** 普通归档不带 stopActivity：Host 列出仍在跑的工作时由 UI 询问后再提交。 */
    fun archiveSession(sid: String, title: String) {
        val live = activeLive ?: return
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val result = live.archiveSession(sid, stopActivity = false)
            if (result is LiveSession.ActionResult.Active) {
                archiveConfirm = result.info.copy(sessionId = sid, title = title)
            } else {
                report(result, "会话已归档", sid)
            }
        }
    }

    /** 「停止并归档」确认：Host 先停工作再落归档集合。 */
    fun confirmStopAndArchive() {
        val info = archiveConfirm ?: return
        val live = activeLive ?: return
        archiveConfirmBusy = true
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val result = live.archiveSession(info.sessionId, stopActivity = true)
            archiveConfirmBusy = false
            if (result !is LiveSession.ActionResult.Active) archiveConfirm = null
            report(result, "已停止并归档", info.sessionId)
        }
    }

    fun dismissArchiveConfirm() { archiveConfirm = null; archiveConfirmBusy = false }

    /** 归档成功后的「撤销」。 */
    fun undoArchive(sid: String) {
        val live = activeLive ?: return
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            report(live.unarchiveSession(sid), "已恢复会话")
        }
    }

    fun unarchiveSession(sid: String) = undoArchive(sid)

    fun forkSession(sid: String) {
        val live = activeLive ?: return
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            report(live.forkSession(sid), "已创建分支会话")
        }
    }

    fun openInApp(cwd: String, app: LiveSession.OpenApp) {
        val live = activeLive ?: return
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            report(live.openInApp(cwd, app), "已在 ${app.name} 中打开")
        }
    }
    private var _lastEntry: GatewayEntry? = null

    init {
        // 启动即自动重连上次的网关（成功 → 会话选择页；失败留在列表页）。
        // 仅当上次正常退出（不是被杀）时跳过重连：手动断开已清 lastEntryId。
        val lastId = prefs.getString("lastEntryId", null)
        val entry = registry.entries.firstOrNull { it.id == lastId }
        if (entry != null) {
            _lastEntry = entry
            connectAndChat(entry)
        }
    }

    /** 更新条目并保持连接状态（供编辑对话框调用）。 */
    fun updateLive(entry: GatewayEntry) {
        update(entry)
        // 若正在连接/已连接，关闭旧连接（端口/token 可能变了）由用户手动重连
        if (activeLive?.entryId == entry.id) {
            activeLive?.close()
            activeLive = null
            inChat = false
            showPicker = false
        }
    }

    /** 会话页返回 = 断开连接并回到网关列表（只有这里会断开）。 */
    fun disconnectAndReturn() {
        inChat = false
        showPicker = false
        connectingStatus = null
        val prev = activeLive
        activeLive = null
        prev?.close()
        runtimeLaunchToken = null
        modelCatalog.value = null
        defaultModel.value = null
        currentModel.value = null
        permission.value = null
        prefs.edit().remove("lastEntryId").apply()   // 手动断开后不再自动重连
    }

    /** 聊天页返回 = 回到会话选择页（保持连接）。 */
    fun leaveChat() {
        showPicker = true
    }

    /**
     * 应用回到前台：对活跃会话做无感链路自愈。
     * 退后台期间 WebSocket 被系统断开、SSH 会话可能被回收，回到前台主动在后台静默探测并恢复；
     * 重连过程完全静默，不弹报错 Toast 打扰用户（DshMux 后台重连循环会持续自愈并自动 resync）。
     */
    private var resumeJob: kotlinx.coroutines.Job? = null
    fun onAppResumed() {
        val live = activeLive ?: return
        if (!inChat) return
        // 合并短时间内多次 resume，避免重复自愈
        resumeJob?.cancel()
        resumeJob = viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { live.resumeHealthy() }
        }
    }

    /** 从 picker 打开历史会话（含历史回放） */
    // 切会话串行化：用户快速点多个会话时，只保留最后一次，取消正在进行的旧切换，
    // 否则两个 openSession 并发会互相取消对方的 follow、抢 sessionId，页面卡住没反应
    private var switchJob: kotlinx.coroutines.Job? = null
    /** 切换代际：每次点会话 +1；被更新的切换取代的旧任务直接返回，不动任何状态，
     *  避免旧任务的 finally 把新切换的加载提示清掉、或把用户带回选择页 */
    private var switchGeneration = 0
    /** 模型列表（DSH modelCatalog），点「选择模型」时拉取 */
    val modelCatalog = kotlinx.coroutines.flow.MutableStateFlow<List<LiveSession.ModelOption>?>(null)
    /** 服务端默认模型（DSH modelCatalog.default） */
    val defaultModel = kotlinx.coroutines.flow.MutableStateFlow<LiveSession.ModelSelection?>(null)
    /** 当前模型（默认取 catalog 的 default，切换后更新） */
    val currentModel = kotlinx.coroutines.flow.MutableStateFlow<LiveSession.ModelSelection?>(null)
    /** 收藏模型列表（provider/modelId），本地持久化 */
    var favouriteModelIds by mutableStateOf<Set<String>>(
        prefs.getStringSet("favourite_models", emptySet())?.toSet().orEmpty()
    )
        private set
    /** 会话模式：queue 排队 / steer 打断（prompt 投递方式） */
    var promptMode by mutableStateOf("queue")
        private set

    fun toggleFavouriteModel(provider: String, modelId: String) {
        val key = "$provider/$modelId"
        val next = if (key in favouriteModelIds) favouriteModelIds - key else favouriteModelIds + key
        favouriteModelIds = next
        prefs.edit().putStringSet("favourite_models", next).apply()
    }

    fun loadModelCatalog() {
        val live = activeLive ?: return
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            if (live.fetchModelCatalog()) {
                modelCatalog.value = live.modelCatalog.value
                defaultModel.value = live.defaultModel.value
                currentModel.value = live.currentModel.value
            } else {
                val err = live.lastModelError
                if (!err.isNullOrBlank()) {
                    actionMessage = "加载模型列表失败：$err"
                    actionUndo = null
                }
            }
            runCatching { live.fetchPermissionCatalog() }
            live.fetchDshSettings()?.let { raw ->
                val parsed = DshSettingsSnapshot.parse(raw)
                dshSettings = parsed
                parsed.busyEnterMode()?.let { promptMode = it }
            }
        }
    }

    fun selectModel(provider: String, model: String, reasoningEffort: String? = null) {
        val live = activeLive ?: return
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            if (live.selectModel(provider, model, reasoningEffort)) {
                currentModel.value = live.currentModel.value
            } else {
                actionMessage = "切换模型失败：${live.lastModelError ?: "请确认网关连接与模型配置"}"
                actionUndo = null
            }
        }
    }

    /** 切换服务器端投递方式（ui-conversation.busyEnter: queue / steer）。 */
    fun togglePromptMode() {
        val next = if (promptMode == "steer") "queue" else "steer"
        setPromptMode(next)
    }

    @JvmName("applyPromptMode")
    fun setPromptMode(mode: String) {
        val live = activeLive ?: return
        val normalized = if (mode == "steer") "steer" else "queue"
        val prev = promptMode
        promptMode = normalized
        live.promptMode = normalized
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val rev = dshSettings?.find("ui-conversation")?.revision
            val ok = live.setBusyEnterMode(normalized, rev)
            if (ok) {
                refreshDshSettings(announceChange = false)
            } else {
                // 若远端未挂载 ui-conversation namespace 则仍保留本次连接级 mode，仅在真正写拒时提示
                live.fetchDshSettings()?.let { raw ->
                    val parsed = DshSettingsSnapshot.parse(raw)
                    dshSettings = parsed
                    if (parsed.find("ui-conversation") != null) {
                        promptMode = parsed.busyEnterMode() ?: prev
                        live.promptMode = promptMode
                        actionMessage = "投递方式写入服务端失败"
                        actionUndo = null
                    }
                }
            }
        }
    }

    /** 当前会话权限（DSH permission preset），GatewayApp 收集 live.permissionFlow 后同步到这里 */
    val permission = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    /** 切换当前会话权限（通过 DSH /permission 命令提交服务器端并等待投影确认）。 */
    fun setPermission(preset: String) {
        val live = activeLive ?: return
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            if (live.setPermission(preset)) {
                permission.value = live.permissionFlow.value
            } else {
                actionMessage = "切换权限失败，请确认会话已就绪"
                actionUndo = null
            }
        }
    }

    /** 同步当前权限到 permission 流（切会话后 GatewayApp 调用） */
    fun refreshPermission() {
        permission.value = activeLive?.permissionFlow?.value
    }

    // ---- 缓存设置（设置页“缓存”分组用） ----
    var cacheEnabled by mutableStateOf(sessionCache.isEnabled)
        private set
    var cacheMaxSessions by mutableStateOf(sessionCache.maxSessions)
        private set
    var cacheUsageText by mutableStateOf(sessionCache.usageText())
        private set

    fun updateCacheEnabled(enabled: Boolean) {
        sessionCache.isEnabled = enabled
        cacheEnabled = enabled
        if (!enabled) sessionCache.clearAll()
        cacheUsageText = sessionCache.usageText()
    }

    fun updateCacheMaxSessions(max: Int) {
        sessionCache.maxSessions = max
        cacheMaxSessions = max
        cacheUsageText = sessionCache.usageText()
    }

    fun clearCache() {
        sessionCache.clearAll()
        cacheUsageText = sessionCache.usageText()
    }

    fun refreshCacheUsage() {
        cacheUsageText = sessionCache.usageText()
    }

    // ---- DSH 设置 / 账号：实时网关同步 ----
    /** settings/describe 的原始投影；每次 describe / 远端文档变更都会替换。 */
    var dshSettings by mutableStateOf<DshSettingsSnapshot.Value?>(null)
        private set
    /** account/getState + getProfile + getBalance 合并后的客户端安全投影。 */
    var dshAccount by mutableStateOf<DshAccountSnapshot.Value?>(null)
        private set
    /** 设置页拉取状态：idle / 同步中… / 已同步 HH:mm / 离线（…） */
    var settingsSyncStatus by mutableStateOf("未连接网关")
        private set
    /** 远端设置被别处修改时展示的横幅，用户点“重新加载”后清除。 */
    var settingsChangedElsewhere by mutableStateOf(false)
        private set
    private var settingsWatchDispose: (() -> Unit)? = null
    private var settingsFetchJob: Job? = null
    @Volatile private var settingsFetchGeneration = 0

    /** 进入设置页：拉一次 + 订阅 settings/document-updated 等事件；重复进入不会叠加订阅。 */
    fun startSettingsSync() {
        val live = activeLive ?: run {
            settingsSyncStatus = "离线（显示本地快照，可能过期）"
            return
        }
        settingsWatchDispose?.invoke()
        settingsWatchDispose = live.watchSettingsChanges {
            settingsChangedElsewhere = true
            refreshDshSettings(announceChange = false)
            refreshDshAccount()
        }
        refreshDshSettings()
        refreshDshAccount()
    }

    fun stopSettingsSync() {
        settingsWatchDispose?.invoke()
        settingsWatchDispose = null
    }

    /** 用户点横幅“重新加载”或下拉刷新。 */
    fun refreshDshSettings(announceChange: Boolean = true): Boolean {
        val live = activeLive ?: run {
            settingsSyncStatus = "离线（显示本地快照，可能过期）"
            return false
        }
        settingsFetchJob?.cancel()
        val gen = ++settingsFetchGeneration
        settingsFetchJob = viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            settingsSyncStatus = "同步中…"
            val raw = live.fetchDshSettings()
            if (gen != settingsFetchGeneration) return@launch
            if (raw == null) {
                settingsSyncStatus = "当前网关不支持 DSH 设置（无 settings provider）"
            } else {
                val parsed = DshSettingsSnapshot.parse(raw)
                dshSettings = parsed
                parsed.busyEnterMode()?.let {
                    promptMode = it
                    live.promptMode = it
                }
                val refs = parsed.namespaces.flatMap { ns ->
                    ns.value.entries.mapNotNull { (_, v) ->
                        (v as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
                    }.filter { it.matches(Regex("^[A-Za-z_][A-Za-z0-9_]{2,}$")) }
                }.distinct()
                if (refs.isNotEmpty()) {
                    val creds = live.describeCredentials(refs)
                    if (creds.isNotEmpty()) dshCredentials = creds
                }
                settingsSyncStatus = "已同步 · ${java.text.SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())}"
                if (announceChange) settingsChangedElsewhere = false
            }
        }
        return true
    }

    var dshCredentials by mutableStateOf<Map<String, LiveSession.CredentialStatus>>(emptyMap())
        private set
    var settingsSaving by mutableStateOf(false)
        private set

    fun mutateDshSetting(
        ns: String,
        path: List<String>,
        value: kotlinx.serialization.json.JsonElement? = null,
        unset: Boolean = false,
    ) {
        val live = activeLive ?: return
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            settingsSaving = true
            try {
                val rev = dshSettings?.find(ns)?.revision
                val r = live.mutateSetting(ns, path, value, unset, rev)
                r.onSuccess {
                    refreshDshSettings(announceChange = false)
                    actionMessage = if (unset) "已恢复默认配置" else "设置已保存"
                    actionUndo = null
                }.onFailure { e ->
                    refreshDshSettings(announceChange = false)
                    actionMessage = "保存失败：${e.message ?: e.javaClass.simpleName}"
                    actionUndo = null
                }
            } finally {
                settingsSaving = false
            }
        }
    }

    fun saveCredential(ref: String, secret: String) {
        val live = activeLive ?: return
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            live.setCredential(ref, secret).onSuccess {
                dshCredentials = dshCredentials + live.describeCredentials(listOf(ref))
                refreshDshSettings(announceChange = false)
                actionMessage = "凭据 $ref 已保存"
                actionUndo = null
            }.onFailure { e ->
                actionMessage = "凭据保存失败：${e.message}"
                actionUndo = null
            }
        }
    }

    fun clearCredential(ref: String) {
        val live = activeLive ?: return
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            live.unsetCredential(ref).onSuccess {
                dshCredentials = dshCredentials + live.describeCredentials(listOf(ref))
                refreshDshSettings(announceChange = false)
                actionMessage = "凭据 $ref 已清除"
                actionUndo = null
            }.onFailure { e ->
                actionMessage = "凭据清除失败：${e.message}"
                actionUndo = null
            }
        }
    }

    fun refreshDshAccount() {
        val live = activeLive ?: return
        settingsChangedElsewhere = false
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val state = live.fetchAccountState()
            val (profile, balance) = live.fetchAccountDetails()
            dshAccount = DshAccountSnapshot.parse(state, profile, balance)
        }
    }

    /** 用户已看到“别处已更新”提示：清横幅，下次事件再亮。 */
    fun clearSettingsChangeNotice() {
        settingsChangedElsewhere = false
    }

    /** 通用一次性提示（toast），复用 GatewayApp 的 actionMessage 通道。 */
    fun toast(text: String) {
        actionMessage = text
        actionUndo = null
    }

    fun openDshSettingsDocument() {
        val live = activeLive ?: return
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val ok = live.openDshSettingsDocument()
            actionMessage = if (ok) "已在宿主机打开设置文档" else "打开设置文档失败（宿主机没有可用编辑器？）"
            actionUndo = null
        }
    }

    override fun onCleared() {
        stopSettingsSync()
        super.onCleared()
    }

    /** 正在切换到的会话 id：点下行立刻高亮+转圈（先反馈），切完/失败后清掉 */
    var switchingSessionId by mutableStateOf<String?>(null)
        private set
    fun openHistorical(sessionId: String) {
        val live = activeLive ?: return
        showPicker = false
        // 已在当前会话且内容非空：无需重置重建，仅后台静默确保链路健康
        if (sessionId == live.sessionId && live.itemsFlow.value.isNotEmpty() && switchingSessionId == null) {
            viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { live.resumeHealthy() }
            }
            return
        }
        val hasCached = live.hasCachedSession(sessionId)
        if (!hasCached) {
            switchingSessionId = sessionId
        }
        switchJob?.cancel()
        val gen = ++switchGeneration
        switchJob = viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            connectingStatus = null
            try {
                val ok = withTimeoutOrNull(60_000) {
                    live.openSession(
                        sid = sessionId,
                        onLocalReady = {
                            if (gen == switchGeneration) {
                                switchingSessionId = null
                                connectingStatus = null
                            }
                        },
                    )
                } ?: false
                if (gen != switchGeneration) return@launch
                connectingStatus = null
                switchingSessionId = null
                if (!ok && !hasCached) {
                    actionMessage = "加载会话失败：${live.status.value}（可点左侧会话重试）"
                    actionUndo = null
                } else {
                    prefs.edit().putString("lastSessionId_${live.entryId}", sessionId).apply()
                    refreshPermission()
                }
            } finally {
                // 只有当前这一代切换才清状态（被取代的旧任务不动，避免抹掉新切换的提示）
                if (gen == switchGeneration) {
                    switchingSessionId = null
                    connectingStatus = null
                }
            }
        }
    }

    /** 新建会话并进入聊天 */
    fun startNewSession() {
        val live = activeLive ?: return
        showPicker = false
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            connectingStatus = null
            val ok = live.openSession(null)
            if (!ok) {
                actionMessage = "新建会话失败：${live.status.value}"
                actionUndo = null
            } else if (live.sessionId.isNotBlank()) {
                prefs.edit().putString("lastSessionId_${live.entryId}", live.sessionId).apply()
                refreshPermission()
            }
        }
    }

    fun sendPrompt(text: String, images: List<LiveSession.OutImage> = emptyList()) {
        val live = activeLive ?: return
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { live.prompt(text, images) }
                .onFailure { e ->
                    android.util.Log.e("DshPrompt", "prompt failed", e)
                    // 发送失败 → 聊天流里可见的错误提示 + 保留原文供重发
                    live.notifySendFailed(text, images, e.message ?: e.javaClass.simpleName)
                }
        }
    }

    fun cancelRun() {
        val live = activeLive ?: return
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { live.cancel() }
        }
    }

    // ---- 官方交互卡片（提问 / 计划审查 / 审批 / 行动卡） ----
    // UI 直接从 activeLive.cardsFlow 订阅：卡片投影随会话走，不另存副本。

    /** 回答一张提问卡。 */
    fun answerCard(callId: String, items: List<com.dsh.remote.gateway.DshCards.AnswerItem>) {
        val live = activeLive ?: return
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val ok = live.answerQuestion(callId, items)
            if (!ok) {
                actionMessage = "回答提交失败，请重试"
                actionUndo = null
            }
        }
    }

    /** 执行行动卡动作（接受 / 忽略等）。 */
    fun actOnCard(callId: String, verb: String) {
        val live = activeLive ?: return
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val ok = live.actOnCard(callId, verb)
            if (!ok) {
                actionMessage = "操作失败，请重试"
                actionUndo = null
            }
        }
    }

    /** 回答工具越权审批请求（允许一次 / 拒绝）。 */
    fun respondApproval(eventId: String, allow: Boolean) {
        val live = activeLive ?: return
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val ok = live.respondApproval(eventId, allow)
            if (!ok) {
                actionMessage = "审批提交失败，请重试"
                actionUndo = null
            }
        }
    }

    fun importSshKey(name: String, pem: String): Boolean {
        return runCatching { SshKeyStore.importKey(name, pem) }.isSuccess
    }

    fun listSshKeys(): List<String> = SshKeyStore.listKeys().map { it.name }

    private fun upsert(entry: GatewayEntry) {
        val others = registry.entries.filterNot { it.id == entry.id || it.name.equals(entry.name, ignoreCase = true) }
        registry = GatewayRegistry(others + entry)
        persist()
    }

    private fun persist() { store.save(registry) }
}
