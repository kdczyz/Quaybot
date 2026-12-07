package com.dsh.remote.island

import android.content.Context
import com.dsh.remote.ui.screens.chat.DshChatModel.ActivityKind

/**
 * 灵动岛左侧小图标：按当前工具调用实时切换，而不是固定 ic_stat_dsh。
 * 这里返回 drawable 资源名，渲染层用 context.resources.getIdentifier 解析，
 * 保持仲裁/状态层不依赖 Android 资源 ID（可单测、可回放）。
 */
object IslandIcons {

    const val DEFAULT = "ic_stat_dsh"

    /** 当前活动 → 单色小图标资源名。 */
    fun iconName(kind: ActivityKind?): String = when (kind) {
        ActivityKind.THINKING, ActivityKind.CONTEXT -> "ic_stat_thinking"
        ActivityKind.READ, ActivityKind.READ_IMAGE -> "ic_stat_file"
        ActivityKind.SEARCH -> "ic_stat_search"
        ActivityKind.EDIT, ActivityKind.WRITE -> "ic_stat_edit"
        ActivityKind.COMMANDS -> "ic_stat_terminal"
        ActivityKind.CODE -> "ic_stat_code"
        ActivityKind.WEB_SEARCH, ActivityKind.WEB_FETCH -> "ic_stat_web"
        ActivityKind.SUBAGENTS -> "ic_stat_subagent"
        ActivityKind.PLAN -> "ic_stat_plan"
        ActivityKind.QUESTIONS -> "ic_stat_question"
        ActivityKind.TOOLS -> "ic_stat_tool"
        null -> DEFAULT
    }

    /** 计划完成进度胶囊用清单图标。 */
    fun planProgressIconName(): String = "ic_stat_plan_progress"

    /**
     * 从快照推导图标资源名：始终优先当前实时工具活动（activityKind），
     * 让左侧图标随工具调用实时切换；没有活动时才按胶囊形态兜底。
     */
    fun iconNameFor(snap: IslandSnapshot): String = when {
        snap.activityKind != null -> iconName(snap.activityKind)
        snap.capsule is CapsuleView.SingleActivity -> iconName(snap.capsule.kind)
        snap.capsule is CapsuleView.PlanProgress -> planProgressIconName()
        else -> DEFAULT
    }

    /** 审批 / 提问等待态用盾牌 / 问号，让待办在图标层也可辨识。 */
    fun iconNameForPending(kind: PendingKind?): String = when (kind) {
        PendingKind.APPROVAL -> "ic_stat_plan"      // 复用清单勾，审批态在文案层已明确
        PendingKind.QUESTION, PendingKind.PLAN_REVIEW, PendingKind.ACTION_CARD -> "ic_stat_question"
        null -> DEFAULT
    }

    /** 把资源名解析成 drawable id，缺失时回落默认图标。 */
    fun resolve(context: Context, name: String): Int {
        if (name.isBlank()) return resolve(context, DEFAULT)
        val id = context.resources.getIdentifier(name, "drawable", context.packageName)
        return if (id != 0) id else resolveDefault(context)
    }

    private fun resolveDefault(context: Context): Int =
        context.resources.getIdentifier(DEFAULT, "drawable", context.packageName)
}
