package com.dsh.remote.botscreen

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Presentation
import android.content.Context
import android.content.MutableContextWrapper
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt

/**
 * 供 QuayBot 应用内 Compose 浏览器 UI 观察的实时状态快照。
 */
data class BotBrowserTabInfo(
    val id: Int,
    val url: String,
    val title: String,
    val active: Boolean,
)

data class BotBrowserAgentPulse(
    /** 归一化坐标 (0..1)，用于在旁观模式下可视化展示 Agent 最近一次点击位置 */
    val rx: Float,
    val ry: Float,
    val label: String,
    val timestampMs: Long,
)

data class BotBrowserUiState(
    val botId: String = "",
    val url: String = "",
    val title: String = "新标签页",
    val loadingProgress: Int = 100,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val desktopMode: Boolean = false,
    val attachedToForeground: Boolean = false,
    val tabs: List<BotBrowserTabInfo> = emptyList(),
    val lastAgentPulse: BotBrowserAgentPulse? = null,
)

/**
 * 内置 Bot 浏览器前台控制器（供 QuayBot 原生 Compose 页面无缝接管同一个 WebView 实例）。
 */
interface BotBrowserController {
    val uiState: StateFlow<BotBrowserUiState>

    /** 将后台正在运行的同一个 Chromium WebView 无缝挂载到 QuayBot App 前台容器（零延迟、保留完整状态）。 */
    fun attachToForeground(activity: Activity, container: FrameLayout)

    /** 退出前台接管/预览，将同一个 WebView 无缝归还给后台离屏容器，供 Agent 继续自动化。 */
    fun detachFromForeground(container: FrameLayout)

    fun navigate(rawInput: String)
    fun goBack()
    fun goForward()
    fun reload()
    fun stopLoading()
    fun newTab(url: String = ChromiumBotBrowserSurface.START_PAGE_URL)
    fun switchTab(tabId: Int)
    fun closeTab(tabId: Int)
    fun toggleDesktopMode()
}

/**
 * 单块 Bot 浏览器的底层渲染与 Agent 操控抽象接口（生产实现为 [ChromiumBotBrowserSurface]，单测可注入内存实现）。
 */
interface ScreenBackendSurface {
    val width: Int
    val height: Int
    val isAlive: Boolean
    val isDisplayAttached: Boolean

    fun start(snapshot: VirtualScreenSnapshot?, initialUrl: String?)
    fun pauseLight()
    fun resumeFromLight()
    fun saveSnapshotAndDestroy(): VirtualScreenSnapshot
    fun destroyNow()

    fun setOnFrameAvailable(listener: (() -> Unit)?)
    fun captureBitmap(): Bitmap?
    fun estimateMemoryBytes(): Long

    fun click(x: Int, y: Int, button: Int = 1, doubleClick: Boolean = false)
    fun mouseDown(x: Int, y: Int, button: Int = 1)
    fun mouseUp(x: Int, y: Int, button: Int = 1)
    fun move(x: Int, y: Int)
    fun drag(x1: Int, y1: Int, x2: Int, y2: Int, button: Int = 1)
    fun scroll(x: Int, y: Int, clicks: Int)
    fun typeText(text: String, pressEnter: Boolean = false, secret: Boolean = false)
    fun sendKey(combo: String)
    fun openApp(app: String, url: String? = null)

    fun focusedWindowInfo(): JsonObject
    fun listWindowsInfo(): List<JsonObject>

    fun asBrowserController(): BotBrowserController? = null

    /** 结构化语义 DOM 自动化能力（供 Android 内置浏览器 MCP 服务直接调用；单测默认可复用回退实现）。 */
    fun browserSnapshot(maxElements: Int = 60, maxTextChars: Int = 2400): JsonObject = buildJsonObject {
        put("ok", true)
        put("focused", focusedWindowInfo())
        put("elements", buildJsonArray {})
        put("text_excerpt", "")
    }

    fun browserClickElement(ref: String? = null, selector: String? = null, text: String? = null): JsonObject = buildJsonObject {
        put("ok", false)
        put("error", "semantic_dom_not_supported")
    }

    fun browserFillElement(
        ref: String? = null,
        selector: String? = null,
        value: String,
        clear: Boolean = true,
        pressEnter: Boolean = false,
    ): JsonObject {
        typeText(value, pressEnter = pressEnter)
        return buildJsonObject { put("ok", true); put("fallback", "type_text") }
    }

    fun browserExtract(
        mode: String = "text",
        selector: String? = null,
        script: String? = null,
        maxChars: Int = 6000,
    ): JsonObject = buildJsonObject {
        put("ok", true)
        put("mode", mode)
        put("content", "")
    }

    fun browserWaitFor(text: String? = null, selector: String? = null, timeoutMs: Long = 8_000L): JsonObject = buildJsonObject {
        put("ok", true)
        put("matched", false)
    }

    fun browserTabControl(action: String, url: String? = null, tabId: Int? = null): JsonObject = buildJsonObject {
        put("ok", true)
        put("action", action)
        put("tabs", buildJsonArray { listWindowsInfo().forEach { add(it) } })
    }
}

/**
 * QuayBot 内置 Chromium（Chrome 开源内核）Bot 浏览器引擎：
 * - 无虚拟桌面壳、无假窗口、无多余进程，纯 Chromium `WebView` 100% 呈现网页；
 * - **后台静默模式**：挂载在零权限私有 `VirtualDisplay`（`OWN_CONTENT_ONLY`）上，供 Agent 截图、点击、滚动、输入与页面自动化；
 * - **前台原生接管模式**：将同一个 `WebView` 实例无缝 Reparent 至 QuayBot 应用内原生 Compose 容器，
 *   获得 60/120fps 原生触控、双指缩放、惯性滚动与系统输入法体验；交还后无缝回挂后台继续执行 Agent 任务。
 */
class ChromiumBotBrowserSurface(
    private val context: Context,
    private val botId: String,
    override val width: Int,
    override val height: Int,
    private val densityDpi: Int,
    private val downloadsDir: File,
) : ScreenBackendSurface, BotBrowserController {

    companion object {
        private const val TAG = "AndroidBotBrowser"
        const val START_PAGE_URL = "https://botscreen.local/start"
        private const val DEFAULT_SEARCH_BASE = "https://cn.bing.com/search?q="
        private const val DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
        private const val MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

        private val START_PAGE_HTML = """
            <!doctype html><html lang="zh-CN"><head><meta charset="utf-8">
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <title>新标签页</title><style>
            :root{color-scheme:light dark}
            html,body{margin:0;width:100%;height:100%;background:#f8f9fb}
            @media (prefers-color-scheme: dark){html,body{background:#0f1117}}
            </style></head><body></body></html>
        """.trimIndent()
    }

    private data class TabEntry(
        val id: Int,
        var url: String,
        var title: String,
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val alive = AtomicBoolean(false)
    private val displayAttached = AtomicBoolean(false)
    private val readerLock = Any()
    private val lastHardwareFrameAtMs = AtomicLong(0L)
    private val lastFrameAtMs = AtomicLong(0L)
    private val frameListener = AtomicReference<(() -> Unit)?>(null)
    private val latestBitmap = AtomicReference<Bitmap?>(null)

    private val _uiState = MutableStateFlow(BotBrowserUiState(botId = botId))
    override val uiState: StateFlow<BotBrowserUiState> = _uiState

    @Volatile private var readerThread: HandlerThread? = null
    @Volatile private var readerHandler: Handler? = null
    @Volatile private var imageReader: ImageReader? = null
    @Volatile private var virtualDisplay: VirtualDisplay? = null
    @Volatile private var presentation: BotBrowserPresentation? = null
    @Volatile private var offscreenHost: FrameLayout? = null

    /** 前台原生接管容器（非空表示当前同一个 WebView 正在 QuayBot 应用内直接渲染交互）。 */
    @Volatile private var foregroundHost: FrameLayout? = null
    @Volatile private var webViewContextWrapper: MutableContextWrapper? = null
    @Volatile private var webView: WebView? = null

    private val tabs = mutableListOf<TabEntry>()
    private var nextTabId = 1
    @Volatile private var activeTabIndex = 0
    @Volatile private var desktopMode: Boolean = false
    @Volatile private var loadingProgress: Int = 100
    @Volatile private var pointerDownTimeMs: Long = 0L

    override val isAlive: Boolean get() = alive.get()
    override val isDisplayAttached: Boolean get() = displayAttached.get() || foregroundHost != null

    override fun asBrowserController(): BotBrowserController = this

    override fun setOnFrameAvailable(listener: (() -> Unit)?) {
        frameListener.set(listener)
    }

    override fun start(snapshot: VirtualScreenSnapshot?, initialUrl: String?) {
        runOnMainSync(timeoutMs = 8_000L) {
            if (alive.get()) {
                if (foregroundHost == null && !displayAttached.get()) {
                    attachOffscreenDisplayLocked()
                    mountWebViewToOffscreenLocked()
                    webView?.onResume()
                }
                if (!initialUrl.isNullOrBlank()) {
                    loadUrlIntoActiveTabLocked(normalizeUserInput(initialUrl))
                }
                return@runOnMainSync
            }

            downloadsDir.mkdirs()
            desktopMode = snapshot?.desktopUa ?: false

            // 恢复标签列表
            tabs.clear()
            val restoredUrls = snapshot?.tabs
                ?.filter { it.isNotBlank() && it != "about:blank" }
                .orEmpty()
            val firstUrl = initialUrl?.takeIf { it.isNotBlank() }?.let { normalizeUserInput(it) }
            if (firstUrl != null) {
                tabs.add(TabEntry(nextTabId++, firstUrl, "加载中…"))
                activeTabIndex = 0
            } else if (restoredUrls.isNotEmpty()) {
                for (u in restoredUrls.take(6)) {
                    tabs.add(TabEntry(nextTabId++, u, u))
                }
                activeTabIndex = (snapshot?.activeTabIndex ?: 0).coerceIn(0, tabs.lastIndex)
            } else {
                tabs.add(TabEntry(nextTabId++, START_PAGE_URL, "新标签页"))
                activeTabIndex = 0
            }

            ensureReaderThreadLocked()
            attachOffscreenDisplayLocked()
            ensureWebViewCreatedLocked()
            mountWebViewToOffscreenLocked()
            alive.set(true)

            val active = tabs[activeTabIndex]
            loadUrlIntoActiveTabLocked(active.url)
            if (snapshot != null && (snapshot.scrollX > 0 || snapshot.scrollY > 0)) {
                webView?.postDelayed({ runCatching { webView?.scrollTo(snapshot.scrollX, snapshot.scrollY) } }, 600L)
            }
            publishUiStateLocked()
        }
    }

    override fun pauseLight() {
        runOnMainSync(timeoutMs = 3_000L) {
            if (!alive.get() || foregroundHost != null) return@runOnMainSync
            captureWebViewCanvasLocked()?.let { updateLatestBitmap(it) }
            runCatching { webView?.onPause() }
            detachWebViewFromParentLocked()
            detachOffscreenDisplayLocked()
        }
    }

    override fun resumeFromLight() {
        runOnMainSync(timeoutMs = 5_000L) {
            if (!alive.get()) return@runOnMainSync
            if (foregroundHost == null) {
                ensureReaderThreadLocked()
                attachOffscreenDisplayLocked()
                mountWebViewToOffscreenLocked()
            }
            runCatching { webView?.onResume() }
            webView?.invalidate()
        }
    }

    override fun saveSnapshotAndDestroy(): VirtualScreenSnapshot {
        val currentTab = tabs.getOrNull(activeTabIndex)
        var snap = VirtualScreenSnapshot(
            activeMode = "chrome",
            activeUrl = currentTab?.url ?: START_PAGE_URL,
            title = currentTab?.title ?: "QuayBot 内置浏览器",
            tabs = tabs.map { it.url },
            activeTabIndex = activeTabIndex,
            desktopUa = desktopMode,
            savedAtMs = System.currentTimeMillis(),
        )
        runOnMainSync(timeoutMs = 5_000L) {
            val wv = webView
            if (wv != null) {
                val urlNow = runCatching { wv.url }.getOrNull()?.takeIf { it.isNotBlank() } ?: snap.activeUrl
                val titleNow = runCatching { wv.title }.getOrNull()?.takeIf { it.isNotBlank() } ?: snap.title
                snap = snap.copy(
                    activeUrl = urlNow,
                    title = titleNow,
                    scrollX = wv.scrollX,
                    scrollY = wv.scrollY,
                )
            }
            destroyLocked()
        }
        return snap
    }

    override fun destroyNow() {
        runOnMainSync(timeoutMs = 5_000L) {
            destroyLocked()
        }
    }

    // ---- 前台 QuayBot 应用内原生接管（同一个 WebView 无缝 Reparent） ----

    override fun attachToForeground(activity: Activity, container: FrameLayout) {
        runOnMainSync(timeoutMs = 5_000L) {
            if (!alive.get()) {
                start(null, null)
            }
            val wv = ensureWebViewCreatedLocked()
            detachWebViewFromParentLocked()
            // 释放后台离屏显存，让前台 Activity 独享该 WebView 的硬件渲染管线
            detachOffscreenDisplayLocked()
            // 切换 ContextWrapper 到当前 Activity，确保系统软键盘、下拉选择框、Alert 弹窗 100% 正常工作
            webViewContextWrapper?.baseContext = activity
            foregroundHost = container
            container.removeAllViews()
            container.addView(
                wv,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
            applyUserAgentAndViewportLocked(wv)
            runCatching { wv.onResume() }
            // 等前台容器拿到真实尺寸后触发一次重新布局与 viewport 刷新，防止从后台 VirtualDisplay 切换过来残留旧视口尺寸
            container.post {
                if (foregroundHost !== container || !alive.get()) return@post
                wv.layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                wv.setInitialScale(0)
                wv.requestLayout()
                wv.invalidate()
                runCatching {
                    wv.evaluateJavascript("window.dispatchEvent(new Event('resize'));", null)
                }
            }
            publishUiStateLocked()
        }
    }

    override fun detachFromForeground(container: FrameLayout) {
        runOnMainSync(timeoutMs = 4_000L) {
            if (foregroundHost !== container) return@runOnMainSync
            // 摘离前留存一帧缩略图供侧栏预览
            captureWebViewCanvasLocked()?.let { updateLatestBitmap(it) }
            detachWebViewFromParentLocked()
            foregroundHost = null
            if (alive.get()) {
                webViewContextWrapper?.baseContext = createOffscreenWebContext()
                ensureReaderThreadLocked()
                attachOffscreenDisplayLocked()
                mountWebViewToOffscreenLocked()
                webView?.let { wv ->
                    applyUserAgentAndViewportLocked(wv)
                    wv.measure(
                        View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
                    )
                    wv.layout(0, 0, width, height)
                    wv.requestLayout()
                    runCatching { wv.onResume() }
                    wv.invalidate()
                    runCatching {
                        wv.evaluateJavascript("window.dispatchEvent(new Event('resize'));", null)
                    }
                    // 挂回后台后延迟再刷一次，确保 1280x720 离屏重排后的清晰帧立即推送到侧栏预览
                    mainHandler.postDelayed({
                        if (alive.get() && foregroundHost == null) {
                            webView?.invalidate()
                            frameListener.get()?.invoke()
                        }
                    }, 220L)
                }
            }
            publishUiStateLocked()
        }
    }

    override fun navigate(rawInput: String) {
        runOnMainSync(timeoutMs = 3_000L) {
            val url = normalizeUserInput(rawInput)
            loadUrlIntoActiveTabLocked(url)
        }
    }

    override fun goBack() {
        runOnMainSync(timeoutMs = 2_000L) {
            if (webView?.canGoBack() == true) {
                webView?.goBack()
                publishUiStateLocked()
            }
        }
    }

    override fun goForward() {
        runOnMainSync(timeoutMs = 2_000L) {
            if (webView?.canGoForward() == true) {
                webView?.goForward()
                publishUiStateLocked()
            }
        }
    }

    override fun reload() {
        runOnMainSync(timeoutMs = 2_000L) {
            webView?.reload()
        }
    }

    override fun stopLoading() {
        runOnMainSync(timeoutMs = 2_000L) {
            webView?.stopLoading()
            loadingProgress = 100
            publishUiStateLocked()
        }
    }

    override fun newTab(url: String) {
        runOnMainSync(timeoutMs = 3_000L) {
            if (tabs.size >= 8) tabs.removeAt(0)
            val resolved = normalizeUserInput(url)
            tabs.add(TabEntry(nextTabId++, resolved, if (resolved == START_PAGE_URL) "新标签页" else "加载中…"))
            activeTabIndex = tabs.lastIndex
            loadUrlIntoActiveTabLocked(resolved)
        }
    }

    override fun switchTab(tabId: Int) {
        runOnMainSync(timeoutMs = 3_000L) {
            val idx = tabs.indexOfFirst { it.id == tabId }
            if (idx >= 0) {
                activeTabIndex = idx
                loadUrlIntoActiveTabLocked(tabs[idx].url)
            }
        }
    }

    override fun closeTab(tabId: Int) {
        runOnMainSync(timeoutMs = 3_000L) {
            val idx = tabs.indexOfFirst { it.id == tabId }
            if (idx < 0) return@runOnMainSync
            tabs.removeAt(idx)
            if (tabs.isEmpty()) {
                tabs.add(TabEntry(nextTabId++, START_PAGE_URL, "新标签页"))
                activeTabIndex = 0
            } else {
                activeTabIndex = idx.coerceAtMost(tabs.lastIndex)
            }
            loadUrlIntoActiveTabLocked(tabs[activeTabIndex].url)
        }
    }

    override fun toggleDesktopMode() {
        runOnMainSync(timeoutMs = 3_000L) {
            desktopMode = !desktopMode
            webView?.let { wv ->
                applyUserAgentAndViewportLocked(wv)
                val urlNow = tabs.getOrNull(activeTabIndex)?.url ?: START_PAGE_URL
                if (urlNow != START_PAGE_URL) {
                    wv.loadUrl(urlNow)
                }
            }
            publishUiStateLocked()
        }
    }

    // ---- Agent 抓帧（截图 / 缩略图） ----

    override fun captureBitmap(): Bitmap? {
        if (!alive.get()) return latestBitmap.get()?.let { copyBitmapSafe(it) }
        // 若当前挂在前台 Activity，直接从 WebView 截取当前画面并等比缩放到逻辑尺寸
        if (foregroundHost != null) {
            runOnMainSync(timeoutMs = 2_000L) {
                captureWebViewCanvasLocked()?.let { updateLatestBitmap(it) }
            }
            return latestBitmap.get()?.let { copyBitmapSafe(it) }
        }
        val now = SystemClock.uptimeMillis()
        val existing = latestBitmap.get()
        val hwFresh = displayAttached.get() && lastHardwareFrameAtMs.get() > 0L && (now - lastHardwareFrameAtMs.get()) < 1_500L
        if (existing == null || (!hwFresh && (now - lastFrameAtMs.get()) > 250L)) {
            runOnMainSync(timeoutMs = 2_000L) {
                webView?.invalidate()
                if (!displayAttached.get() || latestBitmap.get() == null) {
                    captureWebViewCanvasLocked()?.let { updateLatestBitmap(it) }
                }
            }
        }
        return latestBitmap.get()?.let { copyBitmapSafe(it) }
    }

    override fun estimateMemoryBytes(): Long {
        if (!alive.get()) return 0L
        val displayBuf = if (displayAttached.get() && foregroundHost == null) {
            width.toLong() * height.toLong() * 4L * 2L
        } else {
            0L
        }
        val webViewEst = if (webView != null) 44L * 1024L * 1024L else 0L
        return displayBuf + webViewEst
    }

    // ---- Agent 自动化操控注入（支持前后台自动坐标映射 + 可视化脉冲反馈） ----

    override fun click(x: Int, y: Int, button: Int, doubleClick: Boolean) {
        runOnMainSync(timeoutMs = 2_000L) {
            val wv = webView ?: return@runOnMainSync
            val (tx, ty) = mapLogicalToViewCoords(wv, x, y)
            recordAgentPulseLocked(x, y, "点击 ($x, $y)")
            dispatchTapToWebView(wv, tx, ty)
            if (doubleClick) {
                mainHandler.postDelayed({
                    if (alive.get()) dispatchTapToWebView(wv, tx, ty)
                }, 70L)
            }
            triggerFrameUpdateLocked()
        }
    }

    override fun mouseDown(x: Int, y: Int, button: Int) {
        runOnMainSync(timeoutMs = 1_500L) {
            val wv = webView ?: return@runOnMainSync
            val (tx, ty) = mapLogicalToViewCoords(wv, x, y)
            val now = SystemClock.uptimeMillis()
            pointerDownTimeMs = now
            val ev = obtainTouchEvent(now, now, MotionEvent.ACTION_DOWN, tx, ty)
            wv.dispatchTouchEvent(ev)
            ev.recycle()
        }
    }

    override fun mouseUp(x: Int, y: Int, button: Int) {
        runOnMainSync(timeoutMs = 1_500L) {
            val wv = webView ?: return@runOnMainSync
            val (tx, ty) = mapLogicalToViewCoords(wv, x, y)
            val now = SystemClock.uptimeMillis()
            val down = if (pointerDownTimeMs > 0L) pointerDownTimeMs else now
            val ev = obtainTouchEvent(down, now, MotionEvent.ACTION_UP, tx, ty)
            wv.dispatchTouchEvent(ev)
            ev.recycle()
            pointerDownTimeMs = 0L
            triggerFrameUpdateLocked()
        }
    }

    override fun move(x: Int, y: Int) {
        runOnMainSync(timeoutMs = 1_000L) {
            val wv = webView ?: return@runOnMainSync
            val (tx, ty) = mapLogicalToViewCoords(wv, x, y)
            val now = SystemClock.uptimeMillis()
            if (pointerDownTimeMs > 0L) {
                val ev = obtainTouchEvent(pointerDownTimeMs, now, MotionEvent.ACTION_MOVE, tx, ty)
                wv.dispatchTouchEvent(ev)
                ev.recycle()
            } else {
                val ev = MotionEvent.obtain(now, now, MotionEvent.ACTION_HOVER_MOVE, tx, ty, 0).apply {
                    source = InputDevice.SOURCE_MOUSE
                }
                wv.dispatchGenericMotionEvent(ev)
                ev.recycle()
            }
        }
    }

    override fun drag(x1: Int, y1: Int, x2: Int, y2: Int, button: Int) {
        runOnMainSync(timeoutMs = 3_000L) {
            val wv = webView ?: return@runOnMainSync
            val (sx, sy) = mapLogicalToViewCoords(wv, x1, y1)
            val (ex, ey) = mapLogicalToViewCoords(wv, x2, y2)
            recordAgentPulseLocked(x2, y2, "滑动")
            val steps = 8
            val downTime = SystemClock.uptimeMillis()
            val downEv = obtainTouchEvent(downTime, downTime, MotionEvent.ACTION_DOWN, sx, sy)
            wv.dispatchTouchEvent(downEv)
            downEv.recycle()
            for (i in 1..steps) {
                val t = i.toFloat() / steps
                val mx = sx + (ex - sx) * t
                val my = sy + (ey - sy) * t
                val mv = obtainTouchEvent(downTime, downTime + i * 16L, MotionEvent.ACTION_MOVE, mx, my)
                wv.dispatchTouchEvent(mv)
                mv.recycle()
            }
            val upEv = obtainTouchEvent(downTime, downTime + (steps + 1) * 16L, MotionEvent.ACTION_UP, ex, ey)
            wv.dispatchTouchEvent(upEv)
            upEv.recycle()
            triggerFrameUpdateLocked()
        }
    }

    override fun scroll(x: Int, y: Int, clicks: Int) {
        runOnMainSync(timeoutMs = 2_000L) {
            val wv = webView ?: return@runOnMainSync
            val deltaY = (-clicks * 140)
            recordAgentPulseLocked(x, y, if (deltaY > 0) "向下滚动" else "向上滚动")
            wv.evaluateJavascript("window.scrollBy({top:$deltaY,behavior:'instant'});", null)
            triggerFrameUpdateLocked()
        }
    }

    override fun typeText(text: String, pressEnter: Boolean, secret: Boolean) {
        runOnMainSync(timeoutMs = 2_500L) {
            val wv = webView ?: return@runOnMainSync
            recordAgentPulseLocked(width / 2, height / 2, if (secret) "输入凭据" else "输入文本")
            val escaped = jsStringLiteral(text)
            val js = """
                (function() {
                  var el = document.activeElement;
                  var txt = $escaped;
                  if (!el || el === document.body || el === document.documentElement) {
                    el = document.querySelector('input:not([type=hidden]):not([disabled]),textarea:not([disabled]),[contenteditable=true]');
                    if (el) el.focus();
                  }
                  if (el && (el.tagName === 'INPUT' || el.tagName === 'TEXTAREA')) {
                    var start = typeof el.selectionStart === 'number' ? el.selectionStart : el.value.length;
                    var end = typeof el.selectionEnd === 'number' ? el.selectionEnd : el.value.length;
                    var proto = el.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
                    var setter = Object.getOwnPropertyDescriptor(proto, 'value')?.set;
                    var next = el.value.slice(0, start) + txt + el.value.slice(end);
                    if (setter) setter.call(el, next); else el.value = next;
                    try { el.selectionStart = el.selectionEnd = start + txt.length; } catch(e) {}
                    el.dispatchEvent(new Event('input', { bubbles: true }));
                    el.dispatchEvent(new Event('change', { bubbles: true }));
                  } else {
                    document.execCommand('insertText', false, txt);
                  }
                  ${if (pressEnter) "if (el) { el.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',code:'Enter',keyCode:13,which:13,bubbles:true})); el.dispatchEvent(new KeyboardEvent('keyup',{key:'Enter',code:'Enter',keyCode:13,which:13,bubbles:true})); if (el.form) { el.form.requestSubmit ? el.form.requestSubmit() : el.form.submit(); } }" else ""}
                })();
            """.trimIndent()
            wv.evaluateJavascript(js, null)
            triggerFrameUpdateLocked()
        }
    }

    override fun sendKey(combo: String) {
        runOnMainSync(timeoutMs = 2_000L) {
            val wv = webView ?: return@runOnMainSync
            val norm = combo.trim().lowercase()
            when (norm) {
                "ctrl+r", "f5" -> { wv.reload(); return@runOnMainSync }
                "alt+left", "browser_back" -> { if (wv.canGoBack()) wv.goBack(); return@runOnMainSync }
                "alt+right", "browser_forward" -> { if (wv.canGoForward()) wv.goForward(); return@runOnMainSync }
                "ctrl+t" -> { newTab(START_PAGE_URL); return@runOnMainSync }
                "ctrl+w" -> { tabs.getOrNull(activeTabIndex)?.let { closeTab(it.id) }; return@runOnMainSync }
                "pagedown" -> { wv.evaluateJavascript("window.scrollBy(0, 480);", null); return@runOnMainSync }
                "pageup" -> { wv.evaluateJavascript("window.scrollBy(0, -480);", null); return@runOnMainSync }
            }
            val keyCode = mapComboToKeyCode(norm)
            if (keyCode != KeyEvent.KEYCODE_UNKNOWN) {
                val meta = buildMetaState(norm)
                val now = SystemClock.uptimeMillis()
                wv.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0, meta))
                wv.dispatchKeyEvent(KeyEvent(now, now + 10L, KeyEvent.ACTION_UP, keyCode, 0, meta))
                triggerFrameUpdateLocked()
            }
        }
    }

    override fun openApp(app: String, url: String?) {
        runOnMainSync(timeoutMs = 3_000L) {
            val target = url?.takeIf { it.isNotBlank() }?.let { normalizeUserInput(it) }
                ?: if (app.equals("search", ignoreCase = true)) START_PAGE_URL else "https://cn.bing.com"
            loadUrlIntoActiveTabLocked(target)
        }
    }

    override fun focusedWindowInfo(): JsonObject {
        val active = tabs.getOrNull(activeTabIndex)
        return buildJsonObject {
            put("id", "${botId}_tab_${active?.id ?: 0}")
            put("title", active?.title ?: "QuayBot 内置浏览器")
            put("app", "chrome")
            put("url", active?.url ?: START_PAGE_URL)
        }
    }

    override fun listWindowsInfo(): List<JsonObject> = tabs.mapIndexed { idx, tab ->
        buildJsonObject {
            put("id", "${botId}_tab_${tab.id}")
            put("tab_id", tab.id)
            put("title", if (tab.url == START_PAGE_URL || tab.title == START_PAGE_URL) "新标签页" else tab.title)
            put("app", "chrome")
            put("url", if (tab.url == START_PAGE_URL) "" else tab.url)
            put("focused", idx == activeTabIndex)
        }
    }

    // ---- 结构化语义 DOM 自动化（供 mcp__browser__* 零坐标偏差调用） ----

    private val domJson = Json { ignoreUnknownKeys = true }

    private fun evalJsJson(js: String, timeoutMs: Long = 4_500L): JsonObject? {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return buildJsonObject { put("ok", false); put("error", "evalJsJson must not run on main thread") }
        }
        val latch = CountDownLatch(1)
        val resultRef = AtomicReference<String?>(null)
        mainHandler.post {
            val wv = webView
            if (wv == null || !alive.get()) {
                latch.countDown()
                return@post
            }
            runCatching {
                wv.evaluateJavascript(js) { raw ->
                    resultRef.set(raw)
                    latch.countDown()
                }
            }.onFailure {
                latch.countDown()
            }
        }
        if (!latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
            return buildJsonObject { put("ok", false); put("error", "js_eval_timeout") }
        }
        val raw = resultRef.get()?.trim() ?: return null
        if (raw.isEmpty() || raw == "null" || raw == "undefined") return null
        return runCatching {
            val first = domJson.parseToJsonElement(raw)
            when {
                first is JsonObject -> first
                first is JsonPrimitive && first.isString -> {
                    val inner = first.content.trim()
                    if (inner.startsWith("{")) domJson.parseToJsonElement(inner).jsonObject
                    else buildJsonObject { put("ok", true); put("value", inner) }
                }
                else -> buildJsonObject { put("ok", true); put("value", first.toString()) }
            }
        }.getOrNull()
    }

    override fun browserSnapshot(maxElements: Int, maxTextChars: Int): JsonObject {
        val lim = maxElements.coerceIn(10, 150)
        val txtLim = maxTextChars.coerceIn(200, 12_000)
        val js = """
            (function(){
              var lim = $lim, txtLim = $txtLim;
              var q = 'a[href],button,input:not([type="hidden"]),textarea,select,[role="button"],[role="link"],[role="tab"],[role="textbox"],[role="searchbox"],[role="combobox"],[role="checkbox"],[role="radio"],[role="switch"],[role="menuitem"],[contenteditable="true"],[onclick]';
              var nodes = document.querySelectorAll(q);
              var elems = [];
              var idx = 0;
              var vw = window.innerWidth || 1, vh = window.innerHeight || 1;
              for (var i = 0; i < nodes.length && elems.length < lim; i++) {
                var el = nodes[i];
                var rect = el.getBoundingClientRect();
                if (!rect || rect.width < 2 || rect.height < 2) continue;
                var cs = window.getComputedStyle(el);
                if (!cs || cs.visibility === 'hidden' || cs.display === 'none' || parseFloat(cs.opacity) === 0) continue;
                var inView = rect.bottom >= -40 && rect.top <= vh + 120 && rect.right >= 0 && rect.left <= vw + 40;
                if (!inView && elems.length >= Math.floor(lim * 0.7)) continue;
                idx++;
                var ref = 'e' + idx;
                try { el.setAttribute('data-qbot-ref', ref); } catch(e) {}
                var tag = (el.tagName || '').toLowerCase();
                var text = (el.innerText || el.textContent || el.getAttribute('aria-label') || el.getAttribute('title') || '').replace(/\s+/g, ' ').trim().slice(0, 80);
                var val = (tag === 'input' || tag === 'textarea' || tag === 'select') ? (el.type === 'password' ? (el.value ? '***' : '') : String(el.value || '').slice(0, 60)) : '';
                var ph = el.getAttribute('placeholder') || '';
                var href = tag === 'a' ? (el.getAttribute('href') || '').slice(0, 120) : '';
                var cx = Math.round(((rect.left + rect.width / 2) / vw) * $width);
                var cy = Math.round(((rect.top + rect.height / 2) / vh) * $height);
                elems.push({
                  ref: ref,
                  tag: tag,
                  type: el.getAttribute('type') || '',
                  role: el.getAttribute('role') || '',
                  text: text,
                  placeholder: ph.slice(0, 50),
                  value: val,
                  href: href,
                  x: cx,
                  y: cy,
                  in_view: rect.bottom >= 0 && rect.top <= vh
                });
              }
              var bodyText = ((document.body && document.body.innerText) || '').replace(/\n{3,}/g, '\n\n').trim().slice(0, txtLim);
              return JSON.stringify({
                ok: true,
                url: location.href,
                title: document.title || '',
                ready_state: document.readyState || '',
                scroll_y: Math.round(window.scrollY || 0),
                scroll_height: Math.round((document.documentElement && document.documentElement.scrollHeight) || 0),
                viewport_w: Math.round(vw),
                viewport_h: Math.round(vh),
                elements: elems,
                text_excerpt: bodyText
              });
            })();
        """.trimIndent()
        val dom = evalJsJson(js) ?: buildJsonObject { put("ok", false); put("error", "snapshot_failed") }
        val active = tabs.getOrNull(activeTabIndex)
        return buildJsonObject {
            for ((k, v) in dom) put(k, v)
            put("desktop_mode", desktopMode)
            put("loading_progress", loadingProgress)
            put("can_go_back", uiState.value.canGoBack)
            put("can_go_forward", uiState.value.canGoForward)
            put("active_tab_id", active?.id ?: 0)
            put("tabs", buildJsonArray { listWindowsInfo().forEach { add(it) } })
        }
    }

    override fun browserClickElement(ref: String?, selector: String?, text: String?): JsonObject {
        val refLit = jsStringLiteral(ref?.trim().orEmpty())
        val selLit = jsStringLiteral(selector?.trim().orEmpty())
        val txtLit = jsStringLiteral(text?.trim().orEmpty())
        val js = """
            (function(){
              var ref = $refLit, sel = $selLit, txt = $txtLit;
              var el = null;
              if (ref) el = document.querySelector('[data-qbot-ref="' + ref.replace(/"/g, '') + '"]');
              if (!el && sel) { try { el = document.querySelector(sel); } catch(e) { return JSON.stringify({ok:false,error:'invalid_selector:' + e.message}); } }
              if (!el && txt) {
                var low = txt.toLowerCase();
                var all = document.querySelectorAll('a,button,input[type="submit"],input[type="button"],[role="button"],[role="link"],[role="tab"],[onclick],label,span,div');
                var partial = null;
                for (var i = 0; i < all.length; i++) {
                  var n = all[i];
                  var r = n.getBoundingClientRect();
                  if (!r || r.width < 2 || r.height < 2) continue;
                  var t = (n.innerText || n.textContent || n.getAttribute('aria-label') || n.value || '').replace(/\s+/g, ' ').trim();
                  if (!t) continue;
                  if (t.toLowerCase() === low) { el = n; break; }
                  if (!partial && t.toLowerCase().indexOf(low) >= 0 && t.length <= txt.length + 40) partial = n;
                }
                if (!el) el = partial;
              }
              if (!el) return JSON.stringify({ok:false,error:'element_not_found',ref:ref,selector:sel,text:txt});
              try { el.scrollIntoView({block:'center',inline:'center',behavior:'instant'}); } catch(e) { try { el.scrollIntoView(true); } catch(_) {} }
              var rect = el.getBoundingClientRect();
              var vw = window.innerWidth || 1, vh = window.innerHeight || 1;
              var rx = Math.max(0, Math.min(1, (rect.left + rect.width / 2) / vw));
              var ry = Math.max(0, Math.min(1, (rect.top + rect.height / 2) / vh));
              try { el.focus(); } catch(e) {}
              try { el.click(); } catch(e) {}
              return JSON.stringify({
                ok: true,
                tag: (el.tagName || '').toLowerCase(),
                text: (el.innerText || el.textContent || el.getAttribute('aria-label') || '').replace(/\s+/g, ' ').trim().slice(0, 80),
                rx: rx,
                ry: ry,
                url: location.href
              });
            })();
        """.trimIndent()
        val res = evalJsJson(js) ?: return buildJsonObject { put("ok", false); put("error", "click_eval_failed") }
        val ok = res["ok"]?.jsonPrimitive?.content == "true"
        if (ok) {
            val rx = res["rx"]?.jsonPrimitive?.doubleOrNull ?: 0.5
            val ry = res["ry"]?.jsonPrimitive?.doubleOrNull ?: 0.5
            val lx = (rx * width).roundToInt().coerceIn(0, width)
            val ly = (ry * height).roundToInt().coerceIn(0, height)
            runOnMainSync(timeoutMs = 1_500L) {
                recordAgentPulseLocked(lx, ly, "语义点击")
                triggerFrameUpdateLocked()
            }
        }
        return res
    }

    override fun browserFillElement(
        ref: String?,
        selector: String?,
        value: String,
        clear: Boolean,
        pressEnter: Boolean,
    ): JsonObject {
        val refLit = jsStringLiteral(ref?.trim().orEmpty())
        val selLit = jsStringLiteral(selector?.trim().orEmpty())
        val valLit = jsStringLiteral(value)
        val js = """
            (function(){
              var ref = $refLit, sel = $selLit, val = $valLit, doClear = ${if (clear) "true" else "false"}, doEnter = ${if (pressEnter) "true" else "false"};
              var el = null;
              if (ref) el = document.querySelector('[data-qbot-ref="' + ref.replace(/"/g, '') + '"]');
              if (!el && sel) { try { el = document.querySelector(sel); } catch(e) { return JSON.stringify({ok:false,error:'invalid_selector:' + e.message}); } }
              if (!el) el = document.activeElement;
              if (!el || el === document.body || el === document.documentElement) {
                el = document.querySelector('input:not([type="hidden"]):not([disabled]),textarea:not([disabled]),[contenteditable="true"]');
              }
              if (!el) return JSON.stringify({ok:false,error:'input_not_found'});
              try { el.scrollIntoView({block:'center',inline:'center',behavior:'instant'}); } catch(e) {}
              try { el.focus(); } catch(e) {}
              var tag = (el.tagName || '').toUpperCase();
              if (tag === 'INPUT' || tag === 'TEXTAREA') {
                var proto = tag === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
                var setter = Object.getOwnPropertyDescriptor(proto, 'value')?.set;
                var next = doClear ? val : (String(el.value || '') + val);
                if (setter) setter.call(el, next); else el.value = next;
                el.dispatchEvent(new Event('input', { bubbles: true }));
                el.dispatchEvent(new Event('change', { bubbles: true }));
              } else if (tag === 'SELECT') {
                el.value = val;
                el.dispatchEvent(new Event('change', { bubbles: true }));
              } else if (el.isContentEditable) {
                if (doClear) el.textContent = val; else el.textContent = (el.textContent || '') + val;
                el.dispatchEvent(new Event('input', { bubbles: true }));
              } else {
                return JSON.stringify({ok:false,error:'not_editable_element',tag:tag.toLowerCase()});
              }
              if (doEnter) {
                el.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true }));
                el.dispatchEvent(new KeyboardEvent('keypress', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true }));
                el.dispatchEvent(new KeyboardEvent('keyup', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true }));
                if (el.form) { try { el.form.requestSubmit ? el.form.requestSubmit() : el.form.submit(); } catch(e) {} }
              }
              var rect = el.getBoundingClientRect();
              var vw = window.innerWidth || 1, vh = window.innerHeight || 1;
              return JSON.stringify({
                ok: true,
                tag: tag.toLowerCase(),
                length: val.length,
                rx: Math.max(0, Math.min(1, (rect.left + rect.width / 2) / vw)),
                ry: Math.max(0, Math.min(1, (rect.top + rect.height / 2) / vh)),
                url: location.href
              });
            })();
        """.trimIndent()
        val res = evalJsJson(js) ?: return buildJsonObject { put("ok", false); put("error", "fill_eval_failed") }
        if (res["ok"]?.jsonPrimitive?.content == "true") {
            val rx = res["rx"]?.jsonPrimitive?.doubleOrNull ?: 0.5
            val ry = res["ry"]?.jsonPrimitive?.doubleOrNull ?: 0.5
            runOnMainSync(timeoutMs = 1_500L) {
                recordAgentPulseLocked((rx * width).roundToInt(), (ry * height).roundToInt(), "填写表单")
                triggerFrameUpdateLocked()
            }
        }
        return res
    }

    override fun browserExtract(mode: String, selector: String?, script: String?, maxChars: Int): JsonObject {
        val lim = maxChars.coerceIn(200, 20_000)
        val selLit = jsStringLiteral(selector?.trim().orEmpty())
        val normMode = mode.trim().lowercase()
        val js = when (normMode) {
            "links" -> """
                (function(){
                  var root = $selLit ? document.querySelector($selLit) : document;
                  if (!root) return JSON.stringify({ok:false,error:'selector_not_found'});
                  var links = [];
                  var list = root.querySelectorAll('a[href]');
                  for (var i = 0; i < list.length && links.length < 80; i++) {
                    var a = list[i];
                    var txt = (a.innerText || a.textContent || '').replace(/\s+/g, ' ').trim().slice(0, 100);
                    var href = a.href || a.getAttribute('href') || '';
                    if (href && !href.startsWith('javascript:')) links.push({ text: txt, href: href.slice(0, 240) });
                  }
                  return JSON.stringify({ ok: true, mode: 'links', url: location.href, title: document.title || '', links: links });
                })();
            """.trimIndent()
            "eval" -> {
                val userCode = script?.trim().orEmpty()
                if (userCode.isEmpty()) return buildJsonObject { put("ok", false); put("error", "script_required") }
                """
                    (function(){
                      try {
                        var out = (function(){ $userCode })();
                        var str = typeof out === 'string' ? out : JSON.stringify(out);
                        return JSON.stringify({ ok: true, mode: 'eval', url: location.href, content: String(str || '').slice(0, $lim) });
                      } catch(e) {
                        return JSON.stringify({ ok: false, mode: 'eval', error: String(e && e.message || e) });
                      }
                    })();
                """.trimIndent()
            }
            else -> """
                (function(){
                  var root = $selLit ? document.querySelector($selLit) : (document.querySelector('main,article,[role="main"]') || document.body);
                  if (!root) return JSON.stringify({ok:false,error:'selector_not_found'});
                  var txt = (root.innerText || root.textContent || '').replace(/\n{3,}/g, '\n\n').trim().slice(0, $lim);
                  return JSON.stringify({ ok: true, mode: 'text', url: location.href, title: document.title || '', content: txt });
                })();
            """.trimIndent()
        }
        return evalJsJson(js, timeoutMs = 5_000L) ?: buildJsonObject { put("ok", false); put("error", "extract_failed") }
    }

    override fun browserWaitFor(text: String?, selector: String?, timeoutMs: Long): JsonObject {
        val wantText = text?.trim().orEmpty()
        val wantSel = selector?.trim().orEmpty()
        val deadline = SystemClock.uptimeMillis() + timeoutMs.coerceIn(500L, 25_000L)
        val txtLit = jsStringLiteral(wantText.lowercase())
        val selLit = jsStringLiteral(wantSel)
        while (SystemClock.uptimeMillis() <= deadline) {
            val probe = evalJsJson(
                """
                    (function(){
                      var t = $txtLit, s = $selLit;
                      var ready = document.readyState === 'complete' || document.readyState === 'interactive';
                      var selOk = !s || !!document.querySelector(s);
                      var txtOk = !t || ((document.body && document.body.innerText) || '').toLowerCase().indexOf(t) >= 0;
                      return JSON.stringify({ ok: true, matched: (s || t) ? (selOk && txtOk) : ready, ready_state: document.readyState, url: location.href, title: document.title || '' });
                    })();
                """.trimIndent(),
                timeoutMs = 2_000L,
            )
            if (probe?.get("matched")?.jsonPrimitive?.content == "true") {
                return probe
            }
            Thread.sleep(250L)
        }
        return buildJsonObject {
            put("ok", true)
            put("matched", false)
            put("timeout", true)
            put("url", uiState.value.url)
            put("title", uiState.value.title)
        }
    }

    override fun browserTabControl(action: String, url: String?, tabId: Int?): JsonObject {
        when (action.trim().lowercase()) {
            "new" -> newTab(url?.takeIf { it.isNotBlank() } ?: START_PAGE_URL)
            "switch" -> if (tabId != null) switchTab(tabId)
            "close" -> {
                val target = tabId ?: tabs.getOrNull(activeTabIndex)?.id
                if (target != null) closeTab(target)
            }
            "back" -> goBack()
            "forward" -> goForward()
            "reload" -> reload()
            "toggle_desktop" -> toggleDesktopMode()
            "list" -> Unit
            else -> return buildJsonObject { put("ok", false); put("error", "unknown_tab_action:$action") }
        }
        return buildJsonObject {
            put("ok", true)
            put("action", action)
            put("desktop_mode", desktopMode)
            put("active_tab_id", tabs.getOrNull(activeTabIndex)?.id ?: 0)
            put("tabs", buildJsonArray { listWindowsInfo().forEach { add(it) } })
        }
    }

    // ---- 内部实现 ----

    private fun effectiveDisplayDpi(): Int {
        val hostDpi = runCatching { context.resources.displayMetrics.densityDpi }.getOrDefault(densityDpi)
        return hostDpi.coerceIn(160, 640)
    }

    private fun createOffscreenWebContext(): Context {
        // 关键：保持与主屏一致的 densityDpi，避免 WebView 从后台 VirtualDisplay Reparent 到主屏 Activity 时
        // 因 160dpi vs 480dpi（1/3 比例）导致 Chromium 视口缩在左上角。
        return context
    }

    private fun ensureReaderThreadLocked() {
        if (readerThread == null || readerThread?.isAlive != true) {
            val ht = HandlerThread("botbrowser-img-$botId").apply { start() }
            readerThread = ht
            readerHandler = Handler(ht.looper)
        }
    }

    private fun attachOffscreenDisplayLocked() {
        if (displayAttached.get() && virtualDisplay != null && presentation != null) return
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        reader.setOnImageAvailableListener({ r ->
            synchronized(readerLock) {
                if (!displayAttached.get() || imageReader !== r) return@setOnImageAvailableListener
                val img = runCatching { r.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
                try {
                    val plane = img.planes.firstOrNull() ?: return@setOnImageAvailableListener
                    val pixelStride = plane.pixelStride
                    val rowStride = plane.rowStride
                    val rowPadding = rowStride - pixelStride * width
                    val bufWidth = width + (if (pixelStride > 0) rowPadding / pixelStride else 0)
                    val fullBmp = Bitmap.createBitmap(bufWidth, height, Bitmap.Config.ARGB_8888)
                    fullBmp.copyPixelsFromBuffer(plane.buffer)
                    val finalBmp = if (bufWidth == width) {
                        fullBmp
                    } else {
                        val cropped = Bitmap.createBitmap(fullBmp, 0, 0, width, height)
                        fullBmp.recycle()
                        cropped
                    }
                    val now = SystemClock.uptimeMillis()
                    lastHardwareFrameAtMs.set(now)
                    lastFrameAtMs.set(now)
                    updateLatestBitmap(finalBmp)
                    frameListener.get()?.invoke()
                } catch (e: Exception) {
                    Log.w(TAG, "ImageReader frame copy failed ($botId): ${e.message}")
                } finally {
                    runCatching { img.close() }
                }
            }
        }, readerHandler)

        val vd = dm.createVirtualDisplay(
            "quaybot_browser_$botId",
            width,
            height,
            effectiveDisplayDpi(),
            reader.surface,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY,
        )
        val pres = BotBrowserPresentation(context, vd.display)
        val host = FrameLayout(pres.context).apply {
            setBackgroundColor(Color.parseColor("#0E1117"))
            layoutParams = ViewGroup.LayoutParams(width, height)
        }
        pres.setContentView(host)
        runCatching { pres.show() }
            .onFailure { Log.w(TAG, "Presentation.show failed for $botId: ${it.message}") }

        imageReader = reader
        virtualDisplay = vd
        presentation = pres
        offscreenHost = host
        displayAttached.set(true)
    }

    private fun detachOffscreenDisplayLocked() {
        synchronized(readerLock) {
            displayAttached.set(false)
            offscreenHost?.removeAllViews()
            offscreenHost = null
            runCatching { presentation?.dismiss() }
            presentation = null
            runCatching { virtualDisplay?.release() }
            virtualDisplay = null
            runCatching { imageReader?.close() }
            imageReader = null
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun ensureWebViewCreatedLocked(): WebView {
        webView?.let { return it }
        val wrapper = MutableContextWrapper(createOffscreenWebContext())
        webViewContextWrapper = wrapper
        val wv = WebView(wrapper).apply {
            isFocusable = true
            isFocusableInTouchMode = true
            setBackgroundColor(Color.WHITE)
            tryApplyWebViewMultiProfile(this, "bot_$botId")
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                useWideViewPort = true
                loadWithOverviewMode = true
                setSupportZoom(true)
                builtInZoomControls = true
                displayZoomControls = false
                setSupportMultipleWindows(false)
                javaScriptCanOpenWindowsAutomatically = true
                mediaPlaybackRequiresUserGesture = true
                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                textZoom = 100
                cacheMode = WebSettings.LOAD_DEFAULT
            }
            applyUserAgentAndViewportLocked(this)
            runCatching { CookieManager.getInstance().setAcceptThirdPartyCookies(this, true) }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val scheme = request?.url?.scheme?.lowercase().orEmpty()
                    // 拦截外部 App 唤起协议（如 baiduboxapp://、zhihu://、intent://），防止网页跳入 ERR_UNKNOWN_URL_SCHEME；
                    // 所有 http/https/about/data/blob/javascript 仍返回 false 交由 Chromium 原生处理。
                    if (scheme.isNotEmpty() && scheme !in setOf("http", "https", "about", "data", "blob", "javascript")) {
                        return true
                    }
                    return false
                }
                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    val resolved = url?.takeIf { it.isNotBlank() } ?: return
                    tabs.getOrNull(activeTabIndex)?.let { tab ->
                        tab.url = resolved
                    }
                    loadingProgress = 15
                    publishUiStateLocked()
                }
                override fun onPageFinished(view: WebView?, url: String?) {
                    val resolved = url?.takeIf { it.isNotBlank() } ?: tabs.getOrNull(activeTabIndex)?.url ?: START_PAGE_URL
                    val title = view?.title?.takeIf { it.isNotBlank() }
                        ?: if (resolved == START_PAGE_URL) "新标签页" else resolved
                    tabs.getOrNull(activeTabIndex)?.let { tab ->
                        tab.url = resolved
                        tab.title = title
                    }
                    loadingProgress = 100
                    publishUiStateLocked()
                    triggerFrameUpdateLocked()
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onReceivedTitle(view: WebView?, title: String?) {
                    if (!title.isNullOrBlank()) {
                        tabs.getOrNull(activeTabIndex)?.title = title
                        publishUiStateLocked()
                    }
                }
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    loadingProgress = newProgress.coerceIn(0, 100)
                    publishUiStateLocked()
                }
            }
            setDownloadListener { url, userAgent, _, _, _ ->
                if (!url.isNullOrBlank()) downloadToBotDirAsync(url, userAgent)
            }
        }
        webView = wv
        return wv
    }

    private fun applyUserAgentAndViewportLocked(wv: WebView) {
        val useDesktop = desktopMode || foregroundHost == null
        wv.settings.userAgentString = if (useDesktop) DESKTOP_UA else MOBILE_UA
        wv.settings.useWideViewPort = true
        wv.settings.loadWithOverviewMode = true
        wv.setInitialScale(0)
    }

    private fun detachWebViewFromParentLocked() {
        val wv = webView ?: return
        (wv.parent as? ViewGroup)?.removeView(wv)
    }

    private fun mountWebViewToOffscreenLocked() {
        val wv = webView ?: return
        val host = offscreenHost ?: return
        detachWebViewFromParentLocked()
        host.removeAllViews()
        host.addView(
            wv,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
    }

    private fun loadUrlIntoActiveTabLocked(url: String) {
        val wv = ensureWebViewCreatedLocked()
        if (tabs.isEmpty()) {
            tabs.add(TabEntry(nextTabId++, url, "加载中…"))
            activeTabIndex = 0
        }
        val tab = tabs[activeTabIndex]
        tab.url = url
        loadingProgress = 10
        if (url == START_PAGE_URL) {
            tab.title = "新标签页"
            wv.loadDataWithBaseURL(START_PAGE_URL, START_PAGE_HTML, "text/html", "utf-8", null)
        } else {
            wv.loadUrl(url)
        }
        publishUiStateLocked()
        triggerFrameUpdateLocked()
    }

    private fun normalizeUserInput(raw: String): String {
        val trimmed = raw.trim()
        return when {
            trimmed.isEmpty() || trimmed == START_PAGE_URL -> START_PAGE_URL
            trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true) -> trimmed
            !trimmed.contains(' ') && trimmed.contains('.') -> "https://$trimmed"
            else -> "$DEFAULT_SEARCH_BASE${URLEncoder.encode(trimmed, "UTF-8")}"
        }
    }

    private fun publishUiStateLocked(pulse: BotBrowserAgentPulse? = _uiState.value.lastAgentPulse) {
        val wv = webView
        val active = tabs.getOrNull(activeTabIndex)
        val liveUrl = active?.url ?: START_PAGE_URL
        _uiState.value = BotBrowserUiState(
            botId = botId,
            url = if (liveUrl == START_PAGE_URL) "" else liveUrl,
            title = active?.title ?: "新标签页",
            loadingProgress = loadingProgress,
            canGoBack = runCatching { wv?.canGoBack() == true }.getOrDefault(false),
            canGoForward = runCatching { wv?.canGoForward() == true }.getOrDefault(false),
            desktopMode = desktopMode,
            attachedToForeground = foregroundHost != null,
            tabs = tabs.mapIndexed { idx, t ->
                val cleanTitle = if (t.url == START_PAGE_URL || t.title == START_PAGE_URL) {
                    "新标签页"
                } else {
                    t.title.ifBlank { "新标签页" }
                }
                BotBrowserTabInfo(
                    id = t.id,
                    url = if (t.url == START_PAGE_URL) "" else t.url,
                    title = cleanTitle,
                    active = idx == activeTabIndex,
                )
            },
            lastAgentPulse = pulse,
        )
    }

    private fun recordAgentPulseLocked(logicalX: Int, logicalY: Int, label: String) {
        val rx = (logicalX.toFloat() / width.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
        val ry = (logicalY.toFloat() / height.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
        publishUiStateLocked(
            BotBrowserAgentPulse(rx = rx, ry = ry, label = label, timestampMs = System.currentTimeMillis()),
        )
    }

    private fun mapLogicalToViewCoords(wv: WebView, x: Int, y: Int): Pair<Float, Float> {
        val vw = wv.width.takeIf { it > 0 } ?: width
        val vh = wv.height.takeIf { it > 0 } ?: height
        val fx = (x.toFloat() / width.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f) * vw
        val fy = (y.toFloat() / height.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f) * vh
        return fx to fy
    }

    private fun obtainTouchEvent(downTime: Long, eventTime: Long, action: Int, x: Float, y: Float): MotionEvent =
        MotionEvent.obtain(downTime, eventTime, action, x, y, 0).apply {
            source = InputDevice.SOURCE_TOUCHSCREEN
        }

    private fun dispatchTapToWebView(wv: WebView, x: Float, y: Float) {
        wv.requestFocus()
        val now = SystemClock.uptimeMillis()
        val down = obtainTouchEvent(now, now, MotionEvent.ACTION_DOWN, x, y)
        val up = obtainTouchEvent(now, now + 24L, MotionEvent.ACTION_UP, x, y)
        wv.dispatchTouchEvent(down)
        wv.dispatchTouchEvent(up)
        down.recycle()
        up.recycle()
    }

    private fun triggerFrameUpdateLocked() {
        webView?.invalidate()
        if (foregroundHost == null && (!displayAttached.get() || lastHardwareFrameAtMs.get() == 0L)) {
            captureWebViewCanvasLocked()?.let { updateLatestBitmap(it) }
            frameListener.get()?.invoke()
        }
    }

    private fun captureWebViewCanvasLocked(): Bitmap? {
        val wv = webView ?: return null
        return runCatching {
            val srcW = wv.width.takeIf { it > 0 } ?: width
            val srcH = wv.height.takeIf { it > 0 } ?: height
            if (wv.width <= 0 || wv.height <= 0) {
                wv.measure(
                    View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
                )
                wv.layout(0, 0, width, height)
            }
            val raw = Bitmap.createBitmap(srcW, srcH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(raw)
            wv.draw(canvas)
            lastFrameAtMs.set(SystemClock.uptimeMillis())
            if (srcW == width && srcH == height) {
                raw
            } else {
                // 等比铺满目标宽高并从顶部居中裁剪，彻底避免竖屏 WebView 退出全屏时被非等比压扁变形
                val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                val outCanvas = Canvas(out)
                val scale = maxOf(width.toFloat() / srcW.toFloat(), height.toFloat() / srcH.toFloat())
                val drawW = srcW * scale
                val drawH = srcH * scale
                val dx = (width - drawW) * 0.5f
                val matrix = android.graphics.Matrix().apply {
                    setScale(scale, scale)
                    postTranslate(dx, 0f)
                }
                val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG or android.graphics.Paint.ANTI_ALIAS_FLAG)
                outCanvas.drawBitmap(raw, matrix, paint)
                raw.recycle()
                out
            }
        }.getOrNull()
    }

    private fun updateLatestBitmap(next: Bitmap) {
        latestBitmap.getAndSet(next)
    }

    private fun copyBitmapSafe(src: Bitmap): Bitmap? = runCatching {
        if (src.isRecycled) null else src.copy(Bitmap.Config.ARGB_8888, false)
    }.getOrNull()

    private fun destroyLocked() {
        alive.set(false)
        detachWebViewFromParentLocked()
        foregroundHost = null
        detachOffscreenDisplayLocked()
        val wv = webView
        webView = null
        webViewContextWrapper = null
        runCatching {
            wv?.apply {
                stopLoading()
                loadUrl("about:blank")
                clearHistory()
                removeAllViews()
                destroy()
            }
        }
        tabs.clear()
        runCatching { readerThread?.quitSafely() }
        readerThread = null
        readerHandler = null
        publishUiStateLocked(pulse = null)
    }

    private fun downloadToBotDirAsync(urlStr: String, userAgent: String?) {
        Thread({
            runCatching {
                downloadsDir.mkdirs()
                val rawName = urlStr.substringBefore('?').substringAfterLast('/').ifBlank { "download_${System.currentTimeMillis()}.bin" }
                val safeName = rawName.replace(Regex("[^A-Za-z0-9._-]"), "_").take(120)
                val dest = File(downloadsDir, safeName)
                val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15_000
                    readTimeout = 30_000
                    if (!userAgent.isNullOrBlank()) setRequestProperty("User-Agent", userAgent)
                }
                conn.inputStream.use { input ->
                    dest.outputStream().use { out -> input.copyTo(out) }
                }
                conn.disconnect()
            }
        }, "botbrowser-dl-$botId").start()
    }

    private fun tryApplyWebViewMultiProfile(wv: WebView, profileName: String) {
        runCatching {
            val featureCls = Class.forName("androidx.webkit.WebViewFeature")
            val isSupported = featureCls.getMethod("isFeatureSupported", String::class.java)
            val ok = isSupported.invoke(null, "MULTI_PROFILE") as? Boolean ?: false
            if (ok) {
                val compatCls = Class.forName("androidx.webkit.WebViewCompat")
                val setProfile = compatCls.getMethod("setProfile", WebView::class.java, String::class.java)
                setProfile.invoke(null, wv, profileName)
            }
        }
    }

    private fun runOnMainSync(timeoutMs: Long, block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
            return
        }
        val latch = CountDownLatch(1)
        var err: Throwable? = null
        mainHandler.post {
            try {
                block()
            } catch (t: Throwable) {
                err = t
            } finally {
                latch.countDown()
            }
        }
        latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        err?.let { Log.w(TAG, "Main thread op failed ($botId): ${it.message}") }
    }

    private fun jsStringLiteral(text: String): String {
        val sb = StringBuilder(text.length + 8)
        sb.append('"')
        for (ch in text) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> sb.append(ch)
            }
        }
        sb.append('"')
        return sb.toString()
    }

    private fun buildMetaState(combo: String): Int {
        var meta = 0
        if (combo.contains("ctrl+")) meta = meta or KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
        if (combo.contains("alt+")) meta = meta or KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON
        if (combo.contains("shift+")) meta = meta or KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
        return meta
    }

    private fun mapComboToKeyCode(combo: String): Int {
        val key = combo.substringAfterLast('+')
        return when (key) {
            "enter", "return" -> KeyEvent.KEYCODE_ENTER
            "tab" -> KeyEvent.KEYCODE_TAB
            "escape", "esc" -> KeyEvent.KEYCODE_ESCAPE
            "backspace" -> KeyEvent.KEYCODE_DEL
            "delete" -> KeyEvent.KEYCODE_FORWARD_DEL
            "space" -> KeyEvent.KEYCODE_SPACE
            "up", "arrowup" -> KeyEvent.KEYCODE_DPAD_UP
            "down", "arrowdown" -> KeyEvent.KEYCODE_DPAD_DOWN
            "left", "arrowleft" -> KeyEvent.KEYCODE_DPAD_LEFT
            "right", "arrowright" -> KeyEvent.KEYCODE_DPAD_RIGHT
            "home" -> KeyEvent.KEYCODE_MOVE_HOME
            "end" -> KeyEvent.KEYCODE_MOVE_END
            "pageup" -> KeyEvent.KEYCODE_PAGE_UP
            "pagedown" -> KeyEvent.KEYCODE_PAGE_DOWN
            else -> if (key.length == 1 && key[0] in 'a'..'z') {
                KeyEvent.KEYCODE_A + (key[0] - 'a')
            } else if (key.length == 1 && key[0] in '0'..'9') {
                KeyEvent.KEYCODE_0 + (key[0] - '0')
            } else {
                KeyEvent.KEYCODE_UNKNOWN
            }
        }
    }

    private class BotBrowserPresentation(context: Context, display: Display) : Presentation(context, display) {
        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
        }
    }
}
