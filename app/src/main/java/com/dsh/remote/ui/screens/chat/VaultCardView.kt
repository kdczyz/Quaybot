package com.dsh.remote.ui.screens.chat

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.ui.draw.clip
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
import com.dsh.remote.gateway.VaultLoginMethod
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
 * 通用的登录方式选择器：7 种方式（验证码登录 / 邮箱登录 / 账号密码登录 / Google登录 /
 * iCloud登录 / GitHub登录 / 其他登录），选「其他登录」时展示手动输入登录方式框。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VaultLoginMethodSelector(
    selected: VaultLoginMethod?,
    customText: String,
    enabled: Boolean = true,
    label: String = "选择登录方式",
    onSelect: (VaultLoginMethod) -> Unit,
    onCustomChange: (String) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Text(
            text = label,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "所选登录方式将以提示词形式自动输入给 Agent",
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            VaultLoginMethod.entries.forEach { method ->
                val active = selected == method
                val accent = VaultCardTokens.green
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (active) accent.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    border = BorderStroke(
                        width = if (active) 1.2.dp else 0.8.dp,
                        color = if (active) accent else MaterialTheme.colorScheme.outlineVariant,
                    ),
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(enabled = enabled) { onSelect(method) },
                ) {
                    Text(
                        text = method.label,
                        fontSize = 12.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (active) accent else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
            }
        }
        if (selected == VaultLoginMethod.OTHER) {
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = customText,
                onValueChange = onCustomChange,
                label = { Text("手动输入登录方式") },
                placeholder = { Text("例如：微信登录、企业 SSO、手机号密码") },
                singleLine = true,
                enabled = enabled,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/**
 * 密码箱卡片（bot 发出的登录授权卡）。
 *
 * bot 只在消息里留一个 `[vault-card:vc_xxx]` 标记，卡片的来源链接、标题和公钥
 * 都由 App 直连网关拉取，不经过模型上下文；用户先选择登录方式，再填账号（及密码），
 * 本地加密提交后，明文既不进聊天记录也不进模型，登录方式会以提示词形式通知 Agent。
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

    // 卡片统一入口：未填直接进录入弹窗；已填进详情页（页内可内联编辑）。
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
                // 跨会话回填「已登录」态：按来源匹配密码箱里已有的记录，拿到 entryId 与登录方式。
                BotModeClient(client).fetchVaultEntries().getOrNull()
                    ?.firstOrNull { sameVaultOrigin(it.origin, fetched.origin) }
                    ?.let { entry ->
                        stored = VaultClient.Stored(
                            entryId = entry.entryId,
                            fingerprint = "",
                            username = entry.username,
                            loginMethod = entry.loginMethod,
                            loginMethodCustom = entry.loginMethodCustom,
                            loginMethodLabel = entry.loginMethodLabel,
                            hasPassword = entry.hasPassword,
                            loginPrompt = entry.loginPrompt,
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
                        text = "添加登录信息",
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
                    val savedLabel = stored?.loginMethodLabel?.takeIf { it.isNotBlank() }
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
                                text = when {
                                    stored != null && savedLabel != null -> "已保存 · $savedLabel"
                                    stored != null -> "已登录"
                                    else -> "选择登录方式并填写"
                                },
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
 * 卡片点进后的全屏详情：站点 / 登录方式 / 账号 / 使用权限 / 删除。
 * 编辑走页内内联：点右上角铅笔进入编辑态（登录方式 + 账号 + 新密码），同一按钮变保存。
 * 验证码登录不保存密码；切为需要密码的方式时要求填入新密码。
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
    val originalMethod = remember(stored?.loginMethod, card.loginMethodPrefill) {
        VaultLoginMethod.fromId(stored?.loginMethod)
            ?: VaultLoginMethod.fromId(card.loginMethodPrefill)
            ?: VaultLoginMethod.PASSWORD
    }
    val originalCustom = stored?.loginMethodCustom ?: card.loginMethodCustomPrefill
    val originalHasPassword = stored?.hasPassword ?: originalMethod.requiresPassword

    var editing by remember { mutableStateOf(false) }
    var editMethod by remember(originalMethod) { mutableStateOf<VaultLoginMethod?>(originalMethod) }
    var editCustom by remember(originalCustom) { mutableStateOf(originalCustom) }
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

    /** 保存：根据登录方式与是否填入新密码决定走元数据更新或加密重存。 */
    fun saveEdit() {
        val entryId = stored?.entryId
        if (entryId.isNullOrBlank()) {
            editError = "记录不存在，请重新存卡"
            return
        }
        val method = editMethod ?: run {
            editError = "请先选择登录方式"
            return
        }
        val cleanCustom = if (method.requiresCustom) editCustom.trim() else ""
        if (method.requiresCustom && cleanCustom.isEmpty()) {
            editError = "请手动输入登录方式"
            return
        }
        val cleanUser = editUsername.trim()
        if (cleanUser.isEmpty()) {
            editError = "账号不能为空"
            return
        }
        val newPass = editPassword
        val needsNewPassword = method.requiresPassword && !originalHasPassword
        if (needsNewPassword && newPass.isEmpty()) {
            editError = "原记录为验证码登录（无密码），切换为此登录方式需要输入密码"
            return
        }
        busy = true
        editError = null
        scope.launch {
            val client = BotModeClient(rpc)
            if (!method.requiresPassword || newPass.isEmpty()) {
                client.updateVaultUsername(entryId, cleanUser, method.id, cleanCustom)
                    .onSuccess {
                        onUpdated(
                            VaultClient.Stored(
                                entryId = entryId,
                                fingerprint = "",
                                username = cleanUser,
                                loginMethod = method.id,
                                loginMethodCustom = cleanCustom,
                                loginMethodLabel = VaultLoginMethod.formatLabel(method.id, cleanCustom),
                                hasPassword = method.requiresPassword && originalHasPassword,
                            )
                        )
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
                    loginMethodPrefill = method.id,
                    loginMethodCustomPrefill = cleanCustom,
                )
                if (minted.isFailure) {
                    editError = minted.exceptionOrNull()?.message ?: "生成存卡失败"
                    chars.fill('\u0000')
                    busy = false
                    return@launch
                }
                VaultClient.storeSecret(rpc, minted.getOrThrow(), cleanUser, chars, method.id, cleanCustom)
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
                    // ---- 登录方式 + 账号 + 密码：编辑态为输入框，浏览态为只读 ----
                    Surface(shape = RoundedCornerShape(14.dp), color = innerBg) {
                        Column {
                            if (editing) {
                                Box(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                                    VaultLoginMethodSelector(
                                        selected = editMethod,
                                        customText = editCustom,
                                        enabled = !busy,
                                        label = "登录方式",
                                        onSelect = { next ->
                                            editMethod = next
                                            if (!next.requiresPassword) editPassword = ""
                                            editError = null
                                        },
                                        onCustomChange = { editCustom = it; editError = null },
                                    )
                                }
                                OutlinedTextField(
                                    value = editUsername,
                                    onValueChange = { editUsername = it },
                                    label = { Text("账号") },
                                    placeholder = { Text(editMethod?.accountPlaceholder ?: "账号 / 邮箱") },
                                    singleLine = true,
                                    enabled = !busy,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                )
                                val chosenNeedsPass = editMethod?.requiresPassword ?: true
                                if (chosenNeedsPass) {
                                    val mustEnterPass = !originalHasPassword
                                    Spacer(Modifier.height(4.dp))
                                    OutlinedTextField(
                                        value = editPassword,
                                        onValueChange = { editPassword = it },
                                        label = {
                                            Text(if (mustEnterPass) "密码（必填）" else "新密码（留空保留旧密码）")
                                        },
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
                                        text = "验证码登录只需要输入账号，无需输入密码。",
                                        fontSize = 11.5.sp,
                                        color = VaultCardTokens.green,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                    )
                                }
                                Spacer(Modifier.height(6.dp))
                            } else {
                                Text(
                                    text = "登录方式：${VaultLoginMethod.formatLabel(originalMethod.id, originalCustom)}",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = VaultCardTokens.green,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                                    maxLines = 2,
                                )
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .height(1.dp)
                                        .background(dividerColor),
                                )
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
                                    text = if (originalHasPassword) "••••••••••" else "无需密码（验证码登录）",
                                    fontSize = if (originalHasPassword) 15.sp else 13.5.sp,
                                    color = if (originalHasPassword) titleColor else bodyColor,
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
 * 填入密码前必须先选择登录方式；验证码登录只需输入账号，无需输入密码。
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

    var selectedMethod by remember(card.cardId) {
        mutableStateOf(VaultLoginMethod.fromId(card.loginMethodPrefill))
    }
    var customMethod by remember(card.cardId) { mutableStateOf(card.loginMethodCustomPrefill) }
    var username by remember(card.cardId) { mutableStateOf(card.usernamePrefill) }
    var password by remember(card.cardId) { mutableStateOf("") }
    var busy by remember(card.cardId) { mutableStateOf(false) }
    var error by remember(card.cardId) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val needsPassword = selectedMethod?.requiresPassword ?: false
    val canSubmit = !busy
        && selectedMethod != null
        && (selectedMethod != VaultLoginMethod.OTHER || customMethod.isNotBlank())
        && (if (needsPassword) password.isNotEmpty() else username.isNotBlank())

    Dialog(onDismissRequest = { if (!busy) onDismiss() }) {
        Surface(shape = RoundedCornerShape(18.dp), tonalElevation = 3.dp) {
            Column(
                Modifier
                    .padding(18.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text("存入密码箱", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(2.dp))
                Text(card.title, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(card.origin, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(12.dp))
                VaultLoginMethodSelector(
                    selected = selectedMethod,
                    customText = customMethod,
                    enabled = !busy,
                    label = "第一步：选择登录方式",
                    onSelect = { next ->
                        selectedMethod = next
                        if (!next.requiresPassword) password = ""
                        error = null
                    },
                    onCustomChange = { customMethod = it; error = null },
                )
                Spacer(Modifier.height(12.dp))
                if (selectedMethod == null) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "请先在上方选择登录方式，再填写账号与密码。",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        )
                    }
                } else {
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it; error = null },
                        label = { Text("账号") },
                        placeholder = { Text(selectedMethod!!.accountPlaceholder) },
                        singleLine = true,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (needsPassword) {
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it; error = null },
                            label = { Text("密码") },
                            singleLine = true,
                            enabled = !busy,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        Spacer(Modifier.height(8.dp))
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = VaultCardTokens.green.copy(alpha = 0.12f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = "验证码登录只需要输入账号，无需输入密码。",
                                fontSize = 11.5.sp,
                                color = VaultCardTokens.green,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
                error?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = { if (!busy) onDismiss() }, enabled = !busy) { Text("取消") }
                    Spacer(Modifier.width(6.dp))
                    Button(
                        enabled = canSubmit,
                        onClick = {
                            val method = selectedMethod ?: return@Button
                            busy = true
                            error = null
                            val chars = if (method.requiresPassword) password.toCharArray() else CharArray(0)
                            val cleanCustom = if (method.requiresCustom) customMethod.trim() else ""
                            scope.launch {
                                VaultClient.storeSecret(
                                    rpc = rpc,
                                    card = card,
                                    username = username.trim(),
                                    password = chars,
                                    loginMethod = method.id,
                                    loginMethodCustom = cleanCustom,
                                )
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
                            Text(if (needsPassword) "加密存入" else "保存登录信息")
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
 * 设置页「改密码 / 修改凭据」入口：钉住已有记录的自助补卡。
 * 支持重新选择登录方式；选「验证码登录」时无需密码，仅保存账号与登录方式。
 */
@Composable
internal fun VaultRelockDialog(
    rpc: DshRpc?,
    origin: String,
    originKind: String,
    usernamePrefill: String,
    loginMethodPrefill: String = "",
    loginMethodCustomPrefill: String = "",
    onMint: suspend (username: String, loginMethod: String, loginMethodCustom: String) -> Result<VaultClient.Card>,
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

    var selectedMethod by remember { mutableStateOf(VaultLoginMethod.fromId(loginMethodPrefill)) }
    var customMethod by remember { mutableStateOf(loginMethodCustomPrefill) }
    var username by remember { mutableStateOf(usernamePrefill) }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val needsPassword = selectedMethod?.requiresPassword ?: false
    val canSubmit = !busy
        && rpc != null
        && selectedMethod != null
        && (selectedMethod != VaultLoginMethod.OTHER || customMethod.isNotBlank())
        && username.isNotBlank()
        && (!needsPassword || password.isNotEmpty())

    Dialog(onDismissRequest = { if (!busy) onDismiss() }) {
        Surface(shape = RoundedCornerShape(18.dp), tonalElevation = 3.dp) {
            Column(
                Modifier
                    .padding(18.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text("修改登录凭据", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(2.dp))
                Text(origin.ifBlank { "来源未知" }, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(12.dp))
                VaultLoginMethodSelector(
                    selected = selectedMethod,
                    customText = customMethod,
                    enabled = !busy,
                    label = "第一步：选择登录方式",
                    onSelect = { next ->
                        selectedMethod = next
                        if (!next.requiresPassword) password = ""
                        error = null
                    },
                    onCustomChange = { customMethod = it; error = null },
                )
                Spacer(Modifier.height(12.dp))
                if (selectedMethod == null) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "请先在上方选择登录方式，再填写账号与密码。",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        )
                    }
                } else {
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it; error = null },
                        label = { Text("账号") },
                        placeholder = { Text(selectedMethod!!.accountPlaceholder) },
                        singleLine = true,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (needsPassword) {
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it; error = null },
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
                    } else {
                        Spacer(Modifier.height(8.dp))
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = VaultCardTokens.green.copy(alpha = 0.12f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = "验证码登录只需要输入账号，无需输入密码。",
                                fontSize = 11.5.sp,
                                color = VaultCardTokens.green,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
                error?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = { if (!busy) onDismiss() }, enabled = !busy) { Text("取消") }
                    Spacer(Modifier.width(6.dp))
                    Button(
                        enabled = canSubmit,
                        onClick = {
                            val method = selectedMethod ?: return@Button
                            busy = true
                            error = null
                            val chars = if (method.requiresPassword) password.toCharArray() else CharArray(0)
                            val cleanCustom = if (method.requiresCustom) customMethod.trim() else ""
                            scope.launch {
                                val card = onMint(username.trim(), method.id, cleanCustom).getOrElse { failure ->
                                    chars.fill('\u0000')
                                    error = failure.message ?: "生成存卡失败"
                                    busy = false
                                    return@launch
                                }
                                VaultClient.storeSecret(
                                    rpc = rpc!!,
                                    card = card,
                                    username = username.trim(),
                                    password = chars,
                                    loginMethod = method.id,
                                    loginMethodCustom = cleanCustom,
                                )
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
                            Text(if (needsPassword) "加密存入" else "保存设置")
                        }
                    }
                }
            }
        }
    }
}

/**
 * 设置页「新增登录」弹窗：先填站点地址并选择登录方式（默认未选），
 * 选定登录方式后再填写账号（验证码登录无需密码，其余方式需填写密码）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VaultAddDialog(
    rpc: DshRpc?,
    originPrefill: String = "",
    originKindPrefill: String = "web",
    onMint: suspend (
        origin: String,
        originKind: String,
        title: String,
        username: String,
        loginMethod: String,
        loginMethodCustom: String,
    ) -> Result<VaultClient.Card>,
    onStored: (VaultClient.Stored) -> Unit,
    onDismiss: () -> Unit,
) {
    val view = LocalView.current
    DisposableEffect(Unit) {
        val activity = view.context.findActivity()
        val window = activity?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }

    var origin by remember { mutableStateOf(originPrefill) }
    var originKind by remember { mutableStateOf(originKindPrefill.ifBlank { "web" }) }
    var selectedMethod by remember { mutableStateOf<VaultLoginMethod?>(null) }
    var customMethod by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val needsPassword = selectedMethod?.requiresPassword ?: false
    val canSubmit = !busy
        && rpc != null
        && origin.isNotBlank()
        && selectedMethod != null
        && (selectedMethod != VaultLoginMethod.OTHER || customMethod.isNotBlank())
        && username.isNotBlank()
        && (!needsPassword || password.isNotEmpty())

    Dialog(onDismissRequest = { if (!busy) onDismiss() }) {
        Surface(shape = RoundedCornerShape(18.dp), tonalElevation = 3.dp) {
            Column(
                Modifier
                    .padding(18.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text("新增登录", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Text(
                    "站点地址需与登录页 URL 一致；先选择登录方式，再填写账号与密码。",
                    fontSize = 11.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = origin,
                    onValueChange = { origin = it; error = null },
                    label = { Text("站点 / 应用地址") },
                    placeholder = { Text("https://example.com/login") },
                    singleLine = true,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf("web" to "网页", "app" to "应用", "desktop" to "桌面").forEach { (kind, label) ->
                        val active = originKind == kind
                        val accent = VaultCardTokens.green
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = if (active) accent.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            border = BorderStroke(
                                width = if (active) 1.dp else 0.8.dp,
                                color = if (active) accent else MaterialTheme.colorScheme.outlineVariant,
                            ),
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable(enabled = !busy) { originKind = kind },
                        ) {
                            Text(
                                text = label,
                                fontSize = 11.5.sp,
                                color = if (active) accent else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                VaultLoginMethodSelector(
                    selected = selectedMethod,
                    customText = customMethod,
                    enabled = !busy,
                    label = "选择登录方式",
                    onSelect = { next ->
                        selectedMethod = next
                        if (!next.requiresPassword) password = ""
                        error = null
                    },
                    onCustomChange = { customMethod = it; error = null },
                )
                Spacer(Modifier.height(12.dp))
                if (selectedMethod == null) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "请先在上方选择登录方式，再填写账号与密码。",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        )
                    }
                } else {
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it; error = null },
                        label = { Text("账号") },
                        placeholder = { Text(selectedMethod!!.accountPlaceholder) },
                        singleLine = true,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (needsPassword) {
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it; error = null },
                            label = { Text("密码") },
                            singleLine = true,
                            enabled = !busy,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        Spacer(Modifier.height(8.dp))
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = VaultCardTokens.green.copy(alpha = 0.12f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = "验证码登录只需要输入账号，无需输入密码。",
                                fontSize = 11.5.sp,
                                color = VaultCardTokens.green,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
                error?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = { if (!busy) onDismiss() }, enabled = !busy) { Text("取消") }
                    Spacer(Modifier.width(6.dp))
                    Button(
                        enabled = canSubmit,
                        onClick = {
                            val method = selectedMethod ?: return@Button
                            busy = true
                            error = null
                            val chars = if (method.requiresPassword) password.toCharArray() else CharArray(0)
                            val cleanCustom = if (method.requiresCustom) customMethod.trim() else ""
                            val cleanOrigin = origin.trim()
                            val cleanUser = username.trim()
                            scope.launch {
                                val card = onMint(
                                    cleanOrigin,
                                    originKind,
                                    cleanOrigin,
                                    cleanUser,
                                    method.id,
                                    cleanCustom,
                                ).getOrElse { failure ->
                                    chars.fill('\u0000')
                                    error = failure.message ?: "生成存卡失败"
                                    busy = false
                                    return@launch
                                }
                                VaultClient.storeSecret(
                                    rpc = rpc!!,
                                    card = card,
                                    username = cleanUser,
                                    password = chars,
                                    loginMethod = method.id,
                                    loginMethodCustom = cleanCustom,
                                    mode = "new",
                                )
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
                            Text(if (needsPassword) "加密存入" else "保存登录信息")
                        }
                    }
                }
            }
        }
    }
}
