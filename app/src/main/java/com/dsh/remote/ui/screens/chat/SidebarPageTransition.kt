package com.dsh.remote.ui.screens.chat

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith

/**
 * 侧栏内页切换（设置页 / 远程文件页）统一的「从侧边覆盖」转场：
 * 新页从右侧滑入并淡入，旧页向左退场并淡出，转场裁剪在侧栏范围内。
 */
internal fun AnimatedContentTransitionScope<*>.sidebarOverlayContentTransform(
    enteringOverlay: Boolean,
): ContentTransform {
    val enter = slideInHorizontally(
        animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing),
    ) { fullWidth -> (fullWidth * if (enteringOverlay) 0.24f else -0.24f).toInt() } +
        fadeIn(tween(durationMillis = 220, easing = FastOutSlowInEasing))
    val exit = slideOutHorizontally(
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
    ) { fullWidth -> (fullWidth * if (enteringOverlay) -0.16f else 0.16f).toInt() } +
        fadeOut(tween(durationMillis = 180))
    return (enter togetherWith exit).using(SizeTransform(clip = true))
}
