package com.dsh.remote.ui.screens.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp

// 悬浮顶栏：左菜单 + 右更多两个圆形按钮。
// 顶部中间的胶囊气泡（原“豆包”名称胶囊 + 圆形头像）已按要求移除。
// 保留原有入参签名中的头像/名字字段以兼容调用方，但不再渲染，避免调用方改动扩散。
@Composable
internal fun ReplicaTopBar(
    modifier: Modifier = Modifier,
    avatarExpanded: Boolean = false,
    onAvatarClick: () -> Unit = {},
    avatarSize: androidx.compose.ui.unit.Dp = 44.dp,
    nameExpanded: Boolean = false,
    onNameClick: () -> Unit = {},
    nameHPadding: androidx.compose.ui.unit.Dp = 10.dp,
    nameVPadding: androidx.compose.ui.unit.Dp = 3.dp,
    onMenuClick: () -> Unit,
    onInviteClick: () -> Unit
) {
    Box(modifier = modifier.fillMaxWidth().height(48.dp)) {
        IconButton(
            onClick = onMenuClick,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .size(42.dp)
                .clip(CircleShape)
                .background(SurfaceWhite)
        ) {
            Icon(Icons.Filled.Menu, contentDescription = "菜单", tint = TextWhite, modifier = Modifier.size(24.dp))
        }
        IconButton(
            onClick = onInviteClick,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .size(42.dp)
                .clip(CircleShape)
                .background(SurfaceWhite)
        ) {
            Icon(Icons.Filled.MoreHoriz, contentDescription = "更多", tint = TextWhite, modifier = Modifier.size(24.dp))
        }
    }
}
