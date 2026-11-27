package com.dsh.remote.gateway

import com.dsh.remote.net.DshRpc
import com.dsh.remote.net.MemoryCookieJar
import com.dsh.remote.ui.screens.chat.ChatMode
import com.dsh.remote.ui.screens.chat.ChatReplicaUiState
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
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
}
