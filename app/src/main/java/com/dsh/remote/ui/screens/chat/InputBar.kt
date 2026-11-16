package com.dsh.remote.ui.screens.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// 悬浮底部输入栏：点输入框（或开始打字）后展开变高，第二行显示模型切换与会话权限。
// 折叠时是单行（+ / 文本 / 麦克风或发送）；展开时上行是可多行文本框，
// 下行是 + / 选择模型 / 会话权限 / 麦克风或发送。
// 会话权限是 DSH permission preset：只读 / 工作区写入 / 完全访问 / 自动，
// 读 session/projections 的 values.permissions.currentValue，
// 切权限走 /permission 斜杠命令（session/command，真接口）。
// 展开条件：获得焦点 或 有文字 或 任意输入法面板可见——手写/语音输入时输入框
// 可能丢焦点，但只要键盘（任意模式）还在，模型与权限就一直展示。
// 注意：BasicTextField 必须固定在同一个组合位置（不随 expanded 条件移动），
// 否则获得焦点→展开→旧输入框被移除→新输入框没焦点→又折叠，来回抖、点不进去。
@Composable
internal fun ReplicaInputBar(
    input: String,
    onInputChange: (String) -> Unit,
    onSend: (String) -> Unit,
    modelName: String = "选择模型",
    permissionLabel: String = "权限",
    onModelClick: () -> Unit = {},
    onPermissionClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var isFocused by remember { mutableStateOf(false) }
    // 任意输入法面板可见时也展开（手写/语音模式下输入框可能丢焦点，但键盘还在）
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val expanded = isFocused || input.isNotBlank() || imeVisible
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(28.dp))
            .background(SurfaceWhite)
            .border(1.dp, BorderLight, RoundedCornerShape(28.dp))
            .padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!expanded) {
                IconButton(onClick = {}, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Filled.Add, contentDescription = "添加", tint = TextWhite)
                }
            }
            BasicTextField(
                value = input,
                onValueChange = onInputChange,
                modifier = Modifier
                    .weight(1f)
                    .onFocusChanged { isFocused = it.isFocused }
                    .padding(horizontal = if (expanded) 8.dp else 0.dp, vertical = 6.dp),
                singleLine = !expanded,
                maxLines = if (expanded) 5 else 1,
                textStyle = TextStyle(color = TextWhite, fontSize = 16.sp),
                decorationBox = { inner ->
                    if (input.isEmpty()) Text("消息", color = TextGray, fontSize = 16.sp)
                    inner()
                }
            )
            if (!expanded) {
                if (input.isBlank()) {
                    IconButton(onClick = {}, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Filled.Mic, contentDescription = "语音", tint = TextWhite)
                    }
                } else {
                    IconButton(
                        onClick = { onSend(input.trim()) },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(Icons.Filled.Send, contentDescription = "发送", tint = LinkBlue)
                    }
                }
                Spacer(modifier = Modifier.width(4.dp))
            }
        }
        if (expanded) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                IconButton(onClick = {}, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Filled.Add, contentDescription = "添加", tint = TextWhite)
                }
                TextButton(
                    onClick = onModelClick,
                    // 占剩余宽度的弹性位、内容过长时截断，绝不能把发送按钮顶出屏幕
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .clip(RoundedCornerShape(18.dp))
                        .border(1.dp, BorderLight, RoundedCornerShape(18.dp))
                ) {
                    Text(
                        modelName, color = TextWhite, fontSize = 14.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                TextButton(
                    onClick = onPermissionClick,
                    modifier = Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .border(1.dp, BorderLight, RoundedCornerShape(18.dp))
                ) {
                    Text(
                        permissionLabel,
                        color = TextWhite, fontSize = 14.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                if (input.isBlank()) {
                    IconButton(onClick = {}, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Filled.Mic, contentDescription = "语音", tint = TextWhite)
                    }
                } else {
                    IconButton(
                        onClick = { onSend(input.trim()) },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(Icons.Filled.Send, contentDescription = "发送", tint = LinkBlue)
                    }
                }
                Spacer(modifier = Modifier.width(4.dp))
            }
        }
    }
}
