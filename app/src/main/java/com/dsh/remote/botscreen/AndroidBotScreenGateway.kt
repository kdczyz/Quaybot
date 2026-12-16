package com.dsh.remote.botscreen

import android.content.Context
import android.util.Log
import com.dsh.remote.localdsh.LocalDshPaths
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/**
 * Android 原生轻量 BotScreen API v4 网关（仅绑定 `127.0.0.1:<随机端口>` + 随机 `X-Admin-Token`）。
 *
 * 特点：
 * - 零第三方服务端依赖，直接基于 JDK `ServerSocket` + 标准 RFC 6455 WebSocket 握手/分帧；
 * - 100% 兼容 `dsh-quay-bot` 的 `ScreenBridge` v4 契约（管理面 + Agent 面 + `DSH1` 增量流 + `/api/system`）；
 * - 供本机 PRoot 内的 `dsh web` 通过回环直连，同时暴露进程内单例 `manager()` 供 QuayBot 侧栏本机直通渲染。
 */
class AndroidBotScreenServer(
    val manager: AndroidBotScreenManager,
    val adminToken: String = generateToken(),
    private val bindPort: Int = 0,
) {
    data class Endpoint(
        val port: Int,
        val adminToken: String,
    ) {
        val baseUrl: String get() = "http://127.0.0.1:$port"
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val executor = Executors.newCachedThreadPool { r ->
        Thread(r, "botscreen-http").apply { isDaemon = true }
    }
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile var endpoint: Endpoint? = null
        private set

    fun isRunning(): Boolean = serverSocket?.isClosed == false && endpoint != null

    @Synchronized
    fun start(): Endpoint {
        val existing = endpoint
        val ss = serverSocket
        if (existing != null && ss != null && !ss.isClosed) return existing

        val socket = ServerSocket(bindPort, 32, InetAddress.getByName("127.0.0.1"))
        val ep = Endpoint(port = socket.localPort, adminToken = adminToken)
        serverSocket = socket
        endpoint = ep

        Thread({
            while (!socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                executor.execute { handleConnection(client) }
            }
        }, "botscreen-accept").apply {
            isDaemon = true
            start()
        }
        runCatching { Log.i(TAG, "AndroidBotScreenServer started at ${ep.baseUrl}") }
        return ep
    }

    @Synchronized
    fun stop() {
        runCatching { serverSocket?.close() }
        serverSocket = null
        endpoint = null
        manager.shutdown()
    }

    private fun handleConnection(socket: Socket) {
        try {
            socket.soTimeout = 30_000
            socket.tcpNoDelay = true
            val input = BufferedInputStream(socket.getInputStream())
            val output = socket.getOutputStream()
            val headerBytes = readUntilHeaderEnd(input) ?: return
            val headerText = String(headerBytes, Charsets.UTF_8)
            val lines = headerText.split("\r\n")
            val reqLine = lines.firstOrNull()?.split(' ') ?: return
            if (reqLine.size < 2) return
            val method = reqLine[0].uppercase()
            val rawTarget = reqLine[1]
            val path = rawTarget.substringBefore('?')
            val query = parseQuery(rawTarget.substringAfter('?', ""))

            val headers = HashMap<String, String>()
            for (i in 1 until lines.size) {
                val idx = lines[i].indexOf(':')
                if (idx > 0) {
                    headers[lines[i].substring(0, idx).trim().lowercase()] = lines[i].substring(idx + 1).trim()
                }
            }

            // 1) WebSocket Upgrade: /ws/screens/{bot_id}/stream
            val wsMatch = Regex("^/ws/screens/([^/]+)/stream$").matchEntire(path)
            if (wsMatch != null && headers["upgrade"]?.equals("websocket", ignoreCase = true) == true) {
                val botId = urlDecode(wsMatch.groupValues[1])
                handleWebSocketStream(socket, input, output, botId, headers, query)
                return
            }

            // 2) 长连接流式端点：/api/screens/{bot_id}/stream 与 /api/system/stream
            val tileStreamMatch = Regex("^/api/screens/([^/]+)/stream$").matchEntire(path)
            if (method == "GET" && tileStreamMatch != null) {
                if (!checkAdmin(headers)) {
                    writeJson(output, 401, buildJsonObject { put("detail", "unauthorized") })
                    return
                }
                val botId = urlDecode(tileStreamMatch.groupValues[1])
                handleHttpTileStream(socket, output, botId, query)
                return
            }
            if (method == "GET" && (path == "/api/system/stream" || path == "/api/host/stream")) {
                if (!checkAdmin(headers)) {
                    writeJson(output, 401, buildJsonObject { put("detail", "unauthorized") })
                    return
                }
                handleSystemSseStream(socket, output, query)
                return
            }

            // 3) 读取普通请求体（文件上传最大 32MB，普通 JSON 最大 4MB）
            val contentLength = headers["content-length"]?.toIntOrNull()?.coerceIn(0, 32 * 1024 * 1024) ?: 0
            val bodyBytes = if (contentLength > 0) {
                readExact(input, contentLength) ?: ByteArray(0)
            } else {
                ByteArray(0)
            }

            dispatchRest(method, path, query, headers, bodyBytes, output)
        } catch (e: Exception) {
            runCatching { Log.d(TAG, "Connection closed/error: ${e.message}") }
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun dispatchRest(
        method: String,
        path: String,
        query: Map<String, String>,
        headers: Map<String, String>,
        bodyBytes: ByteArray,
        output: OutputStream,
    ) {
        // ---- 免鉴权健康探针 ----
        if (method == "GET" && path == "/healthz") {
            writeJson(
                output,
                200,
                buildJsonObject {
                    put("ok", true)
                    put("api_version", BotScreenConfig.GATEWAY_API_VERSION)
                    put("backend", BotScreenConfig.BACKEND_ID)
                    put("pid", runCatching { android.os.Process.myPid() }.getOrDefault(0))
                    put("capabilities", buildJsonArray {
                        listOf(
                            "ensure",
                            "tile_stream",
                            "xtest_input",
                            "ratio_coords",
                            "human_pause",
                            "system_info",
                            "host_system",
                            "android_native",
                            "browser_mcp",
                            "dom_semantics",
                        ).forEach { add(JsonPrimitive(it)) }
                    })
                    put("bots", manager.listScreensJson()["screens"]?.jsonArray?.size ?: 0)
                },
            )
            return
        }

        // ---- Agent 面（校验 X-Agent-Token） ----
        val agentMatch = Regex("^/api/agent/([^/]+)/([^/]+)$").matchEntire(path)
        if (agentMatch != null) {
            val botId = urlDecode(agentMatch.groupValues[1])
            val action = agentMatch.groupValues[2]
            handleAgentRoute(method, botId, action, query, headers, bodyBytes, output)
            return
        }

        // ---- 管理面（校验 X-Admin-Token / Bearer Token） ----
        if (!checkAdmin(headers)) {
            writeJson(output, 401, buildJsonObject { put("detail", "invalid admin token") })
            return
        }

        // ---- MCP Streamable HTTP 端点：/mcp（向手机端本机 DSH 暴露 mcp__browser__* 语义浏览器工具） ----
        if (path == "/mcp") {
            val sessionId = headers["mcp-session-id"]?.takeIf { it.isNotBlank() } ?: "qbot-browser"
            val reply = AndroidBrowserMcpHandler.handleHttp(
                method = method,
                rawBody = String(bodyBytes, Charsets.UTF_8),
                sessionId = sessionId,
                manager = manager,
            )
            val respBytes = reply.body?.toByteArray(Charsets.UTF_8) ?: ByteArray(0)
            writeBytes(output, reply.statusCode, respBytes, "application/json; charset=utf-8", reply.extraHeaders)
            return
        }

        if (method == "GET" && path in SYSTEM_INFO_PATHS) {
            val diskPaths = query["disk_path"]?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
            writeJson(output, 200, manager.collectHostSystemJson(diskPaths))
            return
        }
        if (path == "/api/system/config") {
            if (method == "GET") {
                writeJson(output, 200, buildJsonObject {
                    put("ok", true)
                    put("config", manager.systemConfigJson())
                })
                return
            }
            if (method == "PUT" || method == "POST") {
                val body = parseJsonObject(bodyBytes)
                val fps = body?.get("frame_rate")?.jsonPrimitive?.intOrNull
                val qm = body?.get("quality_mode")?.jsonPrimitive?.contentOrNull
                manager.updateRuntimeSettings(fps, qm)
                body?.get("stream_interval_sec")?.jsonPrimitive?.doubleOrNull?.let {
                    manager.systemConfigStreamIntervalSec = it.coerceIn(0.5, 30.0)
                }
                val dpArr = (body?.get("disk_paths") as? JsonArray)
                    ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim() }
                    ?.filter { it.isNotEmpty() }
                if (!dpArr.isNullOrEmpty()) manager.systemConfigDiskPaths = dpArr
                writeJson(output, 200, buildJsonObject {
                    put("ok", true)
                    put("config", manager.systemConfigJson())
                })
                return
            }
        }
        if (method == "POST" && path == "/api/admin/shutdown") {
            writeJson(output, 200, buildJsonObject { put("ok", true) })
            executor.execute { stop() }
            return
        }
        if (method == "GET" && path == "/api/screens") {
            writeJson(output, 200, manager.listScreensJson())
            return
        }
        if (method == "POST" && path == "/api/brake") {
            writeJson(output, 200, manager.brakeAll())
            return
        }

        val screenRoot = Regex("^/api/screens/([^/]+)$").matchEntire(path)
        if (screenRoot != null) {
            val botId = urlDecode(screenRoot.groupValues[1])
            when (method) {
                "GET" -> {
                    val w = manager.get(botId)
                    if (w == null) writeJson(output, 404, buildJsonObject { put("detail", "unknown bot: $botId") })
                    else writeJson(output, 200, w.statusJson())
                    return
                }
                "DELETE" -> {
                    writeJson(output, 200, manager.purge(botId))
                    return
                }
            }
        }

        val screenAction = Regex("^/api/screens/([^/]+)/([^/]+)$").matchEntire(path)
        if (screenAction != null) {
            val botId = urlDecode(screenAction.groupValues[1])
            val sub = screenAction.groupValues[2]
            handleScreenSubRoute(method, botId, sub, query, headers, bodyBytes, output)
            return
        }

        val fileItem = Regex("^/api/screens/([^/]+)/files/([^/]+)$").matchEntire(path)
        if (fileItem != null) {
            val botId = urlDecode(fileItem.groupValues[1])
            val safeName = File(urlDecode(fileItem.groupValues[2])).name
            val worker = manager.ensure(botId)
            val target = File(worker.downloadsDir, safeName)
            when (method) {
                "GET" -> {
                    if (!target.isFile) {
                        writeJson(output, 404, buildJsonObject { put("detail", "file not found") })
                    } else {
                        writeBytes(
                            output,
                            200,
                            target.readBytes(),
                            "application/octet-stream",
                            mapOf("Content-Disposition" to """attachment; filename="$safeName""""),
                        )
                    }
                    return
                }
                "DELETE" -> {
                    if (target.isFile && target.delete()) {
                        writeJson(output, 200, buildJsonObject { put("deleted", safeName) })
                    } else {
                        writeJson(output, 404, buildJsonObject { put("detail", "file not found") })
                    }
                    return
                }
            }
        }

        writeJson(output, 404, buildJsonObject { put("detail", "not found: $path") })
    }

    private fun handleScreenSubRoute(
        method: String,
        botId: String,
        sub: String,
        query: Map<String, String>,
        headers: Map<String, String>,
        bodyBytes: ByteArray,
        output: OutputStream,
    ) {
        try {
            when {
                method == "POST" && sub == "ensure" -> {
                    val autoStart = query["auto_start"] == "1" || query["auto_start"] == "true"
                    val worker = manager.ensure(botId, autoStart = autoStart)
                    val base = worker.statusJson()
                    writeJson(output, 200, buildJsonObject {
                        for ((k, v) in base) put(k, v)
                        put("agent_token", worker.agentToken)
                    })
                }
                method == "POST" && sub == "start" -> {
                    val body = parseJsonObject(bodyBytes)
                    val initialUrl = extractInitialUrlFromApps(body)
                    writeJson(output, 200, manager.start(botId, initialUrl))
                }
                method == "POST" && sub == "stop" -> writeJson(output, 200, manager.stop(botId))
                method == "POST" && sub == "freeze" -> {
                    val deep = query["deep"] == "1" || query["deep"] == "true"
                    writeJson(output, 200, manager.freeze(botId, deep = deep))
                }
                method == "POST" && sub == "thaw" -> writeJson(output, 200, manager.thaw(botId))
                method == "POST" && sub == "takeover" -> {
                    val reason = query["reason"]?.ifBlank { "human" } ?: "human"
                    writeJson(output, 200, manager.takeover(botId, reason))
                }
                method == "POST" && sub == "release" -> writeJson(output, 200, manager.release(botId))
                method == "POST" && sub == "brake" -> writeJson(output, 200, manager.brake(botId))
                method == "POST" && sub == "human_input" -> {
                    val worker = manager.ensure(botId)
                    val body = parseJsonObject(bodyBytes)
                        ?: run {
                            writeJson(output, 400, buildJsonObject { put("detail", "invalid JSON") })
                            return
                        }
                    val (status, resp) = applyHumanInput(worker, body)
                    writeJson(output, status, resp)
                }
                method == "GET" && sub == "preview" -> {
                    val worker = manager.ensure(botId)
                    val cached = query["cached"] != "0"
                    val onlyCached = query["only_cached"] == "1"
                    val shot = worker.preview(cached = cached, onlyCached = onlyCached)
                    if (shot == null) {
                        writeJson(output, 409, buildJsonObject { put("detail", "screen preview unavailable") })
                        return
                    }
                    val extra = buildMap {
                        if (shot.etag.isNotBlank()) put("ETag", shot.etag)
                        put("X-Screen-Width", shot.width.toString())
                        put("X-Screen-Height", shot.height.toString())
                        if (shot.frozen) put("X-Screen-Frozen", "true")
                    }
                    val inm = headers["if-none-match"]?.trim()
                    if (!inm.isNullOrEmpty() && inm == shot.etag) {
                        writeEmpty(output, 304, extra)
                        return
                    }
                    writeBytes(output, 200, shot.bytes, shot.mime, extra)
                }
                method == "GET" && sub == "audit" -> {
                    val worker = manager.ensure(botId)
                    val limit = query["limit"]?.toIntOrNull() ?: 30
                    writeJson(output, 200, worker.audit.tail(limit))
                }
                method == "GET" && sub == "files" -> {
                    val worker = manager.ensure(botId)
                    val files = worker.downloadsDir.listFiles()?.filter { it.isFile }?.sortedBy { it.name }.orEmpty()
                    writeJson(output, 200, buildJsonObject {
                        put("bot_id", worker.botId)
                        put("files", buildJsonArray {
                            for (f in files) {
                                add(buildJsonObject {
                                    put("name", f.name)
                                    put("size", f.length())
                                    put("mtime", f.lastModified() / 1000.0)
                                })
                            }
                        })
                    })
                }
                method == "POST" && sub == "files" -> {
                    val worker = manager.ensure(botId)
                    val contentType = headers["content-type"].orEmpty()
                    val (filename, data) = extractUploadedFile(contentType, bodyBytes, query["name"])
                    val safeName = File(filename).name.ifBlank { "upload.bin" }
                    worker.downloadsDir.mkdirs()
                    File(worker.downloadsDir, safeName).writeBytes(data)
                    writeJson(output, 200, buildJsonObject {
                        put("bot_id", worker.botId)
                        put("name", safeName)
                        put("size", data.size)
                    })
                }
                else -> writeJson(output, 404, buildJsonObject { put("detail", "unknown screen route: $sub") })
            }
        } catch (mem: MemoryBlockedException) {
            writeJson(output, 409, buildJsonObject {
                put("detail", mem.message ?: "memory blocked")
                put("blocked", "memory")
                put("available_mb", mem.availableMb)
                put("limit_mb", mem.limitMb)
            })
        } catch (e: Exception) {
            writeJson(output, 500, buildJsonObject { put("detail", e.message ?: "internal error") })
        }
    }

    private fun handleAgentRoute(
        method: String,
        botId: String,
        action: String,
        query: Map<String, String>,
        headers: Map<String, String>,
        bodyBytes: ByteArray,
        output: OutputStream,
    ) {
        val worker = manager.verifyAgentToken(botId, headers["x-agent-token"])
            ?: run {
                writeJson(output, 401, buildJsonObject { put("detail", "invalid agent token") })
                return
            }
        val expectedEpoch = headers["x-expected-epoch"]

        try {
            when {
                method == "GET" && action == "screenshot" -> {
                    worker.lock.guardAgent(screenshot = true)
                    worker.lock.checkExpectedEpoch(expectedEpoch)
                    val wake = manager.ensureAwake(worker)
                    worker.lock.touchAgent()
                    val fmt = query["fmt"]?.ifBlank { "jpeg" } ?: "jpeg"
                    val includeFocus = query["include_focus"] == "1" || query["include_focus"] == "true"
                    val shot = worker.captureScreenshot(format = fmt, quality = 82)
                    worker.audit.record("screenshot", worker.lock.state, mapOf("w" to shot.width, "h" to shot.height))
                    val extra = mapOf(
                        "X-Screen-Width" to shot.width.toString(),
                        "X-Screen-Height" to shot.height.toString(),
                        "X-Screen-State" to worker.lock.state.name,
                        "X-Lease-Epoch" to worker.lock.epoch.toString(),
                        "X-Resumed-From-Long-Freeze" to wake.resumedFromLongFreeze.toString(),
                        "X-Focused-Window" to if (includeFocus) escapeAsciiJson(worker.focusedWindowJson().toString()) else "{}",
                    )
                    writeBytes(output, 200, shot.bytes, shot.mime, extra)
                }
                method == "GET" && action == "windows" -> {
                    worker.lock.guardAgent(screenshot = true)
                    manager.ensureAwake(worker)
                    worker.lock.touchAgent()
                    writeJson(output, 200, buildJsonObject {
                        put("focused", worker.focusedWindowJson())
                        put("windows", buildJsonArray { worker.listWindowsJson().forEach { add(it) } })
                        put("state", worker.lock.state.name)
                        put("epoch", worker.lock.epoch)
                    })
                }
                method == "POST" && action == "request_help" -> {
                    val body = parseJsonObject(bodyBytes)
                    val reason = body?.get("reason")?.jsonPrimitive?.contentOrNull?.ifBlank { "需要人类协助" } ?: "需要人类协助"
                    worker.lock.transition(BotScreenLifecycleState.NEED_HUMAN, nextHolder = "human", why = reason)
                    worker.audit.record("request_help", worker.lock.state, mapOf("reason" to reason))
                    writeJson(output, 200, buildJsonObject {
                        put("ok", true)
                        put("state", worker.lock.state.name)
                        put("epoch", worker.lock.epoch)
                    })
                }
                method == "POST" && action == "wait_release" -> {
                    val timeoutSec = query["timeout"]?.toLongOrNull()?.coerceIn(1L, 300L) ?: 60L
                    val released = worker.lock.waitForRelease(timeoutSec * 1000L)
                    writeJson(output, 200, buildJsonObject {
                        put("released", released)
                        put("state", worker.lock.state.name)
                        put("epoch", worker.lock.epoch)
                    })
                }
                method == "POST" && action in setOf("click", "type", "key", "scroll", "drag", "open_app") -> {
                    worker.lock.guardAgent(screenshot = false)
                    worker.lock.checkExpectedEpoch(expectedEpoch)
                    manager.ensureAwake(worker)
                    val body = parseJsonObject(bodyBytes) ?: JsonObject(emptyMap())
                    synchronized(worker.opLock) {
                        worker.lock.guardAgent(screenshot = false)
                        worker.lock.checkExpectedEpoch(expectedEpoch)
                        when (action) {
                            "click" -> {
                                val x = body["x"]?.jsonPrimitive?.intOrNull ?: 0
                                val y = body["y"]?.jsonPrimitive?.intOrNull ?: 0
                                val btn = body["button"]?.jsonPrimitive?.intOrNull ?: 1
                                val dbl = body["double"]?.jsonPrimitive?.booleanOrNull ?: false
                                worker.applyAction { it.click(x, y, btn, dbl) }
                            }
                            "type" -> {
                                val text = body["text"]?.jsonPrimitive?.contentOrNull.orEmpty()
                                val enter = body["press_enter"]?.jsonPrimitive?.booleanOrNull ?: false
                                worker.applyAction { it.typeText(text, enter, secret = false) }
                            }
                            "key" -> {
                                val combo = body["combo"]?.jsonPrimitive?.contentOrNull.orEmpty()
                                worker.applyAction { it.sendKey(combo) }
                            }
                            "scroll" -> {
                                val x = body["x"]?.jsonPrimitive?.intOrNull ?: (manager.config.width / 2)
                                val y = body["y"]?.jsonPrimitive?.intOrNull ?: (manager.config.height / 2)
                                val clicks = body["clicks"]?.jsonPrimitive?.intOrNull ?: 3
                                worker.applyAction { it.scroll(x, y, clicks) }
                            }
                            "drag" -> {
                                val x1 = body["x1"]?.jsonPrimitive?.intOrNull ?: 0
                                val y1 = body["y1"]?.jsonPrimitive?.intOrNull ?: 0
                                val x2 = body["x2"]?.jsonPrimitive?.intOrNull ?: 0
                                val y2 = body["y2"]?.jsonPrimitive?.intOrNull ?: 0
                                val btn = body["button"]?.jsonPrimitive?.intOrNull ?: 1
                                worker.applyAction { it.drag(x1, y1, x2, y2, btn) }
                            }
                            "open_app" -> {
                                val app = body["app"]?.jsonPrimitive?.contentOrNull ?: "chrome"
                                val url = body["url"]?.jsonPrimitive?.contentOrNull
                                worker.applyAction { it.openApp(app, url) }
                            }
                        }
                        worker.lock.touchAgent()
                        worker.audit.record(action, worker.lock.state)
                        worker.notifyInput()
                    }
                    writeJson(output, 200, buildJsonObject {
                        put("ok", true)
                        put("state", worker.lock.state.name)
                        put("epoch", worker.lock.epoch)
                    })
                }
                else -> writeJson(output, 404, buildJsonObject { put("detail", "unknown agent action: $action") })
            }
        } catch (locked: HumanInControlException) {
            writeJson(output, 423, buildJsonObject {
                put("detail", "Human in control")
                put("bot_id", locked.botId)
                put("state", locked.state.name)
                put("blocked", locked.blocked)
                put("hint", locked.hint)
            })
        } catch (stale: StaleLeaseException) {
            writeJson(output, 409, buildJsonObject {
                put("detail", "Lease epoch changed")
                put("bot_id", stale.botId)
                put("expected_epoch", stale.expectedEpoch)
                put("current_epoch", stale.currentEpoch)
            })
        } catch (mem: MemoryBlockedException) {
            writeJson(output, 409, buildJsonObject {
                put("detail", mem.message ?: "memory blocked")
                put("blocked", "memory")
                put("available_mb", mem.availableMb)
                put("limit_mb", mem.limitMb)
            })
        } catch (e: Exception) {
            writeJson(output, 500, buildJsonObject { put("detail", e.message ?: "agent error") })
        }
    }

    private fun applyHumanInput(worker: AndroidBotScreenManager.BotWorker, body: JsonObject): Pair<Int, JsonObject> {
        val actor = body["actor"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase() ?: "human"
        if (actor == "bot") {
            try {
                worker.lock.guardAgent(screenshot = false)
            } catch (locked: HumanInControlException) {
                return 423 to buildJsonObject {
                    put("detail", "Human in control")
                    put("state", locked.state.name)
                    put("blocked", locked.blocked)
                }
            }
            manager.ensureAwake(worker)
        } else {
            manager.ensureAwake(worker)
            worker.lock.touchHuman("human_input")
        }

        val kind = body["kind"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase().orEmpty()
        val w = manager.config.width
        val h = manager.config.height
        val (px, py) = resolveCoords(body, "x", "y", "rx", "ry", w, h)
        val btn = body["button"]?.jsonPrimitive?.intOrNull ?: 1

        when (kind) {
            "click" -> worker.applyAction { it.click(px, py, btn, doubleClick = false) }
            "dblclick" -> worker.applyAction { it.click(px, py, btn, doubleClick = true) }
            "mousedown" -> worker.applyAction { it.mouseDown(px, py, btn) }
            "mouseup" -> worker.applyAction { it.mouseUp(px, py, btn) }
            "move" -> worker.applyAction { it.move(px, py) }
            "move_batch" -> {
                val normalized = body["normalized"]?.jsonPrimitive?.booleanOrNull ?: false
                val pts = body["points"] as? JsonArray
                if (pts != null) {
                    val last = pts.lastOrNull() as? JsonArray
                    if (last != null && last.size >= 2) {
                        val lx = last[0].jsonPrimitive.doubleOrNull ?: 0.0
                        val ly = last[1].jsonPrimitive.doubleOrNull ?: 0.0
                        val mx = if (normalized) (lx * w).roundToInt() else lx.roundToInt()
                        val my = if (normalized) (ly * h).roundToInt() else ly.roundToInt()
                        worker.applyAction { it.move(mx.coerceIn(0, w - 1), my.coerceIn(0, h - 1)) }
                    }
                }
            }
            "drag" -> {
                val (px2, py2) = resolveCoords(body, "x2", "y2", "rx2", "ry2", w, h)
                worker.applyAction { it.drag(px, py, px2, py2, btn) }
            }
            "scroll" -> {
                val clicks = body["clicks"]?.jsonPrimitive?.intOrNull ?: 3
                worker.applyAction { it.scroll(px, py, clicks) }
            }
            "type" -> {
                val text = body["text"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val enter = body["press_enter"]?.jsonPrimitive?.booleanOrNull ?: false
                worker.applyAction { it.typeText(text, enter, secret = false) }
            }
            "secret_type" -> {
                val text = body["text"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val enter = body["press_enter"]?.jsonPrimitive?.booleanOrNull ?: false
                worker.applyAction { it.typeText(text, enter, secret = true) }
            }
            "key" -> {
                val combo = body["combo"]?.jsonPrimitive?.contentOrNull.orEmpty()
                worker.applyAction { it.sendKey(combo) }
            }
            "open_app" -> {
                val app = body["app"]?.jsonPrimitive?.contentOrNull ?: "chrome"
                val url = body["url"]?.jsonPrimitive?.contentOrNull
                worker.applyAction { it.openApp(app, url) }
            }
            else -> return 400 to buildJsonObject { put("detail", "unknown human_input kind: $kind") }
        }

        worker.notifyInput()
        if (kind != "move" && kind != "move_batch") {
            worker.audit.record("human_$kind", worker.lock.state, mapOf("x" to px, "y" to py))
        }
        return 200 to buildJsonObject {
            put("ok", true)
            put("state", worker.lock.state.name)
            put("paused", worker.lock.state == BotScreenLifecycleState.HUMAN_TAKEOVER)
        }
    }

    // ---- HTTP DSH1 / SSE 增量流 ----

    private fun handleHttpTileStream(
        socket: Socket,
        output: OutputStream,
        botId: String,
        query: Map<String, String>,
    ) {
        socket.soTimeout = 0
        val fmt = if (query["fmt"] == "jpeg") "jpeg" else "webp"
        val binary = query["bin"] == "1"
        val worker = manager.ensure(botId)
        val queue = ArrayBlockingQueue<ByteArray>(4)
        val sub = worker.subscribeTiles(fmt) { pkt ->
            val frame = if (binary) {
                pkt.dsh1Bytes
            } else {
                "data: ${buildJsonObject { put("type", "frame"); put("seq", pkt.seq); put("full", pkt.full); put("w", pkt.width); put("h", pkt.height) }}\n\n".toByteArray()
            }
            if (!queue.offer(frame)) {
                queue.poll()
                queue.offer(frame)
            }
        }
        try {
            val contentType = if (binary) "application/octet-stream" else "text/event-stream; charset=utf-8"
            val hdr = "HTTP/1.1 200 OK\r\n" +
                "Content-Type: $contentType\r\n" +
                "Cache-Control: no-cache, no-transform\r\n" +
                "Connection: keep-alive\r\n" +
                "X-Accel-Buffering: no\r\n\r\n"
            output.write(hdr.toByteArray(Charsets.US_ASCII))
            if (!binary) {
                val meta = buildJsonObject {
                    put("type", "meta")
                    put("bot_id", botId)
                    put("w", manager.config.width)
                    put("h", manager.config.height)
                    put("state", worker.lock.state.name)
                    put("fps", manager.frameRate)
                    put("quality_mode", manager.qualityMode)
                }
                output.write("data: $meta\n\n".toByteArray(Charsets.UTF_8))
            }
            output.flush()
            while (!socket.isClosed) {
                val next = queue.poll(5, TimeUnit.SECONDS)
                if (next == null) {
                    output.write(if (binary) Dsh1TileEncoder.HEARTBEAT_BYTES else ": keepalive\n\n".toByteArray())
                } else {
                    output.write(next)
                }
                output.flush()
            }
        } catch (_e: Exception) {
            // client disconnected
        } finally {
            worker.unsubscribeTiles(sub)
        }
    }

    private fun handleSystemSseStream(socket: Socket, output: OutputStream, query: Map<String, String>) {
        socket.soTimeout = 0
        val intervalMs = ((query["interval"]?.toDoubleOrNull() ?: 2.0) * 1000.0).toLong().coerceIn(500L, 30_000L)
        val diskPaths = query["disk_path"]?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
        val hdr = "HTTP/1.1 200 OK\r\n" +
            "Content-Type: text/event-stream; charset=utf-8\r\n" +
            "Cache-Control: no-cache\r\n" +
            "Connection: keep-alive\r\n\r\n"
        output.write(hdr.toByteArray(Charsets.US_ASCII))
        output.flush()
        while (!socket.isClosed) {
            val sys = manager.collectHostSystemJson(diskPaths)
            val evt = buildJsonObject {
                put("type", "system")
                for ((k, v) in sys) put(k, v)
            }
            output.write("data: $evt\n\n".toByteArray(Charsets.UTF_8))
            output.flush()
            Thread.sleep(intervalMs)
        }
    }

    // ---- RFC 6455 双向 WebSocket 流（/ws/screens/{bot_id}/stream） ----

    private fun handleWebSocketStream(
        socket: Socket,
        input: BufferedInputStream,
        output: OutputStream,
        botId: String,
        headers: Map<String, String>,
        query: Map<String, String>,
    ) {
        val adminOk = checkAdmin(headers)
        val tokenOk = manager.checkHumanToken(botId, query["token"])
        if (!adminOk && !tokenOk) {
            writeJson(output, 401, buildJsonObject { put("detail", "unauthorized websocket") })
            return
        }
        val wsKey = headers["sec-websocket-key"]?.trim()
        if (wsKey.isNullOrEmpty()) {
            writeJson(output, 400, buildJsonObject { put("detail", "missing Sec-WebSocket-Key") })
            return
        }

        val accept = computeWsAcceptKey(wsKey)
        val requestedSubproto = headers["sec-websocket-protocol"]?.split(',')?.firstOrNull()?.trim()
        val handshake = buildString {
            append("HTTP/1.1 101 Switching Protocols\r\n")
            append("Upgrade: websocket\r\n")
            append("Connection: Upgrade\r\n")
            append("Sec-WebSocket-Accept: ").append(accept).append("\r\n")
            if (!requestedSubproto.isNullOrEmpty()) {
                append("Sec-WebSocket-Protocol: ").append(requestedSubproto).append("\r\n")
            }
            append("\r\n")
        }
        output.write(handshake.toByteArray(Charsets.US_ASCII))
        output.flush()

        socket.soTimeout = 0
        val fmt = if (query["fmt"] == "jpeg") "jpeg" else "webp"
        val worker = manager.ensure(botId)
        val writeLock = Any()
        val closed = AtomicBoolean(false)
        val outQueue = ArrayBlockingQueue<ByteArray>(3)

        val sub = worker.subscribeTiles(fmt) { pkt ->
            if (!outQueue.offer(pkt.dsh1Bytes)) {
                outQueue.poll()
                outQueue.offer(pkt.dsh1Bytes)
            }
        }

        fun sendWsFrame(opcode: Int, payload: ByteArray) {
            synchronized(writeLock) {
                writeWsServerFrame(output, opcode, payload)
                output.flush()
            }
        }

        val senderThread = Thread({
            try {
                val meta = buildJsonObject {
                    put("type", "meta")
                    put("bot_id", botId)
                    put("w", manager.config.width)
                    put("h", manager.config.height)
                    put("state", worker.lock.state.name)
                    put("fps", manager.frameRate)
                    put("quality_mode", manager.qualityMode)
                }.toString()
                sendWsFrame(WS_OP_TEXT, meta.toByteArray(Charsets.UTF_8))
                while (!closed.get() && !socket.isClosed) {
                    val bytes = outQueue.poll(5, TimeUnit.SECONDS)
                    if (bytes == null) {
                        sendWsFrame(WS_OP_BINARY, Dsh1TileEncoder.HEARTBEAT_BYTES)
                    } else {
                        sendWsFrame(WS_OP_BINARY, bytes)
                    }
                }
            } catch (_e: Exception) {
                closed.set(true)
            }
        }, "botscreen-ws-tx-$botId").apply {
            isDaemon = true
            start()
        }

        try {
            while (!closed.get() && !socket.isClosed) {
                val frame = readWsClientFrame(input) ?: break
                when (frame.opcode) {
                    WS_OP_CLOSE -> {
                        runCatching { sendWsFrame(WS_OP_CLOSE, ByteArray(0)) }
                        break
                    }
                    WS_OP_PING -> {
                        runCatching { sendWsFrame(WS_OP_PONG, frame.payload) }
                    }
                    WS_OP_TEXT -> {
                        val obj = parseJsonObject(frame.payload) ?: continue
                        if (obj["type"]?.jsonPrimitive?.contentOrNull == "keyframe") {
                            sub.needsKeyframe = true
                            worker.notifyInput()
                        } else if (obj["kind"]?.jsonPrimitive?.contentOrNull != null) {
                            runCatching { applyHumanInput(worker, obj) }
                        }
                    }
                }
            }
        } catch (_e: Exception) {
            // client closed
        } finally {
            closed.set(true)
            worker.unsubscribeTiles(sub)
            senderThread.interrupt()
        }
    }

    // ---- 辅助工具 ----

    private fun checkAdmin(headers: Map<String, String>): Boolean {
        if (adminToken.isBlank()) return true
        val tok = headers["x-admin-token"]
            ?: headers["authorization"]?.removePrefix("Bearer ")?.trim()
        return tok == adminToken
    }

    private fun parseJsonObject(bytes: ByteArray): JsonObject? = runCatching {
        if (bytes.isEmpty()) return null
        json.parseToJsonElement(String(bytes, Charsets.UTF_8)) as? JsonObject
    }.getOrNull()

    private fun extractInitialUrlFromApps(body: JsonObject?): String? {
        val apps = body?.get("apps") as? JsonArray ?: return null
        for (entry in apps) {
            val arr = entry as? JsonArray ?: continue
            for (item in arr) {
                val s = item.jsonPrimitive.contentOrNull.orEmpty()
                if (s.startsWith("http://") || s.startsWith("https://")) return s
            }
        }
        return null
    }

    private fun resolveCoords(
        body: JsonObject,
        pxKey: String,
        pyKey: String,
        rxKey: String,
        ryKey: String,
        width: Int,
        height: Int,
    ): Pair<Int, Int> {
        val rx = body[rxKey]?.jsonPrimitive?.doubleOrNull
        val ry = body[ryKey]?.jsonPrimitive?.doubleOrNull
        val x = if (rx != null) (rx * width).roundToInt() else (body[pxKey]?.jsonPrimitive?.intOrNull ?: 0)
        val y = if (ry != null) (ry * height).roundToInt() else (body[pyKey]?.jsonPrimitive?.intOrNull ?: 0)
        return x.coerceIn(0, (width - 1).coerceAtLeast(0)) to y.coerceIn(0, (height - 1).coerceAtLeast(0))
    }

    private fun extractUploadedFile(contentType: String, body: ByteArray, queryName: String?): Pair<String, ByteArray> {
        val boundaryMatch = Regex("""boundary=([^;\s"]+|"[^"]+")""").find(contentType)
        if (boundaryMatch == null) {
            return (queryName?.ifBlank { "upload.bin" } ?: "upload.bin") to body
        }
        val boundary = "--" + boundaryMatch.groupValues[1].trim('"')
        val rawStr = String(body, Charsets.ISO_8859_1)
        val start = rawStr.indexOf(boundary)
        if (start < 0) return (queryName ?: "upload.bin") to body
        val headerEnd = rawStr.indexOf("\r\n\r\n", start)
        if (headerEnd < 0) return (queryName ?: "upload.bin") to body
        val partHeader = rawStr.substring(start, headerEnd)
        val fileName = Regex("""filename="([^"]+)"""").find(partHeader)?.groupValues?.getOrNull(1)
            ?: queryName
            ?: "upload.bin"
        val dataStart = headerEnd + 4
        val nextBoundary = rawStr.indexOf("\r\n$boundary", dataStart)
        val dataEnd = if (nextBoundary > dataStart) nextBoundary else body.size
        return fileName to body.copyOfRange(dataStart, dataEnd)
    }

    private fun parseQuery(qs: String): Map<String, String> {
        if (qs.isBlank()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (pair in qs.split('&')) {
            if (pair.isEmpty()) continue
            val idx = pair.indexOf('=')
            if (idx < 0) out[urlDecode(pair)] = ""
            else out[urlDecode(pair.substring(0, idx))] = urlDecode(pair.substring(idx + 1))
        }
        return out
    }

    private fun urlDecode(s: String): String = runCatching {
        URLDecoder.decode(s, "UTF-8")
    }.getOrDefault(s)

    private fun readUntilHeaderEnd(input: BufferedInputStream): ByteArray? {
        val out = ByteArrayOutputStream()
        var matched = 0
        val sep = byteArrayOf('\r'.code.toByte(), '\n'.code.toByte(), '\r'.code.toByte(), '\n'.code.toByte())
        while (out.size() < 32 * 1024) {
            val b = input.read()
            if (b == -1) return null
            out.write(b)
            matched = if (b.toByte() == sep[matched]) matched + 1 else if (b.toByte() == sep[0]) 1 else 0
            if (matched == sep.size) return out.toByteArray()
        }
        return null
    }

    private fun readExact(input: InputStream, len: Int): ByteArray? {
        val buf = ByteArray(len)
        var off = 0
        while (off < len) {
            val n = input.read(buf, off, len - off)
            if (n <= 0) return null
            off += n
        }
        return buf
    }

    private fun writeJson(output: OutputStream, status: Int, obj: JsonObject, extra: Map<String, String> = emptyMap()) {
        writeBytes(output, status, obj.toString().toByteArray(Charsets.UTF_8), "application/json; charset=utf-8", extra)
    }

    private fun writeBytes(
        output: OutputStream,
        status: Int,
        body: ByteArray,
        contentType: String,
        extra: Map<String, String> = emptyMap(),
    ) {
        val sb = StringBuilder()
        sb.append("HTTP/1.1 ").append(status).append(' ').append(httpReason(status)).append("\r\n")
        sb.append("Content-Type: ").append(contentType).append("\r\n")
        sb.append("Content-Length: ").append(body.size).append("\r\n")
        for ((k, v) in extra) sb.append(k).append(": ").append(v).append("\r\n")
        sb.append("Connection: close\r\n\r\n")
        output.write(sb.toString().toByteArray(Charsets.US_ASCII))
        if (body.isNotEmpty()) output.write(body)
        output.flush()
    }

    private fun writeEmpty(output: OutputStream, status: Int, extra: Map<String, String> = emptyMap()) {
        val sb = StringBuilder()
        sb.append("HTTP/1.1 ").append(status).append(' ').append(httpReason(status)).append("\r\n")
        sb.append("Content-Length: 0\r\n")
        for ((k, v) in extra) sb.append(k).append(": ").append(v).append("\r\n")
        sb.append("Connection: close\r\n\r\n")
        output.write(sb.toString().toByteArray(Charsets.US_ASCII))
        output.flush()
    }

    private fun httpReason(status: Int): String = when (status) {
        200 -> "OK"
        304 -> "Not Modified"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        403 -> "Forbidden"
        404 -> "Not Found"
        409 -> "Conflict"
        423 -> "Locked"
        500 -> "Internal Server Error"
        else -> "Error"
    }

    companion object {
        private const val TAG = "AndroidBotScreenSrv"
        private const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        const val WS_OP_TEXT = 0x1
        const val WS_OP_BINARY = 0x2
        const val WS_OP_CLOSE = 0x8
        const val WS_OP_PING = 0x9
        const val WS_OP_PONG = 0xA

        private val SYSTEM_INFO_PATHS = setOf(
            "/api/system",
            "/api/system/info",
            "/api/host",
            "/api/host/info",
            "/api/host/system",
            "/api/sysinfo",
            "/api/node/info",
        )

        data class WsFrame(val opcode: Int, val payload: ByteArray)

        fun computeWsAcceptKey(clientKey: String): String {
            val sha1 = MessageDigest.getInstance("SHA-1")
                .digest((clientKey.trim() + WS_GUID).toByteArray(Charsets.US_ASCII))
            return Base64.getEncoder().encodeToString(sha1)
        }

        fun writeWsServerFrame(output: OutputStream, opcode: Int, payload: ByteArray) {
            output.write(0x80 or (opcode and 0x0F))
            val len = payload.size
            when {
                len < 126 -> output.write(len)
                len <= 0xFFFF -> {
                    output.write(126)
                    output.write((len ushr 8) and 0xFF)
                    output.write(len and 0xFF)
                }
                else -> {
                    output.write(127)
                    val l = len.toLong()
                    for (shift in 56 downTo 0 step 8) {
                        output.write(((l ushr shift) and 0xFFL).toInt())
                    }
                }
            }
            if (len > 0) output.write(payload)
        }

        fun readWsClientFrame(input: InputStream): WsFrame? {
            val b1 = input.read()
            if (b1 < 0) return null
            val b2 = input.read()
            if (b2 < 0) return null
            val opcode = b1 and 0x0F
            val masked = (b2 and 0x80) != 0
            var len = (b2 and 0x7F).toLong()
            if (len == 126L) {
                val hi = input.read()
                val lo = input.read()
                if (hi < 0 || lo < 0) return null
                len = ((hi shl 8) or lo).toLong()
            } else if (len == 127L) {
                var acc = 0L
                for (i in 0 until 8) {
                    val v = input.read()
                    if (v < 0) return null
                    acc = (acc shl 8) or (v.toLong() and 0xFFL)
                }
                len = acc
            }
            if (len < 0L || len > 4L * 1024 * 1024) return null
            val mask = if (masked) {
                val m = ByteArray(4)
                var off = 0
                while (off < 4) {
                    val n = input.read(m, off, 4 - off)
                    if (n <= 0) return null
                    off += n
                }
                m
            } else {
                null
            }
            val payload = ByteArray(len.toInt())
            var off = 0
            while (off < payload.size) {
                val n = input.read(payload, off, payload.size - off)
                if (n <= 0) return null
                off += n
            }
            if (mask != null) {
                for (i in payload.indices) {
                    payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
                }
            }
            return WsFrame(opcode, payload)
        }

        fun generateToken(): String {
            val bytes = ByteArray(24)
            SecureRandom().nextBytes(bytes)
            return bytes.joinToString("") { "%02x".format(it) }
        }

        /** 将 JSON 字符串中的非 ASCII 字符转义为 `\uXXXX`，确保放入 HTTP 响应头（如 X-Focused-Window）绝不乱码。 */
        fun escapeAsciiJson(rawJson: String): String {
            val sb = StringBuilder(rawJson.length + 16)
            for (ch in rawJson) {
                if (ch.code in 0x20..0x7E) {
                    sb.append(ch)
                } else {
                    sb.append("\\u%04x".format(ch.code))
                }
            }
            return sb.toString()
        }
    }
}

/**
 * 进程级单例入口：由 [com.dsh.remote.localdsh.LocalDshRuntime] 统一拉起与回收，
 * 与 PRoot 内的 `dsh-quay-bot` 通过 `/data/botscreen`（挂载于 `rootfs/data/botscreen`）共享目录。
 */
object AndroidBotScreenGateway {

    private val lock = Any()
    @Volatile private var server: AndroidBotScreenServer? = null

    fun isRunning(): Boolean = server?.isRunning() == true

    fun currentEndpoint(): AndroidBotScreenServer.Endpoint? = server?.endpoint

    fun currentManager(): AndroidBotScreenManager? = server?.manager

    fun ensureStarted(context: Context): AndroidBotScreenServer.Endpoint = synchronized(lock) {
        val cur = server
        val ep = cur?.endpoint
        if (cur != null && ep != null && cur.isRunning()) return ep

        val appCtx = context.applicationContext
        val paths = LocalDshPaths.from(appCtx)
        // 数据目录放在 PRoot 的 /data/botscreen 下，容器内 Agent 与产物面板零拷贝直读
        val dataRoot = File(paths.rootfsDir, "data/botscreen").apply { mkdirs() }
        val mgr = AndroidBotScreenManager(context = appCtx, dataRoot = dataRoot)
        val srv = AndroidBotScreenServer(manager = mgr)
        val started = srv.start()
        server = srv
        started
    }

    fun onTrimMemory(level: Int) {
        server?.manager?.onTrimMemory(level)
    }

    fun stop() = synchronized(lock) {
        runCatching { server?.stop() }
        server = null
    }
}
