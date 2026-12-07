package com.dsh.remote.gateway

import com.dsh.remote.net.DshRpc
import com.dsh.remote.net.MemoryCookieJar
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * 隧道抖动防重发、底部积压清除、本地先行（Optimistic UI）与核心功能（新建/归档/删除/停止/插话/BOT管理）冒烟回归测试。
 */
class TunnelJitterAndSmokeTest {

    private class MockGatewayServer(
        private val handler: (method: String, path: String, body: String) -> Triple<Int, Map<String, String>, String>,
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
                                if (idx > 0) headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                            }
                            val contentLen = headers["content-length"]?.toIntOrNull() ?: 0
                            val bodyBytes = ByteArray(contentLen)
                            var read = 0
                            while (read < contentLen) {
                                val n = input.read(bodyBytes, read, contentLen - read)
                                if (n <= 0) break
                                read += n
                            }
                            val (code, respHdrs, respBody) = handler(method, uri.path.orEmpty(), bodyBytes.toString(Charsets.UTF_8))
                            val bytes = respBody.toByteArray(Charsets.UTF_8)
                            val out = s.getOutputStream()
                            val sb = StringBuilder()
                            sb.append("HTTP/1.1 ").append(code).append(" OK\r\n")
                            sb.append("Content-Length: ").append(bytes.size).append("\r\n")
                            sb.append("Connection: close\r\n")
                            respHdrs.forEach { (k, v) -> sb.append(k).append(": ").append(v).append("\r\n") }
                            sb.append("\r\n")
                            out.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
                            out.write(bytes)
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

    private fun newRpc(port: Int, onRecover: (suspend () -> Boolean)? = null): DshRpc = DshRpc(
        cookieProvider = { "dsh-auth-test=ok" },
        hostHeaderProvider = { "127.0.0.1:$port" },
        localPort = port,
        cookieJar = MemoryCookieJar(),
        baseUrl = "http://127.0.0.1:$port",
        onRecoverLink = onRecover,
    )

    private fun newLiveWithRpc(rpc: DshRpc, port: Int): LiveSession {
        val live = LiveSession(
            entryId = "smoke-entry",
            localPort = port,
            hostHeader = "127.0.0.1:$port",
            cookieJar = MemoryCookieJar(),
            tunnel = null,
            baseUrl = "http://127.0.0.1:$port",
        )
        live.rpc = rpc
        return live
    }

    private fun rpcOk(valueJson: String): String =
        """{"type":"server-response","rpcId":"r1","result":{"ok":true,"value":$valueJson}}"""

    private fun rpcErr(code: String, message: String): String =
        """{"type":"server-response","rpcId":"r1","result":{"ok":false,"error":{"code":"$code","message":"$message"}}}"""

    // ------------------------------------------------------------------ 1. 隧道抖动防重复发送

    @Test
    fun `bot dispatch and saveBot never auto-retry on 502 tunnel jitter`() = runBlocking {
        val hits = AtomicInteger(0)
        val recoverHits = AtomicInteger(0)
        MockGatewayServer { _, path, _ ->
            if (path == "/botmode/api/command") {
                hits.incrementAndGet()
                Triple(502, mapOf("Content-Type" to "text/plain"), "bad gateway")
            } else {
                Triple(404, emptyMap(), "")
            }
        }.use { srv ->
            val rpc = newRpc(srv.port, onRecover = {
                recoverHits.incrementAndGet()
                true
            })
            val client = BotModeClient(rpc)

            val r1 = client.dispatchBot("bot_1", "不要重复发")
            assertTrue(r1.isFailure)
            assertEquals("dispatchBot 遇 502 绝不能静默重发第二次", 1, hits.get())

            val r2 = client.saveBot(draft = BotModeModels.BotDraft(name = "唯一机器人"))
            assertTrue(r2.isFailure)
            assertEquals("saveBot 遇 502 绝不能静默重发创建两个 BOT", 2, hits.get())

            val r3 = client.sendRoom("room_1", "群聊不要双发")
            assertTrue(r3.isFailure)
            assertEquals("sendRoom 遇 502 绝不能静默重发第二次", 3, hits.get())
            assertEquals("非幂等命令不应触发传输层自动重试恢复", 0, recoverHits.get())
        }
    }

    // ------------------------------------------------------------------ 2. 底部积压清除（BOT 乐观气泡 / 卡片 / 失败红条）

    @Test
    fun `bot optimistic bubble without requestId matches delivered user row carrying server rpcId`() {
        val deliveredFromServer = ChatTranscript.ChatItem(
            kind = ChatTranscript.Kind.User,
            seq = 12,
            key = "u:bot-dispatch-999",
            text = "帮我查下日志",
            images = 0,
            files = 0,
            time = 50_000L,
            rpcId = "bot-dispatch-999",
        )
        assertTrue(
            "BOT 乐观气泡（无 requestId）遇到带服务端 rpcId 的真实行必须成功配对，防止积压底部",
            LiveSession.isMatchingDeliveredUser(
                item = deliveredFromServer,
                text = "帮我查下日志",
                images = 0,
                files = 0,
                sentAtMillis = 49_500L,
                requestId = "",
            ),
        )
        // 保护：带不同非空 requestId 的两条相同文案依然绝不互配
        assertFalse(
            LiveSession.isMatchingDeliveredUser(
                item = deliveredFromServer,
                text = "帮我查下日志",
                images = 0,
                files = 0,
                sentAtMillis = 49_500L,
                requestId = "req-another",
            ),
        )
    }

    @Test
    fun `bot optimistic bubble matches real user message wrapped with memory scene-navigation prefix`() = runBlocking {
        MockGatewayServer { _, _, _ -> Triple(200, emptyMap(), "") }.use { srv ->
            val live = newLiveWithRpc(newRpc(srv.port), srv.port)
            // 先种入上一轮真实消息（seq=25），记录 seq 基线
            live.transcript.applyEvent(
                ChatTranscript.Event(
                    seq = 25,
                    type = "user/message",
                    time = 10_000L,
                    data = buildJsonObject {
                        put("source", buildJsonObject { put("kind", "user") })
                        put("blocks", kotlinx.serialization.json.buildJsonArray {
                            add(buildJsonObject { put("type", "text"); put("text", "hello") })
                        })
                    },
                ),
            )
            // 复现 cs bot 现场：本地发纯文本「你是什么」
            live.showBotOptimistic("你是什么", 0, 0)
            assertEquals(2, live.mergedItems().count { it.kind == ChatTranscript.Kind.User })

            // 服务端 Memory Hub prefetch 注入 <scene-navigation> 后回灌（无 rpcId，且故意模拟手机/宿主机时钟偏差 2 分钟）
            val injectedPayload = "<scene-navigation>\nAvailable scenes:\n- Scene: cookie-export\n- Scene: bot-bootstrap\n</scene-navigation>\n\n你是什么"
            live.transcript.applyEvent(
                ChatTranscript.Event(
                    seq = 30,
                    type = "user/message",
                    time = System.currentTimeMillis() - 120_000L,
                    data = buildJsonObject {
                        put("source", buildJsonObject { put("kind", "user") })
                        put("blocks", kotlinx.serialization.json.buildJsonArray {
                            add(buildJsonObject { put("type", "text"); put("text", injectedPayload) })
                        })
                    },
                ),
            )
            // mergedItems 必须立刻隐藏乐观副本：除了 seq=25 的 hello 和 seq=30 的真实行外，底部绝不能再堆积第二条「你是什么」
            val userItems = live.mergedItems().filter { it.kind == ChatTranscript.Kind.User }
            assertEquals("注入 <scene-navigation> 后仍必须精准消重，不能在底部堆出第二条用户气泡", 2, userItems.size)
            assertTrue(userItems.none { it.optimistic })
        }
    }

    @Test
    fun `filterBottomActionableCards strips settled history cards and locally dismissed cards`() {
        val settled = DshCards.Card(callId = "c-old", kind = DshCards.Kind.QUESTION, title = "旧问题", settled = true)
        val pendingA = DshCards.Card(callId = "c-a", kind = DshCards.Kind.QUESTION, title = "待回答", settled = false)
        val pendingB = DshCards.Card(callId = "c-b", kind = DshCards.Kind.ACTION_CARD, title = "待审批", settled = false)

        val shown = filterBottomActionableCards(
            cards = listOf(settled, pendingA, pendingB),
            dismissedCallIds = setOf("c-a"),
        )
        assertEquals(listOf("c-b"), shown.map { it.callId })
    }

    @Test
    fun `failed notice can be dismissed manually and cleared cleanly`() = runBlocking {
        MockGatewayServer { _, _, _ -> Triple(200, emptyMap(), "") }.use { srv ->
            val live = newLiveWithRpc(newRpc(srv.port), srv.port)
            live.notifySendFailed("原文内容", emptyList(), "隧道超时", requestId = "req-f1")
            val failedItem = live.mergedItems().firstOrNull { it.sendFailed }
            assertTrue(failedItem != null)

            val restored = live.dismissFailedNotice(failedItem!!.localKey)
            assertEquals("原文内容", restored)
            assertTrue(live.mergedItems().none { it.sendFailed })

            // 再次挂入并按批量清理撤下
            live.notifySendFailed("第二条失败", emptyList(), "502", requestId = "req-f2")
            assertEquals(1, live.mergedItems().count { it.sendFailed })
            live.clearFailedNotices()
            assertTrue(live.mergedItems().none { it.sendFailed })
        }
    }

    // ------------------------------------------------------------------ 3. 队列 / 工作区 / BOT 抑制纯函数回归

    @Test
    fun `applyQueueOverlay supports optimistic remove steer and edit`() {
        val q1 = LiveSession.QueuedMessageItem(id = "q1", text = "第一条", placement = "queued", requestId = "r1")
        val q2 = LiveSession.QueuedMessageItem(id = "q2", text = "第二条", placement = "queued", requestId = "r2")
        val q3 = LiveSession.QueuedMessageItem(id = "q3", text = "第三条", placement = "queued", requestId = "r3")

        val merged = applyQueueOverlay(
            items = listOf(q1, q2, q3),
            removedIds = setOf("q1"),
            steeredIds = setOf("q2"),
            editedTexts = mapOf("q3" to "修改后第三条"),
        )
        assertEquals(2, merged.size)
        assertEquals("q2", merged[0].id)
        assertEquals("steering", merged[0].placement)
        assertEquals("q3", merged[1].id)
        assertEquals("修改后第三条", merged[1].text)
    }

    @Test
    fun `workspace and bot suppression overlays resist stale snapshots`() {
        val wsHost = LiveSession.WorkspaceState(
            workspaces = listOf(
                LiveSession.WorkspaceFolder("w1", "旧名", "/a", listOf("s1")),
                LiveSession.WorkspaceFolder("w2", "待删", "/b", emptyList()),
            ),
        )
        val wsMerged = mergeWorkspaceOverlay(
            host = wsHost,
            pinned = mapOf("s1" to true),
            archived = mapOf("s2" to true),
            renamedWorkspaces = mapOf("w1" to "新工作区名"),
            deletedWorkspaceIds = setOf("w2"),
        )
        assertEquals(listOf("w1"), wsMerged.workspaces.map { it.workspaceId })
        assertEquals("新工作区名", wsMerged.workspaces[0].title)
        assertEquals(listOf("s1"), wsMerged.pinnedIds)
        assertEquals(setOf("s2"), wsMerged.archivedIds)

        val bots = listOf(
            BotModeModels.BotInfo(id = "b1", name = "一号", running = true, queued = 2, sessionId = "sess-1"),
            BotModeModels.BotInfo(id = "b2", name = "二号", running = false, sessionId = "sess-2"),
        )
        val filteredBots = filterBotSuppression(
            bots = bots,
            deletedIds = setOf("b2"),
            stoppedIds = setOf("b1"),
            clearedChatBotIds = setOf("b1"),
            editedBots = mapOf("b1" to BotModeModels.BotDraft(name = "一号改名", role = "新角色")),
        )
        assertEquals(1, filteredBots.size)
        assertEquals("一号改名", filteredBots[0].name)
        assertEquals("新角色", filteredBots[0].role)
        assertFalse(filteredBots[0].running)
        assertEquals(0, filteredBots[0].queued)
        assertEquals("", filteredBots[0].sessionId)

        val rooms = listOf(
            BotModeModels.BotRoomInfo(id = "r1", name = "群1", status = "running", running = true, currentSpeakerId = "b1"),
            BotModeModels.BotRoomInfo(id = "r2", name = "群2", status = "idle"),
        )
        val filteredRooms = filterRoomSuppression(
            rooms = rooms,
            deletedIds = setOf("r2"),
            statusOverrides = mapOf("r1" to "stopped"),
        )
        assertEquals(1, filteredRooms.size)
        assertEquals("stopped", filteredRooms[0].status)
        assertFalse(filteredRooms[0].running)
        assertEquals("", filteredRooms[0].currentSpeakerId)

        val routines = listOf(
            BotModeModels.BotRoutine(id = "rt1", botId = "b1", name = "日报", cron = "0 9 * * *", prompt = "写日报", enabled = true),
            BotModeModels.BotRoutine(id = "rt2", botId = "b1", name = "巡检", cron = "0 18 * * *", prompt = "做巡检", enabled = false),
        )
        val filteredRoutines = filterRoutineSuppression(
            routines = routines,
            deletedIds = setOf("rt2"),
            enabledOverrides = mapOf("rt1" to false),
        )
        assertEquals(1, filteredRoutines.size)
        assertFalse(filteredRoutines[0].enabled)
    }

    // ------------------------------------------------------------------ 4. 慢网/延迟网关下的本地先行与失败回滚冒烟

    @Test
    fun `archive pin workspace delete update locally before slow RPC returns and rollback on failure`() = runBlocking {
        val shouldFail = java.util.concurrent.atomic.AtomicBoolean(false)
        MockGatewayServer { _, path, _ ->
            Thread.sleep(250)
            if (shouldFail.get()) {
                Triple(200, mapOf("Content-Type" to "application/json"), rpcErr("gateway/timeout", "simulated jitter"))
            } else {
                val payload = when (path) {
                    "/api/workspace/archiveSession" -> rpcOk("""{"archivedSessionIds":["s1"]}""")
                    "/api/workspace/unarchiveSession" -> rpcOk("""{"archivedSessionIds":[]}""")
                    "/api/workspace/pinSession" -> rpcOk("""{"pinnedSessionIds":["s1"]}""")
                    "/api/workspace/unpinSession" -> rpcOk("""{"pinnedSessionIds":[]}""")
                    "/api/workspace/delete" -> rpcOk("""{}""")
                    "/api/session/cancel" -> rpcOk("""{}""")
                    else -> rpcOk("""{}""")
                }
                Triple(200, mapOf("Content-Type" to "application/json"), payload)
            }
        }.use { srv ->
            val live = newLiveWithRpc(newRpc(srv.port), srv.port)

            // 1. 归档在 RPC 返回前即已本地生效
            val archJob = async { live.archiveSession("s1") }
            delay(40)
            assertTrue("归档必须在慢网 RPC 返回前就先更新本地状态", "s1" in live.workspaceState.value.archivedIds)
            assertTrue(archJob.await() is LiveSession.ActionResult.Ok)
            assertTrue("s1" in live.workspaceState.value.archivedIds)

            // 2. 取消归档失败时精准回滚
            shouldFail.set(true)
            val unarchJob = async { live.unarchiveSession("s1") }
            delay(40)
            assertFalse("取消归档在 RPC 返回前应先从本地移除", "s1" in live.workspaceState.value.archivedIds)
            assertTrue(unarchJob.await() is LiveSession.ActionResult.Fail)
            assertTrue("取消归档 RPC 失败后必须精准回滚", "s1" in live.workspaceState.value.archivedIds)

            // 3. 置顶在 RPC 返回前生效，成功后保持
            shouldFail.set(false)
            val pinJob = async { live.pinSession("s1", true) }
            delay(40)
            assertTrue("s1" in live.workspaceState.value.pinnedIds)
            assertTrue(pinJob.await() is LiveSession.ActionResult.Ok)
            assertTrue("s1" in live.workspaceState.value.pinnedIds)

            // 4. resetToEmptySession 立即清屏（用于 BOT 归档/删除聊天或删除最后一个 BOT）
            live.showBotOptimistic("旧消息", 0, 0)
            assertTrue(live.mergedItems().isNotEmpty())
            live.resetToEmptySession()
            assertEquals("", live.sessionId)
            assertTrue(live.mergedItems().isEmpty())
            assertTrue(live.cardsFlow.value.isEmpty())
            assertTrue(live.approvalsFlow.value.isEmpty())
            assertFalse(live.runningFlow.value)
        }
    }

    @Test
    fun `bot mode full smoke flow create archiveChat deleteChat stopBot deleteBot`() = runBlocking {
        val commandsSeen = mutableListOf<String>()
        var botExists = false
        var botSession = "sess-init"
        var botRunning = true
        val json = Json { ignoreUnknownKeys = true }

        fun stateJson(): String {
            val botsArr = if (botExists) {
                """[{"id":"bot_smoke","name":"冒烟机器人","role":"tester","color":"#4d6bfe","sectionId":"general","sessionId":"$botSession","running":$botRunning}]"""
            } else "[]"
            return """{"ok":true,"state":{"version":1,"sections":[{"id":"general","name":"General","nameZh":"常规","order":0}],"bots":$botsArr,"rooms":[],"screens":{},"screenGateway":{"available":false},"routines":[],"approvals":[],"questions":[],"screenHelps":[]},"result":{"botId":"bot_smoke","bot":{"id":"bot_smoke","name":"冒烟机器人","sessionId":"$botSession"}}}"""
        }

        MockGatewayServer { _, path, body ->
            if (path == "/botmode/api/command") {
                val obj = json.parseToJsonElement(body).jsonObject
                val type = obj["type"]?.jsonPrimitive?.content.orEmpty()
                commandsSeen += type
                when (type) {
                    "bot.save" -> { botExists = true; botSession = "sess-init"; botRunning = true }
                    "chat.archive", "chat.delete" -> { botSession = ""; botRunning = false }
                    "bot.stop" -> { botRunning = false }
                    "bot.delete" -> { botExists = false }
                }
                Triple(200, mapOf("Content-Type" to "application/json"), stateJson())
            } else {
                Triple(404, emptyMap(), "")
            }
        }.use { srv ->
            val client = BotModeClient(newRpc(srv.port))

            val created = client.saveBot(draft = BotModeModels.BotDraft(name = "冒烟机器人", role = "tester")).getOrThrow()
            assertEquals("bot_smoke", created.bot?.id)
            assertEquals(1, created.state.visibleBots.size)

            val archived = client.archiveChat("bot_smoke").getOrThrow()
            assertEquals("", archived.state.visibleBots.first().sessionId)

            val deletedChat = client.deleteChat("bot_smoke").getOrThrow()
            assertEquals("", deletedChat.state.visibleBots.first().sessionId)

            val stopped = client.stopBot("bot_smoke").getOrThrow()
            assertFalse(stopped.state.visibleBots.first().running)

            val deletedBot = client.deleteBot("bot_smoke").getOrThrow()
            assertTrue(deletedBot.state.visibleBots.isEmpty())

            assertEquals(
                listOf("bot.save", "chat.archive", "chat.delete", "bot.stop", "bot.delete"),
                commandsSeen,
            )
        }
    }
}
