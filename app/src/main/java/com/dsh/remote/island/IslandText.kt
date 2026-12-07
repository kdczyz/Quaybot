package com.dsh.remote.island

import com.dsh.remote.ui.screens.chat.DshChatModel.ActivityKind

/**
 * 岛上的文案装配：把 ActivityKind / 工具参数摘要成极短文本。
 * 胶囊宽度约 96dp，主文本 ≤7 字为佳，副文本 ≤18 字；全角按 2、半角按 1 计宽。
 */
object IslandText {

    /** 胶囊主文本：短标签。 */
    fun capsuleLabel(kind: ActivityKind): String = when (kind) {
        ActivityKind.THINKING -> "思考中"
        ActivityKind.READ -> "查看文件"
        ActivityKind.READ_IMAGE -> "查看截图"
        ActivityKind.SEARCH -> "搜索代码"
        ActivityKind.WRITE -> "写入文件"
        ActivityKind.EDIT -> "修改文件"
        ActivityKind.COMMANDS -> "运行命令"
        ActivityKind.CODE -> "运行代码"
        ActivityKind.WEB_SEARCH -> "搜索网页"
        ActivityKind.WEB_FETCH -> "访问网页"
        ActivityKind.SUBAGENTS -> "协调子智能体"
        ActivityKind.PLAN -> "更新计划"
        ActivityKind.QUESTIONS -> "等你回答"
        ActivityKind.TOOLS -> "调用工具"
        ActivityKind.CONTEXT -> "思考中"
    }

    /** 无 activity 时的兜底标签。 */
    const val FALLBACK_LABEL = "模型响应中"

    /**
     * 全角按 2、半角按 1 计宽，超出则截断并追加 …。
     */
    fun fit(text: String, maxWidth: Int): String {
        if (text.isEmpty()) return text
        val sb = StringBuilder()
        var width = 0
        for (ch in text) {
            val w = if (isFullWidth(ch)) 2 else 1
            if (width + w > maxWidth) {
                // 预留 1 个全角宽度给省略号
                while (width > maxWidth - 2 && sb.isNotEmpty()) {
                    val last = sb[sb.length - 1]
                    width -= if (isFullWidth(last)) 2 else 1
                    sb.deleteCharAt(sb.length - 1)
                }
                sb.append('…')
                break
            }
            sb.append(ch)
            width += w
        }
        return sb.toString()
    }

    private fun isFullWidth(ch: Char): Boolean {
        val c = ch.code
        return c in 0x1100..0x115F || c == 0x2329 || c == 0x232A ||
            c in 0x2E80..0xA4CF || c in 0xAC00..0xD7A3 ||
            c in 0xF900..0xFAFF || c in 0xFE10..0xFE19 ||
            c in 0xFE30..0xFE6F || c in 0xFF00..0xFF60 ||
            c in 0xFFE0..0xFFE6 || c in 0x1F300..0x1FAFF
    }

    /** 从工具参数生成 ≤18 字摘要。arguments 是 JSON 字符串。 */
    fun detailOf(kind: ActivityKind, arguments: String?, name: String): String {
        val args = arguments.orEmpty()
        val raw = when (kind) {
            ActivityKind.READ, ActivityKind.READ_IMAGE -> firstString(args, "file_path", "path", "file", "url")
            ActivityKind.SEARCH -> firstString(args, "pattern", "query", "path")
                ?.let { "\"$it\"" }
            ActivityKind.WRITE, ActivityKind.EDIT ->
                firstString(args, "file_path", "path", "file")?.let { basename(it) }
            ActivityKind.COMMANDS, ActivityKind.CODE ->
                firstString(args, "command", "code", "cmd")?.lineSequence()?.firstOrNull()
            ActivityKind.WEB_SEARCH -> firstString(args, "query", "q")
            ActivityKind.WEB_FETCH -> firstString(args, "url")?.let { domainOf(it) }
            ActivityKind.SUBAGENTS -> firstString(args, "name", "subagent", "description")
            ActivityKind.QUESTIONS -> firstString(args, "questions")?.take(18)
            else -> null
        }
        return fit((raw ?: name).replace(Regex("\\s+"), " ").trim(), 18)
    }

    private fun firstString(json: String, vararg keys: String): String? {
        for (key in keys) {
            val regex = Regex("\"$key\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
            val m = regex.find(json) ?: continue
            return runCatching {
                m.groupValues[1].replace("\\\"", "\"").replace("\\\\", "\\")
                    .replace("\\n", "\n").replace("\\t", "\t")
            }.getOrNull()
        }
        return null
    }

    private fun basename(path: String): String = path.substringAfterLast('/').substringAfterLast('\\')

    private fun domainOf(url: String): String =
        url.substringAfter("://").substringBefore('/').substringBefore(':').ifBlank { url }

    /** 时长文本：mm:ss / h:mm。 */
    fun durationText(startMs: Long, nowMs: Long): String {
        if (startMs <= 0L) return "0:00"
        val totalSec = ((nowMs - startMs).coerceAtLeast(0L) / 1000L)
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return if (h > 0) "$h:${m.toString().padStart(2, '0')}" else "$m:${s.toString().padStart(2, '0')}"
    }

    /** 今日使用时长的可读文本。 */
    fun workTimeText(activeMs: Long): String {
        val min = activeMs / 60_000L
        return when {
            min < 1 -> "不足 1 分钟"
            min < 60 -> "$min 分钟"
            else -> {
                val h = min / 60
                val m = min % 60
                if (m == 0L) "$h 小时" else "$h 小时 $m 分"
            }
        }
    }

    /** token 可读文本。 */
    fun tokensText(tokens: Long): String = when {
        tokens <= 0 -> "0 tokens"
        tokens < 1000 -> "$tokens tokens"
        tokens < 1_000_000 -> {
            val k = tokens / 1000.0
            if (k < 10) String.format("%.1f", k) + "k tokens" else "${k.toLong()}k tokens"
        }
        else -> String.format("%.1f", tokens / 1_000_000.0) + "M tokens"
    }

    /** 快照指纹：只含决定显示内容的字段，避免计时走字触发更新。 */
    fun fingerprint(snapshot: IslandSnapshot): String {
        val cap = when (val c = snapshot.capsule) {
            is CapsuleView.RunningCount -> "rc:${c.count}"
            is CapsuleView.PlanProgress -> "pp:${c.done}/${c.total}"
            is CapsuleView.SingleActivity -> "sa:${c.sid}:${c.kind}:${c.label}:${c.detail}"
            is CapsuleView.DailyOverview -> "do:${c.workTimeText}:${c.tokensText}"
            is CapsuleView.DeviceStatus -> "dev:${c.deviceName}:${c.online}"
            CapsuleView.Idle -> "idle"
        }
        val pane = when (val p = snapshot.panel) {
            is PanelView.Pending -> "pd:" + p.items.joinToString("|") {
                "${it.kind}:${it.title}:${it.body}:${it.actions.joinToString(",") { a -> a.op }}"
            } + ":${p.totalPending}:${p.othersRunning}"
            is PanelView.DailyStats -> "ds:${p.dateLabel}:${p.workTimeText}:${p.tokensText}:${p.sessionsToday}"
            is PanelView.Plan -> "pl:${p.done}/${p.total}:" + p.steps.joinToString("|") { "${it.index}:${it.status}:${it.content}" }
            is PanelView.Device -> "dv:${p.name}:${p.online}:${p.detail}"
        }
        return "$cap#$pane#icon:${snapshot.activityKind ?: "none"}"
    }
}
