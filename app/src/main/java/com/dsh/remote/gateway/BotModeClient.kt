package com.dsh.remote.gateway

import com.dsh.remote.net.DshRpc
import com.dsh.remote.ui.screens.chat.DeviceSystemStats
import com.dsh.remote.ui.screens.chat.parseGatewaySystemStats
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.net.URLDecoder
import java.net.URLEncoder
import okhttp3.Response
import kotlin.math.roundToInt

/**
 * 群聊消息类型归一化：网关可能用 `kind` / `type` / `role`，取值可能是
 * `assistant`、`human`、`agent` 等不同叫法，统一成渲染层认识的 `user` / `bot` / `system`。
 */
internal fun normalizeRoomMessageKind(raw: String?): String = when (raw?.trim()?.lowercase().orEmpty()) {
    "user", "human", "me", "self", "operator", "owner", "you" -> "user"
    "system", "notice", "info", "event", "status", "tool", "tool_result", "tool-result", "debug" -> "system"
    else -> "bot"
}

/** 用户身份别名（botId / botName / kind 里出现即视为「我发的」）。 */
private val ROOM_USER_ALIASES = setOf("user", "human", "me", "self", "operator", "owner", "you")

/**
 * 综合判定一条群聊消息是否由本地用户发出：
 * 除了 kind 归一化为 user，还兼容网关把 user 消息塞进 bot 字段、以 user 别名当 sender 的情况。
 * 只有 bot 回复才显示头像；这一判定直接决定走右侧 UserBubble 还是左侧带头像的 BOT 行。
 */
internal fun isRoomUserMessage(
    kind: String,
    botId: String,
    botName: String,
): Boolean {
    if (normalizeRoomMessageKind(kind) == "user") return true
    val id = botId.trim().lowercase()
    val name = botName.trim().lowercase()
    return id in ROOM_USER_ALIASES || name in ROOM_USER_ALIASES
}

/**
 * 通过 DSH 网关 `/botmode/api/...` 同源通道转发 BOT 模式全部控制面、消息派发与虚拟屏能力。
 */
class BotModeClient(private val rpc: DshRpc) {

    /** 虚拟屏流入口（由 LiveSession 按添加主机时选的连接方式给出）：
     *  SSH 托管 → 隧道直通 BotScreen 网关；网关连接 → 填写地址 + /gw/ 前缀。
     *  两者都是浏览器同款 `/ws/screens/{id}/stream?bin=1`；为空时退回 /botmode 代理。 */
    @Volatile var streamUrlProvider: ((String) -> String?)? = null
    /** 到网关的纯网络往返延迟（/api/screens 轻量探测，毫秒）；失败返回 null。 */
    suspend fun pingGateway(): Long? = runCatching {
        val startedNs = System.nanoTime()
        val res = rpc.httpCall(
            method = "GET",
            path = "/api/screens",
            timeoutMs = 5_000L,
            retryOnTransportError = false,
        )
        if (res.code !in 200..299) return@runCatching null
        ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(0L)
    }.getOrNull()
    private val json = Json { ignoreUnknownKeys = true }

    class ScreenStatusException(val statusCode: Int, message: String) : Exception(message)

    suspend fun fetchState(): Result<BotModeModels.BotModeSnapshot> = runCatching {
        val res = rpc.httpCall(
            method = "GET",
            path = "/botmode/api/state",
            accept = "application/json",
            timeoutMs = 15_000,
        )
        if (res.code == 404) {
            return@runCatching BotModeModels.BotModeSnapshot(
                supported = false,
                error = "当前 DSH 网关未安装或未启用 dsh-quay-bot 插件",
            )
        }
        val text = res.bodyString()
        if (!res.isSuccessful) {
            val errMsg = extractApiError(text) ?: "HTTP ${res.code}"
            throw IllegalStateException("读取 BOT 状态失败：$errMsg")
        }
        val root = json.parseToJsonElement(text).jsonObject
        if (root["ok"]?.jsonPrimitive?.booleanOrNull != true) {
            throw IllegalStateException(root.str("error") ?: "BOT 接口返回异常")
        }
        val stateObj = root["state"] as? JsonObject
            ?: throw IllegalStateException("BOT 状态字段缺失")
        parseState(stateObj)
    }

    /**
     * 通过网关系统信息接口获取宿主机实时指标（CPU / 内存 / 磁盘 / 开机时长与启动时间）。
     * 优先请求 DSH 网关同源代理 `/botmode/api/system`，若返回 404 则兼容尝试 `/api/system`。
     */
    suspend fun fetchSystemInfo(diskPath: String? = null): Result<DeviceSystemStats> = runCatching {
        val query = diskPath?.trim()?.takeIf { it.isNotEmpty() }?.let {
            "?disk_path=${URLEncoder.encode(it, "UTF-8")}"
        }.orEmpty()
        var res = rpc.httpCall(
            method = "GET",
            path = "/botmode/api/system$query",
            accept = "application/json",
            timeoutMs = 8_000,
        )
        if (res.code == 404) {
            res = rpc.httpCall(
                method = "GET",
                path = "/api/system$query",
                accept = "application/json",
                timeoutMs = 8_000,
            )
        }
        val text = res.bodyString()
        if (!res.isSuccessful) {
            throw IllegalStateException(extractApiError(text) ?: "读取网关系统信息失败 (HTTP ${res.code})")
        }
        parseGatewaySystemStats(text).getOrThrow()
    }

    suspend fun fetchModels(force: Boolean = false): Result<BotModeModels.BotModelCatalog> = runCatching {
        val path = if (force) "/botmode/api/models?force=1" else "/botmode/api/models"
        val res = rpc.httpCall("GET", path, accept = "application/json", timeoutMs = 20_000)
        val text = res.bodyString()
        if (!res.isSuccessful) {
            throw IllegalStateException(extractApiError(text) ?: "HTTP ${res.code}")
        }
        val root = json.parseToJsonElement(text).jsonObject
        if (root["ok"]?.jsonPrimitive?.booleanOrNull != true) {
            throw IllegalStateException(root.str("error") ?: "模型目录读取失败")
        }
        val cat = root["catalog"] as? JsonObject ?: JsonObject(emptyMap())
        parseModelCatalog(cat)
    }

    /**
     * 拉取全部 Bot 的 12 字段形象配置（`GET /botmode/api/avatar`）。
     */
    suspend fun fetchAvatars(): Result<Map<String, BotModeModels.BotAvatarConfig>> = runCatching {
        val res = rpc.httpCall(
            method = "GET",
            path = "/botmode/api/avatar",
            accept = "application/json",
            timeoutMs = 15_000,
        )
        val text = res.bodyString()
        if (!res.isSuccessful) {
            throw IllegalStateException(extractApiError(text) ?: "读取 BOT 形象列表失败 (${res.code})")
        }
        val root = json.parseToJsonElement(text).jsonObject
        if (root["ok"]?.jsonPrimitive?.booleanOrNull != true) {
            throw IllegalStateException(root.str("error") ?: "BOT 形象接口返回异常")
        }
        val out = LinkedHashMap<String, BotModeModels.BotAvatarConfig>()
        (root["avatars"] as? JsonObject)?.forEach { (botId, el) ->
            val obj = el as? JsonObject ?: return@forEach
            parseAvatar(obj)?.let { out[botId] = it }
        }
        out
    }

    /**
     * 拉取单个 Bot 的 12 字段形象配置（`GET /botmode/api/avatar?botId=<id>`）。
     */
    suspend fun fetchAvatar(botId: String): Result<BotModeModels.BotAvatarConfig> = runCatching {
        val qBot = URLEncoder.encode(botId, "UTF-8")
        val res = rpc.httpCall(
            method = "GET",
            path = "/botmode/api/avatar?botId=$qBot",
            accept = "application/json",
            timeoutMs = 15_000,
        )
        val text = res.bodyString()
        if (!res.isSuccessful) {
            throw IllegalStateException(extractApiError(text) ?: "读取 BOT 形象失败 (${res.code})")
        }
        val root = json.parseToJsonElement(text).jsonObject
        if (root["ok"]?.jsonPrimitive?.booleanOrNull != true) {
            throw IllegalStateException(root.str("error") ?: "BOT 形象读取失败")
        }
        val avObj = root["avatar"] as? JsonObject
            ?: throw IllegalStateException("BOT 形象字段缺失")
        parseAvatar(avObj) ?: throw IllegalStateException("BOT 形象解析失败")
    }

    /**
     * 更新指定 Bot 形象（`PUT /botmode/api/avatar`），同步更新 `bot.color`、落盘并推送至 BotScreen 网关。
     * 若远端旧版本不支持 REST 端点（404/405），自动回落到 `/botmode/api/command` 的 `bot.avatar.save`。
     */
    suspend fun saveAvatar(
        botId: String,
        avatar: BotModeModels.BotAvatarConfig,
    ): Result<BotModeModels.BotAvatarUpdateResult> = runCatching {
        val normalized = normalizeAvatar(avatar)
        val bodyObj = buildJsonObject {
            put("botId", botId)
            put("avatar", avatarToJson(normalized))
        }
        val res = rpc.httpCall(
            method = "PUT",
            path = "/botmode/api/avatar",
            body = bodyObj.toString().toByteArray(Charsets.UTF_8),
            contentType = "application/json; charset=utf-8",
            accept = "application/json",
            timeoutMs = 15_000,
        )
        if (res.code == 404 || res.code == 405) {
            val cmdRes = commandSaveAvatar(botId, normalized).getOrThrow()
            val parsedAv = parseAvatar(cmdRes.result?.get("avatar") as? JsonObject, normalized.color)
                ?: cmdRes.bot?.avatar
                ?: normalized
            return@runCatching BotModeModels.BotAvatarUpdateResult(
                botId = botId,
                avatar = parsedAv,
                bot = cmdRes.bot,
                state = cmdRes.state,
            )
        }
        parseAvatarUpdateResponse(res.isSuccessful, res.code, res.bodyString(), botId, normalized)
    }

    /**
     * 随机生成指定 Bot 形象（`PUT /botmode/api/avatar` `{ botId, random: true }`）。
     * 若远端旧版本返回 404/405，回落到 `bot.avatar.randomize` 命令。
     */
    suspend fun randomizeAvatar(botId: String): Result<BotModeModels.BotAvatarUpdateResult> = runCatching {
        val bodyObj = buildJsonObject {
            put("botId", botId)
            put("random", true)
        }
        val res = rpc.httpCall(
            method = "PUT",
            path = "/botmode/api/avatar",
            body = bodyObj.toString().toByteArray(Charsets.UTF_8),
            contentType = "application/json; charset=utf-8",
            accept = "application/json",
            timeoutMs = 15_000,
        )
        if (res.code == 404 || res.code == 405) {
            val cmdRes = commandRandomizeAvatar(botId).getOrThrow()
            val parsedAv = parseAvatar(cmdRes.result?.get("avatar") as? JsonObject)
                ?: cmdRes.bot?.avatar
                ?: BotModeModels.BotAvatarConfig()
            return@runCatching BotModeModels.BotAvatarUpdateResult(
                botId = botId,
                avatar = parsedAv,
                bot = cmdRes.bot,
                state = cmdRes.state,
            )
        }
        parseAvatarUpdateResponse(res.isSuccessful, res.code, res.bodyString(), botId, null)
    }

    /**
     * 获取内置 19 形象定义与 12 套黏土色板（`GET /botmode/api/avatar/catalog`）。
     */
    suspend fun fetchAvatarCatalog(): Result<BotModeModels.BotAvatarCatalogInfo> = runCatching {
        val res = rpc.httpCall(
            method = "GET",
            path = "/botmode/api/avatar/catalog",
            accept = "application/json",
            timeoutMs = 15_000,
        )
        val text = res.bodyString()
        if (!res.isSuccessful) {
            throw IllegalStateException(extractApiError(text) ?: "读取形象目录失败 (${res.code})")
        }
        val root = json.parseToJsonElement(text).jsonObject
        if (root["ok"]?.jsonPrimitive?.booleanOrNull != true) {
            throw IllegalStateException(root.str("error") ?: "形象目录接口返回异常")
        }
        val cat = root["catalog"] as? JsonObject ?: JsonObject(emptyMap())
        parseAvatarCatalog(cat)
    }

    suspend fun commandSaveAvatar(
        botId: String,
        avatar: BotModeModels.BotAvatarConfig,
    ): Result<BotModeModels.BotCommandResult> = command(
        type = "bot.avatar.save",
        payload = buildJsonObject {
            put("botId", botId)
            put("avatar", avatarToJson(normalizeAvatar(avatar)))
        },
    )

    suspend fun commandRandomizeAvatar(botId: String): Result<BotModeModels.BotCommandResult> = command(
        type = "bot.avatar.randomize",
        payload = buildJsonObject {
            put("botId", botId)
        },
    )

    suspend fun uploadImage(
        bytes: ByteArray,
        mediaType: String,
        name: String,
    ): Result<BotModeModels.UploadedBotImage> = runCatching {
        val encodedName = URLEncoder.encode(name.ifBlank { "image.jpg" }, "UTF-8")
        val res = rpc.httpCall(
            method = "POST",
            path = "/botmode/api/image",
            body = bytes,
            contentType = mediaType,
            extraHeaders = mapOf("x-botmode-image-name" to encodedName),
            accept = "application/json",
            timeoutMs = 30_000,
        )
        val text = res.bodyString()
        if (!res.isSuccessful) {
            throw IllegalStateException(extractApiError(text) ?: "图片上传失败 (${res.code})")
        }
        val root = json.parseToJsonElement(text).jsonObject
        if (root["ok"]?.jsonPrimitive?.booleanOrNull != true) {
            throw IllegalStateException(root.str("error") ?: "图片上传失败")
        }
        val att = root["attachment"] as? JsonObject
            ?: throw IllegalStateException("图片附件响应缺失")
        BotModeModels.UploadedBotImage(
            attachmentId = att.str("attachmentId") ?: att.str("id").orEmpty(),
            mediaType = att.str("mediaType") ?: mediaType,
            width = att.intAny("width") ?: 0,
            height = att.intAny("height") ?: 0,
            bytes = att.longAny("bytes") ?: 0L,
            name = att.str("name") ?: name,
        )
    }

    suspend fun command(
        type: String,
        payload: JsonObject = JsonObject(emptyMap()),
        timeoutMs: Long = 30_000,
        retryOnTransportError: Boolean = false,
    ): Result<BotModeModels.BotCommandResult> = runCatching {
        val bodyObj = buildJsonObject {
            put("type", type)
            payload.forEach { (k, v) -> put(k, v) }
        }
        // BOT 控制面命令（尤其是 bot.dispatch / room.send / bot.save / chat.create）大多非幂等：
        // 隧道抖动/502/504 时若传输层自动重发，会导致同一条消息发两遍或创建重复 BOT。
        val res = rpc.httpCall(
            method = "POST",
            path = "/botmode/api/command",
            body = bodyObj.toString().toByteArray(Charsets.UTF_8),
            contentType = "application/json; charset=utf-8",
            accept = "application/json",
            timeoutMs = timeoutMs,
            retryOnTransportError = retryOnTransportError,
        )
        val text = res.bodyString()
        if (!res.isSuccessful) {
            throw IllegalStateException(extractApiError(text) ?: "命令 $type 失败 (${res.code})")
        }
        val root = json.parseToJsonElement(text).jsonObject
        if (root["ok"]?.jsonPrimitive?.booleanOrNull != true) {
            throw IllegalStateException(root.str("error") ?: "命令 $type 执行失败")
        }
        val stateObj = root["state"] as? JsonObject ?: JsonObject(emptyMap())
        val resultObj = root["result"] as? JsonObject
        val botObj = resultObj?.get("bot") as? JsonObject
        BotModeModels.BotCommandResult(
            state = parseState(stateObj),
            result = resultObj,
            bot = botObj?.let(::parseBot),
        )
    }

    suspend fun saveBot(
        botId: String? = null,
        draft: BotModeModels.BotDraft,
    ): Result<BotModeModels.BotCommandResult> {
        val effectiveColor = draft.avatar?.color?.takeIf { it.isNotBlank() }
            ?: draft.color.ifBlank { "#4d6bfe" }
        val payload = buildJsonObject {
            if (!botId.isNullOrBlank()) put("botId", botId)
            put("draft", buildJsonObject {
                put("name", draft.name.trim())
                put("role", draft.role.trim())
                put("instructions", draft.instructions.trim())
                put("color", effectiveColor)
                put("sectionId", draft.sectionId.ifBlank { "general" })
                put("approvalPolicy", draft.approvalPolicy.ifBlank { "ask" })
                put("model", buildJsonObject {
                    put("provider", draft.model.provider.trim())
                    put("model", draft.model.model.trim())
                    put("reasoningEffort", draft.model.reasoningEffort.trim())
                })
                if (draft.avatar != null) {
                    put("avatar", avatarToJson(normalizeAvatar(draft.avatar)))
                }
                if (draft.avatarRandom) {
                    put("avatarRandom", true)
                }
            })
        }
        return command("bot.save", payload)
    }

    /**
     * 轻量切换单个 BOT 的模型绑定并持久化到 `dsh-bot`（走标准 `bot.save` 契约，兼容新旧网关）：
     * - `followDefault = true` 时显式提交三空串 `{ provider: "", model: "", reasoningEffort: "" }`，跟随 DSH 默认；
     * - 指定模型时显式提交 `provider / model / reasoningEffort`（切模型未传 effort 时显式传 `""` 避免继承旧模型的 effort）。
     */
    suspend fun saveBotModel(
        bot: BotModeModels.BotInfo,
        provider: String,
        model: String,
        reasoningEffort: String? = null,
        followDefault: Boolean = false,
    ): Result<BotModeModels.BotCommandResult> {
        val effProvider = if (followDefault) "" else provider.trim()
        val effModel = if (followDefault) "" else model.trim()
        val effReasoning = if (followDefault) "" else reasoningEffort?.trim().orEmpty()
        val payload = buildJsonObject {
            put("botId", bot.id)
            put("draft", buildJsonObject {
                put("name", bot.name.trim().ifBlank { bot.id })
                put("model", buildJsonObject {
                    put("provider", effProvider)
                    put("model", effModel)
                    put("reasoningEffort", effReasoning)
                })
            })
        }
        return command("bot.save", payload)
    }

    /** 切换单个 BOT 的工具审批策略（`ask` / `always` / `never`）并持久化到 `dsh-bot`。 */
    suspend fun saveBotApprovalPolicy(
        bot: BotModeModels.BotInfo,
        approvalPolicy: String,
    ): Result<BotModeModels.BotCommandResult> {
        val normalized = BotModeModelSync.normalizeApprovalPolicy(approvalPolicy)
        val payload = buildJsonObject {
            put("botId", bot.id)
            put("draft", buildJsonObject {
                put("name", bot.name.trim().ifBlank { bot.id })
                put("approvalPolicy", normalized)
            })
        }
        return command("bot.save", payload)
    }

    suspend fun deleteBot(botId: String): Result<BotModeModels.BotCommandResult> =
        command("bot.delete", buildJsonObject { put("botId", botId) })

    suspend fun dispatchBot(
        botId: String,
        text: String,
        images: List<BotModeModels.UploadedBotImage> = emptyList(),
        mode: String? = null,
        requestId: String? = null,
        chatId: String? = null,
        source: String = "chat",
    ): Result<BotModeModels.BotCommandResult> {
        val payload = buildDispatchBotPayload(
            botId = botId,
            text = text,
            images = images,
            mode = mode,
            requestId = requestId,
            chatId = chatId,
            source = source,
        )
        return command("bot.dispatch", payload)
    }

    internal fun buildDispatchBotPayload(
        botId: String,
        text: String,
        images: List<BotModeModels.UploadedBotImage> = emptyList(),
        mode: String? = null,
        requestId: String? = null,
        chatId: String? = null,
        source: String = "chat",
    ): JsonObject = buildJsonObject {
        put("botId", botId)
        put("text", text)
        val normalizedMode = mode?.trim()?.lowercase()
        if (normalizedMode == "steer" || normalizedMode == "queue") {
            put("mode", normalizedMode)
        }
        val cleanReqId = requestId?.trim().orEmpty()
        if (cleanReqId.isNotBlank()) {
            put("requestId", cleanReqId)
        }
        val cleanChatId = chatId?.trim().orEmpty()
        if (cleanChatId.isNotBlank() && cleanChatId != "primary") {
            put("chatId", cleanChatId)
        }
        val cleanSource = source.trim()
        if (cleanSource.isNotBlank()) {
            put("source", cleanSource)
        }
        if (images.isNotEmpty()) {
            put("images", buildJsonArray {
                images.forEach { img ->
                    add(buildJsonObject {
                        put("attachmentId", img.attachmentId)
                        put("mediaType", img.mediaType)
                        // 完整引用必须带上宽高与字节数：服务端按 ref 逐字段校验图片对象，
                        // 缺 width/height/bytes 会被判 metadata 不一致（ATTACHMENT_CORRUPT），
                        // 并让该消息永久污染这条会话。
                        if (img.width > 0) put("width", img.width)
                        if (img.height > 0) put("height", img.height)
                        if (img.bytes > 0L) put("bytes", img.bytes)
                        if (img.name.isNotBlank()) put("name", img.name)
                    })
                }
            })
        }
    }

    suspend fun stopBot(botId: String): Result<BotModeModels.BotCommandResult> =
        command("bot.stop", buildJsonObject { put("botId", botId) })

    // ---- 会话内容归档 / 删除（记忆保留） ----------------------------------
    // 对接 dsh-quay-bot 的 chat.* 命令，聊天记录与 Bot 记忆完全分离。

    /** 列出某 BOT 的会话槽位与归档记录。旧版插件返回 404 时回落到空列表。 */
    suspend fun fetchChats(botId: String): Result<BotModeModels.BotChatsInfo> = runCatching {
        val qBot = java.net.URLEncoder.encode(botId, "UTF-8")
        val res = rpc.httpCall(
            method = "GET",
            path = "/botmode/api/chats?botId=$qBot",
            accept = "application/json",
            timeoutMs = 15_000,
        )
        val text = res.bodyString()
        if (res.code == 404) {
            return@runCatching BotModeModels.BotChatsInfo(botId = botId)
        }
        if (!res.isSuccessful) {
            throw IllegalStateException(extractApiError(text) ?: "读取会话列表失败 (${res.code})")
        }
        val root = json.parseToJsonElement(text).jsonObject
        if (root["ok"]?.jsonPrimitive?.booleanOrNull != true) {
            throw IllegalStateException(root.str("error") ?: "会话接口返回异常")
        }
        val chats = (root["chats"] as? kotlinx.serialization.json.JsonArray).orEmpty()
            .mapNotNull { it as? JsonObject }.map(::parseChatSlot)
        val archives = (root["archives"] as? kotlinx.serialization.json.JsonArray).orEmpty()
            .mapNotNull { it as? JsonObject }.map(::parseChatArchive)
        BotModeModels.BotChatsInfo(
            botId = root.str("botId") ?: botId,
            chats = chats,
            archives = archives,
        )
    }

    private fun parseChatSlot(o: JsonObject) = BotModeModels.ChatSlot(
        id = o.str("id") ?: "",
        kind = o.str("kind") ?: "primary",
        title = o.str("title") ?: "",
        sessionId = o.str("sessionId") ?: "",
        createdAt = o.str("createdAt") ?: "",
        updatedAt = o.str("updatedAt") ?: "",
        archived = o.boolAny("archived") == true,
    )

    private fun parseChatArchive(o: JsonObject) = BotModeModels.ChatArchive(
        kind = o.str("kind") ?: "archive",
        botId = o.str("botId") ?: "",
        chatId = o.str("chatId") ?: "",
        sessionId = o.str("sessionId") ?: "",
        title = o.str("title") ?: "",
        archivedAt = o.str("archivedAt") ?: "",
        deletedAt = o.str("deletedAt") ?: "",
        stamp = o.str("stamp") ?: "",
        count = o.intAny("count") ?: 0,
    )

    /** 归档某会话的聊天内容（History 保存在宿主 archives/，记忆保留）。 */
    suspend fun archiveChat(botId: String, chatId: String = "primary"): Result<BotModeModels.BotCommandResult> =
        command("chat.archive", buildJsonObject {
            put("botId", botId)
            put("chatId", chatId)
        })

    /** 删除某会话的聊天内容（记忆保留）。 */
    suspend fun deleteChat(botId: String, chatId: String = "primary"): Result<BotModeModels.BotCommandResult> =
        command("chat.delete", buildJsonObject {
            put("botId", botId)
            put("chatId", chatId)
        })

    /** 新建该 BOT 的子会话。 */
    suspend fun createChat(botId: String, title: String = ""): Result<BotModeModels.BotCommandResult> =
        command("chat.create", buildJsonObject {
            put("botId", botId)
            put("title", title)
        })

    /** 删除一条归档 / 删除记录。 */
    suspend fun deleteChatArchive(
        botId: String,
        chatId: String,
        stamp: String,
    ): Result<BotModeModels.BotCommandResult> = command("chat.archive.delete", buildJsonObject {
        put("botId", botId)
        put("chatId", chatId)
        put("stamp", stamp)
    })

    suspend fun saveRoom(
        roomId: String? = null,
        draft: BotModeModels.BotRoomDraft,
    ): Result<BotModeModels.BotCommandResult> = command("room.save", buildJsonObject {
        if (!roomId.isNullOrBlank()) put("roomId", roomId)
        put("draft", buildJsonObject {
            put("name", draft.name.trim())
            put("memberIds", buildJsonArray { draft.memberIds.forEach { add(JsonPrimitive(it)) } })
            put("mode", draft.mode.ifBlank { "auto" })
            put("leadBotId", draft.leadBotId.trim())
            put("purpose", draft.purpose.trim())
            if (draft.notes.isNotBlank()) put("notes", draft.notes.trim())
            if (draft.workDir.isNotBlank()) put("workDir", draft.workDir.trim())
            put("color", draft.color.ifBlank { "#d97706" })
        })
    })

    suspend fun deleteRoom(roomId: String): Result<BotModeModels.BotCommandResult> =
        command("room.delete", buildJsonObject { put("roomId", roomId) })

    suspend fun sendRoom(roomId: String, text: String): Result<BotModeModels.BotCommandResult> =
        command("room.send", buildJsonObject {
            put("roomId", roomId)
            put("text", text)
        })

    suspend fun controlRoom(roomId: String, action: String): Result<BotModeModels.BotCommandResult> =
        command("room.control", buildJsonObject {
            put("roomId", roomId)
            put("action", action)
        })

    suspend fun screenStart(botId: String): Result<BotModeModels.BotCommandResult> =
        command("screen.start", buildJsonObject { put("botId", botId) }, timeoutMs = 180_000)

    suspend fun probeScreenMirrors(timeoutMs: Int = 3500): Result<BotModeModels.BotCommandResult> =
        command(
            type = "screen.mirrors.probe",
            payload = buildJsonObject { put("timeoutMs", timeoutMs) },
            timeoutMs = 15_000,
        )

    suspend fun setupScreenVm(): Result<BotModeModels.BotCommandResult> =
        command(
            type = "screen.vm.setup",
            payload = JsonObject(emptyMap()),
            timeoutMs = 180_000,
        )

    suspend fun screenStop(botId: String): Result<BotModeModels.BotCommandResult> =
        command("screen.stop", buildJsonObject { put("botId", botId) })

    suspend fun screenFreeze(botId: String): Result<BotModeModels.BotCommandResult> =
        command("screen.freeze", buildJsonObject { put("botId", botId) })

    suspend fun screenThaw(botId: String): Result<BotModeModels.BotCommandResult> =
        command("screen.thaw", buildJsonObject { put("botId", botId) })

    suspend fun screenTakeover(botId: String, reason: String = "human"): Result<BotModeModels.BotCommandResult> =
        command("screen.takeover", buildJsonObject {
            put("botId", botId)
            put("reason", reason)
        }, timeoutMs = 30_000)

    suspend fun screenRelease(botId: String): Result<BotModeModels.BotCommandResult> =
        command("screen.release", buildJsonObject { put("botId", botId) })

    suspend fun screenBrake(botId: String): Result<BotModeModels.BotCommandResult> =
        command("screen.brake", buildJsonObject { put("botId", botId) })

    suspend fun screenPreview(
        botId: String,
        cached: Boolean = true,
    ): Result<BotModeModels.BotScreenPreviewFrame> = runCatching {
        val qBot = URLEncoder.encode(botId, "UTF-8")
        val cFlag = if (cached) "1" else "0"
        val ts = System.currentTimeMillis()
        val res = rpc.httpCall(
            method = "GET",
            path = "/botmode/api/screen/preview?botId=$qBot&cached=$cFlag&t=$ts",
            accept = "image/*",
            timeoutMs = 10_000,
        )
        if (!res.isSuccessful) {
            val msg = extractApiError(res.bodyString()) ?: "preview ${res.code}"
            throw ScreenStatusException(res.code, msg)
        }
        BotModeModels.BotScreenPreviewFrame(
            bytes = res.bodyBytes,
            width = res.header("x-screen-width")?.toIntOrNull() ?: 1280,
            height = res.header("x-screen-height")?.toIntOrNull() ?: 720,
            pointerX = res.header("x-pointer-x")?.toIntOrNull(),
            pointerY = res.header("x-pointer-y")?.toIntOrNull(),
            frozen = res.header("x-screen-frozen") == "true",
        )
    }

    /**
     * 打开虚拟屏脏块增量流（`GET /botmode/api/screen/stream?botId=..&bin=1&fmt=webp`）。
     *
     * 服务端只推变化的 32×32 块，实测 6 秒 46 帧、平均 2.4KB/帧；整帧轮询是 60KB/帧、
     * 受 RTT + delay 叠加只有 3fps 左右，这就是接管画面卡顿的主因。
     * 返回的 response 是长驻的，调用方负责读 body 并 close。
     */
    suspend fun screenTileStream(
        botId: String,
        fmt: String = "webp",
        bin: Boolean = true,
        readTimeoutMs: Long = 8_000,
    ): Response? {
        val qBot = URLEncoder.encode(botId, "UTF-8")
        val qBin = if (bin) "1" else "0"
        return rpc.openRawStream(
            path = "/botmode/api/screen/stream?botId=$qBot&bin=$qBin&fmt=$fmt",
            accept = if (bin) "application/octet-stream" else "application/json",
            readTimeoutMs = readTimeoutMs,
        )
    }

    /**
     * 打开虚拟屏 WebSocket 双向流（画面下行 + 输入上行同一条连接）。
     * 服务端插件在 /botmode/api/screen/ws 提供 upgrade 代理，直连 Python 网关。
     */
    fun openScreenWs(
        botId: String,
        onFrame: (Dsh1.Frame) -> Unit,
        onState: (Boolean) -> Unit = {},
        onError: (String) -> Unit = {},
    ): ScreenWsStream {
        val qBot = URLEncoder.encode(botId, "UTF-8")
        // 入口跟随主机连接方式：SSH → 隧道直通网关；网关 → 填写地址 + /gw/*。两者同浏览器协议。
        val url = streamUrlProvider?.invoke(botId)
            ?: rpc.wsUrl("/botmode/api/screen/ws?botId=$qBot&fmt=webp")
        // Host fence + signed cookie 由 DshRpc.wsAuth 注入；这里用空 headers 占位，
        // 实际在 ScreenWsStream.connect() 里通过 headers 传入（见下方 headersOf）。
        val stream = ScreenWsStream(
            client = rpc.newStreamWsClient(),
            wsUrl = url,
            headers = rpc.wsHeaders(),
            onFrame = onFrame,
            onState = onState,
            onError = onError,
            e2eSession = rpc.e2eSession,
        )
        stream.connect()
        return stream
    }

    internal suspend fun fetchHostScreenState(): Result<BotModeModels.HostScreenInfo> = runCatching {
        val res = rpc.httpCall("GET", "/botmode/api/host-screen/state", accept = "application/json", timeoutMs = 8_000)
        val text = res.bodyString()
        if (!res.isSuccessful) {
            throw IllegalStateException(extractApiError(text) ?: "HTTP ${res.code}")
        }
        val root = json.parseToJsonElement(text).jsonObject
        parseHostScreenInfo(root)
    }

    internal suspend fun setHostScreenEnabled(enabled: Boolean): Result<BotModeModels.HostScreenInfo> = runCatching {
        val res = rpc.httpCall(
            method = "PUT",
            path = "/botmode/api/host-screen/config",
            body = buildJsonObject { put("enabled", enabled) }.toString().toByteArray(Charsets.UTF_8),
            contentType = "application/json",
            accept = "application/json",
            timeoutMs = 10_000,
        )
        val text = res.bodyString()
        if (!res.isSuccessful) {
            throw IllegalStateException(extractApiError(text) ?: "HTTP ${res.code}")
        }
        val root = json.parseToJsonElement(text).jsonObject
        parseHostScreenInfo(root)
    }

    internal suspend fun takeoverHostScreen(clientId: String, force: Boolean = false): Result<BotModeModels.HostScreenInfo> = runCatching {
        val res = rpc.httpCall(
            method = "POST",
            path = "/botmode/api/host-screen/takeover",
            body = buildJsonObject {
                put("clientId", clientId)
                put("label", android.os.Build.MODEL ?: "Android")
                put("force", force)
            }.toString().toByteArray(Charsets.UTF_8),
            contentType = "application/json",
            accept = "application/json",
            timeoutMs = 8_000,
        )
        val text = res.bodyString()
        val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
        if (res.code == 409) {
            val holderLbl = (root?.get("holder") as? JsonObject)?.str("label") ?: "其他端"
            throw ScreenStatusException(409, "当前由「$holderLbl」接管中")
        }
        if (!res.isSuccessful) {
            throw IllegalStateException(extractApiError(text) ?: "HTTP ${res.code}")
        }
        val stateObj = root?.get("state") as? JsonObject ?: root ?: JsonObject(emptyMap())
        parseHostScreenInfo(stateObj)
    }

    internal suspend fun releaseHostScreen(clientId: String): Result<BotModeModels.HostScreenInfo> = runCatching {
        val res = rpc.httpCall(
            method = "POST",
            path = "/botmode/api/host-screen/release",
            body = buildJsonObject { put("clientId", clientId) }.toString().toByteArray(Charsets.UTF_8),
            contentType = "application/json",
            accept = "application/json",
            timeoutMs = 8_000,
        )
        val text = res.bodyString()
        if (!res.isSuccessful) {
            throw IllegalStateException(extractApiError(text) ?: "HTTP ${res.code}")
        }
        val root = json.parseToJsonElement(text).jsonObject
        val stateObj = root["state"] as? JsonObject ?: root
        parseHostScreenInfo(stateObj)
    }

    internal fun openHostScreenWs(
        clientId: String,
        onStateChange: (HostScreenStreamState) -> Unit,
    ): HostScreenWsStream {
        val qId = URLEncoder.encode(clientId, "UTF-8")
        val qLbl = URLEncoder.encode(android.os.Build.MODEL ?: "Android", "UTF-8")
        val url = rpc.wsUrl("/botmode/api/host-screen/ws?clientId=$qId&label=$qLbl")
        val stream = HostScreenWsStream(
            client = rpc.newStreamWsClient(),
            wsUrl = url,
            headers = rpc.wsHeaders(),
            clientId = clientId,
            onStateChange = onStateChange,
            e2eSession = rpc.e2eSession,
        )
        stream.connect()
        return stream
    }

    private fun parseHostScreenInfo(hs: JsonObject): BotModeModels.HostScreenInfo {
        val holder = hs["holder"] as? JsonObject
        val stream = hs["stream"] as? JsonObject
        return BotModeModels.HostScreenInfo(
            enabled = hs["enabled"]?.jsonPrimitive?.booleanOrNull == true,
            available = hs["available"]?.jsonPrimitive?.booleanOrNull == true,
            running = hs["running"]?.jsonPrimitive?.booleanOrNull == true,
            platform = hs.str("platform").orEmpty(),
            viewers = hs["viewers"]?.jsonPrimitive?.intOrNull ?: 0,
            holderClientId = holder?.str("clientId").orEmpty(),
            holderLabel = holder?.str("label").orEmpty(),
            activeCodec = stream?.str("activeCodec").orEmpty(),
            hw = stream?.get("hw")?.jsonPrimitive?.booleanOrNull == true,
            width = stream?.get("width")?.jsonPrimitive?.intOrNull ?: 0,
            height = stream?.get("height")?.jsonPrimitive?.intOrNull ?: 0,
            fps = stream?.get("fps")?.jsonPrimitive?.intOrNull ?: 30,
        )
    }

    /**
     * 启动一个宿主 PTY 终端会话（`terminal.start`），工作目录由宿主按 Bot 工作区解析。
     * 该会话与虚拟屏完全无关，只通过 `/botmode/api/terminal/ws` 文本流交互。
     */
    suspend fun terminalStart(
        botId: String,
        cols: Int,
        rows: Int,
    ): Result<BotModeModels.BotTerminalSession> = runCatching {
        val res = command(
            "terminal.start",
            buildJsonObject {
                put("botId", botId)
                put("cols", cols.coerceIn(20, 400))
                put("rows", rows.coerceIn(5, 200))
            },
        ).getOrThrow()
        val result = res.result
        if (result != null && result["ok"]?.jsonPrimitive?.booleanOrNull == false) {
            throw IllegalStateException(result.str("error") ?: "终端启动失败")
        }
        val sessionId = result?.strAny("sessionId", "session_id").orEmpty()
        if (sessionId.isBlank()) {
            throw IllegalStateException("终端启动失败：宿主未返回会话 ID")
        }
        BotModeModels.BotTerminalSession(
            sessionId = sessionId,
            cwd = result?.strAny("cwd", "workdir", "dir").orEmpty(),
            cols = result?.intAny("cols") ?: cols,
            rows = result?.intAny("rows") ?: rows,
            wsUrl = result?.strAny("wsUrl", "ws_url").orEmpty(),
        )
    }

    /** 停止指定终端会话；sessionId 为空时停止该 Bot 的全部终端会话。 */
    suspend fun terminalStop(
        botId: String,
        sessionId: String? = null,
    ): Result<Unit> = runCatching {
        val res = command(
            "terminal.stop",
            buildJsonObject {
                put("botId", botId)
                if (!sessionId.isNullOrBlank()) put("sessionId", sessionId)
            },
        ).getOrThrow()
        val result = res.result
        if (result != null && result["ok"]?.jsonPrimitive?.booleanOrNull == false) {
            throw IllegalStateException(result.str("error") ?: "终端停止失败")
        }
    }

    /**
     * 打开宿主 PTY 的 WebSocket 文本流：走 DSH 同源 `/botmode/api/terminal/ws`，
     * 自动携带 Host fence + signed cookie，并在端到端加密连接下走密文桥。
     */
    fun openTerminalWs(
        botId: String,
        sessionId: String,
        cols: Int,
        rows: Int,
        callbacks: TerminalWsCallbacks,
    ): TerminalWsStream {
        val qBot = URLEncoder.encode(botId, "UTF-8")
        val qSid = URLEncoder.encode(sessionId, "UTF-8")
        val url = rpc.wsUrl(
            "/botmode/api/terminal/ws?botId=$qBot&sessionId=$qSid&cols=${cols.coerceIn(20, 400)}&rows=${rows.coerceIn(5, 200)}",
        )
        val stream = TerminalWsStream(
            client = rpc.newStreamWsClient(),
            wsUrl = url,
            headers = rpc.wsHeaders(),
            callbacks = callbacks,
            e2eSession = rpc.e2eSession,
        )
        stream.connect()
        return stream
    }

    suspend fun screenHumanInput(botId: String, input: JsonObject): Result<Unit> = runCatching {
        val body = buildJsonObject {
            put("botId", botId)
            put("input", input)
        }.toString().toByteArray(Charsets.UTF_8)
        val res = rpc.httpCall(
            method = "POST",
            path = "/botmode/api/screen/input",
            body = body,
            contentType = "application/json; charset=utf-8",
            accept = "application/json",
            timeoutMs = 15_000,
        )
        if (res.code == 404) {
            command("screen.human_input", buildJsonObject {
                put("botId", botId)
                put("input", input)
            }).getOrThrow()
            return@runCatching
        }
        val text = res.bodyString()
        if (!res.isSuccessful) {
            throw IllegalStateException(extractApiError(text) ?: "输入发送失败 (${res.code})")
        }
        val root = json.parseToJsonElement(text).jsonObject
        if (root["ok"]?.jsonPrimitive?.booleanOrNull != true) {
            throw IllegalStateException(root.str("error") ?: "输入发送失败")
        }
    }

    suspend fun screenListFiles(botId: String): Result<List<BotModeModels.BotScreenFile>> = runCatching {
        val qBot = URLEncoder.encode(botId, "UTF-8")
        val res = rpc.httpCall("GET", "/botmode/api/screen/files?botId=$qBot", accept = "application/json")
        val text = res.bodyString()
        if (!res.isSuccessful) throw IllegalStateException(extractApiError(text) ?: "HTTP ${res.code}")
        val root = json.parseToJsonElement(text).jsonObject
        (root["files"] as? JsonArray).orEmpty().mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val name = obj.str("name") ?: return@mapNotNull null
            BotModeModels.BotScreenFile(
                name = name,
                size = obj["size"]?.jsonPrimitive?.longOrNull ?: 0L,
                mtime = obj["mtime"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
            )
        }
    }

    suspend fun screenUploadFile(
        botId: String,
        name: String,
        bytes: ByteArray,
        mimeType: String = "application/octet-stream",
    ): Result<Unit> = runCatching {
        val qBot = URLEncoder.encode(botId, "UTF-8")
        val qName = URLEncoder.encode(name.ifBlank { "upload.bin" }, "UTF-8")
        val res = rpc.httpCall(
            method = "POST",
            path = "/botmode/api/screen/files?botId=$qBot&name=$qName",
            body = bytes,
            contentType = mimeType.ifBlank { "application/octet-stream" },
            extraHeaders = mapOf("x-file-name" to qName),
            accept = "application/json",
            timeoutMs = 30_000,
        )
        if (!res.isSuccessful) {
            throw IllegalStateException(extractApiError(res.bodyString()) ?: "文件上传失败 (${res.code})")
        }
    }

    suspend fun screenDownloadFile(botId: String, name: String): Result<ByteArray> = runCatching {
        val qBot = URLEncoder.encode(botId, "UTF-8")
        val qName = URLEncoder.encode(name, "UTF-8")
        val res = rpc.httpCall(
            method = "GET",
            path = "/botmode/api/screen/file?botId=$qBot&name=$qName",
            accept = "*/*",
            timeoutMs = 30_000,
        )
        if (!res.isSuccessful) {
            throw IllegalStateException(extractApiError(res.bodyString()) ?: "下载失败 (${res.code})")
        }
        res.bodyBytes
    }

    suspend fun screenDeleteFile(botId: String, name: String): Result<Unit> = runCatching {
        val qBot = URLEncoder.encode(botId, "UTF-8")
        val qName = URLEncoder.encode(name, "UTF-8")
        val res = rpc.httpCall(
            method = "DELETE",
            path = "/botmode/api/screen/file?botId=$qBot&name=$qName",
            accept = "application/json",
        )
        if (!res.isSuccessful) {
            throw IllegalStateException(extractApiError(res.bodyString()) ?: "删除失败 (${res.code})")
        }
    }

    // =========================================================================
    // 产物网关收发接口（`/botmode/api/artifacts*`）
    // =========================================================================

    /**
     * 列出经网关/Host 合并的 Agent 回复产物与交付物（`GET /botmode/api/artifacts`）。
     */
    suspend fun listArtifacts(
        botId: String? = null,
        roomId: String? = null,
        kind: String? = null,
        limit: Int = 100,
    ): Result<List<BotModeModels.BotArtifact>> = runCatching {
        val params = buildList {
            if (!botId.isNullOrBlank()) add("botId=${URLEncoder.encode(botId.trim(), "UTF-8")}")
            if (!roomId.isNullOrBlank()) add("roomId=${URLEncoder.encode(roomId.trim(), "UTF-8")}")
            if (!kind.isNullOrBlank()) add("kind=${URLEncoder.encode(kind.trim(), "UTF-8")}")
            add("limit=${limit.coerceIn(1, 500)}")
        }
        val query = if (params.isEmpty()) "" else "?${params.joinToString("&")}"
        val res = rpc.httpCall(
            method = "GET",
            path = "/botmode/api/artifacts$query",
            accept = "application/json",
            timeoutMs = 15_000,
        )
        val text = res.bodyString()
        if (!res.isSuccessful) {
            throw IllegalStateException(extractApiError(text) ?: "读取产物列表失败 (${res.code})")
        }
        val root = json.parseToJsonElement(text).jsonObject
        if (root["ok"]?.jsonPrimitive?.booleanOrNull == false) {
            throw IllegalStateException(root.str("error") ?: "产物列表接口返回异常")
        }
        val arr = (root["artifacts"] as? JsonArray)
            ?: (root["items"] as? JsonArray)
            ?: return@runCatching emptyList()
        arr.mapNotNull { el -> (el as? JsonObject)?.let(::parseArtifact) }
    }

    /**
     * 通过 JSON 发布/同步产物到网关（支持文本/Base64 内容或工作区安全 `filePath` 懒同步）：
     * `POST /botmode/api/artifacts` (`application/json`)。
     */
    suspend fun publishArtifactJson(
        botId: String,
        title: String = "",
        filename: String = "",
        kind: String = "artifact",
        artifactType: String = "",
        mimeType: String = "",
        content: String? = null,
        encoding: String = "utf-8",
        filePath: String? = null,
        roomId: String? = null,
        roomName: String? = null,
        messageId: String? = null,
        artifactId: String? = null,
    ): Result<BotModeModels.BotArtifact> = runCatching {
        val bodyObj = buildJsonObject {
            put("botId", botId)
            if (!artifactId.isNullOrBlank()) put("artifactId", artifactId)
            if (title.isNotBlank()) put("title", title)
            if (filename.isNotBlank()) put("filename", filename)
            if (kind.isNotBlank()) put("kind", kind)
            if (artifactType.isNotBlank()) put("artifactType", artifactType)
            if (mimeType.isNotBlank()) put("mimeType", mimeType)
            if (content != null) {
                put("content", content)
                put("encoding", encoding.ifBlank { "utf-8" })
            }
            if (!filePath.isNullOrBlank()) put("filePath", filePath)
            if (!roomId.isNullOrBlank()) put("roomId", roomId)
            if (!roomName.isNullOrBlank()) put("roomName", roomName)
            if (!messageId.isNullOrBlank()) put("messageId", messageId)
        }
        val res = rpc.httpCall(
            method = "POST",
            path = "/botmode/api/artifacts",
            body = bodyObj.toString().toByteArray(Charsets.UTF_8),
            contentType = "application/json; charset=utf-8",
            accept = "application/json",
            timeoutMs = 30_000,
        )
        val text = res.bodyString()
        if (!res.isSuccessful) {
            throw IllegalStateException(extractApiError(text) ?: "发布产物失败 (${res.code})")
        }
        val root = json.parseToJsonElement(text).jsonObject
        if (root["ok"]?.jsonPrimitive?.booleanOrNull == false) {
            throw IllegalStateException(root.str("error") ?: "发布产物失败")
        }
        val artObj = (root["artifact"] as? JsonObject) ?: root
        parseArtifact(artObj) ?: throw IllegalStateException("产物响应缺少 id")
    }

    /**
     * 通过原始二进制体上传产物并同步到网关（`POST /botmode/api/artifacts` + `X-File-Name`）。
     */
    suspend fun publishArtifactBytes(
        botId: String,
        filename: String,
        bytes: ByteArray,
        mimeType: String = "application/octet-stream",
        title: String = "",
        kind: String = "file",
        roomId: String? = null,
    ): Result<BotModeModels.BotArtifact> = runCatching {
        val safeName = filename.trim().ifBlank { "artifact.bin" }
        val encodedName = URLEncoder.encode(safeName, "UTF-8")
        val params = buildList {
            add("botId=${URLEncoder.encode(botId.trim(), "UTF-8")}")
            add("filename=$encodedName")
            if (title.isNotBlank()) add("title=${URLEncoder.encode(title.trim(), "UTF-8")}")
            if (kind.isNotBlank()) add("kind=${URLEncoder.encode(kind.trim(), "UTF-8")}")
            if (!roomId.isNullOrBlank()) add("roomId=${URLEncoder.encode(roomId.trim(), "UTF-8")}")
        }
        val res = rpc.httpCall(
            method = "POST",
            path = "/botmode/api/artifacts?${params.joinToString("&")}",
            body = bytes,
            contentType = mimeType.ifBlank { "application/octet-stream" },
            extraHeaders = mapOf("x-file-name" to encodedName),
            accept = "application/json",
            timeoutMs = 60_000,
        )
        val text = res.bodyString()
        if (!res.isSuccessful) {
            throw IllegalStateException(extractApiError(text) ?: "上传产物失败 (${res.code})")
        }
        val root = json.parseToJsonElement(text).jsonObject
        if (root["ok"]?.jsonPrimitive?.booleanOrNull == false) {
            throw IllegalStateException(root.str("error") ?: "上传产物失败")
        }
        val artObj = (root["artifact"] as? JsonObject) ?: root
        parseArtifact(artObj) ?: throw IllegalStateException("上传产物响应缺少 id")
    }

    /**
     * 通过网关下载单个产物文件流（`GET /botmode/api/artifacts/download?id=...`，
     * 支持 HTTP `Range` 断点续传与 RFC 5987 中文文件名解析，兼容 `/botmode/api/artifacts/{id}/download`）。
     */
    suspend fun downloadArtifact(
        artifactId: String,
        botId: String? = null,
        inline: Boolean = false,
        filename: String? = null,
        rangeHeader: String? = null,
        /** 大文件下载进度回调（received, total）；total 未知时为 0。 */
        onProgress: (suspend (Long, Long) -> Unit)? = null,
    ): Result<BotModeModels.DownloadedArtifact> = runCatching {
        val qId = URLEncoder.encode(artifactId.trim(), "UTF-8")
        val params = buildList {
            add("id=$qId")
            if (!botId.isNullOrBlank()) add("botId=${URLEncoder.encode(botId.trim(), "UTF-8")}")
            if (inline) add("inline=1")
            if (!filename.isNullOrBlank()) add("filename=${URLEncoder.encode(filename.trim(), "UTF-8")}")
        }
        val extraHdrs = if (!rangeHeader.isNullOrBlank()) mapOf("Range" to rangeHeader.trim()) else emptyMap()
        suspend fun fetch(path: String) = if (onProgress != null) {
            rpc.httpCallStreaming(
                method = "GET",
                path = path,
                extraHeaders = extraHdrs,
                accept = "*/*",
                timeoutMs = 600_000,
                onProgress = onProgress,
            )
        } else {
            rpc.httpCall(
                method = "GET",
                path = path,
                extraHeaders = extraHdrs,
                accept = "*/*",
                timeoutMs = 60_000,
            )
        }
        var res = fetch("/botmode/api/artifacts/download?${params.joinToString("&")}")
        if (res.code == 404) {
            val restParams = params.drop(1)
            val restQuery = if (restParams.isEmpty()) "" else "?${restParams.joinToString("&")}"
            res = fetch("/botmode/api/artifacts/$qId/download$restQuery")
        }
        if (res.code !in 200..299) {
            throw IllegalStateException(extractApiError(res.bodyString()) ?: "下载产物失败 (${res.code})")
        }
        val resolvedName = parseContentDispositionFilename(res.header("content-disposition"))
            ?: filename?.takeIf { it.isNotBlank() }
            ?: "$artifactId.bin"
        BotModeModels.DownloadedArtifact(
            artifactId = res.header("x-artifact-id")?.takeIf { it.isNotBlank() } ?: artifactId,
            botId = res.header("x-bot-id")?.takeIf { it.isNotBlank() } ?: botId.orEmpty(),
            filename = resolvedName,
            mimeType = res.contentType.substringBefore(';').trim().ifBlank { "application/octet-stream" },
            bytes = res.bodyBytes,
            sha256 = res.header("x-artifact-sha256").orEmpty(),
            source = res.header("x-artifact-source").orEmpty(),
            kind = res.header("x-artifact-kind").orEmpty(),
            artifactType = res.header("x-artifact-type").orEmpty(),
            isPartial = res.code == 206,
        )
    }

    /**
     * 通过网关批量打包多个产物为 ZIP 下载（`POST /botmode/api/artifacts/bundle`，含 `manifest.json`）。
     */
    suspend fun downloadArtifactsBundle(
        ids: List<String> = emptyList(),
        botId: String? = null,
        roomId: String? = null,
        filename: String = "agent-artifacts.zip",
        onProgress: (suspend (Long, Long) -> Unit)? = null,
    ): Result<BotModeModels.DownloadedArtifact> = runCatching {
        val bodyObj = buildJsonObject {
            if (ids.isNotEmpty()) {
                put("ids", buildJsonArray { ids.forEach { add(JsonPrimitive(it)) } })
                put("artifact_ids", buildJsonArray { ids.forEach { add(JsonPrimitive(it)) } })
            }
            if (!botId.isNullOrBlank()) put("botId", botId.trim())
            if (!roomId.isNullOrBlank()) put("roomId", roomId.trim())
            if (filename.isNotBlank()) put("filename", filename.trim())
        }
        val bodyBytes = bodyObj.toString().toByteArray(Charsets.UTF_8)
        val res = if (onProgress != null) {
            rpc.httpCallStreaming(
                method = "POST",
                path = "/botmode/api/artifacts/bundle",
                body = bodyBytes,
                contentType = "application/json; charset=utf-8",
                accept = "application/zip, */*",
                timeoutMs = 600_000,
                onProgress = onProgress,
            )
        } else {
            rpc.httpCall(
                method = "POST",
                path = "/botmode/api/artifacts/bundle",
                body = bodyBytes,
                contentType = "application/json; charset=utf-8",
                accept = "application/zip, */*",
                timeoutMs = 90_000,
            )
        }
        if (!res.isSuccessful) {
            throw IllegalStateException(extractApiError(res.bodyString()) ?: "打包下载产物失败 (${res.code})")
        }
        val resolvedName = parseContentDispositionFilename(res.header("content-disposition"))
            ?: filename.ifBlank { "agent-artifacts.zip" }
        BotModeModels.DownloadedArtifact(
            artifactId = "bundle",
            botId = botId.orEmpty(),
            filename = resolvedName,
            mimeType = res.contentType.substringBefore(';').trim().ifBlank { "application/zip" },
            bytes = res.bodyBytes,
            source = res.header("x-artifact-source").orEmpty().ifBlank { "gateway" },
            kind = "bundle",
            artifactType = "zip",
        )
    }

    /**
     * 删除网关与 Host 索引中的产物（`DELETE /botmode/api/artifacts?id=...`，404/405 回落 `artifact.delete` 命令）。
     */
    suspend fun deleteArtifact(artifactId: String, botId: String? = null): Result<Unit> = runCatching {
        val qId = URLEncoder.encode(artifactId.trim(), "UTF-8")
        val qBot = botId?.trim()?.takeIf { it.isNotEmpty() }?.let { "&botId=${URLEncoder.encode(it, "UTF-8")}" }.orEmpty()
        val res = rpc.httpCall(
            method = "DELETE",
            path = "/botmode/api/artifacts?id=$qId$qBot",
            accept = "application/json",
            timeoutMs = 15_000,
        )
        if (res.code == 404 || res.code == 405) {
            commandDeleteArtifact(artifactId, botId).getOrThrow()
            return@runCatching
        }
        if (!res.isSuccessful) {
            throw IllegalStateException(extractApiError(res.bodyString()) ?: "删除产物失败 (${res.code})")
        }
    }

    // =========================================================================
    // 网关主目录文件传输（对接 dsh-quay-bot `/botmode/api/home-files/*`）
    // =========================================================================

    /**
     * 浏览网关宿主机用户主目录下的文件夹（`GET /botmode/api/home-files/list?path=...`）。
     * 若网关因访问控制策略拒绝（403），抛出 [BotModeModels.HomeFilesAccessDeniedException] 并附带权限配置。
     */
    suspend fun listHomeFiles(path: String = ""): Result<BotModeModels.HomeFilesListing> = runCatching {
        val cleanPath = path.trim().trimStart('/')
        val encoded = URLEncoder.encode(cleanPath, "UTF-8")
        val res = rpc.httpCall(
            method = "GET",
            path = "/botmode/api/home-files/list?path=$encoded",
            accept = "application/json",
            timeoutMs = 20_000,
        )
        val text = res.bodyString()
        if (res.code == 403) {
            val errObj = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
            val access = parseHomeFilesAccessConfig(errObj?.get("access") as? JsonObject)
            val msg = errObj?.str("error")?.takeIf { it.isNotBlank() } ?: "网关拒绝访问该目录 (403)"
            throw BotModeModels.HomeFilesAccessDeniedException(msg, access)
        }
        if (res.code == 404) {
            val apiErr = extractApiError(text)
            throw IllegalStateException(
                apiErr ?: "网关未提供文件传输接口（请升级 dsh-quay-bot 插件）或目录不存在",
            )
        }
        if (!res.isSuccessful) {
            throw IllegalStateException(extractApiError(text) ?: "读取远程目录失败 (HTTP ${res.code})")
        }
        val root = json.parseToJsonElement(text).jsonObject
        if (root["ok"]?.jsonPrimitive?.booleanOrNull == false) {
            val access = parseHomeFilesAccessConfig(root["access"] as? JsonObject)
            val msg = root.str("error")?.takeIf { it.isNotBlank() } ?: "读取远程目录失败"
            if (access != null) {
                throw BotModeModels.HomeFilesAccessDeniedException(msg, access)
            }
            throw IllegalStateException(msg)
        }
        val parentElem = root["parent"]
        val parent = if (parentElem is JsonPrimitive && parentElem !is JsonNull) parentElem.content else null
        val items = (root["items"] as? JsonArray).orEmpty().mapNotNull { elem ->
            (elem as? JsonObject)?.let(::parseHomeFileEntry)
        }
        BotModeModels.HomeFilesListing(
            root = root.str("root").orEmpty(),
            path = root.str("path").orEmpty(),
            absPath = root.str("absPath").orEmpty(),
            parent = parent,
            items = items,
            truncated = root["truncated"]?.jsonPrimitive?.booleanOrNull ?: false,
        )
    }

    /** 读取网关主目录文件访问权限配置（`GET /botmode/api/home-files/config`）。 */
    suspend fun fetchHomeFilesConfig(): Result<BotModeModels.HomeFilesAccessConfig> = runCatching {
        val res = rpc.httpCall(
            method = "GET",
            path = "/botmode/api/home-files/config",
            accept = "application/json",
            timeoutMs = 15_000,
        )
        val text = res.bodyString()
        if (!res.isSuccessful) {
            throw IllegalStateException(extractApiError(text) ?: "读取文件访问权限失败 (HTTP ${res.code})")
        }
        val root = json.parseToJsonElement(text).jsonObject
        if (root["ok"]?.jsonPrimitive?.booleanOrNull == false) {
            throw IllegalStateException(root.str("error") ?: "读取文件访问权限失败")
        }
        parseHomeFilesAccessConfig(root) ?: BotModeModels.HomeFilesAccessConfig()
    }

    /** 保存网关主目录文件访问权限配置（`PUT /botmode/api/home-files/config`）。 */
    suspend fun saveHomeFilesConfig(
        enabled: Boolean,
        allowRoot: Boolean,
        allowedPaths: List<String>,
    ): Result<BotModeModels.HomeFilesAccessConfig> = runCatching {
        val cleanPaths = allowedPaths.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val bodyObj = buildJsonObject {
            put("enabled", enabled)
            put("allowRoot", allowRoot)
            put("allowedPaths", buildJsonArray { cleanPaths.forEach { add(JsonPrimitive(it)) } })
        }
        val res = rpc.httpCall(
            method = "PUT",
            path = "/botmode/api/home-files/config",
            body = bodyObj.toString().toByteArray(Charsets.UTF_8),
            contentType = "application/json; charset=utf-8",
            accept = "application/json",
            timeoutMs = 15_000,
        )
        val text = res.bodyString()
        if (!res.isSuccessful) {
            throw IllegalStateException(extractApiError(text) ?: "保存文件访问权限失败 (HTTP ${res.code})")
        }
        val root = json.parseToJsonElement(text).jsonObject
        if (root["ok"]?.jsonPrimitive?.booleanOrNull == false) {
            throw IllegalStateException(root.str("error") ?: "保存文件访问权限失败")
        }
        parseHomeFilesAccessConfig(root) ?: BotModeModels.HomeFilesAccessConfig(
            enabled = enabled,
            allowRoot = allowRoot,
            allowedPaths = cleanPaths,
        )
    }

    /**
     * 通过网关远程下载宿主机主目录下的单个文件或整个文件夹（ZIP 打包流），
     * 对接 `GET /botmode/api/home-files/download?path=...`。
     */
    suspend fun downloadHomeFile(
        path: String,
        inline: Boolean = false,
        filename: String? = null,
        onProgress: (suspend (Long, Long) -> Unit)? = null,
    ): Result<BotModeModels.DownloadedHomeFile> = runCatching {
        val cleanPath = path.trim().trimStart('/')
        require(cleanPath.isNotEmpty()) { "下载路径不能为空" }
        val params = buildList {
            add("path=${URLEncoder.encode(cleanPath, "UTF-8")}")
            if (inline) add("inline=1")
            if (!filename.isNullOrBlank()) add("filename=${URLEncoder.encode(filename.trim(), "UTF-8")}")
        }
        val urlPath = "/botmode/api/home-files/download?${params.joinToString("&")}"
        val res = if (onProgress != null) {
            rpc.httpCallStreaming(
                method = "GET",
                path = urlPath,
                accept = "*/*",
                timeoutMs = 600_000,
                onProgress = onProgress,
            )
        } else {
            rpc.httpCall(
                method = "GET",
                path = urlPath,
                accept = "*/*",
                timeoutMs = 60_000,
            )
        }
        if (res.code == 403) {
            val text = res.bodyString()
            val errObj = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
            val access = parseHomeFilesAccessConfig(errObj?.get("access") as? JsonObject)
            val msg = errObj?.str("error")?.takeIf { it.isNotBlank() } ?: "网关拒绝下载该路径 (403)"
            throw BotModeModels.HomeFilesAccessDeniedException(msg, access)
        }
        if (res.code !in 200..299) {
            throw IllegalStateException(extractApiError(res.bodyString()) ?: "远程下载失败 (HTTP ${res.code})")
        }
        val mime = res.contentType.substringBefore(';').trim().ifBlank { "application/octet-stream" }
        val isZip = mime.equals("application/zip", ignoreCase = true) || res.header("x-home-file-count") != null
        val headerName = res.header("x-home-file-name")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { raw -> runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw) }
        val fallbackBase = cleanPath.substringAfterLast('/').ifBlank { "download" }
        val resolvedName = headerName
            ?: parseContentDispositionFilename(res.header("content-disposition"))
            ?: filename?.trim()?.takeIf { it.isNotEmpty() }
            ?: if (isZip && !fallbackBase.endsWith(".zip", ignoreCase = true)) "$fallbackBase.zip" else fallbackBase
        val fileCount = res.header("x-home-file-count")?.trim()?.toIntOrNull() ?: 0
        val truncated = res.header("x-home-file-truncated")?.trim() == "1"
        BotModeModels.DownloadedHomeFile(
            path = cleanPath,
            filename = resolvedName,
            mimeType = mime,
            bytes = res.bodyBytes,
            isZip = isZip,
            fileCount = fileCount,
            truncated = truncated,
        )
    }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }

    /**
     * 磁盘流式下载网关宿主机文件或文件夹 ZIP 至 [destFile]（对接 `GET /botmode/api/home-files/download`）。
     * 响应字节直接分块写盘，不进入 JVM 堆内存，适用于 APK / 视频 / 大文件夹 ZIP 下载。
     */
    suspend fun downloadHomeFileToFile(
        path: String,
        destFile: java.io.File,
        inline: Boolean = false,
        filename: String? = null,
        onProgress: (suspend (Long, Long) -> Unit)? = null,
    ): Result<BotModeModels.DownloadedHomeFileMeta> = runCatching {
        val cleanPath = path.trim().trimStart('/')
        require(cleanPath.isNotEmpty()) { "下载路径不能为空" }
        val params = buildList {
            add("path=${URLEncoder.encode(cleanPath, "UTF-8")}")
            if (inline) add("inline=1")
            if (!filename.isNullOrBlank()) add("filename=${URLEncoder.encode(filename.trim(), "UTF-8")}")
        }
        val urlPath = "/botmode/api/home-files/download?${params.joinToString("&")}"
        val res = rpc.httpCallToFile(
            method = "GET",
            path = urlPath,
            destFile = destFile,
            accept = "*/*",
            readTimeoutMs = 90_000,
            onProgress = onProgress,
        )
        if (res.code == 403) {
            val errObj = runCatching { json.parseToJsonElement(res.errorBody).jsonObject }.getOrNull()
            val access = parseHomeFilesAccessConfig(errObj?.get("access") as? JsonObject)
            val msg = errObj?.str("error")?.takeIf { it.isNotBlank() } ?: "网关拒绝下载该路径 (403)"
            throw BotModeModels.HomeFilesAccessDeniedException(msg, access)
        }
        if (!res.isSuccessful) {
            val detail = extractApiError(res.errorBody)
                ?: res.errorBody.takeIf { it.isNotBlank() }
                ?: "远程下载失败 (HTTP ${res.code})"
            throw IllegalStateException(detail)
        }
        val mime = res.contentType.substringBefore(';').trim().ifBlank { "application/octet-stream" }
        val isZip = mime.equals("application/zip", ignoreCase = true) || res.header("x-home-file-count") != null
        val headerName = res.header("x-home-file-name")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { raw -> runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw) }
        val fallbackBase = cleanPath.substringAfterLast('/').ifBlank { "download" }
        val resolvedName = headerName
            ?: parseContentDispositionFilename(res.header("content-disposition"))
            ?: filename?.trim()?.takeIf { it.isNotEmpty() }
            ?: if (isZip && !fallbackBase.endsWith(".zip", ignoreCase = true)) "$fallbackBase.zip" else fallbackBase
        val fileCount = res.header("x-home-file-count")?.trim()?.toIntOrNull() ?: 0
        val truncated = res.header("x-home-file-truncated")?.trim() == "1"
        BotModeModels.DownloadedHomeFileMeta(
            path = cleanPath,
            filename = resolvedName,
            mimeType = mime,
            sizeBytes = res.bytesWritten,
            isZip = isZip,
            fileCount = fileCount,
            truncated = truncated,
        )
    }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }

    private fun parseHomeFilesAccessConfig(obj: JsonObject?): BotModeModels.HomeFilesAccessConfig? {
        if (obj == null) return null
        val paths = (obj["allowedPaths"] as? JsonArray)
            .orEmpty()
            .mapNotNull { (it as? JsonPrimitive)?.content?.trim()?.takeIf { s -> s.isNotEmpty() } }
        return BotModeModels.HomeFilesAccessConfig(
            enabled = obj["enabled"]?.jsonPrimitive?.booleanOrNull ?: true,
            allowRoot = obj["allowRoot"]?.jsonPrimitive?.booleanOrNull ?: true,
            allowedPaths = paths,
        )
    }

    private fun parseHomeFileEntry(obj: JsonObject): BotModeModels.HomeFileEntry? {
        val name = obj.str("name")?.trim().orEmpty()
        if (name.isEmpty()) return null
        val mtimeMs = (obj["mtimeMs"] as? JsonPrimitive)?.doubleOrNull?.toLong()
            ?: obj.longAny("mtimeMs", "mtime")
            ?: 0L
        return BotModeModels.HomeFileEntry(
            name = name,
            kind = obj.str("kind")?.trim().orEmpty().ifBlank { "file" },
            size = obj.longAny("size", "sizeBytes") ?: 0L,
            mtimeMs = mtimeMs,
            mimeType = obj.str("mimeType").orEmpty(),
            path = obj.str("path")?.trim().orEmpty().ifBlank { name },
        )
    }

    suspend fun commandListArtifacts(
        botId: String? = null,
        roomId: String? = null,
        kind: String? = null,
        limit: Int = 100,
    ): Result<BotModeModels.BotCommandResult> = command(
        type = "artifact.list",
        payload = buildJsonObject {
            if (!botId.isNullOrBlank()) put("botId", botId.trim())
            if (!roomId.isNullOrBlank()) put("roomId", roomId.trim())
            if (!kind.isNullOrBlank()) put("kind", kind.trim())
            put("limit", limit.coerceIn(1, 500))
        },
    )

    suspend fun commandDeleteArtifact(
        artifactId: String,
        botId: String? = null,
    ): Result<BotModeModels.BotCommandResult> = command(
        type = "artifact.delete",
        payload = buildJsonObject {
            put("id", artifactId.trim())
            put("artifactId", artifactId.trim())
            if (!botId.isNullOrBlank()) put("botId", botId.trim())
        },
    )

    suspend fun routineSave(
        botId: String,
        name: String,
        cron: String,
        prompt: String,
        enabled: Boolean = true,
        routineId: String? = null,
        tz: String = java.util.TimeZone.getDefault().id,
    ): Result<BotModeModels.BotCommandResult> = command("routine.save", buildJsonObject {
        if (!routineId.isNullOrBlank()) put("routineId", routineId.trim())
        put("botId", botId)
        put("name", name)
        put("cron", cron)
        put("schedule", cron)
        if (tz.isNotBlank()) put("tz", tz)
        put("prompt", prompt)
        put("enabled", enabled)
    })

    suspend fun routineToggle(routineId: String, enabled: Boolean): Result<BotModeModels.BotCommandResult> =
        command("routine.toggle", buildJsonObject {
            put("routineId", routineId)
            put("enabled", enabled)
        })

    suspend fun routineRun(routineId: String): Result<BotModeModels.BotCommandResult> =
        command("routine.run", buildJsonObject { put("routineId", routineId) })

    suspend fun routineDelete(routineId: String): Result<BotModeModels.BotCommandResult> =
        command("routine.delete", buildJsonObject { put("routineId", routineId) })

    suspend fun decideApproval(approvalId: String, decision: String): Result<BotModeModels.BotCommandResult> =
        command("approval.decide", buildJsonObject {
            put("approvalId", approvalId)
            put("decision", decision)
        })

    suspend fun decideQuestion(questionId: String, answers: JsonObject): Result<BotModeModels.BotCommandResult> =
        command("question.decide", buildJsonObject {
            put("questionId", questionId)
            put("answers", answers)
        })

    suspend fun decideScreenHelp(
        helpId: String,
        decision: String = "release",
        note: String = "",
    ): Result<BotModeModels.BotCommandResult> = command("screen.help.decide", buildJsonObject {
        put("helpId", helpId)
        put("decision", decision)
        if (note.isNotBlank()) put("note", note)
    })

    /**
     * 读取虚拟屏画质档位：宿主同源代理 `/botmode/api/system/config` 里的 `quality_mode`。
     */
    suspend fun fetchScreenQuality(): Result<String> = runCatching {
        val res = rpc.httpCall(
            method = "GET",
            path = "/botmode/api/system/config",
            accept = "application/json",
            timeoutMs = 8_000,
        )
        val text = res.bodyString()
        if (!res.isSuccessful) {
            throw IllegalStateException(extractApiError(text) ?: "读取画质设置失败 (HTTP ${res.code})")
        }
        parseScreenQuality(json.parseToJsonElement(text).jsonObject)
    }

    /**
     * 切换虚拟屏画质（high / balanced / low）。复用 dsh 端设置面板同一条命令
     * [system.config.save]，宿主会把它下发到网关 `/api/system/config`，下一帧起生效。
     * @return 网关确认后的档位。
     */
    suspend fun setScreenQuality(mode: String): Result<String> = runCatching {
        val normalized = normalizeScreenQuality(mode)
        val saved = command(
            type = "system.config.save",
            payload = buildJsonObject {
                put("config", buildJsonObject { put("qualityMode", normalized) })
            },
        ).getOrThrow()
        val result = saved.result ?: return@runCatching normalized
        val gatewayError = result.str("gatewayError")?.trim().orEmpty()
        if (gatewayError.isNotEmpty()) {
            throw IllegalStateException("网关未接受画质设置：$gatewayError")
        }
        val confirmed = result["gatewayConfig"] as? JsonObject
        if (confirmed != null) parseScreenQuality(confirmed) else normalized
    }

    /** 读取虚拟屏帧率上限（60 / 30 / 15）。 */
    suspend fun fetchScreenFrameRate(): Result<Int> = runCatching {
        val res = rpc.httpCall(
            method = "GET",
            path = "/botmode/api/system/config",
            accept = "application/json",
            timeoutMs = 8_000,
        )
        val text = res.bodyString()
        if (!res.isSuccessful) {
            throw IllegalStateException(extractApiError(text) ?: "读取帧率设置失败 (HTTP ${res.code})")
        }
        parseScreenFrameRate(json.parseToJsonElement(text).jsonObject)
    }

    /**
     * 切换帧率上限（60 / 30 / 15）。与 dsh 端设置面板同一条 [system.config.save] 命令，
     * 网关收到后下一帧起按新上限采样。
     */
    suspend fun setScreenFrameRate(fps: Int): Result<Int> = runCatching {
        val normalized = normalizeScreenFrameRate(fps)
        val saved = command(
            type = "system.config.save",
            payload = buildJsonObject {
                put("config", buildJsonObject { put("frameRate", normalized) })
            },
        ).getOrThrow()
        val result = saved.result ?: return@runCatching normalized
        val gatewayError = result.str("gatewayError")?.trim().orEmpty()
        if (gatewayError.isNotEmpty()) {
            throw IllegalStateException("网关未接受帧率设置：$gatewayError")
        }
        val confirmed = result["gatewayConfig"] as? JsonObject
        if (confirmed != null) parseScreenFrameRate(confirmed) else normalized
    }

    private fun extractApiError(body: String): String? {
        if (body.isBlank()) return null
        return runCatching {
            val obj = json.parseToJsonElement(body).jsonObject
            obj.str("error") ?: obj.str("detail")
        }.getOrNull()
    }

    /** 读取 dsh-quay-bot 系统设置（虚拟屏、系统信息、推送共用同一份配置）。 */
    suspend fun fetchSystemConfig(): Result<BotModeModels.BotSystemConfig> = runCatching {
        val res = rpc.httpCall(
            method = "GET",
            path = "/botmode/api/system/config",
            accept = "application/json",
            timeoutMs = 8_000,
        )
        val text = res.bodyString()
        if (!res.isSuccessful) {
            throw IllegalStateException(extractApiError(text) ?: "读取 BOT 系统设置失败 (HTTP ${res.code})")
        }
        parseBotSystemConfig(json.parseToJsonElement(text).jsonObject)
    }

    /**
     * 保存 BOT 系统设置。走 dsh 的 `system.config.save`，由宿主同步到底层 BotScreen 网关。
     * 同时携带当前画质/帧率，避免保存系统信息时意外覆盖虚拟屏档位。
     */
    suspend fun saveSystemConfig(config: BotModeModels.BotSystemConfig): Result<BotModeModels.BotSystemConfig> = runCatching {
        val saved = command(
            type = "system.config.save",
            payload = buildJsonObject {
                put("config", buildJsonObject {
                    put("enabled", config.enabled)
                    put("diskPaths", JsonArray(config.diskPaths.map { JsonPrimitive(it) }))
                    put("refreshIntervalSec", config.refreshIntervalSec)
                    put("frameRate", config.frameRate)
                    put("qualityMode", config.qualityMode)
                    put("pushUrl", config.pushUrl.trim())
                    put("pushIntervalSec", config.pushIntervalSec)
                })
            },
        ).getOrThrow()
        parseBotSystemConfig(saved.result ?: JsonObject(emptyMap()))
    }

    /** Shared-vault metadata for settings. The API has no password-returning route. */
    suspend fun fetchVaultEntries(): Result<List<BotModeModels.VaultEntrySummary>> = runCatching {
        val res = rpc.httpCall(
            method = "GET",
            path = "/botmode/api/vault/list",
            accept = "application/json",
            timeoutMs = 8_000,
        )
        val text = res.bodyString()
        if (!res.isSuccessful) {
            throw IllegalStateException(extractApiError(text) ?: "读取密码箱失败 (HTTP ${res.code})")
        }
        val root = json.parseToJsonElement(text).jsonObject
        (root["entries"] as? JsonArray)?.mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            val method = obj.str("loginMethod").orEmpty().ifBlank { VaultLoginMethod.PASSWORD.id }
            val custom = obj.str("loginMethodCustom").orEmpty()
            val label = obj.str("loginMethodLabel").orEmpty()
                .ifBlank { VaultLoginMethod.formatLabel(method, custom) }
            val hasPass = obj.boolAny("hasPassword")
                ?: (VaultLoginMethod.fromId(method)?.requiresPassword ?: true)
            BotModeModels.VaultEntrySummary(
                entryId = obj.str("entryId").orEmpty(),
                origin = obj.str("origin").orEmpty(),
                originAvailable = obj.boolAny("originAvailable") ?: false,
                username = obj.str("username").orEmpty(),
                originKind = obj.str("originKind").orEmpty().ifBlank { "web" },
                createdAt = obj.str("createdAt").orEmpty(),
                updatedAt = obj.str("updatedAt").orEmpty(),
                lastUsedAt = obj.str("lastUsedAt").orEmpty(),
                useCount = obj.intAny("useCount") ?: 0,
                loginMethod = method,
                loginMethodCustom = custom,
                loginMethodLabel = label,
                hasPassword = hasPass,
                loginPrompt = obj.str("loginPrompt").orEmpty(),
            )
        }?.filter { it.entryId.isNotBlank() }.orEmpty()
    }

    suspend fun revokeVaultEntry(entryId: String): Result<Unit> = runCatching {
        val res = rpc.httpCall(
            method = "POST",
            path = "/botmode/api/vault/revoke",
            accept = "application/json",
            body = buildJsonObject { put("entryId", entryId) }.toString().toByteArray(Charsets.UTF_8),
            timeoutMs = 8_000,
        )
        val text = res.bodyString()
        if (!res.isSuccessful) {
            throw IllegalStateException(extractApiError(text) ?: "删除密码箱记录失败 (HTTP ${res.code})")
        }
    }

    /** 修改这条记录的账号及可选登录方式（元数据更新；密码不经过这里）。 */
    suspend fun updateVaultUsername(
        entryId: String,
        username: String,
        loginMethod: String? = null,
        loginMethodCustom: String? = null,
    ): Result<Unit> = runCatching {
        val res = rpc.httpCall(
            method = "POST",
            path = "/botmode/api/vault/update",
            accept = "application/json",
            body = buildJsonObject {
                put("entryId", entryId)
                put("username", username.trim())
                if (!loginMethod.isNullOrBlank()) {
                    put("loginMethod", loginMethod.trim())
                    put("loginMethodCustom", loginMethodCustom?.trim().orEmpty())
                }
            }.toString().toByteArray(Charsets.UTF_8),
            timeoutMs = 8_000,
        )
        val text = res.bodyString()
        if (!res.isSuccessful) {
            val code = runCatching {
                json.parseToJsonElement(text).jsonObject.str("error").orEmpty()
            }.getOrNull().orEmpty()
            val friendly = when (code) {
                "password_required_for_login_method" -> "该记录原为验证码登录（无密码），切换为此登录方式请点击「修改凭据」并输入密码"
                "login_method_custom_required" -> "请手动输入登录方式"
                "invalid_login_method" -> "登录方式无效"
                else -> extractApiError(text)
            }
            throw IllegalStateException(friendly ?: "修改账号失败 (HTTP ${res.code})")
        }
    }

    /** 这条记录的调用轨迹（存入 / 填入 / 失败 / 改号 …）。网关较旧时回落为空并报错。 */
    suspend fun fetchVaultAudit(entryId: String): Result<List<BotModeModels.VaultAuditRecord>> = runCatching {
        val encoded = URLEncoder.encode(entryId, "UTF-8")
        val res = rpc.httpCall(
            method = "GET",
            path = "/botmode/api/vault/audit?entryId=$encoded",
            accept = "application/json",
            timeoutMs = 8_000,
        )
        val text = res.bodyString()
        if (!res.isSuccessful) {
            throw IllegalStateException(extractApiError(text) ?: "读取调用记录失败 (HTTP ${res.code})")
        }
        val root = json.parseToJsonElement(text).jsonObject
        (root["records"] as? JsonArray)?.mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            BotModeModels.VaultAuditRecord(
                ts = obj.str("ts").orEmpty(),
                action = obj.str("action").orEmpty(),
                actor = obj.str("actor").orEmpty(),
                botId = obj.str("botId").orEmpty(),
                error = obj.str("error").orEmpty(),
            )
        }.orEmpty()
    }

    /**
     * App 自助补卡：为一条已有记录（或同源新账号）生成一次性存卡。
     * 返回与聊天卡片相同结构的公开信息（只有公钥），密码仍在 App 端加密。
     */
    suspend fun mintVaultCard(
        origin: String,
        originKind: String,
        usernamePrefill: String,
        targetEntryId: String,
        title: String = "",
        loginMethodPrefill: String = "",
        loginMethodCustomPrefill: String = "",
    ): Result<VaultClient.Card> = runCatching {
        val res = rpc.httpCall(
            method = "POST",
            path = "/botmode/api/vault/card",
            accept = "application/json",
            body = buildJsonObject {
                put("origin", origin)
                put("originKind", originKind.ifBlank { "web" })
                put("title", title.ifBlank { origin })
                put("usernamePrefill", usernamePrefill)
                if (loginMethodPrefill.isNotBlank()) put("loginMethodPrefill", loginMethodPrefill)
                if (loginMethodCustomPrefill.isNotBlank()) put("loginMethodCustomPrefill", loginMethodCustomPrefill)
                if (targetEntryId.isNotBlank()) put("targetEntryId", targetEntryId)
            }.toString().toByteArray(Charsets.UTF_8),
            timeoutMs = 20_000,
        )
        val text = res.bodyString()
        if (!res.isSuccessful) {
            throw IllegalStateException(extractApiError(text) ?: "生成存卡失败 (HTTP ${res.code})")
        }
        val root = json.parseToJsonElement(text).jsonObject
        VaultClient.Card(
            cardId = root.str("cardId").orEmpty(),
            origin = root.str("origin").orEmpty().ifBlank { origin },
            originKind = root.str("originKind").orEmpty().ifBlank { originKind.ifBlank { "web" } },
            title = root.str("title").orEmpty().ifBlank { title.ifBlank { origin } },
            usernamePrefill = root.str("usernamePrefill").orEmpty().ifBlank { usernamePrefill },
            publicKeyPem = root.str("publicKey").orEmpty(),
            expiresAt = root.str("expiresAt")?.toLongOrNull() ?: 0L,
            loginMethodPrefill = root.str("loginMethodPrefill").orEmpty().ifBlank { loginMethodPrefill },
            loginMethodCustomPrefill = root.str("loginMethodCustomPrefill").orEmpty().ifBlank { loginMethodCustomPrefill },
        ).also { require(it.cardId.isNotBlank() && it.publicKeyPem.isNotBlank()) { "卡片信息不完整" } }
    }

    /** vault `status`：核对来源是否仍在库里（与插件 `vault_status` 工具同一条通路）。 */
    suspend fun vaultStatus(origin: String): Result<BotModeModels.VaultPresence> = runCatching {
        val encoded = URLEncoder.encode(origin, "UTF-8")
        val res = rpc.httpCall(
            method = "GET",
            path = "/botmode/api/vault/status?origin=$encoded",
            accept = "application/json",
            timeoutMs = 8_000,
        )
        val text = res.bodyString()
        if (!res.isSuccessful) {
            val statusCode = runCatching {
                json.parseToJsonElement(text).jsonObject.str("error").orEmpty()
            }.getOrNull().orEmpty()
            val friendly = when (statusCode) {
                "vault_unreachable" -> "vault 服务未运行（systemctl --user status vault.service）"
                "origin_required" -> "这条记录缺少来源，无法核对"
                else -> extractApiError(text)
            }
            throw IllegalStateException(friendly ?: "查询密码箱失败 (HTTP ${res.code})")
        }
        val root = json.parseToJsonElement(text).jsonObject
        val method = root.str("loginMethod").orEmpty()
        val custom = root.str("loginMethodCustom").orEmpty()
        BotModeModels.VaultPresence(
            present = root.boolAny("present") ?: false,
            username = root.str("username").orEmpty(),
            scope = root.str("scope").orEmpty().ifBlank { "all_bots" },
            loginMethod = method,
            loginMethodCustom = custom,
            loginMethodLabel = root.str("loginMethodLabel").orEmpty()
                .ifBlank { if (method.isNotBlank()) VaultLoginMethod.formatLabel(method, custom) else "" },
            hasPassword = root.boolAny("hasPassword")
                ?: (VaultLoginMethod.fromId(method)?.requiresPassword ?: true),
            loginPrompt = root.str("loginPrompt").orEmpty(),
        )
    }

    /**
     * vault `fill`：把库里的密码直接打进目标 BOT 的虚拟屏（插件 `vault_fill` 的 App 入口）。
     * 网关只在 vault 进程内解密，响应里只有 entryId / fingerprint。
     */
    suspend fun vaultFill(
        origin: String,
        botId: String,
        pressEnter: Boolean = false,
        entryId: String = "",
    ): Result<BotModeModels.VaultFillOutcome> = runCatching {
        val res = rpc.httpCall(
            method = "POST",
            path = "/botmode/api/vault/fill",
            accept = "application/json",
            body = buildJsonObject {
                put("origin", origin)
                put("botId", botId)
                put("pressEnter", pressEnter)
                if (entryId.isNotBlank()) put("entryId", entryId)
            }.toString().toByteArray(Charsets.UTF_8),
            timeoutMs = 35_000,
        )
        val text = res.bodyString()
        if (!res.isSuccessful) {
            val code = runCatching {
                json.parseToJsonElement(text).jsonObject.str("error").orEmpty()
            }.getOrNull().orEmpty()
            val friendly = when (code) {
                "no_entry" -> "密码箱里没有这个来源的记录（可能已在别处删除）"
                "no_password_for_login_method" -> "该记录为验证码登录（未保存密码），无需填入密码"
                "inject_rejected" -> "虚拟屏拒绝了这次填入：先点一下密码框，或人工接管后再试"
                "botscreen_unreachable" -> "虚拟屏未运行或不可达，先启动虚拟屏"
                "decrypt_failed" -> "vault 解密失败，这条记录可能已损坏"
                else -> extractApiError(text)
            }
            throw IllegalStateException(friendly ?: "填入失败 (HTTP ${res.code})")
        }
        val root = json.parseToJsonElement(text).jsonObject
        BotModeModels.VaultFillOutcome(
            entryId = root.str("entryId").orEmpty(),
            fingerprint = root.str("fingerprint").orEmpty(),
            scope = root.str("scope").orEmpty().ifBlank { "all_bots" },
        )
    }

    private fun parseBotSystemConfig(root: JsonObject): BotModeModels.BotSystemConfig {
        val host = root["config"] as? JsonObject ?: root
        val gateway = root["gatewayConfig"] as? JsonObject
        val paths = (host["diskPaths"] as? JsonArray ?: host["disk_paths"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.content }
            ?.filter { it.isNotBlank() }
            .orEmpty()
        val singlePath = host.strAny("diskPath", "disk_path").orEmpty()
        return BotModeModels.BotSystemConfig(
            enabled = host.boolAny("enabled") ?: true,
            gatewayUrl = host.strAny("gatewayUrl").orEmpty(),
            effectiveGatewayUrl = host.strAny("effectiveGatewayUrl").orEmpty(),
            diskPaths = when {
                paths.isNotEmpty() -> paths
                singlePath.isNotBlank() -> listOf(singlePath)
                else -> listOf("/")
            },
            refreshIntervalSec = (host.intAny("refreshIntervalSec", "stream_interval_sec")
                ?: gateway?.intAny("stream_interval_sec", "refreshIntervalSec") ?: 2).coerceIn(1, 60),
            frameRate = normalizeScreenFrameRate(
                gateway?.intAny("frame_rate", "frameRate") ?: host.intAny("frameRate", "frame_rate"),
            ),
            qualityMode = normalizeScreenQuality(
                gateway?.strAny("quality_mode", "qualityMode") ?: host.strAny("qualityMode", "quality_mode"),
            ),
            pushUrl = host.strAny("pushUrl", "push_url").orEmpty(),
            pushIntervalSec = (host.intAny("pushIntervalSec", "push_interval_sec")
                ?: gateway?.intAny("push_interval_sec", "pushIntervalSec") ?: 30).let {
                if (it <= 0) 0 else it.coerceIn(5, 3600)
            },
            gatewaySynced = (root["gatewaySynced"] as? JsonPrimitive)?.content?.toBooleanStrictOrNull(),
            gatewayError = root.str("gatewayError").orEmpty(),
        )
    }

    private fun parseState(obj: JsonObject): BotModeModels.BotModeSnapshot {
        val sections = (obj["sections"] as? JsonArray).orEmpty().mapNotNull { el ->
            val s = el as? JsonObject ?: return@mapNotNull null
            val id = s.str("id") ?: return@mapNotNull null
            BotModeModels.BotSection(
                id = id,
                name = s.str("name") ?: id,
                nameZh = s.str("nameZh").orEmpty(),
                order = s["order"]?.jsonPrimitive?.intOrNull ?: 0,
            )
        }
        val bots = when (val botsEl = obj["bots"] ?: obj["agents"] ?: obj["botList"]) {
            is JsonArray -> botsEl.mapNotNull { el -> (el as? JsonObject)?.let(::parseBot) }
            is JsonObject -> botsEl.mapNotNull { (key, el) ->
                val b = el as? JsonObject ?: return@mapNotNull null
                parseBot(withFallbackId(b, "id", key))
            }
            else -> emptyList()
        }
        val rooms = when (val roomsEl = obj["rooms"] ?: obj["groups"] ?: obj["teamRooms"] ?: obj["roomList"]) {
            is JsonArray -> roomsEl.mapNotNull { el -> (el as? JsonObject)?.let(::parseRoom) }
            is JsonObject -> roomsEl.mapNotNull { (key, el) ->
                val r = el as? JsonObject ?: return@mapNotNull null
                parseRoom(withFallbackId(r, "id", key))
            }
            else -> emptyList()
        }
        val screensMap = LinkedHashMap<String, BotModeModels.BotScreenStatus>()
        (obj["screens"] as? JsonObject)?.forEach { (key, el) ->
            val s = el as? JsonObject ?: return@forEach
            screensMap[key] = BotModeModels.BotScreenStatus(
                botId = s.str("bot_id") ?: key,
                state = s.str("state") ?: "STOPPED",
                healthy = s["healthy"]?.jsonPrimitive?.booleanOrNull == true,
                display = s.str("display").orEmpty(),
                memoryBytes = s["memory_bytes"]?.jsonPrimitive?.longOrNull ?: 0L,
                error = s.str("error").orEmpty(),
                slot = s["slot"]?.jsonPrimitive?.intOrNull ?: 0,
                wsPort = s["ws_port"]?.jsonPrimitive?.intOrNull ?: 0,
                avatar = parseAvatar(s["avatar"] as? JsonObject),
            )
        }
        val sgObj = obj["screenGateway"] as? JsonObject
        val parseMirrorList: (JsonArray?) -> List<BotModeModels.VmMirrorProbe> = { arr ->
            arr.orEmpty().mapNotNull { el ->
                val m = el as? JsonObject ?: return@mapNotNull null
                val name = m.str("name").orEmpty()
                val id = m.str("id").orEmpty().ifBlank { name }
                if (name.isBlank() && id.isBlank()) return@mapNotNull null
                BotModeModels.VmMirrorProbe(
                    id = id,
                    name = name.ifBlank { id },
                    region = m.str("region").orEmpty().ifBlank { "global" },
                    baseUrl = m.str("baseUrl").orEmpty(),
                    reachable = m["reachable"]?.jsonPrimitive?.booleanOrNull == true,
                    latencyMs = m["latencyMs"]?.jsonPrimitive?.intOrNull,
                    selected = m["selected"]?.jsonPrimitive?.booleanOrNull == true,
                )
            }
        }
        val provObj = sgObj?.get("vmProvisioning") as? JsonObject
        val vmProvisioning = provObj?.let { p ->
            BotModeModels.VmProvisioningState(
                phase = p.str("phase").orEmpty().ifBlank { "idle" },
                artifact = p.str("artifact").orEmpty(),
                mirrorName = p.str("mirrorName").orEmpty(),
                mirrorRegion = p.str("mirrorRegion").orEmpty(),
                mirrorLatencyMs = p["mirrorLatencyMs"]?.jsonPrimitive?.intOrNull,
                downloadedBytes = p["downloadedBytes"]?.jsonPrimitive?.longOrNull ?: 0L,
                totalBytes = p["totalBytes"]?.jsonPrimitive?.longOrNull ?: 0L,
                percent = p["percent"]?.jsonPrimitive?.doubleOrNull,
                speedBps = p["speedBps"]?.jsonPrimitive?.longOrNull ?: 0L,
                etaSec = p["etaSec"]?.jsonPrimitive?.intOrNull,
                message = p.str("message").orEmpty(),
                error = p.str("error").orEmpty(),
                mirrors = parseMirrorList(p["mirrors"] as? JsonArray),
            )
        }
        val screenGateway = BotModeModels.BotScreenGatewayInfo(
            available = sgObj?.get("available")?.jsonPrimitive?.booleanOrNull == true,
            gatewayUrl = sgObj?.str("gatewayUrl").orEmpty(),
            autoStartable = sgObj?.get("autoStartable")?.jsonPrimitive?.booleanOrNull == true,
            starting = sgObj?.get("starting")?.jsonPrimitive?.booleanOrNull == true,
            error = sgObj?.str("error").orEmpty(),
            backend = sgObj?.str("backend").orEmpty(),
            platformStatus = sgObj?.str("platformStatus").orEmpty(),
            fixHint = sgObj?.str("fixHint").orEmpty(),
            canOneClickSetup = sgObj?.get("canOneClickSetup")?.jsonPrimitive?.booleanOrNull == true,
            vmProvisioning = vmProvisioning,
            mirrors = parseMirrorList(sgObj?.get("mirrors") as? JsonArray),
        )
        val routines = (obj["routines"] as? JsonArray).orEmpty().mapNotNull { el ->
            val r = el as? JsonObject ?: return@mapNotNull null
            val id = r.str("id") ?: return@mapNotNull null
            BotModeModels.BotRoutine(
                id = id,
                botId = r.str("botId").orEmpty(),
                botName = r.str("botName").orEmpty(),
                name = r.str("name").orEmpty(),
                prompt = r.str("prompt").orEmpty(),
                cron = r.str("cron").orEmpty(),
                enabled = r["enabled"]?.jsonPrimitive?.booleanOrNull != false,
                lastRunAt = r.str("lastRunAt").orEmpty(),
                nextAt = r.str("nextAt").orEmpty(),
                lastStatus = r.str("lastStatus").orEmpty(),
            )
        }
        val approvals = (obj["approvals"] as? JsonArray).orEmpty().mapNotNull { el ->
            val a = el as? JsonObject ?: return@mapNotNull null
            val id = a.str("id") ?: return@mapNotNull null
            BotModeModels.BotApproval(
                id = id,
                botId = a.str("botId").orEmpty(),
                botName = a.str("botName").orEmpty(),
                roomId = a.str("roomId").orEmpty(),
                toolName = a.str("toolName").orEmpty(),
                reason = a.str("reason").orEmpty(),
                createdAt = a.str("createdAt").orEmpty(),
            )
        }
        val questions = (obj["questions"] as? JsonArray).orEmpty().mapNotNull { el ->
            val q = el as? JsonObject ?: return@mapNotNull null
            val id = q.str("id") ?: return@mapNotNull null
            val items = (q["questions"] as? JsonArray).orEmpty().mapNotNull { qiEl ->
                val qi = qiEl as? JsonObject ?: return@mapNotNull null
                val qid = qi.str("id") ?: return@mapNotNull null
                val opts = (qi["options"] as? JsonArray).orEmpty().mapNotNull { optEl ->
                    val o = optEl as? JsonObject ?: return@mapNotNull null
                    val label = o.str("label") ?: return@mapNotNull null
                    BotModeModels.BotQuestionOption(label, o.str("description").orEmpty())
                }
                BotModeModels.BotQuestionItem(
                    id = qid,
                    header = qi.str("header").orEmpty(),
                    question = qi.str("question").orEmpty(),
                    detail = qi.str("detail").orEmpty(),
                    multiSelect = qi["multiSelect"]?.jsonPrimitive?.booleanOrNull == true,
                    options = opts,
                )
            }
            BotModeModels.BotQuestion(
                id = id,
                botId = q.str("botId").orEmpty(),
                botName = q.str("botName").orEmpty(),
                roomId = q.str("roomId").orEmpty(),
                questions = items,
                createdAt = q.str("createdAt").orEmpty(),
            )
        }
        val screenHelps = (obj["screenHelps"] as? JsonArray).orEmpty().mapNotNull { el ->
            val sh = el as? JsonObject ?: return@mapNotNull null
            val id = sh.str("id") ?: return@mapNotNull null
            BotModeModels.BotScreenHelp(
                id = id,
                botId = sh.str("botId").orEmpty(),
                botName = sh.str("botName").orEmpty(),
                roomId = sh.str("roomId").orEmpty(),
                category = sh.str("category") ?: "manual",
                reason = sh.str("reason").orEmpty(),
                state = sh.str("state") ?: "NEED_HUMAN",
                createdAt = sh.str("createdAt").orEmpty(),
            )
        }
        val artifacts = (obj["artifacts"] as? JsonArray).orEmpty().mapNotNull { el ->
            (el as? JsonObject)?.let(::parseArtifact)
        }
        val hostScreen = (obj["hostScreen"] as? JsonObject)?.let(::parseHostScreenInfo)
        return BotModeModels.BotModeSnapshot(
            supported = true,
            version = obj["version"]?.jsonPrimitive?.intOrNull ?: 0,
            sections = sections,
            bots = bots,
            rooms = rooms,
            screens = screensMap,
            screenGateway = screenGateway,
            hostScreen = hostScreen,
            routines = routines,
            approvals = approvals,
            questions = questions,
            screenHelps = screenHelps,
            artifacts = artifacts,
        )
    }

    private fun parseBot(b: JsonObject): BotModeModels.BotInfo? {
        val id = b.strAny("id", "botId", "bot_id", "agentId", "agent_id") ?: return null
        val mObj = b.objAny("model", "modelBinding", "model_binding")
        val color = b.strAny("color", "botColor", "bot_color") ?: "#4d6bfe"
        val avatar = parseAvatar(
            b.objAny("avatar", "avatarConfig", "avatar_config", "profile"),
            fallbackColor = color,
        )
        return BotModeModels.BotInfo(
            id = id,
            name = b.strAny("name", "botName", "bot_name", "nickname", "displayName", "display_name") ?: id,
            role = b.strAny("role", "title", "description", "desc").orEmpty(),
            instructions = b.strAny("instructions", "instruction", "systemPrompt", "system_prompt").orEmpty(),
            color = avatar?.color?.ifBlank { color } ?: color,
            avatar = avatar,
            sectionId = b.strAny("sectionId", "section_id", "section") ?: "general",
            hidden = b.boolAny("hidden", "isHidden", "is_hidden") == true,
            pinned = b.boolAny("pinned", "isPinned", "is_pinned") == true,
            order = b.intAny("order", "sort", "index") ?: 0,
            dir = b.strAny("dir", "cwd", "workDir", "work_dir").orEmpty(),
            sessionId = b.strAny("sessionId", "session_id", "sid").orEmpty(),
            model = BotModeModels.BotModelBinding(
                provider = mObj?.strAny("provider", "providerId", "provider_id").orEmpty(),
                model = mObj?.strAny("model", "modelId", "model_id", "name").orEmpty(),
                reasoningEffort = mObj?.strAny("reasoningEffort", "reasoning_effort", "effort").orEmpty(),
            ),
            approvalPolicy = b.strAny("approvalPolicy", "approval_policy") ?: "ask",
            running = b.boolAny("running", "isRunning", "is_running", "active") == true,
            queued = b.intAny("queued", "queue", "pending") ?: 0,
            inRoom = b.boolAny("inRoom", "in_room") == true,
            activeRoomId = b.strAny("activeRoomId", "active_room_id", "roomId", "room_id").orEmpty(),
            lastTurnAt = b.strAny("lastTurnAt", "last_turn_at").orEmpty(),
            lastReply = b.strAny("lastReply", "last_reply", "lastMessage", "last_message").orEmpty(),
            lastError = b.strAny("lastError", "last_error", "error").orEmpty(),
        )
    }

    private fun parseRoomMember(m: JsonObject): BotModeModels.BotRoomMember? {
        val mid = m.strAny("id", "botId", "bot_id", "memberId", "member_id") ?: return null
        val mColor = m.strAny("color", "botColor", "bot_color") ?: "#4d6bfe"
        val mAvatar = parseAvatar(
            m.objAny("avatar", "avatarConfig", "avatar_config", "profile"),
            fallbackColor = mColor,
        )
        return BotModeModels.BotRoomMember(
            id = mid,
            name = m.strAny("name", "botName", "bot_name", "nickname", "displayName", "display_name") ?: mid,
            role = m.strAny("role", "title").orEmpty(),
            color = mAvatar?.color?.ifBlank { mColor } ?: mColor,
            avatar = mAvatar,
        )
    }

    private fun parseRoomMessage(item: JsonObject): BotModeModels.BotRoomMessage {
        // 作者信息可能平铺在消息上，也可能嵌在 author / sender / from 对象里
        val authorObj = item.objAny("author", "sender", "from", "bot", "member")
        val tid = item.strAny("id", "messageId", "message_id", "msgId", "msg_id", "key")
            ?: "msg-${item.hashCode()}"
        val kindRaw = item.strAny("kind", "type", "role", "senderType", "sender_type")
            ?: authorObj?.strAny("kind", "type", "role")
        val botId = item.strAny(
            "botId", "bot_id", "senderId", "sender_id", "authorId", "author_id",
            "fromId", "from_id", "memberId", "member_id", "speakerId", "speaker_id",
        )
            ?: authorObj?.strAny("id", "botId", "bot_id", "memberId", "member_id")
            ?: (item["from"] as? JsonPrimitive)?.content
            ?: (item["author"] as? JsonPrimitive)?.content
            ?: (item["sender"] as? JsonPrimitive)?.content
            ?: ""
        val botName = item.strAny(
            "botName", "bot_name", "senderName", "sender_name", "authorName", "author_name",
            "fromName", "from_name", "nickname", "displayName", "display_name", "name",
        )
            ?: authorObj?.strAny("name", "botName", "bot_name", "nickname", "displayName", "display_name")
            ?: ""
        val color = item.strAny("color", "botColor", "bot_color", "senderColor", "sender_color") ?: "#4d6bfe"
        val avatar = parseAvatar(
            item.objAny("avatar", "botAvatar", "bot_avatar")
                ?: authorObj?.objAny("avatar", "avatarConfig", "avatar_config", "profile"),
            fallbackColor = color,
        )
        val normalizedKind = if (isRoomUserMessage(normalizeRoomMessageKind(kindRaw), botId, botName)) {
            "user"
        } else {
            normalizeRoomMessageKind(kindRaw)
        }
        return BotModeModels.BotRoomMessage(
            id = tid,
            kind = normalizedKind,
            botId = botId,
            botName = botName,
            color = color,
            text = item.anyText("text", "message", "body", "reply", "content"),
            at = item.strAny("at", "createdAt", "created_at", "ts", "time", "timestamp").orEmpty(),
            seq = item.intAny("seq", "sequence", "index", "n") ?: 0,
            avatar = avatar,
        )
    }

    private fun parseRoom(r: JsonObject): BotModeModels.BotRoomInfo? {
        val id = r.strAny("id", "roomId", "room_id") ?: return null
        val memberIdKeys = arrayOf("id", "botId", "bot_id", "memberId", "member_id")
        val membersEl = r.arrAny("members", "participants", "roster", "bots")
        val membersMap = r.objAny("members", "participants", "roster", "bots")
        val members: List<BotModeModels.BotRoomMember> = buildList {
            membersEl.orEmpty().forEach { el ->
                (el as? JsonObject)?.let(::parseRoomMember)?.let { add(it) }
            }
            membersMap?.forEach { (key, el) ->
                val m = el as? JsonObject ?: return@forEach
                parseRoomMember(withFallbackId(m, "id", key))?.let { add(it) }
            }
        }
        val memberIds = (r.arrAny("memberIds", "member_ids", "memberIdList", "member_list") ?: membersEl)
            .stringIdsOrEmpty(*memberIdKeys)
            .distinct()
        val speakingIds = r.arrAny(
            "speakingBotIds", "speaking_bot_ids", "speakingIds", "speaking_ids", "speaking",
        ).stringIdsOrEmpty(*memberIdKeys).distinct()
        // 群聊消息正文：transcript 是主字段，其余是不同网关实现的常见别名
        val transcript = r.arrAny("transcript", "messages", "history", "items", "log", "events")
            .orEmpty()
            .mapNotNull { el -> (el as? JsonObject)?.let(::parseRoomMessage) }
        return BotModeModels.BotRoomInfo(
            id = id,
            name = r.strAny("name", "title", "roomName", "room_name") ?: id,
            color = r.strAny("color", "roomColor", "room_color") ?: "#d97706",
            purpose = r.strAny("purpose", "goal", "topic", "description").orEmpty(),
            notes = r.strAny("notes", "note").orEmpty(),
            workDir = r.strAny("workDir", "work_dir", "cwd", "dir").orEmpty(),
            memberIds = if (memberIds.isNotEmpty()) memberIds else members.map { it.id },
            members = members,
            mode = r.strAny("mode", "discussionMode", "discussion_mode") ?: "auto",
            leadBotId = r.strAny("leadBotId", "lead_bot_id", "lead", "leaderId", "leader_id").orEmpty(),
            status = r.strAny("status", "phase") ?: "idle",
            running = r.boolAny("running", "isRunning", "is_running", "active") == true,
            stopping = r.boolAny("stopping", "isStopping", "is_stopping") == true,
            needsYou = r.boolAny("needsYou", "needs_you", "needsHuman", "needs_human", "waitingForUser") == true,
            pausedReason = r.strAny("pausedReason", "paused_reason", "pauseReason").orEmpty(),
            currentSpeakerId = r.strAny(
                "currentSpeakerId", "current_speaker_id", "currentSpeaker",
                "speakerId", "speaker_id", "speaker",
            ).orEmpty(),
            speakingBotIds = speakingIds,
            transcript = transcript,
            updatedAt = r.strAny("updatedAt", "updated_at", "modifiedAt", "modified_at").orEmpty(),
        )
    }

    private fun parseModelCatalog(cat: JsonObject): BotModeModels.BotModelCatalog {
        val defObj = cat["default"] as? JsonObject
        val defaultSel = if (defObj != null) {
            val p = defObj.str("provider").orEmpty()
            val m = defObj.str("model").orEmpty()
            if (p.isNotBlank() && m.isNotBlank()) {
                BotModeModels.BotModelBinding(p, m, defObj.str("reasoningEffort").orEmpty())
            } else null
        } else null
        val groups = (cat["groups"] as? JsonArray).orEmpty().mapNotNull { el ->
            val g = el as? JsonObject ?: return@mapNotNull null
            val gid = g.str("id") ?: return@mapNotNull null
            val models = (g["models"] as? JsonArray).orEmpty().mapNotNull { mEl ->
                val m = mEl as? JsonObject ?: return@mapNotNull null
                val mid = m.str("id") ?: return@mapNotNull null
                val rObj = m["reasoning"] as? JsonObject
                val efforts = (rObj?.get("efforts") as? JsonArray).orEmpty().mapNotNull { eEl ->
                    val e = eEl as? JsonObject ?: return@mapNotNull null
                    val eid = e.str("id") ?: return@mapNotNull null
                    BotModeModels.BotReasoningEffort(eid, e.str("name") ?: eid)
                }
                BotModeModels.BotModelEntry(
                    id = mid,
                    name = m.str("name") ?: mid,
                    vision = m["vision"]?.jsonPrimitive?.booleanOrNull,
                    reasoningEfforts = efforts,
                    defaultEffort = rObj?.str("defaultEffort").orEmpty(),
                )
            }
            BotModeModels.BotModelGroup(
                id = gid,
                name = g.str("name") ?: gid,
                models = models,
            )
        }
        return BotModeModels.BotModelCatalog(defaultSelection = defaultSel, groups = groups)
    }

    private fun parseAvatarUpdateResponse(
        isSuccessful: Boolean,
        statusCode: Int,
        bodyText: String,
        requestedBotId: String,
        fallbackAvatar: BotModeModels.BotAvatarConfig?,
    ): BotModeModels.BotAvatarUpdateResult {
        if (!isSuccessful) {
            throw IllegalStateException(extractApiError(bodyText) ?: "更新 BOT 形象失败 ($statusCode)")
        }
        val root = json.parseToJsonElement(bodyText).jsonObject
        if (root["ok"]?.jsonPrimitive?.booleanOrNull != true) {
            throw IllegalStateException(root.str("error") ?: "更新 BOT 形象失败")
        }
        val stateObj = root["state"] as? JsonObject
        val botObj = root["bot"] as? JsonObject
        val parsedBot = botObj?.let(::parseBot)
        val parsedState = stateObj?.let(::parseState)
        val resolvedBotId = root.str("botId")?.takeIf { it.isNotBlank() } ?: parsedBot?.id ?: requestedBotId
        val parsedAvatar = parseAvatar(
            root["avatar"] as? JsonObject,
            fallbackColor = parsedBot?.color ?: fallbackAvatar?.color,
        ) ?: parsedBot?.avatar ?: fallbackAvatar ?: BotModeModels.BotAvatarConfig()
        return BotModeModels.BotAvatarUpdateResult(
            botId = resolvedBotId,
            avatar = parsedAvatar,
            bot = parsedBot,
            state = parsedState,
        )
    }

    private fun parseAvatarCatalog(cat: JsonObject): BotModeModels.BotAvatarCatalogInfo {
        val items = (cat["items"] as? JsonArray).orEmpty().mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val id = obj.str("id") ?: return@mapNotNull null
            val name = obj.str("name") ?: id
            val defJson = when {
                obj["json"] is JsonPrimitive -> obj.str("json").orEmpty()
                obj["definition"] is JsonObject -> obj["definition"].toString()
                obj["body"] is JsonObject && obj["eyes"] is JsonObject -> obj.toString()
                else -> ""
            }
            BotModeModels.BotAvatarCatalogItem(id = id, name = name, definitionJson = defJson)
        }
        val palettes = (cat["palettes"] as? JsonArray).orEmpty().mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val color = normalizeHexColor(
                obj.str("color") ?: obj.str("base") ?: obj.str("body"),
                "",
            )
            if (color.isBlank()) return@mapNotNull null
            val eyeColor = normalizeHexColor(
                obj.str("eyeColor") ?: obj.str("eye"),
                autoEyeColorFor(color),
            )
            val accent = normalizeHexColor(obj.str("accent"), "")
            BotModeModels.BotAvatarPalette(
                id = obj.str("id").orEmpty(),
                name = obj.str("name").orEmpty(),
                color = color,
                eyeColor = eyeColor,
                accent = accent,
            )
        }
        return BotModeModels.BotAvatarCatalogInfo(
            version = cat["version"]?.jsonPrimitive?.intOrNull ?: 1,
            defaultAvatarId = normalizeAvatarId(cat.str("defaultAvatarId")),
            defaultColor = normalizeHexColor(cat.str("defaultColor"), DEFAULT_AVATAR_COLOR),
            defaultEyeColor = normalizeHexColor(cat.str("defaultEyeColor"), DEFAULT_AVATAR_EYE_COLOR),
            items = items,
            palettes = palettes,
        )
    }

    private fun parseArtifact(obj: JsonObject): BotModeModels.BotArtifact? {
        val id = obj.str("id") ?: obj.str("artifact_id") ?: obj.str("artifactId") ?: return null
        return BotModeModels.BotArtifact(
            id = id,
            botId = obj.str("botId") ?: obj.str("bot_id").orEmpty(),
            botName = obj.str("botName") ?: obj.str("bot_name").orEmpty(),
            roomId = obj.str("roomId") ?: obj.str("room_id").orEmpty(),
            roomName = obj.str("roomName") ?: obj.str("room_name").orEmpty(),
            messageId = obj.str("messageId") ?: obj.str("message_id").orEmpty(),
            title = obj.str("title").orEmpty(),
            filename = obj.str("filename") ?: obj.str("name").orEmpty(),
            kind = obj.str("kind") ?: "artifact",
            artifactType = obj.str("artifactType") ?: obj.str("artifact_type") ?: obj.str("type").orEmpty(),
            mimeType = obj.str("mimeType") ?: obj.str("mime_type") ?: "application/octet-stream",
            sizeBytes = obj["sizeBytes"]?.jsonPrimitive?.longOrNull
                ?: obj["size_bytes"]?.jsonPrimitive?.longOrNull
                ?: obj["size"]?.jsonPrimitive?.longOrNull
                ?: 0L,
            sha256 = obj.str("sha256").orEmpty(),
            sourcePath = obj.str("sourcePath") ?: obj.str("source_path").orEmpty(),
            downloadUrl = obj.str("downloadUrl") ?: obj.str("download_url").orEmpty(),
            createdAt = obj.str("createdAt") ?: obj.str("created_at") ?: obj.str("updatedAt") ?: obj.str("updated_at").orEmpty(),
            source = obj.str("source").orEmpty(),
        )
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.content

    /** 对象映射形态（`{ "<id>": {...} }`）没有显式 id 时，用 map 的 key 补上。 */
    private fun withFallbackId(obj: JsonObject, idKey: String, fallbackId: String): JsonObject =
        if (obj.strAny(idKey, "botId", "bot_id", "roomId", "room_id") != null) obj
        else JsonObject(obj + (idKey to JsonPrimitive(fallbackId)))

    // ---- 字段别名容错：网关侧可能是 camelCase / snake_case / 语义化命名 ----

    private fun JsonObject.strAny(vararg keys: String): String? {
        for (k in keys) {
            val v = (this[k] as? JsonPrimitive)?.content?.trim()
            if (!v.isNullOrBlank()) return v
        }
        return null
    }

    private fun JsonObject.boolAny(vararg keys: String): Boolean? {
        for (k in keys) {
            val p = this[k] as? JsonPrimitive ?: continue
            p.booleanOrNull?.let { return it }
            when (p.content.trim().lowercase()) {
                "true", "1", "yes", "on" -> return true
                "false", "0", "no", "off" -> return false
            }
        }
        return null
    }

    private fun JsonObject.intAny(vararg keys: String): Int? {
        for (k in keys) {
            val p = this[k] as? JsonPrimitive ?: continue
            p.intOrNull?.let { return it }
            p.content.trim().toIntOrNull()?.let { return it }
        }
        return null
    }

    private fun JsonObject.longAny(vararg keys: String): Long? {
        for (k in keys) {
            val p = this[k] as? JsonPrimitive ?: continue
            p.longOrNull?.let { return it }
            p.content.trim().toLongOrNull()?.let { return it }
        }
        return null
    }

    private fun JsonObject.objAny(vararg keys: String): JsonObject? {
        for (k in keys) {
            (this[k] as? JsonObject)?.let { return it }
        }
        return null
    }

    private fun JsonObject.arrAny(vararg keys: String): JsonArray? {
        for (k in keys) {
            (this[k] as? JsonArray)?.let { return it }
        }
        return null
    }

    /** 字符串 id 数组：元素既可能是 `"bot_a"`，也可能是 `{ "id": "bot_a" }`。 */
    private fun JsonArray.stringIds(vararg idKeys: String): List<String> = mapNotNull { el ->
        when (el) {
            is JsonPrimitive -> el.content.takeIf { it.isNotBlank() }
            is JsonObject -> el.strAny(*idKeys)
            else -> null
        }
    }

    private fun JsonArray?.stringIdsOrEmpty(vararg idKeys: String): List<String> =
        this?.stringIds(*idKeys).orEmpty()

    /** 消息正文：纯字符串，或 OpenAI 风格的 blocks（`[{type:"text", text:"..."}]`）。 */
    private fun JsonObject.anyText(vararg keys: String): String {
        strAny(*keys)?.let { return it }
        return when (val content = this["content"] ?: this["blocks"]) {
            is JsonPrimitive -> content.content
            is JsonArray -> content.joinToString("") { el ->
                when (el) {
                    is JsonPrimitive -> el.content
                    is JsonObject -> el.strAny("text", "content", "value").orEmpty()
                    else -> ""
                }
            }
            is JsonObject -> content.strAny("text", "content", "value").orEmpty()
            else -> ""
        }
    }

    companion object {
        const val DEFAULT_AVATAR_ID = "shape-sphere"
        const val DEFAULT_AVATAR_COLOR = "#ff8a1f"
        const val DEFAULT_AVATAR_EYE_COLOR = "#1b1b1b"
        const val MAX_CUSTOM_JSON_BYTES = 32 * 1024
        /** 虚拟屏画质档位默认值（与网关 quality_mode 一致）。 */
        const val DEFAULT_SCREEN_QUALITY = "high"
        private val SCREEN_QUALITY_MODES = setOf("high", "balanced", "low")

        /** 画质档位归一化：非法值回退 high（对齐网关 normalize_quality_mode）。 */
        fun normalizeScreenQuality(raw: String?): String =
            raw?.trim()?.lowercase()?.takeIf { it in SCREEN_QUALITY_MODES } ?: DEFAULT_SCREEN_QUALITY

        /** 从 `{config:{quality_mode}}`（宿主包一层）或网关原始的 `{quality_mode}` 里取档位。 */
        fun parseScreenQuality(root: JsonObject): String {
            val cfg = (root["config"] as? JsonObject) ?: root
            val raw = cfg["quality_mode"]?.jsonPrimitive?.content
                ?: cfg["qualityMode"]?.jsonPrimitive?.content
            return normalizeScreenQuality(raw)
        }

        /** 受支持的帧率上限档位（与网关 SUPPORTED_FRAME_RATES 对齐）。 */
        val SCREEN_FRAME_RATES = listOf(60, 30, 15)
        const val DEFAULT_SCREEN_FRAME_RATE = 30

        /** 帧率归一化：非法值回退 30（对齐网关 normalize_frame_rate）。 */
        fun normalizeScreenFrameRate(raw: Int?): Int =
            raw?.takeIf { it in SCREEN_FRAME_RATES } ?: DEFAULT_SCREEN_FRAME_RATE

        /** 从宿主 `{config:{frameRate}}` 或网关 `{frame_rate}` 里取帧率上限。 */
        fun parseScreenFrameRate(root: JsonObject): Int {
            val cfg = (root["config"] as? JsonObject) ?: root
            val raw = cfg["frame_rate"]?.jsonPrimitive?.intOrNull
                ?: cfg["frameRate"]?.jsonPrimitive?.intOrNull
            return normalizeScreenFrameRate(raw)
        }

        /** 与 Image-bot 当前内置形象一一对应：SHAPES（sphere/star）+ gallery（ghost/guardian/neko/orbiter/spark）。 */
        private val BUILTIN_AVATAR_IDS = setOf(
            "ghost", "guardian", "neko", "orbiter", "spark",
            "shape-sphere", "shape-star",
        )

        private val SHAPE_SHORTHANDS = setOf("sphere", "star")

        /** Image-bot 材质：clay 黏土 / plush 毛绒 / flat 平面（兼容旧值 fluffy）。 */
        private fun normalizeMaterial(raw: String?, fallback: String): String =
            when (raw?.trim()?.lowercase()) {
                "clay", "黏土", "橡皮泥" -> "clay"
                "plush", "fluffy", "毛绒" -> "plush"
                "flat", "平面", "扁平" -> "flat"
                else -> fallback
            }

        private val HEX3_REGEX = Regex("^#([0-9a-fA-F]{3})$")
        private val HEX6_REGEX = Regex("^#([0-9a-fA-F]{6})$")

        fun normalizeAvatarId(raw: String?): String {
            val clean = raw?.trim()?.lowercase().orEmpty()
            if (clean.isEmpty()) return DEFAULT_AVATAR_ID
            if (clean in BUILTIN_AVATAR_IDS) return clean
            if (clean in SHAPE_SHORTHANDS) return "shape-$clean"
            return DEFAULT_AVATAR_ID
        }

        fun normalizeHexColor(raw: String?, fallback: String = DEFAULT_AVATAR_COLOR): String {
            val clean = raw?.trim()?.lowercase().orEmpty()
            if (HEX6_REGEX.matches(clean)) return clean
            val m3 = HEX3_REGEX.matchEntire(clean)
            if (m3 != null) {
                val g = m3.groupValues[1]
                return "#${g[0]}${g[0]}${g[1]}${g[1]}${g[2]}${g[2]}"
            }
            return fallback
        }

        fun autoEyeColorFor(bodyHex: String): String {
            val norm = normalizeHexColor(bodyHex, DEFAULT_AVATAR_COLOR)
            val r = norm.substring(1, 3).toInt(16) / 255.0
            val g = norm.substring(3, 5).toInt(16) / 255.0
            val b = norm.substring(5, 7).toInt(16) / 255.0
            val luma = 0.299 * r + 0.587 * g + 0.114 * b
            return if (luma < 0.48) "#f8fafc" else "#1b1b1b"
        }

        fun normalizeAvatar(
            avatar: BotModeModels.BotAvatarConfig,
            fallbackColor: String? = null,
        ): BotModeModels.BotAvatarConfig {
            val baseFallback = normalizeHexColor(fallbackColor, DEFAULT_AVATAR_COLOR)
            val color = normalizeHexColor(avatar.color, baseFallback)
            val eyeColor = normalizeHexColor(avatar.eyeColor, autoEyeColorFor(color))
            // 兼容旧网关：旧协议只认 flat/fluffy，黏土被存成 material=flat + clay=true。
            // 新协议直接认 clay/plush/flat；旧值 fluffy 映射为 plush。
            val rawMaterial = normalizeMaterial(avatar.material, "")
            val material = when (rawMaterial) {
                "plush" -> "plush"
                "clay" -> "clay"
                "flat" -> if (avatar.clay) "clay" else "flat"
                else -> if (avatar.clay) "clay" else "flat"
            }
            val yaw = roundDecimals(avatar.yaw.coerceIn(-0.9f, 0.9f), 4)
            val pitch = roundDecimals(avatar.pitch.coerceIn(-0.6f, 0.6f), 4)
            val depth = roundDecimals(avatar.depth.coerceIn(0f, 14f), 2)
            val customTrim = avatar.customJson.trim()
            val safeCustom = if (customTrim.toByteArray(Charsets.UTF_8).size <= MAX_CUSTOM_JSON_BYTES) customTrim else ""
            return BotModeModels.BotAvatarConfig(
                avatarId = normalizeAvatarId(avatar.avatarId),
                customJson = safeCustom,
                color = color,
                eyeColor = eyeColor,
                material = material,
                clay = material != "flat",
                yaw = yaw,
                pitch = pitch,
                orbit = avatar.orbit,
                badge = avatar.badge,
                depth = depth,
                followPointer = avatar.followPointer,
            )
        }

        fun parseAvatar(
            obj: JsonObject?,
            fallbackColor: String? = null,
        ): BotModeModels.BotAvatarConfig? {
            if (obj == null) return null
            val baseFallback = normalizeHexColor(fallbackColor, DEFAULT_AVATAR_COLOR)
            val color = normalizeHexColor((obj["color"] as? JsonPrimitive)?.content, baseFallback)
            val rawEye = (obj["eyeColor"] as? JsonPrimitive)?.content
            val eyeColor = if (rawEye.isNullOrBlank()) autoEyeColorFor(color) else normalizeHexColor(rawEye, autoEyeColorFor(color))
            val badgePrim = obj["badge"] as? JsonPrimitive
            val badge = badgePrim?.booleanOrNull ?: when (badgePrim?.content?.trim()?.lowercase()) {
                "red", "blue", "true", "1" -> true
                else -> false
            }
            val rawMaterial = (obj["material"] as? JsonPrimitive)?.content
            val rawClay = (obj["clay"] as? JsonPrimitive)?.booleanOrNull
            val material = when (normalizeMaterial(rawMaterial, "")) {
                "plush" -> "plush"
                "clay" -> "clay"
                "flat" -> if (rawClay == true) "clay" else "flat"
                else -> if (rawClay == false) "flat" else "clay"
            }
            val rawAvatar = BotModeModels.BotAvatarConfig(
                avatarId = (obj["avatarId"] as? JsonPrimitive)?.content ?: DEFAULT_AVATAR_ID,
                customJson = (obj["customJson"] as? JsonPrimitive)?.content.orEmpty(),
                color = color,
                eyeColor = eyeColor,
                material = material,
                clay = material != "flat",
                yaw = (obj["yaw"] as? JsonPrimitive)?.floatOrNull ?: 0f,
                pitch = (obj["pitch"] as? JsonPrimitive)?.floatOrNull ?: 0f,
                orbit = (obj["orbit"] as? JsonPrimitive)?.booleanOrNull ?: false,
                badge = badge,
                depth = (obj["depth"] as? JsonPrimitive)?.floatOrNull ?: 6f,
                followPointer = (obj["followPointer"] as? JsonPrimitive)?.booleanOrNull ?: true,
            )
            return normalizeAvatar(rawAvatar, fallbackColor = baseFallback)
        }

        fun avatarToJson(avatar: BotModeModels.BotAvatarConfig): JsonObject {
            val n = normalizeAvatar(avatar)
            return buildJsonObject {
                put("avatarId", n.avatarId)
                put("customJson", n.customJson)
                put("color", n.color)
                put("eyeColor", n.eyeColor)
                // 线上协议保持向后兼容：旧网关只接受 flat/fluffy，且用 clay 布尔表达黏土。
                // 新网关同时兼容这套旧编码（fluffy -> plush，flat+clay=true -> clay）。
                put("material", if (n.material == "plush") "fluffy" else "flat")
                put("clay", n.material != "flat")
                put("yaw", n.yaw.toDouble())
                put("pitch", n.pitch.toDouble())
                put("orbit", n.orbit)
                put("badge", n.badge)
                put("depth", n.depth.toDouble())
                put("followPointer", n.followPointer)
            }
        }

        /**
         * 解析 RFC 5987 `Content-Disposition` 响应头中的真实文件名：
         * 优先 `filename*=UTF-8''...`（支持中文文件名），其次 `filename="..."`。
         */
        fun parseContentDispositionFilename(header: String?): String? {
            if (header.isNullOrBlank()) return null
            val starMatch = Regex("filename\\*\\s*=\\s*(?:UTF-8|utf-8)''([^;\\r\\n]+)").find(header)
            if (starMatch != null) {
                val raw = starMatch.groupValues[1].trim().trim('"')
                val decoded = runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
                if (decoded.isNotBlank()) return decoded
            }
            val plainMatch = Regex("filename\\s*=\\s*\"([^\"]+)\"|filename\\s*=\\s*([^;\\s\\r\\n]+)").find(header)
            if (plainMatch != null) {
                val raw = (plainMatch.groupValues[1].ifBlank { plainMatch.groupValues[2] }).trim()
                if (raw.isNotBlank()) return raw
            }
            return null
        }

        private fun roundDecimals(value: Float, decimals: Int): Float {
            if (!value.isFinite()) return 0f
            var factor = 1.0
            repeat(decimals) { factor *= 10.0 }
            return ((value * factor).roundToInt() / factor).toFloat()
        }
    }
}
