package com.dsh.remote.ui.screens.chat

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dsh.remote.gateway.BotModeModels
import com.dsh.remote.ui.GatewayViewModel

/** BOT 模式独立设置页。普通模式的模型、权限、插件等 DSH 设置不出现在这里。 */
private enum class BotSettingsPage(val title: String) {
    HOME("BOT 设置"),
    OVERVIEW("BOT 概览"),
    SCREEN("虚拟屏"),
    ROUTINES("定时任务与产物"),
    VAULT("密码箱"),
    SYSTEM("系统与网关"),
}

@Composable
internal fun BotSettingsScreen(
    vm: GatewayViewModel,
    onClose: () -> Unit,
) {
    var page by remember { mutableStateOf(BotSettingsPage.HOME) }
    var editingBot by remember { mutableStateOf(false) }
    val state = vm.botModeState
    val activeBot = vm.activeBot()

    BackHandler(enabled = page != BotSettingsPage.HOME) { page = BotSettingsPage.HOME }
    LaunchedEffect(Unit) {
        vm.refreshBotMode()
        vm.refreshBotSystemConfig()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BgBlack),
    ) {
        BotSettingsTopBar(
            title = page.title,
            isHome = page == BotSettingsPage.HOME,
            loading = vm.botModeLoading || vm.botSystemConfigLoading,
            onBack = { if (page == BotSettingsPage.HOME) onClose() else page = BotSettingsPage.HOME },
            onRefresh = {
                vm.refreshBotMode()
                if (page == BotSettingsPage.VAULT) vm.refreshVaultEntries() else vm.refreshBotSystemConfig()
            },
        )
        when (page) {
            BotSettingsPage.HOME -> BotSettingsHome(
                vm = vm,
                bot = activeBot,
                onOpen = { page = it },
            )
            BotSettingsPage.OVERVIEW -> BotOverviewSettings(
                vm = vm,
                state = state,
                activeBot = activeBot,
                onEdit = { editingBot = true },
            )
            BotSettingsPage.SCREEN -> BotScreenSettings(vm = vm, bot = activeBot)
            BotSettingsPage.ROUTINES -> BotRoutineSettings(vm = vm, bot = activeBot)
            BotSettingsPage.VAULT -> VaultSettings(vm = vm)
            BotSettingsPage.SYSTEM -> BotSystemSettings(vm = vm)
        }
    }

    if (editingBot && activeBot != null) {
        BotEditorDialog(
            initialBot = activeBot,
            sections = state?.sections.orEmpty(),
            modelCatalog = vm.botModelCatalog,
            avatarCatalog = vm.botAvatarCatalog,
            onSave = { botId, draft ->
                vm.saveBot(botId, draft) { editingBot = false }
            },
            onDismiss = { editingBot = false },
        )
    }
}

@Composable
private fun BotSettingsTopBar(
    title: String,
    isHome: Boolean,
    loading: Boolean,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(
                if (isHome) Icons.Filled.Close else Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "返回",
                tint = TextWhite,
            )
        }
        Text(title, color = TextWhite, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.weight(1f))
        if (loading) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = LinkBlue)
            Spacer(Modifier.width(8.dp))
        }
        IconButton(onClick = onRefresh) {
            Icon(Icons.Filled.Refresh, contentDescription = "刷新", tint = TextGray)
        }
    }
}

@Composable
private fun BotSettingsHome(
    vm: GatewayViewModel,
    bot: BotModeModels.BotInfo?,
    onOpen: (BotSettingsPage) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            "这里只管理 BOT 及其虚拟屏、任务和 dsh-bot 网关。普通对话的模型、权限和插件仍在普通模式设置中。",
            color = TextGray,
            fontSize = 12.sp,
            lineHeight = 18.sp,
        )
        BotSettingsCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier.size(42.dp).clip(CircleShape).background(LinkBlue.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.SmartToy, null, tint = LinkBlue) }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(bot?.name ?: "尚未选择 BOT", color = TextWhite, fontWeight = FontWeight.SemiBold)
                    Text(
                        when {
                            bot == null -> "请先在 BOT 模式创建或选择一个 BOT"
                            bot.running -> "运行中 · ${bot.model.displayLabel}"
                            else -> "空闲 · ${bot.model.displayLabel}"
                        },
                        color = TextGray,
                        fontSize = 12.sp,
                    )
                }
                if (bot != null) {
                    Box(
                        modifier = Modifier.size(9.dp).clip(CircleShape)
                            .background(if (bot.running) Color(0xFF34D399) else TextGray),
                    )
                }
            }
        }
        BotSettingsGroup("BOT 功能") {
            BotNavRow(Icons.Filled.SmartToy, "BOT 概览", "人格、模型、审批策略与工作目录") { onOpen(BotSettingsPage.OVERVIEW) }
            BotNavRow(Icons.Filled.Computer, "虚拟屏", "运行状态、画质、帧率与人工接管") { onOpen(BotSettingsPage.SCREEN) }
            BotNavRow(Icons.Filled.Schedule, "定时任务与产物", "BOT 的 cron 任务、屏幕文件和交付物") { onOpen(BotSettingsPage.ROUTINES) }
        }
        BotSettingsGroup("DSH-BOT 服务") {
            BotNavRow(Icons.Filled.Lock, "密码箱（所有 BOT 通用）", "查看来源、账号和使用记录；密码永不显示") { onOpen(BotSettingsPage.VAULT) }
            BotNavRow(Icons.Filled.Settings, "系统与网关", "系统信息、磁盘监控与推送，与 dsh 共用配置") { onOpen(BotSettingsPage.SYSTEM) }
        }
        if (!vm.botModeError.isNullOrBlank()) {
            Text(vm.botModeError.orEmpty(), color = Color(0xFFFF8A80), fontSize = 12.sp)
        }
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun BotOverviewSettings(
    vm: GatewayViewModel,
    state: BotModeModels.BotModeSnapshot?,
    activeBot: BotModeModels.BotInfo?,
    onEdit: () -> Unit,
) {
    val bots = state?.visibleBots.orEmpty()
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        BotSettingsCard(title = "选择 BOT") {
            if (bots.isEmpty()) {
                Text("暂无 BOT，请返回 BOT 聊天页创建。", color = TextGray, fontSize = 13.sp)
            } else {
                bots.forEachIndexed { index, bot ->
                    if (index > 0) HorizontalDivider(color = BorderLight, modifier = Modifier.padding(vertical = 4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .clickable { vm.selectBot(bot.id) }.padding(vertical = 9.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier.size(30.dp).clip(CircleShape)
                                .background(parseBotColor(bot.avatar?.color ?: bot.color)),
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(bot.name, color = TextWhite, fontWeight = FontWeight.Medium)
                            Text(bot.role.ifBlank { bot.model.displayLabel }, color = TextGray, fontSize = 11.sp, maxLines = 1)
                        }
                        if (bot.id == activeBot?.id) Icon(Icons.Filled.Check, null, tint = LinkBlue, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
        if (activeBot != null) {
            BotSettingsCard(title = "当前 BOT") {
                BotInfoRow("名称", activeBot.name)
                BotInfoRow("角色", activeBot.role.ifBlank { "未设置" })
                BotInfoRow("模型", activeBot.model.displayLabel)
                BotInfoRow("思考强度", activeBot.model.reasoningEffort.ifBlank { "模型默认" })
                BotInfoRow("审批策略", when (activeBot.approvalPolicy) {
                    "auto" -> "自动批准"
                    "deny" -> "全部拒绝"
                    else -> "每次询问"
                })
                BotInfoRow("工作目录", activeBot.dir.ifBlank { "由 dsh-bot 分配" })
                BotInfoRow("会话", activeBot.sessionId.ifBlank { "等待分配" })
                if (activeBot.instructions.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text("人格与指令", color = TextGray, fontSize = 11.sp)
                    Text(activeBot.instructions, color = TextWhite, fontSize = 12.sp, lineHeight = 18.sp, maxLines = 8, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = onEdit,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = LinkBlue),
                ) {
                    Icon(Icons.Filled.Edit, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("编辑 BOT 设置")
                }
            }
        }
    }
}

@Composable
private fun BotScreenSettings(vm: GatewayViewModel, bot: BotModeModels.BotInfo?) {
    val screen = bot?.let { vm.botModeState?.screens?.get(it.id) }
    val busy = vm.botScreenActionBusy
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (bot == null) {
            BotSettingsCard { Text("请先选择一个 BOT。", color = TextGray) }
            return@Column
        }
        BotSettingsCard(title = "${bot.name} 的虚拟屏") {
            BotInfoRow("状态", screen?.state ?: "未启动")
            BotInfoRow("显示编号", screen?.display?.ifBlank { "—" } ?: "—")
            BotInfoRow("会话槽位", screen?.slot?.takeIf { it > 0 }?.toString() ?: "—")
            if (!screen?.error.isNullOrBlank()) Text(screen?.error.orEmpty(), color = Color(0xFFFF8A80), fontSize = 12.sp)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (screen?.isRunning == true) {
                    BotSmallButton("停止", enabled = !busy) { vm.stopBotScreen(bot.id) }
                    if (screen.isFrozen) BotSmallButton("解冻", enabled = !busy) { vm.thawBotScreen(bot.id) }
                    else BotSmallButton("冻结", enabled = !busy) { vm.freezeBotScreen(bot.id) }
                } else {
                    BotSmallButton("启动虚拟屏", enabled = !busy) { vm.startBotScreen(bot.id) }
                }
            }
            if (screen?.isRunning == true) {
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (screen.needsHuman) BotSmallButton("交还 BOT", enabled = !busy) { vm.releaseBotScreen(bot.id) }
                    else BotSmallButton("人工接管", enabled = !busy) { vm.takeoverBotScreen(bot.id) }
                    BotSmallButton("急停", enabled = !busy) { vm.brakeBotScreen(bot.id) }
                }
            }
        }
        BotSettingsCard(title = "画面质量") {
            Text("与 dsh-bot 的 system.config 共用，保存后从下一帧生效。", color = TextGray, fontSize = 12.sp)
            Spacer(Modifier.height(10.dp))
            BotChoiceRow(
                options = listOf("high" to "高画质", "balanced" to "均衡", "low" to "省流量"),
                selected = vm.screenQuality,
                onSelect = vm::applyScreenQuality,
            )
        }
        BotSettingsCard(title = "帧率上限") {
            BotChoiceRow(
                options = listOf("60" to "60 fps", "30" to "30 fps", "15" to "15 fps"),
                selected = vm.screenFrameRate.toString(),
                onSelect = { vm.applyScreenFrameRate(it.toInt()) },
            )
            Spacer(Modifier.height(6.dp))
            Text("高帧率会增加网关 CPU 与手机流量；远程网页操作建议 30 fps。", color = TextGray, fontSize = 11.sp)
        }
    }
}

@Composable
private fun BotRoutineSettings(vm: GatewayViewModel, bot: BotModeModels.BotInfo?) {
    val routines = vm.botModeState?.routines.orEmpty().filter { it.botId == bot?.id }
    var confirmDelete by remember { mutableStateOf<BotModeModels.BotRoutine?>(null) }
    LaunchedEffect(bot?.id) {
        if (bot != null) {
            vm.refreshBotScreenFiles(bot.id)
            vm.refreshBotArtifacts(bot.id)
        }
    }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        BotSettingsCard(title = "定时任务") {
            if (bot == null) Text("请先选择一个 BOT。", color = TextGray)
            else if (routines.isEmpty()) Text("当前 BOT 没有定时任务。新建与编辑在右侧虚拟屏面板的「任务」页。", color = TextGray, fontSize = 12.sp)
            routines.forEach { routine ->
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(routine.name, color = TextWhite, fontWeight = FontWeight.SemiBold)
                            Text(routine.cron, color = LinkBlue, fontSize = 11.sp)
                        }
                        Switch(
                            checked = routine.enabled,
                            onCheckedChange = { vm.toggleBotRoutine(routine.id, it) },
                            colors = SwitchDefaults.colors(checkedTrackColor = LinkBlue),
                        )
                    }
                    Text(routine.prompt, color = TextGray, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (routine.nextAt.isNotBlank()) Text("下次：${routine.nextAt}", color = TextGray, fontSize = 11.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                        BotSmallButton("立即运行") { vm.runBotRoutine(routine.id) }
                        BotSmallButton("删除", danger = true) { confirmDelete = routine }
                    }
                }
                HorizontalDivider(color = BorderLight)
            }
        }
        BotSettingsCard(title = "屏幕文件与产物") {
            BotInfoRow("屏幕文件", "${vm.botScreenFiles.size} 个")
            BotInfoRow("交付产物", "${vm.botArtifacts.size} 个")
            Spacer(Modifier.height(8.dp))
            Text("上传、下载、预览与删除仍在右侧虚拟屏面板操作；这里只显示当前 BOT 的数量，避免设置页重复一套文件管理器。", color = TextGray, fontSize = 12.sp, lineHeight = 18.sp)
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = {
                if (bot != null) {
                    vm.refreshBotScreenFiles(bot.id)
                    vm.refreshBotArtifacts(bot.id)
                }
            }) { Text("刷新数量", color = LinkBlue) }
        }
    }
    confirmDelete?.let { routine ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            containerColor = SurfaceWhite,
            title = { Text("删除定时任务？", color = TextWhite) },
            text = { Text("将删除「${routine.name}」，不会删除已产生的文件和产物。", color = TextGray) },
            confirmButton = {
                TextButton(onClick = { vm.deleteBotRoutine(routine.id); confirmDelete = null }) { Text("删除", color = Color(0xFFFF8A80)) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("取消", color = TextGray) } },
        )
    }
}

@Composable
private fun VaultSettings(vm: GatewayViewModel) {
    var pendingDelete by remember { mutableStateOf<BotModeModels.VaultEntrySummary?>(null) }
    LaunchedEffect(Unit) { vm.refreshVaultEntries() }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        BotSettingsGroup("所有 BOT 共用") {
            Text("这里展示全部 BOT 可使用的登录记录。只返回来源、账号、类型和使用时间；密码在服务端加密，接口无法读取或显示密码。", color = TextWhite, fontSize = 13.sp, lineHeight = 21.sp)
        }
        vm.vaultEntriesError?.takeIf { it.isNotBlank() }?.let {
            Text(it, color = Color(0xFFFF8A80), fontSize = 13.sp)
        }
        if (vm.vaultEntriesLoading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = LinkBlue)
        if (!vm.vaultEntriesLoading && vm.vaultEntries.isEmpty()) {
            Text("密码箱还没有记录。让任意 BOT 发出密码卡片并保存后，这里会显示来源和账号。", color = TextGray, fontSize = 13.sp, lineHeight = 20.sp)
        }
        vm.vaultEntries.forEach { entry ->
            BotSettingsCard {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (entry.originAvailable && entry.origin.isNotBlank()) entry.origin else "旧记录：来源需下次保存后恢复",
                        color = TextWhite,
                        fontWeight = FontWeight.Medium,
                        fontSize = 14.sp,
                    )
                    Text("账号：${entry.username.ifBlank { "未记录" }}", color = TextWhite, fontSize = 13.sp)
                    Text("类型：${if (entry.originKind == "app") "App 窗口" else "网页"}  ·  已使用 ${entry.useCount} 次", color = TextGray, fontSize = 12.sp)
                    Text("保存时间：${entry.createdAt.vaultTimeLabel()}", color = TextGray, fontSize = 12.sp)
                    Text("最近使用：${entry.lastUsedAt.vaultTimeLabel()}", color = TextGray, fontSize = 12.sp)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(
                            onClick = { pendingDelete = entry },
                            enabled = vm.vaultRevokingId == null,
                        ) {
                            if (vm.vaultRevokingId == entry.entryId) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Color(0xFFFF8A80), strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(if (vm.vaultRevokingId == entry.entryId) "删除中…" else "删除记录", color = Color(0xFFFF8A80))
                        }
                    }
                }
            }
        }
    }
    pendingDelete?.let { entry ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("删除这条密码箱记录？") },
            text = { Text("删除 ${entry.username.ifBlank { "该账号" }} 的来源记录后，所有 BOT 都不能再自动填充它。此操作不会显示密码。") },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    vm.revokeVaultEntry(entry.entryId)
                }) { Text("删除", color = Color(0xFFFF8A80)) }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("取消") } },
        )
    }
}

private fun String.vaultTimeLabel(): String =
    if (isBlank()) "从未" else replace('T', ' ').removeSuffix("Z").take(16) + if (endsWith("Z")) " UTC" else ""

@Composable
private fun BotSystemSettings(vm: GatewayViewModel) {
    val config = vm.botSystemConfig
    var enabled by remember(config) { mutableStateOf(config?.enabled ?: true) }
    var diskPath by remember(config) { mutableStateOf(config?.diskPaths?.firstOrNull() ?: "/") }
    var refreshSec by remember(config) { mutableStateOf(config?.refreshIntervalSec?.toString() ?: "2") }
    var pushUrl by remember(config) { mutableStateOf(config?.pushUrl.orEmpty()) }
    var pushSec by remember(config) { mutableStateOf(config?.pushIntervalSec?.toString() ?: "30") }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("这些字段直接保存到 dsh-quay-bot 的 system.config，并同步到 BotScreen 网关。管理员令牌和推送令牌不在手机端读取或展示。", color = TextGray, fontSize = 12.sp, lineHeight = 18.sp)
        if (config == null) {
            BotSettingsCard {
                if (vm.botSystemConfigLoading) CircularProgressIndicator(color = LinkBlue)
                else Text("尚未读取系统配置。", color = TextGray)
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { vm.refreshBotSystemConfig() }) { Text("重新读取", color = LinkBlue) }
            }
        } else {
            BotSettingsCard(title = "系统信息") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("启用系统信息接口", color = TextWhite)
                        Text("虚拟屏侧栏的 CPU、内存和磁盘状态", color = TextGray, fontSize = 11.sp)
                    }
                    Switch(checked = enabled, onCheckedChange = { enabled = it }, colors = SwitchDefaults.colors(checkedTrackColor = LinkBlue))
                }
                BotSettingsField("磁盘监控路径", diskPath, "例如 /") { diskPath = it }
                BotSettingsField("状态刷新间隔（秒）", refreshSec, "1–60") { refreshSec = it.filter(Char::isDigit).take(2) }
            }
            BotSettingsCard(title = "系统状态推送") {
                BotSettingsField("推送地址（留空关闭）", pushUrl, "https://…") { pushUrl = it }
                BotSettingsField("推送间隔（秒，0 为关闭）", pushSec, "0 或 5–3600") { pushSec = it.filter(Char::isDigit).take(4) }
            }
            BotSettingsCard(title = "BotScreen 网关") {
                BotInfoRow("实际地址", config.effectiveGatewayUrl.ifBlank { "http://127.0.0.1:6200" })
                BotInfoRow("同步状态", when (config.gatewaySynced) {
                    true -> "已同步"
                    false -> "同步失败"
                    null -> "读取时未提供"
                })
                if (config.gatewayError.isNotBlank()) Text(config.gatewayError, color = Color(0xFFFF8A80), fontSize = 12.sp)
            }
            Button(
                onClick = {
                    val next = config.copy(
                        enabled = enabled,
                        diskPaths = listOf(diskPath.trim().ifBlank { "/" }),
                        refreshIntervalSec = (refreshSec.toIntOrNull() ?: 2).coerceIn(1, 60),
                        pushUrl = pushUrl.trim(),
                        pushIntervalSec = (pushSec.toIntOrNull() ?: 30).let { if (it <= 0) 0 else it.coerceIn(5, 3600) },
                    )
                    vm.saveBotSystemConfig(next)
                },
                enabled = !vm.botSystemConfigSaving,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = LinkBlue),
            ) {
                if (vm.botSystemConfigSaving) CircularProgressIndicator(modifier = Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                else Text("保存 BOT 系统设置")
            }
        }
        vm.botSystemConfigError?.let { Text(it, color = Color(0xFFFF8A80), fontSize = 12.sp) }
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun BotSettingsGroup(title: String, content: @Composable () -> Unit) {
    Column {
        Text(title, color = TextGray, fontSize = 12.sp, modifier = Modifier.padding(start = 4.dp, bottom = 7.dp))
        Surface(color = SurfaceWhite, shape = RoundedCornerShape(16.dp)) { Column { content() } }
    }
}

@Composable
private fun BotSettingsCard(title: String? = null, content: @Composable () -> Unit) {
    Surface(color = SurfaceWhite, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            if (title != null) {
                Text(title, color = TextWhite, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(10.dp))
            }
            content()
        }
    }
}

@Composable
private fun BotNavRow(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = LinkBlue, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = TextWhite, fontWeight = FontWeight.Medium)
            Text(subtitle, color = TextGray, fontSize = 11.sp, maxLines = 2)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = TextGray)
    }
}

@Composable
private fun BotInfoRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.Top) {
        Text(label, color = TextGray, fontSize = 12.sp, modifier = Modifier.width(82.dp))
        Text(value, color = TextWhite, fontSize = 12.sp, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun BotChoiceRow(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (id, label) ->
            val active = id == selected
            Box(
                modifier = Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                    .background(if (active) LinkBlue else ChipBg)
                    .clickable { onSelect(id) }.padding(vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) { Text(label, color = if (active) Color.White else TextGray, fontSize = 12.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal) }
        }
    }
}

@Composable
private fun BotSmallButton(text: String, enabled: Boolean = true, danger: Boolean = false, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, enabled = enabled) {
        if (text == "立即运行") Icon(Icons.Filled.PlayArrow, null, modifier = Modifier.size(16.dp), tint = if (danger) Color(0xFFFF8A80) else LinkBlue)
        if (text == "删除") Icon(Icons.Filled.DeleteOutline, null, modifier = Modifier.size(16.dp), tint = Color(0xFFFF8A80))
        Text(text, color = if (danger) Color(0xFFFF8A80) else LinkBlue, fontSize = 12.sp)
    }
}

@Composable
private fun BotSettingsField(label: String, value: String, placeholder: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        placeholder = { Text(placeholder) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = TextWhite,
            unfocusedTextColor = TextWhite,
            focusedBorderColor = LinkBlue,
            unfocusedBorderColor = BorderLight,
            focusedLabelColor = LinkBlue,
            unfocusedLabelColor = TextGray,
        ),
    )
}
