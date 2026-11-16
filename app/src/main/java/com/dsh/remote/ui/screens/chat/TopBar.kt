package com.dsh.remote.ui.screens.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// 悬浮顶栏：原先在 ChatReplicaScreen.kt 末尾、主页面 draggable 外面的独立覆盖层。
// 移到外面是因为头像/胶囊的点击会被主页面跟手拖动的手势吞掉。
// 入口从 BoxWithConstraints 里传进带 offset + align 的 modifier，本文件只加高度。
@Composable
internal fun ReplicaTopBar(
    modifier: Modifier = Modifier,
    avatarExpanded: Boolean,
    onAvatarClick: () -> Unit,
    avatarSize: Dp,
    nameExpanded: Boolean,
    onNameClick: () -> Unit,
    nameHPadding: Dp,
    nameVPadding: Dp,
    onMenuClick: () -> Unit,
    onInviteClick: () -> Unit
) {
    Box(
        modifier = modifier.height(48.dp)
    ) {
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
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(avatarSize).clip(CircleShape).background(Color(0xFF3A3A3C))
                    .clickable { onAvatarClick() }
            ) {
                Text("豆", color = TextWhite, fontSize = if (avatarExpanded) 40.sp else 19.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(modifier = Modifier.height(3.dp))
            // 下方“豆包”胶囊锚定顶部变大：Column 是顶对齐纵向排布，
            // 胶囊变大时顶部位置不动，只向下和向左右延伸
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(if (nameExpanded) 14.dp else 10.dp))
                    .background(SurfaceWhite)
                    .clickable { onNameClick() }
                    .padding(horizontal = nameHPadding, vertical = nameVPadding)
            ) {
                Text("豆包", color = TextWhite, fontSize = if (nameExpanded) 21.sp else 14.sp)
            }
        }
        // 右上角“邀请”胶囊改成三个点圆形按钮，两边气泡再增大 10%（38→42dp）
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
