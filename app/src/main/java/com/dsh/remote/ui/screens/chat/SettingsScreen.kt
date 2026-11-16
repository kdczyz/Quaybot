package com.dsh.remote.ui.screens.chat

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dsh.remote.gateway.GatewayEntry

/**
 * 设置页：对接 DSH 官方网关的真实数据（不是假数据）。
 *
 * DSH 网关本身不向客户端暴露 settings 读/写 RPC（实查 api-gateway.md 无 settings
 * 端点；settings-controller 只有 openTextFile，即在宿主机上用文本编辑器打开设置文档），
 * 所以本页不伪造 DSH 的模型/账号设置项，只展示 App 能从网关读到的真实内容：
 * 当前网关连接、当前会话、以及 App 自身的设置；DSH 模型/账号请在 DSH Web 设置页改，
 * 本页会给出网关 URL（Remote Gateway 连接才有）。
 */
@Composable
internal fun SettingsScreen(
    entry: GatewayEntry?,
    liveStatus: String,
    sessionId: String,
    sessionCwd: String,
    selectedMode: ChatMode,
    onModeToggle: () -> Unit,
    onDisconnect: () -> Unit,
    onClose: () -> Unit,
    cacheEnabled: Boolean = true,
    cacheMaxSessions: Int = 100,
    cacheUsageText: String = "",
    onCacheEnabledChange: (Boolean) -> Unit = {},
    onCacheMaxSessionsChange: (Int) -> Unit = {},
    onClearCache: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val clipboard = LocalClipboardManager.current
    Surface(
        color = BgBlack,
        modifier = modifier.fillMaxSize()
    ) {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
            // 顶栏：返回 + 设置
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp)
            ) {
                IconButton(onClick = onClose) {
                    Icon(Icons.Filled.ArrowBack, contentDescription = "返回", tint = TextWhite)
                }
                Text("设置", color = TextWhite, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                // ---- DSH 网关（真实连接数据）----
                item {
                    SettingsSection("DSH 网关") {
                        SettingsRow("名称", entry?.name ?: "未连接")
                        SettingsRow("类型", entry?.kind?.name ?: "-")
                        val host = when {
                            !entry?.url.isNullOrBlank() -> entry!!.url
                            !entry?.sshHost.isNullOrBlank() -> entry!!.sshHost
                            else -> "-"
                        }
                        SettingsRow("地址", host)
                        SettingsRow("连接状态", liveStatus)
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(
                            onClick = onDisconnect,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = BubbleGray,
                                contentColor = TextWhite
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("断开连接") }
                    }
                }
                // ---- 当前会话（真实会话数据）----
                item {
                    SettingsSection("当前会话") {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SettingsRow("会话 ID", sessionId.ifBlank { "-" }, modifier = Modifier.weight(1f))
                            if (sessionId.isNotBlank()) {
                                IconButton(
                                    onClick = { clipboard.setText(AnnotatedString(sessionId)) },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(Icons.Filled.ContentCopy, contentDescription = "复制会话 ID", tint = TextGray, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                        SettingsRow("工作目录", sessionCwd.ifBlank { "-" })
                        SettingsRow("状态", liveStatus)
                    }
                }
                // ---- 应用 ----
                item {
                    SettingsSection("应用") {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("聊天模式", color = TextWhite, fontSize = 15.sp, modifier = Modifier.weight(1f))
                            Button(
                                onClick = onModeToggle,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = BubbleGray,
                                    contentColor = TextWhite
                                )
                            ) { Text(selectedMode.label, fontSize = 14.sp) }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            "键盘弹出时聊天内容随键盘上移（微信式跟随），最新消息贴在输入栏上方。",
                            color = TextGray, fontSize = 13.sp, lineHeight = 19.sp
                        )
                    }
                }
                // ---- 缓存（会话消息本地存储，切会话秒开）----
                item {
                    SettingsSection("缓存") {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("缓存会话消息", color = TextWhite, fontSize = 15.sp)
                                Text(
                                    "切会话时先显示本机缓存，再拉取最新数据刷新",
                                    color = TextGray, fontSize = 13.sp, lineHeight = 19.sp
                                )
                            }
                            Switch(
                                checked = cacheEnabled,
                                onCheckedChange = onCacheEnabledChange,
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("最多缓存会话", color = TextWhite, fontSize = 15.sp, modifier = Modifier.weight(1f))
                            Button(
                                onClick = {
                                    val next = when (cacheMaxSessions) {
                                        50 -> 100
                                        100 -> 500
                                        else -> 50
                                    }
                                    onCacheMaxSessionsChange(next)
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = BubbleGray,
                                    contentColor = TextWhite
                                )
                            ) { Text("$cacheMaxSessions 个", fontSize = 14.sp) }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        SettingsRow("已用缓存", cacheUsageText.ifBlank { "-" })
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(
                            onClick = onClearCache,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = BubbleGray,
                                contentColor = TextWhite
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("清除缓存") }
                    }
                }
                // ---- DSH 设置说明 ----
                item {
                    SettingsSection("DSH 设置") {
                        Text(
                            "DSH 的模型与账号设置在 DSH Web 设置页里改（网关宿主机上的设置文档，" +
                                "网关不向 App 暴露 settings 读/写接口）。" +
                                if (!entry?.url.isNullOrBlank()) "当前网关地址：" + entry!!.url else "",
                            color = TextGray, fontSize = 13.sp, lineHeight = 19.sp
                        )
                        if (!entry?.url.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Button(
                                onClick = { clipboard.setText(AnnotatedString(entry!!.url)) },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = BubbleGray,
                                    contentColor = TextWhite
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("复制网关地址") }
                        }
                    }
                }
                item { Spacer(modifier = Modifier.height(16.dp)) }
            }
        }
    }
}

@Composable
private fun SettingsSection(title: String, content: @Composable () -> Unit) {
    Column {
        Text(title, color = TextGray, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Spacer(modifier = Modifier.height(8.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(SurfaceWhite)
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                content()
            }
        }
    }
}

@Composable
private fun SettingsRow(label: String, value: String, modifier: Modifier = Modifier) {
    Row(
        verticalAlignment = Alignment.Top,
        modifier = modifier.fillMaxWidth()
    ) {
        Text(label, color = TextGray, fontSize = 15.sp, modifier = Modifier.width(88.dp))
        Text(value, color = TextWhite, fontSize = 15.sp, modifier = Modifier.weight(1f))
    }
}
