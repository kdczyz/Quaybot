package com.dsh.remote.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.dsh.remote.ui.qr.QrCodeImage
import com.dsh.remote.ui.screens.chat.BorderLight
import com.dsh.remote.ui.screens.chat.ChipBg
import com.dsh.remote.ui.screens.chat.LinkBlue
import com.dsh.remote.ui.screens.chat.SurfaceWhite
import com.dsh.remote.ui.screens.chat.TextGray
import com.dsh.remote.ui.screens.chat.TextWhite

/**
 * 「添加主机」二级菜单：SSH 链接 / 网关连接 / QuayRemote 账号 / 本机 DSH / 扫码链接。
 * 所有添加入口（主机胶囊、空态按钮、横幅）统一先走这里，再进入对应的表单。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddHostMenu(
    onSsh: () -> Unit,
    onGateway: () -> Unit,
    onScan: () -> Unit,
    onQuayRemote: () -> Unit,
    onLocalDsh: () -> Unit = {},
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SurfaceWhite,
        contentColor = TextWhite,
        dragHandle = {
            Box(
                Modifier
                    .padding(top = 10.dp, bottom = 6.dp)
                    .size(width = 38.dp, height = 4.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xFFC9CFD8)),
            )
        },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text("添加主机", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TextWhite)
                    Spacer(Modifier.height(2.dp))
                    Text("选择连接方式", fontSize = 12.5.sp, color = TextGray)
                }
                Surface(
                    shape = CircleShape,
                    color = ChipBg,
                    border = BorderStroke(1.dp, BorderLight),
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onDismiss),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = "关闭菜单",
                            tint = TextGray,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            AddHostMenuItem(
                icon = Icons.Filled.Terminal,
                title = "SSH 链接",
                subtitle = "user@host:port + 密码或私钥，客户端托管隧道",
                onClick = onSsh,
            )
            Spacer(Modifier.height(8.dp))
            AddHostMenuItem(
                icon = Icons.Filled.Public,
                title = "网关连接",
                subtitle = "粘贴 https://host/?token=… 完整启动链接，远程直连",
                onClick = onGateway,
            )
            Spacer(Modifier.height(8.dp))
            AddHostMenuItem(
                icon = Icons.Filled.Cloud,
                title = "QuayRemote 账号",
                subtitle = "登录中转账号，自动发现并连接账号下的设备",
                onClick = onQuayRemote,
            )
            Spacer(Modifier.height(8.dp))
            AddHostMenuItem(
                icon = Icons.Filled.PhoneAndroid,
                title = "本机 DSH",
                subtitle = "在手机本机一键部署并自托管 DSH，自动检测并绑定连接",
                onClick = onLocalDsh,
            )
            Spacer(Modifier.height(8.dp))
            AddHostMenuItem(
                icon = Icons.Filled.QrCodeScanner,
                title = "扫码链接",
                subtitle = "扫描二维码自动识别网关链接或 SSH 串并预填",
                highlight = true,
                onClick = onScan,
            )
        }
    }
}

@Composable
private fun AddHostMenuItem(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    highlight: Boolean = false,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (highlight) LinkBlue.copy(alpha = 0.12f) else ChipBg,
        border = BorderStroke(1.dp, if (highlight) LinkBlue.copy(alpha = 0.55f) else BorderLight),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(if (highlight) LinkBlue.copy(alpha = 0.2f) else Color.White.copy(alpha = 0.06f)),
            ) {
                Icon(icon, contentDescription = null, tint = LinkBlue, modifier = Modifier.size(19.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = TextWhite)
                Spacer(Modifier.height(2.dp))
                Text(subtitle, fontSize = 11.5.sp, lineHeight = 16.sp, color = TextGray)
            }
        }
    }
}

/**
 * 二维码展示弹窗：把「完整启动链接」渲染成二维码，可复制链接。
 * `note` 用于「二维码不含 token，请使用启动链接」这类提示。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QrLinkDialog(
    title: String,
    subtitle: String,
    link: String,
    onDismiss: () -> Unit,
    note: String? = null,
) {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SurfaceWhite,
        contentColor = TextWhite,
        dragHandle = {
            Box(
                Modifier
                    .padding(top = 10.dp, bottom = 6.dp)
                    .size(width = 38.dp, height = 4.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xFFC9CFD8)),
            )
        },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TextWhite)
                    Spacer(Modifier.height(2.dp))
                    Text(subtitle, fontSize = 12.5.sp, color = TextGray)
                }
                Surface(
                    shape = CircleShape,
                    color = ChipBg,
                    border = BorderStroke(1.dp, BorderLight),
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onDismiss),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = "关闭二维码",
                            tint = TextGray,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color.White)
                        .padding(14.dp),
                ) {
                    if (link.isBlank()) {
                        Text("暂无可用链接，请先填写网关地址或 Token", fontSize = 13.sp, color = Color(0xFF475569))
                    } else {
                        QrCodeImage(
                            content = link,
                            modifier = Modifier
                                .size(240.dp)
                                .align(Alignment.Center),
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = ChipBg,
                    border = BorderStroke(1.dp, BorderLight),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = link.ifBlank { "—" },
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        lineHeight = 17.sp,
                        color = TextWhite,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }

                if (!note.isNullOrBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = note,
                        fontSize = 11.5.sp,
                        lineHeight = 17.sp,
                        color = Color(0xFFF59E0B),
                    )
                }

                Spacer(Modifier.height(14.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = {
                            if (link.isNotBlank()) {
                                clipboard.setText(AnnotatedString(link))
                                android.widget.Toast.makeText(context, "已复制链接", android.widget.Toast.LENGTH_SHORT).show()
                            }
                        },
                        enabled = link.isNotBlank(),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, BorderLight),
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp),
                    ) {
                        Icon(
                            Icons.Filled.ContentCopy,
                            contentDescription = null,
                            tint = LinkBlue,
                            modifier = Modifier.size(17.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("复制链接", color = TextGray, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                    }
                    OutlinedButton(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, BorderLight),
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp),
                    ) {
                        Text("关闭", color = TextGray, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
    }
}