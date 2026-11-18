package com.dsh.remote.gateway

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * DSH 官方对话收尾交付与改动文件模型（1:1 对齐 `@deepseek-ai/dsh-client-ui-deliverables`）。
 *
 * 覆盖两类权威数据源：
 * 1. `workspace/changes` 事件 + `GET /api/changes.summary` + `GET /api/changes.diff`（本轮改动文件统计与行级 Diff）
 * 2. `deliverables/presented` 事件（`present` 工具声明的最终交付物卡片）+ `POST /api/present.open` / `workspaceFiles/read`
 */
object DshDeliverables {

    private val json = Json { ignoreUnknownKeys = true }

    data class PresentedFile(
        val path: String,
        val description: String = "",
        val seq: Int,
        val index: Int,
    ) {
        val fileName: String get() = basename(path)
    }

    data class ChangedFile(
        val path: String,
        val display: String,
        val added: Int,
        val deleted: Int,
        val binary: Boolean = false,
        val oversized: Boolean = false,
    )

    data class ChangesSummary(
        val turn: Int,
        val seq: Int,
        val total: Int,
        val added: Int,
        val deleted: Int,
        val files: List<ChangedFile>,
    )

    data class DiffHunk(
        val oldStart: Int,
        val oldLines: Int,
        val newStart: Int,
        val newLines: Int,
        val lines: List<String>,
    )

    data class ChangesDiff(
        val kind: String, // "text" | "binary" | "oversized"
        val path: String,
        val display: String,
        val before: Boolean = false,
        val after: Boolean = false,
        val coarse: Boolean = false,
        val hunks: List<DiffHunk> = emptyList(),
    )

    data class TurnDeliverables(
        val turn: Int,
        val changesSeq: Int? = null,
        val presentedFiles: List<PresentedFile> = emptyList(),
        val producedPaths: List<String> = emptyList(),
    )

    data class HostDesktopInfo(
        val name: String = "",
        val available: Boolean = false,
        val fileManager: String? = null, // "finder" | "explorer" | "directory" | null
    )

    /**
     * 按轮次聚合 transcript 原始事件中的交付文件、改动宣告和写入产物（严格遵守 turn-deliverables.ts 归约规则）：
     * - `deliverables/presented`：同一轮内同名 path 后写覆盖先写，保留首次出现顺序
     * - `workspace/changes`：保留同轮最新一条事件 seq
     * - `write` / `edit` / `str_replace_editor` 成功调用：收集有效 `meta.path` 或参数路径作兜底参考
     */
    fun reduceFromEvents(events: List<ChatTranscript.Event>): Map<Int, TurnDeliverables> {
        if (events.isEmpty()) return emptyMap()
        val turnChangesSeq = LinkedHashMap<Int, Int>()
        val turnPresentedOrder = LinkedHashMap<Int, MutableMap<String, PresentedFile>>()
        val turnProducedOrder = LinkedHashMap<Int, LinkedHashSet<String>>()
        val pendingCalls = HashMap<String, Pair<Int, String?>>() // callId -> (turn, candidatePath)
        var currentTurn = 0

        for (e in events) {
            when (e.type) {
                "turn/start" -> {
                    currentTurn = jint(e.data, "turn") ?: (currentTurn + 1)
                }
                "workspace/changes" -> {
                    val turn = jint(e.data, "turn") ?: continue
                    if (turn >= 1) turnChangesSeq[turn] = e.seq
                }
                "deliverables/presented" -> {
                    val turn = jint(e.data, "turn") ?: continue
                    val callId = jstr(e.data, "callId") ?: continue
                    val files = e.data["files"] as? JsonArray ?: continue
                    if (turn < 1 || callId.isBlank()) continue
                    val map = turnPresentedOrder.getOrPut(turn) { LinkedHashMap() }
                    files.forEachIndexed { idx, raw ->
                        val obj = raw as? JsonObject ?: return@forEachIndexed
                        val path = jstr(obj, "path")?.trim()?.takeIf { it.isNotEmpty() } ?: return@forEachIndexed
                        val desc = cleanDescription(jstr(obj, "description").orEmpty())
                        map[path] = PresentedFile(
                            path = path,
                            description = desc,
                            seq = e.seq,
                            index = idx,
                        )
                    }
                }
                "tool/call" -> {
                    val callId = jstr(e.data, "callId") ?: continue
                    val turn = jint(e.data, "turn") ?: currentTurn
                    val name = jstr(e.data, "name") ?: ""
                    val argsRaw = jstr(e.data, "arguments") ?: ""
                    if (turn >= 1) {
                        pendingCalls[callId] = turn to extractMutationArgPath(name, argsRaw)
                    }
                }
                "tool/result" -> {
                    val msg = e.data["message"] as? JsonObject ?: continue
                    val isErr = (msg["isError"] as? JsonPrimitive)?.booleanOrNull == true
                    if (isErr) continue
                    val src = msg["source"] as? JsonObject
                    val callId = jstr(msg, "toolCallId") ?: jstr(src, "callId") ?: continue
                    val (turn, argPath) = pendingCalls[callId] ?: continue
                    if (argPath.isNullOrBlank()) continue
                    val meta = e.data["meta"] as? JsonObject
                    val resolved = jstr(meta, "path")?.takeIf { isAbsolutePath(it) } ?: argPath
                    turnProducedOrder.getOrPut(turn) { LinkedHashSet() }.add(resolved)
                }
            }
        }

        val allTurns = (turnChangesSeq.keys + turnPresentedOrder.keys + turnProducedOrder.keys).distinct().sorted()
        val out = LinkedHashMap<Int, TurnDeliverables>(allTurns.size)
        for (turn in allTurns) {
            val changesSeq = turnChangesSeq[turn]
            val presented = turnPresentedOrder[turn]?.values?.toList().orEmpty()
            val produced = turnProducedOrder[turn]?.toList().orEmpty()
            if (changesSeq != null || presented.isNotEmpty()) {
                out[turn] = TurnDeliverables(
                    turn = turn,
                    changesSeq = changesSeq,
                    presentedFiles = presented,
                    producedPaths = produced,
                )
            }
        }
        return out
    }

    fun parseChangesSummary(seq: Int, rawJson: String): ChangesSummary? {
        val obj = runCatching { json.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return null
        val turn = jint(obj, "turn")?.takeIf { it >= 1 } ?: return null
        val total = jint(obj, "total") ?: 0
        val added = jint(obj, "added") ?: 0
        val deleted = jint(obj, "deleted") ?: 0
        val arr = obj["files"] as? JsonArray ?: return null
        val files = arr.mapNotNull { el ->
            val f = el as? JsonObject ?: return@mapNotNull null
            val path = jstr(f, "path") ?: return@mapNotNull null
            val display = jstr(f, "display") ?: basename(path)
            ChangedFile(
                path = path,
                display = display,
                added = jint(f, "added") ?: 0,
                deleted = jint(f, "deleted") ?: 0,
                binary = (f["binary"] as? JsonPrimitive)?.booleanOrNull == true,
                oversized = (f["oversized"] as? JsonPrimitive)?.booleanOrNull == true,
            )
        }
        return ChangesSummary(turn = turn, seq = seq, total = total, added = added, deleted = deleted, files = files)
    }

    fun parseChangesDiff(rawJson: String): ChangesDiff? {
        val obj = runCatching { json.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return null
        val kind = jstr(obj, "kind") ?: return null
        val path = jstr(obj, "path") ?: return null
        val display = jstr(obj, "display") ?: basename(path)
        if (kind == "binary" || kind == "oversized") {
            return ChangesDiff(kind = kind, path = path, display = display)
        }
        if (kind != "text") return null
        val before = (obj["before"] as? JsonPrimitive)?.booleanOrNull == true
        val after = (obj["after"] as? JsonPrimitive)?.booleanOrNull == true
        val coarse = (obj["coarse"] as? JsonPrimitive)?.booleanOrNull == true
        val hunks = (obj["hunks"] as? JsonArray).orEmpty().mapNotNull { el ->
            val h = el as? JsonObject ?: return@mapNotNull null
            val lines = (h["lines"] as? JsonArray).orEmpty()
                .mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
            DiffHunk(
                oldStart = jint(h, "oldStart") ?: 0,
                oldLines = jint(h, "oldLines") ?: 0,
                newStart = jint(h, "newStart") ?: 0,
                newLines = jint(h, "newLines") ?: 0,
                lines = lines,
            )
        }
        return ChangesDiff(
            kind = "text",
            path = path,
            display = display,
            before = before,
            after = after,
            coarse = coarse,
            hunks = hunks,
        )
    }

    fun parsePresentHost(rawJson: String): HostDesktopInfo? {
        val obj = runCatching { json.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return null
        val name = jstr(obj, "name") ?: ""
        val available = (obj["available"] as? JsonPrimitive)?.booleanOrNull == true
        val fm = jstr(obj, "fileManager")
        return HostDesktopInfo(name = name, available = available, fileManager = fm)
    }

    fun basename(path: String): String {
        val slash = maxOf(path.lastIndexOf('/'), path.lastIndexOf('\\'))
        return if (slash >= 0 && slash + 1 < path.length) path.substring(slash + 1) else path
    }

    fun extensionOf(path: String): String {
        val name = basename(path)
        val dot = name.lastIndexOf('.')
        return if (dot > 0 && dot + 1 < name.length) name.substring(dot + 1).lowercase() else ""
    }

    private fun cleanDescription(raw: String): String =
        raw.replace(Regex("\\s*(?:\\([^()]*\\)|（[^（）]*）)\\s*$"), "").trim()

    private fun extractMutationArgPath(name: String, argsRaw: String): String? {
        if (argsRaw.isBlank()) return null
        val obj = runCatching { json.parseToJsonElement(argsRaw) as? JsonObject }.getOrNull() ?: return null
        return when (name) {
            "write" -> if (obj["content"] != null) jstr(obj, "file_path")?.trim()?.takeIf { it.isNotEmpty() } else null
            "edit" -> jstr(obj, "file_path")?.trim()?.takeIf { it.isNotEmpty() }
            "str_replace_editor" -> {
                val cmd = jstr(obj, "command")
                if (cmd == "create" || cmd == "str_replace" || cmd == "insert") {
                    jstr(obj, "path")?.trim()?.takeIf { it.isNotEmpty() }
                } else null
            }
            else -> null
        }
    }

    private fun isAbsolutePath(path: String): Boolean =
        path.startsWith("/") || Regex("^[A-Za-z]:[/\\\\]").containsMatchIn(path) || path.startsWith("\\\\")

    private fun jstr(o: JsonObject?, key: String): String? =
        o?.get(key)?.let { runCatching { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }.getOrNull() }
            ?.takeIf { it.isNotEmpty() }

    private fun jint(o: JsonObject?, key: String): Int? =
        o?.get(key)?.let { (it as? JsonPrimitive)?.intOrNull }
}
