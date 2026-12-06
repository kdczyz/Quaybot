package com.dsh.remote.ui.screens.chat

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.dsh.remote.gateway.BotModeClient
import com.dsh.remote.gateway.VaultClient
import com.dsh.remote.net.DshRpc
import kotlinx.coroutines.launch

/**
 * 卡片配色令牌：bot 发出的「添加密码 / 登录授权」卡片统一走这一套，
 * 深色为参考图风格（炭灰底 + 绿勾 + 红删除），浅色用降饱和提亮变体而非反色。
 */
private object VaultCardTokens {
    val green: Color get() = if (DshTheme.isLight) Color(0xFF1FA97A) else Color(0xFF2DBE5B)
    val danger: Color get() = Color(0xFFF0375B)
    fun cardBg(light: Boolean) = if (light) Color(0xFFFFFFFF) else Color(0xFF23262E)
    fun innerBg(light: Boolean) = if (light) Color(0xFFF3F5F8) else Color(0xFF2C2F38)
    fun pageBg(light: Boolean) = if (light) Color(0xFFF5F6F7) else Color(0xFF141519)
    fun title(light: Boolean) = if (light) Color(0xFF1F2329) else Color(0xFFF2F3F5)
    fun body(light: Boolean) = if (light) Color(0xFF6B7280) else Color(0xFF9AA0AE)
    fun divider(light: Boolean) = if (light) Color(0xFFE2E5EE) else Color(0xFF3A3E49)
    fun iconBg(light: Boolean) = if (light) Color(0xFFE7F6EF) else Color(0xFF2A3D31)
}

/**
 * 密码箱卡片（bot 发出的登录授权卡）。
 *
 * bot 只在消息里留一个 `[vault-card:vc_xxx]` 标记，卡片的来源链接、标题和公钥
 * 都由 App 直连网关拉取，不经过模型上下文；用户填完账号密码后本地加密提交，
 * 明文既不进聊天记录也不进模型。
 *
 * 样式：紧凑会话卡（绿勾 + 标题 + 「用于 {站点}」 + 状态按钮），点卡片进入全屏详情页。
 */
@Composable
internal fun VaultCardView(
    rpc: DshRpc?,
    cardId: String,
    light: Boolean = false,
) {
    var card by remember(cardId) { mutableStateOf<VaultClient.Card?>(null) }
    var error by remember(cardId) { mutableStateOf<String?>(null) }
    var stored by remember(cardId) { mutableStateOf<VaultClient.Stored?>(null) }
    var openDetail by remember(cardId) { mutableStateOf(false) }
    var openEntry by remember(cardId) { mutableStateOf(false) }

    // 卡片统一入口：未填直接进录入弹窗（图二）；已填进详情页（图一，页内可内联编辑）。
    fun openCardSheet() {
        if (stored != null) openDetail = true else openEntry = true
    }

    LaunchedEffect(cardId, rpc) {
        val client = rpc ?: run {
            error = "未连接网关"
            return@LaunchedEffect
        }
        VaultClient.fetchCard(client, cardId)
            .onSuccess { fetched ->
                card = fetched
                // 跨会话回填「已登录」态：按来源匹配密码箱里已有的记录，拿到 entryId 供详情页删除。
                BotModeClient(client).fetchVaultEntries().getOrNull()
                    ?.firstOrNull { sameVaultOrigin(it.origin, fetched.origin) }
                    ?.let { entry ->
                        stored = VaultClient.Stored(
                            entryId = entry.entryId,
                            fingerprint = "",
                            username = entry.username,
                        )
                    }
            }
            .onFailure { error = it.message ?: "卡片不可用" }
    }

    val host = remember(card?.origin) { card?.origin?.let(::vaultSiteHost).orEmpty() }
    val titleColor = VaultCardTokens.title(light)
    val bodyColor = VaultCardTokens.body(light)

    Surface(
        color = VaultCardTokens.cardBg(light),
        shape = RoundedCornerShape(14.dp),
        tonalElevation = 1.dp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .clickable(enabled = card != null || error != null) { openCardSheet() },
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 绿勾图标
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .background(VaultCardTokens.iconBg(light), RoundedCornerShape(11.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Filled.Check,
                        contentDescription = null,
                        tint = VaultCardTokens.green,
                        modifier = Modifier.size(23.dp),
                    )
                }
                Spacer(Modifier.width(11.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "添加密码",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = titleColor,
                        maxLines = 1,
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = if (host.isNotBlank()) "用于$host" else (card?.origin ?: "登录信息"),
                        fontSize = 12.5.sp,
                        color = bodyColor,
                        maxLines = 1,
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            when {
                error != null -> {
                    Text(error!!, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "让 bot 重新发一张卡片",
                        fontSize = 11.sp,
                        color = bodyColor,
                    )
                }
                card == null -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = VaultCardTokens.green,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("正在加载卡片…", fontSize = 12.sp, color = bodyColor)
                    }
                }
                else -> {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = VaultCardTokens.innerBg(light),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(40.dp)
                            .clickable { openCardSheet() },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = if (stored != null) "已登录" else "填写账号密码",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (stored != null) VaultCardTokens.green else titleColor,
                            )
                        }
                    }
                }
            }
        }
    }

    val currentCard = card
    val client = rpc
    if (openDetail && currentCard != null && client != null) {
        VaultDetailScreen(
            card = currentCard,
            stored = stored,
            rpc = client,
            light = light,
            onDismiss = { openDetail = false },
            onUpdated = { result -> stored = result },
            onDeleted = { stored = null },
        )
    }

    if (openEntry && currentCard != null && client != null) {
        SecureEntryDialog(
            card = currentCard,
            rpc = client,
            onDismiss = { openEntry = false },
            onStored = { result ->
                stored = result
                openEntry = false
            },
        )
    }
}

/**
 * 卡片点进后的全屏详情：站点 / 账号 / 使用权限 / 删除，样式对齐参考图。
 * 编辑走页内内联：点右上角铅笔进入编辑态（账号框 + 新密码框），同一按钮变保存，
 * 不再弹新页面。密码不可读，留空表示保留旧密码，填入则本地加密后覆盖。
 * 与录入窗口一样加 FLAG_SECURE，截屏、录屏和最近任务缩略图都拿不到这一屏。
 */
@Composable
private fun VaultDetailScreen(
    card: VaultClient.Card,
    stored: VaultClient.Stored?,
    rpc: DshRpc,
    light: Boolean,
    onDismiss: () -> Unit,
    onUpdated: (VaultClient.Stored) -> Unit,
    onDeleted: () -> Unit,
) {
    val view = LocalView.current
    DisposableEffect(Unit) {
        val activity = view.context.findActivity()
        val window = activity?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }

    val host = remember(card.origin) { vaultSiteHost(card.origin) }
    val originalUsername = stored?.username?.takeIf { it.isNotBlank() } ?: card.usernamePrefill
    var editing by remember { mutableStateOf(false) }
    var editUsername by remember(originalUsername) { mutableStateOf(originalUsername) }
    var editPassword by remember(card.cardId) { mutableStateOf("") }
    var autoUse by remember(card.cardId) { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var editError by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf(false) }
    var deleteError by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val titleColor = VaultCardTokens.title(light)
    val bodyColor = VaultCardTokens.body(light)
    val innerBg = VaultCardTokens.innerBg(light)
    val dividerColor = VaultCardTokens.divider(light)
    val pageBg = VaultCardTokens.pageBg(light)

    /** 保存：账号走明文元数据更新；密码填了才 mint 一次性卡并重存覆盖。 */
    fun saveEdit() {
        val entryId = stored?.entryId
        if (entryId.isNullOrBlank()) {
            editError = "记录不存在，请重新存卡"
            return
        }
        val cleanUser = editUsername.trim()
        if (cleanUser.isEmpty()) {
            editError = "账号不能为空"
            return
        }
        val newPass = editPassword
        busy = true
        editError = null
        scope.launch {
            val client = BotModeClient(rpc)
            // 1) 账号有变化或没填新密码：只更新账号元数据
            // 2) 填了新密码：先 mint 钉住这条记录的一次性卡，再加密重存覆盖账号+密码
            if (newPass.isEmpty()) {
                client.updateVaultUsername(entryId, cleanUser)
                    .onSuccess {
                        onUpdated(VaultClient.Stored(entryId, "", cleanUser))
                        editPassword = ""
                        editing = false
                        busy = false
                    }
                    .onFailure {
                        editError = it.message ?: "保存失败"
                        busy = false
                    }
            } else {
                val chars = newPass.toCharArray()
                val minted = client.mintVaultCard(
                    origin = card.origin,
                    originKind = card.originKind,
                    usernamePrefill = cleanUser,
                    targetEntryId = entryId,
                )
                if (minted.isFailure) {
                    editError = minted.exceptionOrNull()?.message ?: "生成存卡失败"
                    chars.fill('\u0000')
                    busy = false
                    return@launch
                }
                VaultClient.storeSecret(rpc, minted.getOrThrow(), cleanUser, chars)
                    .onSuccess {
                        onUpdated(it)
                        editPassword = ""
                        editUsername = cleanUser
                        editing = false
                        busy = false
                    }
                    .onFailure {
                        editError = it.message ?: "保存失败"
                        busy = false
                    }
            }
        }
    }

    Dialog(
        onDismissRequest = { if (!busy && !deleting) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = pageBg) {
            Column(Modifier.fillMaxSize()) {
                // ---- 顶栏：返回 / 站点标题 / 编辑（编辑态变保存）----
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                ) {
                    VaultCircleIcon(
                        icon = Icons.AutoMirrored.Filled.ArrowBack,
                        label = "返回",
                        light = light,
                        onClick = { if (!editing) onDismiss() else { editing = false; editError = null } },
                    )
                    Text(
                        text = host.ifBlank { "登录信息" },
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = titleColor,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                    )
                    VaultCircleIcon(
                        icon = if (editing) Icons.Filled.Check else Icons.Filled.Edit,
                        label = if (editing) "保存" else "编辑登录信息",
                        light = light,
                        enabled = !busy && !deleting,
                        onClick = { if (editing) saveEdit() else editing = true },
                    )
                }

                Column(
                    Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 18.dp),
                ) {
                    Spacer(Modifier.height(10.dp))
                    // ---- 站点 ----
                    VaultDetailField(text = card.origin.ifBlank { host }, light = light)
                    Spacer(Modifier.height(12.dp))
                    // ---- 账号 + 密码：编辑态为输入框，浏览态为只读 ----
                    Surface(shape = RoundedCornerShape(14.dp), color = innerBg) {
                        Column {
                            if (editing) {
                                OutlinedTextField(
                                    value = editUsername,
                                    onValueChange = { editUsername = it },
                                    label = { Text("账号") },
                                    singleLine = true,
                                    enabled = !busy,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                )
                                Spacer(Modifier.height(4.dp))
                                OutlinedTextField(
                                    value = editPassword,
                                    onValueChange = { editPassword = it },
                                    label = { Text("新密码（留空保留旧密码）") },
                                    singleLine = true,
                                    enabled = !busy,
                                    visualTransformation = PasswordVisualTransformation(),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                )
                            } else {
                                Text(
                                    text = originalUsername.ifBlank { "未填写账号" },
                                    fontSize = 15.sp,
                                    color = titleColor,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
                                    maxLines = 1,
                                )
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .height(1.dp)
                                        .background(dividerColor),
                                )
                                Text(
                                    text = "••••••••••",
                                    fontSize = 15.sp,
                                    color = titleColor,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
                                )
                            }
                        }
                    }
                    if (editing) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "密码在手机本地加密后才提交，App、网关和对话里都拿不到明文。",
                            fontSize = 11.sp,
                            color = bodyColor,
                        )
                    }

                    Spacer(Modifier.height(22.dp))
                    Text("客服权限", fontSize = 12.5.sp, color = bodyColor)
                    Spacer(Modifier.height(8.dp))
                    Surface(shape = RoundedCornerShape(14.dp), color = innerBg) {
                        Column {
                            VaultPermissionRow(
                                text = "自动使用此登录信息",
                                checked = autoUse,
                                light = light,
                                onClick = { autoUse = true },
                            )
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(1.dp)
                                    .background(dividerColor),
                            )
                            VaultPermissionRow(
                                text = "使用此登录信息前始终询问",
                                checked = !autoUse,
                                light = light,
                                onClick = { autoUse = false },
                            )
                        }
                    }
                    editError?.let {
                        Spacer(Modifier.height(10.dp))
                        Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                    }
                    deleteError?.let {
                        Spacer(Modifier.height(10.dp))
                        Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                    }
                    Spacer(Modifier.height(28.dp))
                }

                // ---- 底部删除 ----
                Button(
                    onClick = {
                        val entryId = stored?.entryId
                        if (entryId.isNullOrBlank()) {
                            onDismiss()
                            return@Button
                        }
                        deleting = true
                        deleteError = null
                        scope.launch {
                            BotModeClient(rpc).revokeVaultEntry(entryId)
                                .onSuccess {
                                    deleting = false
                                    onDeleted()
                                    onDismiss()
                                }
                                .onFailure {
                                    deleting = false
                                    deleteError = it.message ?: "删除失败"
                                }
                        }
                    },
                    enabled = !deleting && !editing,
                    colors = ButtonDefaults.buttonColors(containerColor = VaultCardTokens.danger),
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .padding(horizontal = 18.dp),
                ) {
                    if (deleting) {
                        CircularProgressIndicator(
                            Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = Color.White,
                        )
                    } else {
                        Text("删除", fontSize = 15.sp, color = Color.White)
                    }
                }
                Spacer(Modifier.height(22.dp))
            }
        }
    }
}

/** 顶栏圆形图标按钮。 */
@Composable
private fun VaultCircleIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    light: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(42.dp)
            .background(VaultCardTokens.innerBg(light), CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon, contentDescription = label,
            tint = if (enabled) VaultCardTokens.title(light) else VaultCardTokens.body(light),
            modifier = Modifier.size(20.dp),
        )
    }
}

/** 详情页的只读单字段卡（站点）。 */
@Composable
private fun VaultDetailField(text: String, light: Boolean) {
    Surface(shape = RoundedCornerShape(14.dp), color = VaultCardTokens.innerBg(light)) {
        Text(
            text = text,
            fontSize = 15.sp,
            color = VaultCardTokens.title(light),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 18.dp),
            maxLines = 2,
        )
    }
}

/** 「客服权限」单选项，选中打勾。 */
@Composable
private fun VaultPermissionRow(
    text: String,
    checked: Boolean,
    light: Boolean,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 15.dp),
    ) {
        Text(
            text = text,
            fontSize = 14.5.sp,
            color = VaultCardTokens.title(light),
            modifier = Modifier.weight(1f),
        )
        if (checked) {
            Icon(
                Icons.Filled.Check,
                contentDescription = null,
                tint = VaultCardTokens.title(light),
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/**
 * 独立窗口录入 + FLAG_SECURE：截图、屏幕录制和最近任务缩略图都拿不到这张图。
 */
@Composable
private fun SecureEntryDialog(
    card: VaultClient.Card,
    rpc: DshRpc,
    onDismiss: () -> Unit,
    onStored: (VaultClient.Stored) -> Unit,
) {
    val view = LocalView.current
    DisposableEffect(Unit) {
        val activity = view.context.findActivity()
        val window = activity?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }

    var username by remember(card.cardId) { mutableStateOf(card.usernamePrefill) }
    var password by remember(card.cardId) { mutableStateOf("") }
    var busy by remember(card.cardId) { mutableStateOf(false) }
    var error by remember(card.cardId) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    Dialog(onDismissRequest = { if (!busy) onDismiss() }) {
        Surface(shape = RoundedCornerShape(18.dp), tonalElevation = 3.dp) {
            Column(Modifier.padding(18.dp)) {
                Text("存入密码箱", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(2.dp))
                Text(card.title, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(card.origin, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("账号") },
                    singleLine = true,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("密码") },
                    singleLine = true,
                    enabled = !busy,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                error?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = { if (!busy) onDismiss() }, enabled = !busy) { Text("取消") }
                    Spacer(Modifier.width(6.dp))
                    Button(
                        enabled = !busy && password.isNotEmpty(),
                        onClick = {
                            busy = true
                            error = null
                            val chars = password.toCharArray()
                            scope.launch {
                                VaultClient.storeSecret(rpc, card, username, chars)
                                    .onSuccess {
                                        password = ""
                                        onStored(it)
                                    }
                                    .onFailure {
                                        error = it.message ?: "存入失败"
                                        busy = false
                                    }
                            }
                        },
                    ) {
                        if (busy) {
                            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                        } else {
                            Text("加密存入")
                        }
                    }
                }
            }
        }
    }
}

/** 仓库里存的 origin 与卡片 origin 归一后是否同源（协议头 / 尾斜杠 / 大小写差异忽略）。 */
internal fun sameVaultOrigin(a: String, b: String): Boolean {
    fun norm(s: String) = vaultSiteHost(s).removePrefix("www.").lowercase().trimEnd('/')
    val x = norm(a)
    val y = norm(b)
    return x.isNotBlank() && x == y
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * 设置页「改密码」入口：钉住已有记录的自助补卡（App 先向网关要一张一次性卡片，
 * 重存即覆盖这条记录的密码）。与聊天卡片同一条端到端加密通路，密码不经过
 * 日志与对话；独立窗口 + FLAG_SECURE，截图与最近任务缩略图都拿不到。
 */
@Composable
internal fun VaultRelockDialog(
    rpc: DshRpc?,
    origin: String,
    originKind: String,
    usernamePrefill: String,
    onMint: suspend (username: String) -> Result<VaultClient.Card>,
    onStored: (stored: VaultClient.Stored, username: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val view = LocalView.current
    DisposableEffect(Unit) {
        val activity = view.context.findActivity()
        val window = activity?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }

    var username by remember { mutableStateOf(usernamePrefill) }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    Dialog(onDismissRequest = { if (!busy) onDismiss() }) {
        Surface(shape = RoundedCornerShape(18.dp), tonalElevation = 3.dp) {
            Column(Modifier.padding(18.dp)) {
                Text("修改密码", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(2.dp))
                Text(origin.ifBlank { "来源未知" }, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("账号") },
                    singleLine = true,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("新密码") },
                    singleLine = true,
                    enabled = !busy,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "密码在手机本地加密后才提交，App、网关和对话里都拿不到明文。",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                error?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = { if (!busy) onDismiss() }, enabled = !busy) { Text("取消") }
                    Spacer(Modifier.width(6.dp))
                    Button(
                        enabled = !busy && password.isNotEmpty() && rpc != null && username.isNotBlank(),
                        onClick = {
                            busy = true
                            error = null
                            val chars = password.toCharArray()
                            scope.launch {
                                val card = onMint(username.trim()).getOrElse { failure ->
                                    error = failure.message ?: "生成存卡失败"
                                    busy = false
                                    return@launch
                                }
                                VaultClient.storeSecret(rpc!!, card, username.trim(), chars)
                                    .onSuccess {
                                        password = ""
                                        onStored(it, username.trim())
                                    }
                                    .onFailure {
                                        error = it.message ?: "存入失败"
                                        busy = false
                                    }
                            }
                        },
                    ) {
                        if (busy) {
                            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                        } else {
                            Text("加密存入")
                        }
                    }
                }
            }
        }
    }
}
