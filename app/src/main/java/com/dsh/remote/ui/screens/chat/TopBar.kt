package com.dsh.remote.ui.screens.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 悬浮顶栏：左菜单 + 中间连接状态胶囊提示（正在连接中 / 连接成功 / 异常可重连）+ 右更多。
 */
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
    connectionBannerText: String? = null,
    connectionBannerBusy: Boolean = false,
    connectionBannerSuccess: Boolean = false,
    connectionBannerError: Boolean = false,
    onBannerClick: () -> Unit = {},
    isBotMode: Boolean = false,
    onMenuClick: () -> Unit,
    onInviteClick: () -> Unit,
) {
    Box(modifier = modifier.fillMaxWidth().height(48.dp)) {
        IconButton(
            onClick = onMenuClick,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .size(42.dp)
                .shadow(
                    elevation = 6.dp,
                    shape = CircleShape,
                    clip = false,
                    ambientColor = Color(0xFF6B7280).copy(alpha = 0.38f),
                    spotColor = Color(0xFF6B7280).copy(alpha = 0.52f),
                )
                .clip(CircleShape)
                .background(SurfaceWhite),
        ) {
            Icon(Icons.Filled.Menu, contentDescription = "菜单", tint = TextWhite, modifier = Modifier.size(24.dp))
        }

        AnimatedVisibility(
            visible = !connectionBannerText.isNullOrBlank(),
            enter = fadeIn(tween(220)) + scaleIn(initialScale = 0.92f, animationSpec = tween(220)),
            exit = fadeOut(tween(260)) + scaleOut(targetScale = 0.94f, animationSpec = tween(260)),
            modifier = Modifier.align(Alignment.Center),
        ) {
            val dotColor = when {
                connectionBannerError -> Color(0xFFEF4444)
                connectionBannerSuccess -> Color(0xFF22C55E)
                else -> LinkBlue
            }
            val borderColor = when {
                connectionBannerError -> Color(0xFFEF4444).copy(alpha = 0.35f)
                connectionBannerSuccess -> Color(0xFF22C55E).copy(alpha = 0.35f)
                else -> BorderLight
            }
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = SurfaceWhite.copy(alpha = 0.95f),
                border = BorderStroke(1.dp, borderColor),
                shadowElevation = 2.dp,
                modifier = Modifier
                    .widthIn(max = 220.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .clickable(enabled = connectionBannerError, onClick = onBannerClick),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                ) {
                    if (connectionBannerBusy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(12.dp),
                            strokeWidth = 1.8.dp,
                            color = LinkBlue,
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(dotColor),
                        )
                    }
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = connectionBannerText.orEmpty(),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = TextWhite,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        IconButton(
            onClick = onInviteClick,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .size(42.dp)
                .shadow(
                    elevation = 6.dp,
                    shape = CircleShape,
                    clip = false,
                    ambientColor = Color(0xFF6B7280).copy(alpha = 0.38f),
                    spotColor = Color(0xFF6B7280).copy(alpha = 0.52f),
                )
                .clip(CircleShape)
                .background(SurfaceWhite),
        ) {
            Icon(
                imageVector = if (isBotMode) Icons.Filled.DesktopWindows else Icons.Filled.MoreHoriz,
                contentDescription = if (isBotMode) "虚拟屏幕" else "更多",
                tint = if (isBotMode) LinkBlue else TextWhite,
                modifier = Modifier.size(if (isBotMode) 21.dp else 24.dp),
            )
        }
    }
}
