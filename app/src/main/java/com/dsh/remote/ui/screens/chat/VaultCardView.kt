package com.dsh.remote.ui.screens.chat

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.dsh.remote.gateway.VaultClient
import com.dsh.remote.net.DshRpc
import kotlinx.coroutines.launch

/**
 * 密码箱卡片。
 *
 * bot 只在消息里留一个 `[vault-card:vc_xxx]` 标记，卡片的来源链接、标题和公钥
 * 都由 App 直连网关拉取，不经过模型上下文；用户填完账号密码后本地加密提交，
 * 明文既不进聊天记录也不进模型。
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
    var open by remember(cardId) { mutableStateOf(false) }

    LaunchedEffect(cardId, rpc) {
        val client = rpc ?: run {
            error = "未连接网关"
            return@LaunchedEffect
        }
        VaultClient.fetchCard(client, cardId)
            .onSuccess { card = it }
            .onFailure { error = it.message ?: "卡片不可用" }
    }

    Surface(
        color = if (light) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(14.dp),
        tonalElevation = 1.dp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(
                text = "密码箱",
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(4.dp))
            when {
                error != null -> {
                    Text(error!!, fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.height(6.dp))
                    Text("让 bot 重新发一张卡片", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                card == null -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.width(14.dp).height(14.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("正在加载卡片…", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                stored != null -> {
                    Text(card!!.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "已存入保险箱 · 指纹 ${stored!!.fingerprint} · bot 会自动继续",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(card!!.origin, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                else -> {
                    val current = card!!
                    Text(current.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(2.dp))
                    Text(current.origin, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "点填写后只输入账号和密码，链接与标题已由 bot 填好。",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = { open = true }, enabled = rpc != null) { Text("填写账号密码") }
                }
            }
        }
    }

    val client = rpc
    if (open && card != null && client != null) {
        SecureEntryDialog(
            card = card!!,
            rpc = client,
            onDismiss = { open = false },
            onStored = { result ->
                stored = result
                open = false
            },
        )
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
                            CircularProgressIndicator(Modifier.width(14.dp).height(14.dp), strokeWidth = 2.dp)
                        } else {
                            Text("加密存入")
                        }
                    }
                }
            }
        }
    }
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
                            CircularProgressIndicator(Modifier.width(14.dp).height(14.dp), strokeWidth = 2.dp)
                        } else {
                            Text("加密存入")
                        }
                    }
                }
            }
        }
    }
}