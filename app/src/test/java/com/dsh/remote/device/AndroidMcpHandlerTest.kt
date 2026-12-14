package com.dsh.remote.device

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.Calendar

class AndroidMcpHandlerTest {

    private val json = Json { ignoreUnknownKeys = true }
    private val executedCalls = mutableListOf<Pair<String, JsonObject>>()

    private val stubExecutor = object : AndroidMcpHandler.ToolExecutor {
        override fun execute(toolName: String, arguments: JsonObject): AndroidMcpHandler.ToolCallOutput {
            executedCalls += toolName to arguments
            return AndroidMcpHandler.ToolCallOutput(
                content = listOf(AndroidMcpHandler.textBlock("""{"ok":true,"tool":"$toolName"}""")),
                isError = false,
            )
        }
    }

    @Before
    fun setUp() {
        executedCalls.clear()
        DeviceControlOverlay.resetForTest()
    }

    @After
    fun tearDown() {
        DeviceControlOverlay.resetForTest()
    }

    @Test
    fun `initialize negotiates supported protocol version and exposes tools capability`() {
        val req = """
            {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2026-07-28","capabilities":{},"clientInfo":{"name":"dsh","version":"0.3.0"}}}
        """.trimIndent()
        val reply = AndroidMcpHandler.handleHttp("POST", req, "sess-123", stubExecutor)
        assertEquals(200, reply.statusCode)
        assertEquals("sess-123", reply.extraHeaders["Mcp-Session-Id"])
        val body = json.parseToJsonElement(reply.body!!).jsonObject
        val result = body["result"]!!.jsonObject
        assertEquals("2026-07-28", result["protocolVersion"]!!.jsonPrimitive.content)
        assertNotNull(result["capabilities"]!!.jsonObject["tools"])
        assertEquals(AndroidMcpHandler.SERVER_INFO_NAME, result["serverInfo"]!!.jsonObject["name"]!!.jsonPrimitive.content)
    }

    @Test
    fun `notifications initialized returns 202 with empty body`() {
        val req = """{"jsonrpc":"2.0","method":"notifications/initialized"}"""
        val reply = AndroidMcpHandler.handleHttp("POST", req, "sess-123", stubExecutor)
        assertEquals(202, reply.statusCode)
        assertNull(reply.body)
    }

    @Test
    fun `GET returns 405 Method Not Allowed and DELETE returns 200`() {
        val getReply = AndroidMcpHandler.handleHttp("GET", "", "sess-123", stubExecutor)
        assertEquals(405, getReply.statusCode)
        assertEquals("POST, DELETE", getReply.extraHeaders["Allow"])

        val delReply = AndroidMcpHandler.handleHttp("DELETE", "", "sess-123", stubExecutor)
        assertEquals(200, delReply.statusCode)
    }

    @Test
    fun `tools list exposes all tools with valid DSH public names and schemas`() {
        val req = """{"jsonrpc":"2.0","id":2,"method":"tools/list","params":{}}"""
        val reply = AndroidMcpHandler.handleHttp("POST", req, "sess-123", stubExecutor)
        assertEquals(200, reply.statusCode)
        val tools = json.parseToJsonElement(reply.body!!)
            .jsonObject["result"]!!.jsonObject["tools"]!!.jsonArray

        assertEquals(AndroidMcpHandler.ALL_TOOL_NAMES.size, tools.size)
        val seenNames = mutableSetOf<String>()
        val nameRegex = Regex("^[A-Za-z0-9_-]{1,64}$")

        for (el in tools) {
            val t = el.jsonObject
            val rawName = t["name"]!!.jsonPrimitive.content
            assertTrue("duplicate tool name $rawName", seenNames.add(rawName))
            val publicName = "mcp__${AndroidMcpHandler.SERVER_NAME}__$rawName"
            assertTrue("invalid public tool name: $publicName", nameRegex.matches(publicName))
            assertFalse("must never expose emergency stop resume tool to AI", rawName.contains("resume"))

            val schema = t["inputSchema"]!!.jsonObject
            assertEquals("object", schema["type"]!!.jsonPrimitive.content)
            assertNotNull(schema["properties"]!!.jsonObject)
            assertEquals(false, schema["additionalProperties"]!!.jsonPrimitive.booleanOrNull)
        }
        assertEquals(AndroidMcpHandler.ALL_TOOL_NAMES, seenNames)
    }

    @Test
    fun `emergency stop blocks mutating tools while keeping read-only status allowed`() {
        DeviceControlOverlay.setEmergencyStoppedForTest(true)

        // 所有控制/写入类工具（含无障碍操控与闹钟/系统设置/文件写入/日历写入）必须全部被拦截
        for (tool in AndroidMcpHandler.MUTATING_TOOLS) {
            val req = """{"jsonrpc":"2.0","id":10,"method":"tools/call","params":{"name":"$tool","arguments":{}}}"""
            val reply = AndroidMcpHandler.handleHttp("POST", req, "sess-123", stubExecutor)
            assertEquals(200, reply.statusCode)
            val result = json.parseToJsonElement(reply.body!!).jsonObject["result"]!!.jsonObject
            assertEquals("tool $tool should be rejected during emergency stop", true, result["isError"]?.jsonPrimitive?.booleanOrNull)
            val text = result["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
            assertTrue(text.contains("user_emergency_stopped"))
        }
        assertTrue("executor must not have been invoked for blocked tools", executedCalls.isEmpty())

        // 只读状态查询依然允许，便于模型得知处于急停状态
        val statusReq = """{"jsonrpc":"2.0","id":11,"method":"tools/call","params":{"name":"device_status","arguments":{}}}"""
        val statusReply = AndroidMcpHandler.handleHttp("POST", statusReq, "sess-123", stubExecutor)
        assertEquals(200, statusReply.statusCode)
        val statusResult = json.parseToJsonElement(statusReply.body!!).jsonObject["result"]!!.jsonObject
        assertFalse(statusResult["isError"]?.jsonPrimitive?.booleanOrNull == true)
        assertEquals(1, executedCalls.size)
        assertEquals("device_status", executedCalls.first().first)
    }

    @Test
    fun `unknown tool returns JSON-RPC invalid params error`() {
        val req = """{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"non_existent","arguments":{}}}"""
        val reply = AndroidMcpHandler.handleHttp("POST", req, "sess-123", stubExecutor)
        assertEquals(200, reply.statusCode)
        val err = json.parseToJsonElement(reply.body!!).jsonObject["error"]!!.jsonObject
        assertEquals(-32602, err["code"]!!.jsonPrimitive.intOrNull)
    }

    @Test
    fun `coordinate normalization maps 0-1000 space accurately to pixels`() {
        val (px, py) = QuayAccessibilityService.resolvePoint(500f, 250f, normalized = true, screenWidth = 1080, screenHeight = 2400)
        assertEquals(540f, px, 0.01f)
        assertEquals(600f, py, 0.01f)

        val (rawX, rawY) = QuayAccessibilityService.resolvePoint(320f, 880f, normalized = false, screenWidth = 1080, screenHeight = 2400)
        assertEquals(320f, rawX, 0.01f)
        assertEquals(880f, rawY, 0.01f)

        assertEquals(500, QuayAccessibilityService.toNormalizedCoord(540, 1080))
        assertEquals(1000, QuayAccessibilityService.toNormalizedCoord(2600, 2400))
        assertEquals(0, QuayAccessibilityService.toNormalizedCoord(-10, 1080))
    }

    @Test
    fun `generated DSH Cordis overlay patch YAML conforms to dsh-mcp-client schema`() {
        val yaml = AndroidMcpHandler.buildDshMcpPatchYaml()
        assertTrue(yaml.contains("- insert:"))
        assertTrue(yaml.contains("id: mcp-android"))
        assertTrue(yaml.contains("name: '@deepseek-ai/dsh-mcp-client'"))
        assertTrue(yaml.contains("serverName: android"))
        assertTrue(yaml.contains("transport: streamable-http"))
        assertTrue(yaml.contains("QUAYBOT_DEVICE_BRIDGE_URL"))
        assertTrue(yaml.contains("QUAYBOT_DEVICE_BRIDGE_TOKEN"))
        assertTrue(yaml.contains("failOnStartupError: false"))
    }

    @Test
    fun `overlay records bounded tool history and formats compact preview cleanly`() {
        val ids = (1..8).map { i ->
            DeviceControlOverlay.recordToolStart("tap", "点击 #$i")
        }
        DeviceControlOverlay.recordToolEnd(ids.last(), DeviceControlOverlay.ToolCallState.SUCCEEDED, elapsedMs = 85L)
        val history = DeviceControlOverlay.toolHistorySnapshot()
        assertEquals(6, history.size)
        assertEquals("点击 #8", history.first().summary)
        assertEquals("完成 85ms", DeviceControlOverlay.formatToolStatusBadge(history.first()))
        assertEquals("执行中", DeviceControlOverlay.formatToolStatusBadge(history[1]))

        val preview = DeviceControlOverlay.compactPreviewText("第一行\n  第二行   回复内容", stopped = false, toolSummary = "点击 #8")
        assertEquals("第一行 第二行 回复内容", preview)

        val fallback = DeviceControlOverlay.compactPreviewText("", stopped = false, toolSummary = "截取当前屏幕")
        assertTrue(fallback.contains("截取当前屏幕"))
    }

    @Test
    fun `overlay drag position clamps strictly within visible screen bounds`() {
        val (x1, y1) = DeviceControlOverlay.clampPosition(
            x = -50,
            y = 5,
            viewWidth = 300,
            viewHeight = 120,
            screenWidth = 1080,
            screenHeight = 2400,
            edgeMargin = 16,
            topSafeMargin = 48,
            bottomSafeMargin = 40,
        )
        assertEquals(16, x1)
        assertEquals(48, y1)

        val (x2, y2) = DeviceControlOverlay.clampPosition(
            x = 950,
            y = 2350,
            viewWidth = 300,
            viewHeight = 320,
            screenWidth = 1080,
            screenHeight = 2400,
            edgeMargin = 16,
            topSafeMargin = 48,
            bottomSafeMargin = 40,
        )
        assertEquals(1080 - 300 - 16, x2)
        assertEquals(2400 - 320 - 40, y2)
    }

    @Test
    fun `overlay auto-dismiss only triggers after task completes while not stopped or expanded`() {
        // 控机中（agentRunning=true）必须常驻
        assertFalse(
            DeviceControlOverlay.shouldScheduleAutoDismiss(
                stopped = false,
                expanded = false,
                agentRunning = true,
                anyToolRunning = false,
                controlSessionActive = true,
            ),
        )
        // 工具仍在执行必须常驻
        assertFalse(
            DeviceControlOverlay.shouldScheduleAutoDismiss(
                stopped = false,
                expanded = false,
                agentRunning = false,
                anyToolRunning = true,
                controlSessionActive = true,
            ),
        )
        // 用户展开查看或已急停时不能自动消失
        assertFalse(
            DeviceControlOverlay.shouldScheduleAutoDismiss(
                stopped = false,
                expanded = true,
                agentRunning = false,
                anyToolRunning = false,
                controlSessionActive = true,
            ),
        )
        assertFalse(
            DeviceControlOverlay.shouldScheduleAutoDismiss(
                stopped = true,
                expanded = false,
                agentRunning = false,
                anyToolRunning = false,
                controlSessionActive = true,
            ),
        )
        // 任务完成、无运行中工具、未展开、未急停 → 触发 3 秒自动消失
        assertTrue(
            DeviceControlOverlay.shouldScheduleAutoDismiss(
                stopped = false,
                expanded = false,
                agentRunning = false,
                anyToolRunning = false,
                controlSessionActive = true,
            ),
        )
        assertEquals(3_000L, DeviceControlOverlay.TASK_COMPLETE_DISMISS_MS)
    }

    @Test
    fun `overlay theme resolves light dark and system modes properly`() {
        assertFalse(DeviceControlOverlay.resolveIsDark("light", systemDark = true))
        assertTrue(DeviceControlOverlay.resolveIsDark("dark", systemDark = false))
        assertTrue(DeviceControlOverlay.resolveIsDark("system", systemDark = true))
        assertFalse(DeviceControlOverlay.resolveIsDark("system", systemDark = false))
    }

    @Test
    fun `sdcard path resolver allows interior paths and blocks directory traversal`() {
        val fakeRoot = File(System.getProperty("java.io.tmpdir"), "quaybot-sdcard-test-${System.nanoTime()}").apply {
            mkdirs()
        }
        try {
            assertEquals(fakeRoot.canonicalFile, DeviceBackendTools.resolveSdcardPath(fakeRoot, ""))
            assertEquals(fakeRoot.canonicalFile, DeviceBackendTools.resolveSdcardPath(fakeRoot, "/sdcard"))
            assertEquals(
                File(fakeRoot, "Download/note.txt").canonicalFile,
                DeviceBackendTools.resolveSdcardPath(fakeRoot, "/sdcard/Download/note.txt"),
            )
            assertEquals(
                File(fakeRoot, "Documents/a.md").canonicalFile,
                DeviceBackendTools.resolveSdcardPath(fakeRoot, "/storage/emulated/0/Documents/a.md"),
            )
            // 严格拦截路径穿越
            assertNull(DeviceBackendTools.resolveSdcardPath(fakeRoot, "../etc/passwd"))
            assertNull(DeviceBackendTools.resolveSdcardPath(fakeRoot, "/sdcard/../../data/secret"))
            assertNull(DeviceBackendTools.resolveSdcardPath(fakeRoot, "Download/../../outside.txt"))
        } finally {
            fakeRoot.deleteRecursively()
        }
    }

    @Test
    fun `alarm day parser and brightness percent conversions work accurately`() {
        val days = DeviceBackendTools.parseAlarmDays(listOf("mon", "周三", "5", "sun", "mon"))
        assertEquals(
            listOf(Calendar.MONDAY, Calendar.WEDNESDAY, Calendar.FRIDAY, Calendar.SUNDAY),
            days,
        )
        assertEquals(1, DeviceBackendTools.percentToBrightness(0))
        assertEquals(128, DeviceBackendTools.percentToBrightness(50))
        assertEquals(255, DeviceBackendTools.percentToBrightness(100))
        assertEquals(0, DeviceBackendTools.brightnessToPercent(0))
        assertEquals(100, DeviceBackendTools.brightnessToPercent(255))
    }

    @Test
    fun `overlay isolates replies strictly to the phone-controlling session`() {
        // 尚未绑定控机会话时，无关会话不得写入悬浮窗
        DeviceControlOverlay.updateAgentProgress("sess-other", "无关回复", streaming = true, running = true)
        assertEquals("", DeviceControlOverlay.latestAgentReply())

        // 绑定会话 A 为控机会话
        DeviceControlOverlay.bindControllingSession("sess-A", "订闹钟")
        DeviceControlOverlay.updateAgentProgress("sess-A", "正在为你设定 21:10 闹钟", streaming = true, running = true)
        assertEquals("正在为你设定 21:10 闹钟", DeviceControlOverlay.latestAgentReply())

        // 并发会话 B 输出回复时必须完全被忽略，绝不串台
        DeviceControlOverlay.updateAgentProgress("sess-B", "这是会话 B 的写代码回复", streaming = true, running = false)
        assertEquals("正在为你设定 21:10 闹钟", DeviceControlOverlay.latestAgentReply())
        assertEquals("sess-A", DeviceControlOverlay.controllingSessionId())

        // 切换到全新控机会话 C 时自动清空旧会话 A 的残留回复
        DeviceControlOverlay.bindControllingSession("sess-C", "查天气")
        assertEquals("", DeviceControlOverlay.latestAgentReply())
        assertEquals("sess-C", DeviceControlOverlay.controllingSessionId())
    }

    @Test
    fun `emergency stop cancels only controlling session and resume sends continue prompt`() {
        val stoppedIds = mutableListOf<String?>()
        val resumedCalls = mutableListOf<Pair<String, String>>()
        DeviceControlOverlay.onEmergencyStopListener = { sid -> stoppedIds += sid }
        DeviceControlOverlay.onResumeControlListener = { sid, prompt -> resumedCalls += sid to prompt }

        DeviceControlOverlay.bindControllingSession("sess-phone", "控机任务")
        DeviceControlOverlay.triggerEmergencyStop(context = null)

        assertTrue(DeviceControlOverlay.isEmergencyStopped())
        assertEquals(listOf<String?>("sess-phone"), stoppedIds)
        assertTrue(resumedCalls.isEmpty())

        // 再次点击恢复：解除急停并自动向原控机会话发送「请继续完成未完成的操作」
        DeviceControlOverlay.resumeControl()
        assertFalse(DeviceControlOverlay.isEmergencyStopped())
        assertEquals(listOf("sess-phone" to "请继续完成未完成的操作"), resumedCalls)
    }

    @Test
    fun `edge dock detection snaps left right or stays floating`() {
        assertEquals(
            DeviceControlOverlay.EdgeDock.LEFT,
            DeviceControlOverlay.detectEdgeDock(x = 12, viewWidth = 600, screenWidth = 1080, snapThresholdPx = 48),
        )
        assertEquals(
            DeviceControlOverlay.EdgeDock.RIGHT,
            DeviceControlOverlay.detectEdgeDock(x = 460, viewWidth = 600, screenWidth = 1080, snapThresholdPx = 48),
        )
        assertEquals(
            DeviceControlOverlay.EdgeDock.NONE,
            DeviceControlOverlay.detectEdgeDock(x = 240, viewWidth = 600, screenWidth = 1080, snapThresholdPx = 48),
        )
    }

    @Test
    fun `overlay hides inside QuayBot and restores on desktop only if not dismissed`() {
        // QuayBot 前台内绝不显示
        assertFalse(
            DeviceControlOverlay.shouldOverlayBeVisible(
                appInForeground = true,
                controlSessionActive = true,
                stopped = false,
                userDismissed = false,
                hiddenForScreenshot = false,
            ),
        )
        // 退到桌面且任务未完成、未被手动关闭 → 自动恢复显示
        assertTrue(
            DeviceControlOverlay.shouldOverlayBeVisible(
                appInForeground = false,
                controlSessionActive = true,
                stopped = false,
                userDismissed = false,
                hiddenForScreenshot = false,
            ),
        )
        // 用户主动关闭后，退到桌面不再复活
        assertFalse(
            DeviceControlOverlay.shouldOverlayBeVisible(
                appInForeground = false,
                controlSessionActive = true,
                stopped = false,
                userDismissed = true,
                hiddenForScreenshot = false,
            ),
        )
    }

    @Test
    fun `screen edge rainbow glow only shows during active external phone control`() {
        assertTrue(
            ScreenEdgeGlowOverlay.shouldShow(
                appInForeground = false,
                controlSessionActive = true,
                stopped = false,
                agentRunning = true,
                anyToolRunning = false,
                hiddenForScreenshot = false,
            ),
        )
        // 在 QuayBot 内不显示流光
        assertFalse(
            ScreenEdgeGlowOverlay.shouldShow(
                appInForeground = true,
                controlSessionActive = true,
                stopped = false,
                agentRunning = true,
                anyToolRunning = true,
                hiddenForScreenshot = false,
            ),
        )
        // 急停后立即熄灭
        assertFalse(
            ScreenEdgeGlowOverlay.shouldShow(
                appInForeground = false,
                controlSessionActive = true,
                stopped = true,
                agentRunning = true,
                anyToolRunning = false,
                hiddenForScreenshot = false,
            ),
        )
        // 任务完成后立即熄灭
        assertFalse(
            ScreenEdgeGlowOverlay.shouldShow(
                appInForeground = false,
                controlSessionActive = true,
                stopped = false,
                agentRunning = false,
                anyToolRunning = false,
                hiddenForScreenshot = false,
            ),
        )
        // 截屏瞬间避让隐身
        assertFalse(
            ScreenEdgeGlowOverlay.shouldShow(
                appInForeground = false,
                controlSessionActive = true,
                stopped = false,
                agentRunning = true,
                anyToolRunning = true,
                hiddenForScreenshot = true,
            ),
        )
    }
}
