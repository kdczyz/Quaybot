package com.dsh.remote.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dsh.remote.quayremote.QuayRemoteAccountStore
import com.dsh.remote.quayremote.QuayRemoteClient
import com.dsh.remote.quayremote.QuayRemoteModels
import com.dsh.remote.ui.screens.chat.BorderLight
import com.dsh.remote.ui.screens.chat.ChipBg
import com.dsh.remote.ui.screens.chat.LinkBlue
import com.dsh.remote.ui.screens.chat.SurfaceWhite
import com.dsh.remote.ui.screens.chat.TextGray
import com.dsh.remote.ui.screens.chat.TextWhite
import kotlinx.coroutines.launch

private enum class AuthMode { LOGIN, REGISTER, RESET }

/**
 * QuayRemote 账号弹窗（全原生 Compose，无 WebView）。
 * 未登录：登录 / 注册 / 找回密码三态 + GitHub 授权登录；
 * 已登录：列出账号设备，点设备换短期票据免密直连。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuayRemoteLoginDialog(
    baseUrl: String = QuayRemoteModels.DEFAULT_BASE_URL,
    vm: com.dsh.remote.ui.GatewayViewModel? = null,
    onSessionChanged: () -> Unit = {},
    onDismiss: () -> Unit,
    onSelectDevice: (QuayRemoteModels.Host, String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val accountStore = remember { QuayRemoteAccountStore(context) }
    val client = remember(baseUrl) { QuayRemoteClient(baseUrl) }
    val saved = remember { accountStore.load() }

    var mode by remember { mutableStateOf(AuthMode.LOGIN) }
    var email by remember { mutableStateOf(saved.email) }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var codeSent by remember { mutableStateOf(false) }
    var sessionCookie by remember { mutableStateOf(saved.sessionCookie) }
    var loggedIn by remember { mutableStateOf(saved.isLoggedIn) }
    var hosts by remember { mutableStateOf<List<QuayRemoteModels.Host>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var ticketingHost by remember { mutableStateOf("") }
    var deletingHost by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<QuayRemoteModels.Host?>(null) }
    var message by remember { mutableStateOf("") }
    var githubCode by remember { mutableStateOf("") }
    var changingPassword by remember { mutableStateOf(false) }

    val inputColors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
        focusedTextColor = TextWhite, unfocusedTextColor = TextWhite,
        focusedContainerColor = ChipBg, unfocusedContainerColor = ChipBg,
        focusedBorderColor = LinkBlue, unfocusedBorderColor = BorderLight,
        focusedLabelColor = LinkBlue, unfocusedLabelColor = TextGray,
        cursorColor = LinkBlue,
    )
    val fieldShape = RoundedCornerShape(14.dp)

    fun switchMode(next: AuthMode) {
        mode = next
        changingPassword = false
        message = ""
        codeSent = false
        code = ""
        confirmPassword = ""
    }

    /** 设备列表按在线优先排序，保证「第一台」总是当前可用的设备。 */
    fun sortHosts(list: List<QuayRemoteModels.Host>): List<QuayRemoteModels.Host> =
        list.sortedWith(compareByDescending<QuayRemoteModels.Host> { it.online }.thenBy { it.displayName })

    /**
     * 账号下只有一台设备时免手动选择：直接换短期票据并连接。
     * 多设备或换票失败时保留设备列表由用户手动点选。
     */
    suspend fun autoConnectSingleHost(): Boolean {
        val target = hosts.singleOrNull() ?: return false
        ticketingHost = target.hostId
        message = "正在连接 ${target.displayName}…"
        val result = client.fetchTicket(sessionCookie, target.hostId)
        ticketingHost = ""
        if (result.ok) {
            message = ""
            onSelectDevice(target, result.ticket)
            return true
        }
        message = result.error ?: "获取免密票据失败"
        return false
    }

    suspend fun loadHosts(cookie: String): Boolean {
        busy = true
        message = "正在读取账号设备…"
        val result = client.fetchHosts(cookie)
        busy = false
        if (result.ok) {
            hosts = sortHosts(result.hosts)
            message = if (result.hosts.isEmpty()) "该账号下暂无设备，请先在网页端添加宿主机。" else ""
            loggedIn = true
            if (result.hosts.size == 1) autoConnectSingleHost()
            return true
        }
        if (result.error?.contains("会话", ignoreCase = true) == true ||
            result.error?.contains("account_session", ignoreCase = true) == true
        ) {
            loggedIn = false
            sessionCookie = ""
            accountStore.clear()
            vm?.refreshQuayAccountSession()
            onSessionChanged()
        }
        message = result.error ?: "获取设备列表失败"
        return false
    }

    suspend fun deleteHost(target: QuayRemoteModels.Host) {
        deletingHost = target.hostId
        message = ""
        val result = client.deleteHost(sessionCookie, target.hostId)
        deletingHost = ""
        if (result.ok) {
            // 新接口返回剩余设备；旧 revoke 回退成功但列表拉取失败时，至少把当前行从本地列表移除。
            hosts = if (result.hosts.isNotEmpty()) {
                result.hosts
            } else {
                hosts.filterNot { it.hostId.equals(target.hostId, ignoreCase = true) }
            }
            message = ""
            vm?.refreshRemoteGatewayStatus()
            onSessionChanged()
            return
        }
        if (result.error?.contains("会话", ignoreCase = true) == true ||
            result.error?.contains("account_session", ignoreCase = true) == true
        ) {
            loggedIn = false
            sessionCookie = ""
            hosts = emptyList()
            accountStore.clear()
            vm?.refreshQuayAccountSession()
            onSessionChanged()
        }
        message = result.error ?: "删除设备失败"
    }

    /** 拿到登录会话（Set-Cookie）后统一落盘 + 拉设备。 */
    suspend fun acceptLogin(result: QuayRemoteModels.LoginResult): Boolean {
        if (!result.ok) {
            message = result.error ?: "登录失败"
            return false
        }
        val cookie = result.sessionCookie.ifBlank { sessionCookie }
        accountStore.save(
            QuayRemoteAccountStore.Session(
                baseUrl = QuayRemoteModels.normalizeBaseUrl(baseUrl),
                email = result.email.ifBlank { email.trim() },
                sessionCookie = cookie,
                loggedInAt = System.currentTimeMillis(),
            ),
        )
        vm?.refreshQuayAccountSession()
        onSessionChanged()
        sessionCookie = cookie
        password = ""
        code = ""
        changingPassword = false
        return loadHosts(cookie)
    }

    suspend fun sendCode() {
        if (email.isBlank()) { message = "请先填写邮箱"; return }
        busy = true
        message = "正在发送验证码…"
        val purpose = if (mode == AuthMode.RESET) "reset" else "register"
        val result = client.sendCode(email, purpose)
        busy = false
        if (result.ok) {
            codeSent = true
            message = "验证码已发送到 $email，请查收"
        } else {
            message = result.error ?: "发送失败"
        }
    }

    LaunchedEffect(saved.isLoggedIn) {
        if (saved.isLoggedIn) loadHosts(saved.sessionCookie)
    }

    // GitHub 深链回调：票据由 MainActivity/ViewModel 接住，这里打开弹窗后消费。
    val githubTicketHandled = remember { mutableStateOf(false) }
    LaunchedEffect(vm?.pendingGithubTicket) {
        val ticket = vm?.pendingGithubTicket
        if (!githubTicketHandled.value && !ticket.isNullOrBlank()) {
            githubTicketHandled.value = true
            vm.consumeGithubTicket()
            loggedIn = false
            mode = AuthMode.LOGIN
            busy = true
            message = "正在完成 GitHub 登录…"
            val result = client.consumeOAuthTicket(ticket)
            if (result.ok && result.sessionCookie.isNotBlank()) {
                // consume 响应已带 user.hosts：直接落盘并进入设备列表，
                // 不再额外请求 /api/account/hosts（该请求在某些网络下会挂起导致卡在"正在完成 GitHub 登录"）。
                val cookie = result.sessionCookie
                accountStore.save(
                    QuayRemoteAccountStore.Session(
                        baseUrl = QuayRemoteModels.normalizeBaseUrl(baseUrl),
                        email = result.email.ifBlank { email.trim() },
                        sessionCookie = cookie,
                        loggedInAt = System.currentTimeMillis(),
                    ),
                )
                vm?.refreshQuayAccountSession()
                onSessionChanged()
                sessionCookie = cookie
                hosts = sortHosts(result.hosts)
                password = ""
                code = ""
                loggedIn = true
                message = if (result.hosts.isEmpty()) "该账号下暂无设备，请先在网页端添加宿主机。" else ""
                busy = false
                if (result.hosts.size == 1) autoConnectSingleHost()
            } else {
                acceptLogin(result)
                busy = false
            }
        }
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SurfaceWhite,
        contentColor = TextWhite,
        dragHandle = {
            Box(
                Modifier.padding(top = 10.dp, bottom = 6.dp).size(width = 38.dp, height = 4.dp)
                    .clip(RoundedCornerShape(999.dp)).background(Color(0xFFC9CFD8)),
            )
        },
    ) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text("QuayRemote 账号", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TextWhite)
                    Spacer(Modifier.height(2.dp))
                    Text("登录中转账号，连接账号下的设备", fontSize = 12.5.sp, color = TextGray)
                }
                Surface(
                    shape = CircleShape, color = ChipBg, border = BorderStroke(1.dp, BorderLight),
                    modifier = Modifier.size(44.dp).clip(CircleShape).clickable(onClick = onDismiss),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Close, contentDescription = "关闭", tint = TextGray, modifier = Modifier.size(18.dp))
                    }
                }
            }
            Spacer(Modifier.height(14.dp))

            if (!loggedIn) {
                if (changingPassword) {
                    Text("修改密码", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextWhite)
                    Spacer(Modifier.height(3.dp))
                    Text(
                        "验证码将发送到 ${email.ifBlank { "当前账号邮箱" }}，验证后使用新密码重新登录。",
                        fontSize = 12.sp, lineHeight = 17.sp, color = TextGray,
                    )
                } else {
                    // 三态切换：登录 / 注册 / 找回
                    Surface(shape = RoundedCornerShape(12.dp), color = ChipBg, border = BorderStroke(1.dp, BorderLight), modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.fillMaxWidth().padding(3.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            AuthTab("登录", mode == AuthMode.LOGIN, Modifier.weight(1f)) { switchMode(AuthMode.LOGIN) }
                            AuthTab("注册", mode == AuthMode.REGISTER, Modifier.weight(1f)) { switchMode(AuthMode.REGISTER) }
                            AuthTab("找回密码", mode == AuthMode.RESET, Modifier.weight(1f)) { switchMode(AuthMode.RESET) }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))

                OutlinedTextField(
                    value = email, onValueChange = { email = it },
                    label = { Text("中转账号邮箱") }, placeholder = { Text("name@example.com") },
                    singleLine = true, shape = fieldShape, colors = inputColors,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = password, onValueChange = { password = it },
                    label = { Text(if (mode == AuthMode.REGISTER) "设置密码（至少 9 位含字母数字）" else if (mode == AuthMode.RESET) "新密码（至少 9 位含字母数字）" else "中转账号密码") },
                    placeholder = { Text("仅用于中转通道准入") },
                    singleLine = true, shape = fieldShape, colors = inputColors,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(if (showPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = null, tint = TextGray, modifier = Modifier.size(19.dp))
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )

                if (mode != AuthMode.LOGIN) {
                    Spacer(Modifier.height(10.dp))
                    if (mode == AuthMode.REGISTER) {
                        OutlinedTextField(
                            value = confirmPassword, onValueChange = { confirmPassword = it },
                            label = { Text("确认密码") }, singleLine = true, shape = fieldShape, colors = inputColors,
                            visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(10.dp))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = code, onValueChange = { code = it.filter { c -> c.isDigit() }.take(6) },
                            label = { Text("邮箱验证码") }, singleLine = true, shape = fieldShape, colors = inputColors,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(
                            onClick = { scope.launch { sendCode() } },
                            enabled = email.isNotBlank() && !busy,
                            shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, LinkBlue),
                            modifier = Modifier.height(56.dp),
                        ) { Text(if (codeSent) "重发" else "发验证码", color = LinkBlue, fontSize = 12.5.sp) }
                    }
                }

                Spacer(Modifier.height(8.dp))
                Text(
                    "中转密码只用于通道准入，与设备 DSH 解锁密码不同。",
                    fontSize = 11.5.sp, lineHeight = 16.sp, color = TextGray,
                )
                if (message.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(message, fontSize = 12.sp, color = Color(0xFFF59E0B))
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = onDismiss, shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, BorderLight),
                        modifier = Modifier.weight(0.8f).height(46.dp),
                    ) { Text("取消", color = TextGray, fontSize = 14.sp) }
                    Button(
                        enabled = email.isNotBlank() && password.isNotBlank() &&
                            (mode == AuthMode.LOGIN || code.length == 6) &&
                            (mode != AuthMode.REGISTER || password == confirmPassword) && !busy,
                        onClick = {
                            scope.launch {
                                busy = true
                                when (mode) {
                                    AuthMode.LOGIN -> {
                                        message = "正在登录…"
                                        acceptLogin(client.appLogin(email, password))
                                    }
                                    AuthMode.REGISTER -> {
                                        message = "正在注册…"
                                        acceptLogin(client.register(email, code, password))
                                    }
                                    AuthMode.RESET -> {
                                        message = "正在重置密码…"
                                        acceptLogin(client.resetPassword(email, code, password))
                                    }
                                }
                                busy = false
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = LinkBlue, disabledContainerColor = LinkBlue.copy(alpha = 0.35f)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1.4f).height(46.dp),
                    ) {
                        if (busy) CircularProgressIndicator(color = Color.White, modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        else Text(when (mode) {
                            AuthMode.LOGIN -> "登录"
                            AuthMode.REGISTER -> "注册"
                            AuthMode.RESET -> if (changingPassword) "确认修改" else "重置密码"
                        }, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                // GitHub 登录
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Box(Modifier.height(1.dp).weight(1f).background(BorderLight))
                    Text("  或  ", fontSize = 11.sp, color = TextGray)
                    Box(Modifier.height(1.dp).weight(1f).background(BorderLight))
                }
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = {
                        val intent = android.content.Intent(
                            android.content.Intent.ACTION_VIEW,
                            android.net.Uri.parse(client.githubAuthUrl()),
                        ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        runCatching { context.startActivity(intent) }
                            .onFailure { message = "无法打开浏览器，请检查是否安装了浏览器" }
                    },
                    shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, BorderLight),
                    modifier = Modifier.fillMaxWidth().height(46.dp),
                ) {
                    Text("使用 GitHub 授权登录（跳转浏览器）", color = TextWhite, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "在浏览器完成授权后会自动返回 App；若未自动返回，可在回调页面复制 6 位授权码，在下方粘贴登录：",
                    fontSize = 11.sp, lineHeight = 15.sp, color = TextGray,
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = githubCode,
                        onValueChange = { githubCode = it.filter { c -> c.isDigit() }.take(6) },
                        label = { Text("授权码（6 位）") },
                        singleLine = true, shape = fieldShape, colors = inputColors,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        enabled = githubCode.length == 6 && !busy,
                        onClick = {
                            scope.launch {
                                busy = true
                                message = "正在用授权码登录…"
                                acceptLogin(client.consumeOAuthCode(githubCode))
                                busy = false
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = LinkBlue, disabledContainerColor = LinkBlue.copy(alpha = 0.35f)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.height(56.dp),
                    ) { Text("登录", color = Color.White, fontSize = 13.sp) }
                }
            } else {
                // 已登录：设备列表
                if (email.isNotBlank()) {
                    Text("账号：$email", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = TextWhite)
                    Spacer(Modifier.height(10.dp))
                }
                if (busy) {
                    Box(Modifier.fillMaxWidth().height(180.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = LinkBlue)
                    }
                } else if (hosts.isEmpty()) {
                    Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                        Text(message.ifBlank { "暂无设备" }, fontSize = 13.sp, color = TextGray)
                    }
                } else {
                    Text("选择一台设备连接：", fontSize = 12.5.sp, color = TextGray)
                    Spacer(Modifier.height(8.dp))
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(hosts, key = { it.hostId }) { host ->
                            val rowEnabled = ticketingHost.isBlank() && deletingHost.isBlank()
                            QuayRemoteDeviceRow(
                                host = host,
                                connecting = ticketingHost == host.hostId,
                                deleting = deletingHost == host.hostId,
                                enabled = rowEnabled,
                                onClick = {
                                    scope.launch {
                                        ticketingHost = host.hostId
                                        message = "正在获取 ${host.displayName} 的免密票据…"
                                        val result = client.fetchTicket(sessionCookie, host.hostId)
                                        ticketingHost = ""
                                        if (result.ok) { message = ""; onSelectDevice(host, result.ticket) }
                                        else message = result.error ?: "获取免密票据失败"
                                    }
                                },
                                onDelete = { deleteTarget = host },
                            )
                        }
                    }
                }
                if (message.isNotBlank() && !busy && hosts.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(message, fontSize = 12.sp, color = Color(0xFFF59E0B))
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { scope.launch { loadHosts(sessionCookie) } },
                        enabled = deletingHost.isBlank() && ticketingHost.isBlank(),
                        shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, BorderLight),
                        modifier = Modifier.weight(1f).height(42.dp),
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = null, tint = LinkBlue, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("刷新设备", color = TextGray, fontSize = 12.5.sp)
                    }
                    OutlinedButton(
                        onClick = {
                            changingPassword = true
                            loggedIn = false
                            mode = AuthMode.RESET
                            password = ""
                            confirmPassword = ""
                            code = ""
                            codeSent = false
                            message = ""
                        },
                        shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, BorderLight),
                        modifier = Modifier.weight(1f).height(42.dp),
                    ) { Text("修改密码", color = LinkBlue, fontSize = 12.5.sp) }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        accountStore.clear()
                        vm?.refreshQuayAccountSession()
                        onSessionChanged()
                        mode = AuthMode.LOGIN
                        changingPassword = false
                        sessionCookie = ""; email = ""; hosts = emptyList(); loggedIn = false; message = ""
                    },
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, Color(0xFFDC2626).copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth().height(42.dp),
                ) { Text("退出登录", color = Color(0xFFDC2626), fontSize = 12.5.sp) }
            }
        }
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { if (deletingHost.isBlank()) deleteTarget = null },
            containerColor = SurfaceWhite,
            titleContentColor = TextWhite,
            title = {
                Text(
                    "删除「${target.displayName.ifBlank { target.hostId }}」？",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            },
            confirmButton = {
                TextButton(
                    enabled = deletingHost.isBlank(),
                    onClick = {
                        val removing = target
                        deleteTarget = null
                        scope.launch { deleteHost(removing) }
                    },
                ) {
                    Text("删除", color = Color(0xFFDC2626), fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(
                    enabled = deletingHost.isBlank(),
                    onClick = { deleteTarget = null },
                ) {
                    Text("取消", color = TextGray)
                }
            },
        )
    }

}

@Composable
private fun AuthTab(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(shape = RoundedCornerShape(9.dp), color = if (selected) LinkBlue else Color.Transparent,
        modifier = modifier.clip(RoundedCornerShape(9.dp)).clickable(onClick = onClick)) {
        Text(label, fontSize = 12.5.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) Color.White else TextGray, textAlign = TextAlign.Center,
            modifier = Modifier.padding(vertical = 8.dp).fillMaxWidth())
    }
}

@Composable
private fun QuayRemoteDeviceRow(
    host: QuayRemoteModels.Host,
    connecting: Boolean = false,
    deleting: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
    onDelete: () -> Unit = {},
) {
    val danger = Color(0xFFDC2626)
    Surface(
        shape = RoundedCornerShape(14.dp), color = ChipBg, border = BorderStroke(1.dp, BorderLight),
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .clickable(enabled = enabled && !deleting, onClick = onClick),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.size(38.dp).clip(CircleShape).background(LinkBlue.copy(alpha = 0.18f))) {
                Icon(Icons.Filled.Cloud, contentDescription = null, tint = LinkBlue, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(host.displayName, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextWhite, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(2.dp))
                Text(host.hostId, fontSize = 11.5.sp, color = TextGray, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(8.dp))
            if (connecting) {
                CircularProgressIndicator(color = LinkBlue, modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            } else {
                val onlineColor = if (host.online) Color(0xFF10B981) else Color(0xFF9CA3AF)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(onlineColor))
                    Spacer(Modifier.width(5.dp))
                    Text(if (host.online) "在线" else "离线", fontSize = 11.5.sp, color = onlineColor)
                }
            }
            Spacer(Modifier.width(8.dp))
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(danger.copy(alpha = 0.1f))
                    .clickable(enabled = enabled && !deleting, onClick = onDelete),
            ) {
                if (deleting) {
                    CircularProgressIndicator(color = danger, modifier = Modifier.size(15.dp), strokeWidth = 2.dp)
                } else {
                    Icon(
                        imageVector = QuayRemoteIcons.Trash,
                        contentDescription = "删除设备",
                        tint = danger,
                        modifier = Modifier.size(17.dp),
                    )
                }
            }
        }
    }
}
