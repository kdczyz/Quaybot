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

    /**
     * 「工作步骤展示」四档的渲染策略（Settings → 工作步骤与展示，键 `ui-chat.transcriptView`）。
     *
     * 四档只决定**折叠态可见多少步、工具调用是否出现**，不改变同轮内过程分组的行为：
     * - [COMPACT] 简洁（默认）：折叠态只留「最新 1 条」步骤，点标题展开才看到其余（更早的步骤补在上方）。
     * - [STANDARD] 标准：折叠态铺「最新 3 条」步骤，点标题展开看全部。
     * - [DETAILED] 详细：运行中铺开全部步骤，隐藏思考与工具详情；历史流程可收起。
     * - [HIDDEN] 不展示工具调用：整组过程既不铺步骤，也不留折叠摘要——只读回复本身。
     *
     * 折叠窗口取的是**尾部**（`takeLast`）——正在跑的轨迹永远显示最新那几步，而不是这组最早的那几步。
     *
     * 思考行自身的「运行时三行最新内容滚动 + 点开全文」是独立行为，这里只决定它是否出现：
     * 详细档按要求隐藏思考，简洁 / 标准保留。
     *
     * 历史值兼容：已下线的「完全展开 `verbose`」读入归到详细（步骤全显、思考与详情隐藏），
     * 旧别名 `normal` / `expanded` 同样落到详细；未知值按默认档简洁。
     */
    object TranscriptViewMode {
        const val COMPACT = "compact"
        const val STANDARD = "standard"
        const val DETAILED = "detailed"

        /** 不展示工具调用：过程组整组不进时间线（无摘要行、无步骤行）。 */
        const val HIDDEN = "hidden"

        val ALL: List<String> = listOf(COMPACT, STANDARD, DETAILED, HIDDEN)

        /** 未知 / 缺省一律按「简洁」渲染，与 DshSettingsSnapshot 的默认值保持一致（默认折叠，只留一行）。 */
        fun normalize(view: String?): String = when (view) {
            COMPACT -> COMPACT
            STANDARD -> STANDARD
            DETAILED -> DETAILED
            HIDDEN -> HIDDEN
            // 已下线：完全展开 → 详细；旧别名同理。
            "verbose", "expanded", "normal" -> DETAILED
            else -> COMPACT
        }

        /** 折叠态最多显示几条步骤行：简洁 1、标准 3（都取最新那几条），详细 / 不展示不限。 */
        fun collapsedStepLimit(view: String): Int = when (normalize(view)) {
            COMPACT -> 1
            STANDARD -> 3
            else -> Int.MAX_VALUE
        }

        /**
         * 折叠态可见窗口：永远取**尾部**（最新那几条），实时跑起来时窗口跟着往下滚，
         * 而不是钉在这组最早的几条上。步数不足时原样返回。
         */
        fun <T> latestWindow(items: List<T>, view: String): List<T> {
            val limit = collapsedStepLimit(view)
            return if (items.size <= limit) items else items.takeLast(limit)
        }

        /**
         * 运行中长轨迹的防卡顿窗口：一个过程组里超过这么多步时，运行态只铺最后这么多步。
         *
         * 一个过程组是 LazyColumn 里的**一个条目**，条目内部的步骤行不走虚拟化：
         * 200 步的工具循环如果整组铺开，就是一次 200 个子组件的测量 + 排版。
         * 折叠态本来就只铺几行，运行态这里只做「尾部窗口」，剩下的在用户点开后铺。
         */
        const val RUNNING_STEP_WINDOW = 12

        /**
         * 运行中（未结束）的过程组实际铺的行：档位窗口与 [RUNNING_STEP_WINDOW] 取小。
         * 详细档在运行态也不整组铺开 —— 长轨迹的流畅优先，点开仍可看全部。
         */
        fun <T> liveWindow(items: List<T>, view: String): List<T> {
            val limit = minOf(collapsedStepLimit(view), RUNNING_STEP_WINDOW)
            return if (items.size <= limit) items else items.takeLast(limit)
        }

        /** 是否渲染思考行：详细档「思考不可见」，其余档位保留。 */
        fun showsThinkingRows(view: String): Boolean = normalize(view) != DETAILED

        /** 工具详情是否默认展开：四档都不自动铺开全文，都要单条点开。 */
        fun autoExpandsToolDetail(view: String): Boolean = false

        /**
         * 是否整组隐藏工具调用（[HIDDEN]）：既不留折叠摘要，也不铺任何步骤行。
         *
         * 在 [buildFlowEntries] 里直接不产出过程组，列表少一整条 —— 只想看回复时用这一档。
         */
        fun hidesToolCalls(view: String): Boolean = normalize(view) == HIDDEN

        /**
         * 某个过程组的默认展开态（纯函数，便于单测）。
         *
         * - 只有「这一轮还在跑、且这一组属于最新轮」时才默认展开，折叠窗口跟着最新步骤走；
         * - `completion`：整轮回答结束后收起成一行摘要；
         * - `next-input`：最新一轮保持展开，下一次新消息进入后才收起；
         * - foldedReplies 只控制 Assistant 回复保留，不参与流程开关。
         *
         * [groupClosed] = 本轮是否已结束；[isLatestTurn] = 该组是否属于最新一轮；[running] = 会话是否正在流式。
         */
        fun processGroupDefaultExpanded(
            view: String,
            foldedReplies: String,
            collapseTiming: String,
            groupClosed: Boolean,
            isLatestTurn: Boolean,
            running: Boolean,
            /**
             * 这一组有多少步。运行中的超长轨迹（> [RUNNING_STEP_WINDOW]）默认不整组铺开，
             * 只铺尾部窗口 —— 一个过程组是一个 LazyColumn 条目，条目内不做虚拟化。
             */
            memberCount: Int = 0,
        ): Boolean {
            // 「这一轮回答还没结束」= 会话仍在流式 且 这一组属于最新轮。只要还有回答在产出，
            // 中途刷出来的组（closed=true）也必须继续展示流程，不能提前收起。
            val turnStillRunning = running && isLatestTurn
            if (collapseTiming == "next-input") {
                // 最新一轮保持展开（无论是否仍在流式）；下一轮消息进来后它不再是 latestTurn，自然收起。
                return isLatestTurn && memberCount <= RUNNING_STEP_WINDOW
            }
            // completion：回答未结束一律展开看实时；整轮回答结束后才收起。
            return turnStillRunning && memberCount <= RUNNING_STEP_WINDOW
        }

        /**
         * 何时要清掉用户/默认存下的手动展开态，好让收起真正发生。
         *
         * - 组尚未结束：不清手动状态；
         * - `completion`：整轮回答结束后清，避免旧展开态盖过摘要；
         * - `next-input`：该轮不再是最新轮时清。
         * foldedReplies 不影响流程收起。清理后用户仍可手动点开。
         */
        fun shouldClearManualExpansionOnClose(
            foldedReplies: String,
            collapseTiming: String,
            groupClosed: Boolean,
            isLatestTurn: Boolean,
            running: Boolean,
        ): Boolean {
            if (!groupClosed) return false
            val turnStillRunning = running && isLatestTurn
            return if (collapseTiming == "next-input") !isLatestTurn else !turnStillRunning
        }

        /**
         * 这一组现在是否已经「收起成一行摘要」——本轮结束、用户没点开时，过程不再铺步骤行，
         * 只留标题 + 计数（`执行了命令并修改了文件 · 5 次工具调用`）。点开才按档位铺行。
         *
         * - `completion`：整轮回答结束且用户未展开时为 true；
         * - `next-input`：下一次新消息进入、该轮不再是最新轮时为 true；
         * - foldedReplies 只控制回复保留，不改变这里的结果。
         */
        fun collapsesToSummary(
            view: String,
            foldedReplies: String,
            collapseTiming: String,
            groupClosed: Boolean,
            isLatestTurn: Boolean,
            running: Boolean,
            expanded: Boolean,
        ): Boolean {
            if (!groupClosed || expanded) return false
            val turnStillRunning = running && isLatestTurn
            return when (collapseTiming) {
                // 最新一轮保持展开，等不再是最新轮（下条消息进来）才收成摘要
                "next-input" -> !isLatestTurn
                // 只有整轮回答结束之后才收起；流式中途刷出的已结束组不提前收
                else -> !turnStillRunning
            }
        }

        /** 设置页脚注：把四档的实际渲染规则写清楚，避免只靠名字猜。 */
        fun hint(view: String): String = when (normalize(view)) {
            COMPACT -> "折叠态只铺最新 1 条步骤；结束后收成一行摘要（标题 + 工具调用次数），点标题展开看全部。"
            STANDARD -> "折叠态铺最新 3 条步骤；结束后收成一行摘要（标题 + 工具调用次数），点标题展开看全部。"
            DETAILED -> "运行中显示全部步骤，隐藏思考内容与工具详情；历史流程按收起时机收成摘要，点开查看完整步骤。"
            else -> "整组过程不出现：不铺步骤行，也不留折叠摘要，只读助手回复，适合只想看结果时。"
        }
    }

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

    /**
     * 在分组前先裁出最新窗口，返回原始 items 的起点。
     *
     * 从尾部按逻辑行计数：User/Assistant/Retry/Compaction/Notice 各一行，连续
     * Thinking/Tool/Context 合成一个过程组。达到窗口上限时若正落在过程组上，
     * 反向扫描已经纳完整组，避免标题、计数和展开内容只剩半组。
     */
    fun flowItemWindowStart(items: List<ChatItem>, maxFlowEntries: Int): Int {
        if (items.isEmpty()) return 0
        var remaining = maxFlowEntries.coerceAtLeast(1)
        var i = items.lastIndex
        while (i >= 0) {
            when (items[i].kind) {
                Kind.Thinking, Kind.Tool, Kind.Context -> {
                    while (i >= 0 && when (items[i].kind) {
                        Kind.Thinking, Kind.Tool, Kind.Context -> true
                        else -> false
                    }) i--
                }
                else -> i--
            }
            remaining--
            if (remaining == 0) return i + 1
        }
        return 0
    }

    /** 所有行类型共享同一个最新轮次口径，供回复过滤和流程收起共同使用。 */
    fun latestFlowTurn(entries: List<FlowEntry>): Int = entries.maxOfOrNull { entry ->
        when (entry) {
            is FlowEntry.UserRow -> entry.item.turn
            is FlowEntry.AssistantRow -> entry.item.turn
            is FlowEntry.ProcessGroup -> entry.turn
            is FlowEntry.RetryRow -> entry.item.turn
            is FlowEntry.CompactionRow -> entry.item.turn
            is FlowEntry.NoticeRow -> entry.item.turn
        }
    } ?: 0

    fun buildFlowEntries(
        items: List<ChatItem>,
        sessionRunning: Boolean,
        transcriptView: String = "compact",
        foldedReplies: String = "all",
        collapseTiming: String = "completion",
    ): List<FlowEntry> {
        val out = ArrayList<FlowEntry>(items.size)
        val pending = mutableListOf<GroupMember>()
        var pendingTurn = 0

        fun flush(closed: Boolean) {
            if (pending.isEmpty()) return
            val view = TranscriptViewMode.normalize(transcriptView)
            // 「不展示工具调用」：这一组（工具 / 思考 / 上下文）整组不进时间线 ——
            // 既不留折叠摘要，也不留任何步骤行，列表里就是少一条。
            if (TranscriptViewMode.hidesToolCalls(view)) {
                pending.clear()
                return
            }
            val members = if (view == TranscriptViewMode.COMPACT) {
                pending.filter { it !is GroupMember.Context }
            } else {
                pending.toList()
            }
            if (members.isNotEmpty()) {
                val first = members.first().item
                val key = "grp:${first.key.ifBlank { "${first.seq}" }}"
                val (title, rawDetail, lead) = summarizeGroup(members, closed)
                // 简洁档只留标题与计数；标准档保留实时摘要；详细档照旧。
                val detail = when (view) {
                    TranscriptViewMode.COMPACT -> ""
                    TranscriptViewMode.STANDARD -> if (lead == ActivityKind.THINKING) "" else rawDetail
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
                    val hasAtt = item.images > 0 || item.files > 0 || item.attachments.isNotEmpty()
                    if (item.optimistic || !com.dsh.remote.ui.md.InjectedContext.isHiddenSystemUserMessage(item.text, hasAttachments = hasAtt)) {
                        out += FlowEntry.UserRow(item)
                    }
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

        // 若设为「仅最终回答」：已结束轮次只保留最后一个 AssistantRow
        // （中间过程性回复折叠掉）。**过程组不删除**——它由 collapsesToSummary 在渲染时收成
        // 一行摘要，这样「收起会话流程」才是「收起来」而不是「整段消失」。
        // 中间回复隐去后，同一轮被它们隔开的过程组会首尾相接，这里再把它们并成**一条**记录，
        // 否则整轮几十次工具调用仍会摊成一屏「修改了文件 · N 次工具调用」。
        if (foldedReplies == "final") {
            val latestTurn = latestFlowTurn(out)
            val lastAssistantIdxByTurn = HashMap<Int, Int>()
            out.forEachIndexed { idx, entry ->
                if (entry is FlowEntry.AssistantRow && entry.item.turn > 0) {
                    lastAssistantIdxByTurn[entry.item.turn] = idx
                }
            }
            val kept = out.filterIndexed { idx, entry ->
                when (entry) {
                    is FlowEntry.AssistantRow -> {
                        val t = entry.item.turn
                        // 最新轮正在运行，或 next-input 尚未等到下一条消息时，流程尚未收起，
                        // 因而全部回复仍保留；下一轮进入后才应用“仅最终回答”。
                        val latestTurnStillExpanded = t == latestTurn &&
                            (sessionRunning || collapseTiming == "next-input")
                        latestTurnStillExpanded || t <= 0 || lastAssistantIdxByTurn[t] == idx
                    }
                    // User / ProcessGroup / Retry / Compaction / Notice 一律保留；
                    // 已结束的过程组在渲染层按 collapseTiming 收成一行摘要。
                    else -> true
                }
            }
            return mergeTurnProcessGroups(kept, transcriptView)
        }
        return out
    }

    /**
     * 「仅最终回答」下把同一轮里相邻的过程组并回一条（纯函数，便于单测）。
     *
     * 中间回复被隐去后，同一轮的若干过程组首尾相接；不合并的话，一轮几十次工具调用会摊成
     * 十几行「修改了文件 · N 次工具调用」，收起后仍是一屏步骤。合并只发生在**相邻**组之间：
     * 跨轮、以及中间夹着压缩 / 重试 / 通知的组仍按时间顺序保留，不被抹平。
     *
     * - 成员按时间顺序拼接，展开一次看全；
     * - 摘要行标题与计数按合并后的成员重新汇总（`· N 次工具调用` 是整轮总数）；
     * - 沿用首组 key，让手动展开态在展开 / 收起之间保持稳定。
     */
    fun mergeTurnProcessGroups(
        entries: List<FlowEntry>,
        transcriptView: String = TranscriptViewMode.COMPACT,
    ): List<FlowEntry> {
        if (entries.size < 2) return entries
        val view = TranscriptViewMode.normalize(transcriptView)
        val out = ArrayList<FlowEntry>(entries.size)
        var i = 0
        while (i < entries.size) {
            val head = entries[i]
            if (head !is FlowEntry.ProcessGroup || head.turn <= 0) {
                out += head
                i++
                continue
            }
            var last = i
            while (last + 1 < entries.size) {
                val next = entries[last + 1]
                if (next is FlowEntry.ProcessGroup && next.turn == head.turn) last++ else break
            }
            if (last == i) {
                out += head
                i++
                continue
            }
            var size = head.members.size
            for (k in i + 1..last) size += (entries[k] as FlowEntry.ProcessGroup).members.size
            val members = ArrayList<GroupMember>(size)
            var closed = true
            for (k in i..last) {
                val group = entries[k] as FlowEntry.ProcessGroup
                members += group.members
                closed = closed && group.closed
            }
            val (title, rawDetail, lead) = summarizeGroup(members, closed)
            val detail = when (view) {
                TranscriptViewMode.COMPACT -> ""
                TranscriptViewMode.STANDARD -> if (lead == ActivityKind.THINKING) "" else rawDetail
                else -> rawDetail
            }
            out += FlowEntry.ProcessGroup(
                key = head.key,
                turn = head.turn,
                members = members,
                closed = closed,
                title = title,
                detail = detail,
                leadActivity = lead,
            )
            i = last + 1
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

    /**
     * 每轮交付卡/引用图的挂载点（纯函数，便于单测）。
     *
     * 入参 [turnOfEntry] 是展示序（新→旧）里每个 entry 的 turn（<=0 表示不属于任何轮）。
     * 倒置列表 idx 越小视觉越靠下；一轮里最终回答是该轮最小 idx，视觉最底部。
     * 返回 turn -> 该轮最小 idx 的映射。
     *
     * 现状：交付卡挂在「本轮最终回答」那一行内部（回答正文之下），见 RemoteMessageList 的
     * AssistantRow 分支。**回答 + 产物必须包在同一个根 Column 里**（对倒置列表只算一个
     * placeable），否则倒置排布会把产物顶到回答上方。这个纯函数保留下来用于「哪一条是最终
     * 回答」的判定参考与单测。
     */
    fun deliverablesAnchorByTurn(turnOfEntry: List<Int>): Map<Int, Int> {
        val map = LinkedHashMap<Int, Int>()
        turnOfEntry.forEachIndexed { idx, turn ->
            if (turn >= 1 && !map.containsKey(turn)) map[turn] = idx  // 第一次出现 = 最小 idx = 最终回答
        }
        return map
    }

    /**
     * 会话尾部产物区的轮次（纯函数，便于单测）：取**仍然有可显示产物**的最大轮次。
     *
     * 语义（对应「产物在会话最下边、后续不消失」）：
     * - 本轮产物出来后一直挂在会话底部；
     * - 下一轮开始（`latestTurn` 变大）但还没产出任何东西时，**继续显示上一轮的产物**，
     *   不因为「不再是最新轮」而消失；
     * - 新的一轮真的交付了新产物，尾部才切到新轮（同一个 item，内容原地更新，不重建、不闪）。
     *
     * 旧实现用 `entryTurn == latestTurn` 过滤，最新轮一变产物整块消失，且挂在回答内部导致
     * 显示在「会话结果」上方 —— 这两个问题都由这里 + 独立尾部 item 一起解决。
     *
     * @param turns 候选轮次（来自 deliverables 与引用图投影，可含 <=0 的无效值）
     * @param hasVisible 该轮是否有可渲染内容（非图片交付文件 / 有改动文件 / 有引用图）
     */
    fun artifactsTailTurn(turns: Iterable<Int>, hasVisible: (Int) -> Boolean): Int? =
        turns.filter { it >= 1 && hasVisible(it) }.maxOrNull()

    /** 过程组里的工具调用次数（摘要行上的「N 次工具调用」，纯函数便于单测）。 */
    fun toolCallCount(members: List<GroupMember>): Int = members.count { it is GroupMember.Tool }

    /**
     * 收起态摘要行的计数后缀：`· 5 次工具调用`（没有工具调用时不追加）。
     * 对齐 dsh-Go `turnProcessLabel` 的「已完成 · N 次工具调用」。
     */
    fun toolCallSummarySuffix(members: List<GroupMember>): String {
        val calls = toolCallCount(members)
        return if (calls > 0) " · $calls 次工具调用" else ""
    }

    /**
     * 轻量错误判定（纯函数）：只看状态枚举与 meta 里的退出码/信号/HTTP 状态，
     * 不构造 TerminalCard / WebFetchCard（那会连带解析整段 arguments 与 output）。
     * 过程组标题、工具行每帧都要判错误，必须用这个而不是重解析。
     */
    fun toolHasError(item: ChatItem): Boolean {
        if (item.toolStatus == ToolStatus.FAILED || item.toolStatus == ToolStatus.DENIED) return true
        val info = item.tool ?: return false
        val meta = item.toolMeta
        if (info.name == "bash" || info.name == "pwsh" || info.name == "exec_command") {
            if (meta != null) {
                val exit = (meta["exitCode"] as? JsonPrimitive)?.intOrNull
                if (exit != null && exit != 0) return true
                val signal = jstr(meta, "signal")
                if (signal != null) return true
            }
            return false
        }
        if (info.name == "web_fetch" || info.name == "webfetch") {
            val code = (meta?.get("statusCode") as? JsonPrimitive)?.intOrNull
            if (code != null && code >= 400) return true
        }
        return false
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
