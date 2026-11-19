package com.dsh.remote.ui.screens.chat

import com.dsh.remote.gateway.ChatTranscript
import com.dsh.remote.gateway.ChatTranscript.ChatItem
import com.dsh.remote.gateway.ChatTranscript.Kind
import com.dsh.remote.gateway.ChatTranscript.ToolStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * DSH 官方对话流投影模型（1:1 对齐 `dsh-client-ui-chat` 与 `dsh-client-ui-tool`）：
 * - 过程分组（`ProcessGroup`）：同轮内连续的 `Thinking`、`Tool`、`Context` 合并为可折叠过程组，
 *   遇到 `User`、`Assistant` 回复、`Retry`、`Compaction`、`Notice` 或换轮时断开。
 * - 组标题与实时摘要：按 `process-activity.ts` + `step-process.ts` 规则生成中文标题与实时任务详情，
 *   如 `"执行了命令"`、`"执行了命令并修改了文件"`、`"正在搜索网页 · ..."`。
 * - 结构化工具卡模型：直接解析 DSH 服务端 `tool/result.meta` 里的
 *   `web_search`（来源+AI回答）、`web_fetch`（HTTP状态+URL）、`grep/glob`（匹配行/路径）、
 *   `bash/pwsh`（命令+退出码+输出）、`read`（行号内容）、`edit/write`（Diff 增删行）。
 */
object DshChatModel {

    private val json = Json { ignoreUnknownKeys = true }

    enum class ActivityKind {
        THINKING, READ, READ_IMAGE, SEARCH, WRITE, EDIT,
        COMMANDS, CODE, WEB_SEARCH, WEB_FETCH, SUBAGENTS,
        PLAN, QUESTIONS, TOOLS, CONTEXT
    }

    sealed class GroupMember {
        abstract val item: ChatItem
        data class Thinking(override val item: ChatItem, val cleanText: String, val summary: String) : GroupMember()
        data class Tool(override val item: ChatItem) : GroupMember()
        data class Context(override val item: ChatItem) : GroupMember()
    }

    sealed class FlowEntry {
        abstract val key: String
        data class UserRow(val item: ChatItem) : FlowEntry() {
            override val key: String get() = "u:${item.key}"
        }
        data class AssistantRow(val item: ChatItem) : FlowEntry() {
            override val key: String get() = "a:${item.key}"
        }
        data class ProcessGroup(
            override val key: String,
            val turn: Int,
            val members: List<GroupMember>,
            val closed: Boolean,
            val title: String,
            val detail: String,
            val leadActivity: ActivityKind,
        ) : FlowEntry()
        data class RetryRow(val item: ChatItem) : FlowEntry() {
            override val key: String get() = "r:${item.key}"
        }
        data class CompactionRow(val item: ChatItem) : FlowEntry() {
            override val key: String get() = "cmp:${item.key}"
        }
        data class NoticeRow(val item: ChatItem) : FlowEntry() {
            override val key: String get() = "n:${item.key}"
        }
    }

    // ---- 工具名分类（对齐 process-activity.ts） ----

    fun classifyActivity(name: String): ActivityKind = when {
        name == "read" -> ActivityKind.READ
        name == "read_image" -> ActivityKind.READ_IMAGE
        name == "grep" || name == "glob" || name.endsWith("_inspect") -> ActivityKind.SEARCH
        name == "write" -> ActivityKind.WRITE
        name == "edit" || name == "apply_patch" || name == "str_replace_editor" -> ActivityKind.EDIT
        name in setOf("bash", "pwsh", "exec_command", "write_stdin") || name.startsWith("terminal_") -> ActivityKind.COMMANDS
        name == "run_code" -> ActivityKind.CODE
        name == "web_search" -> ActivityKind.WEB_SEARCH
        name == "web_fetch" -> ActivityKind.WEB_FETCH
        name == "subagent" || name.startsWith("subagent_") -> ActivityKind.SUBAGENTS
        name in setOf("todo_write", "create_goal", "update_goal", "get_goal") -> ActivityKind.PLAN
        name == "ask_user_question" || name == "request_user_input" -> ActivityKind.QUESTIONS
        else -> ActivityKind.TOOLS
    }

    private fun runningLabel(kind: ActivityKind, preparing: Boolean): String = if (preparing) {
        when (kind) {
            ActivityKind.THINKING -> "正在分析请求"
            ActivityKind.READ -> "准备读取文件"
            ActivityKind.READ_IMAGE -> "准备读取图片"
            ActivityKind.WRITE -> "准备写入文件"
            ActivityKind.SEARCH -> "准备搜索代码"
            ActivityKind.EDIT -> "准备编辑文件"
            ActivityKind.COMMANDS -> "准备运行命令"
            ActivityKind.CODE -> "准备运行代码"
            ActivityKind.WEB_SEARCH -> "准备搜索网页"
            ActivityKind.WEB_FETCH -> "准备访问网页"
            ActivityKind.SUBAGENTS -> "准备协调子智能体"
            ActivityKind.PLAN -> "准备更新计划"
            ActivityKind.QUESTIONS -> "准备提问"
            ActivityKind.TOOLS, ActivityKind.CONTEXT -> "准备调用工具"
        }
    } else {
        when (kind) {
            ActivityKind.THINKING -> "正在分析请求"
            ActivityKind.READ -> "正在读取文件"
            ActivityKind.READ_IMAGE -> "正在读取图片"
            ActivityKind.WRITE -> "正在写入文件"
            ActivityKind.SEARCH -> "正在搜索代码"
            ActivityKind.EDIT -> "正在编辑文件"
            ActivityKind.COMMANDS -> "正在运行命令"
            ActivityKind.CODE -> "正在运行代码"
            ActivityKind.WEB_SEARCH -> "正在搜索网页"
            ActivityKind.WEB_FETCH -> "正在访问网页"
            ActivityKind.SUBAGENTS -> "正在协调子智能体"
            ActivityKind.PLAN -> "正在更新计划"
            ActivityKind.QUESTIONS -> "等待你的操作"
            ActivityKind.TOOLS -> "正在调用工具"
            ActivityKind.CONTEXT -> "正在分析请求"
        }
    }

    private fun doneLabel(kind: ActivityKind): String = when (kind) {
        ActivityKind.THINKING -> "已完成分析"
        ActivityKind.READ -> "已读取文件"
        ActivityKind.READ_IMAGE -> "已读取图片"
        ActivityKind.WRITE -> "已写入文件"
        ActivityKind.SEARCH -> "已搜索代码"
        ActivityKind.EDIT -> "修改了文件"
        ActivityKind.COMMANDS -> "执行了命令"
        ActivityKind.CODE -> "运行了代码"
        ActivityKind.WEB_SEARCH -> "已搜索网页"
        ActivityKind.WEB_FETCH -> "已访问网页"
        ActivityKind.SUBAGENTS -> "已协调子智能体"
        ActivityKind.PLAN -> "更新了计划"
        ActivityKind.QUESTIONS -> "向用户提出了问题"
        ActivityKind.TOOLS -> "已调用工具"
        ActivityKind.CONTEXT -> "已注入上下文"
    }

    /** 对齐 DSH `step-process.ts`：取计数最多的前 3 类合并标题，两项共享前缀「已」时省略第二个「已」。 */
    private fun composeClosedTitle(counts: List<ActivityKind>, allContext: Boolean): String {
        if (counts.isEmpty()) return doneLabel(if (allContext) ActivityKind.CONTEXT else ActivityKind.THINKING)
        val labels = counts.take(3).map { doneLabel(it) }
        return when (labels.size) {
            1 -> labels[0]
            2 -> {
                val first = labels[0]
                val second = labels[1]
                val tail = if (first.startsWith("已") && second.startsWith("已")) second.removePrefix("已") else second
                "${first}并${tail}"
            }
            else -> {
                val joined = labels.joinToString("，")
                if (counts.size > 3) "${joined}等" else joined
            }
        }
    }

    // ---- 分组构建（对齐 process-groups.ts） ----

    private data class PrefixFlowCache(
        val splitIdx: Int,
        val transcriptView: String,
        val firstItem: ChatItem,
        val lastPrefixItem: ChatItem,
        val entries: List<FlowEntry>,
    )

    @Volatile private var prefixFlowCache: PrefixFlowCache? = null

    fun buildFlowEntries(
        items: List<ChatItem>,
        sessionRunning: Boolean,
        transcriptView: String = "detailed",
        foldedReplies: String = "all",
    ): List<FlowEntry> {
        val out = ArrayList<FlowEntry>(items.size)
        val pending = mutableListOf<GroupMember>()
        var pendingTurn = 0

        fun flush(closed: Boolean) {
            if (pending.isEmpty()) return
            val members = if (transcriptView == "compact") {
                pending.filter { it !is GroupMember.Context }
            } else {
                pending.toList()
            }
            if (members.isNotEmpty()) {
                val first = members.first().item
                val key = "grp:${first.key.ifBlank { "${first.seq}" }}"
                val (title, rawDetail, lead) = summarizeGroup(members, closed)
                val detail = when (transcriptView) {
                    "compact" -> ""
                    "standard" -> if (lead == ActivityKind.THINKING) "" else rawDetail
                    else -> rawDetail
                }
                out += FlowEntry.ProcessGroup(
                    key = key,
                    turn = pendingTurn,
                    members = members,
                    closed = closed,
                    title = title,
                    detail = detail,
                    leadActivity = lead,
                )
            }
            pending.clear()
        }

        fun processItem(item: ChatItem) {
            if (pending.isNotEmpty() && item.turn != 0 && pendingTurn != 0 && item.turn != pendingTurn) {
                flush(closed = true)
            }
            when (item.kind) {
                Kind.User -> {
                    flush(closed = true)
                    pendingTurn = item.turn
                    out += FlowEntry.UserRow(item)
                }
                Kind.Assistant -> {
                    flush(closed = true)
                    pendingTurn = item.turn
                    out += FlowEntry.AssistantRow(item)
                }
                Kind.Retry -> {
                    flush(closed = true)
                    pendingTurn = item.turn
                    out += FlowEntry.RetryRow(item)
                }
                Kind.Compaction -> {
                    flush(closed = true)
                    pendingTurn = item.turn
                    out += FlowEntry.CompactionRow(item)
                }
                Kind.Notice -> {
                    flush(closed = true)
                    pendingTurn = item.turn
                    out += FlowEntry.NoticeRow(item)
                }
                Kind.Thinking -> {
                    val clean = ChatTranscript.reasoningText(item.text)
                    if (clean.isNotBlank()) {
                        if (pending.isEmpty()) pendingTurn = item.turn
                        val sum = reasoningSummary(clean, item.streaming)
                        pending += GroupMember.Thinking(item, clean, sum)
                    }
                }
                Kind.Tool -> {
                    if (pending.isEmpty()) pendingTurn = item.turn
                    pending += GroupMember.Tool(item)
                }
                Kind.Context -> {
                    if (pending.isEmpty()) pendingTurn = item.turn
                    pending += GroupMember.Context(item)
                }
            }
        }

        // 流式增量优化：最后一条真实 User 消息之前的历史轮次在当前轮流式吐字期间完全固定，
        // 遇到 Kind.User 必定 flush(closed = true)，因此可在 splitIdx 处安全切分并缓存历史前缀。
        val splitIdx = items.indexOfLast { it.kind == Kind.User && !it.optimistic }
        var startIdx = 0
        if (splitIdx > 0) {
            val first = items[0]
            val lastPrefix = items[splitIdx - 1]
            val cached = prefixFlowCache
            if (cached != null &&
                cached.splitIdx == splitIdx &&
                cached.transcriptView == transcriptView &&
                cached.firstItem === first &&
                cached.lastPrefixItem === lastPrefix
            ) {
                out.addAll(cached.entries)
                startIdx = splitIdx
            } else {
                for (i in 0 until splitIdx) {
                    processItem(items[i])
                }
                flush(closed = true)
                prefixFlowCache = PrefixFlowCache(
                    splitIdx = splitIdx,
                    transcriptView = transcriptView,
                    firstItem = first,
                    lastPrefixItem = lastPrefix,
                    entries = out.toList(),
                )
                startIdx = splitIdx
            }
        }

        for (i in startIdx until items.size) {
            processItem(items[i])
        }
        flush(closed = !sessionRunning)

        // 若设为「仅最终回答」（且非完全展开）：已结束轮次只保留最后一个 AssistantRow
        if (foldedReplies == "final" && transcriptView != "verbose") {
            val lastTurnIdx = out.indexOfLast { it is FlowEntry.UserRow }.coerceAtLeast(0)
            val lastAssistantIdxByTurn = HashMap<Int, Int>()
            out.forEachIndexed { idx, entry ->
                if (entry is FlowEntry.AssistantRow && entry.item.turn > 0) {
                    lastAssistantIdxByTurn[entry.item.turn] = idx
                }
            }
            return out.filterIndexed { idx, entry ->
                if (entry !is FlowEntry.AssistantRow) true
                else if (sessionRunning && idx >= lastTurnIdx) true
                else {
                    val t = entry.item.turn
                    t <= 0 || lastAssistantIdxByTurn[t] == idx
                }
            }
        }
        return out
    }

    /** 对齐 DSH `ReasoningRow.tsx`：流式时取最近已换行段落首行，结束后取第一行，剥离 `**`。 */
    fun reasoningSummary(cleanText: String, streaming: Boolean): String {
        val raw = if (streaming) {
            latestCompletedParagraphFirstLine(cleanText).ifBlank {
                cleanText.trim().lineSequence().firstOrNull { it.isNotBlank() } ?: ""
            }
        } else {
            cleanText.trim().lineSequence().firstOrNull { it.isNotBlank() } ?: ""
        }
        return raw.replace("**", "").trim()
    }

    private fun latestCompletedParagraphFirstLine(text: String): String {
        val lines = text.lines()
        if (lines.size <= 1) return ""
        // 找最后一个已完成段落的首行
        var lastSummary = ""
        var i = 0
        while (i < lines.size - 1) {
            val line = lines[i].trim()
            if (line.isNotEmpty()) {
                lastSummary = line
                while (i < lines.size && lines[i].trim().isNotEmpty()) i++
            } else {
                i++
            }
        }
        return lastSummary
    }

    private fun summarizeGroup(members: List<GroupMember>, closed: Boolean): Triple<String, String, ActivityKind> {
        val counts = LinkedHashMap<ActivityKind, Int>()
        val seenCallIds = HashSet<String>()
        var latestRunningKind: ActivityKind? = null
        var latestRunningPreparing = false
        var latestRunningDetail = ""

        fun visitTool(t: ChatItem) {
            val info = t.tool ?: return
            if (info.callId.isNotBlank() && !seenCallIds.add(info.callId)) return
            val kind = classifyActivity(info.name)
            counts[kind] = (counts[kind] ?: 0) + 1
            if (t.toolStatus == ToolStatus.RUNNING || t.toolStatus == ToolStatus.STREAMING) {
                latestRunningKind = kind
                latestRunningPreparing = t.toolStatus == ToolStatus.STREAMING
                latestRunningDetail = liveToolDetail(info.name, info.arguments)
            }
            for (sub in t.subCalls) visitTool(sub)
        }

        for (m in members) {
            if (m is GroupMember.Tool) visitTool(m.item)
        }

        val allContext = members.isNotEmpty() && members.all { it is GroupMember.Context }
        if (closed) {
            val ranked = counts.entries
                .sortedByDescending { it.value }
                .map { it.key }
            val title = composeClosedTitle(ranked, allContext)
            val lead = ranked.firstOrNull() ?: if (allContext) ActivityKind.CONTEXT else ActivityKind.THINKING
            return Triple(title, "", lead)
        }

        val runningKind = latestRunningKind
        if (runningKind != null) {
            return Triple(runningLabel(runningKind, latestRunningPreparing), latestRunningDetail, runningKind)
        }
        val latestThinking = members.filterIsInstance<GroupMember.Thinking>().lastOrNull()
        val detail = latestThinking?.summary ?: ""
        return Triple(runningLabel(ActivityKind.THINKING, false), detail, ActivityKind.THINKING)
    }

    // ---- 实时详情 & 工具标题（对齐 process-activity.ts 与 conversation/locales.ts） ----

    private val LIVE_DETAIL_KEYS = listOf(
        "title", "description", "objective", "task", "task_name", "name",
        "question", "questions", "prompt", "message", "command", "cmd",
        "queries", "query", "pattern", "url", "uri", "file_path", "path",
        "target", "action", "status",
    )

    private val WHITESPACE_REGEX = Regex("\\s+")
    private val FALLBACK_KEY_REGEXES: List<Regex> = listOf(
        "description", "command", "query", "url", "file_path", "path", "pattern",
    ).map { key -> Regex(""""$key"\s*:\s*"([^"\\]*(?:\\.[^"\\]*)*)"""") }

    fun liveToolDetail(name: String, argsRaw: String): String {
        val obj = parseJsonObj(argsRaw)
        if (obj != null) {
            for (key in LIVE_DETAIL_KEYS) {
                val el = obj[key] ?: continue
                val extracted = when (key) {
                    "questions" -> (el as? JsonArray)?.firstOrNull()?.let { jstr(it as? JsonObject, "question") }
                    else -> extractStringOrList(el)
                }
                if (!extracted.isNullOrBlank()) {
                    return extracted.replace(WHITESPACE_REGEX, " ").trim().take(120)
                }
            }
        }
        return toolSummaryFallback(name, argsRaw)
    }

    private fun extractStringOrList(el: JsonElement): String? = when (el) {
        is JsonPrimitive -> if (el.isString) el.content.takeIf { it.isNotBlank() } else null
        is JsonArray -> el.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
            .filter { it.isNotBlank() }
            .joinToString(", ")
            .takeIf { it.isNotBlank() }
        else -> null
    }

    private fun toolSummaryFallback(name: String, argsRaw: String): String {
        val trimmed = argsRaw.trim()
        if (trimmed.isEmpty()) return ""
        // 流式 JSON 未闭合时使用预编译正则抓 description / command / query / path
        for (regex in FALLBACK_KEY_REGEXES) {
            val m = regex.find(trimmed)
            if (m != null) {
                val v = m.groupValues[1].replace("\\n", " ").replace("\\\"", "\"").trim()
                if (v.isNotEmpty()) return v.take(120)
            }
        }
        return ""
    }

    fun toolDisplayTitle(name: String): String = when (name) {
        "bash", "pwsh", "exec_command", "write_stdin" -> "运行命令"
        "read" -> "读取"
        "read_image" -> "读取图片"
        "write" -> "写入"
        "edit", "multi_edit", "apply_patch", "str_replace_editor" -> "编辑"
        "grep" -> "搜索文件内容"
        "glob" -> "查找文件"
        "ls" -> "列目录"
        "web_search" -> "网页搜索"
        "web_fetch", "webfetch" -> "网页获取"
        "run_code" -> "代码"
        "todo_write" -> "更新任务清单"
        "ask_user_question", "request_user_input" -> "提问"
        "propose_action" -> "行动建议"
        "create_goal" -> "创建目标"
        "get_goal" -> "查看目标"
        "update_goal" -> "更新目标"
        "schedule_create" -> "创建自动化任务"
        "schedule_list" -> "查看自动化任务"
        "schedule_view" -> "查看自动化任务详情"
        "schedule_edit" -> "编辑自动化任务"
        "schedule_delete" -> "删除自动化任务"
        "schedule_update" -> "修改自动化任务"
        "subagent", "task" -> "创建子智能体"
        "subagent_fork" -> "派生子智能体"
        "list_agents" -> "查看子智能体"
        "send_message" -> "发送消息"
        "interrupt_agent" -> "中断智能体"
        "list_subagent_models" -> "查看可用模型"
        "job_list" -> "查看后台任务"
        "job_output" -> "读取任务输出"
        "job_kill" -> "取消后台任务"
        "terminal_open" -> "创建终端"
        "terminal_read" -> "读取终端"
        "terminal_list" -> "查看终端"
        "terminal_signal" -> "发送终端信号"
        "terminal_close" -> "关闭终端"
        "session_search" -> "搜索会话"
        "session_trace" -> "追踪会话"
        "session_event_read" -> "读取事件"
        "session_event_search" -> "搜索事件"
        "session_event_trace" -> "追踪事件"
        "workflow" -> "运行工作流"
        "ralph" -> "运行循环工作流"
        "lsp" -> "查询代码符号"
        "spawn_teammate" -> "创建队友"
        "team_task_create" -> "创建团队任务"
        "team_task_get" -> "读取团队任务"
        "team_task_update" -> "更新团队任务"
        "team_task_list" -> "查看团队任务"
        "wait_agent" -> "等待消息"
        "skill" -> "加载技能"
        else -> name
    }

    // ---- 结构化工具结果模型（解析 DSH `tool/result.meta`） ----

    data class WebSource(
        val url: String,
        val title: String?,
        val snippet: String?,
        val publishedAt: String?,
    )

    data class WebSearchCard(
        val queries: List<String>,
        val answer: String?,
        val sources: List<WebSource>,
        val truncated: Boolean,
    )

    data class WebFetchCard(
        val url: String,
        val statusCode: Int?,
        val truncated: Boolean,
    )

    data class SearchMatch(val lineNumber: Int, val line: String)
    data class SearchFileGroup(val path: String, val matches: List<SearchMatch>)

    data class SearchCard(
        val isMatches: Boolean,
        val files: List<SearchFileGroup>,
        val paths: List<String>,
        val total: Int,
        val truncated: Boolean,
    )

    data class TerminalCard(
        val command: String,
        val description: String?,
        val cwd: String?,
        val exitCode: Int?,
        val signal: String?,
        val output: String,
        val running: Boolean,
    )

    data class ReadLine(val number: Int, val text: String)
    data class ReadCard(
        val path: String,
        val lines: List<ReadLine>,
        val totalLines: Int,
        val lang: String?,
    )

    data class DiffHunk(val path: String, val oldText: String?, val newText: String)

    fun webSearchCard(item: ChatItem): WebSearchCard? {
        val info = item.tool ?: return null
        if (info.name != "web_search") return null
        val args = parseJsonObj(info.arguments)
        val queries = (args?.get("queries") as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
            ?.filter { it.isNotBlank() }
            ?: listOfNotNull(jstr(args, "query"))
        val meta = item.toolMeta ?: return if (queries.isNotEmpty()) WebSearchCard(queries, null, emptyList(), false) else null
        val answer = jstr(meta, "answer")
        val truncated = jbool(meta, "truncated")
        val sources = (meta["sources"] as? JsonArray)?.mapNotNull { raw ->
            val o = raw as? JsonObject ?: return@mapNotNull null
            val url = jstr(o, "url") ?: return@mapNotNull null
            WebSource(
                url = url,
                title = jstr(o, "title"),
                snippet = jstr(o, "snippet"),
                publishedAt = jstr(o, "publishedAt"),
            )
        } ?: emptyList()
        return WebSearchCard(queries, answer, sources, truncated)
    }

    fun webFetchCard(item: ChatItem): WebFetchCard? {
        val info = item.tool ?: return null
        if (info.name != "web_fetch" && info.name != "webfetch") return null
        val args = parseJsonObj(info.arguments)
        val meta = item.toolMeta
        val url = jstr(meta, "url") ?: jstr(args, "url") ?: return null
        val statusCode = (meta?.get("statusCode") as? JsonPrimitive)?.intOrNull
        val truncated = jbool(meta, "truncated")
        return WebFetchCard(url, statusCode, truncated)
    }

    fun searchCard(item: ChatItem): SearchCard? {
        val info = item.tool ?: return null
        if (info.name != "grep" && info.name != "glob") return null
        val meta = item.toolMeta ?: return null
        val shape = jstr(meta, "shape") ?: return null
        val total = (meta["total"] as? JsonPrimitive)?.intOrNull ?: 0
        val truncated = jbool(meta, "truncated")
        return if (shape == "matches") {
            val files = (meta["files"] as? JsonArray)?.mapNotNull { raw ->
                val f = raw as? JsonObject ?: return@mapNotNull null
                val path = jstr(f, "path") ?: return@mapNotNull null
                val matches = (f["matches"] as? JsonArray)?.mapNotNull { m ->
                    val mo = m as? JsonObject ?: return@mapNotNull null
                    val ln = (mo["lineNumber"] as? JsonPrimitive)?.intOrNull ?: return@mapNotNull null
                    val line = jstr(mo, "line") ?: ""
                    SearchMatch(ln, line)
                } ?: emptyList()
                SearchFileGroup(path, matches)
            } ?: emptyList()
            SearchCard(isMatches = true, files = files, paths = emptyList(), total = total, truncated = truncated)
        } else if (shape == "paths") {
            val paths = (meta["paths"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
                ?: emptyList()
            SearchCard(isMatches = false, files = emptyList(), paths = paths, total = total, truncated = truncated)
        } else null
    }

    fun terminalCard(item: ChatItem): TerminalCard? {
        val info = item.tool ?: return null
        if (info.name != "bash" && info.name != "pwsh" && info.name != "exec_command") return null
        val args = parseJsonObj(info.arguments)
        val cmd = jstr(args, "command") ?: jstr(args, "cmd") ?: return null
        val desc = jstr(args, "description")
        val meta = item.toolMeta
        val cwd = jstr(meta, "cwd") ?: jstr(args, "workdir")
        val exitCode = (meta?.get("exitCode") as? JsonPrimitive)?.intOrNull
        val signal = jstr(meta, "signal")
        val output = jstr(meta, "output") ?: item.toolResult
        val running = item.toolStatus == ToolStatus.RUNNING || item.toolStatus == ToolStatus.STREAMING
        return TerminalCard(cmd, desc, cwd, exitCode, signal, output, running)
    }

    fun readCard(item: ChatItem): ReadCard? {
        val info = item.tool ?: return null
        if (info.name != "read") return null
        val meta = item.toolMeta ?: return null
        val path = jstr(meta, "path") ?: return null
        val totalLines = (meta["totalLines"] as? JsonPrimitive)?.intOrNull ?: 0
        val lang = jstr(meta, "lang")
        val lines = (meta["lines"] as? JsonArray)?.mapNotNull { raw ->
            val lo = raw as? JsonObject ?: return@mapNotNull null
            val num = (lo["number"] as? JsonPrimitive)?.intOrNull ?: return@mapNotNull null
            val text = (lo["text"] as? JsonPrimitive)?.content ?: ""
            ReadLine(num, text)
        } ?: emptyList()
        return ReadCard(path, lines, totalLines, lang)
    }

    fun diffHunks(item: ChatItem): List<DiffHunk> {
        val info = item.tool ?: return emptyList()
        val metaDiffs = (item.toolMeta?.get("diffs") as? JsonArray)?.mapNotNull { raw ->
            val o = raw as? JsonObject ?: return@mapNotNull null
            val path = jstr(o, "path") ?: return@mapNotNull null
            val oldText = if (o["oldText"] is JsonPrimitive && (o["oldText"] as JsonPrimitive).isString) {
                (o["oldText"] as JsonPrimitive).content
            } else null
            val newText = (o["newText"] as? JsonPrimitive)?.content ?: ""
            DiffHunk(path, oldText, newText)
        }
        if (!metaDiffs.isNullOrEmpty()) return metaDiffs

        val args = parseJsonObj(info.arguments) ?: return emptyList()
        return when (info.name) {
            "edit" -> {
                val p = jstr(args, "file_path") ?: return emptyList()
                val oldS = (args["old_string"] as? JsonPrimitive)?.content
                val newS = (args["new_string"] as? JsonPrimitive)?.content ?: return emptyList()
                listOf(DiffHunk(p, oldS?.takeIf { it.isNotEmpty() }, newS))
            }
            "write" -> {
                val p = jstr(args, "file_path") ?: return emptyList()
                val content = (args["content"] as? JsonPrimitive)?.content ?: return emptyList()
                listOf(DiffHunk(p, null, content))
            }
            else -> emptyList()
        }
    }

    /** 格式化 Turn 时长（对齐 DSH `message-chrome.ts`：`X秒` / `X分Y秒`）。 */
    fun formatElapsed(ms: Long): String {
        val secs = (ms.coerceAtLeast(1000L) / 1000L).toInt()
        val hours = secs / 3600
        val mins = (secs % 3600) / 60
        val remSecs = secs % 60
        return when {
            hours > 0 -> "${hours}小时${mins}分${remSecs}秒"
            mins > 0 -> "${mins}分${remSecs}秒"
            else -> "${remSecs}秒"
        }
    }

    private val jsonObjCacheLock = Any()
    private val jsonObjCache = object : LinkedHashMap<String, JsonObject?>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, JsonObject?>?): Boolean = size > 256
    }

    private fun parseJsonObj(raw: String): JsonObject? {
        if (raw.isBlank()) return null
        val trimmed = raw.trim()
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) return null
        synchronized(jsonObjCacheLock) {
            if (jsonObjCache.containsKey(trimmed)) {
                return jsonObjCache[trimmed]
            }
        }
        val parsed = runCatching { json.parseToJsonElement(trimmed) as? JsonObject }.getOrNull()
        synchronized(jsonObjCacheLock) {
            jsonObjCache[trimmed] = parsed
        }
        return parsed
    }

    private fun jstr(o: JsonObject?, key: String): String? =
        o?.get(key)?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }?.takeIf { it.isNotEmpty() && it != "null" }

    private fun jbool(o: JsonObject?, key: String): Boolean {
        val p = o?.get(key) as? JsonPrimitive ?: return false
        return p.content == "true" || p.content == "1"
    }
}
