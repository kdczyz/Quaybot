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
import com.dsh.remote.ui.screens.chat.SettingsScreen
import com.dsh.remote.ui.screens.chat.SurfaceWhite
import com.dsh.remote.ui.screens.chat.TextGray
import com.dsh.remote.ui.screens.chat.TextWhite
import com.dsh.remote.ui.screens.chat.toTraceItem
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
    var editingEntry by remember { mutableStateOf<GatewayEntry?>(null) }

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
    if (showAddAuto) AddAutoDialog(vm) { showAddAuto = false }
    if (showKeyManager) KeyManagerDialog(vm) { showKeyManager = false }

    // 聊天页接管整个界面（复刻界面 ChatReplicaScreen + remote 适配器）。
    // 选择会话页已移除（2026-11-16）：会话改在左侧边栏展示，不再经过选择页。
    val currentLive = vm.activeLive
    if (vm.inChat && currentLive != null) {
        BackHandler {
            // 设置页开着时返回先关设置页，否则断开并回网关列表
            if (showSettings) showSettings = false
            else vm.disconnectAndReturn()
        }
        val live = currentLive
        val scope = rememberCoroutineScope()
        // 会话切换失败等一次性反馈（打开历史会话失败不再踢回选择页，改为在这里 toast）
        val toastContext = androidx.compose.ui.platform.LocalContext.current
        LaunchedEffect(vm.actionMessage) {
            vm.actionMessage?.let { msg ->
                android.widget.Toast.makeText(toastContext, msg, android.widget.Toast.LENGTH_SHORT).show()
                vm.clearActionMessage()
            }
        }
        val items by live.itemsFlow.collectAsState()
        val usage by live.usageFlow.collectAsState()
        // 官方交互卡片（提问 / 计划审查 / 审批 / 行动卡）：比一对接 DSH 的 session/projections
        val cards by live.cardsFlow.collectAsState()
        val todos by live.todosFlow.collectAsState()
        val approvals by live.approvalsFlow.collectAsState()
        val running by live.runningFlow.collectAsState()
        val permission by live.permissionFlow.collectAsState()
        val permissionCatalog by live.permissionCatalogFlow.collectAsState()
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
        var input by remember(live) { mutableStateOf("") }
        var selectedMode by remember(live) { mutableStateOf(ChatMode.BOT) }
        var selectedAccount by remember(live) {
            mutableStateOf(
                vm.registry.entries.indexOfFirst { it.name == vm.activeEntryName }.coerceAtLeast(0)
            )
        }
        var accountPanelExpanded by remember(live) { mutableStateOf(false) }
        var summaries by remember(live) { mutableStateOf<List<LiveSession.SessionSummary>>(emptyList()) }
        var sessionsVersion by remember(live) { mutableStateOf(0) }
        var collapsedFolders by remember(live) { mutableStateOf(setOf<String>()) }
        LaunchedEffect(live, sessionsVersion) {
            summaries = runCatching { live.listSessions() }.getOrDefault(emptyList())
        }
        // 选择页的加载时机：刚连上时目录还没同步完，第一次 listSessions 经常是空；
        // 跟选择页一样，订阅 catalogDirty，目录一变 400ms 后静默重拉
        LaunchedEffect(live) {
            live.catalogDirty.collect {
                delay(400)
                summaries = runCatching { live.listSessions() }.getOrDefault(emptyList())
            }
        }
        // 文件夹：沿用选择页的分组格式 —— 📌 置顶 / 各工作目录 / 📦 已归档；
        // 行尾带轮数（SessionSummary.turns），置顶组按 pinnedIds 顺序
        val folders = remember(summaries, workspaceState, collapsedFolders) {
            val pinnedIds = workspaceState.pinnedIds
            val archivedIds = workspaceState.archivedIds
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
            val active = summaries.filter { it.sessionId !in archivedIds }
            val pinned = active.filter { it.sessionId in pinnedIds }
                .sortedBy { pinnedIds.indexOf(it.sessionId) }
            if (pinned.isNotEmpty()) out += ReplicaFolder(
                id = "pinned", name = "置顶",
                sessions = pinned.map { toSession(it, "pinned") },
                expanded = "pinned" !in collapsedFolders,
            )
            val byCwd = active.filter { it.sessionId !in pinnedIds }
                .groupBy { it.cwd.ifBlank { "(未知目录)" } }
                .toSortedMap(compareByDescending { it == summaries.firstOrNull()?.cwd })
            byCwd.forEach { (k, v) ->
                out += ReplicaFolder(
                    id = k, name = k,
                    sessions = v.map { toSession(it, k) },
                    expanded = k !in collapsedFolders,
                )
            }
            val archived = summaries.filter { it.sessionId in archivedIds }
            if (archived.isNotEmpty()) out += ReplicaFolder(
                id = "archived", name = "已归档",
                sessions = archived.map { toSession(it, "archived") },
                expanded = "archived" !in collapsedFolders,
            )
            out
        }
        val traceItems = remember(items) {
            items.mapNotNull { it.toTraceItem() }.takeLast(18)
        }
        val traceEvents = remember(items, live.sessionId) {
            live.rawEventsSnapshot()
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
        // 新建/重命名/分叉是异步的，服务端落盘后要重新拉一次会话列表
        val reloadSessions: () -> Unit = { scope.launch { delay(1200); sessionsVersion++ } }
        val actions = object : ChatReplicaActions {
            override fun onMenuClick() {}
            override fun onInviteClick() {}
            override fun onAvatarClick() {}
            override fun onNameClick() {}
            override fun onInputChange(text: String) { input = text }
            override fun onSend(text: String) {
                vm.sendPrompt(text)
                input = ""
            }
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
                vm.startNewSession()
                reloadSessions()
            }
            override fun onCloseSidebar() {}
            override fun onFolderToggle(folderId: String) {
                collapsedFolders = if (folderId in collapsedFolders) collapsedFolders - folderId
                else collapsedFolders + folderId
            }
            override fun onSessionClick(sessionId: String) { vm.openHistorical(sessionId) }
            override fun onSessionPinToggle(sessionId: String) {
                vm.setPinned(sessionId, sessionId !in workspaceState.pinnedIds)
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
                if (sessionId in workspaceState.archivedIds) {
                    vm.undoArchive(sessionId)
                } else {
                    val title = summaries.firstOrNull { it.sessionId == sessionId }?.title ?: ""
                    vm.archiveSession(sessionId, title)
                }
            }
            override fun onAccountToggle() { accountPanelExpanded = !accountPanelExpanded }
            override fun onAccountSelect(index: Int) {
                selectedAccount = index
                accountPanelExpanded = false
                val entry = vm.registry.entries.getOrNull(index) ?: return
                if (entry.name == vm.activeEntryName) return
                vm.disconnectAndReturn()
                vm.connectAndChat(entry)
            }
            override fun onAddConnection() { showAddSsh = true }
            override fun onSettingsClick() { showSettings = true }
        }
        val state = ChatReplicaUiState(
            input = input,
            selectedMode = selectedMode,
            accounts = accounts,
            selectedAccount = selectedAccount,
            accountPanelExpanded = accountPanelExpanded,
            folders = folders,
            traceItems = traceItems,
            traceEvents = traceEvents,
            traceChatItems = items,
            traceHasMoreHistory = live.transcript.hasMoreHistory,
            traceTurns = usage?.turns ?: (summaries.firstOrNull { it.sessionId == live.sessionId }?.turns ?: 0),
            traceSteps = usage?.steps ?: items.size,
            sessionLoadingText = null,
            statSpeed = usage?.speedText,
            statCacheHit = usage?.cacheHitText,
            statTotal = usage?.totalText,
            currentModelName = currentModel?.modelName ?: "选择模型",
            permissionLabel = permissionLabelFor(permission),
            currentSessionId = live.sessionId,
            switchingSessionId = vm.switchingSessionId,
            isRunning = running,
        )
        // 消息区采用官方 DSH 对话流渲染（无气泡 Markdown / 过程分组 / 搜索 / 工具卡 / 实时状态 / 交互卡片）
        ChatReplicaScreen(state, actions, dataSource) { listState, bottomPadding ->
            RemoteMessageList(
                live = live,
                listState = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 88.dp, bottom = bottomPadding),
                light = true,
                cards = cards,
                todos = todos,
                approvals = approvals,
                onCardAnswer = { callId, answers -> vm.answerCard(callId, answers) },
                onCardAct = { callId, verb -> vm.actOnCard(callId, verb) },
                onApprovalRespond = { eventId, allow -> vm.respondApproval(eventId, allow) },
            )
        }
        // 权限选择器：优先使用服务端 permissionPresets/catalog
        if (showPermissionPicker) {
            val presets = if (permissionCatalog.isNotEmpty()) permissionCatalog else listOf(
                LiveSession.PermissionOption("read-only", "只读", "只能读文件、不能改、不能执行命令"),
                LiveSession.PermissionOption("workspace-write", "工作区写入", "可在工作区内读写文件、执行命令"),
                LiveSession.PermissionOption("danger-full-access", "完全访问", "危险：可读写任意文件、执行任意命令"),
                LiveSession.PermissionOption("auto", "自动", "实验性：按需自动确认"),
            )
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
        if (showSettings) {
            LaunchedEffect(Unit) { vm.startSettingsSync() }
            DisposableEffect(Unit) { onDispose { vm.stopSettingsSync() } }
            SettingsScreen(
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
                onClose = { showSettings = false },
                onDisconnect = { showSettings = false; vm.disconnectAndReturn() },
                onRefresh = { vm.refreshDshSettings(); vm.refreshDshAccount() },
                onAcknowledgeChange = { vm.clearSettingsChangeNotice() },
                onOpenDocument = { vm.openDshSettingsDocument() },
                onMutateSetting = { ns, path, v, unset -> vm.mutateDshSetting(ns, path, v, unset) },
                onSetPromptMode = { mode -> vm.setPromptMode(mode) },
                onSelectModel = { p, m, effort -> vm.selectModel(p, m, effort) },
                onSetPermission = { vm.setPermission(it) },
                onSaveCredential = { ref, secret -> vm.saveCredential(ref, secret) },
                onClearCredential = { ref -> vm.clearCredential(ref) },
            )
        }
        return
    }

    // 网关列表也能进设置：展示离线快照与官方结构，连接后自动同步全部 DSH 服务端配置
    if (showListSettings) {
        BackHandler { showListSettings = false }
        val liveRef = vm.activeLive
        LaunchedEffect(liveRef) { vm.startSettingsSync() }
        DisposableEffect(Unit) { onDispose { vm.stopSettingsSync() } }
        val permission by vm.permission.collectAsState()
        SettingsScreen(
            dsh = dshUi(
                vm = vm,
                modelCatalog = null,
                currentModel = null,
                defaultModel = null,
                permission = permission,
                permissionCatalog = emptyList(),
                liveStatus = "未连接",
                sessionId = "",
                sessionCwd = "",
            ),
            onClose = { showListSettings = false },
            onDisconnect = { showListSettings = false },
            onRefresh = { vm.refreshDshSettings(); vm.refreshDshAccount() },
            onAcknowledgeChange = { vm.clearSettingsChangeNotice() },
            onOpenDocument = { vm.openDshSettingsDocument() },
            onMutateSetting = { ns, path, v, unset -> vm.mutateDshSetting(ns, path, v, unset) },
            onSetPromptMode = { mode -> vm.setPromptMode(mode) },
            onSelectModel = { p, m, effort -> vm.selectModel(p, m, effort) },
            onSetPermission = { vm.setPermission(it) },
            onSaveCredential = { ref, secret -> vm.saveCredential(ref, secret) },
            onClearCredential = { ref -> vm.clearCredential(ref) },
        )
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("网关") }, actions = {
                TextButton(onClick = { showKeyManager = true }) { Text("密钥") }
                TextButton(onClick = { showListSettings = true }) { Text("设置") }
            })
        },
        floatingActionButton = {
            var menu by remember { mutableStateOf(false) }
            Box {
                FloatingActionButton(onClick = { menu = true }) { Icon(Icons.Default.Add, "添加连接") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("智能连接（自动识别）") }, onClick = { menu = false; showAddAuto = true })
                    DropdownMenuItem(text = { Text("添加 SSH 连接") }, onClick = { menu = false; showAddSsh = true })
                    DropdownMenuItem(text = { Text("添加 Remote Gateway") }, onClick = { menu = false; showAddGateway = true })
                }
            }
        }
    ) { padding ->
        if (vm.registry.entries.isEmpty()) {
            Box(Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("还没有网关连接\n点击 + 添加 SSH 或 Remote Gateway 连接", textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        } else {
            LazyColumn(Modifier.padding(padding).fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    vm.connectingStatus?.let { statusText ->
                        Text(statusText, color = MaterialTheme.colorScheme.primary)
                    }
                }
                items(vm.registry.entries, key = { it.id }) { entry ->
                    GatewayCard(
                        entry = entry,
                        testing = vm.testing == entry.id,
                        onTest = { vm.runTest(entry) },
                        onConnect = { vm.connectAndChat(entry) },
                        onDelete = { vm.delete(entry.id) },
                        onEdit = { editingEntry = entry },
                        report = vm.testReport[entry.id],
                    )
                }
            }
        }
    }
}

@Composable
private fun GatewayCard(
    entry: GatewayEntry,
    testing: Boolean,
    onTest: () -> Unit,
    onConnect: () -> Unit,
    onDelete: () -> Unit,
    onEdit: () -> Unit,
    report: ConnectionTester.TestReport?,
) {
    var expanded by remember(entry.id) { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AssistChip(onClick = {}, label = { Text(if (entry.kind == ConnectionKind.SSH) "SSH" else "GATEWAY") })
                Spacer(Modifier.width(8.dp))
                Text(entry.name, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, "编辑") }
                IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, "删除") }
            }
            Text(
                if (entry.kind == ConnectionKind.SSH) entry.sshHost else entry.url,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (entry.kind == ConnectionKind.SSH && (entry.keyName.isNotBlank() || entry.password.isNotBlank())) {
                Text(
                    "认证: " + if (entry.keyName.isNotBlank()) "密钥 ${entry.keyName}" else "密码",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (entry.kind == ConnectionKind.SSH && entry.adopt) {
                Text(
                    "接管模式: 复用远端已有网关，不主动重启",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (entry.lastTestedAt > 0) {
                val fmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }
                Text(
                    "上次测试 ${fmt.format(Date(entry.lastTestedAt))} · ${entry.lastTestSummary}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onTest, enabled = !testing) {
                    Text(if (testing) "测试中…" else "测试连接")
                }
                Button(onClick = onConnect) {
                    Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(4.dp)); Text("连接")
                }
                if (report != null) TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "收起" else "详情") }
            }
            if (expanded && report != null) {
                Spacer(Modifier.height(8.dp))
                report.legs.forEach { leg ->
                    Text(
                        (if (leg.ok) "✓ " else "✗ ") + leg.name + " — " + leg.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (leg.ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

/**
 * 智能连接对话框：只填一个地址，自动识别 SSH / GATEWAY 两种连接方式。
 * - http(s)://… 或 host:port/path → 本地部署版（GATEWAY 直连）
 * - user@host[:port] / ssh://… / host[:port] → 客户端托管隧道（SSH）
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun AddAutoDialog(vm: GatewayViewModel, onDismiss: () -> Unit) {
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
            }
        },
        confirmButton = {
            TextButton(
                enabled = input.isNotBlank(),
                onClick = {
                    val entry = vm.addAuto(name, input, token, adopt)
                    onDismiss()
                    vm.runTest(entry)   // 建好后立即测试，结果在卡片上展示
                },
            ) { Text("添加并测试") }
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
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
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
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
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
    "read-only" -> "只读"
    "workspace-write" -> "工作区"
    "danger-full-access" -> "完全访问"
    "auto" -> "自动"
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
    account = vm.dshAccount,
    credentials = vm.dshCredentials,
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
)
