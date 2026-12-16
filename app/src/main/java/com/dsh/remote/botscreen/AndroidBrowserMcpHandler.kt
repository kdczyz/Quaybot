package com.dsh.remote.botscreen

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * 标准 MCP（Model Context Protocol, Streamable HTTP / JSON-RPC 2.0）Android 内置 Chromium Bot 浏览器服务端。
 *
 * 挂载在 `AndroidBotScreenServer` 的 `/mcp` 端点（与 `AndroidMcpHandler` 同款零额外进程、零第三方依赖架构），
 * 通过 `quaybot-android-mcp.patch.yml` 自动注册进手机端本机 DSH（`serverName: "browser"`），
 * 向手机端每个 Bot 原生暴露 8 项结构化语义浏览器自动化工具（`mcp__browser__*`）：
 * - `browser_navigate`：打开网址或关键词搜索，等待页面就绪
 * - `browser_snapshot`：提取页面交互元素树（分配稳定 `e1, e2...` 引用与坐标）+ 正文摘要（省 95% 图片 Token）
 * - `browser_click`：按 `ref` / CSS 选择器 / 文本精确点击（同步触发前台脉冲动效）
 * - `browser_fill`：兼容 React/Vue 受控组件的精准清空与输入（杜绝粘贴重复）
 * - `browser_extract`：提取干净正文、链接列表或执行轻量只读 JS
 * - `browser_scroll`：按方向/像素平滑滚动
 * - `browser_tabs`：标签列表/新建/切换/关闭、后退/前进/刷新、PC/移动版 UA 切换
 * - `browser_wait`：等待指定文本或元素出现
 *
 * 所有操作均与 `screen_*` 共享同一租约锁：当人类正在手动接管（`HUMAN_TAKEOVER`）时严格返回 423 错误，
 * 确保人机永不冲突。
 */
object AndroidBrowserMcpHandler {

    const val SERVER_NAME = "browser"
    const val SERVER_INFO_NAME = "quaybot-android-browser-mcp"
    const val SERVER_INFO_VERSION = "1.0.0"
    const val DEFAULT_PROTOCOL_VERSION = "2025-03-26"

    private val SUPPORTED_PROTOCOL_VERSIONS = setOf(
        "2026-07-28",
        "2025-11-25",
        "2025-06-18",
        "2025-03-26",
        "2024-11-05",
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    val ALL_TOOL_NAMES: Set<String> = setOf(
        "browser_navigate",
        "browser_snapshot",
        "browser_click",
        "browser_fill",
        "browser_extract",
        "browser_scroll",
        "browser_tabs",
        "browser_wait",
    )

    data class HttpReply(
        val statusCode: Int,
        val body: String? = null,
        val extraHeaders: Map<String, String> = emptyMap(),
    )

    fun handleHttp(
        method: String,
        rawBody: String,
        sessionId: String,
        manager: AndroidBotScreenManager,
    ): HttpReply {
        return when (method.uppercase()) {
            "GET" -> HttpReply(
                statusCode = 405,
                body = buildJsonObject { put("error", "SSE stream not offered; use POST /mcp") }.toString(),
                extraHeaders = mapOf("Allow" to "POST, DELETE"),
            )
            "DELETE" -> HttpReply(
                statusCode = 200,
                body = buildJsonObject { put("ok", true) }.toString(),
            )
            "POST" -> handlePostJsonRpc(rawBody, sessionId, manager)
            else -> HttpReply(
                statusCode = 405,
                body = buildJsonObject { put("error", "method_not_allowed") }.toString(),
                extraHeaders = mapOf("Allow" to "POST, DELETE"),
            )
        }
    }

    private fun handlePostJsonRpc(
        rawBody: String,
        sessionId: String,
        manager: AndroidBotScreenManager,
    ): HttpReply {
        val parsed = runCatching { json.parseToJsonElement(rawBody) }.getOrNull()
            ?: return HttpReply(
                statusCode = 400,
                body = jsonRpcError(JsonNull, -32700, "Parse error: invalid JSON").toString(),
            )

        if (parsed is JsonArray) {
            val responses = mutableListOf<JsonObject>()
            for (item in parsed) {
                val obj = item as? JsonObject ?: continue
                handleSingleMessage(obj, manager)?.let { responses += it }
            }
            if (responses.isEmpty()) {
                return HttpReply(statusCode = 202, body = null, extraHeaders = mapOf("Mcp-Session-Id" to sessionId))
            }
            return HttpReply(
                statusCode = 200,
                body = JsonArray(responses).toString(),
                extraHeaders = mapOf("Mcp-Session-Id" to sessionId),
            )
        }

        val req = parsed as? JsonObject
            ?: return HttpReply(
                statusCode = 400,
                body = jsonRpcError(JsonNull, -32600, "Invalid Request: expected JSON object").toString(),
            )

        val response = handleSingleMessage(req, manager)
            ?: return HttpReply(statusCode = 202, body = null, extraHeaders = mapOf("Mcp-Session-Id" to sessionId))

        return HttpReply(
            statusCode = 200,
            body = response.toString(),
            extraHeaders = mapOf("Mcp-Session-Id" to sessionId),
        )
    }

    private fun handleSingleMessage(req: JsonObject, manager: AndroidBotScreenManager): JsonObject? {
        val id = req["id"]
        val method = req["method"]?.jsonPrimitive?.contentOrNull
        val params = runCatching { req["params"]?.jsonObject }.getOrNull() ?: JsonObject(emptyMap())

        if (id == null || id is JsonNull) return null
        if (method.isNullOrBlank()) return jsonRpcError(id, -32600, "Invalid Request: missing method")

        return when (method) {
            "initialize" -> {
                val requested = params["protocolVersion"]?.jsonPrimitive?.contentOrNull
                val negotiated = if (requested != null && requested in SUPPORTED_PROTOCOL_VERSIONS) {
                    requested
                } else {
                    DEFAULT_PROTOCOL_VERSION
                }
                jsonRpcResult(
                    id = id,
                    result = buildJsonObject {
                        put("protocolVersion", negotiated)
                        put("capabilities", buildJsonObject {
                            put("tools", buildJsonObject { put("listChanged", false) })
                        })
                        put("serverInfo", buildJsonObject {
                            put("name", SERVER_INFO_NAME)
                            put("version", SERVER_INFO_VERSION)
                        })
                        put(
                            "instructions",
                            "本工具集直连 QuayBot 手机 App 内置 Chromium 浏览器（与用户前台共享同一 WebView，免装 Chrome/Playwright）。\n" +
                                "【手机端浏览器自动化最佳实践】：\n" +
                                "1. 每次调用请传入当前 Bot 自己的 `bot_id`（避免多 Bot 共用标签）。\n" +
                                "2. 常规网页交互严格遵循「`browser_navigate` → `browser_snapshot` 获取 `eN` 引用 → `browser_click` / `browser_fill` → `browser_extract`」闭环，比反复截图盲点更准且省 90% Token。\n" +
                                "3. 仅在遇到滑块、拼图、图形验证码或视觉校验时再结合 `screen_screenshot` / `screen_click` / `screen_drag`。\n" +
                                "4. 若返回 `423 Locked`（人类正在接管浏览器），必须立即停手，等待人类交还后再重新 `browser_snapshot` 观察页面。",
                        )
                    },
                )
            }
            "ping" -> jsonRpcResult(id, buildJsonObject {})
            "tools/list" -> jsonRpcResult(
                id = id,
                result = buildJsonObject {
                    put("tools", JsonArray(toolDefinitions()))
                },
            )
            "tools/call" -> {
                val toolName = params["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (toolName.isEmpty()) return jsonRpcError(id, -32602, "Invalid params: missing tool name")
                if (toolName !in ALL_TOOL_NAMES) return jsonRpcError(id, -32602, "Unknown tool: $toolName")
                val args = runCatching { params["arguments"]?.jsonObject }.getOrNull() ?: JsonObject(emptyMap())
                val (text, isError) = executeTool(toolName, args, manager)
                jsonRpcResult(
                    id = id,
                    result = buildJsonObject {
                        put("content", buildJsonArray {
                            add(buildJsonObject {
                                put("type", "text")
                                put("text", text)
                            })
                        })
                        if (isError) put("isError", true)
                    },
                )
            }
            else -> jsonRpcError(id, -32601, "Method not found: $method")
        }
    }

    private fun resolveBotId(args: JsonObject, manager: AndroidBotScreenManager): String? {
        val explicit = args["bot_id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (explicit.isNotEmpty()) return explicit
        val existing = manager.listScreensJson()["screens"] as? JsonArray
        if (existing != null && existing.size == 1) {
            return existing[0].jsonObject["bot_id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        }
        return null
    }

    private fun executeTool(
        toolName: String,
        args: JsonObject,
        manager: AndroidBotScreenManager,
    ): Pair<String, Boolean> {
        val botId = resolveBotId(args, manager)
            ?: return ("ERROR: 缺少参数 `bot_id`（请在参数中传入当前 Bot 的 ID，可从系统提示词的工作上下文或 Bootstrap Anchors 获取）。" to true)

        return try {
            val worker = manager.ensure(botId)
            val resultJson: JsonObject = when (toolName) {
                "browser_navigate" -> {
                    val url = args["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                    if (url.isEmpty()) return ("ERROR: `url` 不能为空。" to true)
                    val waitMs = args["wait_ms"]?.jsonPrimitive?.longOrNull?.coerceIn(0L, 15_000L) ?: 1_500L
                    worker.runSemanticBrowserOp(mutating = true) { surface ->
                        surface.openApp("chrome", url)
                        if (waitMs > 0L) {
                            Thread.sleep(minOf(waitMs, 1_200L))
                            surface.browserWaitFor(timeoutMs = maxOf(500L, waitMs))
                        }
                        surface.browserSnapshot(maxElements = 40, maxTextChars = 1_500)
                    }
                }
                "browser_snapshot" -> {
                    val maxEl = args["max_elements"]?.jsonPrimitive?.intOrNull ?: 60
                    val maxTxt = args["max_text_chars"]?.jsonPrimitive?.intOrNull ?: 2_400
                    worker.runSemanticBrowserOp(mutating = false) { surface ->
                        surface.browserSnapshot(maxElements = maxEl, maxTextChars = maxTxt)
                    }
                }
                "browser_click" -> {
                    val ref = args["ref"]?.jsonPrimitive?.contentOrNull
                    val selector = args["selector"]?.jsonPrimitive?.contentOrNull
                    val text = args["text"]?.jsonPrimitive?.contentOrNull
                    if (ref.isNullOrBlank() && selector.isNullOrBlank() && text.isNullOrBlank()) {
                        return ("ERROR: 请至少提供 `ref`、`selector` 或 `text` 之一。" to true)
                    }
                    worker.runSemanticBrowserOp(mutating = true) { surface ->
                        surface.browserClickElement(ref = ref, selector = selector, text = text)
                    }
                }
                "browser_fill" -> {
                    val ref = args["ref"]?.jsonPrimitive?.contentOrNull
                    val selector = args["selector"]?.jsonPrimitive?.contentOrNull
                    val value = args["value"]?.jsonPrimitive?.contentOrNull ?: ""
                    val clear = args["clear"]?.jsonPrimitive?.booleanOrNull ?: true
                    val pressEnter = args["press_enter"]?.jsonPrimitive?.booleanOrNull ?: false
                    worker.runSemanticBrowserOp(mutating = true) { surface ->
                        surface.browserFillElement(
                            ref = ref,
                            selector = selector,
                            value = value,
                            clear = clear,
                            pressEnter = pressEnter,
                        )
                    }
                }
                "browser_extract" -> {
                    val mode = args["mode"]?.jsonPrimitive?.contentOrNull ?: "text"
                    val selector = args["selector"]?.jsonPrimitive?.contentOrNull
                    val script = args["script"]?.jsonPrimitive?.contentOrNull
                    val maxChars = args["max_chars"]?.jsonPrimitive?.intOrNull ?: 6_000
                    worker.runSemanticBrowserOp(mutating = false) { surface ->
                        surface.browserExtract(mode = mode, selector = selector, script = script, maxChars = maxChars)
                    }
                }
                "browser_scroll" -> {
                    val dir = args["direction"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase() ?: "down"
                    val pixels = args["pixels"]?.jsonPrimitive?.intOrNull ?: 600
                    worker.runSemanticBrowserOp(mutating = true) { surface ->
                        when (dir) {
                            "up" -> surface.scroll(surface.width / 2, surface.height / 2, -(pixels / 120).coerceAtLeast(1))
                            "top" -> surface.browserExtract("eval", script = "window.scrollTo(0, 0); return 'top';")
                            "bottom" -> surface.browserExtract("eval", script = "window.scrollTo(0, document.documentElement.scrollHeight); return 'bottom';")
                            else -> surface.scroll(surface.width / 2, surface.height / 2, (pixels / 120).coerceAtLeast(1))
                        }
                        surface.browserSnapshot(maxElements = 40, maxTextChars = 1_200)
                    }
                }
                "browser_tabs" -> {
                    val action = args["action"]?.jsonPrimitive?.contentOrNull ?: "list"
                    val url = args["url"]?.jsonPrimitive?.contentOrNull
                    val tabId = args["tab_id"]?.jsonPrimitive?.intOrNull
                    val isMutating = action.lowercase() != "list"
                    worker.runSemanticBrowserOp(mutating = isMutating) { surface ->
                        surface.browserTabControl(action = action, url = url, tabId = tabId)
                    }
                }
                "browser_wait" -> {
                    val text = args["text"]?.jsonPrimitive?.contentOrNull
                    val selector = args["selector"]?.jsonPrimitive?.contentOrNull
                    val timeoutMs = args["timeout_ms"]?.jsonPrimitive?.longOrNull ?: 8_000L
                    worker.runSemanticBrowserOp(mutating = false) { surface ->
                        surface.browserWaitFor(text = text, selector = selector, timeoutMs = timeoutMs)
                    }
                }
                else -> buildJsonObject { put("ok", false); put("error", "unknown_tool:$toolName") }
            }
            val isErr = resultJson["ok"]?.jsonPrimitive?.booleanOrNull == false
            resultJson.toString() to isErr
        } catch (e: HumanInControlException) {
            "ERROR: 423 Locked (${e.state.name}) — 人类正在手动接管内置浏览器，请立即停止所有浏览器操作，等待用户点击「交还」后再继续。" to true
        } catch (e: MemoryBlockedException) {
            "ERROR: 503 手机可用内存不足（剩余 ${e.availableMb}MB < ${e.minFreeMb}MB），暂时无法唤醒浏览器，请稍后重试。" to true
        } catch (e: Exception) {
            "ERROR: ${e.message ?: e.javaClass.simpleName}" to true
        }
    }

    private fun toolDefinitions(): List<JsonObject> = listOf(
        toolDef(
            name = "browser_navigate",
            description = "在指定 Bot 的 Android 内置 Chromium 浏览器中打开网址或直接搜索关键词，等待页面加载并返回精简 DOM 交互元素快照。",
            properties = mapOf(
                "bot_id" to prop("string", "当前 Bot 的 ID（必须传本 Bot 自己的 ID）。"),
                "url" to prop("string", "目标网址（支持自动补全 https://）或搜索关键词。"),
                "wait_ms" to prop("integer", "导航后等待页面就绪毫秒数（默认 1500，上限 15000）。"),
            ),
            required = listOf("bot_id", "url"),
        ),
        toolDef(
            name = "browser_snapshot",
            description = "获取当前网页的结构化交互元素树（为每个按钮/链接/输入框分配稳定引用 ref=e1,e2... 及坐标）与正文摘要。常规网页交互首选此工具，比截图更精准且节省 90% Token。",
            properties = mapOf(
                "bot_id" to prop("string", "当前 Bot 的 ID。"),
                "max_elements" to prop("integer", "最多返回的交互元素数量（默认 60，上限 150）。"),
                "max_text_chars" to prop("integer", "页面正文摘要最大字符数（默认 2400）。"),
            ),
            required = listOf("bot_id"),
        ),
        toolDef(
            name = "browser_click",
            description = "按元素引用 ref（如 e5）、CSS 选择器或按钮文案精确点击页面元素，自动滚动到可视区域并在前台渲染点击脉冲。",
            properties = mapOf(
                "bot_id" to prop("string", "当前 Bot 的 ID。"),
                "ref" to prop("string", "来自 browser_snapshot 的元素引用，如 e3（最推荐）。"),
                "selector" to prop("string", "备选 CSS 选择器，如 button[type=submit]。"),
                "text" to prop("string", "备选按按钮/链接可见文案匹配点击。"),
            ),
            required = listOf("bot_id"),
        ),
        toolDef(
            name = "browser_fill",
            description = "精准清空并填写输入框（原生兼容 React/Vue 受控组件，绝不产生粘贴重复）。禁止用于输入密码（密码必须走 vault_fill）。",
            properties = mapOf(
                "bot_id" to prop("string", "当前 Bot 的 ID。"),
                "ref" to prop("string", "来自 browser_snapshot 的输入框引用，如 e2。"),
                "selector" to prop("string", "备选 CSS 选择器。"),
                "value" to prop("string", "要填入的文本内容。"),
                "clear" to prop("boolean", "填写前是否清空原内容（默认 true）。"),
                "press_enter" to prop("boolean", "填写后是否自动按回车提交表单（默认 false）。"),
            ),
            required = listOf("bot_id", "value"),
        ),
        toolDef(
            name = "browser_extract",
            description = "提取当前网页的干净正文（mode=text）、链接列表（mode=links）或执行只读 DOM JS 抽取（mode=eval）。",
            properties = mapOf(
                "bot_id" to prop("string", "当前 Bot 的 ID。"),
                "mode" to prop("string", "提取模式：text（默认）| links | eval。"),
                "selector" to prop("string", "可选 CSS 容器选择器，缩小提取范围。"),
                "script" to prop("string", "当 mode=eval 时执行的 JS 函数体（需 return 结果）。"),
                "max_chars" to prop("integer", "返回最大字符数（默认 6000）。"),
            ),
            required = listOf("bot_id"),
        ),
        toolDef(
            name = "browser_scroll",
            description = "滚动内置浏览器页面（down / up / top / bottom）并返回滚动后的页面快照。",
            properties = mapOf(
                "bot_id" to prop("string", "当前 Bot 的 ID。"),
                "direction" to prop("string", "滚动方向：down（默认）| up | top | bottom。"),
                "pixels" to prop("integer", "滚动像素距离（默认 600）。"),
            ),
            required = listOf("bot_id"),
        ),
        toolDef(
            name = "browser_tabs",
            description = "管理内置浏览器的多标签与导航：list / new / switch / close / back / forward / reload / toggle_desktop。",
            properties = mapOf(
                "bot_id" to prop("string", "当前 Bot 的 ID。"),
                "action" to prop("string", "动作：list | new | switch | close | back | forward | reload | toggle_desktop。"),
                "url" to prop("string", "当 action=new 时可选初始 URL。"),
                "tab_id" to prop("integer", "当 action=switch 或 close 时的整数 tab_id。"),
            ),
            required = listOf("bot_id", "action"),
        ),
        toolDef(
            name = "browser_wait",
            description = "等待页面出现指定文本或 CSS 选择器（取代盲目 sleep），超时自动返回当前页面状态。",
            properties = mapOf(
                "bot_id" to prop("string", "当前 Bot 的 ID。"),
                "text" to prop("string", "等待页面正文出现的文本子串（不区分大小写）。"),
                "selector" to prop("string", "等待出现的 CSS 选择器。"),
                "timeout_ms" to prop("integer", "最长等待毫秒数（默认 8000，上限 25000）。"),
            ),
            required = listOf("bot_id"),
        ),
    )

    private fun prop(type: String, description: String): JsonObject = buildJsonObject {
        put("type", type)
        put("description", description)
    }

    private fun toolDef(
        name: String,
        description: String,
        properties: Map<String, JsonObject>,
        required: List<String>,
    ): JsonObject = buildJsonObject {
        put("name", name)
        put("description", description)
        put("inputSchema", buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                properties.forEach { (k, v) -> put(k, v) }
            })
            if (required.isNotEmpty()) {
                put("required", buildJsonArray { required.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } })
            }
        })
    }

    private fun jsonRpcResult(id: JsonElement, result: JsonObject): JsonObject = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        put("result", result)
    }

    private fun jsonRpcError(id: JsonElement, code: Int, message: String): JsonObject = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        put("error", buildJsonObject {
            put("code", code)
            put("message", message)
        })
    }
}
