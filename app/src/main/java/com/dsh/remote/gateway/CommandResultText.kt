package com.dsh.remote.gateway

/**
 * 服务端指令返回的 `kind:"error"` 文案处理。
 *
 * 这类错误和「指令没发出去」是两回事：`commands/execute` 已经投递、handler 已执行，
 * 只是它自己返回了失败结论（例如 `/compact` 认为剩余历史太小、没必要压缩）。
 * 直接把英文原文当「发送失败」弹给用户会误导，所以这里做两件事：
 * 1. 把已知的、按字面看不懂的英文结论换成中文；
 * 2. 保留原文关键信息（token 数、条目数）方便对照会话日志。
 */
object CommandResultText {

    /** 已知结论的汉化映射：英文小写关键字（做 contains 匹配，保持鲁棒） → 中文。 */
    private val KNOWN: List<Pair<String, String>> = listOf(
        "compaction could not produce a useful summary" to
            "本次 /compact 未生效：剩余历史太小，模型生成的摘要不比原文短，DSH 因此拒绝应用（原始内容保持不变，可继续对话）",
        "compaction is unavailable because this process has an active compaction" to
            "现在不能压缩：已有压缩在进行，或会话还没空闲，请等本轮结束后再试",
        "summary is not smaller than the shadowed content" to
            "摘要没有比被压缩的内容更短，DSH 拒绝应用（说明剩余历史已经很小，无需再压缩）",
        "does not accept attachments" to
            "该指令不接受附件，请先移除附件再发送",
    )

    /**
     * 把服务端返回的指令错误文案转成面向用户的一句话。
     * 未知文案原样返回（不做臆测），空文案给通用兜底。
     */
    fun humanize(raw: String?): String {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return "指令已送达，但服务端未给出结论"
        val lower = text.lowercase()
        for ((needle, zh) in KNOWN) {
            if (lower.contains(needle)) {
                // 原文里若带具体数字（如 967 tokens >= 902），把括号细节补在末尾便于对照
                val detail = Regex("""\((\d+) estimated framed tokens >= (\d+)\)""").find(text)
                return if (detail == null) {
                    zh
                } else {
                    "$zh（摘要 ${detail.groupValues[1]} tokens ≥ 原文 ${detail.groupValues[2]} tokens）"
                }
            }
        }
        return text
    }

    /** 该文案是否属于「无需压缩 / 已最小」这类正常结论，界面不应报成错误。 */
    fun isBenignNoop(raw: String?): Boolean {
        val lower = raw?.lowercase().orEmpty()
        return lower.contains("compaction could not produce a useful summary") ||
            lower.contains("summary is not smaller than the shadowed content") ||
            lower.contains("nothing to compact") ||
            lower.contains("no history to compact")
    }
}