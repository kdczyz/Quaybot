package com.dsh.remote.gateway

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * ChatTranscript — 复刻 dsh-Go `packages/dsh_client/lib/src/transcript.dart` 的核心 reducer。
 *
 * 设计（与原版逐条对应）：
 * - `_log`: SplayTreeMap<seq, event> → TreeMap<Int, Event>
 * - `_drafts`: attemptId → 流式草稿（按 blockIndex 分块：text/reasoning/tool-call）
 * - `_DurableFold`: 把有序日志折叠成 ChatItem 列表（工具卡片用 placeholder 延迟构建）
 * - `apply(event)` 增量应用；`items` 缓存只在相关事件变化时失效
 *
 * 事件来源：session/follow 流（snapshot + 增量）和 session/page（历史）。
 */

// ---- 文件级 JSON 工具（DurableFold 与 ChatTranscript 共用） ----
private fun mdBlocksText(o: JsonObject?): String {
    if (o == null) return ""
    val arr = o["blocks"] as? JsonArray ?: o["content"] as? JsonArray ?: return ""
    return arr.joinToString("") { b ->
        val bo = b as? JsonObject
        if (jstr(bo, "type") == "text") jstr(bo, "text") ?: "" else ""
    }
}
private fun mdReasoning(o: JsonObject?): String {
    if (o == null) return ""
    val arr = o["blocks"] as? JsonArray ?: o["content"] as? JsonArray ?: return ""
    return arr.joinToString("") { b ->
        val bo = b as? JsonObject
        if (jstr(bo, "type") == "reasoning") jstr(bo, "text") ?: "" else ""
    }
}
private fun mdImages(o: JsonObject?): Int {
    if (o == null) return 0
    val arr = o["content"] as? JsonArray ?: o["blocks"] as? JsonArray ?: return 0
    return arr.count { jstr(it as? JsonObject, "type") == "image" }
}
private fun jstr(o: JsonObject?, key: String): String? =
    o?.get(key)?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }?.takeIf { it.isNotEmpty() && it != "null" }
private fun jint(o: JsonObject?, key: String): Int? =
    o?.get(key)?.let { runCatching { it.jsonPrimitive.content.toIntOrNull() }.getOrNull() }

class ChatTranscript(private val showSynthetic: Boolean = false) {

    // ------------------------------------------------------------ 数据模型

    data class ToolInfo(val callId: String, val name: String, val arguments: String)

    data class ChatItem(
        val kind: Kind,
        val seq: Int,
        val key: String,
        val text: String = "",
        val reasoning: String = "",
        val streaming: Boolean = false,
        val interrupted: Boolean = false,
        // tool
        val tool: ToolInfo? = null,
        val toolStatus: ToolStatus = ToolStatus.RUNNING,
        val toolResult: String = "",
        val toolError: Boolean = false,
        // user
        val images: Int = 0,
        // context injection（user/message 的 source.kind，如 time-context / skill-catalog）
        val contextKind: String = "",
        val contextDetail: String = "",
    )

    enum class Kind { User, Assistant, Tool, Notice, Thinking, Context }
    enum class ToolStatus { STREAMING, RUNNING, SUCCEEDED, FAILED, DENIED, CANCELLED, AWAITING_APPROVAL }

    /** 原始事件（解析后的宽松结构）。 */
    data class Event(
        val seq: Int,
        val type: String,
        val time: Long,
        val data: JsonObject,
    )

    data class StreamChunk(
        val type: String,       // block-start / text-delta / reasoning-delta / tool-call-delta / block-end / finish
        val seqIndex: Int = 0, // frame.index：顺序号（draft.nextIndex 去重）
        val blockIndex: Int,    // frame.chunk.index：块索引
        val text: String = "",
        val blockType: String = "",
        val toolId: String = "",
        val toolName: String = "",
        val argumentsDelta: String = "",
    )

    // ------------------------------------------------------------ 状态

    private val log = java.util.TreeMap<Int, Event>()
    private val drafts = LinkedHashMap<String, Draft>()
    private val tools = LinkedHashMap<String, ToolBuilder>()
    private val approvalCalls = HashMap<String, String>()       // approvalId -> callId
    private val unresolved = LinkedHashSet<ToolBuilder>()
    private var itemsCache: List<ChatItem>? = null
    private var durableCache: List<ChatItem>? = null
    private var runningOverride: Boolean? = null
    var cursor = -1; private set
    var hasMoreHistory = false; private set
    var headerCwd: String = ""; private set
    var title: String = ""; private set

    /** 是否有 turn 在跑（Host 状态覆盖 > 从日志推导）。 */
    val running: Boolean
        get() {
            runningOverride?.let { return it }
            var lastStart = -1; var lastEnd = -1
            for (e in log.values) {
                if (e.type == "turn/start") lastStart = e.seq
                if (e.type == "turn/end") lastEnd = e.seq
            }
            return lastStart >= 0 && lastEnd < lastStart
        }

    // ------------------------------------------------------------ 事件应用

    /** follow snapshot：清空日志重放（resync 时不清）。 */
    fun applySnapshot(
        events: List<Event>,
        newCursor: Int,
        hasMore: Boolean,
        cwd: String,
        isResync: Boolean,
        activeAttemptId: String? = null,
        activeTurn: Int = 0,
        activeStep: Int = 0,
        activeChunks: List<Pair<Int, StreamChunk>> = emptyList(),
    ) {
        if (!isResync) log.clear()
        cursor = newCursor
        hasMoreHistory = hasMore
        headerCwd = cwd
        drafts.clear()
        runningOverride = null
        for (e in events) log[e.seq] = e
        recomputeTitle()
        // 恢复 snapshot 里正在流式进行的 attempt（否则重进会话时正在生成的回复会丢）
        if (activeAttemptId != null) {
            val d = Draft(activeAttemptId, activeTurn, activeStep)
            for ((idx, ch) in activeChunks) {
                d.apply(ch)
                d.nextIndex = maxOf(d.nextIndex, idx + 1)
            }
            drafts[activeAttemptId] = d
        }
        invalidate()
    }

    /** 增量 durable 事件。 */
    fun applyEvent(e: Event) {
        val appended = log.isEmpty() || e.seq > log.lastKey()
        val fresh = e.seq > cursor
        log[e.seq] = e
        if (fresh) cursor = e.seq
        when (e.type) {
            "assistant/message", "assistant/attempt" -> {
                // 该 turn.step 的草稿已被此 settle 覆盖 → 移除
                val turn = e.data.int("turn") ?: -1
                val step = e.data.int("step") ?: -1
                drafts.entries.removeAll { it.value.turn == turn && it.value.step == step }
                invalidate()
            }
            "turn/start" -> { runningOverride = true; invalidate() }
            "turn/end" -> {
                runningOverride = false
                // 所有未 resolve 的工具 → turnEnded
                for (b in unresolved) b.turnEnded = true
                unresolved.clear()
                invalidate()
            }
            else -> {
                if (_folds(e)) invalidate()
            }
        }
    }

    /** assistant-stream 生命期事件。 */
    fun applyStreamStarted(attemptId: String, turn: Int, step: Int) {
        drafts[attemptId] = Draft(attemptId, turn, step)
        invalidate()
    }

    fun applyChunk(attemptId: String, index: Int, chunk: StreamChunk): Boolean {
        // 关键修复：真实帧里不保证先到 "start"（App 可能中途连上）。
        // 没有 draft 时按当前日志尾部推导 turn/step 并自动创建，否则所有流式文本都会被丢弃。
        val draft = drafts.getOrPut(attemptId) {
            val lastTurn = log.values.lastOrNull { it.type == "turn/start" }?.data?.let { jint(it, "turn") } ?: 0
            val lastStep = log.values.lastOrNull { it.type == "step/start" }?.data?.let { jint(it, "step") } ?: 0
            Draft(attemptId, lastTurn, lastStep)
        }
        if (index < draft.nextIndex) return false
        draft.apply(chunk)
        draft.nextIndex = index + 1
        invalidate()
        return true
    }

    fun applyStreamEnded(attemptId: String, committed: Boolean, committedSeq: Int?) {
        val draft = drafts[attemptId] ?: return
        if (!committed || (committedSeq != null && log.containsKey(committedSeq))) {
            drafts.remove(attemptId)
        } else {
            draft.streaming = false
        }
        invalidate()
    }

    fun applyStatus(running: Boolean) {
        runningOverride = running
        invalidate()
    }

    /** 历史分页：把更早的事件合入日志头部。 */
    fun prependHistory(events: List<Event>, hasMore: Boolean) {
        for (e in events) log[e.seq] = e
        hasMoreHistory = hasMore
        recomputeTitle()
        invalidate()
    }

    private fun recomputeTitle() {
        title = ""
        for (e in log.descendingMap().values) {
            if (e.type == "session/title") { title = e.data.str("title") ?: ""; break }
        }
    }

    private fun invalidate() { itemsCache = null; durableCache = null }

    private fun _folds(e: Event): Boolean = when (e.type) {
        "user/message" -> true   // 含合成注入（上下文轨迹）
        "assistant/message", "tool/call", "tool/result", "turn/end" -> true
        else -> false
    }

    private fun isHumanPrompt(e: Event): Boolean {
        val src = e.data["source"] as? JsonObject ?: return false
        val kind = src.str("kind") ?: return false
        return kind == "user"
    }

    // ------------------------------------------------------------ 渲染

    /** 当前 ChatItem 列表（缓存；相关事件变化时重建）。 */
    fun items(): List<ChatItem> {
        itemsCache?.let { return it }
        val durable = buildDurable()
        if (drafts.isEmpty()) { itemsCache = durable; return durable }
        // 草稿追加在 durable 之后（同 step 的 rowKey 去重由调用方处理——这里简化为追加）
        val out = mutableListOf<ChatItem>()
        out.addAll(durable)
        for (d in drafts.values) out.addAll(d.items())
        itemsCache = out
        return out
    }

    private fun buildDurable(): List<ChatItem> {
        durableCache?.let { return it }
        val fold = DurableFold(showSynthetic)
        for (e in log.values) fold.apply(e)
        return fold.buildFolded().also { durableCache = it }
    }

    // ------------------------------------------------------------ 折叠器

    /** 工具状态机（对齐 _ToolBuilder）。 */
    private class ToolBuilder(val callId: String, val name: String, val arguments: String, val seq: Int) {
        var result: Event? = null
        var dispatched = false
        var turnEnded = false
        var approvalAsked = false

        fun build(): ChatItem {
            val res = result
            val status = when {
                res != null -> if (res.data.int("isError") == 1) ToolStatus.FAILED else ToolStatus.SUCCEEDED
                turnEnded -> ToolStatus.CANCELLED
                else -> ToolStatus.RUNNING
            }
            val msg = res?.data?.get("message") as? JsonObject
            val outText = mdBlocksText(msg)
            return ChatItem(
                Kind.Tool, seq, "t$callId",
                text = outText,
                tool = ToolInfo(callId, name, arguments),
                toolStatus = status,
                toolResult = outText,
                toolError = res?.data?.int("isError") == 1,
            )
        }
    }

    private class DurableFold(val showSynthetic: Boolean) {
        val items = mutableListOf<Any>()
        val messageKeys = HashSet<String>()   // ChatItem | ToolPlaceholder
        val tools = LinkedHashMap<String, ToolBuilder>()
        val unresolved = LinkedHashSet<ToolBuilder>()

        fun apply(e: Event) {
            val data = e.data
            when (e.type) {
                "user/message" -> {
                    val src = e.data["source"] as? JsonObject
                    val kind = src?.get("kind")?.let { runCatching { it.jsonPrimitive.content }.getOrNull() } ?: "user"
                    val text = mdBlocksText(data)
                    if (kind != "user") {
                        // 合成注入：source.kind 即类型（time-context / skill-catalog / runtime-context …）
                        val detail = text.lineSequence()
                            .map { it.trim() }
                            .firstOrNull { it.isNotBlank() && !it.startsWith("<") && !it.startsWith("{") }
                            ?.take(90) ?: ""
                        items.add(
                            ChatItem(
                                Kind.Context, e.seq, "c${e.seq}",
                                text = text, contextKind = kind, contextDetail = detail,
                            )
                        )
                        return
                    }
                    val imgs = mdImages(data)
                    if (text.isNotBlank() || imgs > 0) {
                        items.add(ChatItem(Kind.User, e.seq, "u${e.seq}", text = text, images = imgs))
                    }
                }
                "assistant/message" -> {
                    val msg = data["message"] as? JsonObject
                    val text = mdBlocksText(msg)
                    val reasoning = mdReasoning(msg)
                    val turn = data.int("turn") ?: 0
                    val step = data.int("step") ?: 0
                    val rowKey = "m$turn.$step"
                    val interrupted = data.str("interrupted") == "true"
                    if (reasoning.isNotBlank()) {
                        items.add(ChatItem(Kind.Thinking, e.seq, "th$e.seq", text = reasoning))
                    }
                    if (text.isNotBlank() || interrupted) {
                        val key = if (messageKeys.add(rowKey)) rowKey else ""
                        items.add(ChatItem(Kind.Assistant, e.seq, key.ifEmpty { "a${e.seq}" }, text = text, interrupted = interrupted))
                    }
                    // message 里的 tool-call 块也要登记（模型一次调用多个工具的场景）
                    val blocks = msg?.get("blocks") as? JsonArray ?: return
                    for (b in blocks) {
                        val bo = b as? JsonObject ?: continue
                        if (bo.str("type") == "tool-call") {
                            tool(bo.str("id") ?: "", bo.str("name") ?: "", bo.str("arguments") ?: "", e.seq)
                        }
                    }
                }
                "tool/call" -> {
                    tool(data.str("callId") ?: "", data.str("name") ?: "tool", data.str("arguments") ?: "", e.seq).dispatched = true
                }
                "tool/result" -> {
                    val msg = data["message"] as? JsonObject ?: return
                    val callId = msg.str("toolCallId") ?: return
                    val b = tool(callId, "tool", "", e.seq)
                    unresolved.remove(b)
                    b.result = e
                    b.dispatched = true
                }
                "turn/end" -> {
                    for (b in unresolved) b.turnEnded = true
                    unresolved.clear()
                    val reason = (data["reason"] as? JsonObject).str("kind") ?: "completed"
                    val notice = when (reason) {
                        "completed" -> null
                        "aborted" -> ChatItem(Kind.Notice, e.seq, "n${e.seq}", text = "已停止")
                        "error" -> ChatItem(Kind.Notice, e.seq, "n${e.seq}", text = "出错了: ${ (data["reason"] as? JsonObject)?.get("error") }")
                        "max-tokens" -> ChatItem(Kind.Notice, e.seq, "n${e.seq}", text = "输出长度达到上限")
                        "blocked" -> ChatItem(Kind.Notice, e.seq, "n${e.seq}", text = "被阻塞")
                        "interrupted" -> ChatItem(Kind.Notice, e.seq, "n${e.seq}", text = "已中断（Host 重启）")
                        else -> null
                    }
                    if (notice != null) items.add(notice)
                }
            }
        }

        private fun tool(callId: String, name: String, arguments: String, seq: Int): ToolBuilder =
            tools.getOrPut(callId) {
                val b = ToolBuilder(callId, name, arguments, seq)
                items.add(ToolPlaceholder(b))
                unresolved.add(b)
                b
            }

        fun buildFolded(): List<ChatItem> {
            val out = mutableListOf<ChatItem>()
            for (item in items) {
                if (item is ToolPlaceholder) out.add(item.builder.build()) else out.add(item as ChatItem)
            }
            return out
        }

        private fun isHumanPromptE(e: Event): Boolean {
            val src = e.data["source"] as? JsonObject ?: return false
            return src.str("kind") == "user"
        }
    }

    private class ToolPlaceholder(val builder: ToolBuilder)

    /** 流式草稿：按 blockIndex 分块聚合。 */
    private class Draft(val attemptId: String, val turn: Int, val step: Int) {
        val blocks = java.util.TreeMap<Int, DraftBlock>()
        var nextIndex = 0
        var streaming = true

        fun apply(chunk: StreamChunk) {
            when (chunk.type) {
                "block-start" -> blocks[chunk.blockIndex] = DraftBlock(chunk.blockType)
                "text-delta" -> (blocks.getOrPut(chunk.blockIndex) { DraftBlock("text") }).text.append(chunk.text)
                "reasoning-delta" -> (blocks.getOrPut(chunk.blockIndex) { DraftBlock("reasoning") }).text.append(chunk.text)
                "tool-call-delta" -> {
                    val b = blocks.getOrPut(chunk.blockIndex) { DraftBlock("tool-call") }
                    b.toolId = chunk.toolId
                    b.toolName = chunk.toolName
                    b.text.append(chunk.argumentsDelta)
                }
            }
        }

        fun items(): List<ChatItem> {
            // key 用 attemptId 而非 index 拼接，保证同一草稿跨帧 key 不变
            val text = StringBuilder()
            val reasoning = StringBuilder()
            for (b in blocks.values) {
                when (b.type) {
                    "text" -> text.append(b.text)
                    "reasoning" -> reasoning.append(b.text)
                }
            }
            val out = mutableListOf<ChatItem>()
            if (reasoning.isNotBlank()) {
                out.add(ChatItem(Kind.Thinking, seq = -1, key = "r:$attemptId", text = reasoning.toString(), streaming = streaming))
            }
            if (text.isNotBlank()) {
                out.add(ChatItem(Kind.Assistant, seq = -1, key = "d:$attemptId", text = text.toString(), streaming = streaming))
            }
            return out
        }
    }

    private class DraftBlock(val type: String) {
        val text = StringBuilder()
        var toolId = ""
        var toolName = ""
    }

    // ------------------------------------------------------------ 工具

    private fun JsonObject?.str(key: String): String? =
        this?.get(key)?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }?.takeIf { it.isNotEmpty() && it != "null" }
    private fun JsonObject?.int(key: String): Int? =
        this?.get(key)?.let { runCatching { it.jsonPrimitive.content.toIntOrNull() }.getOrNull() }
    private fun blocksTextInner(o: JsonObject?): String {
        if (o == null) return ""
        val arr = o["blocks"] as? JsonArray ?: o["content"] as? JsonArray ?: return ""
        return arr.joinToString("") { b ->
            val bo = b as? JsonObject
            if (jstr(bo, "type") == "text") jstr(bo, "text") ?: "" else ""
        }
    }
    private fun reasoningText(o: JsonObject?): String {
        if (o == null) return ""
        val arr = o["blocks"] as? JsonArray ?: o["content"] as? JsonArray ?: return ""
        return arr.joinToString("") { b ->
            val bo = b as? JsonObject
            if (jstr(bo, "type") == "reasoning") jstr(bo, "text") ?: "" else ""
        }
    }
    private fun countImagesInner(o: JsonObject?): Int {
        if (o == null) return 0
        val arr = o["content"] as? JsonArray ?: o["blocks"] as? JsonArray ?: return 0
        return arr.count { jstr(it as? JsonObject, "type") == "image" }
    }

    companion object {
        /** 从 follow 流的 item JSON 解析出 Event（宽松）。 */
        fun parseEvent(seq: Int, type: String, time: Long, data: JsonObject) = Event(seq, type, time, data)

        /** 从 assistant-stream frame 解析 StreamChunk。 */
        /** 对齐 dsh-Go AssistantStreamEvent.fromFrame：frame.index 是序号，frame.chunk.index 是块索引。 */
        fun parseChunk(frame: JsonObject): StreamChunk {
            val chunk = frame["chunk"] as? JsonObject
            return StreamChunk(
                type = chunk.str("type") ?: frame.str("type") ?: "",
                seqIndex = frame.int("index") ?: 0,
                blockIndex = chunk.int("index") ?: 0,
                text = chunk.str("text") ?: "",
                blockType = chunk.str("blockType") ?: "",
                toolId = chunk.str("id") ?: "",
                toolName = chunk.str("name") ?: "",
                argumentsDelta = chunk.str("argumentsDelta") ?: "",
            )
        }
        private fun JsonObject?.str(key: String): String? =
            this?.get(key)?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }
        private fun JsonObject?.int(key: String): Int? =
            this?.get(key)?.let { runCatching { it.jsonPrimitive.content.toIntOrNull() }.getOrNull() }
    }
}
