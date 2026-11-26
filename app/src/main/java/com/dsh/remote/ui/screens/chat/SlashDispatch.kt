package com.dsh.remote.ui.screens.chat

/**
 * `/` 输入的三条去向（对齐 DSH 官方 `dsh-client-ui-commands` + `dsh-client-ui-skill` 两个 `/` 来源）：
 *
 * - [SlashRoute.LOCAL_UI]：纯客户端弹窗（`/file` `/model` `/permission` `/feedback`），不碰服务端。
 * - [SlashRoute.COMMAND]：服务端真指令 → `commands/execute`（旧内核回退 `session/command`）。
 * - [SlashRoute.MESSAGE]：普通用户消息 → `session/prompt`。这里包含两类：
 *   1. 用户可调用 Skill（`/名称 [参数]`）：服务端 userText 规则把 `/名称` 识别为 skill 引用并注入正文，
 *      **它根本不是 commands/list 里的指令**，硬走 `commands/execute` 只会得到「未知指令」或 404；
 *   2. 目录里没有的 token：官方客户端的 `matchEnter` 返回未命中后会落到普通发送，
 *      所以 `/whatever` 也应作为消息发出去，而不是卡住发不出去。
 */
internal enum class SlashRoute { LOCAL_UI, COMMAND, MESSAGE }

internal data class SlashDecision(
    val route: SlashRoute,
    /** 规范化后的整行（中文别名已映射为服务端规范名，参数原样保留）。 */
    val line: String,
    /** 指令 / skill / 本地动作名（不含前导 `/`）。 */
    val name: String,
    /** `/` 之后是否还有参数（含本地动作名后跟空格的场景）。 */
    val hasArgs: Boolean,
)

/**
 * 纯函数式的 `/` 输入分派：不依赖网络与状态，便于单测。
 */
internal object SlashDispatch {

    /** 纯客户端弹窗型指令（官方 `command.register` 贡献的那几个）。 */
    private val LOCAL_UI = setOf("file", "model", "permission", "feedback")

    /**
     * 两代 DSH 内核都存在的服务端指令：即使目录还没拉回来（离线首帧、老网关无 `commands/list`），
     * 也不能把 `/compact`、`/plan` 之类误当成普通消息发给模型。
     */
    private val ALWAYS_COMMANDS = setOf("compact", "export", "goal", "plan")

    /** 中文别名 → 规范名（与服务端命令名一致）。 */
    private val ZH_TO_CANONICAL = mapOf(
        "文件" to "file",
        "目标" to "goal",
        "计划" to "plan",
        "反馈" to "feedback",
        "压缩" to "compact",
        "权限" to "permission",
        "模型" to "model",
        "下载日志" to "export",
        "导出" to "export",
    )

    /** 把 `/目标 xxx` 这类中文 token 规范成服务端认识的 `/goal xxx`。 */
    fun canonicalToken(rawToken: String): String = ZH_TO_CANONICAL[rawToken] ?: rawToken

    /**
     * 分派一行输入。
     *
     * @param rawLine 用户输入（可带首尾空白）
     * @param commandNames 服务端 `commands/list` 返回的指令名（已就绪时传，未就绪传空集）
     * @param skillNames 服务端 `skills/list` 返回的用户可调用 skill 名
     */
    fun classify(
        rawLine: String,
        commandNames: Set<String> = emptySet(),
        skillNames: Set<String> = emptySet(),
    ): SlashDecision {
        val trimmed = rawLine.trim()
        if (!trimmed.startsWith("/")) {
            return SlashDecision(SlashRoute.MESSAGE, trimmed, "", false)
        }
        val body = trimmed.substring(1)
        val ws = body.indexOfFirst { it.isWhitespace() }
        val rawToken = if (ws < 0) body else body.substring(0, ws)
        val rest = if (ws < 0) "" else body.substring(ws)
        val token = canonicalToken(rawToken)
        val hasArgs = rest.isNotBlank()

        fun lineFor(name: String) = "/$name$rest"

        if (token.isEmpty()) return SlashDecision(SlashRoute.MESSAGE, trimmed, "", false)

        val resolvedCommand = matchCatalog(token, commandNames)
        val resolvedSkill = matchCatalog(token, skillNames)

        return when {
            token in LOCAL_UI -> SlashDecision(SlashRoute.LOCAL_UI, lineFor(token), token, hasArgs)
            resolvedCommand != null -> SlashDecision(SlashRoute.COMMAND, lineFor(resolvedCommand), resolvedCommand, hasArgs)
            token in ALWAYS_COMMANDS -> SlashDecision(SlashRoute.COMMAND, lineFor(token), token, hasArgs)
            resolvedSkill != null -> SlashDecision(SlashRoute.MESSAGE, lineFor(resolvedSkill), resolvedSkill, hasArgs)
            else -> SlashDecision(SlashRoute.MESSAGE, lineFor(token), token, hasArgs)
        }
    }

    /**
     * 指令执行失败时判断是否应当把 `/名称 ` 回填到输入框（缺参数 / 用法错误），
     * 而不是让用户自己重打一遍。
     */
    fun wantsArgumentCompletion(errorText: String?): Boolean {
        if (errorText.isNullOrBlank()) return false
        val text = errorText.lowercase()
        return listOf(
            "用法", "usage", "参数", "argument", "missing", "缺少", "需要", "requires", "expected",
        ).any { text.contains(it) }
    }

    /** 目录里按大小写不敏感匹配，返回目录中的原始写法；命中不到返回 null。 */
    private fun matchCatalog(token: String, names: Set<String>): String? {
        if (names.isEmpty()) return null
        if (token in names) return token
        val lower = token.lowercase()
        return names.firstOrNull { it.lowercase() == lower }
    }
}