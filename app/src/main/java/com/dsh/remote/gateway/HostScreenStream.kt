package com.dsh.remote.gateway

import android.view.Surface
import kotlinx.serialization.json.JsonObject

/**
 * 「物理主屏幕」画面/控制流的统一接口。
 *
 * - [HostScreenWsStream]：新版 DSHV 二进制流（MediaCodec 硬解到 Surface）。
 * - [LegacyHostScreenStream]：旧版 dsh-quay-bot 只有旧版 screen 接口（DSH1 增量帧），
 *   该实现复用旧虚拟屏 WS 把 DSH1 帧合成 Bitmap 后绘制到同一个 Surface，让新版 App
 *   在旧插件上也能显示物理主屏幕，消除「not found / 未启用」。
 */
internal interface HostScreenStream {
    fun isUsable(): Boolean
    fun attachSurface(surface: Surface?)
    fun detachSurface(surface: Surface)
    fun requestTakeover(force: Boolean = false)
    fun releaseTakeover()
    fun dismissConflict()
    fun sendInput(input: JsonObject, overwriteMove: Boolean = false)
    fun close()
}
