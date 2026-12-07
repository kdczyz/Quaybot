package com.dsh.remote.ui.md

/**
 * Host-injected prompt context（记忆召回、场景导航、运行时提醒等）属于模型输入，
 * 不属于用户真正输入或助手真正回复的对话内容，渲染前统一剥离。
 *
 * - 成对标签整块移除；未闭合标签（流式半截）从标签起截断；
 * - ``` 围栏代码块内原样保留（用户可能真的在贴这类文本）；
 * - 只有注入内容的消息剥离后为空，调用方据此不渲染气泡。
 */
object InjectedContext {
    private val TAGS = listOf(
        "relevant-memories", "scene-navigation", "system-reminder", "runtime-context",
        "skill-catalog", "time-context", "memory-context", "workspace-context",
        "sibling-conversations", "bot-context", "user-core",
    )

    private val PAIRED = TAGS.map {
        Regex("<$it(?:\\s[^>]*)?>[\\s\\S]*?</$it>", RegexOption.IGNORE_CASE)
    }
    private val OPEN_TAIL = TAGS.map {
        Regex("<$it(?:\\s[^>]*)?>[\\s\\S]*$", RegexOption.IGNORE_CASE)
    }
    private val STRAY_CLOSE = TAGS.map {
        Regex("</$it>", RegexOption.IGNORE_CASE)
    }
    private val FENCED = Regex("```[\\s\\S]*?```")
    private val MANY_BLANKS = Regex("\\n{3,}")

    /** 返回可展示的文本；注入块被移除，首尾空白与多余空行收敛。 */
    fun strip(text: String?): String {
        val value = text ?: return ""
        if (value.isEmpty() || !value.contains('<')) return value
        val out = StringBuilder(value.length)
        var start = 0
        for (match in FENCED.findAll(value)) {
            out.append(stripChunk(value.substring(start, match.range.first)))
            out.append(match.value)
            start = match.range.last + 1
        }
        out.append(stripChunk(value.substring(start)))
        return out.toString().trim().replace(MANY_BLANKS, "\n\n")
    }

    /** 判断剥离后是否还有可展示内容（全部是注入块时为 false）。 */
    fun hasVisibleText(text: String?): Boolean = strip(text).isNotEmpty()

    /**
     * 网关/插件替用户自动派发给 Agent 的内部服务消息前缀（例如密码箱提交后自动唤醒的 `[vault] ...`、
     * 机器人首次引导 `[bot-bootstrap-v1]` 等）。这些消息用于驱动模型继续执行任务，不应以「用户气泡」显示在前端会话页。
     */
    private val HIDDEN_SERVICE_USER_PREFIX = Regex(
        """^\[(?:vault|bot-bootstrap(?:-[a-z0-9_]+)?|system|service|gateway|auto-resume|screen-help|routine)\](?:\s|$)""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * 判断一条 `user` 角色消息是否属于「系统自动发送的内部服务/注入消息」，应当在前端会话页隐藏：
     * 1. 先剥离 `<scene-navigation>` / `<relevant-memories>` / `<system-reminder>` 等前缀；
     * 2. 剥离后为空且无图片/文件附件 → 隐藏（纯上下文注入，不画空气泡）；
     * 3. 剥离后以 `[vault]`、`[bot-bootstrap-v1]` 等系统服务前缀开头 → 隐藏。
     */
    fun isHiddenSystemUserMessage(text: String?, hasAttachments: Boolean = false): Boolean {
        val clean = strip(text).trim()
        if (clean.isEmpty()) return !hasAttachments
        return HIDDEN_SERVICE_USER_PREFIX.containsMatchIn(clean)
    }

    private fun stripChunk(chunk: String): String {
        var out = chunk
        for (index in TAGS.indices) {
            out = PAIRED[index].replace(out, "")
            out = OPEN_TAIL[index].replace(out, "")
            out = STRAY_CLOSE[index].replace(out, "")
        }
        return out
    }
}
