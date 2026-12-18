package com.dsh.remote.ui.screens.chat

import android.graphics.Rect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 标准模式「应用内悬浮窗 + 系统原生画中画」桥接。
 *
 * 两种形态共用同一路远程屏幕：
 * - [inAppFloatingVisible]：应用内可拖动小窗，与 QuayBot 页面同时使用，不需要任何系统权限；
 * - [isInPip]：用户离开 App（按 Home / 切到其他应用）时自动切入 Android 原生 PiP，
 *   由系统提供关闭/展开按钮；回到 App 后恢复应用内悬浮窗。
 */
internal object HostScreenPipController {
    var inAppFloatingVisible by mutableStateOf(false)
    var isInPip by mutableStateOf(false)

    /** 应用内悬浮窗的位置（px，相对根容器）；-1 表示尚未初始化。 */
    var floatingX by mutableFloatStateOf(-1f)
    var floatingY by mutableFloatStateOf(-1f)
    /** 应用内悬浮窗宽度（px）；-1 表示使用默认尺寸。高度按远端屏幕比例推导。 */
    var floatingWidth by mutableFloatStateOf(-1f)

    /** 浮窗内点击「放大」时递增；由侧边栏宿主接收并打开全屏标准模式。 */
    var fullscreenRequest by mutableIntStateOf(0)

    /** 由 MainActivity 注册：进入原生 PiP；返回是否成功。 */
    var enterPip: ((screenW: Int, screenH: Int, sourceRect: Rect?) -> Boolean)? = null

    fun enter(screenW: Int, screenH: Int, sourceRect: Rect? = null): Boolean {
        val fn = enterPip ?: return false
        return runCatching { fn(screenW, screenH, sourceRect) }.getOrDefault(false)
    }

    fun openInApp() {
        inAppFloatingVisible = true
    }

    fun closeInApp() {
        inAppFloatingVisible = false
    }

    fun requestFullscreen() {
        fullscreenRequest += 1
    }
}
