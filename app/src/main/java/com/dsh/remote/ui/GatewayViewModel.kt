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
import com.dsh.remote.gateway.GatewayEntry
import com.dsh.remote.gateway.GatewayRegistry
import com.dsh.remote.gateway.GatewaySession
import com.dsh.remote.gateway.LiveSession
import com.dsh.remote.net.GatewayHttpClient
import com.dsh.remote.net.MemoryCookieJar
import com.dsh.remote.ssh.SshTunnelConnector
import com.dsh.remote.store.SecureGatewayStore
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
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

    fun addSsh(name: String, sshHost: String, dshPath: String, remotePort: Int, localPort: Int, password: String = "", keyName: String = "") {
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
        if (inChat) return
        connectingStatus = "连接中…"
        activeEntryName = entry.name
        inChat = true
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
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
                        update(entry.copy(launchToken = ""))   // cookie 已到手，token 即刻清空
                    }
                }
                connectingStatus = "建立会话…"
                val live = LiveSession(entry.id, localPort, hostHeader, cookieJar, tunnel, baseUrl, sessionCache)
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
                connectingStatus = null
                activeLive = live
                showPicker = true
                prefs.edit().putString("lastEntryId", entry.id).apply()
                _lastEntry = entry
                showPicker = true   // 自动重连后默认进入选择会话页
            } catch (e: Exception) {
                connectingStatus = "连接失败：${e.message ?: e.javaClass.simpleName}"
                kotlinx.coroutines.delay(3000)
                inChat = false
                connectingStatus = null
            }
        }
    }

    @Volatile private var cookieJarHolder: MemoryCookieJar? = null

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
        activeLive?.close()
        activeLive = null
        inChat = false
        showPicker = false
        connectingStatus = null
        prefs.edit().remove("lastEntryId").apply()   // 手动断开后不再自动重连
    }

    /** 聊天页返回 = 回到会话选择页（保持连接）。 */
    fun leaveChat() {
        showPicker = true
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
    /** 当前模型（默认取 catalog 的 default，切换后更新） */
    val currentModel = kotlinx.coroutines.flow.MutableStateFlow<LiveSession.ModelSelection?>(null)
    /** 会话模式：queue 排队 / steer 打断（prompt 投递方式） */
    var promptMode by mutableStateOf("queue")
        private set

    fun loadModelCatalog() {
        val live = activeLive ?: return
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            if (live.fetchModelCatalog()) {
                modelCatalog.value = live.modelCatalog.value
                currentModel.value = live.currentModel.value
            }
        }
    }

    fun selectModel(provider: String, model: String) {
        val live = activeLive ?: return
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            if (live.selectModel(provider, model)) {
                currentModel.value = live.currentModel.value
            }
        }
    }

    fun togglePromptMode() {
        val live = activeLive
        promptMode = if (promptMode == "steer") "queue" else "steer"
        live?.promptMode = promptMode
    }

    /** 当前会话权限（DSH permission preset），GatewayApp 收集 live.permissionFlow 后同步到这里 */
    val permission = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    /** 切换当前会话权限（read-only / workspace-write / danger-full-access / auto） */
    fun setPermission(preset: String) {
        val live = activeLive ?: return
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            if (live.setPermission(preset)) {
                permission.value = live.permissionFlow.value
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

    /** 正在切换到的会话 id：点下行立刻高亮+转圈（先反馈），切完/失败后清掉 */
    var switchingSessionId by mutableStateOf<String?>(null)
        private set
    fun openHistorical(sessionId: String) {
        val live = activeLive ?: return
        showPicker = false
        switchingSessionId = sessionId
        switchJob?.cancel()
        val gen = ++switchGeneration
        switchJob = viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            connectingStatus = "加载会话历史…"
            try {
                // 整个切换最多 60 秒，超时即失败，绝不无限卡在“加载会话历史…”
                val ok = withTimeoutOrNull(60_000) { live.openSession(sessionId) } ?: false
                if (gen != switchGeneration) return@launch
                connectingStatus = null
                if (!ok) {
                    inChat = false
                    connectingStatus = live.status.value
                    kotlinx.coroutines.delay(2500)
                    connectingStatus = null
                    showPicker = true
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
            connectingStatus = "新建会话…"
            val ok = live.openSession(null)
            connectingStatus = null
            if (!ok) {
                inChat = false
                connectingStatus = live.status.value
                kotlinx.coroutines.delay(2500)
                connectingStatus = null
                showPicker = true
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
