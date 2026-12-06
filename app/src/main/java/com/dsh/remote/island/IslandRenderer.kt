package com.dsh.remote.island

import android.content.Context

/**
 * 统一渲染入口：把 snapshot 分发到三档适配层，并把通知 spec 持久化到宿主服务。
 * - A: OPPO SeedlingSupportSDK（白名单到位才真正发送）
 * - B: Android 16 原生 Live Updates（PromotedOngoing）
 * - C: 普通常驻通知兜底
 * 宿主：前台服务 DshKeepAliveService 依据持久化的 spec 常驻岛通知，进程被杀也能自恢复。
 */
class IslandRenderer(private val context: Context) {

    private val oppo = OppoFluidCloudAdapter(context)

    fun render(snap: IslandSnapshot) {
        // 只有真正的 Idle 才撤岛；DailyOverview（退后台今日概览）算有效上岛状态
        val idle = snap.capsule is CapsuleView.Idle
        if (idle) {
            clearAll()
            return
        }

        // 始终请求 Live Updates 提升：extras 在不支持的系统上会被安全忽略，
        // 由系统/ROM 自行决定是否提升为流体云胶囊。不要因为 core 缺方法或权限查询
        // 拿不到就放弃写入（否则 ColorOS 永远不会把它当实时活动）。
        val promoted = true

        // 1. 持久化 spec —— 前台服务据此在退后台/进程重启后重建岛（关键：退出 app 后仍在）
        val spec = IslandNotification.compose(snap, promoted)
        IslandNotification.save(context, spec)
        // 2. 宿主服务常驻并立即按 spec 显示岛：前台服务用 startForeground(id=20001) 发布，
        //    这是岛通知的唯一发布源；不再用 notify 同 id 覆盖（否则会丢掉 promoted extras 或闪烁）。
        IslandHostService.startOrUpdate(context, spec)

        // 3. A 档 OPPO SDK（白名单到位后走模板；与宿主通知并存）
        if (snap.capabilities.oppoSdkAvailable) oppo.update(snap)
    }

    fun requestPanel() {
        oppo.requestPanel()
    }

    fun clearAll() {
        oppo.clear()
        IslandNotification.clear(context)
        IslandHostService.stopIfIdle(context)
    }
}
