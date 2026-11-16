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
import com.dsh.remote.ui.screens.chat.RemoteMessageList
import com.dsh.remote.ui.screens.chat.LinkBlue
import com.dsh.remote.ui.screens.chat.SettingsScreen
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
    var showKeyManager by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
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
    if (showKeyManager) KeyManagerDialog(vm) { showKeyManager = false }

    // 聊天页接管整个界面（复刻界面 ChatReplicaScreen + remote 适配器）。
    // 选择会话页已移除（2026-11-16）：会话改在左侧边栏展示，不再经过选择页。
    if (vm.inChat && vm.activeLive != null) {
        BackHandler {
            // 设置页开着时返回先关设置页，否则断开并回网关列表
            if (showSettings) showSettings = false
            else vm.disconnectAndReturn()
        }
        val live = vm.activeLive!!
        val scope = rememberCoroutineScope()
        val items by live.itemsFlow.collectAsState()
        val usage by live.usageFlow.collectAsState()
        val permission by live.permissionFlow.collectAsState()
        val modelCatalog by vm.modelCatalog.collectAsState()
        val currentModel by vm.currentModel.collectAsState()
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
            override fun onModelClick() {
                vm.loadModelCatalog()
                showModelPicker = true
            }
            override fun onPermissionClick() { showPermissionPicker = true }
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
            traceTurns = usage?.turns ?: (summaries.firstOrNull { it.sessionId == live.sessionId }?.turns ?: 0),
            traceSteps = usage?.steps ?: items.size,
            sessionLoadingText = vm.connectingStatus,
            statSpeed = usage?.speedText,
            statCacheHit = usage?.cacheHitText,
            statTotal = usage?.totalText,
            currentModelName = currentModel?.modelName ?: "选择模型",
            permissionLabel = permissionLabelFor(permission),
            currentSessionId = live.sessionId,
            switchingSessionId = vm.switchingSessionId,
        )
        // 消息区沿用 remote ChatScreen 的行渲染（气泡/Markdown/工具卡），不走复刻的浅色假气泡；
        // light = true：复刻入口是浅色页，消息用浅色主题（黑字）+ 助手灰气泡底 + 用户浅蓝气泡，
        // 否则深色主题的浅色文字在浅色页上发白、行内代码变黑块；
        // 顶栏/输入栏是悬浮覆盖层，列表上下各留 88/100dp 避开
        ChatReplicaScreen(state, actions, dataSource) { listState, bottomPadding ->
            RemoteMessageList(
                live = live,
                listState = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 88.dp, bottom = bottomPadding),
                light = true,
            )
        }
        // 权限选择器：DSH permission preset（只读 / 工作区写入 / 完全访问 / 自动）
        if (showPermissionPicker) {
            AlertDialog(
                onDismissRequest = { showPermissionPicker = false },
                title = { Text("会话权限") },
                text = {
                    LazyColumn(modifier = Modifier.fillMaxWidth()) {
                        val presets = listOf(
                            Triple("read-only", "只读", "只能读文件、不能改、不能执行命令"),
                            Triple("workspace-write", "工作区写入", "可在工作区内读写文件、执行命令"),
                            Triple("danger-full-access", "完全访问", "危险：可读写任意文件、执行任意命令"),
                            Triple("auto", "自动", "实验性：按需自动确认"),
                        )
                        items(presets.size) { idx ->
                            val (value, label, desc) = presets[idx]
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        vm.setPermission(value)
                                        showPermissionPicker = false
                                    }
                                    .padding(vertical = 10.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(label, color = TextWhite, fontSize = 16.sp)
                                    Text(desc, color = TextGray, fontSize = 13.sp)
                                }
                                if (permission == value) {
                                    Icon(Icons.Filled.Check, contentDescription = "当前", tint = LinkBlue)
                                }
                            }
                        }
                    }
                },
                confirmButton = {},
            )
        }
        // 设置页：全屏覆盖在聊天页之上，返回先关设置页（见上方 BackHandler）
        if (showModelPicker) {
            AlertDialog(
                onDismissRequest = { showModelPicker = false },
                title = { Text("选择模型") },
                text = {
                    when {
                        modelCatalog == null -> Text("加载中…")
                        modelCatalog!!.isEmpty() -> Text("暂无可用模型")
                        else -> LazyColumn(modifier = Modifier.fillMaxWidth()) {
                            val grouped = modelCatalog!!.groupBy { it.providerName }
                            grouped.forEach { (providerName, models) ->
                                item {
                                    Text(
                                        providerName,
                                        fontSize = 13.sp,
                                        color = TextGray,
                                        modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)
                                    )
                                }
                                items(models, key = { it.provider + "/" + it.modelId }) { model ->
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                vm.selectModel(model.provider, model.modelId)
                                                showModelPicker = false
                                            }
                                            .padding(vertical = 10.dp)
                                    ) {
                                        Text(
                                            model.modelName,
                                            fontSize = 16.sp,
                                            color = TextWhite,
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (currentModel?.provider == model.provider &&
                                            currentModel?.model == model.modelId
                                        ) {
                                            Icon(
                                                Icons.Filled.Check,
                                                contentDescription = "当前模型",
                                                tint = LinkBlue,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showModelPicker = false }) {
                        Text("取消")
                    }
                }
            )
        }
        if (showSettings) {
            val activeEntry = vm.registry.entries.firstOrNull { it.name == vm.activeEntryName }
            SettingsScreen(
                entry = activeEntry,
                liveStatus = liveStatus,
                sessionId = live.sessionId,
                sessionCwd = live.sessionCwd,
                selectedMode = selectedMode,
                onModeToggle = { actions.onModeToggle() },
                onDisconnect = { showSettings = false; vm.disconnectAndReturn() },
                onClose = { showSettings = false },
                cacheEnabled = vm.cacheEnabled,
                cacheMaxSessions = vm.cacheMaxSessions,
                cacheUsageText = vm.cacheUsageText,
                onCacheEnabledChange = { vm.updateCacheEnabled(it) },
                onCacheMaxSessionsChange = { vm.updateCacheMaxSessions(it) },
                onClearCache = { vm.clearCache() },
            )
        }
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("网关") }, actions = {
                TextButton(onClick = { showKeyManager = true }) { Text("密钥") }
            })
        },
        floatingActionButton = {
            var menu by remember { mutableStateOf(false) }
            Box {
                FloatingActionButton(onClick = { menu = true }) { Icon(Icons.Default.Add, "添加连接") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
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
                    if (vm.connectingStatus != null) {
                        Text(vm.connectingStatus!!, color = MaterialTheme.colorScheme.primary)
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

    val keys = remember(showAuth) { vm.listSshKeys() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("添加 SSH 连接") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("名称（唯一）") }, singleLine = true)
                OutlinedTextField(sshHost, { sshHost = it }, label = { Text("SSH host（user@host:22）") }, singleLine = true)
                OutlinedTextField(dshPath, { dshPath = it }, label = { Text("远端 dsh 路径（可选，探测失败时手填）") }, singleLine = true)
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
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && sshHost.isNotBlank(),
                onClick = {
                    vm.addSsh(name, sshHost, dshPath, remotePort.toIntOrNull() ?: 0, localPort.toIntOrNull() ?: 0, password, selectedKey)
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
    val keys = remember(showAuth) { vm.listSshKeys() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑 SSH 连接") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("名称（唯一）") }, singleLine = true)
                OutlinedTextField(sshHost, { sshHost = it }, label = { Text("SSH host（user@host:22）") }, singleLine = true)
                OutlinedTextField(dshPath, { dshPath = it }, label = { Text("远端 dsh 路径（可选）") }, singleLine = true)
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
