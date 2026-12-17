package com.dsh.remote.gateway

import com.dsh.remote.net.DshRpc
import com.dsh.remote.net.MemoryCookieJar
import com.dsh.remote.ui.screens.chat.ChatMode
import com.dsh.remote.ui.screens.chat.ChatReplicaUiState
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.util.concurrent.Executors

class BotModeClientTest {

    private class TinyHttpServer(
        private val handler: (method: String, path: String, query: String, headers: Map<String, String>, body: ByteArray) -> Triple<Int, Map<String, String>, ByteArray>,
    ) : Closeable {
        private val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        private val pool = Executors.newCachedThreadPool()
        @Volatile private var running = true
        val port: Int get() = server.localPort

        init {
            pool.execute {
                while (running) {
                    val sock = runCatching { server.accept() }.getOrNull() ?: break
                    pool.execute {
                        sock.use { s ->
                            val input = BufferedInputStream(s.getInputStream())
                            val headerBuf = ByteArrayOutputStream()
                            var matched = 0
                            while (true) {
                                val b = input.read()
                                if (b < 0) return@use
                                headerBuf.write(b)
                                matched = when {
                                    (matched == 0 || matched == 2) && b == '\r'.code -> matched + 1
                                    matched == 1 && b == '\n'.code -> 2
                                    matched == 3 && b == '\n'.code -> 4
                                    else -> 0
                                }
                                if (matched == 4) break
                            }
                            val rawHeaders = headerBuf.toString("ISO_8859_1").split("\r\n")
                            val requestLine = rawHeaders.firstOrNull().orEmpty().split(" ")
                            if (requestLine.size < 2) return@use
                            val method = requestLine[0].uppercase()
                            val uri = URI(requestLine[1])
                            val headers = LinkedHashMap<String, String>()
                            for (line in rawHeaders.drop(1)) {
                                val idx = line.indexOf(':')
                                if (idx > 0) {
                                    headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                                }
                            }
                            val contentLen = headers["content-length"]?.toIntOrNull() ?: 0
                            val body = ByteArray(contentLen)
                            var read = 0
                            while (read < contentLen) {
                                val n = input.read(body, read, contentLen - read)
                                if (n <= 0) break
                                read += n
                            }
                            val (code, respHdrs, respBytes) = handler(
                                method,
                                uri.path.orEmpty(),
                                uri.rawQuery.orEmpty(),
                                headers,
                                body,
                            )
                            val out = s.getOutputStream()
                            val sb = StringBuilder()
                            sb.append("HTTP/1.1 ").append(code).append(" OK\r\n")
                            sb.append("Content-Length: ").append(respBytes.size).append("\r\n")
                            sb.append("Connection: close\r\n")
                            respHdrs.forEach { (k, v) -> sb.append(k).append(": ").append(v).append("\r\n") }
                            sb.append("\r\n")
                            out.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
                            out.write(respBytes)
                            out.flush()
                        }
                    }
                }
            }
        }

        override fun close() {
            running = false
            runCatching { server.close() }
            pool.shutdownNow()
        }
    }

    private fun startFakeGateway(
        handler: (method: String, path: String, query: String, headers: Map<String, String>, body: ByteArray) -> Triple<Int, Map<String, String>, ByteArray>,
    ): Pair<TinyHttpServer, DshRpc> {
        val server = TinyHttpServer(handler)
        val rpc = DshRpc(
            cookieProvider = { "dsh-auth-test=cookie123" },
            hostHeaderProvider = { "127.0.0.1:${server.port}" },
            localPort = server.port,
            cookieJar = MemoryCookieJar(),
            baseUrl = "http://127.0.0.1:${server.port}",
        )
        return server to rpc
    }

    @Test
    fun `app defaults to harness mode and toggles cleanly to bot mode`() {
        val defaultState = ChatReplicaUiState()
        assertEquals(ChatMode.HARNESS, defaultState.selectedMode)
        assertEquals(ChatMode.BOT, defaultState.selectedMode.toggle())
        assertEquals(ChatMode.HARNESS, ChatMode.BOT.toggle())
        assertEquals(ChatMode.BOT, ChatMode.fromLabel("bot"))
        assertEquals(ChatMode.HARNESS, ChatMode.fromLabel("harness"))
    }

    @Test
    fun `fetchState parses bots sections screens and gateway info via dsh gateway`() = runBlocking {
        val sampleState = """
            {
              "ok": true,
              "state": {
                "version": 5,
                "sections": [
                  { "id": "general", "name": "General", "nameZh": "常规", "order": 0 }
                ],
                "bots": [
                  {
                    "id": "bot_abc",
                    "name": "研究员",
                    "role": "资料检索",
                    "instructions": "先查后答",
                    "color": "#4d6bfe",
                    "sectionId": "general",
                    "hidden": false,
                    "sessionId": "session-111",
                    "running": true,
                    "queued": 1,
                    "lastReply": "已完成调研"
                  }
                ],
                "screens": {
                  "bot_abc": {
                    "bot_id": "bot_abc",
                    "state": "AGENT_ACTIVE",
                    "healthy": true,
                    "display": ":105",
                    "memory_bytes": 104857600
                  }
                },
                "screenGateway": {
                  "available": true,
                  "gatewayUrl": "http://127.0.0.1:6200",
                  "autoStartable": true,
                  "starting": false,
                  "error": ""
                },
                "routines": [],
                "approvals": [],
                "questions": [],
                "screenHelps": []
              }
            }
        """.trimIndent()

        var seenCookie = ""
        val (server, rpc) = startFakeGateway { method, path, _, headers, _ ->
            seenCookie = headers["cookie"].orEmpty()
            assertEquals("GET", method)
            assertEquals("/botmode/api/state", path)
            Triple(200, mapOf("Content-Type" to "application/json"), sampleState.toByteArray())
        }
        server.use {
            val client = BotModeClient(rpc)
            val snap = client.fetchState().getOrThrow()
            assertEquals("dsh-auth-test=cookie123", seenCookie)
            assertTrue(snap.supported)
            assertEquals(1, snap.sections.size)
            assertEquals("常规", snap.sections[0].displayName)
            assertEquals(1, snap.visibleBots.size)
            val bot = snap.visibleBots[0]
            assertEquals("bot_abc", bot.id)
            assertEquals("session-111", bot.sessionId)
            assertTrue(bot.running)
            val scr = snap.screens["bot_abc"]!!
            assertTrue(scr.isRunning)
            assertEquals(":105", scr.display)
            assertTrue(snap.screenGateway.available)
        }
    }

    @Test
    fun `fetchState reports unsupported cleanly when gateway returns 404`() = runBlocking {
        val (server, rpc) = startFakeGateway { _, _, _, _, _ ->
            Triple(404, mapOf("Content-Type" to "text/plain"), "not found".toByteArray())
        }
        server.use {
            val snap = BotModeClient(rpc).fetchState().getOrThrow()
            assertFalse(snap.supported)
        }
    }

    @Test
    fun `screenPreview returns binary frame and pointer metadata`() = runBlocking {
        val fakeJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x11, 0x22, 0xFF.toByte(), 0xD9.toByte())
        val (server, rpc) = startFakeGateway { method, path, query, _, _ ->
            assertEquals("GET", method)
            assertEquals("/botmode/api/screen/preview", path)
            assertTrue(query.contains("botId=bot_abc"))
            Triple(
                200,
                mapOf(
                    "Content-Type" to "image/jpeg",
                    "X-Screen-Width" to "1280",
                    "X-Screen-Height" to "720",
                    "X-Pointer-X" to "640",
                    "X-Pointer-Y" to "360",
                ),
                fakeJpeg,
            )
        }
        server.use {
            val frame = BotModeClient(rpc).screenPreview("bot_abc", cached = true).getOrThrow()
            assertArrayEquals(fakeJpeg, frame.bytes)
            assertEquals(1280, frame.width)
            assertEquals(720, frame.height)
            assertEquals(640, frame.pointerX)
            assertEquals(360, frame.pointerY)
            assertFalse(frame.frozen)
        }
    }

    @Test
    fun `saveBot and screenHumanInput forward json commands through dsh gateway`() = runBlocking {
        val recorded = mutableListOf<Pair<String, String>>()
        val (server, rpc) = startFakeGateway { method, path, _, _, body ->
            val bodyText = body.toString(Charsets.UTF_8)
            recorded.add("$method $path" to bodyText)
            when (path) {
                "/botmode/api/command" -> {
                    val obj = Json.parseToJsonElement(bodyText).jsonObject
                    val type = obj["type"]?.jsonPrimitive?.content
                    val reply = if (type == "bot.save") {
                        """{"ok":true,"state":{"version":5,"sections":[{"id":"general","name":"General","nameZh":"常规","order":0}],"bots":[{"id":"bot_new","name":"新助手","sectionId":"general","sessionId":"sess-new"}],"screens":{},"screenGateway":{"available":false},"routines":[],"approvals":[],"questions":[],"screenHelps":[]},"result":{"botId":"bot_new","bot":{"id":"bot_new","name":"新助手","sectionId":"general","sessionId":"sess-new"}}}"""
                    } else {
                        """{"ok":true,"state":{"version":5,"sections":[],"bots":[],"screens":{},"screenGateway":{"available":false},"routines":[],"approvals":[],"questions":[],"screenHelps":[]},"result":{"ok":true}}"""
                    }
                    Triple(200, mapOf("Content-Type" to "application/json"), reply.toByteArray())
                }
                "/botmode/api/screen/input" -> {
                    Triple(404, mapOf("Content-Type" to "application/json"), """{"ok":false,"error":"not found"}""".toByteArray())
                }
                else -> Triple(404, emptyMap(), ByteArray(0))
            }
        }
        server.use {
            val client = BotModeClient(rpc)
            val saved = client.saveBot(
                draft = BotModeModels.BotDraft(name = "新助手", role = "测试"),
            ).getOrThrow()
            assertEquals("bot_new", saved.bot?.id)

            client.screenHumanInput(
                "bot_new",
                buildJsonObject {
                    put("kind", "click")
                    put("x", 100)
                    put("y", 200)
                },
            ).getOrThrow()

            // Confirm 404 on /screen/input fell back to /botmode/api/command screen.human_input
            assertTrue(recorded.any { it.first == "POST /botmode/api/command" && it.second.contains("screen.human_input") })
        }
    }

    @Test
    fun `fetchState parses rooms and screenHelps and sends room commands`() = runBlocking {
        val sampleState = """
            {
              "ok": true,
              "state": {
                "version": 6,
                "sections": [],
                "bots": [],
                "rooms": [
                  {
                    "id": "room_1",
                    "name": "研发协作群",
                    "color": "#d97706",
                    "purpose": "前后端联调",
                    "memberIds": ["bot_a", "bot_b"],
                    "members": [
                      { "id": "bot_a", "name": "前端", "role": "UI", "color": "#4d6bfe" },
                      { "id": "bot_b", "name": "后端", "role": "API", "color": "#2f9e6e" }
                    ],
                    "mode": "auto",
                    "status": "running",
                    "running": true,
                    "transcript": [
                      { "id": "m1", "kind": "user", "text": "开始联调", "seq": 1 },
                      { "id": "m2", "kind": "bot", "botId": "bot_a", "botName": "前端", "color": "#4d6bfe", "text": "收到", "seq": 2 }
                    ]
                  }
                ],
                "screens": {},
                "screenGateway": { "available": true },
                "routines": [],
                "approvals": [],
                "questions": [],
                "screenHelps": [
                  {
                    "id": "help_1",
                    "botId": "bot_a",
                    "botName": "前端",
                    "roomId": "",
                    "category": "captcha",
                    "reason": "请完成图形验证码",
                    "state": "NEED_HUMAN"
                  }
                ]
              }
            }
        """.trimIndent()
        val recordedCommands = mutableListOf<String>()
        val (server, rpc) = startFakeGateway { method, path, _, _, body ->
            if (method == "GET" && path == "/botmode/api/state") {
                Triple(200, mapOf("Content-Type" to "application/json"), sampleState.toByteArray())
            } else if (method == "POST" && path == "/botmode/api/command") {
                recordedCommands.add(body.toString(Charsets.UTF_8))
                Triple(200, mapOf("Content-Type" to "application/json"), sampleState.toByteArray())
            } else {
                Triple(404, emptyMap(), ByteArray(0))
            }
        }
        server.use {
            val client = BotModeClient(rpc)
            val snap = client.fetchState().getOrThrow()
            assertEquals(1, snap.rooms.size)
            val room = snap.rooms[0]
            assertEquals("room_1", room.id)
            assertEquals("研发协作群", room.name)
            assertEquals(2, room.members.size)
            assertEquals(2, room.transcript.size)
            assertTrue(room.running)
            assertEquals(1, snap.screenHelps.size)
            assertEquals("captcha", snap.screenHelps[0].category)

            client.saveRoom(draft = BotModeModels.BotRoomDraft(name = "测试群", memberIds = listOf("bot_a"))).getOrThrow()
            client.sendRoom("room_1", "你好").getOrThrow()
            client.controlRoom("room_1", "stop").getOrThrow()
            assertTrue(recordedCommands.any { it.contains("room.save") && it.contains("测试群") })
            assertTrue(recordedCommands.any { it.contains("room.send") && it.contains("你好") })
            assertTrue(recordedCommands.any { it.contains("room.control") && it.contains("stop") })
        }
    }

    @Test
    fun `fetchSystemInfo reads host metrics via botmode gateway and falls back to api system`() = runBlocking {
        val samplePayload = """
            {
              "ok": true,
              "system": {
                "available": true,
                "source": "gateway",
                "hostname": "gw-host",
                "cpu": { "usage_percent": 41.8, "cores": 6 },
                "memory": { "total_bytes": 17179869184, "used_bytes": 8589934592, "usage_percent": 50.0 },
                "disk": { "path": "/", "total_bytes": 107374182400, "used_bytes": 64424509440, "usage_percent": 60.0 },
                "uptime": { "seconds": 7200, "formatted": "2小时 0分", "boot_time": "2026-11-27T08:00:00+00:00" }
              }
            }
        """.trimIndent()
        val seenPaths = mutableListOf<String>()
        val (server, rpc) = startFakeGateway { method, path, _, _, _ ->
            seenPaths.add("$method $path")
            if (method == "GET" && path == "/botmode/api/system") {
                Triple(200, mapOf("Content-Type" to "application/json"), samplePayload.toByteArray())
            } else {
                Triple(404, emptyMap(), ByteArray(0))
            }
        }
        server.use {
            val stats = BotModeClient(rpc).fetchSystemInfo().getOrThrow()
            assertEquals("gw-host", stats.hostLabel)
            assertEquals(42, stats.cpuPercent)
            assertEquals(6, stats.cpuCores)
            assertEquals(50, stats.memoryPercent)
            assertEquals(60, stats.diskPercent)
            assertEquals(7_200_000L, stats.uptimeMs)
            assertEquals("2026-11-27T08:00:00+00:00", stats.bootTimeIso)
            assertTrue(seenPaths.contains("GET /botmode/api/system"))
        }

        val fallbackPaths = mutableListOf<String>()
        val (server2, rpc2) = startFakeGateway { method, path, _, _, _ ->
            fallbackPaths.add("$method $path")
            if (method == "GET" && path == "/api/system") {
                val direct = """
                    {
                      "ok": true,
                      "source": "gateway",
                      "hostname": "direct-gw",
                      "cpu": { "usage_percent": 15.0, "cores": 4 },
                      "memory": { "total_bytes": 8589934592, "used_bytes": 2147483648, "usage_percent": 25.0 },
                      "disk": { "path": "/", "total_bytes": 53687091200, "used_bytes": 10737418240, "usage_percent": 20.0 },
                      "uptime": { "seconds": 3600 }
                    }
                """.trimIndent()
                Triple(200, mapOf("Content-Type" to "application/json"), direct.toByteArray())
            } else {
                Triple(404, emptyMap(), ByteArray(0))
            }
        }
        server2.use {
            val stats = BotModeClient(rpc2).fetchSystemInfo().getOrThrow()
            assertEquals("direct-gw", stats.hostLabel)
            assertEquals(15, stats.cpuPercent)
            assertEquals(listOf("GET /botmode/api/system", "GET /api/system"), fallbackPaths)
        }
    }

    @Test
    fun `fetchState tolerates snake case aliases map shaped rooms and message level authors`() = runBlocking {
        val aliasState = """
            {
              "ok": true,
              "state": {
                "version": 1,
                "sections": [],
                "agents": [
                  {
                    "bot_id": "b1",
                    "nickname": "小白",
                    "role": "研究员",
                    "bot_color": "#123456",
                    "avatar_config": { "avatarId": "ghost", "color": "#123456" }
                  }
                ],
                "rooms": {
                  "room-9": {
                    "room_name": "联调群",
                    "member_ids": ["b1", "b2"],
                    "participants": [
                      { "bot_id": "b2", "nickname": "阿蓝" }
                    ],
                    "messages": [
                      { "message_id": "m1", "role": "user", "content": "开始联调" },
                      {
                        "message_id": "m2",
                        "type": "assistant",
                        "sender": { "id": "b1", "name": "小白", "avatar": { "avatarId": "ghost" } },
                        "content": [ { "type": "text", "text": "收到，" }, { "type": "text", "text": "开跑" } ],
                        "created_at": "2026-11-28T10:00:00Z"
                      },
                      { "message_id": "m3", "type": "assistant", "author": "b2", "content": "我也来" }
                    ],
                    "running": true,
                    "speaker": "b1",
                    "speaking": ["b1", "b2"],
                    "needs_you": false
                  }
                }
              }
            }
        """.trimIndent()
        val (server, rpc) = startFakeGateway { method, path, _, _, _ ->
            if (method == "GET" && path == "/botmode/api/state") {
                Triple(200, mapOf("Content-Type" to "application/json"), aliasState.toByteArray())
            } else {
                Triple(404, emptyMap(), ByteArray(0))
            }
        }
        server.use {
            val snap = BotModeClient(rpc).fetchState().getOrThrow()
            assertEquals(1, snap.bots.size)
            assertEquals("b1", snap.bots[0].id)
            assertEquals("小白", snap.bots[0].name)
            assertEquals("研究员", snap.bots[0].role)
            assertEquals("ghost", snap.bots[0].avatar?.avatarId)

            assertEquals(1, snap.rooms.size)
            val room = snap.rooms[0]
            assertEquals("room-9", room.id)
            assertEquals("联调群", room.name)
            assertEquals(listOf("b1", "b2"), room.memberIds)
            assertEquals("阿蓝", room.members.first().name)
            assertTrue(room.running)
            assertEquals("b1", room.currentSpeakerId)
            assertEquals(listOf("b1", "b2"), room.speakingBotIds)

            assertEquals(3, room.transcript.size)
            assertEquals("user", room.transcript[0].kind)
            assertEquals("开始联调", room.transcript[0].text)
            val botMsg = room.transcript[1]
            assertEquals("bot", botMsg.kind)
            assertEquals("b1", botMsg.botId)
            assertEquals("小白", botMsg.botName)
            assertEquals("收到，开跑", botMsg.text)
            assertEquals("ghost", botMsg.avatar?.avatarId)
            assertEquals("b2", room.transcript[2].botId)
            assertEquals("我也来", room.transcript[2].text)
        }
    }

    @Test
    fun `room message kinds are normalized from common gateway vocabularies`() {
        assertEquals("user", normalizeRoomMessageKind("human"))
        assertEquals("user", normalizeRoomMessageKind("USER"))
        assertEquals("bot", normalizeRoomMessageKind("assistant"))
        assertEquals("bot", normalizeRoomMessageKind("agent"))
        assertEquals("bot", normalizeRoomMessageKind(""))
        assertEquals("system", normalizeRoomMessageKind("tool"))
        assertEquals("system", normalizeRoomMessageKind("notice"))
    }

    @Test
    fun `user messages disguised as bot sender are recognized`() {
        // 网关有时把用户消息塞进 bot 字段、kind 缺省：靠 botId/botName 别名识别为 user。
        assertTrue(isRoomUserMessage("bot", "user", ""))
        assertTrue(isRoomUserMessage("", "", "user"))
        assertTrue(isRoomUserMessage("bot", "me", "我"))
        assertTrue(isRoomUserMessage("user", "some-bot", "测试Bot"))
        // 真实 bot 回复不能被误判为 user。
        assertFalse(isRoomUserMessage("bot", "bot-aaa", "aaa"))
        assertFalse(isRoomUserMessage("bot", "bot-test", "测试Bot"))
        assertFalse(isRoomUserMessage("system", "", "系统"))
    }

    @Test
    fun `avatar endpoints parse normalize save randomize and catalog via botmode gateway`() = runBlocking {
        val stateWithAvatars = """
            {
              "ok": true,
              "state": {
                "version": 8,
                "sections": [],
                "bots": [
                  {
                    "id": "bot_1",
                    "name": "小橘",
                    "color": "#ff8a1f",
                    "avatar": {
                      "avatarId": "shape-star",
                      "customJson": "",
                      "color": "#F60",
                      "material": "fluffy",
                      "clay": true,
                      "yaw": 1.5,
                      "pitch": -0.9,
                      "orbit": true,
                      "badge": "red",
                      "depth": 20,
                      "followPointer": false
                    }
                  }
                ],
                "rooms": [
                  {
                    "id": "room_1",
                    "name": "协作群",
                    "memberIds": ["bot_1"],
                    "members": [
                      {
                        "id": "bot_1",
                        "name": "小橘",
                        "color": "#2563eb",
                        "avatar": {
                          "avatarId": "neko",
                          "color": "#2563EB",
                          "clay": true,
                          "depth": 8
                        }
                      }
                    ]
                  }
                ],
                "screens": {
                  "bot_1": {
                    "bot_id": "bot_1",
                    "state": "IDLE",
                    "healthy": true,
                    "avatar": { "avatarId": "shape-sphere", "color": "#10b981", "eyeColor": "#1b1b1b" }
                  }
                },
                "screenGateway": { "available": true }
              }
            }
        """.trimIndent()

        val recorded = mutableListOf<Triple<String, String, String>>()
        val (server, rpc) = startFakeGateway { method, path, query, _, body ->
            val bodyStr = body.toString(Charsets.UTF_8)
            recorded.add(Triple(method, "$path?$query".trimEnd('?'), bodyStr))
            when {
                method == "GET" && path == "/botmode/api/state" ->
                    Triple(200, mapOf("Content-Type" to "application/json"), stateWithAvatars.toByteArray())
                method == "GET" && path == "/botmode/api/avatar" && query.contains("botId=bot_1") ->
                    Triple(
                        200,
                        mapOf("Content-Type" to "application/json"),
                        """{"ok":true,"botId":"bot_1","name":"小橘","avatar":{"avatarId":"orbiter","color":"#10b981","eyeColor":"#1b1b1b","material":"flat","clay":true,"yaw":0.12,"pitch":-0.1,"orbit":false,"badge":false,"depth":6,"followPointer":true}}""".toByteArray(),
                    )
                method == "GET" && path == "/botmode/api/avatar" ->
                    Triple(
                        200,
                        mapOf("Content-Type" to "application/json"),
                        """{"ok":true,"avatars":{"bot_1":{"avatarId":"orbiter","color":"#10b981","eyeColor":"#1b1b1b","material":"flat","clay":true,"yaw":0,"pitch":0,"orbit":false,"badge":false,"depth":6,"followPointer":true}}}""".toByteArray(),
                    )
                method == "PUT" && path == "/botmode/api/avatar" -> {
                    val req = Json.parseToJsonElement(bodyStr).jsonObject
                    val isRandom = req["random"]?.jsonPrimitive?.content == "true"
                    val respAvatar = if (isRandom) {
                        """{"avatarId":"spark","color":"#8b5cf6","eyeColor":"#f8fafc","material":"flat","clay":true,"yaw":0,"pitch":0,"orbit":true,"badge":false,"depth":6,"followPointer":true}"""
                    } else {
                        req["avatar"].toString()
                    }
                    val reply = """{"ok":true,"botId":"bot_1","avatar":$respAvatar,"bot":{"id":"bot_1","name":"小橘","color":"#8b5cf6","avatar":$respAvatar}}"""
                    Triple(200, mapOf("Content-Type" to "application/json"), reply.toByteArray())
                }
                method == "GET" && path == "/botmode/api/avatar/catalog" ->
                    Triple(
                        200,
                        mapOf("Content-Type" to "application/json"),
                        """{"ok":true,"catalog":{"version":1,"defaultAvatarId":"shape-sphere","defaultColor":"#ff8a1f","defaultEyeColor":"#1b1b1b","items":[{"id":"mochi","name":"Mochi"},{"id":"neko","name":"Neko"}],"palettes":[{"id":"coral","name":"赤陶橙","base":"#ff6a1a","eye":"#141622","accent":"#ffaa66"}]}}""".toByteArray(),
                    )
                method == "POST" && path == "/botmode/api/command" ->
                    Triple(200, mapOf("Content-Type" to "application/json"), stateWithAvatars.toByteArray())
                else -> Triple(404, emptyMap(), ByteArray(0))
            }
        }

        server.use {
            val client = BotModeClient(rpc)

            // 1. fetchState 解析 bots / rooms.members / screens 里的 12 字段形象并归一化约束
            val snap = client.fetchState().getOrThrow()
            val botAvatar = snap.bots[0].avatar!!
            assertEquals("shape-star", botAvatar.avatarId)
            assertEquals("#ff6600", botAvatar.color)
            assertEquals("#1b1b1b", botAvatar.eyeColor)
            assertEquals("plush", botAvatar.material)
            assertTrue(botAvatar.clay)
            assertEquals(0.9f, botAvatar.yaw, 0.0001f)
            assertEquals(-0.6f, botAvatar.pitch, 0.0001f)
            assertTrue(botAvatar.orbit)
            assertTrue(botAvatar.badge)
            assertEquals(14f, botAvatar.depth, 0.01f)
            assertFalse(botAvatar.followPointer)
            assertEquals("#ff6600", snap.bots[0].color)

            val memberAvatar = snap.rooms[0].members[0].avatar!!
            assertEquals("neko", memberAvatar.avatarId)
            assertEquals("#2563eb", memberAvatar.color)
            assertEquals("#f8fafc", memberAvatar.eyeColor)
            assertEquals("shape-sphere", snap.screens["bot_1"]?.avatar?.avatarId)

            // 2. GET /botmode/api/avatar 与 ?botId=
            val allAvatars = client.fetchAvatars().getOrThrow()
            assertEquals("orbiter", allAvatars["bot_1"]?.avatarId)
            val single = client.fetchAvatar("bot_1").getOrThrow()
            assertEquals("orbiter", single.avatarId)
            assertEquals(0.12f, single.yaw, 0.0001f)

            // 3. PUT /botmode/api/avatar（保存 & 随机）
            val updated = client.saveAvatar(
                "bot_1",
                BotModeModels.BotAvatarConfig(
                    avatarId = "star",
                    color = "#EF4444",
                    eyeColor = "#FFF",
                    material = "fluffy",
                    clay = false,
                    yaw = 0.25f,
                    pitch = -0.15f,
                    orbit = true,
                    badge = true,
                    depth = 9.5f,
                    followPointer = false,
                ),
            ).getOrThrow()
            assertEquals("shape-star", updated.avatar.avatarId)
            assertEquals("#ef4444", updated.avatar.color)
            assertEquals("#ffffff", updated.avatar.eyeColor)
            assertEquals("plush", updated.avatar.material)
            assertTrue(updated.avatar.clay)

            val randomized = client.randomizeAvatar("bot_1").getOrThrow()
            assertEquals("spark", randomized.avatar.avatarId)
            assertEquals("#8b5cf6", randomized.avatar.color)

            // 4. GET /botmode/api/avatar/catalog
            val catalog = client.fetchAvatarCatalog().getOrThrow()
            assertEquals(1, catalog.version)
            assertEquals("shape-sphere", catalog.defaultAvatarId)
            assertEquals(2, catalog.items.size)
            assertEquals(1, catalog.palettes.size)
            assertEquals("#ff6a1a", catalog.palettes[0].color)

            // 5. bot.save 携带 draft.avatar 与 draft.avatarRandom
            client.saveBot(
                draft = BotModeModels.BotDraft(
                    name = "设计助手",
                    avatar = BotModeModels.BotAvatarConfig(avatarId = "neko", color = "#10b981"),
                    avatarRandom = false,
                ),
            ).getOrThrow()
            assertTrue(
                recorded.any { (m, p, b) ->
                    m == "POST" && p == "/botmode/api/command" && b.contains("\"avatar\"") && b.contains("\"neko\"")
                },
            )
        }
    }

    @Test
    fun `saveAvatar falls back to bot avatar save command when REST endpoint returns 404`() = runBlocking {
        val seen = mutableListOf<String>()
        val (server, rpc) = startFakeGateway { method, path, _, _, body ->
            seen.add("$method $path")
            if (method == "PUT" && path == "/botmode/api/avatar") {
                Triple(404, mapOf("Content-Type" to "application/json"), """{"ok":false,"error":"not found"}""".toByteArray())
            } else if (method == "POST" && path == "/botmode/api/command") {
                val txt = body.toString(Charsets.UTF_8)
                assertTrue(txt.contains("\"bot.avatar.save\""))
                val reply = """{"ok":true,"state":{"version":9,"sections":[],"bots":[{"id":"bot_1","name":"测试","color":"#2563eb","avatar":{"avatarId":"ghost","color":"#2563eb","eyeColor":"#f8fafc"}}],"screens":{},"screenGateway":{"available":false}},"result":{"botId":"bot_1","avatar":{"avatarId":"ghost","color":"#2563eb","eyeColor":"#f8fafc"}}}"""
                Triple(200, mapOf("Content-Type" to "application/json"), reply.toByteArray())
            } else {
                Triple(404, emptyMap(), ByteArray(0))
            }
        }
        server.use {
            val res = BotModeClient(rpc).saveAvatar(
                "bot_1",
                BotModeModels.BotAvatarConfig(avatarId = "ghost", color = "#2563eb"),
            ).getOrThrow()
            assertEquals("ghost", res.avatar.avatarId)
            assertEquals("#2563eb", res.avatar.color)
            assertEquals(listOf("PUT /botmode/api/avatar", "POST /botmode/api/command"), seen)
        }
    }

    @Test
    fun `artifact gateway endpoints list publish download range bundle and delete cleanly`() = runBlocking {
        val sampleHtml = "<h1>系统正常</h1>".toByteArray(Charsets.UTF_8)
        val fakeZip = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00, 0x00, 0x00)
        val recorded = mutableListOf<Triple<String, String, Map<String, String>>>()

        val (server, rpc) = startFakeGateway { method, path, query, headers, body ->
            recorded.add(Triple(method, "$path?$query".trimEnd('?'), headers))
            when {
                method == "GET" && path == "/botmode/api/artifacts" -> {
                    val reply = """
                        {
                          "ok": true,
                          "artifacts": [
                            {
                              "id": "art_01",
                              "botId": "bot_1",
                              "botName": "运维",
                              "roomId": "room_9",
                              "title": "巡检报告",
                              "filename": "巡检报告.html",
                              "kind": "artifact",
                              "artifactType": "html",
                              "mimeType": "text/html; charset=utf-8",
                              "sizeBytes": ${sampleHtml.size},
                              "sha256": "abc123",
                              "sourcePath": "/workspace/report.html",
                              "source": "gateway"
                            }
                          ]
                        }
                    """.trimIndent()
                    Triple(200, mapOf("Content-Type" to "application/json"), reply.toByteArray())
                }
                method == "POST" && path == "/botmode/api/artifacts" && headers["content-type"]?.contains("application/json") == true -> {
                    val req = Json.parseToJsonElement(body.toString(Charsets.UTF_8)).jsonObject
                    val title = req["title"]?.jsonPrimitive?.content.orEmpty()
                    val reply = """{"ok":true,"artifact":{"id":"art_json_1","botId":"bot_1","title":"$title","filename":"report.html","kind":"artifact","artifactType":"html","mimeType":"text/html","sizeBytes":20,"source":"gateway"}}"""
                    Triple(200, mapOf("Content-Type" to "application/json"), reply.toByteArray())
                }
                method == "POST" && path == "/botmode/api/artifacts" -> {
                    assertTrue(headers.containsKey("x-file-name"))
                    val reply = """{"ok":true,"artifact":{"id":"art_bin_1","botId":"bot_1","title":"photo.png","filename":"photo.png","kind":"file","mimeType":"image/png","sizeBytes":${body.size},"source":"gateway"}}"""
                    Triple(200, mapOf("Content-Type" to "application/json"), reply.toByteArray())
                }
                method == "GET" && path == "/botmode/api/artifacts/download" -> {
                    val range = headers["range"]
                    val respCode = if (range != null) 206 else 200
                    val bytes = if (range != null) sampleHtml.copyOfRange(0, 4) else sampleHtml
                    Triple(
                        respCode,
                        mapOf(
                            "Content-Type" to "text/html; charset=utf-8",
                            "Content-Disposition" to "attachment; filename=\"report.html\"; filename*=UTF-8''%E5%B7%A1%E6%A3%80%E6%8A%A5%E5%91%8A.html",
                            "X-Artifact-Id" to "art_01",
                            "X-Bot-Id" to "bot_1",
                            "X-Artifact-Sha256" to "abc123",
                            "X-Artifact-Source" to "gateway",
                            "X-Artifact-Kind" to "artifact",
                            "X-Artifact-Type" to "html",
                        ),
                        bytes,
                    )
                }
                method == "POST" && path == "/botmode/api/artifacts/bundle" -> {
                    Triple(
                        200,
                        mapOf(
                            "Content-Type" to "application/zip",
                            "Content-Disposition" to "attachment; filename=\"deliverables.zip\"",
                            "X-Artifact-Source" to "gateway",
                        ),
                        fakeZip,
                    )
                }
                method == "DELETE" && path == "/botmode/api/artifacts" -> {
                    Triple(200, mapOf("Content-Type" to "application/json"), """{"ok":true,"deleted":true}""".toByteArray())
                }
                else -> Triple(404, emptyMap(), ByteArray(0))
            }
        }

        server.use {
            val client = BotModeClient(rpc)

            val list = client.listArtifacts(botId = "bot_1", roomId = "room_9").getOrThrow()
            assertEquals(1, list.size)
            assertEquals("art_01", list[0].id)
            assertEquals("巡检报告.html", list[0].filename)
            assertEquals("gateway", list[0].source)

            val pubJson = client.publishArtifactJson(
                botId = "bot_1",
                title = "巡检报告",
                filename = "report.html",
                artifactType = "html",
                content = "<h1>OK</h1>",
            ).getOrThrow()
            assertEquals("art_json_1", pubJson.id)

            val pubBin = client.publishArtifactBytes(
                botId = "bot_1",
                filename = "photo.png",
                bytes = byteArrayOf(1, 2, 3, 4),
                mimeType = "image/png",
            ).getOrThrow()
            assertEquals("art_bin_1", pubBin.id)
            assertEquals(4L, pubBin.sizeBytes)

            val dl = client.downloadArtifact("art_01", botId = "bot_1").getOrThrow()
            assertEquals("巡检报告.html", dl.filename)
            assertEquals("gateway", dl.source)
            assertEquals("abc123", dl.sha256)
            assertFalse(dl.isPartial)
            assertArrayEquals(sampleHtml, dl.bytes)

            val partial = client.downloadArtifact("art_01", botId = "bot_1", rangeHeader = "bytes=0-3").getOrThrow()
            assertTrue(partial.isPartial)
            assertEquals(4, partial.bytes.size)

            val bundle = client.downloadArtifactsBundle(
                ids = listOf("art_01"),
                botId = "bot_1",
                filename = "deliverables.zip",
            ).getOrThrow()
            assertEquals("deliverables.zip", bundle.filename)
            assertArrayEquals(fakeZip, bundle.bytes)

            client.deleteArtifact("art_01", botId = "bot_1").getOrThrow()
            assertTrue(recorded.any { it.first == "DELETE" && it.second.contains("id=art_01") })
        }
    }

    @Test
    fun `parseContentDispositionFilename decodes RFC5987 utf8 and fallback filenames`() {
        assertEquals(
            "巡检报告.html",
            BotModeClient.parseContentDispositionFilename(
                "attachment; filename=\"fallback.html\"; filename*=UTF-8''%E5%B7%A1%E6%A3%80%E6%8A%A5%E5%91%8A.html",
            ),
        )
        assertEquals(
            "bundle.zip",
            BotModeClient.parseContentDispositionFilename("attachment; filename=\"bundle.zip\""),
        )
    }

    @Test
    fun `fetchState parses Windows WSL2 screenGateway provisioning progress and mirror latency list`() = runBlocking {
        val commands = mutableListOf<String>()
        val (server, rpc) = startFakeGateway { method, path, _, _, body ->
            if (method == "GET" && path == "/botmode/api/state") {
                val reply = """
                    {
                      "ok": true,
                      "state": {
                        "version": 1,
                        "bots": [],
                        "screenGateway": {
                          "available": false,
                          "gatewayUrl": "http://127.0.0.1:6200",
                          "autoStartable": true,
                          "starting": true,
                          "backend": "win-wsl2-microvm",
                          "platformStatus": "needs_import",
                          "canOneClickSetup": true,
                          "vmProvisioning": {
                            "phase": "downloading",
                            "artifact": "botscreen-wsl-linux-amd64.tar.gz",
                            "mirrorName": "cn-ghproxy",
                            "mirrorRegion": "cn",
                            "mirrorLatencyMs": 128,
                            "downloadedBytes": 52428800,
                            "totalBytes": 104857600,
                            "percent": 50.0,
                            "speedBps": 10485760,
                            "etaSec": 5,
                            "message": "正在下载 Windows 虚拟屏镜像…"
                          },
                          "mirrors": [
                            {"id": "cn-ghproxy", "name": "cn-ghproxy", "region": "cn", "reachable": true, "latencyMs": 128, "selected": true},
                            {"id": "global-github", "name": "global-github", "region": "global", "reachable": true, "latencyMs": 420, "selected": false}
                          ]
                        }
                      }
                    }
                """.trimIndent()
                Triple(200, mapOf("Content-Type" to "application/json"), reply.toByteArray())
            } else {
                val req = Json.parseToJsonElement(body.toString(Charsets.UTF_8)).jsonObject
                commands.add(req["type"]?.jsonPrimitive?.content.orEmpty())
                val reply = """{"ok":true,"state":{"version":1,"bots":[]},"result":{"ok":true,"message":"WSL2 已自动就绪"}}"""
                Triple(200, mapOf("Content-Type" to "application/json"), reply.toByteArray())
            }
        }
        server.use {
            val client = BotModeClient(rpc)
            val state = client.fetchState().getOrThrow()
            val sg = state.screenGateway
            assertTrue(sg.isWindowsWsl2)
            assertTrue(sg.isManagedVm)
            assertEquals("Win WSL2", sg.backendBadge)
            assertTrue(sg.canOneClickSetup)
            val prov = requireNotNull(sg.vmProvisioning)
            assertTrue(prov.isActive)
            assertEquals("downloading", prov.phase)
            assertEquals(50.0, prov.percent!!, 0.01)
            assertEquals(128, prov.mirrorLatencyMs)
            assertEquals(5, prov.etaSec)
            assertEquals(2, sg.effectiveMirrors.size)
            assertEquals("cn-ghproxy", sg.effectiveMirrors[0].name)
            assertEquals(128, sg.effectiveMirrors[0].latencyMs)

            assertTrue(client.probeScreenMirrors().isSuccess)
            assertTrue(client.setupScreenVm().isSuccess)
            assertEquals(listOf("screen.mirrors.probe", "screen.vm.setup"), commands)
        }
    }

    @Test
    fun `vault audit update mint-card and fill-with-entryId talk to the two-level vault api`() = runBlocking {
        val requests = mutableListOf<Triple<String, String, String>>() // method, path+query, body
        val (server, rpc) = startFakeGateway { method, path, query, _headers, body ->
            val target = "$path?$query"
            requests.add(Triple(method, target, body.toString(Charsets.UTF_8)))
            when {
                path == "/botmode/api/vault/audit" -> {
                    val reply = """
                        {"ok":true,"entryId":"ve_e1","records":[
                          {"ts":"2026-12-01T02:50:00.000Z","action":"entry_create","actor":"","botId":"","error":""},
                          {"ts":"2026-12-01T03:04:00.000Z","action":"fill","actor":"app","botId":"bot_1","error":""},
                          {"ts":"2026-12-01T03:05:00.000Z","action":"fill_failed","actor":"bot","botId":"bot_1","error":"inject_rejected"},
                          {"ts":"2026-12-01T04:00:00.000Z","action":"username_update","actor":"app","botId":"","error":""}
                        ]}
                    """.trimIndent()
                    Triple(200, mapOf("Content-Type" to "application/json"), reply.toByteArray())
                }
                path == "/botmode/api/vault/update" -> {
                    val req = Json.parseToJsonElement(body.toString(Charsets.UTF_8)).jsonObject
                    assertEquals("ve_e1", req["entryId"]?.jsonPrimitive?.content)
                    assertEquals("new@mail.com", req["username"]?.jsonPrimitive?.content)
                    val reply = """{"ok":true,"entryId":"ve_e1","username":"new@mail.com","fingerprint":"abcd1234","scope":"all_bots"}"""
                    Triple(200, mapOf("Content-Type" to "application/json"), reply.toByteArray())
                }
                path == "/botmode/api/vault/card" && method == "POST" -> {
                    val req = Json.parseToJsonElement(body.toString(Charsets.UTF_8)).jsonObject
                    assertEquals("https://accounts.google.com/v3/signin", req["origin"]?.jsonPrimitive?.content)
                    assertEquals("ve_e1", req["targetEntryId"]?.jsonPrimitive?.content)
                    val reply = """
                        {"ok":true,"cardId":"vc_abc","origin":"https://accounts.google.com/v3/signin",
                         "originKind":"web","title":"https://accounts.google.com/v3/signin",
                         "usernamePrefill":"old@mail.com","publicKey":"-----BEGIN PUBLIC KEY-----\nMII\n-----END PUBLIC KEY-----",
                         "expiresAt":1730000000000,"targetEntryId":"ve_e1"}
                    """.trimIndent()
                    Triple(200, mapOf("Content-Type" to "application/json"), reply.toByteArray())
                }
                path == "/botmode/api/vault/fill" -> {
                    val req = Json.parseToJsonElement(body.toString(Charsets.UTF_8)).jsonObject
                    assertEquals("ve_e2", req["entryId"]?.jsonPrimitive?.content)
                    val reply = """{"ok":true,"entryId":"ve_e2","fingerprint":"feed0123","scope":"all_bots"}"""
                    Triple(200, mapOf("Content-Type" to "application/json"), reply.toByteArray())
                }
                else -> Triple(404, emptyMap(), """{"ok":false,"error":"not found"}""".toByteArray())
            }
        }
        server.use {
            val client = BotModeClient(rpc)

            val audit = client.fetchVaultAudit("ve_e1").getOrThrow()
            assertEquals(4, audit.size)
            assertEquals("entry_create", audit[0].action)
            assertEquals("fill", audit[1].action)
            assertEquals("bot_1", audit[1].botId)
            assertEquals("inject_rejected", audit[2].error)
            assertEquals("username_update", audit[3].action)
            assertTrue(requests[0].second.contains("entryId=ve_e1"))

            client.updateVaultUsername("ve_e1", " new@mail.com ").getOrThrow()

            val card = client.mintVaultCard(
                origin = "https://accounts.google.com/v3/signin",
                originKind = "web",
                usernamePrefill = "old@mail.com",
                targetEntryId = "ve_e1",
            ).getOrThrow()
            assertEquals("vc_abc", card.cardId)
            assertEquals("https://accounts.google.com/v3/signin", card.origin)
            assertEquals("-----BEGIN PUBLIC KEY-----\nMII\n-----END PUBLIC KEY-----", card.publicKeyPem)

            val outcome = client.vaultFill("https://example.com/login", "bot_1", pressEnter = false, entryId = "ve_e2").getOrThrow()
            assertEquals("ve_e2", outcome.entryId)
            assertEquals("feed0123", outcome.fingerprint)
            assertTrue(requests.last().second.startsWith("/botmode/api/vault/fill"))
        }
    }

    @Test
    fun `dispatchBot includes steer and queue mode with requestId and chatId`() = runBlocking {
        val capturedBodies = mutableListOf<kotlinx.serialization.json.JsonObject>()
        val (server, rpc) = startFakeGateway { _, path, _, _, body ->
            if (path == "/botmode/api/command") {
                capturedBodies += Json.parseToJsonElement(body.toString(Charsets.UTF_8)).jsonObject
                Triple(200, mapOf("Content-Type" to "application/json"), """{"ok":true,"result":{"ok":true,"delivered":"steer"},"state":{"bots":[]}}""".toByteArray())
            } else {
                Triple(404, emptyMap(), """{"ok":false,"error":"not found"}""".toByteArray())
            }
        }
        server.use {
            val client = BotModeClient(rpc)
            client.dispatchBot(
                botId = "bot_1",
                text = "先停一下看报错",
                mode = "steer",
                requestId = "bot-req-steer-1",
                chatId = "primary",
                source = "chat",
            ).getOrThrow()
            client.dispatchBot(
                botId = "bot_1",
                text = "下一轮跑单测",
                mode = "queue",
                requestId = "bot-req-queue-2",
                chatId = "chat-sub-2",
                source = "chat",
            ).getOrThrow()

            assertEquals(2, capturedBodies.size)
            val firstPayload = capturedBodies[0]
            assertEquals("bot.dispatch", firstPayload["type"]?.jsonPrimitive?.content)
            assertEquals("bot_1", firstPayload["botId"]?.jsonPrimitive?.content)
            assertEquals("steer", firstPayload["mode"]?.jsonPrimitive?.content)
            assertEquals("bot-req-steer-1", firstPayload["requestId"]?.jsonPrimitive?.content)
            assertEquals("chat", firstPayload["source"]?.jsonPrimitive?.content)
            assertFalse(firstPayload.containsKey("chatId"))

            val secondPayload = capturedBodies[1]
            assertEquals("bot.dispatch", secondPayload["type"]?.jsonPrimitive?.content)
            assertEquals("queue", secondPayload["mode"]?.jsonPrimitive?.content)
            assertEquals("bot-req-queue-2", secondPayload["requestId"]?.jsonPrimitive?.content)
            assertEquals("chat-sub-2", secondPayload["chatId"]?.jsonPrimitive?.content)
        }
    }

    @Test
    fun `vault login methods parse list status and update with custom method`() = runBlocking {
        assertEquals(
            listOf("verification_code", "email", "password", "google", "icloud", "github", "other"),
            VaultLoginMethod.entries.map { it.id },
        )
        assertFalse(VaultLoginMethod.VERIFICATION_CODE.requiresPassword)
        assertTrue(VaultLoginMethod.GOOGLE.requiresPassword)
        assertTrue(VaultLoginMethod.OTHER.requiresCustom)
        assertEquals("其他登录（企业微信）", VaultLoginMethod.formatLabel("other", "企业微信"))

        var lastUpdateBody = ""
        val (server, rpc) = startFakeGateway { method, path, _query, _headers, body ->
            when {
                path == "/botmode/api/vault/list" && method == "GET" -> {
                    val reply = """
                        {"ok":true,"scope":"all_bots","entries":[
                          {"entryId":"ve_sms","origin":"https://sms.example.com/login","originAvailable":true,
                           "username":"13800138000","originKind":"web","loginMethod":"verification_code",
                           "loginMethodCustom":"","loginMethodLabel":"验证码登录","hasPassword":false,
                           "loginPrompt":"登录方式提示：验证码登录","createdAt":"2026-12-08T10:00:00.000Z",
                           "updatedAt":"","lastUsedAt":"","useCount":0},
                          {"entryId":"ve_other","origin":"https://sso.example.com/login","originAvailable":true,
                           "username":"alice@corp.com","originKind":"web","loginMethod":"other",
                           "loginMethodCustom":"企业SSO","loginMethodLabel":"其他登录（企业SSO）","hasPassword":true,
                           "loginPrompt":"登录方式提示：企业SSO","createdAt":"2026-12-08T10:00:00.000Z",
                           "updatedAt":"","lastUsedAt":"","useCount":2}
                        ]}
                    """.trimIndent()
                    Triple(200, mapOf("Content-Type" to "application/json"), reply.toByteArray())
                }
                path == "/botmode/api/vault/status" && method == "GET" -> {
                    val reply = """
                        {"ok":true,"present":true,"username":"13800138000","loginMethod":"verification_code",
                         "loginMethodCustom":"","loginMethodLabel":"验证码登录","hasPassword":false,
                         "loginPrompt":"登录方式提示：用户选择了「验证码登录」（无需密码）。","scope":"all_bots"}
                    """.trimIndent()
                    Triple(200, mapOf("Content-Type" to "application/json"), reply.toByteArray())
                }
                path == "/botmode/api/vault/update" && method == "POST" -> {
                    lastUpdateBody = body.toString(Charsets.UTF_8)
                    val reply = """{"ok":true,"entryId":"ve_other","username":"alice@corp.com","loginMethod":"other","loginMethodCustom":"钉钉登录"}"""
                    Triple(200, mapOf("Content-Type" to "application/json"), reply.toByteArray())
                }
                else -> Triple(404, emptyMap(), """{"ok":false,"error":"not found"}""".toByteArray())
            }
        }
        server.use {
            val client = BotModeClient(rpc)
            val entries = client.fetchVaultEntries().getOrThrow()
            assertEquals(2, entries.size)
            assertEquals("verification_code", entries[0].loginMethod)
            assertFalse(entries[0].hasPassword)
            assertEquals("验证码登录", entries[0].loginMethodLabel)
            assertTrue(entries[0].loginPrompt.contains("验证码登录"))
            assertEquals("other", entries[1].loginMethod)
            assertEquals("企业SSO", entries[1].loginMethodCustom)
            assertTrue(entries[1].hasPassword)

            val presence = client.vaultStatus("https://sms.example.com/login").getOrThrow()
            assertTrue(presence.present)
            assertEquals("verification_code", presence.loginMethod)
            assertFalse(presence.hasPassword)
            assertTrue(presence.loginPrompt.contains("无需密码"))

            client.updateVaultUsername("ve_other", "alice@corp.com", "other", "钉钉登录").getOrThrow()
            val parsed = Json.parseToJsonElement(lastUpdateBody).jsonObject
            assertEquals("other", parsed["loginMethod"]?.jsonPrimitive?.content)
            assertEquals("钉钉登录", parsed["loginMethodCustom"]?.jsonPrimitive?.content)
        }
    }

    @Test
    fun `home files list download zip and config round trip through gateway`() = runBlocking {
        val sampleFileBytes = "你好，来自网关宿主机！\n".toByteArray(Charsets.UTF_8)
        val fakeZipBytes = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00)
        var savedConfigBody = ""
        val progressEvents = mutableListOf<Pair<Long, Long>>()

        val (server, rpc) = startFakeGateway { method, path, query, _headers, body ->
            when {
                path == "/botmode/api/home-files/list" && method == "GET" && query == "path=" -> {
                    val reply = """
                        {
                          "ok": true,
                          "root": "/Users/tester",
                          "path": "",
                          "absPath": "/Users/tester",
                          "parent": null,
                          "truncated": false,
                          "items": [
                            {"name":"Downloads","kind":"dir","size":0,"mtimeMs":1765929600123.5,"mimeType":"","path":"Downloads"},
                            {"name":"报告.txt","kind":"file","size":${sampleFileBytes.size},"mtimeMs":1765929600000,"mimeType":"text/plain","path":"报告.txt"}
                          ]
                        }
                    """.trimIndent()
                    Triple(200, mapOf("Content-Type" to "application/json"), reply.toByteArray())
                }
                path == "/botmode/api/home-files/list" && method == "GET" && query == "path=Denied" -> {
                    val reply = """
                        {
                          "ok": false,
                          "error": "path is outside the allowed folders",
                          "access": {"enabled": true, "allowRoot": false, "allowedPaths": ["Downloads", "Documents"]}
                        }
                    """.trimIndent()
                    Triple(403, mapOf("Content-Type" to "application/json"), reply.toByteArray())
                }
                path == "/botmode/api/home-files/download" && method == "GET" && query.contains("%E6%8A%A5%E5%91%8A.txt") -> {
                    Triple(
                        200,
                        mapOf(
                            "Content-Type" to "text/plain",
                            "Content-Disposition" to "attachment; filename=\"fallback.txt\"; filename*=UTF-8''%E6%8A%A5%E5%91%8A.txt",
                            "x-home-file-name" to "%E6%8A%A5%E5%91%8A.txt",
                        ),
                        sampleFileBytes,
                    )
                }
                path == "/botmode/api/home-files/download" && method == "GET" && query.startsWith("path=Downloads") -> {
                    Triple(
                        200,
                        mapOf(
                            "Content-Type" to "application/zip",
                            "Content-Disposition" to "attachment; filename=\"Downloads.zip\"",
                            "x-home-file-name" to "Downloads.zip",
                            "x-home-file-count" to "51",
                            "x-home-file-truncated" to "0",
                        ),
                        fakeZipBytes,
                    )
                }
                path == "/botmode/api/home-files/config" && method == "GET" -> {
                    Triple(
                        200,
                        mapOf("Content-Type" to "application/json"),
                        """{"ok":true,"enabled":true,"allowRoot":true,"allowedPaths":["Downloads"]}""".toByteArray(),
                    )
                }
                path == "/botmode/api/home-files/config" && method == "PUT" -> {
                    savedConfigBody = body.toString(Charsets.UTF_8)
                    Triple(
                        200,
                        mapOf("Content-Type" to "application/json"),
                        """{"ok":true,"enabled":true,"allowRoot":false,"allowedPaths":["Downloads","Documents"]}""".toByteArray(),
                    )
                }
                else -> Triple(404, emptyMap(), """{"ok":false,"error":"not found"}""".toByteArray())
            }
        }

        server.use {
            val client = BotModeClient(rpc)

            val listing = client.listHomeFiles("").getOrThrow()
            assertEquals("/Users/tester", listing.root)
            assertEquals("", listing.path)
            assertEquals(null, listing.parent)
            assertEquals(2, listing.items.size)
            assertTrue(listing.items[0].isDir)
            assertEquals("Downloads", listing.items[0].name)
            assertEquals(1765929600123L, listing.items[0].mtimeMs)
            assertTrue(listing.items[1].isFile)
            assertEquals("报告.txt", listing.items[1].name)

            val deniedResult = client.listHomeFiles("Denied")
            assertTrue(deniedResult.isFailure)
            val deniedEx = deniedResult.exceptionOrNull() as? BotModeModels.HomeFilesAccessDeniedException
            assertTrue(deniedEx != null)
            assertEquals(false, deniedEx?.access?.allowRoot)
            assertEquals(listOf("Downloads", "Documents"), deniedEx?.access?.allowedPaths)

            val downloadedFile = client.downloadHomeFile("报告.txt") { rec, tot ->
                progressEvents += rec to tot
            }.getOrThrow()
            assertEquals("报告.txt", downloadedFile.filename)
            assertEquals("text/plain", downloadedFile.mimeType)
            assertFalse(downloadedFile.isZip)
            assertArrayEquals(sampleFileBytes, downloadedFile.bytes)
            assertTrue(progressEvents.isNotEmpty())

            val downloadedZip = client.downloadHomeFile("Downloads").getOrThrow()
            assertEquals("Downloads.zip", downloadedZip.filename)
            assertEquals("application/zip", downloadedZip.mimeType)
            assertTrue(downloadedZip.isZip)
            assertEquals(51, downloadedZip.fileCount)
            assertFalse(downloadedZip.truncated)
            assertArrayEquals(fakeZipBytes, downloadedZip.bytes)

            val streamedFile = java.io.File.createTempFile("hf-stream-", ".txt")
            val streamedZip = java.io.File.createTempFile("hf-zip-", ".zip")
            try {
                val streamProgress = mutableListOf<Pair<Long, Long>>()
                val fileMeta = client.downloadHomeFileToFile("报告.txt", streamedFile) { rec, tot ->
                    streamProgress += rec to tot
                }.getOrThrow()
                assertEquals("报告.txt", fileMeta.filename)
                assertEquals(sampleFileBytes.size.toLong(), fileMeta.sizeBytes)
                assertFalse(fileMeta.isZip)
                assertArrayEquals(sampleFileBytes, streamedFile.readBytes())
                assertTrue(streamProgress.isNotEmpty())

                val zipMeta = client.downloadHomeFileToFile("Downloads", streamedZip).getOrThrow()
                assertEquals("Downloads.zip", zipMeta.filename)
                assertTrue(zipMeta.isZip)
                assertEquals(51, zipMeta.fileCount)
                assertArrayEquals(fakeZipBytes, streamedZip.readBytes())
            } finally {
                streamedFile.delete()
                streamedZip.delete()
            }

            val cfg = client.fetchHomeFilesConfig().getOrThrow()
            assertTrue(cfg.enabled)
            assertTrue(cfg.allowRoot)
            assertEquals(listOf("Downloads"), cfg.allowedPaths)

            val updated = client.saveHomeFilesConfig(
                enabled = true,
                allowRoot = false,
                allowedPaths = listOf("Downloads", "Documents"),
            ).getOrThrow()
            assertFalse(updated.allowRoot)
            assertEquals(listOf("Downloads", "Documents"), updated.allowedPaths)
            val sent = Json.parseToJsonElement(savedConfigBody).jsonObject
            assertEquals(false, sent["allowRoot"]?.jsonPrimitive?.booleanOrNull)
        }
    }
}
