package com.dsh.remote.ui.screens.chat

import androidx.compose.runtime.Immutable
import com.dsh.remote.gateway.ChatTranscript
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import java.util.Locale

/**
 * TrajectoryModel — 对齐 DSH 官方 `@deepseek-ai/dsh-client-ui-trajectory` 的轨迹账本模型。
 *
 * 将会话实时/历史事件流（`ChatTranscript.Event`）与折叠项（`ChatTranscript.ChatItem`）
 * 聚合为按轮次（Turn）分组的操作记录：
 * - `USER` / `CONTEXT` / `SYSTEM`（输入与系统上下文注入）
 * - `MODEL`（模型推理、输出与 Token 用量）
 * - `TOOL` / `SUBTOOL`（工具调用与 `run_code` PTC 嵌套子调用及精确耗时）
 * - `COMPACTED`（上下文压缩过程与摘要）
 */
object TrajectoryModel {

    enum class RecordKind {
        SYSTEM,
        USER,
        CONTEXT,
        COMPACTED,
        MODEL,
        TOOL,
        SUBTOOL,
    }

    enum class RecordFilter {
        ALL,
        INPUT,
        MODEL,
        TOOL,
        ERROR,
        COMPACT,
    }

    @Immutable
    data class Record(
        val id: String,
        val index: Int,
        val seq: Int,
        val turn: Int?,
        val step: Int,
        val kind: RecordKind,
        val title: String,
        val summary: String,
        val status: String,
        val startedAtMs: Long,
        val durationMs: Long?,
        val inputTokens: Int?,
        val cacheReadTokens: Int?,
        val cacheWriteTokens: Int?,
        val outputTokens: Int?,
        val thinkTokens: Int?,
        val inputDetail: String,
        val thinkingDetail: String,
        val outputDetail: String,
        val toolName: String = "",
        val callId: String = "",
        val parentCallId: String = "",
        val errorMessage: String = "",
        val rawJson: String = "",
        val rawEventData: JsonObject? = null,
    ) {
        val isError: Boolean = errorMessage.isNotBlank() ||
            status.equals("error", ignoreCase = true) ||
            status.equals("failed", ignoreCase = true) ||
            status.equals("denied", ignoreCase = true)

        val isRunning: Boolean = status == "running" || status == "streaming"

        val durationLabel: String = formatDuration(durationMs)

        val compactTokenLabel: String? = (outputTokens ?: inputTokens)
            ?.takeIf { it > 0 }
            ?.let { "${formatCompactTokens(it)}t" }

        val isInputCategory: Boolean
            get() = kind == RecordKind.USER || kind == RecordKind.CONTEXT || kind == RecordKind.SYSTEM

        val isModelCategory: Boolean
            get() = kind == RecordKind.MODEL

        val isToolCategory: Boolean
            get() = kind == RecordKind.TOOL || kind == RecordKind.SUBTOOL

        val isCompactCategory: Boolean
            get() = kind == RecordKind.COMPACTED

        /** 仅在用户主动查看「原始 JSON」时按需序列化，避免列表构建阶段大量字符串分配与 GC 卡顿。 */
        fun resolveRawJson(): String = rawJson.ifBlank { rawEventData?.toString().orEmpty() }

        fun matchesFilter(filter: RecordFilter): Boolean = when (filter) {
            RecordFilter.ALL -> true
            RecordFilter.INPUT -> isInputCategory
            RecordFilter.MODEL -> isModelCategory
            RecordFilter.TOOL -> isToolCategory
            RecordFilter.ERROR -> isError
            RecordFilter.COMPACT -> isCompactCategory
        }

        fun matchesQuery(query: String): Boolean {
            val q = query.trim()
            if (q.isEmpty()) return true
            val bare = q.removePrefix("#")
            if (bare.isNotEmpty() && bare == index.toString()) return true
            return "#$index".contains(q, ignoreCase = true) ||
                title.contains(q, ignoreCase = true) ||
                summary.contains(q, ignoreCase = true) ||
                toolName.contains(q, ignoreCase = true) ||
                callId.contains(q, ignoreCase = true) ||
                status.contains(q, ignoreCase = true) ||
                errorMessage.contains(q, ignoreCase = true) ||
                inputDetail.contains(q, ignoreCase = true) ||
                thinkingDetail.contains(q, ignoreCase = true) ||
                outputDetail.contains(q, ignoreCase = true)
        }
    }

    @Immutable
    data class TurnGroup(
        val turn: Int?,
        val title: String,
        val records: List<Record>,
        val durationMs: Long,
        val callCount: Int,
        val subCallCount: Int,
        val errorCount: Int,
        val inputTokens: Int,
        val outputTokens: Int,
        val thinkTokens: Int,
    ) {
        val hasRunning: Boolean = records.any { it.isRunning }
        val durationLabel: String = if (durationMs > 0L) formatDuration(durationMs) else ""
    }

    @Immutable
    data class Ledger(
        val turns: List<TurnGroup>,
        val records: List<Record>,
        val totalDurationMs: Long,
        val callCount: Int,
        val subCallCount: Int,
        val errorCount: Int,
    )

    fun build(
        events: List<ChatTranscript.Event>,
        items: List<ChatTranscript.ChatItem>,
    ): Ledger {
        val rawRecords = if (events.isNotEmpty()) buildFromEvents(events) else buildFromItems(items)
        val indexed = rawRecords.mapIndexed { idx, rec -> rec.copy(index = idx + 1) }

        val grouped = LinkedHashMap<Int?, MutableList<Record>>()
        for (rec in indexed) {
            grouped.getOrPut(rec.turn) { mutableListOf() }.add(rec)
        }

        val turnGroups = grouped.entries.map { (turnNo, recs) ->
            val calls = recs.count { it.kind == RecordKind.TOOL }
            val subCalls = recs.count { it.kind == RecordKind.SUBTOOL }
            val errors = recs.count { it.isError }
            val inTok = recs.sumOf { it.inputTokens ?: 0 }
            val outTok = recs.sumOf { it.outputTokens ?: 0 }
            val thinkTok = recs.sumOf { it.thinkTokens ?: 0 }
            val minStart = recs.mapNotNull { it.startedAtMs.takeIf { ts -> ts > 0L } }.minOrNull()
            val maxEnd = recs.mapNotNull { r ->
                if (r.startedAtMs > 0L) r.startedAtMs + (r.durationMs ?: 0L) else null
            }.maxOrNull()
            val spanDuration = if (minStart != null && maxEnd != null && maxEnd > minStart) {
                maxEnd - minStart
            } else {
                recs.sumOf { it.durationMs ?: 0L }
            }
            val label = when {
                turnNo != null && turnNo > 0 -> "第 $turnNo 轮"
                else -> "会话上下文"
            }
            TurnGroup(
                turn = turnNo,
                title = label,
                records = recs,
                durationMs = spanDuration,
                callCount = calls,
                subCallCount = subCalls,
                errorCount = errors,
                inputTokens = inTok,
                outputTokens = outTok,
                thinkTokens = thinkTok,
            )
        }

        val totalCalls = indexed.count { it.kind == RecordKind.TOOL }
        val totalSubCalls = indexed.count { it.kind == RecordKind.SUBTOOL }
        val totalErrors = indexed.count { it.isError }
        val totalDuration = turnGroups.sumOf { it.durationMs }

        return Ledger(
            turns = turnGroups,
            records = indexed,
            totalDurationMs = totalDuration,
            callCount = totalCalls,
            subCallCount = totalSubCalls,
            errorCount = totalErrors,
        )
    }

    private data class MutableToolRecord(
        val id: String,
        val seq: Int,
        val turn: Int?,
        val step: Int,
        val kind: RecordKind,
        var title: String,
        var toolName: String,
        val callId: String,
        val parentCallId: String,
        var arguments: String,
        val startedAtMs: Long,
        var endedAtMs: Long? = null,
        var status: String = "running",
        var outputDetail: String = "",
        var errorMessage: String = "",
        var rawEventData: JsonObject? = null,
    ) {
        fun toRecord(): Record {
            val dur = endedAtMs?.let { end -> (end - startedAtMs).coerceAtLeast(0L) }
            val summaryText = when {
                errorMessage.isNotBlank() -> firstNonBlankLine(errorMessage)
                outputDetail.isNotBlank() -> firstNonBlankLine(outputDetail)
                arguments.isNotBlank() -> firstNonBlankLine(arguments)
                else -> status
            }
            return Record(
                id = id,
                index = 0,
                seq = seq,
                turn = turn,
                step = step,
                kind = kind,
                title = title,
                summary = summaryText,
                status = status,
                startedAtMs = startedAtMs,
                durationMs = dur,
                inputTokens = null,
                cacheReadTokens = null,
                cacheWriteTokens = null,
                outputTokens = null,
                thinkTokens = null,
                inputDetail = arguments,
                thinkingDetail = "",
                outputDetail = outputDetail,
                toolName = toolName,
                callId = callId,
                parentCallId = parentCallId,
                errorMessage = errorMessage,
                rawEventData = rawEventData,
            )
        }
    }

    private data class MutableCompactionRecord(
        val id: String,
        val seq: Int,
        val turn: Int?,
        val startedAtMs: Long,
        var endedAtMs: Long? = null,
        var status: String = "running",
        var summary: String = "",
        var compactedCount: Int = 0,
        var tokens: Int = 0,
        var rawEventData: JsonObject? = null,
    ) {
        fun toRecord(): Record {
            val dur = endedAtMs?.let { (it - startedAtMs).coerceAtLeast(0L) }
            val headline = buildString {
                if (compactedCount > 0) append("压缩 $compactedCount 条")
                if (tokens > 0) {
                    if (isNotEmpty()) append(" · ")
                    append("${formatCompactTokens(tokens)} tok")
                }
                if (isEmpty()) append("上下文压缩")
            }
            return Record(
                id = id,
                index = 0,
                seq = seq,
                turn = turn,
                step = 0,
                kind = RecordKind.COMPACTED,
                title = "上下文压缩",
                summary = headline,
                status = status,
                startedAtMs = startedAtMs,
                durationMs = dur,
                inputTokens = tokens.takeIf { it > 0 },
                cacheReadTokens = null,
                cacheWriteTokens = null,
                outputTokens = null,
                thinkTokens = null,
                inputDetail = headline,
                thinkingDetail = "",
                outputDetail = summary,
                rawEventData = rawEventData,
            )
        }
    }

    private sealed interface TimelineSlot {
        data class Fixed(val record: Record) : TimelineSlot
        data class ToolSlot(val tool: MutableToolRecord) : TimelineSlot
        data class CompactionSlot(val cmp: MutableCompactionRecord) : TimelineSlot
    }

    private fun buildFromEvents(events: List<ChatTranscript.Event>): List<Record> {
        val slots = mutableListOf<TimelineSlot>()
        val toolMap = LinkedHashMap<String, MutableToolRecord>()
        val compactionMap = LinkedHashMap<String, MutableCompactionRecord>()
        val turnStartTimes = HashMap<Int, Long>()
        val stepStartTimes = HashMap<Pair<Int?, Int>, Long>()
        var currentTurn: Int? = null
        var lastEventTime = 0L

        fun resolveTurn(data: JsonObject): Int? =
            (jint(data, "turn")?.takeIf { it > 0 }) ?: currentTurn

        for (e in events) {
            val data = e.data
            when (e.type) {
                "turn/start" -> {
                    val t = jint(data, "turn") ?: ((currentTurn ?: 0) + 1)
                    currentTurn = t
                    turnStartTimes[t] = e.time
                    lastEventTime = e.time
                }
                "step/start" -> {
                    val t = resolveTurn(data)
                    val s = jint(data, "step") ?: 0
                    if (s > 0) stepStartTimes[t to s] = e.time
                    lastEventTime = e.time
                }
                "user/message" -> {
                    val src = data["source"] as? JsonObject
                    val srcKind = jstr(src, "kind") ?: "user"
                    if (srcKind == "compact-checkpoint") continue
                    val turn = resolveTurn(data)
                    val text = extractBlocksText(data)
                    val isRealUser = srcKind == "user"
                    val kind = if (isRealUser) RecordKind.USER else RecordKind.CONTEXT
                    val title = if (isRealUser) {
                        "用户输入"
                    } else {
                        val producer = jstr(src, "producer") ?: srcKind
                        "上下文 · $producer"
                    }
                    val firstLine = firstNonBlankLine(text)
                    slots += TimelineSlot.Fixed(
                        Record(
                            id = "e#${e.seq}",
                            index = 0,
                            seq = e.seq,
                            turn = turn,
                            step = jint(data, "step") ?: 0,
                            kind = kind,
                            title = title,
                            summary = firstLine,
                            status = "completed",
                            startedAtMs = e.time,
                            durationMs = null,
                            inputTokens = null,
                            cacheReadTokens = null,
                            cacheWriteTokens = null,
                            outputTokens = null,
                            thinkTokens = null,
                            inputDetail = text,
                            thinkingDetail = "",
                            outputDetail = "",
                            rawEventData = data,
                        ),
                    )
                    lastEventTime = e.time
                }
                "developer/message" -> {
                    val msg = data["message"] as? JsonObject ?: data
                    val src = msg["source"] as? JsonObject
                    val srcKind = jstr(src, "kind") ?: "developer"
                    val text = extractBlocksText(msg)
                    val firstLine = firstNonBlankLine(text)
                    slots += TimelineSlot.Fixed(
                        Record(
                            id = "e#${e.seq}",
                            index = 0,
                            seq = e.seq,
                            turn = resolveTurn(data),
                            step = jint(data, "step") ?: 0,
                            kind = RecordKind.CONTEXT,
                            title = "开发者注入 · $srcKind",
                            summary = firstLine,
                            status = "completed",
                            startedAtMs = e.time,
                            durationMs = null,
                            inputTokens = null,
                            cacheReadTokens = null,
                            cacheWriteTokens = null,
                            outputTokens = null,
                            thinkTokens = null,
                            inputDetail = text,
                            thinkingDetail = "",
                            outputDetail = "",
                            rawEventData = data,
                        ),
                    )
                    lastEventTime = e.time
                }
                "assistant/message" -> {
                    val msg = data["message"] as? JsonObject ?: continue
                    val turn = resolveTurn(data)
                    val step = jint(data, "step") ?: 0
                    val text = extractBlocksText(msg)
                    val reasoning = extractReasoningText(msg)
                    val usage = (msg["usage"] as? JsonObject) ?: (data["usage"] as? JsonObject)
                    val inTok = extractInt(usage, "inputTokens", "input", "promptTokens")
                    val cacheRead = extractInt(usage, "cacheReadTokens", "cacheRead", "cachedInputTokens")
                    val cacheWrite = extractInt(usage, "cacheWriteTokens", "cacheWrite")
                    val outTok = extractInt(usage, "outputTokens", "output", "completionTokens")
                    val thinkTok = extractInt(usage, "thinkTokens", "reasoningTokens", "thinking")
                    val stepDuration = extractLong(data, "durationMs")
                        ?: extractLong(msg, "durationMs")
                        ?: stepStartTimes[turn to step]?.let { st -> (e.time - st).coerceAtLeast(0L) }
                        ?: if (lastEventTime > 0L && e.time >= lastEventTime) e.time - lastEventTime else null
                    val toolBlocks = extractToolCallNames(msg)
                    val summary = when {
                        text.isNotBlank() -> firstNonBlankLine(text)
                        toolBlocks.isNotEmpty() -> "发起工具调用：${toolBlocks.joinToString(", ")}".take(96)
                        reasoning.isNotBlank() -> "思考：${firstNonBlankLine(reasoning)}".take(96)
                        else -> "模型响应"
                    }
                    val status = if (jbool(data, "interrupted")) "interrupted" else "completed"
                    slots += TimelineSlot.Fixed(
                        Record(
                            id = "m#${e.seq}",
                            index = 0,
                            seq = e.seq,
                            turn = turn,
                            step = step,
                            kind = RecordKind.MODEL,
                            title = if (step > 0) "模型 · 第 $step 步" else "模型响应",
                            summary = summary,
                            status = status,
                            startedAtMs = e.time,
                            durationMs = stepDuration,
                            inputTokens = inTok,
                            cacheReadTokens = cacheRead,
                            cacheWriteTokens = cacheWrite,
                            outputTokens = outTok,
                            thinkTokens = thinkTok,
                            inputDetail = "",
                            thinkingDetail = reasoning,
                            outputDetail = text,
                            rawEventData = data,
                        ),
                    )
                    lastEventTime = e.time
                }
                "tool/call" -> {
                    val callId = jstr(data, "callId") ?: "call_${e.seq}"
                    val name = jstr(data, "name") ?: "tool"
                    val args = jstr(data, "arguments") ?: (data["arguments"]?.toString() ?: "")
                    val turn = resolveTurn(data)
                    val step = jint(data, "step") ?: 0
                    val rec = toolMap.getOrPut(callId) {
                        val created = MutableToolRecord(
                            id = "tc#$callId",
                            seq = e.seq,
                            turn = turn,
                            step = step,
                            kind = RecordKind.TOOL,
                            title = name,
                            toolName = name,
                            callId = callId,
                            parentCallId = "",
                            arguments = args,
                            startedAtMs = e.time,
                            rawEventData = data,
                        )
                        slots += TimelineSlot.ToolSlot(created)
                        created
                    }
                    if (args.isNotBlank()) rec.arguments = args
                    if (name.isNotBlank()) {
                        rec.toolName = name
                        rec.title = name
                    }
                    lastEventTime = e.time
                }
                "tool/result" -> {
                    val msg = data["message"] as? JsonObject
                    val src = msg?.get("source") as? JsonObject
                    val callId = jstr(msg, "toolCallId") ?: jstr(src, "callId") ?: continue
                    val rec = toolMap.getOrPut(callId) {
                        val turn = resolveTurn(data)
                        val step = jint(data, "step") ?: 0
                        val name = jstr(msg, "toolName") ?: "tool"
                        val created = MutableToolRecord(
                            id = "tc#$callId",
                            seq = e.seq,
                            turn = turn,
                            step = step,
                            kind = RecordKind.TOOL,
                            title = name,
                            toolName = name,
                            callId = callId,
                            parentCallId = "",
                            arguments = "",
                            startedAtMs = e.time,
                            rawEventData = data,
                        )
                        slots += TimelineSlot.ToolSlot(created)
                        created
                    }
                    val errObj = data["error"] as? JsonObject
                    val isErr = jbool(msg, "isError") || (jint(data, "isError") == 1) || errObj != null
                    val errMsg = jstr(errObj, "message") ?: jstr(errObj, "reason") ?: jstr(errObj, "code") ?: ""
                    val outText = extractBlocksText(msg)
                    rec.endedAtMs = e.time
                    rec.outputDetail = outText
                    rec.errorMessage = errMsg
                    rec.status = when {
                        jstr(errObj, "code") == "AUTO_REVIEW_DENIED" -> "denied"
                        jstr(errObj, "code") == "interrupted" -> "cancelled"
                        isErr -> "failed"
                        else -> "succeeded"
                    }
                    rec.rawEventData = data
                    lastEventTime = e.time
                }
                "tool/ptc-dispatch-start" -> {
                    val parentId = jstr(data, "parentCallId") ?: continue
                    val subId = jstr(data, "subCallId") ?: continue
                    val name = jstr(data, "name") ?: "subtool"
                    val args = jstr(data, "arguments") ?: (data["arguments"]?.toString() ?: "")
                    val parent = toolMap[parentId]
                    val rec = toolMap.getOrPut(subId) {
                        val created = MutableToolRecord(
                            id = "sub#$subId",
                            seq = e.seq,
                            turn = parent?.turn ?: currentTurn,
                            step = parent?.step ?: 0,
                            kind = RecordKind.SUBTOOL,
                            title = name,
                            toolName = name,
                            callId = subId,
                            parentCallId = parentId,
                            arguments = args,
                            startedAtMs = e.time,
                            rawEventData = data,
                        )
                        slots += TimelineSlot.ToolSlot(created)
                        created
                    }
                    if (args.isNotBlank()) rec.arguments = args
                    lastEventTime = e.time
                }
                "tool/ptc-dispatch" -> {
                    val parentId = jstr(data, "parentCallId") ?: continue
                    val subId = jstr(data, "subCallId") ?: continue
                    val name = jstr(data, "name") ?: "subtool"
                    val args = jstr(data, "arguments") ?: (data["arguments"]?.toString() ?: "")
                    val parent = toolMap[parentId]
                    val rec = toolMap.getOrPut(subId) {
                        val created = MutableToolRecord(
                            id = "sub#$subId",
                            seq = e.seq,
                            turn = parent?.turn ?: currentTurn,
                            step = parent?.step ?: 0,
                            kind = RecordKind.SUBTOOL,
                            title = name,
                            toolName = name,
                            callId = subId,
                            parentCallId = parentId,
                            arguments = args,
                            startedAtMs = e.time,
                            rawEventData = data,
                        )
                        slots += TimelineSlot.ToolSlot(created)
                        created
                    }
                    val errObj = data["error"] as? JsonObject
                    val isErr = jbool(data, "isError") || errObj != null
                    rec.endedAtMs = e.time
                    rec.outputDetail = extractBlocksText(data)
                    rec.errorMessage = jstr(errObj, "message") ?: jstr(errObj, "code") ?: ""
                    rec.status = if (isErr) "failed" else "succeeded"
                    rec.rawEventData = data
                    lastEventTime = e.time
                }
                "compaction/start" -> {
                    val cid = jstr(data, "compactionId") ?: "cmp_${e.seq}"
                    if (jstr(data, "sourceCommandId") != null) continue
                    val created = MutableCompactionRecord(
                        id = "cmp#$cid",
                        seq = e.seq,
                        turn = currentTurn,
                        startedAtMs = e.time,
                        rawEventData = data,
                    )
                    compactionMap[cid] = created
                    slots += TimelineSlot.CompactionSlot(created)
                    lastEventTime = e.time
                }
                "compaction/summary" -> {
                    val cid = jstr(data, "compactionId") ?: continue
                    val cmp = compactionMap[cid] ?: continue
                    cmp.summary = jstr(data, "summary") ?: ""
                    cmp.compactedCount = jint(data, "compactedCount") ?: jint(data, "items") ?: 0
                    cmp.tokens = jint(data, "estimatedTokens") ?: jint(data, "tokens") ?: 0
                    cmp.rawEventData = data
                }
                "compaction/end" -> {
                    val cid = jstr(data, "compactionId") ?: continue
                    val cmp = compactionMap[cid] ?: continue
                    cmp.endedAtMs = e.time
                    cmp.status = "completed"
                }
                "turn/end" -> {
                    val turn = resolveTurn(data)
                    for (t in toolMap.values) {
                        if (t.turn == turn && t.status == "running") {
                            t.status = "cancelled"
                            t.endedAtMs = e.time
                        }
                    }
                    val reason = data["reason"] as? JsonObject
                    val rKind = jstr(reason, "kind")
                    if (rKind == "error") {
                        val err = reason?.get("error") as? JsonObject
                        val errMsg = jstr(err, "message") ?: jstr(err, "code") ?: "运行失败"
                        slots += TimelineSlot.Fixed(
                            Record(
                                id = "te#${e.seq}",
                                index = 0,
                                seq = e.seq,
                                turn = turn,
                                step = 0,
                                kind = RecordKind.SYSTEM,
                                title = "轮次异常结束",
                                summary = errMsg.take(96),
                                status = "error",
                                startedAtMs = e.time,
                                durationMs = turn?.let { turnStartTimes[it] }?.let { (e.time - it).coerceAtLeast(0L) },
                                inputTokens = null,
                                cacheReadTokens = null,
                                cacheWriteTokens = null,
                                outputTokens = null,
                                thinkTokens = null,
                                inputDetail = "",
                                thinkingDetail = "",
                                outputDetail = "",
                                errorMessage = errMsg,
                                rawEventData = data,
                            ),
                        )
                    }
                    lastEventTime = e.time
                }
            }
        }

        return slots.map { slot ->
            when (slot) {
                is TimelineSlot.Fixed -> slot.record
                is TimelineSlot.ToolSlot -> slot.tool.toRecord()
                is TimelineSlot.CompactionSlot -> slot.cmp.toRecord()
            }
        }
    }

    private fun buildFromItems(items: List<ChatTranscript.ChatItem>): List<Record> {
        val out = mutableListOf<Record>()
        fun appendItem(item: ChatTranscript.ChatItem, parentId: String = "") {
            val turn = item.turn.takeIf { it > 0 }
            when (item.kind) {
                ChatTranscript.Kind.User -> {
                    out += Record(
                        id = item.key.ifBlank { "u#${item.seq}" },
                        index = 0,
                        seq = item.seq,
                        turn = turn,
                        step = item.step,
                        kind = RecordKind.USER,
                        title = "用户输入",
                        summary = item.text.lineSequence().firstOrNull().orEmpty().take(96),
                        status = "completed",
                        startedAtMs = item.time,
                        durationMs = null,
                        inputTokens = null,
                        cacheReadTokens = null,
                        cacheWriteTokens = null,
                        outputTokens = null,
                        thinkTokens = null,
                        inputDetail = item.text,
                        thinkingDetail = "",
                        outputDetail = "",
                    )
                }
                ChatTranscript.Kind.Context -> {
                    out += Record(
                        id = item.key.ifBlank { "c#${item.seq}" },
                        index = 0,
                        seq = item.seq,
                        turn = turn,
                        step = item.step,
                        kind = RecordKind.CONTEXT,
                        title = item.producerLabel.ifBlank { item.contextKind.ifBlank { "上下文注入" } },
                        summary = item.contextDetail.ifBlank { item.text.lineSequence().firstOrNull().orEmpty() }.take(96),
                        status = "completed",
                        startedAtMs = item.time,
                        durationMs = null,
                        inputTokens = null,
                        cacheReadTokens = null,
                        cacheWriteTokens = null,
                        outputTokens = null,
                        thinkTokens = null,
                        inputDetail = item.text,
                        thinkingDetail = "",
                        outputDetail = "",
                    )
                }
                ChatTranscript.Kind.Thinking, ChatTranscript.Kind.Assistant -> {
                    out += Record(
                        id = item.key.ifBlank { "a#${item.seq}" },
                        index = 0,
                        seq = item.seq,
                        turn = turn,
                        step = item.step,
                        kind = RecordKind.MODEL,
                        title = if (item.kind == ChatTranscript.Kind.Thinking) "模型思考" else "模型输出",
                        summary = item.text.lineSequence().firstOrNull().orEmpty().take(96),
                        status = if (item.interrupted) "interrupted" else "completed",
                        startedAtMs = item.time,
                        durationMs = null,
                        inputTokens = null,
                        cacheReadTokens = null,
                        cacheWriteTokens = null,
                        outputTokens = null,
                        thinkTokens = null,
                        inputDetail = "",
                        thinkingDetail = if (item.kind == ChatTranscript.Kind.Thinking) item.text else item.reasoning,
                        outputDetail = if (item.kind == ChatTranscript.Kind.Assistant) item.text else "",
                    )
                }
                ChatTranscript.Kind.Tool -> {
                    val toolName = item.tool?.name ?: "tool"
                    val cid = item.tool?.callId ?: ""
                    val kind = if (parentId.isNotEmpty()) RecordKind.SUBTOOL else RecordKind.TOOL
                    val statusStr = when (item.toolStatus) {
                        ChatTranscript.ToolStatus.FAILED -> "failed"
                        ChatTranscript.ToolStatus.DENIED -> "denied"
                        ChatTranscript.ToolStatus.CANCELLED -> "cancelled"
                        ChatTranscript.ToolStatus.RUNNING, ChatTranscript.ToolStatus.STREAMING,
                        ChatTranscript.ToolStatus.AWAITING_APPROVAL -> "running"
                        ChatTranscript.ToolStatus.SUCCEEDED -> "succeeded"
                    }
                    out += Record(
                        id = item.key.ifBlank { "t#${item.seq}#$cid" },
                        index = 0,
                        seq = item.seq,
                        turn = turn,
                        step = item.step,
                        kind = kind,
                        title = toolName,
                        summary = item.toolErrorMessage.ifBlank {
                            item.toolResult.ifBlank { item.tool?.arguments.orEmpty() }
                        }.lineSequence().firstOrNull().orEmpty().take(96),
                        status = statusStr,
                        startedAtMs = item.time,
                        durationMs = extractLong(item.toolMeta, "durationMs"),
                        inputTokens = null,
                        cacheReadTokens = null,
                        cacheWriteTokens = null,
                        outputTokens = null,
                        thinkTokens = null,
                        inputDetail = item.tool?.arguments.orEmpty(),
                        thinkingDetail = "",
                        outputDetail = item.toolResult,
                        toolName = toolName,
                        callId = cid,
                        parentCallId = parentId,
                        errorMessage = item.toolErrorMessage,
                        rawEventData = item.toolMeta,
                    )
                    for (sub in item.subCalls) {
                        appendItem(sub, parentId = cid)
                    }
                }
                ChatTranscript.Kind.Compaction -> {
                    val cmp = item.compactionInfo
                    out += Record(
                        id = item.key.ifBlank { "cmp#${item.seq}" },
                        index = 0,
                        seq = item.seq,
                        turn = turn,
                        step = item.step,
                        kind = RecordKind.COMPACTED,
                        title = "上下文压缩",
                        summary = when {
                            cmp == null -> "上下文压缩"
                            cmp.running -> "正在压缩上下文…"
                            cmp.failed -> "压缩未应用：${com.dsh.remote.gateway.CommandResultText.humanize(cmp.error)}"
                            cmp.itemsCount > 0 && cmp.tokens > 0 ->
                                "已压缩 ${cmp.itemsCount} 条历史记录（约 ${cmp.tokens} tokens）"
                            cmp.itemsCount > 0 -> "已压缩 ${cmp.itemsCount} 条历史记录"
                            cmp.summary.isNotBlank() -> "点击查看压缩摘要"
                            else -> "压缩摘要不可用"
                        },
                        status = when {
                            cmp?.running == true -> "running"
                            cmp?.failed == true -> "error"
                            else -> "completed"
                        },
                        startedAtMs = item.time,
                        durationMs = null,
                        inputTokens = cmp?.tokens?.takeIf { it > 0 },
                        cacheReadTokens = null,
                        cacheWriteTokens = null,
                        outputTokens = null,
                        thinkTokens = null,
                        inputDetail = "",
                        thinkingDetail = "",
                        outputDetail = cmp?.summary.orEmpty(),
                    )
                }
                ChatTranscript.Kind.Notice -> {
                    out += Record(
                        id = item.key.ifBlank { "n#${item.seq}" },
                        index = 0,
                        seq = item.seq,
                        turn = turn,
                        step = item.step,
                        kind = RecordKind.SYSTEM,
                        title = "系统通知",
                        summary = item.text.lineSequence().firstOrNull().orEmpty().take(96),
                        status = if (item.text.contains("失败") || item.text.contains("错误")) "error" else "completed",
                        startedAtMs = item.time,
                        durationMs = null,
                        inputTokens = null,
                        cacheReadTokens = null,
                        cacheWriteTokens = null,
                        outputTokens = null,
                        thinkTokens = null,
                        inputDetail = item.text,
                        thinkingDetail = "",
                        outputDetail = "",
                        errorMessage = if (item.text.contains("失败")) item.text else "",
                    )
                }
                ChatTranscript.Kind.Retry -> {
                    val ri = item.retryInfo
                    out += Record(
                        id = item.key.ifBlank { "r#${item.seq}" },
                        index = 0,
                        seq = item.seq,
                        turn = turn,
                        step = item.step,
                        kind = RecordKind.SYSTEM,
                        title = "模型重试 #${ri?.retry ?: 1}",
                        summary = ri?.failureMessage?.ifBlank { ri.failureCode }.orEmpty().take(96),
                        status = ri?.state ?: "scheduled",
                        startedAtMs = item.time,
                        durationMs = ri?.delayMs,
                        inputTokens = null,
                        cacheReadTokens = null,
                        cacheWriteTokens = null,
                        outputTokens = null,
                        thinkTokens = null,
                        inputDetail = "",
                        thinkingDetail = "",
                        outputDetail = "",
                        errorMessage = ri?.failureMessage.orEmpty(),
                    )
                }
            }
        }
        for (item in items) appendItem(item)
        return out
    }

    fun formatDuration(ms: Long?): String {
        if (ms == null || ms < 0L) return "—"
        if (ms < 1000L) return "${ms}ms"
        if (ms < 60_000L) return String.format(Locale.US, "%.1fs", ms / 1000.0)
        val minutes = ms / 60_000L
        val seconds = (ms % 60_000L) / 1000L
        return "${minutes}m${seconds}s"
    }

    fun formatCompactTokens(n: Int?): String {
        if (n == null || n < 0) return "0"
        if (n < 1000) return n.toString()
        if (n < 1_000_000) {
            val k = n / 1000.0
            val formatted = String.format(Locale.US, "%.1f", k).removeSuffix(".0")
            return "${formatted}K"
        }
        val m = n / 1_000_000.0
        val formatted = String.format(Locale.US, "%.1f", m).removeSuffix(".0")
        return "${formatted}M"
    }

    private fun extractBlocksText(obj: JsonObject?): String {
        if (obj == null) return ""
        val arr = obj["content"] as? JsonArray ?: obj["blocks"] as? JsonArray ?: return ""
        return arr.mapNotNull { el ->
            val bo = el as? JsonObject ?: return@mapNotNull null
            when (jstr(bo, "type")) {
                "text" -> jstr(bo, "text")
                "image" -> "[图片]"
                else -> null
            }
        }.joinToString("\n")
    }

    private fun extractReasoningText(obj: JsonObject?): String {
        if (obj == null) return ""
        val arr = obj["content"] as? JsonArray ?: obj["blocks"] as? JsonArray ?: return ""
        return arr.mapNotNull { el ->
            val bo = el as? JsonObject ?: return@mapNotNull null
            if (jstr(bo, "type") == "reasoning") {
                ChatTranscript.reasoningText(jstr(bo, "text").orEmpty())
            } else null
        }.joinToString("\n")
    }

    private fun extractToolCallNames(obj: JsonObject?): List<String> {
        if (obj == null) return emptyList()
        val arr = obj["content"] as? JsonArray ?: obj["blocks"] as? JsonArray ?: return emptyList()
        return arr.mapNotNull { el ->
            val bo = el as? JsonObject ?: return@mapNotNull null
            if (jstr(bo, "type") == "tool-call") jstr(bo, "name") else null
        }
    }

    private fun extractInt(obj: JsonObject?, vararg keys: String): Int? {
        if (obj == null) return null
        for (k in keys) {
            val v = jint(obj, k)
            if (v != null) return v
        }
        return null
    }

    private fun extractLong(obj: JsonObject?, vararg keys: String): Long? {
        if (obj == null) return null
        for (k in keys) {
            val v = jlong(obj, k)
            if (v != null) return v
        }
        return null
    }

    private fun firstNonBlankLine(text: String, maxChars: Int = 96): String {
        if (text.isEmpty()) return ""
        val len = text.length
        var start = 0
        while (start < len) {
            var end = text.indexOf('\n', start)
            if (end < 0) end = len
            var s = start
            var e = end
            while (s < e && text[s].isWhitespace()) s++
            while (e > s && text[e - 1].isWhitespace()) e--
            if (e > s) {
                return if (e - s > maxChars) text.substring(s, s + maxChars) else text.substring(s, e)
            }
            start = end + 1
        }
        return ""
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
}
