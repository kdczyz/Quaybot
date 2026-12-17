package com.dsh.remote.ui.screens.chat

import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.dsh.remote.gateway.BotModeModels
import com.dsh.remote.gateway.TerminalReadyInfo
import com.dsh.remote.gateway.TerminalWsCallbacks
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicBoolean

private enum class TerminalPhase {
    STARTING,
    CONNECTED,
    EXITED,
    DISCONNECTED,
}

private data class TerminalColors(
    val background: Color,
    val header: Color,
    val border: Color,
    val text: Color,
    val muted: Color,
    val keyBg: Color,
    val keyBorder: Color,
    val keyBottom: Color,
    val keyText: Color,
    val accent: Color,
    val accentMuted: Color,
    val danger: Color,
    val errorBg: Color,
    val errorText: Color,
    val statusGreen: Color,
    val statusAmber: Color,
)

private fun terminalColors(light: Boolean): TerminalColors = if (light) {
    TerminalColors(
        background = Color(0xFFFFFFFF),
        header = Color(0xFFF6F8FA),
        border = Color(0xFFD0D7DE),
        text = Color(0xFF1F2328),
        muted = Color(0xFF57606A),
        keyBg = Color(0xFFFFFFFF),
        keyBorder = Color(0xFFD0D7DE),
        keyBottom = Color(0xFFAFB8C1),
        keyText = Color(0xFF1F2328),
        accent = Color(0xFF0969DA),
        accentMuted = Color(0xFFDDF4FF),
        danger = Color(0xFFCF222E),
        errorBg = Color(0xFFFFEBE9),
        errorText = Color(0xFFCF222E),
        statusGreen = Color(0xFF1A7F37),
        statusAmber = Color(0xFF9A6700),
    )
} else {
    TerminalColors(
        background = Color(0xFF0D1117),
        header = Color(0xFF161B22),
        border = Color(0xFF262C36),
        text = Color(0xFFE6EDF3),
        muted = Color(0xFF8B949E),
        keyBg = Color(0xFF21262D),
        keyBorder = Color(0xFF30363D),
        keyBottom = Color(0xFF010409),
        keyText = Color(0xFFE6EDF3),
        accent = Color(0xFF58A6FF),
        accentMuted = Color(0xFF1F3252),
        danger = Color(0xFFF85149),
        errorBg = Color(0xFF3A1414),
        errorText = Color(0xFFFCA5A5),
        statusGreen = Color(0xFF3FB950),
        statusAmber = Color(0xFFD29922),
    )
}

/**
 * 把 base64 的 UTF-8 文本安全地经 JS Bridge 送入终端；同时把用户下一次输入套上
 * 粘滞 Ctrl / Alt 修饰键（只对可打印单字符生效，避免破坏方向键等转义序列）。
 */
internal fun applyTerminalModifiers(
    data: String,
    ctrlArmed: Boolean,
    altArmed: Boolean,
): String {
    if (data.isEmpty()) return data
    var out = data
    if (ctrlArmed && out.length == 1) {
        val c = out[0]
        out = when {
            c in 'a'..'z' -> (c.code - 'a'.code + 1).toChar().toString()
            c in 'A'..'Z' -> (c.code - 'A'.code + 1).toChar().toString()
            c == ' ' || c == '@' -> "\u0000"
            c == '?' -> "\u007f"
            c.code in 0x40..0x5f -> (c.code and 0x1f).toChar().toString()
            else -> out
        }
    }
    if (altArmed) out = "\u001b$out"
    return out
}

/**
 * 侧边栏内的 Bot 工作区终端页。
 *
 * - xterm.js 负责完整 VT100/xterm-256color/TrueColor 渲染，放在本地 WebView 里离线运行；
 * - 网络层由宿主 OkHttp WebSocket 负责：直连 `/botmode/api/terminal/ws`，带 DSH 鉴权与 E2EE；
 * - 不启动、不依赖虚拟屏画面流；离开本页即关闭 WS 并结束对应 PTY 会话；
 * - 底部快捷键条参照 PC 终端键盘，深浅色跟随 DshTheme 实时切换。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun BotTerminalPage(
    bot: BotModeModels.BotInfo,
    onBack: () -> Unit,
    terminalStart: (suspend (String, Int, Int) -> Result<BotModeModels.BotTerminalSession>)?,
    terminalStop: (String, String?) -> Unit,
    openTerminalWs: ((String, String, Int, Int, TerminalWsCallbacks) -> Boolean)?,
    closeTerminalWs: () -> Unit,
    sendTerminalInput: (String) -> Boolean,
    sendTerminalResize: (Int, Int) -> Boolean,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val light = DshTheme.isLight
    val fontSize = DshTheme.terminalFontSizeSp.coerceIn(10f, 20f)
    val colors = remember(light) { terminalColors(light) }

    val currentTerminalStop by rememberUpdatedState(terminalStop)
    val currentCloseTerminalWs by rememberUpdatedState(closeTerminalWs)
    val currentOpenTerminalWs by rememberUpdatedState(openTerminalWs)
    val currentTerminalStart by rememberUpdatedState(terminalStart)
    val currentSendTerminalInput by rememberUpdatedState(sendTerminalInput)
    val currentSendTerminalResize by rememberUpdatedState(sendTerminalResize)
    val currentOnBack by rememberUpdatedState(onBack)

    val runtime = remember(bot.id) { TerminalRuntime(context) }
    var phase by remember(bot.id) { mutableStateOf(TerminalPhase.STARTING) }
    var statusDetail by remember(bot.id) { mutableStateOf("连接中…") }
    var errorText by remember(bot.id) { mutableStateOf<String?>(null) }
    var cwd by remember(bot.id) { mutableStateOf("") }
    var exitCode by remember(bot.id) { mutableStateOf<Int?>(null) }
    var oscTitle by remember(bot.id) { mutableStateOf("") }
    var dims by remember(bot.id) { mutableStateOf(100 to 30) }

    fun stopCurrentSession() {
        runtime.generation++
        val sid = runtime.sessionId
        runtime.sessionId = null
        if (!sid.isNullOrBlank()) currentTerminalStop(bot.id, sid)
        currentCloseTerminalWs()
        runtime.clearPendingInput()
        runtime.clearOutputQueue()
    }

    fun startTerminalSession(cols: Int, rows: Int) {
        if (runtime.disposed) return
        stopCurrentSession()
        val gen = runtime.generation
        runtime.cols = cols
        runtime.rows = rows
        phase = TerminalPhase.STARTING
        statusDetail = "连接中…"
        errorText = null
        exitCode = null
        cwd = ""

        scope.launch {
            val startResult = currentTerminalStart?.invoke(bot.id, cols, rows)
                ?: Result.failure(IllegalStateException("终端通道未就绪"))
            startResult.onSuccess { session ->
                if (runtime.disposed || runtime.generation != gen) {
                    currentTerminalStop(bot.id, session.sessionId)
                    return@onSuccess
                }
                runtime.sessionId = session.sessionId
                if (session.cwd.isNotBlank()) cwd = session.cwd
                val callbacks = TerminalWsCallbacks(
                    onData = { data -> runtime.postOutput(gen, data) },
                    onReady = { ready: TerminalReadyInfo ->
                        runtime.handler.post {
                            if (runtime.disposed || runtime.generation != gen) return@post
                            if (ready.cwd.isNotBlank()) cwd = ready.cwd
                            if (ready.cols > 0 && ready.rows > 0) {
                                runtime.cols = ready.cols
                                runtime.rows = ready.rows
                                dims = ready.cols to ready.rows
                            }
                            phase = TerminalPhase.CONNECTED
                            statusDetail = "运行中"
                            errorText = null
                            runtime.flushPendingInput()
                            currentSendTerminalResize(runtime.cols, runtime.rows)
                        }
                    },
                    onExit = { code, _ ->
                        runtime.handler.post {
                            if (runtime.disposed || runtime.generation != gen) return@post
                            exitCode = code
                            runtime.sessionId = null
                            phase = TerminalPhase.EXITED
                            statusDetail = if (code != null) "已退出 ($code)" else "已退出"
                        }
                    },
                    onState = { open ->
                        runtime.handler.post {
                            if (runtime.disposed || runtime.generation != gen) return@post
                            if (open) {
                                if (phase != TerminalPhase.EXITED) {
                                    phase = TerminalPhase.CONNECTED
                                    statusDetail = "运行中"
                                }
                                errorText = null
                                runtime.flushPendingInput()
                                currentSendTerminalResize(runtime.cols, runtime.rows)
                            } else if (phase != TerminalPhase.EXITED) {
                                phase = TerminalPhase.DISCONNECTED
                                statusDetail = "已断开"
                            }
                        }
                    },
                    onError = { message ->
                        runtime.handler.post {
                            if (runtime.disposed || runtime.generation != gen) return@post
                            errorText = message
                            if (phase == TerminalPhase.CONNECTED || phase == TerminalPhase.STARTING) {
                                phase = TerminalPhase.DISCONNECTED
                                statusDetail = "已断开"
                            }
                        }
                    },
                )
                val opened = currentOpenTerminalWs?.invoke(
                    bot.id,
                    session.sessionId,
                    cols,
                    rows,
                    callbacks,
                ) ?: false
                if (!opened) {
                    if (runtime.generation == gen && !runtime.disposed) {
                        phase = TerminalPhase.DISCONNECTED
                        statusDetail = "已断开"
                        errorText = "终端连接建立失败"
                    }
                    currentTerminalStop(bot.id, session.sessionId)
                    if (runtime.sessionId == session.sessionId) runtime.sessionId = null
                }
            }.onFailure { err ->
                if (runtime.generation == gen && !runtime.disposed) {
                    phase = TerminalPhase.DISCONNECTED
                    statusDetail = "已断开"
                    errorText = err.message ?: "终端启动失败"
                }
            }
        }
    }

    fun restartSession() {
        if (runtime.disposed) return
        stopCurrentSession()
        runtime.ctrlArmed = false
        runtime.altArmed = false
        phase = TerminalPhase.STARTING
        statusDetail = "连接中…"
        errorText = null
        exitCode = null
        cwd = ""
        oscTitle = ""
        runtime.resetAndReady()
    }

    fun pasteFromClipboard() {
        runtime.consumeModifiers()
        val text = runCatching {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            val clip = cm?.primaryClip ?: return@runCatching ""
            if (clip.itemCount <= 0) "" else clip.getItemAt(0).coerceToText(context).toString()
        }.getOrDefault("")
        if (text.isNotEmpty()) runtime.paste(text)
    }

    SideEffect {
        runtime.themeLight = light
        runtime.themeFontSize = fontSize
        runtime.inputSink = { data -> currentSendTerminalInput(data) }
        runtime.resizeSink = { cols, rows -> currentSendTerminalResize(cols, rows) }
        runtime.onWebReady = { cols, rows ->
            runtime.cols = cols
            runtime.rows = rows
            dims = cols to rows
            startTerminalSession(cols, rows)
        }
        runtime.flushPendingReady()
        runtime.onTitle = { title -> oscTitle = title }
        runtime.onLink = { url ->
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            }
        }
        runtime.onWebError = { message ->
            errorText = message
            if (phase != TerminalPhase.EXITED) {
                phase = TerminalPhase.DISCONNECTED
                statusDetail = "终端初始化失败"
            }
        }
    }

    LaunchedEffect(light, fontSize) {
        runtime.themeLight = light
        runtime.themeFontSize = fontSize
        runtime.applyTheme()
        runtime.webView?.setBackgroundColor(colors.background.toArgbCompat())
    }

    LaunchedEffect(phase, bot.id) {
        if (phase == TerminalPhase.STARTING) {
            delay(12_000)
            if (phase == TerminalPhase.STARTING) {
                phase = TerminalPhase.DISCONNECTED
                statusDetail = "连接超时"
                errorText = "终端连接超时，请确认宿主已启用终端服务"
            }
        }
    }

    DisposableEffect(bot.id) {
        onDispose {
            runtime.disposed = true
            runtime.generation++
            val sid = runtime.sessionId
            runtime.sessionId = null
            currentCloseTerminalWs()
            if (!sid.isNullOrBlank()) currentTerminalStop(bot.id, sid)
            runtime.dispose()
        }
    }

    val statusColor = when (phase) {
        TerminalPhase.CONNECTED -> colors.statusGreen
        TerminalPhase.STARTING -> colors.statusAmber
        else -> colors.danger
    }
    val titleText = oscTitle.ifBlank { "终端 · ${bot.name}" }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .windowInsetsPadding(WindowInsets.statusBars)
            .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime)),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
                .background(colors.header)
                .padding(start = 4.dp, end = 6.dp),
        ) {
            IconButton(
                onClick = { currentOnBack() },
                modifier = Modifier.size(38.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "返回 Bot 资料",
                    tint = colors.text,
                    modifier = Modifier.size(20.dp),
                )
            }
            Icon(
                imageVector = Icons.Filled.Terminal,
                contentDescription = null,
                tint = colors.muted,
                modifier = Modifier.size(17.dp),
            )
            Spacer(Modifier.width(7.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = titleText,
                    color = colors.text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = cwd.ifBlank { bot.name },
                    color = colors.muted,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 4.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(6.5.dp)
                        .clip(CircleShape)
                        .background(statusColor),
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = statusDetail,
                    color = colors.muted,
                    fontSize = 10.5.sp,
                    maxLines = 1,
                )
            }
            IconButton(
                onClick = { runtime.clearTerm() },
                modifier = Modifier.size(34.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Clear,
                    contentDescription = "清屏",
                    tint = colors.muted,
                    modifier = Modifier.size(17.dp),
                )
            }
            IconButton(
                onClick = { restartSession() },
                modifier = Modifier.size(34.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Refresh,
                    contentDescription = "重启终端",
                    tint = colors.muted,
                    modifier = Modifier.size(17.dp),
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(colors.border),
        )

        if (!errorText.isNullOrBlank() || phase == TerminalPhase.EXITED || phase == TerminalPhase.DISCONNECTED) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.errorBg)
                    .padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
            ) {
                Text(
                    text = errorText?.takeIf { it.isNotBlank() }
                        ?: if (phase == TerminalPhase.EXITED) statusDetail else "终端连接已断开",
                    color = colors.errorText,
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(colors.danger.copy(alpha = 0.16f))
                        .border(1.dp, colors.danger.copy(alpha = 0.55f), RoundedCornerShape(6.dp))
                        .clickable { restartSession() }
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = "重启",
                        color = colors.errorText,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(colors.background),
        ) {
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.allowFileAccess = true
                        @Suppress("DEPRECATION")
                        settings.allowFileAccessFromFileURLs = true
                        settings.setSupportZoom(false)
                        settings.builtInZoomControls = false
                        settings.displayZoomControls = false
                        settings.mediaPlaybackRequiresUserGesture = false
                        setBackgroundColor(colors.background.toArgbCompat())
                        isVerticalScrollBarEnabled = false
                        isHorizontalScrollBarEnabled = false
                        overScrollMode = View.OVER_SCROLL_NEVER
                        addJavascriptInterface(DshTerminalBridge(runtime), "DshTerminal")
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?,
                            ): Boolean {
                                val url = request?.url?.toString().orEmpty()
                                if (url.startsWith("http://") || url.startsWith("https://")) {
                                    runCatching {
                                        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                    }
                                    return true
                                }
                                return false
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                runtime.applyTheme()
                                runtime.ensureReady()
                            }
                        }
                        webChromeClient = object : WebChromeClient() {
                            override fun onConsoleMessage(
                                consoleMessage: android.webkit.ConsoleMessage?,
                            ): Boolean {
                                if (consoleMessage != null &&
                                    consoleMessage.messageLevel() == android.webkit.ConsoleMessage.MessageLevel.ERROR
                                ) {
                                    Log.w(
                                        "BotTerminal",
                                        "console: ${consoleMessage.message()} @${consoleMessage.sourceId()}:${consoleMessage.lineNumber()}",
                                    )
                                }
                                return true
                            }
                        }
                        runtime.attachWebView(this)
                        loadUrl("file:///android_asset/terminal/index.html")
                    }
                },
                update = { view ->
                    runtime.attachWebView(view)
                    view.setBackgroundColor(colors.background.toArgbCompat())
                },
                modifier = Modifier
                    .fillMaxSize()
                    .background(colors.background),
            )

            if (phase == TerminalPhase.STARTING) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(start = 12.dp, top = 10.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(colors.header.copy(alpha = 0.94f))
                        .border(1.dp, colors.border, RoundedCornerShape(999.dp))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                ) {
                    CircularProgressIndicator(
                        color = colors.accent,
                        strokeWidth = 1.8.dp,
                        modifier = Modifier.size(11.dp),
                    )
                    Text(
                        text = "正在连接终端…",
                        color = colors.muted,
                        fontSize = 10.5.sp,
                    )
                }
            }
        }

        TerminalShortcutBar(
            colors = colors,
            ctrlArmed = runtime.ctrlArmed,
            altArmed = runtime.altArmed,
            onToggleCtrl = { runtime.ctrlArmed = !runtime.ctrlArmed },
            onToggleAlt = { runtime.altArmed = !runtime.altArmed },
            onKey = { sequence ->
                runtime.consumeModifiers()
                runtime.sendInput(sequence)
            },
            onPaste = { pasteFromClipboard() },
            onKeyboard = { runtime.focusAndShowKeyboard() },
        )
    }
}

@Composable
private fun TerminalShortcutBar(
    colors: TerminalColors,
    ctrlArmed: Boolean,
    altArmed: Boolean,
    onToggleCtrl: () -> Unit,
    onToggleAlt: () -> Unit,
    onKey: (String) -> Unit,
    onPaste: () -> Unit,
    onKeyboard: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().background(colors.header)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(colors.border),
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(start = 9.dp, end = 9.dp, top = 7.dp, bottom = 7.dp),
        ) {
            TerminalKeycap(
                label = "Ctrl",
                colors = colors,
                highlighted = ctrlArmed,
                onClick = onToggleCtrl,
            )
            TerminalKeycap(
                label = "Alt",
                colors = colors,
                highlighted = altArmed,
                onClick = onToggleAlt,
            )
            TerminalKeycap(label = "Esc", colors = colors, onClick = { onKey("\u001b") })
            TerminalKeycap(label = "Tab", colors = colors, onClick = { onKey("\t") })
            TerminalKeycap(label = "←", colors = colors, onClick = { onKey("\u001b[D") })
            TerminalKeycap(label = "↑", colors = colors, onClick = { onKey("\u001b[A") })
            TerminalKeycap(label = "↓", colors = colors, onClick = { onKey("\u001b[B") })
            TerminalKeycap(label = "→", colors = colors, onClick = { onKey("\u001b[C") })
            TerminalKeycap(label = "^C", colors = colors, onClick = { onKey("\u0003") })
            TerminalKeycap(label = "^D", colors = colors, onClick = { onKey("\u0004") })
            TerminalKeycap(label = "^L", colors = colors, onClick = { onKey("\u000c") })
            TerminalKeycap(label = "^Z", colors = colors, onClick = { onKey("\u001a") })
            TerminalKeycap(label = "Home", colors = colors, onClick = { onKey("\u001b[H") })
            TerminalKeycap(label = "End", colors = colors, onClick = { onKey("\u001b[F") })
            TerminalKeycap(label = "PgUp", colors = colors, onClick = { onKey("\u001b[5~") })
            TerminalKeycap(label = "PgDn", colors = colors, onClick = { onKey("\u001b[6~") })
            TerminalKeycap(label = "粘贴", colors = colors, onClick = onPaste)
            TerminalKeycap(label = "键盘", colors = colors, onClick = onKeyboard)
        }
    }
}

@Composable
private fun TerminalKeycap(
    label: String,
    colors: TerminalColors,
    highlighted: Boolean = false,
    onClick: () -> Unit,
) {
    val bg = if (highlighted) colors.accentMuted else colors.keyBg
    val border = if (highlighted) colors.accent else colors.keyBorder
    val fg = if (highlighted) colors.accent else colors.keyText
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .height(34.dp)
            .clip(RoundedCornerShape(7.dp))
            .background(colors.keyBottom)
            .clickable(onClick = onClick)
            .padding(bottom = 2.dp)
            .clip(RoundedCornerShape(7.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(7.dp))
            .padding(horizontal = 10.dp),
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
        )
    }
}

private fun Color.toArgbCompat(): Int = android.graphics.Color.argb(
    (alpha * 255f + 0.5f).toInt(),
    (red * 255f + 0.5f).toInt(),
    (green * 255f + 0.5f).toInt(),
    (blue * 255f + 0.5f).toInt(),
)

/** JS Bridge：WebView 里的 xterm 把输入/尺寸/标题交给 Kotlin 网络层。 */
class DshTerminalBridge(private val runtime: TerminalRuntime) {
    @JavascriptInterface
    fun onReady(cols: String, rows: String) {
        val c = cols.trim().toIntOrNull() ?: 80
        val r = rows.trim().toIntOrNull() ?: 24
        runtime.handler.post {
            if (!runtime.disposed) runtime.handleWebReady(c, r)
        }
    }

    @JavascriptInterface
    fun onInput(base64: String) {
        val text = decodeBase64Utf8(base64)
        runtime.handler.post {
            if (!runtime.disposed) runtime.handleUserInput(text)
        }
    }

    @JavascriptInterface
    fun onResize(cols: String, rows: String) {
        val c = cols.trim().toIntOrNull() ?: return
        val r = rows.trim().toIntOrNull() ?: return
        runtime.handler.post {
            if (!runtime.disposed) runtime.onWebResize(c, r)
        }
    }

    @JavascriptInterface
    fun onTitle(title: String) {
        runtime.handler.post {
            if (!runtime.disposed) runtime.onTitle?.invoke(title.orEmpty())
        }
    }

    @JavascriptInterface
    fun onLink(url: String) {
        runtime.handler.post {
            if (!runtime.disposed) runtime.onLink?.invoke(url.orEmpty())
        }
    }

    @JavascriptInterface
    fun onError(message: String) {
        val text = message.orEmpty().ifBlank { "终端页面初始化失败" }
        Log.w("BotTerminal", "js error: $text")
        runtime.handler.post {
            if (!runtime.disposed) runtime.onWebError?.invoke(text)
        }
    }
}

private fun decodeBase64Utf8(base64: String): String = try {
    String(Base64.decode(base64, Base64.DEFAULT), Charsets.UTF_8)
} catch (_: Throwable) {
    ""
}

/**
 * 终端页运行时：持有 WebView 引用、合并输出帧、缓存连接建立前的按键、管理粘滞修饰键。
 * 所有会触碰 WebView 的方法都在主线程调用。
 */
class TerminalRuntime(private val context: Context) {
    val handler = Handler(Looper.getMainLooper())

    @Volatile var disposed = false
    @Volatile var generation = 0
    @Volatile var cols = 100
    @Volatile var rows = 30
    @Volatile var themeLight = false
    @Volatile var themeFontSize = 13f

    var webView: WebView? = null
    var sessionId: String? = null

    var ctrlArmed by mutableStateOf(false)
    var altArmed by mutableStateOf(false)

    var inputSink: ((String) -> Boolean)? = null
    var resizeSink: ((Int, Int) -> Boolean)? = null
    var onWebReady: ((Int, Int) -> Unit)? = null
    var onTitle: ((String) -> Unit)? = null
    var onLink: ((String) -> Unit)? = null
    var onWebError: ((String) -> Unit)? = null

    private val lock = Any()
    private val pendingInput = ArrayDeque<String>()
    private val outputQueue = ArrayDeque<String>()
    private val flushScheduled = AtomicBoolean(false)

    private val flushRunnable = Runnable { flushOutput() }

    fun attachWebView(view: WebView) {
        webView = view
    }

    private var pendingReady: Pair<Int, Int>? = null

    fun handleWebReady(cols: Int, rows: Int) {
        val cb = onWebReady
        if (cb == null) pendingReady = cols to rows else cb(cols, rows)
    }

    fun flushPendingReady() {
        val pending = pendingReady ?: return
        val cb = onWebReady ?: return
        pendingReady = null
        cb(pending.first, pending.second)
    }

    fun applyTheme() {
        val name = if (themeLight) "light" else "dark"
        evaluate("window.__dshTermSetTheme && window.__dshTermSetTheme('$name', ${themeFontSize})")
    }

    fun ensureReady() {
        evaluate("window.__dshTermEnsureReady && window.__dshTermEnsureReady()")
    }

    fun evaluate(js: String) {
        if (disposed) return
        try {
            webView?.evaluateJavascript(js, null)
        } catch (_: Throwable) {
            // WebView 已销毁时忽略。
        }
    }

    fun postOutput(gen: Int, text: String) {
        if (text.isEmpty()) return
        handler.post {
            if (disposed || gen != generation) return@post
            synchronized(lock) {
                outputQueue.addLast(text)
            }
            scheduleFlush()
        }
    }

    private fun scheduleFlush() {
        if (flushScheduled.compareAndSet(false, true)) {
            handler.post(flushRunnable)
        }
    }

    private fun flushOutput() {
        if (disposed) {
            flushScheduled.set(false)
            return
        }
        val chunk: String
        synchronized(lock) {
            if (outputQueue.isEmpty()) {
                flushScheduled.set(false)
                return
            }
            val sb = StringBuilder()
            var chars = 0
            while (outputQueue.isNotEmpty() && chars < 64 * 1024) {
                val next = outputQueue.removeFirst()
                sb.append(next)
                chars += next.length
            }
            chunk = sb.toString()
            flushScheduled.set(false)
        }
        val b64 = Base64.encodeToString(chunk.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        evaluate("window.__dshTermWriteBase64 && window.__dshTermWriteBase64('$b64')")
        synchronized(lock) {
            if (outputQueue.isNotEmpty()) scheduleFlush()
        }
    }

    fun clearOutputQueue() {
        synchronized(lock) {
            outputQueue.clear()
        }
        flushScheduled.set(false)
    }

    fun clearPendingInput() {
        synchronized(lock) {
            pendingInput.clear()
        }
    }

    fun handleUserInput(raw: String) {
        if (disposed || raw.isEmpty()) return
        val ctrl = ctrlArmed
        val alt = altArmed
        val data = applyTerminalModifiers(raw, ctrl, alt)
        if (ctrl) ctrlArmed = false
        if (alt) altArmed = false
        sendInput(data)
    }

    fun sendInput(data: String) {
        if (disposed || data.isEmpty()) return
        val sent = inputSink?.invoke(data) == true
        if (sent) return
        synchronized(lock) {
            if (pendingInput.size < 128) pendingInput.addLast(data)
        }
    }

    fun flushPendingInput() {
        while (!disposed) {
            val next = synchronized(lock) {
                if (pendingInput.isEmpty()) null else pendingInput.removeFirst()
            } ?: return
            val sent = inputSink?.invoke(next) == true
            if (!sent) {
                synchronized(lock) {
                    if (pendingInput.size < 128) pendingInput.addFirst(next)
                }
                return
            }
        }
    }

    fun consumeModifiers() {
        if (ctrlArmed) ctrlArmed = false
        if (altArmed) altArmed = false
    }

    fun onWebResize(nextCols: Int, nextRows: Int) {
        if (disposed || nextCols <= 0 || nextRows <= 0) return
        cols = nextCols
        rows = nextRows
        resizeSink?.invoke(nextCols, nextRows)
    }

    fun clearTerm() {
        evaluate("window.__dshTermClear && window.__dshTermClear()")
    }

    fun resetAndReady() {
        clearOutputQueue()
        clearPendingInput()
        evaluate("window.__dshTermRestart && window.__dshTermRestart()")
    }

    fun paste(text: String) {
        val b64 = Base64.encodeToString(text.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        evaluate("window.__dshTermPasteBase64 && window.__dshTermPasteBase64('$b64')")
    }

    fun focusAndShowKeyboard() {
        val view = webView ?: return
        view.requestFocus()
        evaluate("window.__dshFocus && window.__dshFocus()")
        try {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
        } catch (_: Throwable) {}
    }

    fun dispose() {
        if (disposed && webView == null) return
        disposed = true
        clearOutputQueue()
        clearPendingInput()
        handler.removeCallbacksAndMessages(null)
        val view = webView
        webView = null
        if (view != null) {
            runCatching { view.removeJavascriptInterface("DshTerminal") }
            runCatching { (view.parent as? ViewGroup)?.removeView(view) }
            runCatching { view.stopLoading() }
            runCatching { view.destroy() }
        }
    }
}
