package com.dsh.remote.gateway

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * ChatTranscript — 对齐 DSH 官方 `dsh-client-ui-chat` conversation-nodes 与 `dsh-Go` transcript reducer。
 *
 * 覆盖实时与历史事件：
 * - `user/message`（真人输入、附件图片/文件、以及各类合成上下文注入 `source.kind`）
 * - `developer/message`（上下文注入）
 * - `assistant/message` + `assistant-stream`（`text`、`reasoning` 剥离 `<signature>`、`image`、`tool-call` 实时 preparing）
 * - `tool/call`、`tool/result`（正确读取 `message.isError` 布尔值、`data.error`、`data.meta` 完整元数据）
 * - `tool/ptc-dispatch-start`、`tool/ptc-dispatch`（`run_code` 嵌套子调用 `subCalls`）
 * - `llm/retry`、`llm/retry-started`（模型请求重试进度）
 * - `compaction/start`、`compaction/summary`、`compaction/end`（上下文压缩状态）
 * - `turn/start`（记录开始时间用于实时计时）、`turn/end`（结构化错误/中断/上限提示）
 */

private fun mdBlocksText(o: JsonObject?): String {
    if (o == null) return ""
    val arr = o["content"] as? JsonArray ?: o["blocks"] as? JsonArray ?: return ""
    return arr.joinToString("") { b ->
        val bo = b as? JsonObject
        if (jstr(bo, "type") == "text") jstr(bo, "text") ?: "" else ""
    }
}

private fun mdReasoning(o: JsonObject?): String {
    if (o == null) return ""
    val arr = o["content"] as? JsonArray ?: o["blocks"] as? JsonArray ?: return ""
    return arr.joinToString("") { b ->
        val bo = b as? JsonObject
        if (jstr(bo, "type") == "reasoning") {
            ChatTranscript.reasoningText(jstr(bo, "text") ?: "")
        } else ""
    }
}

private fun mdImages(o: JsonObject?): Int {
    if (o == null) return 0
    val arr = o["content"] as? JsonArray ?: o["blocks"] as? JsonArray ?: return 0
    return arr.count { jstr(it as? JsonObject, "type") == "image" }
}

private fun mdImageRefs(o: JsonObject?): List<String> {
    if (o == null) return emptyList()
    val arr = o["content"] as? JsonArray ?: o["blocks"] as? JsonArray ?: return emptyList()
    val out = mutableListOf<String>()
    for (el in arr) {
        val bo = el as? JsonObject ?: continue
        if (jstr(bo, "type") != "image") continue
        val direct = jstr(bo, "url")
            ?: jstr(bo, "src")
            ?: jstr(bo, "path")
            ?: jstr(bo, "filePath")
            ?: (bo["source"] as? JsonObject)?.let { s -> jstr(s, "url") ?: jstr(s, "path") }
            ?: (bo["attachment"] as? JsonObject)?.let { a -> jstr(a, "url") ?: jstr(a, "path") }
        if (!direct.isNullOrBlank()) {
            out += direct
            continue
        }
        val data = jstr(bo, "data") ?: (bo["source"] as? JsonObject)?.let { jstr(it, "data") }
        if (!data.isNullOrBlank()) {
            if (data.startsWith("data:image/", ignoreCase = true)) {
                out += data
            } else {
                val mime = jstr(bo, "mediaType")
                    ?: jstr(bo, "mimeType")
                    ?: (bo["source"] as? JsonObject)?.let { jstr(it, "media_type") ?: jstr(it, "mediaType") }
                    ?: "image/png"
                out += "data:$mime;base64,$data"
            }
        }
    }
    return out
}

private fun mdFiles(o: JsonObject?): Int {
    if (o == null) return 0
    val arr = o["content"] as? JsonArray ?: o["blocks"] as? JsonArray ?: return 0
    return arr.count { jstr(it as? JsonObject, "type") == "file" }
}

/**
 * 一条已发送消息里的附件（图片或文件）。
 *
 * 对齐 DSH 的 `AdmittedPromptContentPart`：
 * 图片落库后是 `{type:"image", attachment:{attachmentId, mediaType, bytes, width, height, name}}`，
 * 文件是 `{type:"file", attachment:{attachmentId, name, bytes}}`；旧网关 / 合成消息只带
 * 内联 `data`、`url` 或 `receiptId`，这里都收成同一种结构，UI 才能画出缩略图和文件卡，
 * 而不是只剩「1 张图片」这种一句话摘要。
 */
data class MessageAttachment(
    val isImage: Boolean,
    /** 展示名（文件名）；服务端没给时为空，UI 用类型兜底。 */
    val name: String = "",
    val mediaType: String = "",
    val bytes: Long = 0L,
    val width: Int = 0,
    val height: Int = 0,
    /** 落库后的附件 id；图片缩略图要凭它走 `session/attachment` 取字节。 */
    val attachmentId: String = "",
    /** 可直接显示的引用（`data:` / http(s) / 本地路径），仅内联块有值。 */
    val inlineRef: String = "",
    /** 文件上传回执（附件还没被 Host 落库时的形态）。 */
    val receiptId: String = "",
)

private fun mdAttachmentImage(bo: JsonObject): MessageAttachment {
    val att = bo["attachment"] as? JsonObject
    val source = bo["source"] as? JsonObject
    val direct = jstr(bo, "url")
        ?: jstr(bo, "src")
        ?: jstr(bo, "path")
        ?: jstr(bo, "filePath")
        ?: source?.let { s -> jstr(s, "url") ?: jstr(s, "path") }
        ?: att?.let { a -> jstr(a, "url") ?: jstr(a, "path") }
    val mediaType = jstr(att, "mediaType")
        ?: jstr(bo, "mediaType")
        ?: jstr(bo, "mimeType")
        ?: source?.let { s -> jstr(s, "media_type") ?: jstr(s, "mediaType") }
        ?: ""
    val data = jstr(bo, "data") ?: source?.let { jstr(it, "data") }
    val inline = direct?.takeIf { it.isNotBlank() } ?: data?.let { d ->
        if (d.startsWith("data:image/", ignoreCase = true)) {
            d
        } else {
            "data:${mediaType.ifBlank { "image/png" }};base64,$d"
        }
    } ?: ""
    return MessageAttachment(
        isImage = true,
        name = jstr(att, "name") ?: jstr(bo, "name") ?: jstr(bo, "filename") ?: "",
        mediaType = mediaType,
        bytes = jlong(att, "bytes") ?: jlong(bo, "bytes") ?: jlong(bo, "size") ?: 0L,
        width = jint(att, "width") ?: jint(bo, "width") ?: 0,
        height = jint(att, "height") ?: jint(bo, "height") ?: 0,
        attachmentId = jstr(att, "attachmentId") ?: jstr(bo, "attachmentId") ?: "",
        inlineRef = inline,
    )
}

private fun mdAttachmentFile(bo: JsonObject): MessageAttachment {
    val att = bo["attachment"] as? JsonObject
    return MessageAttachment(
        isImage = false,
        name = jstr(att, "name")
            ?: jstr(bo, "name")
            ?: jstr(bo, "filename")
            ?: jstr(bo, "fileName")
            ?: "",
        mediaType = jstr(att, "mediaType") ?: jstr(bo, "mediaType") ?: jstr(bo, "mimeType") ?: "",
        bytes = jlong(att, "bytes") ?: jlong(bo, "bytes") ?: jlong(bo, "size") ?: 0L,
        attachmentId = jstr(att, "attachmentId") ?: jstr(bo, "attachmentId") ?: "",
        receiptId = jstr(bo, "receiptId") ?: "",
    )
}

/** 把一条消息的 content/blocks 拆成附件列表（图片按块顺序在前，文件随后由 UI 排版）。 */
private fun mdAttachments(o: JsonObject?): List<MessageAttachment> {
    if (o == null) return emptyList()
    val arr = o["content"] as? JsonArray ?: o["blocks"] as? JsonArray ?: return emptyList()
    val out = mutableListOf<MessageAttachment>()
    for (el in arr) {
        val bo = el as? JsonObject ?: continue
        when (jstr(bo, "type")) {
            "image" -> out += mdAttachmentImage(bo)
            "file" -> out += mdAttachmentFile(bo)
        }
    }
    return out
}

private fun mdToolResultText(o: JsonObject?): String {
    if (o == null) return ""
    val arr = o["content"] as? JsonArray ?: o["blocks"] as? JsonArray ?: return ""
    val parts = mutableListOf<String>()
    for (b in arr) {
        val bo = b as? JsonObject ?: continue
        when (jstr(bo, "type")) {
            "text" -> jstr(bo, "text")?.let { parts += it }
            "image" -> parts += "[图片]"
            else -> parts += bo.toString()
        }
    }
    return parts.joinToString("\n")
}

/**
 * 把 `ContentBlock[]`（compaction/summary 的 summary 字段）拍平成文本：
 * 文本块拼接，图片块记 `[图片]`，其余块保留原 JSON 便于排查。
 */
private fun contentText(el: kotlinx.serialization.json.JsonElement?): String {
    val arr = el as? JsonArray ?: run {
        // 兼容早期网关把 summary 直接给成字符串
        return (el as? JsonPrimitive)?.contentOrNull.orEmpty()
    }
    val parts = mutableListOf<String>()
    for (b in arr) {
        val bo = b as? JsonObject ?: continue
        when (jstr(bo, "type")) {
            "text" -> jstr(bo, "text")?.let { parts += it }
            "image" -> parts += "[图片]"
            else -> Unit
        }
    }
    return parts.joinToString("\n\n").trim()
}

private fun jstr(o: JsonObject?, key: String): String? =
    o?.get(key)?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }?.takeIf { it.isNotEmpty() && it != "null" }

private fun jint(o: JsonObject?, key: String): Int? =
    o?.get(key)?.let { runCatching { it.jsonPrimitive.content.toIntOrNull() }.getOrNull() }

private fun jlong(o: JsonObject?, key: String): Long? =
    o?.get(key)?.let { runCatching { it.jsonPrimitive.content.toLongOrNull() }.getOrNull() }

private fun jbool(o: JsonObject?, key: String): Boolean {
    val p = o?.get(key) as? JsonPrimitive ?: return false
    return p.content == "true" || p.content == "1"
}

class ChatTranscript(private val showSynthetic: Boolean = false) {

    // ------------------------------------------------------------ 数据模型

    data class ToolInfo(val callId: String, val name: String, val arguments: String)

    data class RetryInfo(
        val retryId: String,
        val retry: Int,
        val maxRetries: Int?,
        val delayMs: Long,
        val state: String, // scheduled / started / cancelled
        val failureCode: String = "",
        val failureMessage: String = "",
    )

    data class CompactionInfo(
        val compactionId: String,
        val running: Boolean,
        val itemsCount: Int = 0,
        val tokens: Int = 0,
        val summary: String = "",
        /** `compaction/end.error`：DSH 拒绝应用时的原因（如“摘要没有比原文更短”）。 */
        val error: String = "",
    ) { val failed: Boolean get() = error.isNotBlank() }

    data class ChatItem(
        val kind: Kind,
        val seq: Int,
        val key: String,
        val text: String = "",
        val reasoning: String = "",
        val streaming: Boolean = false,
        val interrupted: Boolean = false,
        val turn: Int = 0,
        val step: Int = 0,
        val time: Long = 0L,
        // tool
        val tool: ToolInfo? = null,
        val toolStatus: ToolStatus = ToolStatus.RUNNING,
        val toolResult: String = "",
        val toolError: Boolean = false,
        val toolErrorCode: String = "",
        val toolErrorMessage: String = "",
        val toolMeta: JsonObject? = null,
        val subCalls: List<ChatItem> = emptyList(),
        // user / assistant attachments
        val images: Int = 0,
        val files: Int = 0,
        val assistantImages: Int = 0,
        val inlineImageRefs: List<String> = emptyList(),
        /** 用户消息里的附件明细（图片/文件），用于气泡内画缩略图与文件卡。 */
        val attachments: List<MessageAttachment> = emptyList(),
        // context injection（user/message 的 source.kind，如 time-context / skill-catalog / session-reference）
        val contextKind: String = "",
        val contextDetail: String = "",
        val producerLabel: String = "",
        // retry / compaction
        val retryInfo: RetryInfo? = null,
        val compactionInfo: CompactionInfo? = null,
        // 乐观发送
        val optimistic: Boolean = false,
        val localKey: String = "",
        val sendFailed: Boolean = false,
        /** 真实 user/message 对应客户端 session/prompt 的 requestId（来自 source.rpcId），用于与乐观项精确配对。 */
        val rpcId: String = "",
    )

    enum class Kind { User, Assistant, Tool, Notice, Thinking, Context, Retry, Compaction }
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

    private data class MergedDurableSnapshot(
        val items: List<ChatItem>,
        val callIds: Set<String>,
        val toolSigs: Set<String>,
        val turnSteps: Set<String>,
    )

    private val stateLock = Any()
    /** 只在真实事件/缓存/快照变化时递增；assistant-stream 文本 delta 不刷新右侧轨迹。 */
    private val _durableVersion = MutableStateFlow(0)
    val durableVersion: StateFlow<Int> = _durableVersion.asStateFlow()
    private val log = java.util.TreeMap<Int, Event>()
    private val drafts = LinkedHashMap<String, Draft>()
    private val tools = LinkedHashMap<String, ToolBuilder>()
    private val approvalCalls = HashMap<String, String>()
    private val unresolved = LinkedHashSet<ToolBuilder>()
    private var itemsCache: List<ChatItem>? = null
    private var durableCache: List<ChatItem>? = null
    private var mergedDurableCache: MergedDurableSnapshot? = null
    private var runningOverride: Boolean? = null
    private var turnBoundsValid = false
    private var cachedLastTurnStartSeq = -1
    private var cachedLastTurnEndSeq = -1
    private var cachedLastTurnStartTime: Long? = null
    @Volatile var cursor = -1; private set
    @Volatile var seedCursor = -1; private set
    @Volatile var hasMoreHistory = false; private set
    @Volatile var headerCwd: String = ""; private set
    @Volatile var title: String = ""; private set
    @Volatile var deliverablesVersion: Int = 0; private set

    private var seedItems: List<ChatItem> = emptyList()
    val hasSeed: Boolean get() = synchronized(stateLock) { seedItems.isNotEmpty() }

    /** 当前内存日志中的最旧事件 seq（用于向前分页或检测增量缺口）。 */
    val minLogSeq: Int get() = synchronized(stateLock) { if (log.isEmpty()) -1 else log.firstKey() }

    /** 原始有序事件快照（供官方轨迹面板还原轮次、步骤、计时与 Token 用量）。 */
    fun rawEventsSnapshot(): List<Event> = synchronized(stateLock) { log.values.toList() }

    private fun ensureTurnBoundsLocked() {
        if (turnBoundsValid) return
        var lastStart = -1
        var lastEnd = -1
        var lastStartTime: Long? = null
        for (e in log.values) {
            if (e.type == "turn/start") {
                lastStart = e.seq
                lastStartTime = e.time.takeIf { it > 0L }
            } else if (e.type == "turn/end") {
                lastEnd = e.seq
            }
        }
        cachedLastTurnStartSeq = lastStart
        cachedLastTurnEndSeq = lastEnd
        cachedLastTurnStartTime = lastStartTime
        turnBoundsValid = true
    }

    /** 是否有 turn 在跑（Host 状态覆盖 > 从日志推导）。 */
    val running: Boolean
        get() = synchronized(stateLock) {
            runningOverride?.let { return@synchronized it }
            ensureTurnBoundsLocked()
            cachedLastTurnStartSeq >= 0 && cachedLastTurnEndSeq < cachedLastTurnStartSeq
        }

    /**
     * 最后一个「已完成回合」的分叉边界 seq（对齐服务端 `latestCompletedPrefixBoundary`）。
     * 运行中会话没有新的完成回合时，用这个边界作为 session/fork 的 atSeq，
     * 否则服务端会因"no completed turn to fork from"返回 session/fork-unavailable。
     * 返回 -1 表示日志里还没有任何 turn/end（从未完成过回合，无法分叉）。
     */
    val lastCompletedTurnBoundary: Int
        get() = synchronized(stateLock) {
            ensureTurnBoundsLocked()
            cachedLastTurnEndSeq
        }

    /** 当前运行中 Turn 的开始时间戳（ms），供实时“深度求索中，用时 Xs”计时器使用。 */
    val activeTurnStartTime: Long?
        get() = synchronized(stateLock) {
            if (!running) return@synchronized null
            ensureTurnBoundsLocked()
            if (cachedLastTurnStartSeq >= 0 && cachedLastTurnEndSeq < cachedLastTurnStartSeq) {
                cachedLastTurnStartTime
            } else null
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
    ) = synchronized(stateLock) {
        if (!isResync) {
            log.clear()
            seedItems = emptyList()
            seedCursor = -1
        }
        cursor = maxOf(cursor, newCursor)
        if (!isResync || !hasMoreHistory) hasMoreHistory = hasMore
        if (cwd.isNotBlank()) headerCwd = cwd
        drafts.clear()
        runningOverride = null
        for (e in events) log[e.seq] = e
        recomputeTitle()
        deliverablesVersion++
        if (activeAttemptId != null) {
            val d = Draft(activeAttemptId, activeTurn, activeStep)
            for ((idx, ch) in activeChunks) {
                d.apply(ch)
                d.nextIndex = maxOf(d.nextIndex, idx + 1)
            }
            // 重入会话/快照回放：已收到的内容一次性可见，不重播吐字动画。
            d.displayChars = Int.MAX_VALUE
            drafts[activeAttemptId] = d
        }
        invalidate()
    }

    /** 增量 durable 事件。 */
    fun applyEvent(e: Event) = synchronized(stateLock) {
        val fresh = e.seq > cursor
        log[e.seq] = e
        if (fresh) cursor = e.seq
        when (e.type) {
            "assistant/message", "assistant/attempt" -> {
                val turn = e.data.int("turn") ?: -1
                val step = e.data.int("step") ?: -1
                drafts.entries.removeAll { (_, d) ->
                    (d.turn == turn || d.turn == 0 || turn <= 0) &&
                        (d.step == step || d.step == 0 || step <= 0)
                }
                invalidate()
            }
            "turn/start" -> {
                runningOverride = true
                invalidate()
            }
            "turn/end" -> {
                runningOverride = false
                for (b in unresolved) b.turnEnded = true
                unresolved.clear()
                invalidate()
            }
            else -> {
                if (_folds(e)) invalidate()
            }
        }
        if (e.type == "deliverables/presented" || e.type == "workspace/changes" || e.type == "tool/result") {
            deliverablesVersion++
        }
    }

    /** assistant-stream 生命期事件（仅影响 drafts，保留 durableCache 与 mergedDurableCache）。 */
    fun applyStreamStarted(attemptId: String, turn: Int, step: Int) = synchronized(stateLock) {
        val d = Draft(attemptId, turn, step)
        d.displayChars = 0 // 流式开始：从 0 开始匀速吐，接收端继续全量累积
        drafts[attemptId] = d
        invalidateDrafts()
    }

    fun applyChunk(attemptId: String, index: Int, chunk: StreamChunk): Boolean = synchronized(stateLock) {
        val draft = drafts.getOrPut(attemptId) {
            val lastTurn = log.descendingMap().values.firstOrNull { it.type == "turn/start" }?.data?.let { jint(it, "turn") } ?: 0
            val lastStep = log.descendingMap().values.firstOrNull { it.type == "step/start" }?.data?.let { jint(it, "step") } ?: 0
            Draft(attemptId, lastTurn, lastStep).also { it.displayChars = 0 }
        }
        if (index < draft.nextIndex) return@synchronized false
        draft.apply(chunk)
        draft.nextIndex = index + 1
        invalidateDrafts()
        true
    }

    fun applyStreamEnded(attemptId: String, committed: Boolean, committedSeq: Int?) = synchronized(stateLock) {
        val draft = drafts[attemptId] ?: return@synchronized
        if (!committed || (committedSeq != null && log.containsKey(committedSeq))) {
            drafts.remove(attemptId)
        } else {
            draft.streaming = false
        }
        invalidateDrafts()
    }

    fun applyStatus(running: Boolean) = synchronized(stateLock) {
        runningOverride = running
        invalidateDrafts()
    }

    // ---- 显示节拍控制（流式匀速吐字） ----

    /** 活跃草稿的 attemptId（同一时刻一般只有一个流在跑）。 */
    fun activeDraftId(): String? = synchronized(stateLock) { drafts.keys.lastOrNull() }

    /** 接收端已累积的文本总字符数（不含 reasoning / tool）。 */
    fun receivedTextChars(attemptId: String): Int = synchronized(stateLock) {
        val d = drafts[attemptId] ?: return@synchronized 0
        d.blocks.values.filter { it.type == "text" }.sumOf { it.text.length }
    }

    /** 当前对 UI 可见的文本字符数。 */
    fun displayedTextChars(attemptId: String): Int = synchronized(stateLock) {
        val d = drafts[attemptId] ?: return@synchronized 0
        if (d.displayChars == Int.MAX_VALUE) receivedTextChars(attemptId)
        else minOf(d.displayChars, receivedTextChars(attemptId))
    }

    /**
     * 显示推进：把 [attemptId] 的显示上限增加 [chars]，但不超过已接收的字符数。
     * @return 本次推进后 UI 文本是否变化（用于决定是否发一帧 UI 刷新）。
     */
    fun advanceDisplay(attemptId: String, chars: Int): Boolean = synchronized(stateLock) {
        val d = drafts[attemptId] ?: return@synchronized false
        if (d.displayChars == Int.MAX_VALUE) return@synchronized false
        val received = d.blocks.values.filter { it.type == "text" }.sumOf { it.text.length }
        val next = minOf(d.displayChars + maxOf(0, chars), received)
        if (next == d.displayChars) return@synchronized false
        d.displayChars = next
        invalidateDrafts()
        true
    }

    /** 落定：一次性放开全部文本，保证 UI 与最终结果一致。 */
    fun settleDisplay(attemptId: String) = synchronized(stateLock) {
        val d = drafts[attemptId] ?: return@synchronized
        if (d.displayChars != Int.MAX_VALUE) {
            d.displayChars = Int.MAX_VALUE
            invalidateDrafts()
        }
    }

    fun seedFromCache(
        items: List<ChatItem>,
        cachedCursor: Int,
        cachedCwd: String = "",
        cachedHasMore: Boolean = false,
    ): Int = synchronized(stateLock) {
        val clean = filterPersistableItems(items)
        if (clean.isEmpty()) return@synchronized 0
        seedItems = clean
        seedCursor = maxOf(seedCursor, cachedCursor)
        cursor = maxOf(cursor, cachedCursor)
        if (cachedCwd.isNotBlank() && headerCwd.isBlank()) headerCwd = cachedCwd
        if (cachedHasMore) hasMoreHistory = true
        invalidate()
        clean.size
    }

    fun dropSeed() = synchronized(stateLock) {
        if (seedItems.isEmpty()) return@synchronized
        seedItems = emptyList()
        seedCursor = -1
        invalidate()
    }

    fun reset() = synchronized(stateLock) {
        log.clear()
        drafts.clear()
        tools.clear()
        approvalCalls.clear()
        unresolved.clear()
        seedItems = emptyList()
        seedCursor = -1
        itemsCache = null
        durableCache = null
        mergedDurableCache = null
        turnBoundsValid = false
        cachedLastTurnStartSeq = -1
        cachedLastTurnEndSeq = -1
        cachedLastTurnStartTime = null
        runningOverride = null
        cursor = -1
        hasMoreHistory = false
        headerCwd = ""
        title = ""
        deliverablesVersion++
    }

    fun prependHistory(events: List<Event>, hasMore: Boolean) = synchronized(stateLock) {
        for (e in events) log[e.seq] = e
        hasMoreHistory = hasMore
        recomputeTitle()
        deliverablesVersion++
        invalidate()
    }

    private fun recomputeTitle() {
        title = ""
        for (e in log.descendingMap().values) {
            if (e.type == "session/title") {
                title = e.data.str("title") ?: ""
                break
            }
        }
    }

    private fun invalidateDrafts() {
        itemsCache = null
    }

    private fun invalidate() {
        itemsCache = null
        durableCache = null
        mergedDurableCache = null
        turnBoundsValid = false
        _durableVersion.value++
    }

    private fun _folds(e: Event): Boolean = when (e.type) {
        "user/message", "developer/message",
        "assistant/message",
        "tool/call", "tool/result",
        "tool/ptc-dispatch-start", "tool/ptc-dispatch",
        "llm/retry", "llm/retry-started",
        "compaction/start", "compaction/summary", "compaction/end", "compaction/prune",
        "turn/start", "turn/end" -> true
        else -> false
    }

    // ------------------------------------------------------------ 渲染

    private fun buildMergedDurableLocked(): MergedDurableSnapshot {
        mergedDurableCache?.let { return it }
        val durable = buildDurable()
        val merged = if (seedItems.isEmpty()) durable else mergeById(seedItems, durable)
        val callIds = merged.mapNotNullTo(HashSet()) { it.tool?.callId?.takeIf(String::isNotBlank) }
        val toolSigs = merged.mapNotNullTo(HashSet()) { it.tool?.let { t -> "${it.turn}:${t.name}:${t.arguments}" } }
        val turnSteps = merged
            .filter { it.kind == Kind.Assistant || it.kind == Kind.Thinking }
            .mapTo(HashSet()) { "${it.kind.name}:${it.turn}:${it.step}" }
        return MergedDurableSnapshot(merged, callIds, toolSigs, turnSteps).also {
            mergedDurableCache = it
        }
    }

    /** 当前 ChatItem 列表（缓存；流式 delta 期间复用 mergedDurableCache，仅合并活跃草稿）。 */
    fun items(): List<ChatItem> = synchronized(stateLock) {
        itemsCache?.let { return@synchronized it }
        val snap = buildMergedDurableLocked()
        val merged = snap.items
        if (drafts.isEmpty()) {
            itemsCache = merged
            return@synchronized merged
        }
        val out = ArrayList<ChatItem>(merged.size + drafts.size * 2)
        out.addAll(merged)
        // 若 durable 里已经有同 callId / 同轮步的已提交项，草稿里的同项不再重复展示
        val durableCallIds = snap.callIds
        val durableToolSigs = snap.toolSigs
        val durableTurnSteps = snap.turnSteps
        val tailAssistantOrThinking = if (merged.size > 6) merged.subList(merged.size - 6, merged.size) else merged
        for (d in drafts.values) {
            for (item in d.items()) {
                when (item.kind) {
                    Kind.Tool -> {
                        val t = item.tool
                        val cid = t?.callId
                        if (cid != null && cid in durableCallIds) continue
                        if (t != null && "${item.turn}:${t.name}:${t.arguments}" in durableToolSigs) continue
                    }
                    Kind.Assistant, Kind.Thinking -> {
                        if (d.turn > 0 && "${item.kind.name}:${d.turn}:${d.step}" in durableTurnSteps) continue
                        val trimmed = item.text.trim()
                        if (trimmed.isNotEmpty() && tailAssistantOrThinking.any {
                                it.kind == item.kind &&
                                    (it.turn == item.turn || item.turn == 0) &&
                                    it.text.trim() == trimmed
                            }
                        ) continue
                    }
                    else -> Unit
                }
                out.add(item)
            }
        }
        itemsCache = out
        out
    }

    private fun mergeItemState(seedItem: ChatItem, liveItem: ChatItem): ChatItem {
        if (seedItem.kind != Kind.Tool || liveItem.kind != Kind.Tool) return liveItem
        val sTool = seedItem.tool ?: return liveItem
        val lTool = liveItem.tool ?: return liveItem.copy(tool = sTool)
        val mergedName = if (lTool.name == "tool" && sTool.name.isNotBlank()) sTool.name else lTool.name
        val mergedArgs = if (lTool.arguments.isBlank() && sTool.arguments.isNotBlank()) sTool.arguments else lTool.arguments
        val mergedSub = if (liveItem.subCalls.isEmpty() && seedItem.subCalls.isNotEmpty()) seedItem.subCalls else liveItem.subCalls
        return liveItem.copy(
            turn = if (liveItem.turn != 0) liveItem.turn else seedItem.turn,
            step = if (liveItem.step != 0) liveItem.step else seedItem.step,
            time = if (liveItem.time != 0L) liveItem.time else seedItem.time,
            tool = ToolInfo(lTool.callId.ifBlank { sTool.callId }, mergedName, mergedArgs),
            subCalls = mergedSub,
        )
    }

    private fun mergeById(seed: List<ChatItem>, live: List<ChatItem>): List<ChatItem> {
        val cleanSeed = filterPersistableItems(seed)
        if (live.isEmpty()) return cleanSeed
        val liveByKey = HashMap<String, ChatItem>(live.size)
        val liveBySeqKind = HashMap<Pair<Int, Kind>, ChatItem>(live.size)
        val liveByUserRpcId = HashMap<String, ChatItem>()
        for (it in live) {
            if (it.key.isNotEmpty()) liveByKey[it.key] = it
            if (it.seq >= 0) liveBySeqKind[it.seq to it.kind] = it
            if (it.kind == Kind.User && it.rpcId.isNotBlank()) liveByUserRpcId[it.rpcId] = it
        }
        val consumedLiveKeys = HashSet<String>()
        val consumedLiveSeqKinds = HashSet<Pair<Int, Kind>>()
        val consumedLiveUserRpcIds = HashSet<String>()
        val buckets = java.util.TreeMap<Int, MutableList<ChatItem>>()

        fun addToBucket(seqKey: Int, item: ChatItem) {
            val list = buckets.getOrPut(seqKey) { mutableListOf() }
            val existingIdx = list.indexOfFirst {
                (item.key.isNotEmpty() && it.key == item.key) ||
                    (seqKey >= 0 && it.kind == item.kind && it.seq == seqKey)
            }
            if (existingIdx >= 0) {
                list[existingIdx] = mergeItemState(list[existingIdx], item)
            } else {
                list.add(item)
            }
        }

        for (s in cleanSeed) {
            val matchByKey = if (s.key.isNotEmpty()) liveByKey[s.key] else null
            val matchBySeqKind = if (s.seq >= 0) liveBySeqKind[s.seq to s.kind] else null
            val matchByUserRpcId = if (s.kind == Kind.User && s.rpcId.isNotBlank()) liveByUserRpcId[s.rpcId] else null
            val replacement = matchByKey ?: matchBySeqKind ?: matchByUserRpcId
            if (replacement != null) {
                val merged = mergeItemState(s, replacement).copy(seq = s.seq)
                addToBucket(s.seq, merged)
                if (replacement.key.isNotEmpty()) consumedLiveKeys.add(replacement.key)
                if (s.key.isNotEmpty()) consumedLiveKeys.add(s.key)
                if (replacement.seq >= 0) consumedLiveSeqKinds.add(replacement.seq to replacement.kind)
                if (replacement.kind == Kind.User && replacement.rpcId.isNotBlank()) {
                    consumedLiveUserRpcIds.add(replacement.rpcId)
                }
            } else {
                addToBucket(s.seq, s)
            }
        }
        for (l in live) {
            if (l.key.isNotEmpty() && l.key in consumedLiveKeys) continue
            if (l.seq >= 0 && (l.seq to l.kind) in consumedLiveSeqKinds) continue
            if (l.kind == Kind.User && l.rpcId.isNotBlank() && l.rpcId in consumedLiveUserRpcIds) continue
            addToBucket(l.seq, l)
            if (l.key.isNotEmpty()) consumedLiveKeys.add(l.key)
        }
        val out = mutableListOf<ChatItem>()
        val seenKeys = HashSet<String>()
        val seenUserRpcIds = HashSet<String>()
        for (list in buckets.values) {
            for (it in list) {
                if (it.seq >= 0 && it.key.isNotEmpty() && !seenKeys.add(it.key)) continue
                if (it.kind == Kind.User && it.rpcId.isNotBlank() && !seenUserRpcIds.add(it.rpcId)) continue
                out.add(it)
            }
        }
        return out
    }

    private fun buildDurable(): List<ChatItem> {
        durableCache?.let { return it }
        val fold = DurableFold(showSynthetic)
        for (e in log.values) fold.apply(e)
        return fold.buildFolded().also { durableCache = it }
    }

    // ------------------------------------------------------------ 折叠器

    /** 工具状态机（对齐 conversation-nodes/tool.ts）。 */
    private class ToolBuilder(
        val callId: String,
        var name: String,
        var arguments: String,
        val seq: Int,
        var turn: Int = 0,
        var step: Int = 0,
        var time: Long = 0L,
    ) {
        var result: Event? = null
        var ptcResultData: JsonObject? = null
        var dispatched = false
        var turnEnded = false
        val subCalls = mutableListOf<ToolBuilder>()

        fun build(): ChatItem {
            val res = result
            val ptc = ptcResultData
            val msg = res?.data?.get("message") as? JsonObject
            val rawErrorObj = (res?.data?.get("error") as? JsonObject) ?: (ptc?.get("error") as? JsonObject)
            val isErr = when {
                res != null -> jbool(msg, "isError") || res.data.int("isError") == 1 || rawErrorObj != null
                ptc != null -> jbool(ptc, "isError") || rawErrorObj != null
                else -> false
            }
            val errName = jstr(rawErrorObj, "name") ?: ""
            val errCode = jstr(rawErrorObj, "code") ?: ""
            val errReason = jstr(rawErrorObj, "reason") ?: jstr(rawErrorObj, "message") ?: ""
            val isAutoReviewDenied = errName == "AutoReviewDeniedError" || errCode == "AUTO_REVIEW_DENIED"
            val isInterrupted = errCode == "interrupted"

            val status = when {
                res != null || ptc != null -> when {
                    isAutoReviewDenied -> ToolStatus.DENIED
                    isInterrupted -> ToolStatus.CANCELLED
                    isErr -> ToolStatus.FAILED
                    else -> ToolStatus.SUCCEEDED
                }
                turnEnded -> ToolStatus.CANCELLED
                else -> ToolStatus.RUNNING
            }

            val outText = when {
                res != null -> mdToolResultText(msg).ifBlank {
                    if (errCode.isNotBlank()) "$errName: $errCode" else ""
                }
                ptc != null -> mdToolResultText(ptc).ifBlank {
                    if (errCode.isNotBlank()) "$errName: $errCode" else ""
                }
                else -> ""
            }
            val meta = (res?.data?.get("meta") as? JsonObject) ?: (ptc?.get("meta") as? JsonObject)
            val children = subCalls.map { it.build() }

            return ChatItem(
                kind = Kind.Tool,
                seq = seq,
                key = "t$callId",
                text = outText,
                turn = turn,
                step = step,
                time = time,
                tool = ToolInfo(callId, name, arguments),
                toolStatus = status,
                toolResult = outText,
                toolError = isErr,
                toolErrorCode = errCode,
                toolErrorMessage = errReason,
                toolMeta = meta,
                subCalls = children,
            )
        }
    }

    private class RetryBuilder(
        val retryId: String,
        val seq: Int,
        val turn: Int,
        val step: Int,
        val time: Long,
    ) {
        var retry = 1
        var maxRetries: Int? = null
        var delayMs = 0L
        var state = "scheduled"
        var failureCode = ""
        var failureMessage = ""

        fun build(): ChatItem = ChatItem(
            kind = Kind.Retry,
            seq = seq,
            key = "retry:$retryId",
            turn = turn,
            step = step,
            time = time,
            retryInfo = RetryInfo(
                retryId = retryId,
                retry = retry,
                maxRetries = maxRetries,
                delayMs = delayMs,
                state = state,
                failureCode = failureCode,
                failureMessage = failureMessage,
            ),
        )
    }

    private class CompactionBuilder(
        val compactionId: String,
        val seq: Int,
        val time: Long,
    ) {
        var running = true
        var itemsCount = 0
        var tokens = 0
        var summary = ""
        var error = ""
        var turn = 0

        fun build(): ChatItem = ChatItem(
            kind = Kind.Compaction,
            seq = seq,
            key = "cmp:$compactionId",
            time = time,
            turn = turn,
            compactionInfo = CompactionInfo(
                compactionId = compactionId,
                running = running,
                itemsCount = itemsCount,
                tokens = tokens,
                summary = summary,
                error = error,
            ),
        )
    }

    private class DurableFold(val showSynthetic: Boolean) {
        val items = mutableListOf<Any>() // ChatItem | ToolPlaceholder | RetryBuilder | CompactionBuilder
        val messageKeys = HashSet<String>()
        // 同一 requestId 的用户消息只折叠一次：网关卡顿重连时 snapshot 窗口可能
        // 以不同 seq 重放同一条 user/message，这里的幂等集合保证 UI 上不出现双份。
        val userRpcIds = HashSet<String>()
        val tools = LinkedHashMap<String, ToolBuilder>()
        val retries = LinkedHashMap<String, RetryBuilder>()
        val compactions = LinkedHashMap<String, CompactionBuilder>()
        val unresolved = LinkedHashSet<ToolBuilder>()
        var currentTurn = 0

        fun apply(e: Event) {
            val data = e.data
            when (e.type) {
                "turn/start" -> {
                    currentTurn = data.int("turn") ?: (currentTurn + 1)
                }
                "user/message" -> {
                    val src = data["source"] as? JsonObject
                    val kind = jstr(src, "kind") ?: "user"
                    if (kind == "compact-checkpoint") return
                    val text = mdBlocksText(data)
                    val turn = data.int("turn") ?: currentTurn
                    if (kind != "user") {
                        val producer = producerLabelOf(src, kind)
                        val detail = text.lineSequence()
                            .map { it.trim() }
                            .firstOrNull { it.isNotBlank() && !it.startsWith("<") && !it.startsWith("{") }
                            ?.take(90) ?: ""
                        items.add(
                            ChatItem(
                                kind = Kind.Context,
                                seq = e.seq,
                                key = "c${e.seq}",
                                text = text,
                                turn = turn,
                                time = e.time,
                                contextKind = kind,
                                contextDetail = detail,
                                producerLabel = producer,
                            )
                        )
                        return
                    }
                    val imgs = mdImages(data)
                    val fls = mdFiles(data)
                    val attachments = mdAttachments(data)
                    val rpcId = jstr(src, "rpcId") ?: ""
                    // 同一 requestId 重放只保留首次出现的那条（seq 最小）。
                    // 空内容行（如被折叠的空 prompt）不登记，避免抢占后续真实行的 rpcId。
                    val hasContent = text.isNotBlank() || imgs > 0 || fls > 0
                    if (rpcId.isNotBlank() && hasContent && !userRpcIds.add(rpcId)) return
                    if (hasContent) {
                        items.add(
                            ChatItem(
                                kind = Kind.User,
                                seq = e.seq,
                                // 优先用 rpcId 作为稳定 key：重连/resync 时同一 requestId 的
                                // 用户消息在 snapshot 与增量事件里可能以不同 seq 出现，
                                // 用 rpcId 做 key 可让 mergeById/items() 稳定折叠为一行。
                                key = if (rpcId.isNotBlank()) "u:$rpcId" else "u${e.seq}",
                                text = text,
                                turn = turn,
                                time = e.time,
                                images = imgs,
                                files = fls,
                                attachments = attachments,
                                rpcId = rpcId,
                            )
                        )
                    }
                }
                "developer/message" -> {
                    val msg = data["message"] as? JsonObject ?: return
                    val src = msg["source"] as? JsonObject
                    val kind = jstr(src, "kind") ?: "developer"
                    val text = mdBlocksText(msg)
                    val producer = producerLabelOf(src, kind)
                    val detail = text.lineSequence()
                        .map { it.trim() }
                        .firstOrNull { it.isNotBlank() && !it.startsWith("<") && !it.startsWith("{") }
                        ?.take(90) ?: ""
                    items.add(
                        ChatItem(
                            kind = Kind.Context,
                            seq = e.seq,
                            key = "c${e.seq}",
                            text = text,
                            turn = currentTurn,
                            time = e.time,
                            contextKind = kind,
                            contextDetail = detail,
                            producerLabel = producer,
                        )
                    )
                }
                "assistant/message" -> {
                    val msg = data["message"] as? JsonObject
                    val text = mdBlocksText(msg)
                    val reasoning = mdReasoning(msg)
                    val imgs = mdImages(msg)
                    val imgRefs = mdImageRefs(msg)
                    val turn = data.int("turn") ?: currentTurn
                    val step = data.int("step") ?: 0
                    val rowKey = "m$turn.$step"
                    val interrupted = jbool(data, "interrupted")
                    if (reasoning.isNotBlank()) {
                        items.add(
                            ChatItem(
                                kind = Kind.Thinking,
                                seq = e.seq,
                                key = "th${e.seq}",
                                text = reasoning,
                                turn = turn,
                                step = step,
                                time = e.time,
                            )
                        )
                    }
                    if (text.isNotBlank() || imgs > 0 || interrupted) {
                        val key = if (messageKeys.add(rowKey)) rowKey else ""
                        items.add(
                            ChatItem(
                                kind = Kind.Assistant,
                                seq = e.seq,
                                key = key.ifEmpty { "a${e.seq}" },
                                text = text,
                                interrupted = interrupted,
                                turn = turn,
                                step = step,
                                time = e.time,
                                assistantImages = imgs,
                                inlineImageRefs = imgRefs,
                            )
                        )
                    }
                    val blocks = msg?.get("content") as? JsonArray ?: msg?.get("blocks") as? JsonArray ?: return
                    for (b in blocks) {
                        val bo = b as? JsonObject ?: continue
                        if (jstr(bo, "type") == "tool-call") {
                            val cid = jstr(bo, "id") ?: jstr(bo, "callId") ?: continue
                            tool(cid, jstr(bo, "name") ?: "tool", jstr(bo, "arguments") ?: "", e.seq, turn, step, e.time)
                        }
                    }
                }
                "tool/call" -> {
                    val callId = jstr(data, "callId") ?: return
                    val name = jstr(data, "name") ?: "tool"
                    val args = jstr(data, "arguments") ?: ""
                    val turn = data.int("turn") ?: currentTurn
                    val step = data.int("step") ?: 0
                    val b = tool(callId, name, args, e.seq, turn, step, e.time)
                    b.dispatched = true
                }
                "tool/result" -> {
                    val msg = data["message"] as? JsonObject ?: return
                    val src = msg["source"] as? JsonObject
                    val callId = jstr(msg, "toolCallId") ?: jstr(src, "callId") ?: return
                    val turn = data.int("turn") ?: currentTurn
                    val step = data.int("step") ?: 0
                    val b = tool(callId, "tool", "", e.seq, turn, step, e.time)
                    unresolved.remove(b)
                    b.result = e
                    b.dispatched = true
                }
                "tool/ptc-dispatch-start" -> {
                    val parentId = jstr(data, "parentCallId") ?: return
                    val subId = jstr(data, "subCallId") ?: return
                    val name = jstr(data, "name") ?: "tool"
                    val args = data["arguments"]?.toString() ?: ""
                    val parent = tools[parentId] ?: return
                    if (tools.containsKey(subId)) return
                    val child = ToolBuilder(subId, name, args, e.seq, parent.turn, parent.step, e.time)
                    tools[subId] = child
                    parent.subCalls.add(child)
                }
                "tool/ptc-dispatch" -> {
                    val parentId = jstr(data, "parentCallId") ?: return
                    val subId = jstr(data, "subCallId") ?: return
                    val name = jstr(data, "name") ?: "tool"
                    val args = data["arguments"]?.toString() ?: ""
                    val existing = tools[subId]
                    if (existing != null) {
                        existing.ptcResultData = data
                    } else {
                        val parent = tools[parentId] ?: return
                        val child = ToolBuilder(subId, name, args, e.seq, parent.turn, parent.step, e.time)
                        child.ptcResultData = data
                        tools[subId] = child
                        parent.subCalls.add(child)
                    }
                }
                "llm/retry" -> {
                    val retryId = jstr(data, "retryId") ?: "r${e.seq}"
                    val turn = data.int("turn") ?: currentTurn
                    val step = data.int("step") ?: 0
                    val rb = retries.getOrPut(retryId) {
                        val created = RetryBuilder(retryId, e.seq, turn, step, e.time)
                        items.add(created)
                        created
                    }
                    rb.retry = data.int("retry") ?: (rb.retry + 1)
                    rb.maxRetries = data.int("maxRetries")
                    rb.delayMs = jlong(data, "delayMs") ?: 0L
                    rb.state = "scheduled"
                    val fail = data["failure"] as? JsonObject
                    rb.failureCode = jstr(fail, "code") ?: ""
                    rb.failureMessage = jstr(fail, "message") ?: ""
                }
                "llm/retry-started" -> {
                    val retryId = jstr(data, "retryId") ?: return
                    retries[retryId]?.let { it.state = "started" }
                }
                // 上下文压缩也进聊天轨迹（与工具调用同一行式），手动 /compact 与自动压缩都要显示。
                "compaction/start" -> {
                    val cid = jstr(data, "compactionId") ?: "cmp${e.seq}"
                    val cb = compactions.getOrPut(cid) {
                        val created = CompactionBuilder(cid, e.seq, e.time)
                        items.add(created)
                        created
                    }
                    cb.running = true
                    cb.error = ""
                    data.int("turn")?.let { cb.turn = it }
                }
                "compaction/summary" -> {
                    // 真实字段：summary: ContentBlock[]、shadowedSeqs、shadowedTokenCount
                    val cid = jstr(data, "compactionId") ?: return
                    val cb = compactions[cid] ?: return
                    cb.summary = contentText(data["summary"])
                    cb.itemsCount = (data["shadowedSeqs"] as? JsonArray)?.size
                        ?: data.int("shadowedItemCount") ?: data.int("compactedCount")
                        ?: data.int("items") ?: 0
                    cb.tokens = data.int("shadowedTokenCount")
                        ?: data.int("estimatedTokens") ?: data.int("tokens") ?: 0
                }
                "compaction/end" -> {
                    val cid = jstr(data, "compactionId") ?: return
                    compactions[cid]?.let {
                        it.running = false
                        it.error = jstr(data, "error") ?: ""
                    }
                }
                // 工具结果剪枝也是一种压缩：保留阴影区间信息，卡片只提示不含摘要
                "compaction/prune" -> {
                    val cid = "prune${e.seq}"
                    val cb = CompactionBuilder(cid, e.seq, e.time)
                    cb.running = false
                    cb.itemsCount = (data["shadowedSeqs"] as? JsonArray)?.size ?: 0
                    cb.tokens = data.int("shadowedTokenCount") ?: 0
                    items.add(cb)
                    compactions[cid] = cb
                }
                "turn/end" -> {
                    for (b in unresolved) b.turnEnded = true
                    unresolved.clear()
                    // 结束同一 turn 里仍在 scheduled 的重试
                    val turn = data.int("turn") ?: currentTurn
                    for (r in retries.values) {
                        if (r.turn == turn && r.state == "scheduled") r.state = "cancelled"
                    }
                    val reason = data["reason"] as? JsonObject
                    val kind = jstr(reason, "kind") ?: "completed"
                    val notice = when (kind) {
                        "completed" -> null
                        "aborted" -> {
                            val inner = reason?.get("reason") as? JsonObject
                            if (jstr(inner, "kind") == "hook" && jstr(inner, "reason") == "deepseek-account/signed-out") {
                                ChatItem(Kind.Notice, e.seq, "n${e.seq}", text = "任务已因退出 DeepSeek 登录而停止。", turn = turn, time = e.time)
                            } else {
                                ChatItem(Kind.Notice, e.seq, "n${e.seq}", text = "已停止", turn = turn, time = e.time)
                            }
                        }
                        "error" -> {
                            val err = reason?.get("error") as? JsonObject
                            val code = jstr(err, "code") ?: ""
                            val msg = when (code) {
                                "AUTH" -> "API 密钥无效"
                                "QUOTA", "ACCOUNT_QUOTA" -> "当前请求的额度已用尽"
                                "ACCOUNT_SIGN_IN_REQUIRED" -> "请先登录 DeepSeek，并确认请求地址支持账号认证。"
                                "ACCOUNT_SIGNED_OUT" -> "任务已因退出 DeepSeek 登录而停止。"
                                else -> jstr(err, "message") ?: err?.toString() ?: "未知错误"
                            }
                            val text = if (code.isNotBlank() && code != "AUTH") "$msg（$code）" else msg
                            ChatItem(Kind.Notice, e.seq, "n${e.seq}", text = "本轮运行失败：$text", turn = turn, time = e.time)
                        }
                        "max-tokens" -> ChatItem(
                            Kind.Notice, e.seq, "n${e.seq}",
                            text = "已达到输出 token 上限：回答被截断，发送“继续”可让模型接着输出。",
                            turn = turn, time = e.time,
                        )
                        "blocked" -> ChatItem(Kind.Notice, e.seq, "n${e.seq}", text = "本轮被阻塞", turn = turn, time = e.time)
                        "interrupted" -> ChatItem(
                            Kind.Notice, e.seq, "n${e.seq}",
                            text = "任务已中断（DSH 进程在本轮完成前退出，未完成的工具调用结果未知）",
                            turn = turn, time = e.time,
                        )
                        else -> null
                    }
                    if (notice != null) items.add(notice)
                }
            }
        }

        private fun producerLabelOf(src: JsonObject?, kind: String): String {
            if (src == null) return kind
            return when (kind) {
                "session-reference" -> {
                    val refs = src["references"] as? JsonArray
                    refs?.mapNotNull { jstr(it as? JsonObject, "label") }?.distinct()?.joinToString(", ")
                        ?.takeIf { it.isNotBlank() } ?: kind
                }
                "agent-instructions" -> {
                    val changes = src["changes"] as? JsonArray
                    changes?.mapNotNull { jstr(it as? JsonObject, "path") }?.distinct()?.joinToString(", ")
                        ?.takeIf { it.isNotBlank() } ?: kind
                }
                "skill-invocation" -> jstr(src, "name") ?: kind
                else -> kind
            }
        }

        private fun tool(
            callId: String,
            name: String,
            arguments: String,
            seq: Int,
            turn: Int,
            step: Int,
            time: Long,
        ): ToolBuilder =
            tools.getOrPut(callId) {
                val b = ToolBuilder(callId, name, arguments, seq, turn, step, time)
                items.add(ToolPlaceholder(b))
                unresolved.add(b)
                b
            }.also { existing ->
                if (name != "tool" && existing.name == "tool") existing.name = name
                if (arguments.isNotBlank() && existing.arguments.isBlank()) existing.arguments = arguments
                if (turn != 0 && existing.turn == 0) existing.turn = turn
                if (step != 0 && existing.step == 0) existing.step = step
            }

        fun buildFolded(): List<ChatItem> {
            val out = mutableListOf<ChatItem>()
            for (item in items) {
                when (item) {
                    is ToolPlaceholder -> out.add(item.builder.build())
                    is RetryBuilder -> out.add(item.build())
                    is CompactionBuilder -> out.add(item.build())
                    is ChatItem -> out.add(item)
                }
            }
            return out
        }
    }

    private class ToolPlaceholder(val builder: ToolBuilder)

    /** 流式草稿：按 blockIndex 分块聚合（支持 reasoning / text / preparing tool-call）。 */
    private class Draft(val attemptId: String, val turn: Int, val step: Int) {
        val blocks = java.util.TreeMap<Int, DraftBlock>()
        var nextIndex = 0
        var streaming = true
        /**
         * 显示端已吐出的文本字符数。接收端 apply() 立刻累积完整文本（一帧不丢），
         * 但 items() 只暴露前 [displayChars] 个字符；渲染泵按显示队列的节拍推进它，
         * 于是「到达不均」被映射到「显示匀速」。Int.MAX_VALUE = 不限（非流式/已落定）。
         */
        var displayChars: Int = Int.MAX_VALUE
            set(value) { field = maxOf(0, value) }

        fun apply(chunk: StreamChunk) {
            when (chunk.type) {
                "block-start" -> blocks[chunk.blockIndex] = DraftBlock(chunk.blockType)
                "text-delta" -> (blocks.getOrPut(chunk.blockIndex) { DraftBlock("text") }).text.append(chunk.text)
                "reasoning-delta" -> (blocks.getOrPut(chunk.blockIndex) { DraftBlock("reasoning") }).text.append(chunk.text)
                "tool-call-delta" -> {
                    val b = blocks.getOrPut(chunk.blockIndex) { DraftBlock("tool-call") }
                    if (chunk.toolId.isNotBlank()) b.toolId = chunk.toolId
                    if (chunk.toolName.isNotBlank()) b.toolName = chunk.toolName
                    b.text.append(chunk.argumentsDelta)
                }
                "block-end" -> {
                    val b = blocks.getOrPut(chunk.blockIndex) { DraftBlock(chunk.blockType.ifBlank { "text" }) }
                    if (chunk.toolId.isNotBlank()) b.toolId = chunk.toolId
                    if (chunk.toolName.isNotBlank()) b.toolName = chunk.toolName
                    if (chunk.text.isNotBlank() && b.type != "tool-call") {
                        b.text.clear()
                        b.text.append(chunk.text)
                    } else if (chunk.argumentsDelta.isNotBlank() && b.type == "tool-call") {
                        b.text.clear()
                        b.text.append(chunk.argumentsDelta)
                    }
                }
            }
        }

        fun items(): List<ChatItem> {
            val text = StringBuilder()
            val reasoning = StringBuilder()
            val toolBlocks = mutableListOf<DraftBlock>()
            for (b in blocks.values) {
                when (b.type) {
                    "text" -> {
                        // 只在「流式 + 设置了显示上限」时限流；reasoning / tool-call 不在这里。
                        if (streaming && displayChars != Int.MAX_VALUE) {
                            text.append(b.text, 0, minOf(displayChars, b.text.length))
                        } else {
                            text.append(b.text)
                        }
                    }
                    "reasoning" -> reasoning.append(b.text)
                    "tool-call" -> if (b.toolName.isNotBlank()) toolBlocks.add(b)
                }
            }
            val out = mutableListOf<ChatItem>()
            val cleanReasoning = reasoningText(reasoning.toString())
            if (cleanReasoning.isNotBlank()) {
                out.add(
                    ChatItem(
                        kind = Kind.Thinking,
                        seq = -1,
                        key = "r:$attemptId",
                        text = cleanReasoning,
                        streaming = streaming,
                        turn = turn,
                        step = step,
                    )
                )
            }
            if (text.isNotBlank()) {
                out.add(
                    ChatItem(
                        kind = Kind.Assistant,
                        seq = -1,
                        key = "d:$attemptId",
                        text = text.toString(),
                        streaming = streaming,
                        turn = turn,
                        step = step,
                    )
                )
            }
            for ((idx, tb) in toolBlocks.withIndex()) {
                val cid = tb.toolId.ifBlank { "$attemptId:tc$idx" }
                out.add(
                    ChatItem(
                        kind = Kind.Tool,
                        seq = -1,
                        key = "dt:$cid",
                        turn = turn,
                        step = step,
                        tool = ToolInfo(cid, tb.toolName, tb.text.toString()),
                        toolStatus = ToolStatus.STREAMING,
                    )
                )
            }
            return out
        }
    }

    private class DraftBlock(val type: String) {
        val text = StringBuilder()
        var toolId = ""
        var toolName = ""
    }

    private fun JsonObject?.str(key: String): String? =
        this?.get(key)?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }?.takeIf { it.isNotEmpty() && it != "null" }

    private fun JsonObject?.int(key: String): Int? =
        this?.get(key)?.let { runCatching { it.jsonPrimitive.content.toIntOrNull() }.getOrNull() }

    companion object {
        /**
         * 判断一条 ChatItem 是否为可持久化/可作为缓存底座的真实服务端 durable 行。
         *
         * 排除本地乐观发送项、发送失败提示以及无真实服务端序号的临时行（`seq < 0` 或旧版本乐观项使用的
         * `seq == Int.MAX_VALUE`、`key` 以 `opt-` 开头），防止假气泡落盘后无法与真实 `user/message` 归并、
         * 永久钉死在列表底部。
         */
        fun isDurablePersistableItem(item: ChatItem): Boolean =
            !item.optimistic &&
                !item.sendFailed &&
                item.seq in 0 until Int.MAX_VALUE &&
                !item.key.startsWith("opt-")

        /** 过滤出可进入内存快照/磁盘缓存/缓存底座的真实服务端 durable 行。 */
        fun filterPersistableItems(items: List<ChatItem>): List<ChatItem> =
            items.filter(::isDurablePersistableItem)

        /**
         * 剥离模型推理块前导的 `<signature>...</signature>`（对齐 DSH `reasoning-text.ts`）。
         * 流式阶段若 `<signature>` 尚未闭合，返回空串以免把签名原样闪到 UI 上。
         */
        fun reasoningText(raw: String): String {
            if (raw.isEmpty() || raw[0] != '<') return raw
            val opening = "<signature>"
            if (opening.startsWith(raw)) return ""
            if (!raw.startsWith(opening)) return raw
            val end = raw.indexOf("</signature>", 11)
            if (end == -1) return ""
            var start = end + 12
            while (start < raw.length && (raw[start] == '\n' || raw[start] == '\r')) start++
            return raw.substring(start)
        }

        /** 从 follow 流的 item JSON 解析出 Event（宽松）。 */
        fun parseEvent(seq: Int, type: String, time: Long, data: JsonObject) = Event(seq, type, time, data)

        /** 从 assistant-stream frame 解析 StreamChunk。 */
        fun parseChunk(frame: JsonObject): StreamChunk {
            val chunk = frame["chunk"] as? JsonObject
            val block = chunk?.get("block") as? JsonObject
            val chunkType = chunk.str("type") ?: frame.str("type") ?: ""
            return StreamChunk(
                type = chunkType,
                seqIndex = frame.int("index") ?: 0,
                blockIndex = chunk.int("index") ?: 0,
                text = chunk.str("text") ?: block.str("text") ?: "",
                blockType = chunk.str("blockType") ?: block.str("type") ?: "",
                toolId = chunk.str("id") ?: block.str("id") ?: "",
                toolName = chunk.str("name") ?: block.str("name") ?: "",
                argumentsDelta = chunk.str("argumentsDelta") ?: block.str("arguments") ?: "",
            )
        }

        private fun JsonObject?.str(key: String): String? =
            this?.get(key)?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }

        private fun JsonObject?.int(key: String): Int? =
            this?.get(key)?.let { runCatching { it.jsonPrimitive.content.toIntOrNull() }.getOrNull() }
    }
}
