package com.dsh.remote.gateway

import com.dsh.remote.net.DshRpc
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.net.URLEncoder

/**
 * 通过 DSH 网关 `/botmode/api/...` 同源通道转发 BOT 模式全部控制面、消息派发与虚拟屏能力。
 */
class BotModeClient(private val rpc: DshRpc) {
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
                error = "当前 DSH 网关未安装或未启用 dsh-botmode 插件",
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
        )
    }

    suspend fun command(
        type: String,
        payload: JsonObject = JsonObject(emptyMap()),
        timeoutMs: Long = 30_000,
    ): Result<BotModeModels.BotCommandResult> = runCatching {
        val bodyObj = buildJsonObject {
            put("type", type)
            payload.forEach { (k, v) -> put(k, v) }
        }
        val res = rpc.httpCall(
            method = "POST",
            path = "/botmode/api/command",
            body = bodyObj.toString().toByteArray(Charsets.UTF_8),
            contentType = "application/json; charset=utf-8",
            accept = "application/json",
            timeoutMs = timeoutMs,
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
        val payload = buildJsonObject {
            if (!botId.isNullOrBlank()) put("botId", botId)
            put("draft", buildJsonObject {
                put("name", draft.name.trim())
                put("role", draft.role.trim())
                put("instructions", draft.instructions.trim())
                put("color", draft.color.ifBlank { "#4d6bfe" })
                put("sectionId", draft.sectionId.ifBlank { "general" })
                put("approvalPolicy", draft.approvalPolicy.ifBlank { "ask" })
                put("model", buildJsonObject {
                    put("provider", draft.model.provider.trim())
                    put("model", draft.model.model.trim())
                    put("reasoningEffort", draft.model.reasoningEffort.trim())
                })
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
    ): Result<BotModeModels.BotCommandResult> {
        val payload = buildJsonObject {
            put("botId", botId)
            put("text", text)
            if (images.isNotEmpty()) {
                put("images", buildJsonArray {
                    images.forEach { img ->
                        add(buildJsonObject {
                            put("attachmentId", img.attachmentId)
                            put("mediaType", img.mediaType)
                        })
                    }
                })
            }
        }
        return command("bot.dispatch", payload)
    }

    suspend fun stopBot(botId: String): Result<BotModeModels.BotCommandResult> =
        command("bot.stop", buildJsonObject { put("botId", botId) })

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
        command("screen.start", buildJsonObject { put("botId", botId) }, timeoutMs = 45_000)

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

    suspend fun routineSave(
        botId: String,
        name: String,
        cron: String,
        prompt: String,
        enabled: Boolean = true,
    ): Result<BotModeModels.BotCommandResult> = command("routine.save", buildJsonObject {
        put("botId", botId)
        put("name", name)
        put("cron", cron)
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

    private fun extractApiError(body: String): String? {
        if (body.isBlank()) return null
        return runCatching {
            val obj = json.parseToJsonElement(body).jsonObject
            obj.str("error") ?: obj.str("detail")
        }.getOrNull()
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
        val bots = (obj["bots"] as? JsonArray).orEmpty().mapNotNull { el ->
            (el as? JsonObject)?.let(::parseBot)
        }
        val rooms = (obj["rooms"] as? JsonArray).orEmpty().mapNotNull { el ->
            (el as? JsonObject)?.let(::parseRoom)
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
            )
        }
        val sgObj = obj["screenGateway"] as? JsonObject
        val screenGateway = BotModeModels.BotScreenGatewayInfo(
            available = sgObj?.get("available")?.jsonPrimitive?.booleanOrNull == true,
            gatewayUrl = sgObj?.str("gatewayUrl").orEmpty(),
            autoStartable = sgObj?.get("autoStartable")?.jsonPrimitive?.booleanOrNull == true,
            starting = sgObj?.get("starting")?.jsonPrimitive?.booleanOrNull == true,
            error = sgObj?.str("error").orEmpty(),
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
        return BotModeModels.BotModeSnapshot(
            supported = true,
            version = obj["version"]?.jsonPrimitive?.intOrNull ?: 0,
            sections = sections,
            bots = bots,
            rooms = rooms,
            screens = screensMap,
            screenGateway = screenGateway,
            routines = routines,
            approvals = approvals,
            questions = questions,
            screenHelps = screenHelps,
        )
    }

    private fun parseBot(b: JsonObject): BotModeModels.BotInfo? {
        val id = b.str("id") ?: return null
        val mObj = b["model"] as? JsonObject
        return BotModeModels.BotInfo(
            id = id,
            name = b.str("name") ?: id,
            role = b.str("role").orEmpty(),
            instructions = b.str("instructions").orEmpty(),
            color = b.str("color") ?: "#4d6bfe",
            sectionId = b.str("sectionId") ?: "general",
            hidden = b["hidden"]?.jsonPrimitive?.booleanOrNull == true,
            pinned = b["pinned"]?.jsonPrimitive?.booleanOrNull == true,
            order = b["order"]?.jsonPrimitive?.intOrNull ?: 0,
            dir = b.str("dir").orEmpty(),
            sessionId = b.str("sessionId").orEmpty(),
            model = BotModeModels.BotModelBinding(
                provider = mObj?.str("provider").orEmpty(),
                model = mObj?.str("model").orEmpty(),
                reasoningEffort = mObj?.str("reasoningEffort").orEmpty(),
            ),
            approvalPolicy = b.str("approvalPolicy") ?: "ask",
            running = b["running"]?.jsonPrimitive?.booleanOrNull == true,
            queued = b["queued"]?.jsonPrimitive?.intOrNull ?: 0,
            inRoom = b["inRoom"]?.jsonPrimitive?.booleanOrNull == true,
            activeRoomId = b.str("activeRoomId").orEmpty(),
            lastTurnAt = b.str("lastTurnAt").orEmpty(),
            lastReply = b.str("lastReply").orEmpty(),
            lastError = b.str("lastError").orEmpty(),
        )
    }

    private fun parseRoom(r: JsonObject): BotModeModels.BotRoomInfo? {
        val id = r.str("id") ?: return null
        val memberIds = (r["memberIds"] as? JsonArray).orEmpty().mapNotNull { el ->
            (el as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
        }
        val members = (r["members"] as? JsonArray).orEmpty().mapNotNull { el ->
            val m = el as? JsonObject ?: return@mapNotNull null
            val mid = m.str("id") ?: return@mapNotNull null
            BotModeModels.BotRoomMember(
                id = mid,
                name = m.str("name") ?: mid,
                role = m.str("role").orEmpty(),
                color = m.str("color") ?: "#4d6bfe",
            )
        }
        val speakingIds = (r["speakingBotIds"] as? JsonArray).orEmpty().mapNotNull { el ->
            (el as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
        }
        val transcript = (r["transcript"] as? JsonArray).orEmpty().mapNotNull { el ->
            val item = el as? JsonObject ?: return@mapNotNull null
            val tid = item.str("id") ?: "msg-${item.hashCode()}"
            BotModeModels.BotRoomMessage(
                id = tid,
                kind = item.str("kind") ?: "bot",
                botId = item.str("botId").orEmpty(),
                botName = item.str("botName").orEmpty(),
                color = item.str("color") ?: "#4d6bfe",
                text = item.str("text").orEmpty(),
                at = item.str("at").orEmpty(),
                seq = item["seq"]?.jsonPrimitive?.intOrNull ?: 0,
            )
        }
        return BotModeModels.BotRoomInfo(
            id = id,
            name = r.str("name") ?: id,
            color = r.str("color") ?: "#d97706",
            purpose = r.str("purpose").orEmpty(),
            notes = r.str("notes").orEmpty(),
            workDir = r.str("workDir").orEmpty(),
            memberIds = memberIds,
            members = members,
            mode = r.str("mode") ?: "auto",
            leadBotId = r.str("leadBotId").orEmpty(),
            status = r.str("status") ?: "idle",
            running = r["running"]?.jsonPrimitive?.booleanOrNull == true,
            stopping = r["stopping"]?.jsonPrimitive?.booleanOrNull == true,
            needsYou = r["needsYou"]?.jsonPrimitive?.booleanOrNull == true,
            pausedReason = r.str("pausedReason").orEmpty(),
            currentSpeakerId = r.str("currentSpeakerId").orEmpty(),
            speakingBotIds = speakingIds,
            transcript = transcript,
            updatedAt = r.str("updatedAt").orEmpty(),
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

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.content
}
