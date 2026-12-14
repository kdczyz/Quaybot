package com.dsh.remote.device

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt

/**
 * QuayBot 无障碍控制服务（非 Root 操控手机的核心引擎）。
 *
 * 严格遵循系统授权边界：仅在用户于系统「无障碍」页面手动开启本服务后生效，
 * 通过本机回环 [LocalDeviceBridge] 与标准 MCP 服务向本机 DSH 提供：
 * - 读取当前前台窗口控件树（含像素坐标与 0–1000 归一化坐标）；
 * - Android 11+ 无障碍原生截屏（无需额外录屏弹窗，自动压缩为 JPEG + Base64）；
 * - 坐标点击/长按/滑动手势与按文本/描述/ID 语义查点；
 * - 文本输入（`ACTION_SET_TEXT` 优先 + 剪贴板 `ACTION_PASTE` 自动兜底）；
 * - 轮询等待目标元素出现、执行全局系统按键。
 */
class QuayAccessibilityService : AccessibilityService() {

    data class CaptureScreenshotResult(
        val ok: Boolean,
        val base64Jpeg: String? = null,
        val mimeType: String = "image/jpeg",
        val imageWidth: Int = 0,
        val imageHeight: Int = 0,
        val screenWidth: Int = 0,
        val screenHeight: Int = 0,
        val savedHostFile: File? = null,
        val error: String? = null,
    )

    data class InputTextResult(
        val ok: Boolean,
        val method: String = "none",
        val error: String? = null,
    )

    data class ClickQueryResult(
        val ok: Boolean,
        val method: String = "none",
        val matchedText: String = "",
        val centerX: Int = 0,
        val centerY: Int = 0,
        val matchCount: Int = 0,
        val error: String? = null,
    )

    data class WaitQueryResult(
        val found: Boolean,
        val elapsedMs: Long,
        val matchCount: Int = 0,
        val firstMatchText: String = "",
        val centerX: Int = 0,
        val centerY: Int = 0,
    )

    private data class MatchedNodeSnapshot(
        val text: String,
        val desc: String,
        val id: String,
        val bounds: Rect,
        val clickable: Boolean,
    )

    @Volatile
    var lastPackageName: String = ""
        private set

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString()
        if (!pkg.isNullOrBlank()) {
            lastPackageName = pkg
        }
    }

    override fun onInterrupt() = Unit

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        DeviceControlOverlay.onThemeChanged()
    }

    override fun onDestroy() {
        DeviceControlOverlay.onAccessibilityServiceDestroyed()
        if (instance === this) instance = null
        super.onDestroy()
    }

    /** 采集当前屏幕交互控件树快照（附带屏幕尺寸及 0–1000 归一化坐标，限制最大节点数）。 */
    fun dumpUiTree(maxNodes: Int = 200): JsonObject {
        val screen = DeviceSystemTools.getScreenInfo(this)
        val root = rootInActiveWindow
        val nodes = mutableListOf<JsonObject>()
        var pkg = lastPackageName
        if (root != null) {
            pkg = root.packageName?.toString()?.takeIf { it.isNotBlank() } ?: pkg
            collectNodes(root, nodes, maxNodes.coerceIn(10, 500), depth = 0, screen.width, screen.height)
            @Suppress("DEPRECATION")
            runCatching { root.recycle() }
        }
        return buildJsonObject {
            put("packageName", pkg)
            put("screenWidth", screen.width)
            put("screenHeight", screen.height)
            put("nodeCount", nodes.size)
            put("nodes", JsonArray(nodes))
        }
    }

    private fun collectNodes(
        node: AccessibilityNodeInfo,
        out: MutableList<JsonObject>,
        maxNodes: Int,
        depth: Int,
        screenWidth: Int,
        screenHeight: Int,
    ) {
        if (out.size >= maxNodes || depth > 26) return
        val text = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        val viewId = node.viewIdResourceName.orEmpty()
        val clickable = node.isClickable
        val editable = node.isEditable
        val scrollable = node.isScrollable
        val bounds = Rect()
        node.getBoundsInScreen(bounds)

        if (text.isNotEmpty() || desc.isNotEmpty() || clickable || editable || scrollable) {
            val cx = bounds.centerX()
            val cy = bounds.centerY()
            val normX = toNormalizedCoord(cx, screenWidth)
            val normY = toNormalizedCoord(cy, screenHeight)
            out += buildJsonObject {
                put("index", out.size)
                if (text.isNotEmpty()) put("text", text.take(120))
                if (desc.isNotEmpty()) put("desc", desc.take(120))
                if (viewId.isNotEmpty()) put("id", viewId.substringAfterLast('/'))
                put("class", node.className?.toString()?.substringAfterLast('.').orEmpty())
                put("clickable", clickable)
                put("editable", editable)
                put("scrollable", scrollable)
                if (node.isCheckable) put("checked", node.isChecked)
                if (node.isFocused) put("focused", true)
                put("centerX", cx)
                put("centerY", cy)
                put("normX", normX)
                put("normY", normY)
                put("bounds", buildJsonArray {
                    add(JsonPrimitive(bounds.left))
                    add(JsonPrimitive(bounds.top))
                    add(JsonPrimitive(bounds.right))
                    add(JsonPrimitive(bounds.bottom))
                })
            }
        }
        for (i in 0 until node.childCount) {
            if (out.size >= maxNodes) break
            val child = node.getChild(i) ?: continue
            collectNodes(child, out, maxNodes, depth + 1, screenWidth, screenHeight)
            @Suppress("DEPRECATION")
            runCatching { child.recycle() }
        }
    }

    /**
     * Android 11+（API 30+）无障碍原生截屏：无需 MediaProjection 录屏弹窗。
     * 自动等比缩放并压缩为标准 JPEG，返回无换行的规范 Base64 字符串，可选同步落盘至 [outputFile]。
     */
    fun captureScreenshot(
        outputFile: File? = null,
        maxWidth: Int = 720,
        jpegQuality: Int = 75,
    ): CaptureScreenshotResult {
        val screen = DeviceSystemTools.getScreenInfo(this)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return CaptureScreenshotResult(
                ok = false,
                screenWidth = screen.width,
                screenHeight = screen.height,
                error = "当前系统低于 Android 11（API ${Build.VERSION.SDK_INT}），不支持无障碍直接截屏，请改用 ui_tree 读取界面",
            )
        }

        val latch = CountDownLatch(1)
        val resultRef = AtomicReference<CaptureScreenshotResult?>()
        val boundedMaxWidth = maxWidth.coerceIn(320, 1440)
        val boundedQuality = jpegQuality.coerceIn(40, 95)

        try {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                        var hwBitmap: Bitmap? = null
                        var swBitmap: Bitmap? = null
                        var scaledBitmap: Bitmap? = null
                        try {
                            screenshot.hardwareBuffer.use { hb ->
                                hwBitmap = Bitmap.wrapHardwareBuffer(hb, screenshot.colorSpace)
                                    ?: throw IllegalStateException("wrapHardwareBuffer returned null")
                                swBitmap = hwBitmap!!.copy(Bitmap.Config.ARGB_8888, false)
                                    ?: throw IllegalStateException("Bitmap copy returned null")
                            }
                            val src = swBitmap!!
                            val target = if (src.width > boundedMaxWidth) {
                                val targetH = ((src.height.toFloat() / src.width.toFloat()) * boundedMaxWidth)
                                    .roundToInt()
                                    .coerceAtLeast(1)
                                Bitmap.createScaledBitmap(src, boundedMaxWidth, targetH, true).also {
                                    scaledBitmap = it
                                }
                            } else {
                                src
                            }
                            val baos = ByteArrayOutputStream()
                            target.compress(Bitmap.CompressFormat.JPEG, boundedQuality, baos)
                            val jpegBytes = baos.toByteArray()
                            var saved: File? = null
                            if (outputFile != null) {
                                runCatching {
                                    outputFile.parentFile?.mkdirs()
                                    outputFile.writeBytes(jpegBytes)
                                    saved = outputFile
                                }
                            }
                            val b64 = Base64.encodeToString(jpegBytes, Base64.NO_WRAP)
                            resultRef.set(
                                CaptureScreenshotResult(
                                    ok = true,
                                    base64Jpeg = b64,
                                    mimeType = "image/jpeg",
                                    imageWidth = target.width,
                                    imageHeight = target.height,
                                    screenWidth = screen.width,
                                    screenHeight = screen.height,
                                    savedHostFile = saved,
                                ),
                            )
                        } catch (e: Throwable) {
                            resultRef.set(
                                CaptureScreenshotResult(
                                    ok = false,
                                    screenWidth = screen.width,
                                    screenHeight = screen.height,
                                    error = "截屏编码失败: ${e.message ?: e.javaClass.simpleName}",
                                ),
                            )
                        } finally {
                            runCatching { scaledBitmap?.recycle() }
                            runCatching { swBitmap?.recycle() }
                            runCatching { hwBitmap?.recycle() }
                            latch.countDown()
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        val reason = when (errorCode) {
                            ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT -> "截屏过于频繁，请间隔 1 秒后再试"
                            ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS -> "缺少无障碍截屏权限"
                            ERROR_TAKE_SCREENSHOT_INVALID_DISPLAY -> "主屏幕当前不可用（可能处于锁屏或息屏）"
                            else -> "系统截屏失败（code=$errorCode，可能处于安全防截屏界面或锁屏状态）"
                        }
                        resultRef.set(
                            CaptureScreenshotResult(
                                ok = false,
                                screenWidth = screen.width,
                                screenHeight = screen.height,
                                error = reason,
                            ),
                        )
                        latch.countDown()
                    }
                },
            )
        } catch (e: Throwable) {
            return CaptureScreenshotResult(
                ok = false,
                screenWidth = screen.width,
                screenHeight = screen.height,
                error = "调用无障碍截屏异常: ${e.message ?: e.javaClass.simpleName}",
            )
        }

        if (!latch.await(6, TimeUnit.SECONDS)) {
            return CaptureScreenshotResult(
                ok = false,
                screenWidth = screen.width,
                screenHeight = screen.height,
                error = "无障碍截屏超时（6s）",
            )
        }
        return resultRef.get() ?: CaptureScreenshotResult(
            ok = false,
            screenWidth = screen.width,
            screenHeight = screen.height,
            error = "未收到截屏结果",
        )
    }

    /** 模拟点击或长按屏幕指定坐标（支持像素坐标或 0–1000 归一化坐标）。 */
    fun performTap(x: Float, y: Float, durationMs: Long = 60L, normalized: Boolean = false): Boolean {
        val screen = DeviceSystemTools.getScreenInfo(this)
        val (px, py) = resolvePoint(x, y, normalized, screen.width, screen.height)
        val path = Path().apply { moveTo(px, py) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(20L, 3_000L))
        return dispatchSync(GestureDescription.Builder().addStroke(stroke).build())
    }

    /** 模拟滑动手势（支持像素坐标或 0–1000 归一化坐标）。 */
    fun performSwipe(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        durationMs: Long = 300L,
        normalized: Boolean = false,
    ): Boolean {
        val screen = DeviceSystemTools.getScreenInfo(this)
        val (px1, py1) = resolvePoint(x1, y1, normalized, screen.width, screen.height)
        val (px2, py2) = resolvePoint(x2, y2, normalized, screen.width, screen.height)
        val path = Path().apply {
            moveTo(px1, py1)
            lineTo(px2, py2)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(50L, 3_000L))
        return dispatchSync(GestureDescription.Builder().addStroke(stroke).build())
    }

    /** 按文本 / 内容描述 / 控件 ID 语义查找元素并点击（优先语义点击，失败回退坐标点击）。 */
    fun clickByQuery(
        query: String,
        matchBy: String = "any",
        exact: Boolean = false,
        index: Int = 0,
    ): ClickQueryResult {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            return ClickQueryResult(ok = false, error = "query 不能为空")
        }
        val root = rootInActiveWindow
            ?: return ClickQueryResult(ok = false, error = "当前无活动窗口")

        val matches = mutableListOf<AccessibilityNodeInfo>()
        try {
            findMatchingNodes(root, trimmed, matchBy.trim().lowercase(), exact, matches, depth = 0)
            if (matches.isEmpty()) {
                return ClickQueryResult(ok = false, matchCount = 0, error = "未在当前界面找到匹配「$trimmed」的元素")
            }
            val safeIndex = index.coerceIn(0, matches.lastIndex)
            val node = matches[safeIndex]
            val bounds = Rect()
            node.getBoundsInScreen(bounds)
            val label = node.text?.toString()?.trim().takeUnless { it.isNullOrEmpty() }
                ?: node.contentDescription?.toString()?.trim().takeUnless { it.isNullOrEmpty() }
                ?: node.viewIdResourceName?.substringAfterLast('/').orEmpty()

            // 1) 向上寻找可点击节点执行原生 ACTION_CLICK
            var clickableNode: AccessibilityNodeInfo? = node
            var clickedByAction = false
            var hops = 0
            while (clickableNode != null && hops < 6) {
                if (clickableNode.isClickable && clickableNode.isEnabled) {
                    if (clickableNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        clickedByAction = true
                        break
                    }
                }
                val parent = clickableNode.parent
                if (clickableNode !== node) {
                    @Suppress("DEPRECATION")
                    runCatching { clickableNode.recycle() }
                }
                clickableNode = parent
                hops++
            }
            if (clickableNode != null && clickableNode !== node) {
                @Suppress("DEPRECATION")
                runCatching { clickableNode.recycle() }
            }

            if (clickedByAction) {
                return ClickQueryResult(
                    ok = true,
                    method = "action_click",
                    matchedText = label,
                    centerX = bounds.centerX(),
                    centerY = bounds.centerY(),
                    matchCount = matches.size,
                )
            }

            // 2) 回退为坐标手势点击（兼容 WebView / Compose / 自绘按钮）
            val cx = bounds.centerX()
            val cy = bounds.centerY()
            if (cx <= 0 && cy <= 0) {
                return ClickQueryResult(
                    ok = false,
                    matchedText = label,
                    matchCount = matches.size,
                    error = "找到元素但坐标区域无效",
                )
            }
            val tapped = performTap(cx.toFloat(), cy.toFloat(), durationMs = 60L, normalized = false)
            return ClickQueryResult(
                ok = tapped,
                method = "gesture_tap",
                matchedText = label,
                centerX = cx,
                centerY = cy,
                matchCount = matches.size,
                error = if (tapped) null else "坐标点击手势被系统取消",
            )
        } finally {
            for (n in matches) {
                if (n !== root) {
                    @Suppress("DEPRECATION")
                    runCatching { n.recycle() }
                }
            }
            @Suppress("DEPRECATION")
            runCatching { root.recycle() }
        }
    }

    /** 轮询等待匹配元素出现在当前屏幕上。 */
    fun waitForQuery(
        query: String,
        matchBy: String = "any",
        exact: Boolean = false,
        timeoutMs: Long = 5_000L,
        pollIntervalMs: Long = 350L,
    ): WaitQueryResult {
        val trimmed = query.trim()
        val boundedTimeout = timeoutMs.coerceIn(300L, 20_000L)
        val boundedPoll = pollIntervalMs.coerceIn(150L, 1_500L)
        val start = System.currentTimeMillis()
        while (true) {
            val snaps = snapshotMatchingNodes(trimmed, matchBy.trim().lowercase(), exact)
            if (snaps.isNotEmpty()) {
                val first = snaps.first()
                val label = first.text.ifEmpty { first.desc.ifEmpty { first.id } }
                return WaitQueryResult(
                    found = true,
                    elapsedMs = System.currentTimeMillis() - start,
                    matchCount = snaps.size,
                    firstMatchText = label,
                    centerX = first.bounds.centerX(),
                    centerY = first.bounds.centerY(),
                )
            }
            val elapsed = System.currentTimeMillis() - start
            if (elapsed >= boundedTimeout) {
                return WaitQueryResult(found = false, elapsedMs = elapsed)
            }
            runCatching { Thread.sleep(boundedPoll) }
        }
    }

    private fun snapshotMatchingNodes(query: String, matchBy: String, exact: Boolean): List<MatchedNodeSnapshot> {
        val root = rootInActiveWindow ?: return emptyList()
        val nodes = mutableListOf<AccessibilityNodeInfo>()
        return try {
            findMatchingNodes(root, query, matchBy, exact, nodes, depth = 0)
            nodes.map { n ->
                val r = Rect()
                n.getBoundsInScreen(r)
                MatchedNodeSnapshot(
                    text = n.text?.toString()?.trim().orEmpty(),
                    desc = n.contentDescription?.toString()?.trim().orEmpty(),
                    id = n.viewIdResourceName?.substringAfterLast('/').orEmpty(),
                    bounds = r,
                    clickable = n.isClickable,
                )
            }
        } finally {
            for (n in nodes) {
                if (n !== root) {
                    @Suppress("DEPRECATION")
                    runCatching { n.recycle() }
                }
            }
            @Suppress("DEPRECATION")
            runCatching { root.recycle() }
        }
    }

    private fun findMatchingNodes(
        node: AccessibilityNodeInfo,
        query: String,
        matchBy: String,
        exact: Boolean,
        out: MutableList<AccessibilityNodeInfo>,
        depth: Int,
    ) {
        if (depth > 26 || out.size >= 40) return
        val text = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        val fullId = node.viewIdResourceName.orEmpty()
        val shortId = fullId.substringAfterLast('/')

        val matched = when (matchBy) {
            "text" -> matchesValue(text, query, exact)
            "desc" -> matchesValue(desc, query, exact)
            "id" -> matchesValue(shortId, query, exact) || matchesValue(fullId, query, exact)
            else -> matchesValue(text, query, exact) ||
                matchesValue(desc, query, exact) ||
                matchesValue(shortId, query, exact)
        }
        if (matched && node.isVisibleToUser) {
            out += node
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val before = out.size
            findMatchingNodes(child, query, matchBy, exact, out, depth + 1)
            // 若 child 本身未被收录到 out，则及时回收
            if (out.size == before || out.none { it === child }) {
                @Suppress("DEPRECATION")
                runCatching { child.recycle() }
            }
        }
    }

    private fun matchesValue(candidate: String, query: String, exact: Boolean): Boolean {
        if (candidate.isEmpty()) return false
        return if (exact) {
            candidate.equals(query, ignoreCase = true)
        } else {
            candidate.contains(query, ignoreCase = true)
        }
    }

    /**
     * 向当前聚焦输入框写入文本：
     * 1. 默认优先执行 `ACTION_SET_TEXT`；
     * 2. 若目标输入框（如部分 WebView、Flutter、微信/游戏自绘输入框）拒绝 `ACTION_SET_TEXT` 或指定 `preferPaste=true`，
     *    则自动通过系统剪贴板写入并执行 `ACTION_PASTE` 兜底。
     */
    fun inputTextToFocused(text: String, preferPaste: Boolean = false): InputTextResult {
        val root = rootInActiveWindow
            ?: return InputTextResult(ok = false, error = "当前无活动窗口")
        val target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: findFirstEditable(root)
        if (target == null) {
            @Suppress("DEPRECATION")
            runCatching { root.recycle() }
            return InputTextResult(ok = false, error = "未找到聚焦或可编辑的输入框，请先点击目标输入框")
        }

        try {
            if (!preferPaste) {
                val args = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
                }
                if (target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                    return InputTextResult(ok = true, method = "set_text")
                }
            }

            // 剪贴板粘贴兜底：必须在主线程写入 ClipboardManager
            val clipOk = runOnMainSync {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return@runOnMainSync false
                cm.setPrimaryClip(ClipData.newPlainText("quaybot", text))
                true
            }
            if (!clipOk) {
                return InputTextResult(ok = false, error = "写入剪贴板失败")
            }
            if (!target.isFocused) {
                target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            }
            val pasted = target.performAction(AccessibilityNodeInfo.ACTION_PASTE)
            return if (pasted) {
                InputTextResult(ok = true, method = "clipboard_paste")
            } else {
                InputTextResult(ok = false, error = "输入框不支持 SET_TEXT 与 PASTE（文本已复制到剪贴板）")
            }
        } finally {
            if (target !== root) {
                @Suppress("DEPRECATION")
                runCatching { target.recycle() }
            }
            @Suppress("DEPRECATION")
            runCatching { root.recycle() }
        }
    }

    private fun findFirstEditable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isEditable && node.isVisibleToUser) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val hit = findFirstEditable(child)
            if (hit != null) {
                if (hit !== child) {
                    @Suppress("DEPRECATION")
                    runCatching { child.recycle() }
                }
                return hit
            }
            @Suppress("DEPRECATION")
            runCatching { child.recycle() }
        }
        return null
    }

    /** 执行全局系统动作：back / home / recents / notifications / quick_settings / screenshot。 */
    fun performNamedGlobalAction(name: String): Boolean {
        val action = when (name.trim().lowercase()) {
            "back" -> GLOBAL_ACTION_BACK
            "home" -> GLOBAL_ACTION_HOME
            "recents" -> GLOBAL_ACTION_RECENTS
            "notifications" -> GLOBAL_ACTION_NOTIFICATIONS
            "quick_settings" -> GLOBAL_ACTION_QUICK_SETTINGS
            "screenshot" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) GLOBAL_ACTION_TAKE_SCREENSHOT else return false
            else -> return false
        }
        return performGlobalAction(action)
    }

    private fun dispatchSync(gesture: GestureDescription): Boolean {
        val latch = CountDownLatch(1)
        val ok = AtomicBoolean(false)
        val accepted = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    ok.set(true)
                    latch.countDown()
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    ok.set(false)
                    latch.countDown()
                }
            },
            null,
        )
        if (!accepted) return false
        latch.await(4, TimeUnit.SECONDS)
        return ok.get()
    }

    private fun <T> runOnMainSync(defaultValue: T, block: () -> T): T {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return runCatching(block).getOrDefault(defaultValue)
        }
        val latch = CountDownLatch(1)
        val ref = AtomicReference(defaultValue)
        Handler(Looper.getMainLooper()).post {
            ref.set(runCatching(block).getOrDefault(defaultValue))
            latch.countDown()
        }
        latch.await(2, TimeUnit.SECONDS)
        return ref.get()
    }

    private fun runOnMainSync(block: () -> Boolean): Boolean = runOnMainSync(false, block)

    companion object {
        @Volatile
        var instance: QuayAccessibilityService? = null
            private set

        /** 将像素或 0–1000 归一化坐标转换为实际屏幕像素坐标（纯函数，便于单元测试）。 */
        internal fun resolvePoint(
            x: Float,
            y: Float,
            normalized: Boolean,
            screenWidth: Int,
            screenHeight: Int,
        ): Pair<Float, Float> {
            if (!normalized || screenWidth <= 0 || screenHeight <= 0) {
                return x to y
            }
            val px = (x.coerceIn(0f, 1000f) / 1000f) * screenWidth.toFloat()
            val py = (y.coerceIn(0f, 1000f) / 1000f) * screenHeight.toFloat()
            return px to py
        }

        /** 将屏幕像素坐标转换为 0–1000 整数归一化坐标。 */
        internal fun toNormalizedCoord(pixel: Int, screenSize: Int): Int {
            if (screenSize <= 0) return 0
            return ((pixel.toFloat() / screenSize.toFloat()) * 1000f).roundToInt().coerceIn(0, 1000)
        }
    }
}
