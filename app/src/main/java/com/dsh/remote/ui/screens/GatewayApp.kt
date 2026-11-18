package com.dsh.remote.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.dsh.remote.gateway.ConnectionKind
import com.dsh.remote.gateway.ConnectionTester
import com.dsh.remote.gateway.detectConnectionKind
import com.dsh.remote.gateway.GatewayEntry
import com.dsh.remote.gateway.LiveSession
import com.dsh.remote.ui.GatewayViewModel
import com.dsh.remote.ui.screens.chat.ChatMode
import com.dsh.remote.ui.screens.chat.ChatReplicaActions
import com.dsh.remote.ui.screens.chat.ChatReplicaUiState
import com.dsh.remote.ui.screens.chat.GatewayChatReplicaDataSource
import com.dsh.remote.ui.screens.chat.ReplicaAccount
import com.dsh.remote.ui.screens.chat.ReplicaFolder
import com.dsh.remote.ui.screens.chat.ReplicaSession
import com.dsh.remote.ui.screens.chat.DshSettingsUiState
import com.dsh.remote.ui.screens.chat.RemoteMessageList
import com.dsh.remote.ui.screens.chat.LinkBlue
import com.dsh.remote.ui.screens.chat.ModelSelectorSheet
import com.dsh.remote.ui.screens.chat.ReplicaRightSidebar
import com.dsh.remote.ui.screens.chat.SessionFeedbackDialog
import com.dsh.remote.ui.screens.chat.SettingsScreen
import com.dsh.remote.ui.screens.chat.SurfaceWhite
import com.dsh.remote.ui.screens.chat.TextGray
import com.dsh.remote.ui.screens.chat.TextWhite
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 网关注册表主界面（学 Hermes Desktop Settings → Gateways）：
 * 列表 + Add connection（SSH / Remote Gateway）+ Test 分腿报告 + 连接 + 删除。
 * SSH 对话框支持：密码认证 / 选择已导入密钥 / 导入新密钥（粘贴 PEM）。
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun GatewayApp(vm: GatewayViewModel = viewModel()) {
    var showAddSsh by remember { mutableStateOf(false) }
    var showAddGateway by remember { mutableStateOf(false) }
    var showAddAuto by remember { mutableStateOf(false) }
    var showKeyManager by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showListSettings by remember { mutableStateOf(false) }
    var showModelPicker by remember { mutableStateOf(false) }
    var showPermissionPicker by remember { mutableStateOf(false) }
    var showFeedbackDialog by remember { mutableStateOf(false) }
    var editingEntry by remember { mutableStateOf<GatewayEntry?>(null) }

    var cameraOutputUri by remember { mutableStateOf<android.net.Uri?>(null) }
    val pickAlbumLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia(5),
    ) { uris ->
        uris.forEach { vm.addImageFromUri(it) }
    }
    val pickFilesLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        uris.forEach { vm.addFileFromUri(it) }
    }
    val takeCameraPhotoLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.TakePicture(),
    ) { ok ->
        val u = cameraOutputUri
        if (ok && u != null) vm.addImageFromUri(u)
    }
    val launchAlbum = {
        pickAlbumLauncher.launch(
            androidx.activity.result.PickVisualMediaRequest(
                androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly,
            ),
        )
    }
    val launchFiles = { pickFilesLauncher.launch(arrayOf("*/*")) }
    val launchCamera = {
        val u = vm.createCameraOutputUri()
        cameraOutputUri = u
        takeCameraPhotoLauncher.launch(u)
    }

    // 编辑对话框（预填原值，保存时按 id 更新）
    editingEntry?.let { e ->
        if (e.kind == ConnectionKind.SSH) {
            EditSshDialog(vm, e) { editingEntry = null }
        } else {
            EditGatewayDialog(vm, e) { editingEntry = null }
        }
        return
    }

    // 添加连接 / 密钥管理对话框放这里（在聊天分支前面），
    // 这样复刻界面的“添加连接”在聊天页也能弹出来；旧 ChatScreen 留着当 fallback
    if (showAddSsh) AddSshDialog(vm) { showAddSsh = false }
    if (showAddGateway) AddGatewayDialog(vm) { showAddGateway = false }
    if (showAddAuto) AddAutoDialog(
        vm = vm,
        onSwitchSsh = { showAddAuto = false; showAddSsh = true },
        onSwitchGateway = { showAddAuto = false; showAddGateway = true },
        onDismiss = { showAddAuto = false },
    )
    if (showKeyManager) KeyManagerDialog(vm) { showKeyManager = false }
    if (showFeedbackDialog) {
        SessionFeedbackDialog(
            onSubmit = { cat, note ->
                vm.submitSessionFeedback(cat, note)
                showFeedbackDialog = false
            },
            onDismiss = { showFeedbackDialog = false },
        )
    }

    val toastContext = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(vm.actionMessage) {
        vm.actionMessage?.let { msg ->
            android.widget.Toast.makeText(toastContext, msg, android.widget.Toast.LENGTH_SHORT).show()
            vm.clearActionMessage()
        }
    }

    val currentLive = vm.activeLive
    if (currentLive != null) {
        val live = currentLive
        val scope = rememberCoroutineScope()
        val usage by live.usageFlow.collectAsState()
        // 官方交互卡片（提问 / 计划审查 / 审批 / 行动卡）：比一对接 DSH 的 session/projections
        val cards by live.cardsFlow.collectAsState()
        val todos by live.todosFlow.collectAsState()
        val approvals by live.approvalsFlow.collectAsState()
        val running by live.runningFlow.collectAsState()
        val permission by live.permissionFlow.collectAsState()
        val permissionCatalog by live.permissionCatalogFlow.collectAsState()
        val slashCommands by live.commandsFlow.collectAsState()
        val liveCatalog by live.modelCatalog.collectAsState()
        val vmCatalog by vm.modelCatalog.collectAsState()
        val modelCatalog = liveCatalog ?: vmCatalog
        val liveModel by live.currentModel.collectAsState()
        val vmModel by vm.currentModel.collectAsState()
        val currentModel = liveModel ?: vmModel
        val liveDefaultModel by live.defaultModel.collectAsState()
        val vmDefaultModel by vm.defaultModel.collectAsState()
        val defaultModel = liveDefaultModel ?: vmDefaultModel
        val workspaceState by live.workspaceState.collectAsState()
        val liveStatus by live.status.collectAsState()
        val sessionId by live.sessionIdFlow.collectAsState()
        var input by remember(live) { mutableStateOf("") }
        var selectedMode by remember(live) { mutableStateOf(ChatMode.BOT) }
        var selectedAccount by remember(live) {
            mutableStateOf(
                vm.registry.entries.indexOfFirst { it.name == vm.activeEntryName }.coerceAtLeast(0)
            )
        }
        var accountPanelExpanded by remember(live) { mutableStateOf(false) }
        val liveSessions by live.sessionsFlow.collectAsState()
        var summaries by remember(live) { mutableStateOf(live.sessionsFlow.value) }
        var sessionsVersion by remember(live) { mutableStateOf(0) }
        var collapsedFolders by remember(live) { mutableStateOf(setOf<String>()) }
        LaunchedEffect(liveSessions) {
            if (liveSessions.isNotEmpty()) summaries = liveSessions
        }
        LaunchedEffect(live, sessionsVersion) {
            if (sessionsVersion > 0 || live.sessionsFlow.value.isEmpty()) {
                val fetched = runCatching { live.listSessions() }.getOrNull()
                if (fetched != null) summaries = fetched
            }
        }
        // 选择页的加载时机：刚连上时目录还没同步完，第一次 listSessions 经常是空；
        // 跟选择页一样，订阅 catalogDirty，目录一变 400ms 后静默重拉
        LaunchedEffect(live) {
            live.catalogDirty.collect {
                delay(400)
                summaries = runCatching { live.listSessions() }.getOrDefault(emptyList())
            }
        }
        // 文件夹：优先与 DSH 桌面客户端（workspace/follow + tree.ts）一比一对齐 ——
        // 📌 置顶 / 各工作区（public-bot、DS Bot、bot、dsh-bot、默认工作区） / 未分组 / 📦 已归档；
        // 未选中的空白占位会话（blank=true）自动隐藏，杜绝 (空会话) 污染列表。
        val folders = remember(summaries, workspaceState, collapsedFolders, sessionId) {
            val pinnedIds = workspaceState.pinnedIds
            val archivedIds = workspaceState.archivedIds
            val workspaces = workspaceState.workspaces
            fun toSession(s: LiveSession.SessionSummary, folderId: String) = ReplicaSession(
                id = s.sessionId,
                title = s.title,
                pinned = s.sessionId in pinnedIds,
                folder = folderId,
                archived = s.sessionId in archivedIds,
                turns = s.turns,
                cwd = s.cwd,
            )
            val out = mutableListOf<ReplicaFolder>()
            val visibleSummaries = summaries.filter { !it.blank || it.sessionId == sessionId }
            val active = visibleSummaries.filter { it.sessionId !in archivedIds }
            val pinned = active.filter { it.sessionId in pinnedIds }
                .sortedBy { pinnedIds.indexOf(it.sessionId) }
            if (pinned.isNotEmpty()) out += ReplicaFolder(
                id = "pinned", name = "置顶",
                sessions = pinned.map { toSession(it, "pinned") },
                expanded = "pinned" !in collapsedFolders,
            )
            val unpinned = active.filter { it.sessionId !in pinnedIds }
            if (workspaces.isNotEmpty()) {
                val allExplicitWsSessionIds = workspaces.flatMapTo(HashSet()) { it.sessionIds }
                val accounted = HashSet<String>()
                for (ws in workspaces) {
                    val wsIdSet = ws.sessionIds.toHashSet()
                    val normWsPath = ws.path.trimEnd('/')
                    val members = unpinned.filter { s ->
                        s.sessionId !in accounted && (
                            s.sessionId in wsIdSet ||
                                (s.sessionId !in allExplicitWsSessionIds && normWsPath.isNotEmpty() && s.cwd.trimEnd('/') == normWsPath)
                            )
                    }.sortedByDescending { it.createdAt }
                    members.forEach { accounted.add(it.sessionId) }
                    val displayName = when {
                        ws.title == "default-workspace" -> "默认工作区"
                        ws.title.isNotBlank() -> ws.title
                        else -> ws.path.substringAfterLast('/').ifBlank { ws.path }
                    }
                    out += ReplicaFolder(
                        id = ws.workspaceId,
                        name = displayName,
                        sessions = members.map { toSession(it, ws.workspaceId) },
                        expanded = ws.workspaceId !in collapsedFolders,
                    )
                }
                val stray = unpinned.filter { it.sessionId !in accounted }
                if (stray.isNotEmpty()) {
                    out += ReplicaFolder(
                        id = "ungrouped",
                        name = "未分组",
                        sessions = stray.map { toSession(it, "ungrouped") },
                        expanded = "ungrouped" !in collapsedFolders,
                    )
                }
            } else {
                // workspace/follow 尚未返回或远端无工作区表：按 cwd 分组（禁止用布尔 Comparator 的 toSortedMap 吞键）
                val byCwd = unpinned.groupBy { it.cwd.ifBlank { "(未知目录)" } }
                byCwd.forEach { (k, v) ->
                    out += ReplicaFolder(
                        id = k, name = k,
                        sessions = v.map { toSession(it, k) },
                        expanded = k !in collapsedFolders,
                    )
                }
            }
            val archived = visibleSummaries.filter { it.sessionId in archivedIds }
            if (archived.isNotEmpty()) out += ReplicaFolder(
                id = "archived", name = "已归档",
                sessions = archived.map { toSession(it, "archived") },
                expanded = "archived" !in collapsedFolders,
            )
            out
        }
        // 账号状态用 LiveSession 的真实状态（“ready: …”→已连接、“重连中…”→重新连接中），
        // 不再写死“已连接”/“重新连接中”
        val accounts = remember(vm.registry, liveStatus) {
            vm.registry.entries.map { e ->
                ReplicaAccount(
                    name = e.name,
                    subtitle = if (e.kind == ConnectionKind.SSH) e.sshHost else e.url,
                    status = if (e.name == vm.activeEntryName) {
                        when {
                            liveStatus.startsWith("ready") -> "已连接"
                            liveStatus.contains("重连") -> "重新连接中"
                            liveStatus == "closed" -> "未连接"
                            liveStatus == "connecting" -> "连接中…"
                            liveStatus.contains("超时") || liveStatus.contains("失败") -> "连接异常"
                            else -> liveStatus
                        }
                    } else "未连接",
                )
            }
        }
        val dataSource = remember(live) { GatewayChatReplicaDataSource(live, scope) }
        val latestSummaries by rememberUpdatedState(summaries)
        val latestWorkspaceState by rememberUpdatedState(workspaceState)
        // 稳定 actions 实例，避免流式输出或重绘导致 ChatReplicaScreen 无谓整屏重组
        val actions = remember(live, vm) {
            val reloadSessions: () -> Unit = { scope.launch { delay(1200); sessionsVersion++ } }
            object : ChatReplicaActions {
                override fun onMenuClick() {}
                override fun onInviteClick() {}
                override fun onAvatarClick() {}
                override fun onNameClick() {}
                override fun onInputChange(text: String) { input = text }
                override fun onSend(text: String) {
                    val dispatched = vm.sendComposerInput(
                        rawText = text,
                        onPickFile = launchFiles,
                        onOpenModel = {
                            vm.loadModelCatalog()
                            showModelPicker = true
                        },
                        onOpenPermission = {
                            vm.loadModelCatalog()
                            showPermissionPicker = true
                        },
                        onOpenFeedback = { showFeedbackDialog = true },
                    )
                    if (dispatched) input = ""
                }
                override fun onPickAlbum() { launchAlbum() }
                override fun onTakePhoto() { launchCamera() }
                override fun onPickFile() { launchFiles() }
                override fun onRemoveAttachment(id: String) { vm.removePendingAttachment(id) }
                override fun onRetryAttachment(id: String) { vm.retryPendingAttachment(id) }
                override fun onSelectPermission(preset: String) { vm.setPermission(preset) }
                override fun onExecuteSlashCommand(line: String) { vm.executeSlashCommand(line) }
                override fun onOpenFeedback() { showFeedbackDialog = true }
                override fun onCancel() { vm.cancelRun() }
                override fun onModelClick() {
                    vm.loadModelCatalog()
                    showModelPicker = true
                }
                override fun onPermissionClick() {
                    vm.loadModelCatalog()
                    showPermissionPicker = true
                }
                override fun onLoadOlderHistory() {
                    scope.launch { runCatching { live.loadMoreHistory() } }
                }
                override fun onModeToggle() { selectedMode = selectedMode.toggle() }
                override fun onNewSession() {
                    accountPanelExpanded = false
                    showSettings = false
                    vm.startNewSession()
                    reloadSessions()
                }
                override fun onCloseSidebar() { accountPanelExpanded = false }
                override fun onFolderToggle(folderId: String) {
                    collapsedFolders = if (folderId in collapsedFolders) collapsedFolders - folderId
                    else collapsedFolders + folderId
                }
                override fun onSessionClick(sessionId: String) {
                    accountPanelExpanded = false
                    showSettings = false
                    vm.openHistorical(sessionId)
                }
                override fun onSessionPinToggle(sessionId: String) {
                    vm.setPinned(sessionId, sessionId !in latestWorkspaceState.pinnedIds)
                }
                override fun onSessionRename(sessionId: String, title: String) {
                    vm.renameSession(sessionId, title)
                    reloadSessions()
                }
                override fun onSessionFork(sessionId: String) {
                    vm.forkSession(sessionId)
                    reloadSessions()
                }
                override fun onSessionArchive(sessionId: String) {
                    if (sessionId in latestWorkspaceState.archivedIds) {
                        vm.undoArchive(sessionId)
                    } else {
                        val title = latestSummaries.firstOrNull { it.sessionId == sessionId }?.title ?: ""
                        vm.archiveSession(sessionId, title)
                    }
                }
                override fun onAccountToggle() { accountPanelExpanded = !accountPanelExpanded }
                override fun onAccountCollapse() { accountPanelExpanded = false }
                override fun onAccountSelect(index: Int) {
                    selectedAccount = index
                    accountPanelExpanded = false
                    val entry = vm.registry.entries.getOrNull(index) ?: return
                    if (entry.name == vm.activeEntryName && vm.activeLive != null) return
                    vm.switchHost(entry)
                }
                override fun onAccountEdit(index: Int) {
                    accountPanelExpanded = false
                    editingEntry = vm.registry.entries.getOrNull(index)
                }
                override fun onAddConnection() {
                    accountPanelExpanded = false
                    showAddAuto = true
                }
                override fun onSettingsClick() {
                    accountPanelExpanded = false
                    showSettings = !showSettings
                }
                override fun onCloseSettings() {
                    showSettings = false
                }
                override fun onBannerClick() {
                    if (vm.connectionBannerError) vm.retryConnection()
                    else if (vm.registry.entries.isEmpty()) showAddAuto = true
                }
                override fun onRightSidebarTabSelect(tab: String) { vm.updateRightSidebarTab(tab) }
            }
        }
        var chatScrollAnchor by remember(live, sessionId) { mutableStateOf<Pair<Int, Int>?>(null) }
        val activeContextWindow = remember(currentModel, modelCatalog) {
            currentModel?.let { cm ->
                modelCatalog?.firstOrNull { it.provider == cm.provider && it.modelId == cm.model }?.contextWindow
            }
        }
        val state = ChatReplicaUiState(
            input = input,
            selectedMode = selectedMode,
            accounts = accounts,
            selectedAccount = selectedAccount,
            accountPanelExpanded = accountPanelExpanded,
            folders = folders,
            traceTurns = usage?.turns ?: (summaries.firstOrNull { it.sessionId == sessionId }?.turns ?: 0),
            traceSteps = usage?.steps ?: 0,
            sessionLoadingText = null,
            statSpeed = usage?.speedText,
            statCacheHit = usage?.cacheHitText,
            statTotal = usage?.totalText,
            usageStats = usage,
            activeContextWindow = activeContextWindow,
            rightSidebarTab = vm.rightSidebarTab,
            currentModelName = currentModel?.modelName ?: "选择模型",
            permissionLabel = permissionLabelFor(permission),
            currentSessionId = sessionId,
            switchingSessionId = vm.switchingSessionId,
            isRunning = running,
            connectionBannerText = vm.connectionBannerText,
            connectionBannerBusy = vm.connectionBannerBusy,
            connectionBannerSuccess = vm.connectionBannerSuccess,
            connectionBannerError = vm.connectionBannerError,
            leftSidebarSettingsOpen = showSettings,
            pendingAttachments = vm.pendingAttachments,
            slashCommands = slashCommands,
            permissionOptions = permissionCatalog,
            permissionValue = permission.orEmpty(),
        )
        // 消息区与轨迹侧栏分别按需订阅 live.itemsFlow：流式吐字期间不再牵动顶栏/输入栏/轨迹全量拷贝与重组
        ChatReplicaScreen(
            state = state,
            actions = actions,
            dataSource = dataSource,
            leftSidebarSettingsContent = { onClose ->
                EmbeddedSidebarSettings(
                    vm = vm,
                    dsh = dshUi(
                        vm = vm,
                        modelCatalog = modelCatalog,
                        currentModel = currentModel,
                        defaultModel = defaultModel,
                        permission = permission,
                        permissionCatalog = permissionCatalog,
                        liveStatus = liveStatus,
                        sessionId = live.sessionId,
                        sessionCwd = live.sessionCwd,
                    ),
                    onClose = onClose,
                    onDisconnect = { onClose(); vm.disconnectAndReturn() },
                    onOpenKeyManager = { showKeyManager = true },
                    onDiscoverModels = { ns, prov, url, api, key ->
                        vm.discoverProviderModels(ns, prov, url, api, key)
                    },
                )
            },
            rightSidebarContent = {
                val traceItemsList by live.itemsFlow.collectAsState()
                val traceEvents = remember(traceItemsList, sessionId) { live.rawEventsSnapshot() }
                ReplicaRightSidebar(
                    events = traceEvents,
                    items = traceItemsList,
                    hasMoreHistory = live.transcript.hasMoreHistory,
                    onLoadOlderHistory = { actions.onLoadOlderHistory() },
                    turns = usage?.turns ?: (summaries.firstOrNull { it.sessionId == sessionId }?.turns ?: 0),
                    steps = usage?.steps ?: traceItemsList.size,
                    speedText = usage?.speedText,
                    cacheHitText = usage?.cacheHitText,
                    totalText = usage?.totalText,
                    usageStats = usage,
                    activeContextWindow = activeContextWindow,
                    selectedTab = vm.rightSidebarTab,
                    onSelectTab = { vm.updateRightSidebarTab(it) },
                    anchorTurn = chatScrollAnchor?.first,
                    anchorSeq = chatScrollAnchor?.second,
                    hasSshHost = live.hasSshHost,
                    onSampleRemoteHostStats = { needInitialDelta ->
                        live.sampleRemoteHostStatsOutput(needInitialDelta)
                    },
                )
            },
        ) { listState, bottomPadding ->
            val workspaceChoices = remember(workspaceState, summaries, live.sessionCwd) {
                val out = linkedMapOf<String, String>()
                for (ws in workspaceState.workspaces) {
                    val p = ws.path.trim()
                    if (p.isNotBlank()) {
                        val name = when {
                            ws.title == "default-workspace" -> "默认工作区"
                            ws.title.isNotBlank() -> ws.title
                            else -> p.substringAfterLast('/').ifBlank { p }
                        }
                        out[p.trimEnd('/')] = name
                    }
                }
                for (s in summaries) {
                    val p = s.cwd.trim()
                    if (p.isNotBlank() && p.trimEnd('/') !in out) {
                        out[p.trimEnd('/')] = p.substringAfterLast('/').ifBlank { p }
                    }
                }
                val cur = live.sessionCwd.trim()
                if (cur.isNotBlank() && cur.trimEnd('/') !in out) {
                    out[cur.trimEnd('/')] = cur.substringAfterLast('/').ifBlank { cur }
                }
                out.entries.map { (p, name) -> name to p }
            }
            val selectedPresetId = vm.agentPresets.firstOrNull { it.isDefault }?.id
                ?: vm.uiPrefs.defaultPreset.ifBlank { "standard" }
            RemoteMessageList(
                live = live,
                listState = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 88.dp, bottom = bottomPadding),
                light = com.dsh.remote.ui.screens.chat.DshTheme.isLight,
                cards = cards,
                todos = todos,
                approvals = approvals,
                onCardAnswer = { callId, answers -> vm.answerCard(callId, answers) },
                onCardAct = { callId, verb -> vm.actOnCard(callId, verb) },
                onApprovalRespond = { eventId, allow -> vm.respondApproval(eventId, allow) },
                onVisibleAnchorChanged = { turn, seq -> chatScrollAnchor = turn to seq },
                workspaces = workspaceChoices,
                agentPresets = vm.agentPresets,
                selectedPresetId = selectedPresetId,
                onSelectWorkspace = { cwd -> vm.selectNewSessionWorkspace(cwd) },
                onSelectPreset = { pid -> vm.selectNewSessionPreset(pid) },
            )
        }
        // 权限选择器：优先使用服务端 permissionPresets/catalog
        if (showPermissionPicker) {
            val presets = LiveSession.localizePermissionOptions(permissionCatalog)
            AlertDialog(
                onDismissRequest = { showPermissionPicker = false },
                containerColor = SurfaceWhite,
                titleContentColor = TextWhite,
                textContentColor = TextWhite,
                title = { Text("会话权限", color = TextWhite) },
                text = {
                    LazyColumn(modifier = Modifier.fillMaxWidth()) {
                        items(presets.size) { idx ->
                            val opt = presets[idx]
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        vm.setPermission(opt.value)
                                        showPermissionPicker = false
                                    }
                                    .padding(vertical = 10.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(opt.name.ifBlank { opt.value }, color = TextWhite, fontSize = 16.sp)
                                    if (opt.description.isNotBlank()) {
                                        Text(opt.description, color = TextGray, fontSize = 13.sp)
                                    }
                                }
                                if (permission == opt.value) {
                                    Icon(Icons.Filled.Check, contentDescription = "当前", tint = LinkBlue)
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showPermissionPicker = false }) {
                        Text("关闭", color = LinkBlue)
                    }
                },
            )
        }
        // 模型与推理配置弹窗（思考程度 / 投递方式 / 权限 全部对接 DSH 服务器）
        if (showModelPicker) {
            ModelSelectorSheet(
                modelCatalog = modelCatalog,
                currentModel = currentModel,
                defaultModel = defaultModel,
                favouriteIds = vm.favouriteModelIds,
                promptMode = vm.promptMode,
                permission = permission,
                permissionCatalog = permissionCatalog,
                permissionLabel = permissionLabelFor(permission),
                onSelectModel = { p, m, effort -> vm.selectModel(p, m, effort) },
                onToggleFavourite = { p, m -> vm.toggleFavouriteModel(p, m) },
                onSetPromptMode = { mode -> vm.setPromptMode(mode) },
                onSetPermission = { preset -> vm.setPermission(preset) },
                onRefreshCatalog = { vm.loadModelCatalog() },
                onDismiss = { showModelPicker = false },
            )
        }
        return
    }

    // 尚未完成建连（冷启动自动重连中 / 重试 / 无设备）：同样直接停留在主聊天界面，设置仍在左侧边栏内原位替换展开
    var offlineInput by remember { mutableStateOf("") }
    var offlineMode by remember { mutableStateOf(ChatMode.BOT) }
    var offlineAccountExpanded by remember { mutableStateOf(false) }
    val selectedIdx = vm.registry.entries.indexOfFirst { it.name == vm.activeEntryName }.coerceAtLeast(0)
    val offlineAccounts = remember(vm.registry, vm.activeEntryName, vm.connectionBannerBusy, vm.connectionBannerError) {
        vm.registry.entries.map { e ->
            ReplicaAccount(
                name = e.name,
                subtitle = if (e.kind == ConnectionKind.SSH) e.sshHost else e.url,
                status = if (e.name == vm.activeEntryName) {
                    when {
                        vm.connectionBannerBusy -> "正在连接中"
                        vm.connectionBannerError -> "连接失败"
                        else -> "未连接"
                    }
                } else "未连接",
            )
        }
    }
    val offlineDataSource = remember(vm) {
        object : com.dsh.remote.ui.screens.chat.ChatReplicaDataSource {
            private val emptyMsgs = kotlinx.coroutines.flow.MutableStateFlow<List<com.dsh.remote.ui.screens.chat.ReplicaMessage>>(emptyList())
            private val notStreaming = kotlinx.coroutines.flow.MutableStateFlow(false)
            override val messages = emptyMsgs
            override val streaming = notStreaming
            override suspend fun send(text: String) {}
            override fun cancel() {}
        }
    }
    val offlineActions = remember(vm) {
        object : ChatReplicaActions {
            override fun onMenuClick() {}
            override fun onInviteClick() {}
            override fun onAvatarClick() {}
            override fun onNameClick() {}
            override fun onInputChange(text: String) { offlineInput = text }
            override fun onSend(text: String) {
                vm.retryConnection()
                offlineInput = ""
            }
            override fun onModeToggle() { offlineMode = offlineMode.toggle() }
            override fun onNewSession() { offlineAccountExpanded = false }
            override fun onCloseSidebar() { offlineAccountExpanded = false }
            override fun onFolderToggle(folderId: String) {}
            override fun onSessionClick(sessionId: String) { offlineAccountExpanded = false }
            override fun onSessionPinToggle(sessionId: String) {}
            override fun onSessionRename(sessionId: String, title: String) {}
            override fun onSessionFork(sessionId: String) {}
            override fun onSessionArchive(sessionId: String) {}
            override fun onAccountToggle() { offlineAccountExpanded = !offlineAccountExpanded }
            override fun onAccountCollapse() { offlineAccountExpanded = false }
            override fun onAccountSelect(index: Int) {
                offlineAccountExpanded = false
                vm.registry.entries.getOrNull(index)?.let { vm.switchHost(it) }
            }
            override fun onAccountEdit(index: Int) {
                offlineAccountExpanded = false
                editingEntry = vm.registry.entries.getOrNull(index)
            }
            override fun onAddConnection() {
                offlineAccountExpanded = false
                showAddAuto = true
            }
            override fun onSettingsClick() {
                offlineAccountExpanded = false
                showListSettings = !showListSettings
            }
            override fun onCloseSettings() {
                showListSettings = false
            }
            override fun onPickAlbum() { launchAlbum() }
            override fun onTakePhoto() { launchCamera() }
            override fun onPickFile() { launchFiles() }
            override fun onRemoveAttachment(id: String) { vm.removePendingAttachment(id) }
            override fun onRetryAttachment(id: String) { vm.retryPendingAttachment(id) }
            override fun onBannerClick() {
                if (vm.connectionBannerError) vm.retryConnection()
                else if (vm.registry.entries.isEmpty()) showAddAuto = true
            }
            override fun onRightSidebarTabSelect(tab: String) { vm.updateRightSidebarTab(tab) }
        }
    }
    val offlineState = ChatReplicaUiState(
        input = offlineInput,
        selectedMode = offlineMode,
        accounts = offlineAccounts,
        selectedAccount = selectedIdx,
        accountPanelExpanded = offlineAccountExpanded,
        folders = emptyList(),
        rightSidebarTab = vm.rightSidebarTab,
        currentModelName = "选择模型",
        permissionLabel = "权限",
        connectionBannerText = vm.connectionBannerText ?: if (vm.registry.entries.isEmpty()) "请先添加主机" else null,
        connectionBannerBusy = vm.connectionBannerBusy,
        connectionBannerSuccess = vm.connectionBannerSuccess,
        connectionBannerError = vm.connectionBannerError,
        leftSidebarSettingsOpen = showListSettings,
        pendingAttachments = vm.pendingAttachments,
    )
    val offlinePermission by vm.permission.collectAsState()
    com.dsh.remote.ui.screens.ChatReplicaScreen(
        state = offlineState,
        actions = offlineActions,
        dataSource = offlineDataSource,
        leftSidebarSettingsContent = { onClose ->
            EmbeddedSidebarSettings(
                vm = vm,
                dsh = dshUi(
                    vm = vm,
                    modelCatalog = null,
                    currentModel = null,
                    defaultModel = null,
                    permission = offlinePermission,
                    permissionCatalog = emptyList(),
                    liveStatus = if (vm.connectionBannerBusy) "连接中" else "未连接",
                    sessionId = "",
                    sessionCwd = "",
                ),
                onClose = onClose,
                onDisconnect = onClose,
                onOpenKeyManager = { showKeyManager = true },
            )
        },
    ) { _, bottomPadding ->
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .padding(top = 88.dp, bottom = bottomPadding, start = 24.dp, end = 24.dp),
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "探索未至之境",
                    fontSize = 20.sp,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                    color = TextWhite,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = when {
                        vm.connectionBannerBusy -> "正在连接 ${vm.activeEntryName}…"
                        vm.registry.entries.isEmpty() -> "请点击左上角菜单添加你的主机设备"
                        vm.connectionBannerError -> "连接失败，点击重试或切换主机"
                        else -> "正在准备会话…"
                    },
                    fontSize = 13.5.sp,
                    color = TextGray,
                )
                if (vm.connectionBannerError) {
                    Spacer(Modifier.height(14.dp))
                    Button(
                        onClick = { vm.retryConnection() },
                        colors = ButtonDefaults.buttonColors(containerColor = LinkBlue),
                    ) {
                        Text("重新连接", color = androidx.compose.ui.graphics.Color.White)
                    }
                } else if (vm.registry.entries.isEmpty()) {
                    Spacer(Modifier.height(14.dp))
                    Button(
                        onClick = { showAddAuto = true },
                        colors = ButtonDefaults.buttonColors(containerColor = LinkBlue),
                    ) {
                        Text("添加主机连接", color = androidx.compose.ui.graphics.Color.White)
                    }
                }
            }
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun AddAutoDialog(
    vm: GatewayViewModel,
    onSwitchSsh: () -> Unit = {},
    onSwitchGateway: () -> Unit = {},
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var input by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var adopt by remember { mutableStateOf(false) }
    val detected = remember(input) { if (input.isBlank()) null else detectConnectionKind(input) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("智能连接（自动识别）") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "填一个地址即可，App 自动判断连接方式：\n" +
                        "• user@host[:port] → SSH 客户端隧道\n" +
                        "• http(s)://地址 或 host:port → 本地部署直连",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(name, { name = it }, label = { Text("名称（可选）") }, singleLine = true)
                OutlinedTextField(
                    input, { input = it },
                    label = { Text("地址，如 a1412@192.168.1.173:22 或 http://192.168.1.173:58967") },
                    singleLine = true,
                )
                if (detected != null) {
                    AssistChip(
                        onClick = {},
                        label = {
                            Text(
                                if (detected == ConnectionKind.SSH) "识别为：SSH 客户端隧道" else "识别为：本地部署直连"
                            )
                        },
                    )
                }
                // GATEWAY 直连需要一次性启动 token；SSH 模式从远端日志自动取，无需填。
                if (detected == ConnectionKind.GATEWAY) {
                    OutlinedTextField(
                        token, { token = it },
                        label = { Text("启动 token（直连必填，从启动 URL 复制）") },
                        singleLine = true,
                    )
                }
                if (detected == ConnectionKind.SSH) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = adopt, onCheckedChange = { adopt = it })
                        Column(Modifier.weight(1f)) {
                            Text("接管已有实例", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "远端已有网关时直接复用它，不报错也不重启",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = onSwitchSsh, contentPadding = PaddingValues(horizontal = 4.dp)) {
                        Text("高级 SSH 配置", fontSize = 12.sp)
                    }
                    TextButton(onClick = onSwitchGateway, contentPadding = PaddingValues(horizontal = 4.dp)) {
                        Text("直连 Gateway", fontSize = 12.sp)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = input.isNotBlank(),
                onClick = {
                    val alreadyConnecting = vm.activeLive == null && vm.connectionBannerBusy
                    val entry = vm.addAuto(name, input, token, adopt)
                    onDismiss()
                    if (!alreadyConnecting && vm.activeLive != null && vm.activeLive?.entryId != entry.id) {
                        vm.switchHost(entry)
                    }
                },
            ) { Text("添加并连接") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun AddSshDialog(vm: GatewayViewModel, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var sshHost by remember { mutableStateOf("") }
    var dshPath by remember { mutableStateOf("") }
    var remotePort by remember { mutableStateOf("0") }
    var localPort by remember { mutableStateOf("0") }
    var password by remember { mutableStateOf("") }
    var selectedKey by remember { mutableStateOf("") }
    var showAuth by remember { mutableStateOf(false) }
    var adopt by remember { mutableStateOf(false) }

    val keys = remember(showAuth) { vm.listSshKeys() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("添加 SSH 连接") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("名称（唯一）") }, singleLine = true)
                OutlinedTextField(sshHost, { sshHost = it }, label = { Text("SSH host（user@host:22）") }, singleLine = true)
                OutlinedTextField(
                    value = dshPath,
                    onValueChange = { dshPath = it },
                    label = { Text("远端 dsh 路径（留空自动检索 CLI / 桌面客户端）") },
                    trailingIcon = if (dshPath.isNotEmpty()) {
                        { TextButton(onClick = { dshPath = "" }) { Text("清空") } }
                    } else null,
                    singleLine = true,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(remotePort, { remotePort = it }, label = { Text("远端端口(0=自动)") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(localPort, { localPort = it }, label = { Text("本地端口(0=自动)") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                // 认证区
                TextButton(onClick = { showAuth = !showAuth }) {
                    Text(if (showAuth) "隐藏认证选项" else "认证方式（密码 / 密钥）")
                }
                if (showAuth) {
                    OutlinedTextField(password, { password = it },
                        label = { Text("密码（留空则只用密钥）") },
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        singleLine = true)
                    Text("已导入密钥: ${if (keys.isEmpty()) "（无）" else keys.joinToString()}",
                        style = MaterialTheme.typography.labelSmall)
                    keys.forEach { k ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = selectedKey == k, onClick = {
                                selectedKey = if (selectedKey == k) "" else k
                            })
                            Text(k, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Text("没有密钥？先在顶栏「密钥」里导入（粘贴 PEM）", style = MaterialTheme.typography.labelSmall)
                }
                HorizontalDivider()
                // 接管已有实例：远端已有「用别的命令启动」的网关时，照样复用它（不重启 → 会话不中断）
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = adopt, onCheckedChange = { adopt = it })
                    Column(Modifier.weight(1f)) {
                        Text("接管已有实例", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "远端已有网关时直接复用它，不报错也不重启（重启会打断正在跑的会话）",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && sshHost.isNotBlank(),
                onClick = {
                    vm.addSsh(name, sshHost, dshPath, remotePort.toIntOrNull() ?: 0, localPort.toIntOrNull() ?: 0, password, selectedKey, adopt)
                    onDismiss()
                }
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun AddGatewayDialog(vm: GatewayViewModel, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("添加 Remote Gateway") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("名称（唯一）") }, singleLine = true)
                OutlinedTextField(url, { url = it }, label = { Text("网关 URL（如 https://dsh.example.com/dsh/）") }, singleLine = true)
                OutlinedTextField(token, { token = it }, label = { Text("launch token（一次性，兑换后自动清除）") }, singleLine = true)
                Text("token 是进程凭证：绝不写入日志或截图；网关重启后需重新获取", style = MaterialTheme.typography.labelSmall)
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && url.isNotBlank(),
                onClick = { vm.addGateway(name, url, token); onDismiss() }
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** 编辑 SSH 连接：预填原值，保存按 id 更新。 */
@Composable
private fun EditSshDialog(vm: GatewayViewModel, entry: GatewayEntry, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(entry.name) }
    var sshHost by remember { mutableStateOf(entry.sshHost) }
    var dshPath by remember { mutableStateOf(entry.dshPath) }
    var remotePort by remember { mutableStateOf(entry.remotePort.toString()) }
    var localPort by remember { mutableStateOf(entry.localPort.toString()) }
    var password by remember { mutableStateOf(entry.password) }
    var selectedKey by remember { mutableStateOf(entry.keyName) }
    var showAuth by remember { mutableStateOf(entry.password.isNotBlank() || entry.keyName.isNotBlank()) }
    var adopt by remember { mutableStateOf(entry.adopt) }
    val keys = remember(showAuth) { vm.listSshKeys() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑 SSH 连接") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("名称（唯一）") }, singleLine = true)
                OutlinedTextField(sshHost, { sshHost = it }, label = { Text("SSH host（user@host:22）") }, singleLine = true)
                OutlinedTextField(
                    value = dshPath,
                    onValueChange = { dshPath = it },
                    label = { Text("远端 dsh 路径（留空自动检索 CLI / 桌面客户端）") },
                    trailingIcon = if (dshPath.isNotEmpty()) {
                        { TextButton(onClick = { dshPath = "" }) { Text("清空") } }
                    } else null,
                    singleLine = true,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(remotePort, { remotePort = it }, label = { Text("远端端口(0=自动)") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(localPort, { localPort = it }, label = { Text("本地端口(0=自动)") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                TextButton(onClick = { showAuth = !showAuth }) {
                    Text(if (showAuth) "隐藏认证选项" else "认证方式（密码 / 密钥）")
                }
                if (showAuth) {
                    OutlinedTextField(password, { password = it },
                        label = { Text("密码（留空则只用密钥）") },
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        singleLine = true)
                    Text("已导入密钥: ${if (keys.isEmpty()) "（无）" else keys.joinToString()}", style = MaterialTheme.typography.labelSmall)
                    keys.forEach { k ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = selectedKey == k, onClick = {
                                selectedKey = if (selectedKey == k) "" else k
                            })
                            Text(k, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                HorizontalDivider()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = adopt, onCheckedChange = { adopt = it })
                    Column(Modifier.weight(1f)) {
                        Text("接管已有实例", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "远端已有网关时直接复用它，不报错也不重启（重启会打断正在跑的会话）",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && sshHost.isNotBlank(),
                onClick = {
                    vm.updateLive(entry.copy(
                        name = name.trim(),
                        sshHost = sshHost.trim(),
                        dshPath = dshPath.trim(),
                        remotePort = remotePort.toIntOrNull() ?: 0,
                        localPort = localPort.toIntOrNull() ?: 0,
                        password = password,
                        keyName = selectedKey,
                        adopt = adopt,
                    ))
                    onDismiss()
                }
            ) { Text("保存") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { vm.delete(entry.id); onDismiss() }) {
                    Text("删除", color = androidx.compose.ui.graphics.Color(0xFFDC2626))
                }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        },
    )
}

/** 编辑 Remote Gateway 连接：预填原值，保存按 id 更新。 */
@Composable
private fun EditGatewayDialog(vm: GatewayViewModel, entry: GatewayEntry, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(entry.name) }
    var url by remember { mutableStateOf(entry.url) }
    var token by remember { mutableStateOf(entry.launchToken) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑 Remote Gateway") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("名称（唯一）") }, singleLine = true)
                OutlinedTextField(url, { url = it }, label = { Text("网关 URL") }, singleLine = true)
                OutlinedTextField(token, { token = it }, label = { Text("launch token（留空保持不变）") }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && url.isNotBlank(),
                onClick = {
                    vm.updateLive(entry.copy(name = name.trim(), url = url.trim(), launchToken = token.trim()))
                    onDismiss()
                }
            ) { Text("保存") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { vm.delete(entry.id); onDismiss() }) {
                    Text("删除", color = androidx.compose.ui.graphics.Color(0xFFDC2626))
                }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        },
    )
}

/** SSH 密钥管理：导入 PEM 私钥（内容粘贴）/ 列表 / 删除。 */
@Composable
private fun KeyManagerDialog(vm: GatewayViewModel, onDismiss: () -> Unit) {
    var keyName by remember { mutableStateOf("") }
    var pem by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var refresh by remember { mutableStateOf(0) }
    val keys = remember(refresh) { vm.listSshKeys() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("SSH 密钥管理") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(keyName, { keyName = it }, label = { Text("密钥名称（如 id_ed25519）") }, singleLine = true)
                OutlinedTextField(pem, { pem = it }, label = { Text("私钥内容（BEGIN OPENSSH PRIVATE KEY…）") }, minLines = 3)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        enabled = keyName.isNotBlank() && pem.isNotBlank(),
                        onClick = {
                            message = if (vm.importSshKey(keyName.trim(), pem)) "已导入 ${keyName.trim()}" else "导入失败"
                            if (message.startsWith("已导入")) { pem = ""; refresh++ }
                        }
                    ) { Text("导入") }
                }
                if (message.isNotEmpty()) Text(message, style = MaterialTheme.typography.labelSmall)
                if (keys.isNotEmpty()) {
                    Text("已导入：", style = MaterialTheme.typography.labelSmall)
                    keys.forEach { k ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(k, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            TextButton(onClick = {
                                com.dsh.remote.SshKeyStore.deleteKey(k); refresh++
                            }) { Text("删除") }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成") } },
    )
}

/** DSH permission preset 值 -> 输入栏 chip 显示的中文标签 */
private fun permissionLabelFor(value: String?): String = when (value) {
    "read-only" -> "只读访问"
    "workspace-write" -> "工作区内修改"
    "danger-full-access" -> "完全权限"
    "auto" -> "自动审批"
    "custom" -> "自定义"
    else -> "权限"
}

/**
 * 把 GatewayViewModel 的 DSH 实时数据投影成官方设置中心 UI 状态。
 */
private fun dshUi(
    vm: GatewayViewModel,
    modelCatalog: List<LiveSession.ModelOption>?,
    currentModel: LiveSession.ModelSelection?,
    defaultModel: LiveSession.ModelSelection?,
    permission: String?,
    permissionCatalog: List<LiveSession.PermissionOption>,
    liveStatus: String,
    sessionId: String,
    sessionCwd: String,
): DshSettingsUiState = DshSettingsUiState(
    settings = vm.dshSettings,
    uiPrefs = vm.uiPrefs,
    account = vm.dshAccount,
    credentials = vm.dshCredentials,
    providerDirectory = vm.providerDirectory,
    pluginInventory = vm.pluginInventory,
    userPlugins = vm.userPlugins,
    userPluginsBusy = vm.userPluginsBusy,
    marketPlugins = vm.marketPlugins,
    agentPresets = vm.agentPresets,
    accountAuthBusy = vm.accountAuthBusy,
    accountAuthStatus = vm.accountAuthStatus,
    gatewayRestarting = vm.gatewayRestarting,
    canRestartGateway = vm.canRestartGateway,
    syncStatus = vm.settingsSyncStatus,
    connected = vm.activeLive != null,
    saving = vm.settingsSaving,
    changedElsewhere = vm.settingsChangedElsewhere,
    currentModel = currentModel,
    defaultModel = defaultModel,
    modelCatalog = modelCatalog.orEmpty(),
    permission = permission.orEmpty(),
    permissionCatalog = permissionCatalog,
    promptMode = vm.promptMode,
    hostTitle = vm.activeEntryName,
    liveStatus = liveStatus,
    sessionId = sessionId,
    sessionCwd = sessionCwd,
    cacheEnabled = vm.cacheEnabled,
    cacheUsageText = vm.cacheUsageText,
    startupSessionMode = vm.startupSessionMode,
    appVersion = "0.2.2-rc.1",
)

/**
 * 左侧边栏内嵌设置视图：挂载时启动 DSH 配置同步，卸载或切回会话列表时停止。
 */
@Composable
private fun EmbeddedSidebarSettings(
    vm: GatewayViewModel,
    dsh: DshSettingsUiState,
    onClose: () -> Unit,
    onDisconnect: () -> Unit,
    onOpenKeyManager: () -> Unit,
    onDiscoverModels: suspend (
        settingsNs: String,
        provider: String?,
        baseUrl: String?,
        api: String?,
        apiKey: String?,
    ) -> Result<List<LiveSession.DiscoveredModel>> = { _, _, _, _, _ ->
        Result.failure(IllegalStateException("网关未连接"))
    },
) {
    LaunchedEffect(vm.activeLive) { vm.startSettingsSync() }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME && vm.accountAuthBusy) {
                vm.refreshDshAccount()
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    DisposableEffect(Unit) { onDispose { vm.stopSettingsSync() } }
    SettingsScreen(
        dsh = dsh,
        embedded = true,
        onClose = onClose,
        onDisconnect = onDisconnect,
        onRefresh = { vm.refreshDshSettings(); vm.refreshDshAccount() },
        onAcknowledgeChange = { vm.clearSettingsChangeNotice() },
        onOpenDocument = { vm.openDshSettingsDocument() },
        onMutateSetting = { ns, path, v, unset -> vm.mutateDshSetting(ns, path, v, unset) },
        onMutateSettingBatch = { ns, ops -> vm.mutateDshSettingsBatch(ns, ops) },
        onSetPromptMode = { mode -> vm.setPromptMode(mode) },
        onSelectModel = { p, m, effort -> vm.selectModel(p, m, effort) },
        onSetPermission = { vm.setPermission(it) },
        onSaveCredential = { ref, secret -> vm.saveCredential(ref, secret) },
        onClearCredential = { ref -> vm.clearCredential(ref) },
        onToggleCache = { vm.updateCacheEnabled(it) },
        onClearCache = { vm.clearCache() },
        onUpdateStartupSessionMode = { vm.updateStartupSessionMode(it) },
        onOpenKeyManager = onOpenKeyManager,
        onDiscoverModels = onDiscoverModels,
        onStartAccountLogin = { onOpenUrl -> vm.startDeepSeekAccountLogin(onOpenUrl) },
        onCancelAccountLogin = { vm.cancelDeepSeekAccountLogin() },
        onSignOutAccount = { vm.signOutDeepSeekAccount() },
        onRestartGateway = { vm.restartGateway() },
        onToggleUserPlugin = { id, enabled -> vm.toggleUserPlugin(id, enabled) },
        onToggleInventoryPlugin = { entryId, mod, enabled -> vm.toggleInventoryPlugin(entryId, mod, enabled) },
        onInstallUserPlugin = { spec -> vm.installUserPlugin(spec) },
        onUninstallUserPlugin = { id -> vm.uninstallUserPlugin(id) },
        onSearchMarketPlugins = { q -> vm.searchMarketPlugins(q) },
    )
}
