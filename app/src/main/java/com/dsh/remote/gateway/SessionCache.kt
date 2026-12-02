package com.dsh.remote.gateway

import android.content.Context
import androidx.security.crypto.EncryptedFile
import androidx.security.crypto.MasterKey
import com.dsh.remote.gateway.ChatTranscript.ChatItem
import com.dsh.remote.gateway.ChatTranscript.CompactionInfo
import com.dsh.remote.gateway.ChatTranscript.Kind
import com.dsh.remote.gateway.ChatTranscript.RetryInfo
import com.dsh.remote.gateway.ChatTranscript.ToolInfo
import com.dsh.remote.gateway.ChatTranscript.ToolStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * 会话消息本地缓存（内存热缓存 + 磁盘持久化 + 增量同步元数据）。
 *
 * 文件格式：
 * ```
 * { "version": 2, "cursor": 303, "cwd": "/home/...", "hasMore": false, "savedAt": 1700000000000, "items": [ … ] }
 * ```
 *
 * `cursor` 是这份缓存覆盖到的远端 seq（DSH 的 session log 序号）。
 * 打开会话时先从内存/磁盘秒开渲染底座，随后 `session/follow` 增量补齐缺口。
 */
class SessionCache(private val context: Context) {
    private val prefs = context.getSharedPreferences("dsh_cache", Context.MODE_PRIVATE)
    private val dir = File(context.filesDir, "session_cache").apply { mkdirs() }
    private val json = Json { ignoreUnknownKeys = true }

    /** 加密落盘（Keystore 主密钥 + AES256-GCM-HKDF）：聊天记录可能包含代码、路径与密钥片段。 */
    private val masterKey: MasterKey by lazy {
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
    }

    private fun encrypted(file: File): EncryptedFile = EncryptedFile.Builder(
        context, file, masterKey, EncryptedFile.FileEncryptionScheme.AES256_GCM_HKDF_4KB
    ).build()

    /** 读取缓存文本；旧版本的明文 JSON 自动兼容，下一次 save 即成加密格式。 */
    private fun readStore(file: File): String? = runCatching {
        encrypted(file).openFileInput().use { it.readBytes().decodeToString() }
    }.getOrElse {
        runCatching { file.readText() }.getOrNull()
    }

    private fun writeStore(file: File, text: String) {
        // EncryptedFile 的 AAD 绑定文件名且要求目标不存在 → 先删旧文件再写。
        if (file.exists()) file.delete()
        encrypted(file).openFileOutput().use { it.write(text.encodeToByteArray()) }
    }
    /** 内存级热缓存：同一应用周期内切换会话 0 磁盘 IO、0 反序列化延迟 */
    private val memoryCache = ConcurrentHashMap<String, Entry>()

    /** 一份缓存：渲染行 + 它覆盖到的远端 seq + 未结算交互卡片与任务清单。 */
    data class Entry(
        val items: List<ChatItem>,
        /** 覆盖到的最新 seq；-1 = 旧格式/未知。 */
        val cursor: Int = -1,
        val savedAt: Long = 0L,
        val cwd: String = "",
        val hasMore: Boolean = false,
        val cards: List<DshCards.Card> = emptyList(),
        val todos: List<DshCards.Todo> = emptyList(),
    ) {
        /** 缓存里最旧的 seq（用于判断哪些行还能跟远端窗口拼接）。 */
        val minSeq: Int get() = items.minOfOrNull { it.seq } ?: Int.MAX_VALUE
        val maxSeq: Int get() = items.maxOfOrNull { it.seq } ?: -1
    }

    var isEnabled: Boolean
        get() = prefs.getBoolean("enabled", true)
        set(v) { prefs.edit().putBoolean("enabled", v).apply() }

    var maxSessions: Int
        get() = prefs.getInt("max_sessions", 100)
        set(v) { prefs.edit().putInt("max_sessions", v).apply() }

    fun fileFor(sessionId: String): File = File(dir, sessionId.replace('/', '_') + ".json")

    /** 快速判断某会话是否有可用缓存（内存或磁盘），用于决定切会话是否完全静默無遮罩。 */
    fun hasCache(sessionId: String): Boolean {
        if (!isEnabled || sessionId.isBlank()) return false
        if (memoryCache.containsKey(sessionId)) return true
        val f = fileFor(sessionId)
        return f.exists() && f.length() > 2L
    }

    // ---------------------------------------------------------------- 写

    private fun encodeItem(it: ChatItem): JsonObject = buildJsonObject {
        put("kind", JsonPrimitive(it.kind.name))
        put("seq", JsonPrimitive(it.seq))
        put("key", JsonPrimitive(it.key))
        put("text", JsonPrimitive(it.text))
        put("reasoning", JsonPrimitive(it.reasoning))
        put("interrupted", JsonPrimitive(it.interrupted))
        put("turn", JsonPrimitive(it.turn))
        put("step", JsonPrimitive(it.step))
        put("time", JsonPrimitive(it.time))
        it.tool?.let { t ->
            put("tool", buildJsonObject {
                put("callId", JsonPrimitive(t.callId))
                put("name", JsonPrimitive(t.name))
                put("arguments", JsonPrimitive(t.arguments))
            })
        }
        put("toolStatus", JsonPrimitive(it.toolStatus.name))
        put("toolResult", JsonPrimitive(it.toolResult))
        put("toolError", JsonPrimitive(it.toolError))
        if (it.toolErrorCode.isNotEmpty()) put("toolErrorCode", JsonPrimitive(it.toolErrorCode))
        if (it.toolErrorMessage.isNotEmpty()) put("toolErrorMessage", JsonPrimitive(it.toolErrorMessage))
        it.toolMeta?.let { meta -> put("toolMeta", meta) }
        if (it.subCalls.isNotEmpty()) {
            put("subCalls", buildJsonArray { it.subCalls.forEach { sub -> add(encodeItem(sub)) } })
        }
        put("images", JsonPrimitive(it.images))
        if (it.files > 0) put("files", JsonPrimitive(it.files))
        if (it.assistantImages > 0) put("assistantImages", JsonPrimitive(it.assistantImages))
        // 消重与附件预览的身份信息必须随缓存一起回灌。旧版本丢掉 rpcId 后，
        // 真实用户行无法抑制同次发送的乐观副本；丢掉附件明细则只剩“1 张图片”。
        if (it.rpcId.isNotEmpty()) put("rpcId", JsonPrimitive(it.rpcId))
        if (it.inlineImageRefs.isNotEmpty()) {
            put("inlineImageRefs", buildJsonArray { it.inlineImageRefs.forEach { ref -> add(JsonPrimitive(ref)) } })
        }
        if (it.attachments.isNotEmpty()) {
            put("attachments", buildJsonArray { it.attachments.forEach { att -> add(encodeAttachment(att)) } })
        }
        put("contextKind", JsonPrimitive(it.contextKind))
        put("contextDetail", JsonPrimitive(it.contextDetail))
        if (it.producerLabel.isNotEmpty()) put("producerLabel", JsonPrimitive(it.producerLabel))
        it.retryInfo?.let { r ->
            put("retryInfo", buildJsonObject {
                put("retryId", JsonPrimitive(r.retryId))
                put("retry", JsonPrimitive(r.retry))
                r.maxRetries?.let { m -> put("maxRetries", JsonPrimitive(m)) }
                put("delayMs", JsonPrimitive(r.delayMs))
                put("state", JsonPrimitive(r.state))
                if (r.failureCode.isNotEmpty()) put("failureCode", JsonPrimitive(r.failureCode))
                if (r.failureMessage.isNotEmpty()) put("failureMessage", JsonPrimitive(r.failureMessage))
            })
        }
        it.compactionInfo?.let { c ->
            put("compactionInfo", buildJsonObject {
                put("compactionId", JsonPrimitive(c.compactionId))
                put("running", JsonPrimitive(c.running))
                put("itemsCount", JsonPrimitive(c.itemsCount))
                put("tokens", JsonPrimitive(c.tokens))
                if (c.summary.isNotEmpty()) put("summary", JsonPrimitive(c.summary))
                if (c.error.isNotEmpty()) put("error", JsonPrimitive(c.error))
            })
        }
    }

    fun save(
        sessionId: String,
        items: List<ChatItem>,
        cursor: Int,
        cwd: String = "",
        hasMore: Boolean = false,
        cards: List<DshCards.Card> = emptyList(),
        todos: List<DshCards.Todo> = emptyList(),
    ) {
        val persistable = ChatTranscript.filterPersistableItems(items)
        if (!isEnabled || sessionId.isBlank() || (persistable.isEmpty() && cards.isEmpty())) return
        val now = System.currentTimeMillis()
        val allSorted = persistable.sortedBy { it.seq }
        // 单会话行数上限：保留最近窗口，裁剪掉的最旧行用 hasMore 标记，避免整份缓存无限膨胀。
        val trimmed = allSorted.size > MAX_ITEMS_PER_SESSION
        val sorted = if (trimmed) allSorted.takeLast(MAX_ITEMS_PER_SESSION) else allSorted
        val effectiveHasMore = hasMore || trimmed
        memoryCache[sessionId] = Entry(
            items = sorted,
            cursor = cursor,
            savedAt = now,
            cwd = cwd,
            hasMore = effectiveHasMore,
            cards = cards,
            todos = todos,
        )
        runCatching {
            val arr = buildJsonArray {
                sorted.forEach { add(encodeItem(it)) }
            }
            val root = buildJsonObject {
                put("version", JsonPrimitive(3))
                put("cursor", JsonPrimitive(cursor))
                put("savedAt", JsonPrimitive(now))
                if (cwd.isNotEmpty()) put("cwd", JsonPrimitive(cwd))
                if (effectiveHasMore) put("hasMore", JsonPrimitive(true))
                put("items", arr)
                if (cards.isNotEmpty()) {
                    put("cards", buildJsonArray { cards.forEach { add(DshCards.encodeCard(it)) } })
                }
                if (todos.isNotEmpty()) {
                    put("todos", buildJsonArray { todos.forEach { add(DshCards.encodeTodo(it)) } })
                }
            }
            writeStore(fileFor(sessionId), root.toString())
            enforceLimit()
        }
    }

    /** 只更新 cursor（服务端确认已同步到底时用，避免重写整份 items）。 */
    fun touchCursor(sessionId: String, cursor: Int) {
        if (!isEnabled || sessionId.isBlank() || cursor < 0) return
        memoryCache[sessionId]?.let { existing ->
            memoryCache[sessionId] = existing.copy(cursor = cursor, savedAt = System.currentTimeMillis())
        }
        runCatching {
            val f = fileFor(sessionId)
            if (!f.exists()) return
            val existingText = readStore(f) ?: return
            val root = json.parseToJsonElement(existingText).jsonObject
            // 保留 cards/todos 等全部未变字段，只更新 cursor 与时间戳（旧实现会丢卡片）。
            val updated = buildJsonObject {
                root.forEach { (k, v) -> if (k != "cursor" && k != "savedAt") put(k, v) }
                put("cursor", JsonPrimitive(cursor))
                put("savedAt", JsonPrimitive(System.currentTimeMillis()))
            }
            writeStore(f, updated.toString())
        }
    }

    // ---------------------------------------------------------------- 读

    fun loadEntry(sessionId: String): Entry? {
        if (!isEnabled || sessionId.isBlank()) return null
        memoryCache[sessionId]?.let { return it }
        val f = fileFor(sessionId)
        if (!f.exists()) return null
        val raw = readStore(f) ?: return null
        return runCatching {
            val root = json.parseToJsonElement(raw)
            // 新格式：对象；旧格式：数组（version 1）
            val itemsEl: kotlinx.serialization.json.JsonArray?
            val cursor: Int
            val savedAt: Long
            val cwd: String
            val hasMore: Boolean
            val cards: List<DshCards.Card>
            val todos: List<DshCards.Todo>
            if (root is JsonObject) {
                itemsEl = root["items"]?.jsonArray
                cursor = (root["cursor"] as? JsonPrimitive)?.intOrNull ?: -1
                savedAt = (root["savedAt"] as? JsonPrimitive)?.jsonPrimitive?.content?.toLongOrNull() ?: 0L
                cwd = (root["cwd"] as? JsonPrimitive)?.content ?: ""
                hasMore = (root["hasMore"] as? JsonPrimitive)?.content == "true"
                cards = (root["cards"] as? kotlinx.serialization.json.JsonArray)
                    ?.mapNotNull { (it as? JsonObject)?.let(DshCards::decodeCard) }
                    ?: emptyList()
                todos = (root["todos"] as? kotlinx.serialization.json.JsonArray)
                    ?.mapNotNull { (it as? JsonObject)?.let(DshCards::decodeTodo) }
                    ?: emptyList()
            } else {
                itemsEl = root.jsonArray
                cursor = -1
                savedAt = f.lastModified()
                cwd = ""
                hasMore = false
                cards = emptyList()
                todos = emptyList()
            }
            if (itemsEl == null) return null
            // 清洗旧版本可能误落盘的乐观气泡 / seq=Int.MAX_VALUE 死消息，避免老缓存升级后继续污染列表底部。
            val items = ChatTranscript.filterPersistableItems(itemsEl.mapNotNull { el -> decodeItem(el.jsonObject) })
            if (items.isEmpty() && cards.isEmpty()) return null
            Entry(
                items = items.sortedBy { it.seq },
                cursor = cursor,
                savedAt = savedAt,
                cwd = cwd,
                hasMore = hasMore,
                cards = cards,
                todos = todos,
            ).also { memoryCache[sessionId] = it }
        }.getOrNull()
    }

    /** 兼容旧调用：只要渲染行。 */
    fun load(sessionId: String): List<ChatItem>? = loadEntry(sessionId)?.items

    private fun encodeAttachment(att: MessageAttachment): JsonObject = buildJsonObject {
        put("isImage", JsonPrimitive(att.isImage))
        if (att.name.isNotEmpty()) put("name", JsonPrimitive(att.name))
        if (att.mediaType.isNotEmpty()) put("mediaType", JsonPrimitive(att.mediaType))
        if (att.bytes > 0L) put("bytes", JsonPrimitive(att.bytes))
        if (att.width > 0) put("width", JsonPrimitive(att.width))
        if (att.height > 0) put("height", JsonPrimitive(att.height))
        if (att.attachmentId.isNotEmpty()) put("attachmentId", JsonPrimitive(att.attachmentId))
        if (att.inlineRef.isNotEmpty()) put("inlineRef", JsonPrimitive(att.inlineRef))
        if (att.receiptId.isNotEmpty()) put("receiptId", JsonPrimitive(att.receiptId))
    }

    private fun decodeAttachment(o: JsonObject): MessageAttachment = MessageAttachment(
        isImage = o["isImage"]?.jsonPrimitive?.content == "true",
        name = o["name"]?.jsonPrimitive?.content.orEmpty(),
        mediaType = o["mediaType"]?.jsonPrimitive?.content.orEmpty(),
        bytes = o["bytes"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L,
        width = o["width"]?.jsonPrimitive?.intOrNull ?: 0,
        height = o["height"]?.jsonPrimitive?.intOrNull ?: 0,
        attachmentId = o["attachmentId"]?.jsonPrimitive?.content.orEmpty(),
        inlineRef = o["inlineRef"]?.jsonPrimitive?.content.orEmpty(),
        receiptId = o["receiptId"]?.jsonPrimitive?.content.orEmpty(),
    )

    private fun decodeItem(o: JsonObject): ChatItem? = runCatching {
        val kind = runCatching { Kind.valueOf(o["kind"]?.jsonPrimitive?.content ?: "Context") }
            .getOrDefault(Kind.Context)
        val status = runCatching { ToolStatus.valueOf(o["toolStatus"]?.jsonPrimitive?.content ?: "RUNNING") }
            .getOrDefault(ToolStatus.RUNNING)
        val toolObj = o["tool"] as? JsonObject
        val subCalls = (o["subCalls"] as? kotlinx.serialization.json.JsonArray)
            ?.mapNotNull { el -> (el as? JsonObject)?.let { decodeItem(it) } }
            ?: emptyList()
        val retryObj = o["retryInfo"] as? JsonObject
        val compObj = o["compactionInfo"] as? JsonObject
        ChatItem(
            kind = kind,
            seq = o["seq"]?.jsonPrimitive?.intOrNull ?: 0,
            key = o["key"]?.jsonPrimitive?.content ?: "",
            text = o["text"]?.jsonPrimitive?.content ?: "",
            reasoning = o["reasoning"]?.jsonPrimitive?.content ?: "",
            streaming = false,
            interrupted = o["interrupted"]?.jsonPrimitive?.content == "true",
            turn = o["turn"]?.jsonPrimitive?.intOrNull ?: 0,
            step = o["step"]?.jsonPrimitive?.intOrNull ?: 0,
            time = o["time"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L,
            tool = toolObj?.let {
                ToolInfo(
                    callId = it["callId"]?.jsonPrimitive?.content ?: "",
                    name = it["name"]?.jsonPrimitive?.content ?: "",
                    arguments = it["arguments"]?.jsonPrimitive?.content ?: "",
                )
            },
            toolStatus = status,
            toolResult = o["toolResult"]?.jsonPrimitive?.content ?: "",
            toolError = o["toolError"]?.jsonPrimitive?.content == "true",
            toolErrorCode = o["toolErrorCode"]?.jsonPrimitive?.content ?: "",
            toolErrorMessage = o["toolErrorMessage"]?.jsonPrimitive?.content ?: "",
            toolMeta = o["toolMeta"] as? JsonObject,
            subCalls = subCalls,
            images = o["images"]?.jsonPrimitive?.intOrNull ?: 0,
            files = o["files"]?.jsonPrimitive?.intOrNull ?: 0,
            assistantImages = o["assistantImages"]?.jsonPrimitive?.intOrNull ?: 0,
            inlineImageRefs = (o["inlineImageRefs"] as? JsonArray)
                ?.mapNotNull { runCatching { it.jsonPrimitive.content }.getOrNull() }
                .orEmpty(),
            attachments = (o["attachments"] as? JsonArray)
                ?.mapNotNull { (it as? JsonObject)?.let(::decodeAttachment) }
                .orEmpty(),
            rpcId = o["rpcId"]?.jsonPrimitive?.content.orEmpty(),
            contextKind = o["contextKind"]?.jsonPrimitive?.content ?: "",
            contextDetail = o["contextDetail"]?.jsonPrimitive?.content ?: "",
            producerLabel = o["producerLabel"]?.jsonPrimitive?.content ?: "",
            retryInfo = retryObj?.let {
                RetryInfo(
                    retryId = it["retryId"]?.jsonPrimitive?.content ?: "",
                    retry = it["retry"]?.jsonPrimitive?.intOrNull ?: 1,
                    maxRetries = it["maxRetries"]?.jsonPrimitive?.intOrNull,
                    delayMs = it["delayMs"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L,
                    state = it["state"]?.jsonPrimitive?.content ?: "scheduled",
                    failureCode = it["failureCode"]?.jsonPrimitive?.content ?: "",
                    failureMessage = it["failureMessage"]?.jsonPrimitive?.content ?: "",
                )
            },
            compactionInfo = compObj?.let {
                CompactionInfo(
                    compactionId = it["compactionId"]?.jsonPrimitive?.content ?: "",
                    running = it["running"]?.jsonPrimitive?.content == "true",
                    itemsCount = it["itemsCount"]?.jsonPrimitive?.intOrNull ?: 0,
                    tokens = it["tokens"]?.jsonPrimitive?.intOrNull ?: 0,
                    summary = it["summary"]?.jsonPrimitive?.content ?: "",
                    error = it["error"]?.jsonPrimitive?.content ?: "",
                )
            },
        )
    }.getOrNull()

    // ---------------------------------------------------------------- 维护

    private fun enforceLimit() {
        val max = maxSessions.coerceAtLeast(1)
        val files = dir.listFiles()?.sortedByDescending { it.lastModified() } ?: return
        var kept = 0
        var bytes = 0L
        for (f in files) {
            val exceedCount = kept >= max
            // 至少保留一份，避免单文件超限时把缓存清空。
            val exceedBytes = kept > 0 && bytes + f.length() > MAX_TOTAL_BYTES
            if (exceedCount || exceedBytes) {
                memoryCache.remove(f.nameWithoutExtension)
                runCatching { f.delete() }
            } else {
                kept++
                bytes += f.length()
            }
        }
    }

    fun count(): Int = dir.listFiles()?.size ?: 0

    fun sizeBytes(): Long = dir.listFiles()?.sumOf { it.length() } ?: 0L

    fun usageText(): String {
        val bytes = sizeBytes()
        val mb = if (bytes >= 1024 * 1024) "%.1f MB".format(bytes / 1024.0 / 1024.0)
        else if (bytes >= 1024) "${bytes / 1024} KB" else "$bytes B"
        return "$mb · ${count()} 个会话"
    }

    fun clearAll() {
        memoryCache.clear()
        dir.listFiles()?.forEach { runCatching { it.delete() } }
    }

    private companion object {
        /** 单会话最多保留的消息行数（超出裁剪最旧行并置 hasMore）。 */
        const val MAX_ITEMS_PER_SESSION = 800
        /** 缓存目录总大小上限；超出按最后修改时间淘汰最旧会话。 */
        const val MAX_TOTAL_BYTES = 64L * 1024 * 1024
    }
}
