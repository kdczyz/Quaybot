package com.dsh.remote.botscreen

import android.app.Activity
import android.content.ComponentCallbacks2
import android.graphics.Bitmap
import android.widget.FrameLayout
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.Socket
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

class AndroidBotScreenTest {

    @get:Rule
    val tmpDir = TemporaryFolder()

    private val json = Json { ignoreUnknownKeys = true }

    private class FakeCompressor : Dsh1TileEncoder.TileCompressor {
        override fun encodeRect(
            pixels: IntArray,
            stride: Int,
            x: Int,
            y: Int,
            w: Int,
            h: Int,
            format: String,
            quality: Int,
        ): ByteArray = "TILE:${x},${y},${w}x${h}:$format:$quality".toByteArray(Charsets.UTF_8)
    }

    private class FakeSurface(
        override val width: Int = BotScreenConfig.DEFAULT_WIDTH,
        override val height: Int = BotScreenConfig.DEFAULT_HEIGHT,
    ) : ScreenBackendSurface {
        override var isAlive: Boolean = false
        override var isDisplayAttached: Boolean = false
        var lightPausedCount = 0
        var deepDestroyedCount = 0
        var activeUrl = "about:blank"
        var activeApp = "chrome"
        val events = CopyOnWriteArrayList<String>()
        private var listener: (() -> Unit)? = null
        val browserState = MutableStateFlow(BotBrowserUiState(botId = "fake"))

        private val controller = object : BotBrowserController {
            override val uiState: StateFlow<BotBrowserUiState> = browserState
            override fun attachToForeground(activity: Activity, container: FrameLayout) {
                browserState.value = browserState.value.copy(attachedToForeground = true)
            }
            override fun detachFromForeground(container: FrameLayout) {
                browserState.value = browserState.value.copy(attachedToForeground = false)
            }
            override fun navigate(rawInput: String) {
                activeUrl = rawInput
                browserState.value = browserState.value.copy(url = rawInput)
            }
            override fun goBack() = Unit
            override fun goForward() = Unit
            override fun reload() = Unit
            override fun stopLoading() = Unit
            override fun newTab(url: String) = Unit
            override fun switchTab(tabId: Int) = Unit
            override fun closeTab(tabId: Int) = Unit
            override fun toggleDesktopMode() {
                browserState.value = browserState.value.copy(desktopMode = !browserState.value.desktopMode)
            }
        }

        override fun asBrowserController(): BotBrowserController = controller

        override fun start(snapshot: VirtualScreenSnapshot?, initialUrl: String?) {
            isAlive = true
            isDisplayAttached = true
            activeApp = snapshot?.activeMode ?: "chrome"
            activeUrl = initialUrl ?: snapshot?.activeUrl ?: "https://example.com"
            events.add("start:$activeUrl")
        }

        override fun pauseLight() {
            isDisplayAttached = false
            lightPausedCount += 1
            events.add("pauseLight")
        }

        override fun resumeFromLight() {
            isDisplayAttached = true
            events.add("resumeFromLight")
        }

        override fun saveSnapshotAndDestroy(): VirtualScreenSnapshot {
            isAlive = false
            isDisplayAttached = false
            deepDestroyedCount += 1
            events.add("deepDestroy")
            return VirtualScreenSnapshot(
                activeMode = activeApp,
                activeUrl = activeUrl,
                title = "Saved:$activeUrl",
                tabs = listOf(activeUrl),
                savedAtMs = System.currentTimeMillis(),
            )
        }

        override fun destroyNow() {
            isAlive = false
            isDisplayAttached = false
            events.add("destroyNow")
        }

        override fun setOnFrameAvailable(listener: (() -> Unit)?) {
            this.listener = listener
        }

        override fun captureBitmap(): Bitmap? = null

        override fun estimateMemoryBytes(): Long =
            if (!isAlive) 0L else if (isDisplayAttached) 52L * 1024 * 1024 else 28L * 1024 * 1024

        override fun click(x: Int, y: Int, button: Int, doubleClick: Boolean) {
            events.add("click:$x,$y,$button,$doubleClick")
        }

        override fun mouseDown(x: Int, y: Int, button: Int) {
            events.add("mousedown:$x,$y,$button")
        }

        override fun mouseUp(x: Int, y: Int, button: Int) {
            events.add("mouseup:$x,$y,$button")
        }

        override fun move(x: Int, y: Int) {
            events.add("move:$x,$y")
        }

        override fun drag(x1: Int, y1: Int, x2: Int, y2: Int, button: Int) {
            events.add("drag:$x1,$y1->$x2,$y2")
        }

        override fun scroll(x: Int, y: Int, clicks: Int) {
            events.add("scroll:$x,$y,$clicks")
        }

        override fun typeText(text: String, pressEnter: Boolean, secret: Boolean) {
            events.add("type:$text:$pressEnter:$secret")
        }

        override fun sendKey(combo: String) {
            events.add("key:$combo")
        }

        override fun openApp(app: String, url: String?) {
            activeApp = app
            if (!url.isNullOrBlank()) activeUrl = url
            events.add("open_app:$app:${url ?: ""}")
        }

        override fun focusedWindowInfo(): JsonObject = buildJsonObject {
            put("app", activeApp)
            put("title", "Title:$activeApp")
            put("url", activeUrl)
        }

        override fun listWindowsInfo(): List<JsonObject> = listOf(focusedWindowInfo())
    }

    @Test
    fun `Dsh1TileEncoder produces valid DSH1 framing, suppresses static frames, and merges dirty spans`() {
        val encoder = Dsh1TileEncoder(tileSize = 32, fullDirtyRatio = 0.85, compressor = FakeCompressor())
        val w = 128
        val h = 64
        val frame1 = IntArray(w * h) { 0xFF112233.toInt() }

        // 1. 首帧必须是 full=true 且拆成 4 带
        val p1 = encoder.encodePixels(frame1, w, h, format = "webp")
        assertNotNull(p1)
        assertTrue(p1!!.full)
        assertEquals(4, p1.dirtyTileCount)
        assertEquals("DSH1", String(p1.dsh1Bytes, 0, 4, Charsets.US_ASCII))
        val hdrLen = ByteBuffer.wrap(p1.dsh1Bytes, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
        val hdr = json.parseToJsonElement(String(p1.dsh1Bytes, 8, hdrLen, Charsets.UTF_8)).jsonObject
        assertEquals(128, hdr["w"]!!.jsonPrimitive.int)
        assertEquals(64, hdr["h"]!!.jsonPrimitive.int)
        assertEquals("image/webp", hdr["mime"]!!.jsonPrimitive.content)
        assertEquals(4, hdr["tiles"]!!.jsonArray.size)

        // 2. 静止画面必须返回 null（零编码、零流量）
        val pStatic = encoder.encodePixels(frame1.copyOf(), w, h, format = "webp")
        assertNull(pStatic)

        // 3. 同一行相邻两个 tile 变化 → 合并成 1 个 64x32 的脏矩形
        val frame2 = frame1.copyOf()
        frame2[0] = 0xFFFFFFFF.toInt()       // tile (0,0)
        frame2[35] = 0xFFFFFFFF.toInt()      // tile (1,0)
        val p2 = encoder.encodePixels(frame2, w, h, format = "webp")
        assertNotNull(p2)
        assertFalse(p2!!.full)
        assertEquals(1, p2.dirtyTileCount)
        val hdrLen2 = ByteBuffer.wrap(p2.dsh1Bytes, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
        val hdr2 = json.parseToJsonElement(String(p2.dsh1Bytes, 8, hdrLen2, Charsets.UTF_8)).jsonObject
        val tile0 = hdr2["tiles"]!!.jsonArray[0].jsonObject
        assertEquals(0, tile0["x"]!!.jsonPrimitive.int)
        assertEquals(0, tile0["y"]!!.jsonPrimitive.int)
        assertEquals(64, tile0["w"]!!.jsonPrimitive.int)
        assertEquals(32, tile0["h"]!!.jsonPrimitive.int)

        // 4. 全屏变动（超过 85%）自动切 full=true
        val frame3 = IntArray(w * h) { 0xFF445566.toInt() }
        val p3 = encoder.encodePixels(frame3, w, h, format = "jpeg")
        assertNotNull(p3)
        assertTrue(p3!!.full)
        assertEquals("image/jpeg", p3.mime)
    }

    @Test
    fun `BotScreenLeaseLock enforces fail-closed, 423 screenshot blocking, and epoch checks`() {
        val leaseFile = File(tmpDir.newFolder("lease"), "lease.json")
        leaseFile.writeText("{corrupted-json")

        // 损坏的 lease.json 必须 fail-closed 视作 HUMAN_TAKEOVER
        val lock = BotScreenLeaseLock("bot_01", leaseFile, screenshotFailClosed = true)
        assertEquals(BotScreenLifecycleState.HUMAN_TAKEOVER, lock.state)
        assertEquals("human", lock.holder)

        // HUMAN_TAKEOVER 拒绝键鼠且拒绝截图
        assertTrue(runCatching { lock.guardAgent(screenshot = false) }.exceptionOrNull() is HumanInControlException)
        assertTrue(runCatching { lock.guardAgent(screenshot = true) }.exceptionOrNull() is HumanInControlException)

        // NEED_HUMAN 允许截图但拒绝键鼠
        lock.transition(BotScreenLifecycleState.NEED_HUMAN, nextHolder = "human", why = "captcha")
        lock.guardAgent(screenshot = true) // should not throw
        assertTrue(runCatching { lock.guardAgent(screenshot = false) }.exceptionOrNull() is HumanInControlException)

        // 交还后 epoch 递增，旧 epoch 校验抛出 StaleLeaseException
        val oldEpoch = lock.epoch
        lock.transition(BotScreenLifecycleState.AGENT_ACTIVE, nextHolder = "agent", why = "release")
        assertTrue(lock.epoch > oldEpoch)
        lock.guardAgent(screenshot = false)
        assertTrue(runCatching { lock.checkExpectedEpoch(oldEpoch.toString()) }.exceptionOrNull() is StaleLeaseException)
        lock.checkExpectedEpoch(lock.epoch.toString())
    }

    @Test
    fun `AndroidBotScreenManager enforces LRU deep-freeze, idle tiered freeze, and onTrimMemory`() {
        val now = AtomicLong(1_000_000L)
        val surfaces = mutableMapOf<String, FakeSurface>()
        val mgr = AndroidBotScreenManager(
            context = null,
            dataRoot = tmpDir.newFolder("mgr-data"),
            config = BotScreenConfig(
                lightFreezeIdleMs = 45_000L,
                deepFreezeIdleMs = 180_000L,
                maxActiveScreensOverride = 1,
                minFreeMemoryMb = 256L,
            ),
            surfaceFactory = { id, _ ->
                FakeSurface().also { surfaces[id] = it }
            },
            memoryProvider = {
                AndroidSystemMetrics.MemorySnapshot(
                    totalBytes = 8L * 1024 * 1024 * 1024,
                    availableBytes = 3L * 1024 * 1024 * 1024,
                    usedBytes = 5L * 1024 * 1024 * 1024,
                    lowMemory = false,
                    thresholdBytes = 256L * 1024 * 1024,
                )
            },
            clockMs = { now.get() },
            enableWebViewGlobalTimerControl = false,
        )

        try {
            // 启动 bot_01 并访问网页
            mgr.start("bot_01", "https://deepseek.com")
            assertEquals(BotScreenLifecycleState.AGENT_ACTIVE, mgr.get("bot_01")!!.lock.state)
            assertTrue(surfaces["bot_01"]!!.isAlive)

            // 闲置 50s → L1 轻冻（释放显存，保留 WebView）
            now.addAndGet(50_000L)
            mgr.sweepIdleScreens(now.get())
            assertEquals(BotScreenLifecycleState.FROZEN, mgr.get("bot_01")!!.lock.state)
            assertEquals(FreezeDepth.LIGHT, mgr.get("bot_01")!!.lock.freezeDepth)
            assertFalse(surfaces["bot_01"]!!.isDisplayAttached)
            assertTrue(surfaces["bot_01"]!!.isAlive)

            // 唤醒 bot_01
            mgr.thaw("bot_01")
            assertEquals(BotScreenLifecycleState.AGENT_ACTIVE, mgr.get("bot_01")!!.lock.state)
            assertTrue(surfaces["bot_01"]!!.isDisplayAttached)

            // 并发上限=1：拉起 bot_02 时，必须自动 LRU 深冻 bot_01 释放内存
            now.addAndGet(5_000L)
            mgr.start("bot_02", "https://github.com")
            assertEquals(BotScreenLifecycleState.AGENT_ACTIVE, mgr.get("bot_02")!!.lock.state)
            assertEquals(BotScreenLifecycleState.FROZEN, mgr.get("bot_01")!!.lock.state)
            assertEquals(FreezeDepth.DEEP, mgr.get("bot_01")!!.lock.freezeDepth)
            assertFalse(surfaces["bot_01"]!!.isAlive)
            assertTrue(mgr.get("bot_01")!!.snapshotFile.isFile)

            // onTrimMemory(RUNNING_LOW) 必须立刻深冻无观看者的 bot_02
            mgr.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
            assertEquals(BotScreenLifecycleState.FROZEN, mgr.get("bot_02")!!.lock.state)
            assertEquals(FreezeDepth.DEEP, mgr.get("bot_02")!!.lock.freezeDepth)
            assertFalse(surfaces["bot_02"]!!.isAlive)
        } finally {
            mgr.shutdown()
        }
    }

    @Test
    fun `foreground attached BotBrowserController prevents idle freeze and resumes freeze after detach`() {
        val now = AtomicLong(2_000_000L)
        val surfaces = mutableMapOf<String, FakeSurface>()
        val mgr = AndroidBotScreenManager(
            context = null,
            dataRoot = tmpDir.newFolder("fg-browser-data"),
            config = BotScreenConfig(
                lightFreezeIdleMs = 45_000L,
                deepFreezeIdleMs = 180_000L,
                maxActiveScreensOverride = 2,
                minFreeMemoryMb = 128L,
            ),
            surfaceFactory = { id, _ -> FakeSurface().also { surfaces[id] = it } },
            clockMs = { now.get() },
            enableWebViewGlobalTimerControl = false,
        )
        try {
            val worker = mgr.ensure("bot_fg")
            val ctrl = worker.obtainBrowserController()
            assertNotNull(ctrl)
            assertEquals(BotScreenLifecycleState.AGENT_ACTIVE, worker.lock.state)
            assertEquals(0, worker.viewerCount())

            // 模拟 QuayBot 前台挂载原生浏览器
            val fakeSurface = surfaces["bot_fg"]!!
            fakeSurface.browserState.value = fakeSurface.browserState.value.copy(attachedToForeground = true)
            assertEquals(1, worker.viewerCount())

            // 超过深冻结阈值且收到系统低内存回调，绝不能冻结正在前台操作的浏览器
            now.addAndGet(300_000L)
            mgr.sweepIdleScreens(now.get())
            mgr.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
            assertEquals(BotScreenLifecycleState.AGENT_ACTIVE, worker.lock.state)
            assertTrue(fakeSurface.isAlive)

            // 退出前台后恢复正常闲置深冻结
            fakeSurface.browserState.value = fakeSurface.browserState.value.copy(attachedToForeground = false)
            assertEquals(0, worker.viewerCount())
            mgr.sweepIdleScreens(now.get())
            assertEquals(BotScreenLifecycleState.FROZEN, worker.lock.state)
            assertEquals(FreezeDepth.DEEP, worker.lock.freezeDepth)
        } finally {
            mgr.shutdown()
        }
    }

    @Test
    fun `AndroidBotScreenServer serves BotScreen v4 REST, 423 mutex, files, and RFC6455 WebSocket`() {
        // 校验标准 RFC 6455 Sec-WebSocket-Accept 向量
        assertEquals(
            "s3pPLMBiTxaQ9kYGzzhZRbK+xOo=",
            AndroidBotScreenServer.computeWsAcceptKey("dGhlIHNhbXBsZSBub25jZQ=="),
        )

        val surfaces = mutableMapOf<String, FakeSurface>()
        val mgr = AndroidBotScreenManager(
            context = null,
            dataRoot = tmpDir.newFolder("srv-data"),
            surfaceFactory = { id, _ -> FakeSurface().also { surfaces[id] = it } },
            enableWebViewGlobalTimerControl = false,
        )
        val server = AndroidBotScreenServer(manager = mgr, adminToken = "secret-admin-tok")
        val ep = server.start()

        try {
            // 1. /healthz 免鉴权，声明 api_version=4 与 android-native
            val (hCode, hBody) = httpReq("GET", "${ep.baseUrl}/healthz")
            assertEquals(200, hCode)
            val hJson = json.parseToJsonElement(hBody).jsonObject
            assertEquals(true, hJson["ok"]!!.jsonPrimitive.boolean)
            assertEquals(4, hJson["api_version"]!!.jsonPrimitive.int)
            assertEquals("android-native", hJson["backend"]!!.jsonPrimitive.content)

            // 2. 管理面鉴权拒绝
            val (unauthCode, _) = httpReq("GET", "${ep.baseUrl}/api/screens")
            assertEquals(401, unauthCode)

            val adminHdr = mapOf("X-Admin-Token" to ep.adminToken)

            // 3. ensure + start + system config
            val (eCode, eBody) = httpReq("POST", "${ep.baseUrl}/api/screens/bot_01/ensure", headers = adminHdr)
            assertEquals(200, eCode)
            val agentTok = json.parseToJsonElement(eBody).jsonObject["agent_token"]!!.jsonPrimitive.content
            assertTrue(agentTok.isNotBlank())

            val (sCode, sBody) = httpReq(
                "POST",
                "${ep.baseUrl}/api/screens/bot_01/start",
                headers = adminHdr,
                body = """{"apps":[["chrome","https://example.org"]]}""",
            )
            assertEquals(200, sCode)
            assertEquals("AGENT_ACTIVE", json.parseToJsonElement(sBody).jsonObject["state"]!!.jsonPrimitive.content)

            val (cfgCode, cfgBody) = httpReq(
                "PUT",
                "${ep.baseUrl}/api/system/config",
                headers = adminHdr,
                body = """{"frame_rate":30,"quality_mode":"high"}""",
            )
            assertEquals(200, cfgCode)
            val cfgObj = json.parseToJsonElement(cfgBody).jsonObject["config"]!!.jsonObject
            assertEquals(30, cfgObj["frame_rate"]!!.jsonPrimitive.int)
            assertEquals("high", cfgObj["quality_mode"]!!.jsonPrimitive.content)

            // 4. Agent 操控 + 人类接管 423 互斥 + release 恢复
            val agentHdr = mapOf("X-Agent-Token" to agentTok)
            val (clickCode, _) = httpReq(
                "POST",
                "${ep.baseUrl}/api/agent/bot_01/click",
                headers = agentHdr,
                body = """{"x":100,"y":200}""",
            )
            assertEquals(200, clickCode)
            assertTrue(surfaces["bot_01"]!!.events.contains("click:100,200,1,false"))

            val (tkCode, tkBody) = httpReq("POST", "${ep.baseUrl}/api/screens/bot_01/takeover", headers = adminHdr)
            assertEquals(200, tkCode)
            val humanTok = json.parseToJsonElement(tkBody).jsonObject["token"]!!.jsonPrimitive.content

            val (lockedCode, lockedBody) = httpReq(
                "POST",
                "${ep.baseUrl}/api/agent/bot_01/click",
                headers = agentHdr,
                body = """{"x":10,"y":20}""",
            )
            assertEquals(423, lockedCode)
            assertEquals("HUMAN_TAKEOVER", json.parseToJsonElement(lockedBody).jsonObject["state"]!!.jsonPrimitive.content)

            val (relCode, _) = httpReq("POST", "${ep.baseUrl}/api/screens/bot_01/release", headers = adminHdr)
            assertEquals(200, relCode)

            // 5. 文件上传/列出/下载/删除
            val (upCode, _) = httpReq(
                "POST",
                "${ep.baseUrl}/api/screens/bot_01/files?name=note.txt",
                headers = adminHdr,
                body = "hello-android-botscreen",
                contentType = "text/plain",
            )
            assertEquals(200, upCode)
            val (dlCode, dlBody) = httpReq("GET", "${ep.baseUrl}/api/screens/bot_01/files/note.txt", headers = adminHdr)
            assertEquals(200, dlCode)
            assertEquals("hello-android-botscreen", dlBody)

            // 6. RFC 6455 WebSocket 握手 + meta 接收 + 上行比例坐标点击
            Socket("127.0.0.1", ep.port).use { sock ->
                sock.soTimeout = 4_000
                val out = sock.getOutputStream()
                val inp = sock.getInputStream()
                val req = "GET /ws/screens/bot_01/stream?token=$humanTok&bin=1&fmt=webp HTTP/1.1\r\n" +
                    "Host: 127.0.0.1:${ep.port}\r\n" +
                    "Upgrade: websocket\r\n" +
                    "Connection: Upgrade\r\n" +
                    "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n" +
                    "Sec-WebSocket-Version: 13\r\n\r\n"
                out.write(req.toByteArray(Charsets.US_ASCII))
                out.flush()

                // 读 101 响应头
                val headerBuf = ByteArrayOutputStream()
                var matched = 0
                val sep = byteArrayOf('\r'.code.toByte(), '\n'.code.toByte(), '\r'.code.toByte(), '\n'.code.toByte())
                while (matched < 4) {
                    val b = inp.read()
                    assertTrue(b >= 0)
                    headerBuf.write(b)
                    matched = if (b.toByte() == sep[matched]) matched + 1 else if (b.toByte() == sep[0]) 1 else 0
                }
                val hdrStr = headerBuf.toString("UTF-8")
                assertTrue(hdrStr.startsWith("HTTP/1.1 101"))
                assertTrue(hdrStr.contains("s3pPLMBiTxaQ9kYGzzhZRbK+xOo="))

                // 读服务端发来的首条文本 meta 帧
                val metaFrame = AndroidBotScreenServer.readWsClientFrame(inp)
                assertNotNull(metaFrame)
                assertEquals(AndroidBotScreenServer.WS_OP_TEXT, metaFrame!!.opcode)
                val metaJson = json.parseToJsonElement(String(metaFrame.payload, Charsets.UTF_8)).jsonObject
                assertEquals("meta", metaJson["type"]!!.jsonPrimitive.content)
                assertEquals(BotScreenConfig.DEFAULT_WIDTH, metaJson["w"]!!.jsonPrimitive.int)
                assertEquals(BotScreenConfig.DEFAULT_HEIGHT, metaJson["h"]!!.jsonPrimitive.int)

                // 发一条 masked 文本点击指令（比例 0.5, 0.5 → 640, 360）
                writeMaskedClientTextFrame(out, """{"kind":"click","rx":0.5,"ry":0.5,"button":1}""")
                // 发 Close 帧优雅退出
                writeMaskedClientFrame(out, AndroidBotScreenServer.WS_OP_CLOSE, ByteArray(0))
                Thread.sleep(150L)
            }
            assertTrue(surfaces["bot_01"]!!.events.contains("click:640,360,1,false"))
            // 7. 先交还步骤 6 WS 人类点击触发的接管态，再测试标准 MCP Streamable HTTP 端点 `/mcp`
            httpReq("POST", "${ep.baseUrl}/api/screens/bot_01/release", headers = adminHdr)
            val (mcpInitCode, mcpInitBody) = httpReq(
                "POST",
                "${ep.baseUrl}/mcp",
                headers = mapOf("Authorization" to "Bearer ${ep.adminToken}"),
                body = """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26"}}""",
            )
            assertEquals(200, mcpInitCode)
            val initRes = json.parseToJsonElement(mcpInitBody).jsonObject["result"]!!.jsonObject
            assertEquals("quaybot-android-browser-mcp", initRes["serverInfo"]!!.jsonObject["name"]!!.jsonPrimitive.content)

            val (mcpListCode, mcpListBody) = httpReq(
                "POST",
                "${ep.baseUrl}/mcp",
                headers = adminHdr,
                body = """{"jsonrpc":"2.0","id":2,"method":"tools/list","params":{}}""",
            )
            assertEquals(200, mcpListCode)
            val mcpTools = json.parseToJsonElement(mcpListBody).jsonObject["result"]!!.jsonObject["tools"]!!.jsonArray
            val toolNames = mcpTools.map { it.jsonObject["name"]!!.jsonPrimitive.content }.toSet()
            assertTrue(toolNames.containsAll(setOf("browser_navigate", "browser_snapshot", "browser_click", "browser_fill", "browser_extract", "browser_scroll", "browser_tabs", "browser_wait")))

            val (mcpSnapCode, mcpSnapBody) = httpReq(
                "POST",
                "${ep.baseUrl}/mcp",
                headers = adminHdr,
                body = """{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"browser_snapshot","arguments":{"bot_id":"bot_01"}}}""",
            )
            assertEquals(200, mcpSnapCode)
            assertFalse(json.parseToJsonElement(mcpSnapBody).jsonObject["result"]!!.jsonObject["isError"]?.jsonPrimitive?.boolean == true)

            // 人类接管态下，mcp__browser__* 必须被 423 互斥拦截
            httpReq("POST", "${ep.baseUrl}/api/screens/bot_01/takeover", headers = adminHdr)
            val (mcpLockCode, mcpLockBody) = httpReq(
                "POST",
                "${ep.baseUrl}/mcp",
                headers = adminHdr,
                body = """{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"browser_click","arguments":{"bot_id":"bot_01","ref":"e1"}}}""",
            )
            assertEquals(200, mcpLockCode)
            val mcpLockRes = json.parseToJsonElement(mcpLockBody).jsonObject["result"]!!.jsonObject
            assertEquals(true, mcpLockRes["isError"]!!.jsonPrimitive.boolean)
            assertTrue(mcpLockRes["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content.contains("423"))
            httpReq("POST", "${ep.baseUrl}/api/screens/bot_01/release", headers = adminHdr)

            // 8. 校验 QuayBot 自动生成的 DSH MCP overlay patch 同时包含 mcp-android 与 mcp-browser
            val patchYaml = com.dsh.remote.device.AndroidMcpHandler.buildDshMcpPatchYaml()
            assertTrue(patchYaml.contains("id: mcp-android"))
            assertTrue(patchYaml.contains("id: mcp-browser"))
            assertTrue(patchYaml.contains("serverName: browser"))
            assertTrue(patchYaml.contains("BOTSCREEN_GATEWAY"))
        } finally {
            server.stop()
        }
    }

    private fun httpReq(
        method: String,
        urlStr: String,
        headers: Map<String, String> = emptyMap(),
        body: String? = null,
        contentType: String = "application/json",
    ): Pair<Int, String> {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 5_000
            readTimeout = 5_000
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", contentType)
                outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
        }
        val code = conn.responseCode
        val stream = if (code in 200..399) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        conn.disconnect()
        return code to text
    }

    private fun writeMaskedClientTextFrame(out: java.io.OutputStream, text: String) {
        writeMaskedClientFrame(out, AndroidBotScreenServer.WS_OP_TEXT, text.toByteArray(Charsets.UTF_8))
    }

    private fun writeMaskedClientFrame(out: java.io.OutputStream, opcode: Int, payload: ByteArray) {
        val mask = byteArrayOf(0x12, 0x34, 0x56, 0x78)
        out.write(0x80 or (opcode and 0x0F))
        assertTrue(payload.size < 126)
        out.write(0x80 or payload.size)
        out.write(mask)
        val masked = ByteArray(payload.size) { i -> (payload[i].toInt() xor mask[i % 4].toInt()).toByte() }
        out.write(masked)
        out.flush()
    }
}
