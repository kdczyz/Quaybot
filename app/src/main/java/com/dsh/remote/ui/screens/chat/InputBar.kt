package com.dsh.remote.ui.screens.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 悬浮底部输入栏（双态对齐参考图一 / 图二）：
 * - 收起键盘（图一）：单行胶囊「+ | 发消息… | 蓝色圆形麦克风/停止钮」
 * - 调起键盘 / 有输入（图二）：上行全宽多行输入框，下行「+ · 当前模型胶囊 | 麦克风 · 发送/停止圆钮」
 *
 * `BasicTextField` 固定在同一个组合槽位中不随 `expanded` 移动位置，确保获焦或输入法切换不丢焦点。
 */
@Composable
internal fun ReplicaInputBar(
    input: String,
    onInputChange: (String) -> Unit,
    onSend: (String) -> Unit,
    onCancel: () -> Unit = {},
    isRunning: Boolean = false,
    modelName: String = "选择模型",
    permissionLabel: String = "权限",
    onModelClick: () -> Unit = {},
    onPermissionClick: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var isFocused by remember { mutableStateOf(false) }
    var addMenuExpanded by remember { mutableStateOf(false) }
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val expanded = isFocused || input.isNotBlank() || imeVisible
    val cardShape = RoundedCornerShape(if (expanded) 24.dp else 28.dp)

    Column(
        modifier = modifier
            .clip(cardShape)
            .background(SurfaceWhite)
            .border(1.dp, BorderLight, cardShape)
            .padding(
                horizontal = if (expanded) 12.dp else 8.dp,
                vertical = if (expanded) 10.dp else 7.dp,
            ),
    ) {
        Row(
            verticalAlignment = if (expanded) Alignment.Top else Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (!expanded) {
                AddButton(
                    modelName = modelName,
                    permissionLabel = permissionLabel,
                    onModelClick = onModelClick,
                    onPermissionClick = onPermissionClick,
                    menuExpanded = addMenuExpanded,
                    onMenuExpandedChange = { addMenuExpanded = it },
                )
                Spacer(Modifier.width(6.dp))
            }
            BasicTextField(
                value = input,
                onValueChange = onInputChange,
                cursorBrush = SolidColor(LinkBlue),
                modifier = Modifier
                    .weight(1f)
                    .onFocusChanged { isFocused = it.isFocused }
                    .padding(
                        horizontal = if (expanded) 4.dp else 4.dp,
                        vertical = if (expanded) 6.dp else 6.dp,
                    ),
                singleLine = !expanded,
                maxLines = if (expanded) 5 else 1,
                textStyle = TextStyle(color = TextWhite, fontSize = 16.sp, lineHeight = 22.sp),
                decorationBox = { inner ->
                    if (input.isEmpty()) {
                        Text(
                            text = "发消息…",
                            color = TextGray,
                            fontSize = 16.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    inner()
                },
            )
            if (!expanded) {
                Spacer(Modifier.width(6.dp))
                if (isRunning) {
                    StopButton(onCancel = onCancel)
                } else {
                    MicButton(filled = true)
                }
            }
        }

        if (expanded) {
            Spacer(Modifier.height(10.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                AddButton(
                    modelName = modelName,
                    permissionLabel = permissionLabel,
                    onModelClick = onModelClick,
                    onPermissionClick = onPermissionClick,
                    menuExpanded = addMenuExpanded,
                    onMenuExpandedChange = { addMenuExpanded = it },
                )
                Spacer(Modifier.width(8.dp))
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = ChipBg,
                    border = BorderStroke(1.dp, BorderLight),
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .clip(RoundedCornerShape(18.dp))
                        .clickable(onClick = onModelClick),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.AutoAwesome,
                            contentDescription = null,
                            tint = LinkBlue,
                            modifier = Modifier.size(15.dp),
                        )
                        Text(
                            text = modelName,
                            color = TextWhite,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                Spacer(Modifier.width(6.dp))
                MicButton(filled = false)
                Spacer(Modifier.width(8.dp))
                if (input.isBlank() && isRunning) {
                    StopButton(onCancel = onCancel)
                } else {
                    val canSend = input.isNotBlank()
                    val isLight = DshTheme.isLight
                    IconButton(
                        onClick = { if (canSend) onSend(input.trim()) },
                        enabled = canSend,
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(if (canSend) LinkBlue else if (isLight) Color(0xFFD5D9E2) else BubbleGray),
                    ) {
                        Icon(
                            Icons.Filled.ArrowUpward,
                            contentDescription = "发送",
                            tint = if (canSend || isLight) Color.White else TextGray,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StopButton(onCancel: () -> Unit) {
    IconButton(
        onClick = onCancel,
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(TextWhite),
    ) {
        Icon(Icons.Filled.Stop, contentDescription = "停止", tint = BgBlack, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun MicButton(filled: Boolean) {
    IconButton(
        onClick = {},
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(if (filled) LinkBlue else Color.Transparent),
    ) {
        Icon(
            Icons.Filled.Mic,
            contentDescription = "语音",
            tint = if (filled) Color.White else TextGray,
            modifier = Modifier.size(20.dp),
        )
    }
}

/** + 号按钮及其下拉菜单：选择模型 / 会话权限。 */
@Composable
private fun AddButton(
    modelName: String,
    permissionLabel: String,
    onModelClick: () -> Unit,
    onPermissionClick: () -> Unit,
    menuExpanded: Boolean,
    onMenuExpandedChange: (Boolean) -> Unit,
) {
    Box {
        IconButton(
            onClick = { onMenuExpandedChange(true) },
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(ChipBg)
                .border(1.dp, BorderLight, CircleShape),
        ) {
            Icon(Icons.Filled.Add, contentDescription = "添加", tint = TextWhite, modifier = Modifier.size(20.dp))
        }
        DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { onMenuExpandedChange(false) },
            containerColor = SurfaceWhite,
        ) {
            DropdownMenuItem(
                text = { Text("选择模型：$modelName", color = TextWhite) },
                onClick = { onMenuExpandedChange(false); onModelClick() },
            )
            DropdownMenuItem(
                text = { Text("会话权限：$permissionLabel", color = TextWhite) },
                onClick = { onMenuExpandedChange(false); onPermissionClick() },
            )
        }
    }
}
