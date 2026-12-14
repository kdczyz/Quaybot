package com.dsh.remote.device

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.dsh.remote.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.hypot

/**
 * AI 控机悬浮控制窗与用户紧急接管控制器（深浅色自适应 · 简约黑灰风格 · 支持贴边折叠与彩虹流光联动）。
 *
 * 核心机制：
 * 1. **跨应用稳定显示（优先 `TYPE_ACCESSIBILITY_OVERLAY`）**：
 *    在 [QuayAccessibilityService] 已连接时优先挂载无障碍层，避免被 Android 12+ 设置页 `setHideOverlayWindows` 隐藏。
 * 2. **App 内隐藏、退出自动恢复**：
 *    打开 QuayBot 前台时自动隐藏悬浮窗与屏幕边缘流光；在任务未完成且未被用户主动关闭的前提下，
 *    退出 QuayBot 回到桌面或切入其他 App 时立即恢复显示。
 * 3. **贴边自动收起折叠**：
 *    拖拽悬浮窗靠近屏幕左/右边缘松手后，自动吸附折叠为精致的半圆角贴边耳标；支持沿边上下滑动，
 *    轻点或向内拉出即可恢复卡片形态。
 * 4. **边缘渐变彩虹流光提示**：
 *    联动 [ScreenEdgeGlowOverlay]，在 Agent 于外部页面操控手机期间点亮全屏边缘彩虹流光；
 *    急停、任务完成、切回 QuayBot 或截屏瞬间自动熄灭。
 * 5. **控机会话独占隔离 + 精准急停/恢复续做 + 任务完成 3 秒自动消失**：
 *    多 Agent 并发任务绝不串回复；急停仅终止拥有手机操控权的会话；再次点击恢复自动发送续做指令。
 */
object DeviceControlOverlay {

    private const val TAG = "DeviceControlOverlay"
    internal const val TASK_COMPLETE_DISMISS_MS = 3_000L
    internal const val CONTINUE_PROMPT_TEXT = "请继续完成未完成的操作"
    private const val MAX_TOOL_HISTORY = 6
    private const val MAX_REPLY_CHARS = 4_000

    enum class ToolCallState { RUNNING, SUCCEEDED, FAILED, BLOCKED }

    enum class EdgeDock { NONE, LEFT, RIGHT }

    data class SessionRef(
        val sessionId: String,
        val title: String = "",
    )

    data class ToolCallRecord(
        val id: Long,
        val toolName: String,
        val summary: String,
        val state: ToolCallState,
        val elapsedMs: Long? = null,
    )

    internal data class OverlayPalette(
        val isDark: Boolean,
        val cardBg: Int,
        val cardStroke: Int,
        val divider: Int,
        val innerCardBg: Int,
        val innerCardStroke: Int,
        val toolRunningBg: Int,
        val toolRunningStroke: Int,
        val toolIdleBg: Int,
        val toolIdleStroke: Int,
        val actionBtnBg: Int,
        val actionBtnStroke: Int,
        val textPrimary: Int,
        val textSecondary: Int,
        val textMuted: Int,
        val iconMutedTint: Int,
        val iconPrimaryTint: Int,
        val dotRunning: Int,
        val dotIdle: Int,
        val dotStoppedStroke: Int,
        val stopBgRunning: Int,
        val stopStrokeRunning: Int,
        val stopBgPaused: Int,
        val stopStrokePaused: Int,
    )

    internal val DarkPalette = OverlayPalette(
        isDark = true,
        cardBg = 0xF414161A.toInt(),
        cardStroke = 0xFF2F333D.toInt(),
        divider = 0xFF242730.toInt(),
        innerCardBg = 0xFF1B1E24.toInt(),
        innerCardStroke = 0xFF2B2F39.toInt(),
        toolRunningBg = 0xFF232730.toInt(),
        toolRunningStroke = 0xFF424856.toInt(),
        toolIdleBg = 0xFF191C22.toInt(),
        toolIdleStroke = 0xFF262A33.toInt(),
        actionBtnBg = 0xFF1F2229.toInt(),
        actionBtnStroke = 0xFF323642.toInt(),
        textPrimary = 0xFFF3F4F6.toInt(),
        textSecondary = 0xFFC7CBD4.toInt(),
        textMuted = 0xFF848B98.toInt(),
        iconMutedTint = 0xFF9BA1AE.toInt(),
        iconPrimaryTint = 0xFFD5D9E0.toInt(),
        dotRunning = 0xFFF3F4F6.toInt(),
        dotIdle = 0xFF8B929F.toInt(),
        dotStoppedStroke = 0xFF8E94A0.toInt(),
        stopBgRunning = 0xFFE6E8EC.toInt(),
        stopStrokeRunning = 0xFF9CA3AF.toInt(),
        stopBgPaused = 0xFF23262E.toInt(),
        stopStrokePaused = 0xFF7E8491.toInt(),
    )

    internal val LightPalette = OverlayPalette(
        isDark = false,
        cardBg = 0xF7FFFFFF.toInt(),
        cardStroke = 0xFFD8DCE4.toInt(),
        divider = 0xFFE9ECF1.toInt(),
        innerCardBg = 0xFFF6F7F9.toInt(),
        innerCardStroke = 0xFFE3E6EC.toInt(),
        toolRunningBg = 0xFFECEEF3.toInt(),
        toolRunningStroke = 0xFFC5CBD6.toInt(),
        toolIdleBg = 0xFFF7F8FA.toInt(),
        toolIdleStroke = 0xFFE5E8EE.toInt(),
        actionBtnBg = 0xFFF2F4F7.toInt(),
        actionBtnStroke = 0xFFDCE0E7.toInt(),
        textPrimary = 0xFF111317.toInt(),
        textSecondary = 0xFF3D424D.toInt(),
        textMuted = 0xFF737986.toInt(),
        iconMutedTint = 0xFF676D79.toInt(),
        iconPrimaryTint = 0xFF2A2E37.toInt(),
        dotRunning = 0xFF111317.toInt(),
        dotIdle = 0xFF7E8491.toInt(),
        dotStoppedStroke = 0xFF646A75.toInt(),
        stopBgRunning = 0xFFECEEF2.toInt(),
        stopStrokeRunning = 0xFFC4C9D2.toInt(),
        stopBgPaused = 0xFF181A1F.toInt(),
        stopStrokePaused = 0xFF383D47.toInt(),
    )

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val stoppedFlag = AtomicBoolean(false)

    private val _emergencyStopped = MutableStateFlow(false)
    val emergencyStopped: StateFlow<Boolean> = _emergencyStopped

    private val stateLock = Any()
    private var nextToolRecordId = 1L
    private val toolHistory = ArrayDeque<ToolCallRecord>()
    private var currentToolSummary: String = ""
    private var agentReplyText: String = ""
    private var agentStreaming: Boolean = false
    private var agentRunning: Boolean = false
    private var expanded: Boolean = false
    private var edgeDock: EdgeDock = EdgeDock.NONE
    private var controlSessionActive: Boolean = false
    private var taskDoneCountdownActive: Boolean = false
    private var appInForeground: Boolean = false
    private var userDismissedOverlay: Boolean = false
    private var hiddenForScreenshot: Boolean = false
    private var appearancePreference: String = "system"
    /** 当前唯一持有手机操控权的会话 ID（防多 Agent 并发串回复、且急停/恢复仅作用于此会话）。 */
    private var controllingSessionId: String? = null
    private var controllingSessionTitle: String = ""

    @Volatile
    private var appContext: Context? = null

    /** 解析当前正在调用手机控制工具的归属会话（由 GatewayViewModel 注入）。 */
    @Volatile
    var sessionOwnerResolver: (() -> SessionRef?)? = null

    /** 急停回调：仅传入持有手机操控权的 sessionId（为 null 时绝不误杀其他会话）。 */
    @Volatile
    var onEmergencyStopListener: ((controllingSessionId: String?) -> Unit)? = null

    /** 恢复控制回调：解除急停后向原控机会话自动发送续做指令。 */
    @Volatile
    var onResumeControlListener: ((controllingSessionId: String, promptText: String) -> Unit)? = null

    // 以下 WindowManager 与 View 引用仅在主线程读写
    private var overlayRoot: FrameLayout? = null
    private var cardContainer: LinearLayout? = null
    private var edgeTabContainer: LinearLayout? = null
    private var edgeTabDotView: View? = null
    private var edgeTabArrowIcon: ImageView? = null
    private var edgeTabHandleBar: View? = null

    private var attachedWindowManager: WindowManager? = null
    private var attachedViaAccessibility: Boolean = false
    private var layoutParams: WindowManager.LayoutParams? = null
    private var savedX: Int? = null
    private var savedY: Int? = null

    private var dragGripIcon: ImageView? = null
    private var statusDotView: View? = null
    private var toolBadgeIcon: ImageView? = null
    private var toolTitleView: TextView? = null
    private var expandBtnBox: FrameLayout? = null
    private var expandIconView: ImageView? = null
    private var closeBtnView: FrameLayout? = null
    private var closeIconView: ImageView? = null
    private var stopBtnContainer: FrameLayout? = null
    private var stopBtnIcon: ImageView? = null

    private var compactDivider: View? = null
    private var compactPreviewContainer: LinearLayout? = null
    private var compactReplyPreviewView: TextView? = null
    private var compactExpandHintView: TextView? = null
    private var compactCountdownView: TextView? = null

    private var expandedContainer: LinearLayout? = null
    private var toolsSectionLabel: TextView? = null
    private var toolsListContainer: LinearLayout? = null
    private var midDividerView: View? = null
    private var replySectionLabel: TextView? = null
    private var replyCardContainer: FrameLayout? = null
    private var expandedReplyScroll: ScrollView? = null
    private var expandedReplyTextView: TextView? = null

    private val autoDismissRunnable = Runnable {
        val shouldDismiss = synchronized(stateLock) {
            shouldScheduleAutoDismiss(
                stopped = stoppedFlag.get(),
                expanded = expanded,
                agentRunning = agentRunning,
                anyToolRunning = toolHistory.any { it.state == ToolCallState.RUNNING },
                controlSessionActive = controlSessionActive,
            )
        }
        if (shouldDismiss) {
            synchronized(stateLock) {
                controlSessionActive = false
                taskDoneCountdownActive = false
                expanded = false
                edgeDock = EdgeDock.NONE
                controllingSessionId = null
                controllingSessionTitle = ""
            }
            ScreenEdgeGlowOverlay.hide()
            removeOverlayOnMain()
        }
    }

    /** 当前是否处于用户手动触发的紧急停止/人工接管状态。 */
    fun isEmergencyStopped(): Boolean = stoppedFlag.get()

    /** 返回当前锁定持有手机操控权的会话 ID（无控机会话时为 null）。 */
    fun controllingSessionId(): String? = synchronized(stateLock) { controllingSessionId }

    /** 返回当前锁定控机会话标题。 */
    fun controllingSessionTitle(): String = synchronized(stateLock) { controllingSessionTitle }

    /** 返回当前贴边折叠状态。 */
    fun currentEdgeDock(): EdgeDock = synchronized(stateLock) { edgeDock }

    /** 返回最近一次工具调用摘要。 */
    fun lastAction(): String = synchronized(stateLock) { currentToolSummary }

    /** 返回当前工具历史快照（供测试/诊断）。 */
    fun toolHistorySnapshot(): List<ToolCallRecord> = synchronized(stateLock) { toolHistory.toList() }

    /** 返回当前记录的 Agent 最新回复文本。 */
    fun latestAgentReply(): String = synchronized(stateLock) { agentReplyText }

    /**
     * 同步 QuayBot App 前后台状态：
     * - 进入 QuayBot 前台时立即隐藏悬浮窗与边缘流光（保留未完成任务状态）；
     * - 退出 QuayBot 到桌面/其他应用时，若任务仍活跃且用户未主动关闭悬浮窗，立即恢复显示。
     */
    fun setAppInForeground(context: Context?, inForeground: Boolean) {
        if (context != null) appContext = context.applicationContext
        val changed = synchronized(stateLock) {
            val prev = appInForeground
            appInForeground = inForeground
            prev != inForeground
        }
        if (!changed) return
        val ctx = context?.applicationContext ?: appContext
        postToMain {
            if (inForeground) {
                overlayRoot?.visibility = View.GONE
                ScreenEdgeGlowOverlay.hide()
            } else {
                val shouldShow = synchronized(stateLock) {
                    shouldOverlayBeVisible(
                        appInForeground = appInForeground,
                        controlSessionActive = controlSessionActive,
                        stopped = stoppedFlag.get(),
                        userDismissed = userDismissedOverlay,
                        hiddenForScreenshot = hiddenForScreenshot,
                    )
                }
                if (shouldShow && ctx != null) {
                    ensureOverlayAttachedOnMain(ctx)
                    overlayRoot?.visibility = View.VISIBLE
                    syncAutoDismissTimerOnMain()
                    renderOnMain()
                }
                syncEdgeGlowOnMain(ctx)
            }
        }
    }

    /**
     * 将手机操控权绑定到指定会话；若切换到全新控机会话，自动清空旧会话的回复缓存防止串台。
     */
    fun bindControllingSession(sessionId: String, title: String = "") {
        val cleanId = sessionId.trim()
        if (cleanId.isEmpty()) return
        val cleanTitle = title.trim()
        val changed = synchronized(stateLock) {
            val prev = controllingSessionId
            if (prev != cleanId) {
                controllingSessionId = cleanId
                controllingSessionTitle = cleanTitle
                if (prev != null) {
                    agentReplyText = ""
                    agentStreaming = false
                }
                true
            } else {
                if (cleanTitle.isNotEmpty() && cleanTitle != controllingSessionTitle) {
                    controllingSessionTitle = cleanTitle
                    true
                } else {
                    false
                }
            }
        }
        if (changed) {
            postToMain {
                if (overlayRoot != null) renderOnMain()
            }
        }
    }

    /** 同步 App 的外观偏好（`"light"` / `"dark"` / `"system"`），默认跟随系统深浅色。 */
    fun setAppearancePreference(appearance: String) {
        val normalized = when (appearance.trim().lowercase()) {
            "light" -> "light"
            "dark" -> "dark"
            else -> "system"
        }
        val changed = synchronized(stateLock) {
            val prev = appearancePreference
            appearancePreference = normalized
            prev != normalized
        }
        if (changed) {
            onThemeChanged()
        }
    }

    /** 系统深浅色切换时实时刷新悬浮窗与边缘流光主题配色。 */
    fun onThemeChanged() {
        postToMain {
            if (overlayRoot != null) {
                renderOnMain()
            }
            syncEdgeGlowOnMain(appContext)
        }
    }

    /** 无障碍服务断开/销毁时安全卸载挂载在无障碍层的旧窗口句柄。 */
    fun onAccessibilityServiceDestroyed() {
        ScreenEdgeGlowOverlay.onAccessibilityServiceDestroyed()
        postToMain {
            if (attachedViaAccessibility && overlayRoot != null) {
                removeOverlayOnMain()
            }
        }
    }

    /** 触发紧急停止（由用户点击悬浮窗 SVG 急停按钮调用）：仅终止持有手机操控权的会话并熄灭流光。 */
    fun triggerEmergencyStop(context: Context? = null, reason: String = "已急停 · 人工接管") {
        stoppedFlag.set(true)
        _emergencyStopped.value = true
        val ownerSid = synchronized(stateLock) {
            currentToolSummary = reason
            controlSessionActive = true
            userDismissedOverlay = false
            taskDoneCountdownActive = false
            agentRunning = false
            agentStreaming = false
            for (i in toolHistory.indices) {
                val rec = toolHistory[i]
                if (rec.state == ToolCallState.RUNNING) {
                    toolHistory[i] = rec.copy(state = ToolCallState.BLOCKED)
                }
            }
            controllingSessionId
        }
        runCatching { onEmergencyStopListener?.invoke(ownerSid) }
        ScreenEdgeGlowOverlay.hide()
        val ctx = context?.applicationContext ?: appContext ?: return
        appContext = ctx
        postToMain {
            mainHandler.removeCallbacks(autoDismissRunnable)
            val showNow = synchronized(stateLock) { !appInForeground && !hiddenForScreenshot }
            if (showNow) {
                ensureOverlayAttachedOnMain(ctx)
                overlayRoot?.visibility = View.VISIBLE
                renderOnMain()
            }
        }
    }

    /**
     * 由用户手动恢复 AI 控机权限（仅由 UI 按钮调用，不向 MCP 暴露）。
     * 若原本处于急停状态且 [sendContinuePrompt] 为 true，将向原控机会话自动发送 [CONTINUE_PROMPT_TEXT]。
     */
    fun resumeControl(sendContinuePrompt: Boolean = true) {
        val wasStopped = stoppedFlag.getAndSet(false)
        _emergencyStopped.value = false
        val ownerSid = synchronized(stateLock) {
            val sid = controllingSessionId
            if (wasStopped && sendContinuePrompt && !sid.isNullOrBlank()) {
                currentToolSummary = "已恢复 · 自动续做中…"
                controlSessionActive = true
                userDismissedOverlay = false
                taskDoneCountdownActive = false
                agentRunning = true
            } else {
                currentToolSummary = ""
            }
            sid
        }
        if (wasStopped && sendContinuePrompt && !ownerSid.isNullOrBlank()) {
            runCatching { onResumeControlListener?.invoke(ownerSid, CONTINUE_PROMPT_TEXT) }
        }
        postToMain {
            mainHandler.removeCallbacks(autoDismissRunnable)
            if (overlayRoot != null) {
                renderOnMain()
                syncAutoDismissTimerOnMain()
            }
            syncEdgeGlowOnMain(appContext)
        }
    }

    /** 兼容旧调用：记录并展示单次控机动作。 */
    fun showAction(context: Context, actionSummary: String) {
        onToolStart(context, toolName = "device", summary = actionSummary)
    }

    /** 记录一条控机工具开始执行；`showOverlay=true` 时在非 QuayBot 前台弹出悬浮窗与彩虹流光。 */
    fun onToolStart(context: Context, toolName: String, summary: String, showOverlay: Boolean = true): Long {
        val ctx = context.applicationContext
        appContext = ctx
        if (showOverlay) {
            runCatching { sessionOwnerResolver?.invoke() }
                .getOrNull()
                ?.takeIf { it.sessionId.isNotBlank() }
                ?.let { ref -> bindControllingSession(ref.sessionId, ref.title) }
        }
        val recId = recordToolStart(toolName, summary, markSessionActive = showOverlay)
        postToMain {
            if (showOverlay) {
                mainHandler.removeCallbacks(autoDismissRunnable)
                val visibleNow = synchronized(stateLock) {
                    shouldOverlayBeVisible(
                        appInForeground = appInForeground,
                        controlSessionActive = controlSessionActive,
                        stopped = stoppedFlag.get(),
                        userDismissed = userDismissedOverlay,
                        hiddenForScreenshot = hiddenForScreenshot,
                    )
                }
                if (visibleNow) {
                    ensureOverlayAttachedOnMain(ctx)
                    overlayRoot?.visibility = View.VISIBLE
                    renderOnMain()
                }
                syncEdgeGlowOnMain(ctx)
            } else if (overlayRoot != null && overlayRoot?.visibility == View.VISIBLE) {
                renderOnMain()
            }
        }
        return recId
    }

    /** 更新一条控机工具的执行结果与耗时；若整轮任务已结束则启动 3 秒自动消失倒计时。 */
    fun onToolEnd(recordId: Long, state: ToolCallState, elapsedMs: Long? = null, summaryOverride: String? = null) {
        recordToolEnd(recordId, state, elapsedMs, summaryOverride)
        postToMain {
            syncAutoDismissTimerOnMain()
            if (overlayRoot != null && overlayRoot?.visibility == View.VISIBLE) {
                renderOnMain()
            }
            syncEdgeGlowOnMain(appContext)
        }
    }

    /**
     * 同步指定会话的 Agent 回复内容与运行态（严格按 [sourceSessionId] 隔离，多 Agent 并发绝不串回复）。
     */
    fun updateAgentProgress(
        sourceSessionId: String,
        replyText: String,
        streaming: Boolean,
        running: Boolean,
        activeToolLabel: String? = null,
        sessionTitle: String? = null,
    ) {
        val cleaned = normalizeReplyForOverlay(replyText)
        val changed = synchronized(stateLock) {
            if (!acceptsSessionUpdate(sourceSessionId, controllingSessionId)) {
                return
            }
            val prevReply = agentReplyText
            val prevStream = agentStreaming
            val prevRun = agentRunning
            agentReplyText = cleaned
            agentStreaming = streaming
            agentRunning = running
            if (running) {
                taskDoneCountdownActive = false
            }
            if (!sessionTitle.isNullOrBlank()) {
                controllingSessionTitle = sessionTitle.trim()
            }
            if (!activeToolLabel.isNullOrBlank() && currentToolSummary.isBlank()) {
                currentToolSummary = activeToolLabel
            }
            prevReply != cleaned || prevStream != streaming || prevRun != running
        }
        if (!changed) return
        postToMain {
            syncAutoDismissTimerOnMain()
            if (overlayRoot != null && overlayRoot?.visibility == View.VISIBLE) {
                renderOnMain()
            }
            syncEdgeGlowOnMain(appContext)
        }
    }

    /** 仅更新后台控机会话的运行态（当用户切到其他会话聊天时，由 `sessionsFlow` 驱动精准计时收起）。 */
    fun updateControllingSessionRunning(sourceSessionId: String, running: Boolean, sessionTitle: String? = null) {
        val changed = synchronized(stateLock) {
            if (controllingSessionId == null || sourceSessionId != controllingSessionId) return
            val prev = agentRunning
            agentRunning = running
            if (!running) agentStreaming = false
            if (!sessionTitle.isNullOrBlank()) controllingSessionTitle = sessionTitle.trim()
            if (running) taskDoneCountdownActive = false
            prev != running
        }
        if (!changed) return
        postToMain {
            syncAutoDismissTimerOnMain()
            if (overlayRoot != null && overlayRoot?.visibility == View.VISIBLE) {
                renderOnMain()
            }
            syncEdgeGlowOnMain(appContext)
        }
    }

    /** 在截屏前临时隐藏悬浮窗与边缘彩虹流光，避免把覆盖层截进屏幕画面影响视觉判断。 */
    fun setTemporarilyHiddenForScreenshot(hidden: Boolean) {
        synchronized(stateLock) {
            hiddenForScreenshot = hidden
        }
        ScreenEdgeGlowOverlay.setTemporarilyHidden(hidden)
        postToMain {
            val root = overlayRoot ?: return@postToMain
            val visibleNow = synchronized(stateLock) {
                shouldOverlayBeVisible(
                    appInForeground = appInForeground,
                    controlSessionActive = controlSessionActive,
                    stopped = stoppedFlag.get(),
                    userDismissed = userDismissedOverlay,
                    hiddenForScreenshot = hiddenForScreenshot,
                )
            }
            root.visibility = if (visibleNow) View.VISIBLE else View.INVISIBLE
        }
    }

    /** 立即隐藏悬浮窗（用户点击关闭或停止本机 DSH 时调用；标记主动关闭后退桌面不再复活）。 */
    fun hideOverlay() {
        synchronized(stateLock) {
            expanded = false
            edgeDock = EdgeDock.NONE
            controlSessionActive = false
            taskDoneCountdownActive = false
            userDismissedOverlay = true
            if (!stoppedFlag.get()) {
                controllingSessionId = null
                controllingSessionTitle = ""
            }
        }
        ScreenEdgeGlowOverlay.hide()
        postToMain {
            mainHandler.removeCallbacks(autoDismissRunnable)
            removeOverlayOnMain()
        }
    }

    // ------------------------------------------------------------- 纯状态机与几何计算（可 JVM 单测）

    internal fun acceptsSessionUpdate(sourceSessionId: String?, boundControllingSessionId: String?): Boolean {
        val bound = boundControllingSessionId?.trim().orEmpty()
        val src = sourceSessionId?.trim().orEmpty()
        if (bound.isEmpty() || src.isEmpty()) return false
        return src == bound
    }

    /** 悬浮窗可见性判定：QuayBot 前台内绝不显示；未主动关闭且任务活跃/急停时在外部页面自动恢复显示。 */
    internal fun shouldOverlayBeVisible(
        appInForeground: Boolean,
        controlSessionActive: Boolean,
        stopped: Boolean,
        userDismissed: Boolean,
        hiddenForScreenshot: Boolean,
    ): Boolean = !appInForeground && !hiddenForScreenshot && !userDismissed && (controlSessionActive || stopped)

    /** 判断拖拽松手后是否触发左/右屏幕边缘自动贴边折叠。 */
    internal fun detectEdgeDock(
        x: Int,
        viewWidth: Int,
        screenWidth: Int,
        snapThresholdPx: Int,
    ): EdgeDock {
        if (screenWidth <= 0 || viewWidth <= 0) return EdgeDock.NONE
        val distLeft = x
        val distRight = screenWidth - (x + viewWidth)
        return when {
            distLeft <= snapThresholdPx && distLeft <= distRight -> EdgeDock.LEFT
            distRight <= snapThresholdPx -> EdgeDock.RIGHT
            else -> EdgeDock.NONE
        }
    }

    internal fun resolveIsDark(appearance: String, systemDark: Boolean): Boolean = when (appearance.trim().lowercase()) {
        "light" -> false
        "dark" -> true
        else -> systemDark
    }

    internal fun shouldScheduleAutoDismiss(
        stopped: Boolean,
        expanded: Boolean,
        agentRunning: Boolean,
        anyToolRunning: Boolean,
        controlSessionActive: Boolean,
    ): Boolean = controlSessionActive && !stopped && !expanded && !agentRunning && !anyToolRunning

    internal fun recordToolStart(toolName: String, summary: String, markSessionActive: Boolean = true): Long =
        synchronized(stateLock) {
            val id = nextToolRecordId++
            val cleanSummary = summary.trim().ifEmpty { toolName }
            currentToolSummary = cleanSummary
            if (markSessionActive) {
                controlSessionActive = true
                userDismissedOverlay = false
                taskDoneCountdownActive = false
            }
            toolHistory.addFirst(
                ToolCallRecord(
                    id = id,
                    toolName = toolName,
                    summary = cleanSummary,
                    state = ToolCallState.RUNNING,
                ),
            )
            while (toolHistory.size > MAX_TOOL_HISTORY) {
                toolHistory.removeLast()
            }
            id
        }

    internal fun recordToolEnd(
        recordId: Long,
        state: ToolCallState,
        elapsedMs: Long? = null,
        summaryOverride: String? = null,
    ) = synchronized(stateLock) {
        for (i in toolHistory.indices) {
            val rec = toolHistory[i]
            if (rec.id == recordId) {
                toolHistory[i] = rec.copy(
                    state = state,
                    elapsedMs = elapsedMs,
                    summary = summaryOverride?.trim()?.takeIf { it.isNotEmpty() } ?: rec.summary,
                )
                break
            }
        }
    }

    internal fun normalizeReplyForOverlay(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.length <= MAX_REPLY_CHARS) return trimmed
        return trimmed.takeLast(MAX_REPLY_CHARS)
    }

    internal fun compactPreviewText(reply: String, stopped: Boolean, toolSummary: String): String {
        val singleLine = reply.replace(Regex("\\s+"), " ").trim()
        if (singleLine.isNotEmpty()) return singleLine
        if (stopped) return "已暂停所有点击、滑动与输入操作，点击右侧按钮恢复"
        if (toolSummary.isNotBlank()) return "正在执行：$toolSummary"
        return "等待 Agent 输出回复…"
    }

    internal fun formatToolStatusBadge(record: ToolCallRecord): String = when (record.state) {
        ToolCallState.RUNNING -> "执行中"
        ToolCallState.SUCCEEDED -> if (record.elapsedMs != null) "完成 ${record.elapsedMs}ms" else "完成"
        ToolCallState.FAILED -> "失败"
        ToolCallState.BLOCKED -> "已拦截"
    }

    internal fun clampPosition(
        x: Int,
        y: Int,
        viewWidth: Int,
        viewHeight: Int,
        screenWidth: Int,
        screenHeight: Int,
        edgeMargin: Int,
        topSafeMargin: Int,
        bottomSafeMargin: Int,
    ): Pair<Int, Int> {
        val maxX = (screenWidth - viewWidth - edgeMargin).coerceAtLeast(edgeMargin)
        val maxY = (screenHeight - viewHeight - bottomSafeMargin).coerceAtLeast(topSafeMargin)
        return x.coerceIn(edgeMargin, maxX) to y.coerceIn(topSafeMargin, maxY)
    }

    internal fun resetForTest() {
        stoppedFlag.set(false)
        _emergencyStopped.value = false
        synchronized(stateLock) {
            nextToolRecordId = 1L
            toolHistory.clear()
            currentToolSummary = ""
            agentReplyText = ""
            agentStreaming = false
            agentRunning = false
            expanded = false
            edgeDock = EdgeDock.NONE
            controlSessionActive = false
            taskDoneCountdownActive = false
            appInForeground = false
            userDismissedOverlay = false
            hiddenForScreenshot = false
            appearancePreference = "system"
            controllingSessionId = null
            controllingSessionTitle = ""
        }
        sessionOwnerResolver = null
        onEmergencyStopListener = null
        onResumeControlListener = null
    }

    internal fun setEmergencyStoppedForTest(stopped: Boolean) {
        stoppedFlag.set(stopped)
        _emergencyStopped.value = stopped
    }

    // ------------------------------------------------------------- WindowManager 挂载、贴边折叠、主题渲染与流光联动

    private fun canDrawApplicationOverlay(context: Context): Boolean = runCatching {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)
    }.getOrDefault(false)

    private fun resolveCurrentPalette(context: Context): OverlayPalette {
        val uiMode = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        val systemDark = uiMode == Configuration.UI_MODE_NIGHT_YES
        val pref = synchronized(stateLock) { appearancePreference }
        return if (resolveIsDark(pref, systemDark)) DarkPalette else LightPalette
    }

    private fun postToMain(block: () -> Unit) {
        runCatching {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                block()
            } else {
                mainHandler.post { runCatching(block) }
            }
        }
    }

    private fun syncEdgeGlowOnMain(context: Context?) {
        val showGlow = synchronized(stateLock) {
            ScreenEdgeGlowOverlay.shouldShow(
                appInForeground = appInForeground,
                controlSessionActive = controlSessionActive,
                stopped = stoppedFlag.get(),
                agentRunning = agentRunning,
                anyToolRunning = toolHistory.any { it.state == ToolCallState.RUNNING },
                hiddenForScreenshot = hiddenForScreenshot,
            )
        }
        val ctx = overlayRoot?.context ?: context ?: appContext
        val dark = if (ctx != null) resolveCurrentPalette(ctx).isDark else true
        ScreenEdgeGlowOverlay.setActive(ctx, active = showGlow, isDarkTheme = dark)
    }

    private fun syncAutoDismissTimerOnMain() {
        mainHandler.removeCallbacks(autoDismissRunnable)
        val shouldDismiss = synchronized(stateLock) {
            val ready = shouldScheduleAutoDismiss(
                stopped = stoppedFlag.get(),
                expanded = expanded,
                agentRunning = agentRunning,
                anyToolRunning = toolHistory.any { it.state == ToolCallState.RUNNING },
                controlSessionActive = controlSessionActive,
            )
            taskDoneCountdownActive = ready
            ready
        }
        if (shouldDismiss) {
            mainHandler.postDelayed(autoDismissRunnable, TASK_COMPLETE_DISMISS_MS)
        }
    }

    private fun ensureOverlayAttachedOnMain(fallbackContext: Context) {
        val a11yService = QuayAccessibilityService.instance
        val canUseA11yOverlay = a11yService != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1

        if (overlayRoot != null) {
            if (!attachedViaAccessibility && canUseA11yOverlay) {
                removeOverlayOnMain()
            } else {
                return
            }
        }

        val (isExp, dock) = synchronized(stateLock) { expanded to edgeDock }
        val screen = DeviceSystemTools.getScreenInfo(fallbackContext)
        val initialWidth = computeWindowWidthPx(fallbackContext, screen.width, isExp, dock)

        if (a11yService != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1) {
            val wm = a11yService.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            if (wm != null) {
                val view = buildOverlayView(a11yService, initialWidth)
                val lp = buildWindowLayoutParams(
                    context = a11yService,
                    widthPx = initialWidth,
                    screenWidth = screen.width,
                    dock = dock,
                    windowType = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                )
                val ok = runCatching {
                    wm.addView(view, lp)
                    overlayRoot = view
                    attachedWindowManager = wm
                    attachedViaAccessibility = true
                    layoutParams = lp
                    true
                }.onFailure { e ->
                    Log.w(TAG, "TYPE_ACCESSIBILITY_OVERLAY attach failed, falling back: ${e.message}")
                }.getOrDefault(false)
                if (ok) return
            }
        }

        if (!canDrawApplicationOverlay(fallbackContext)) return
        val wm = fallbackContext.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        val appLayoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val view = buildOverlayView(fallbackContext, initialWidth)
        val lp = buildWindowLayoutParams(
            context = fallbackContext,
            widthPx = initialWidth,
            screenWidth = screen.width,
            dock = dock,
            windowType = appLayoutType,
        )
        runCatching {
            wm.addView(view, lp)
            overlayRoot = view
            attachedWindowManager = wm
            attachedViaAccessibility = false
            layoutParams = lp
        }.onFailure { e ->
            Log.w(TAG, "TYPE_APPLICATION_OVERLAY attach failed: ${e.message}")
            overlayRoot = null
            attachedWindowManager = null
            layoutParams = null
        }
    }

    private fun buildWindowLayoutParams(
        context: Context,
        widthPx: Int,
        screenWidth: Int,
        dock: EdgeDock,
        windowType: Int,
    ): WindowManager.LayoutParams {
        val defaultX = when (dock) {
            EdgeDock.LEFT -> 0
            EdgeDock.RIGHT -> (screenWidth - widthPx).coerceAtLeast(0)
            EdgeDock.NONE -> savedX ?: ((screenWidth - widthPx) / 2).coerceAtLeast(dp(context, 12))
        }
        val defaultY = savedY ?: dp(context, 44)
        return WindowManager.LayoutParams(
            widthPx,
            WindowManager.LayoutParams.WRAP_CONTENT,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = defaultX
            y = defaultY
        }
    }

    private fun removeOverlayOnMain() {
        val view = overlayRoot ?: return
        val wm = attachedWindowManager ?: appContext?.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        overlayRoot = null
        cardContainer = null
        edgeTabContainer = null
        edgeTabDotView = null
        edgeTabArrowIcon = null
        edgeTabHandleBar = null
        attachedWindowManager = null
        attachedViaAccessibility = false
        layoutParams = null
        dragGripIcon = null
        statusDotView = null
        toolBadgeIcon = null
        toolTitleView = null
        expandBtnBox = null
        expandIconView = null
        closeBtnView = null
        closeIconView = null
        stopBtnContainer = null
        stopBtnIcon = null
        compactDivider = null
        compactPreviewContainer = null
        compactReplyPreviewView = null
        compactExpandHintView = null
        compactCountdownView = null
        expandedContainer = null
        toolsSectionLabel = null
        toolsListContainer = null
        midDividerView = null
        replySectionLabel = null
        replyCardContainer = null
        expandedReplyScroll = null
        expandedReplyTextView = null
        runCatching { wm?.removeViewImmediate(view) }
    }

    private fun computeWindowWidthPx(context: Context, screenWidth: Int, isExpanded: Boolean, dock: EdgeDock): Int {
        if (dock != EdgeDock.NONE) return dp(context, 32)
        val maxAvail = (screenWidth - dp(context, 24)).coerceAtLeast(dp(context, 240))
        val target = if (isExpanded) dp(context, 344) else dp(context, 296)
        return target.coerceAtMost(maxAvail)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildOverlayView(context: Context, widthPx: Int): FrameLayout {
        val outer = FrameLayout(context).apply {
            layoutParams = FrameLayout.LayoutParams(widthPx, FrameLayout.LayoutParams.WRAP_CONTENT)
        }

        // ── 1) 主卡片容器（收起预览态 / 展开详情态） ──
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
            )
            elevation = dp(context, 12).toFloat()
        }

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(context, 11), dp(context, 10), dp(context, 10), dp(context, 10))
        }

        val dragGrip = ImageView(context).apply {
            setImageResource(R.drawable.ic_overlay_drag_mono)
            layoutParams = LinearLayout.LayoutParams(dp(context, 14), dp(context, 14)).apply {
                marginEnd = dp(context, 6)
            }
            contentDescription = "拖拽移动"
        }
        dragGripIcon = dragGrip
        header.addView(dragGrip)

        val dot = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(context, 7), dp(context, 7)).apply {
                marginEnd = dp(context, 7)
            }
        }
        statusDotView = dot
        header.addView(dot)

        val toolIcon = ImageView(context).apply {
            setImageResource(R.drawable.ic_overlay_tool_mono)
            layoutParams = LinearLayout.LayoutParams(dp(context, 14), dp(context, 14)).apply {
                marginEnd = dp(context, 6)
            }
        }
        toolBadgeIcon = toolIcon
        header.addView(toolIcon)

        val titleTv = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            text = "AI 控机中"
        }
        toolTitleView = titleTv
        header.addView(titleTv)

        val expandBtn = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(context, 28), dp(context, 28)).apply {
                marginStart = dp(context, 6)
            }
            setOnClickListener { toggleExpandedOnMain(context) }
        }
        val chevron = ImageView(context).apply {
            setImageResource(R.drawable.ic_overlay_chevron_down_mono)
            layoutParams = FrameLayout.LayoutParams(dp(context, 16), dp(context, 16), Gravity.CENTER)
        }
        expandBtnBox = expandBtn
        expandIconView = chevron
        expandBtn.addView(chevron)
        header.addView(expandBtn)

        val closeBtn = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(context, 28), dp(context, 28)).apply {
                marginStart = dp(context, 5)
            }
            setOnClickListener { hideOverlay() }
        }
        val closeIcon = ImageView(context).apply {
            setImageResource(R.drawable.ic_overlay_close_mono)
            layoutParams = FrameLayout.LayoutParams(dp(context, 14), dp(context, 14), Gravity.CENTER)
            contentDescription = "隐藏悬浮窗"
        }
        closeBtnView = closeBtn
        closeIconView = closeIcon
        closeBtn.addView(closeIcon)
        header.addView(closeBtn)

        val stopBox = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(context, 32), dp(context, 32)).apply {
                marginStart = dp(context, 6)
            }
            contentDescription = "急停接管"
            setOnClickListener {
                if (stoppedFlag.get()) {
                    resumeControl()
                } else {
                    triggerEmergencyStop(context)
                }
            }
        }
        val stopIcon = ImageView(context).apply {
            setImageResource(R.drawable.ic_overlay_stop_mono)
            layoutParams = FrameLayout.LayoutParams(dp(context, 20), dp(context, 20), Gravity.CENTER)
        }
        stopBtnContainer = stopBox
        stopBtnIcon = stopIcon
        stopBox.addView(stopIcon)
        header.addView(stopBox)

        attachCardDragListener(context, header, onClick = { toggleExpandedOnMain(context) })
        card.addView(header)

        // 收起态预览区
        val divider = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 1))
        }
        compactDivider = divider
        card.addView(divider)

        val previewBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 13), dp(context, 9), dp(context, 13), dp(context, 10))
        }
        val previewTv = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setLineSpacing(dp(context, 3).toFloat(), 1.0f)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            text = "等待 Agent 输出回复…"
        }
        compactReplyPreviewView = previewTv
        previewBox.addView(previewTv)

        val footerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(context, 5), 0, 0)
        }
        val hintTv = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            text = "点击展开 · 拖至边缘收起"
        }
        compactExpandHintView = hintTv
        footerRow.addView(hintTv)

        val countdownTv = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            visibility = View.GONE
            text = "3s 后收起"
        }
        compactCountdownView = countdownTv
        footerRow.addView(countdownTv)

        previewBox.addView(footerRow)
        attachCardDragListener(context, previewBox, onClick = { toggleExpandedOnMain(context) })
        compactPreviewContainer = previewBox
        card.addView(previewBox)

        // 展开态详情区
        val expContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 13), dp(context, 10), dp(context, 13), dp(context, 13))
            visibility = View.GONE
        }

        val toolsLabel = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            text = "工具调用"
        }
        toolsSectionLabel = toolsLabel
        expContainer.addView(toolsLabel)

        val toolsList = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(context, 6), 0, dp(context, 8))
        }
        toolsListContainer = toolsList
        expContainer.addView(toolsList)

        val midDivider = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 1)).apply {
                bottomMargin = dp(context, 9)
            }
        }
        midDividerView = midDivider
        expContainer.addView(midDivider)

        val replyLabel = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            text = "Agent 回复"
        }
        replySectionLabel = replyLabel
        expContainer.addView(replyLabel)

        val replyCard = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(context, 6)
            }
        }
        replyCardContainer = replyCard

        val scroll = object : ScrollView(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val maxH = MeasureSpec.makeMeasureSpec(dp(context, 196), MeasureSpec.AT_MOST)
                super.onMeasure(widthMeasureSpec, maxH)
            }
        }.apply {
            isVerticalScrollBarEnabled = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }
        val fullReplyTv = TextView(context).apply {
            setPadding(dp(context, 11), dp(context, 10), dp(context, 11), dp(context, 10))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setLineSpacing(dp(context, 4).toFloat(), 1.0f)
            text = "暂无回复内容"
        }
        expandedReplyTextView = fullReplyTv
        expandedReplyScroll = scroll
        scroll.addView(fullReplyTv)
        replyCard.addView(scroll)
        expContainer.addView(replyCard)

        expandedContainer = expContainer
        card.addView(expContainer)

        cardContainer = card
        outer.addView(card)

        // ── 2) 贴边折叠小耳标容器（半圆角紧贴屏幕左/右边缘，轻点拉出卡片） ──
        val edgeTab = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(dp(context, 32), dp(context, 84))
            setPadding(dp(context, 4), dp(context, 10), dp(context, 4), dp(context, 10))
            elevation = dp(context, 10).toFloat()
            visibility = View.GONE
        }
        val tabDot = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(context, 6), dp(context, 6)).apply {
                bottomMargin = dp(context, 8)
            }
        }
        edgeTabDotView = tabDot
        edgeTab.addView(tabDot)

        val tabArrow = ImageView(context).apply {
            setImageResource(R.drawable.ic_overlay_chevron_down_mono)
            layoutParams = LinearLayout.LayoutParams(dp(context, 16), dp(context, 16)).apply {
                bottomMargin = dp(context, 8)
            }
            contentDescription = "展开悬浮窗"
        }
        edgeTabArrowIcon = tabArrow
        edgeTab.addView(tabArrow)

        val tabBar = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(context, 3), dp(context, 18))
        }
        edgeTabHandleBar = tabBar
        edgeTab.addView(tabBar)

        attachEdgeTabTouchListener(context, edgeTab)
        edgeTabContainer = edgeTab
        outer.addView(edgeTab)

        return outer
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachCardDragListener(context: Context, target: View, onClick: () -> Unit) {
        val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var dragging = false

        target.setOnTouchListener { _, event ->
            val lp = layoutParams ?: return@setOnTouchListener false
            val root = overlayRoot ?: return@setOnTouchListener false
            val wm = attachedWindowManager ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = lp.x
                    startY = lp.y
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!dragging && hypot(dx.toDouble(), dy.toDouble()) > touchSlop) {
                        dragging = true
                    }
                    if (dragging) {
                        val screen = DeviceSystemTools.getScreenInfo(context)
                        val vw = root.width.takeIf { it > 0 } ?: lp.width.coerceAtLeast(dp(context, 240))
                        val vh = root.height.takeIf { it > 0 } ?: dp(context, 100)
                        // 允许拖到 x=0 或右边缘以便触发贴边折叠
                        val (nx, ny) = clampPosition(
                            x = startX + dx.toInt(),
                            y = startY + dy.toInt(),
                            viewWidth = vw,
                            viewHeight = vh,
                            screenWidth = screen.width,
                            screenHeight = screen.height,
                            edgeMargin = 0,
                            topSafeMargin = dp(context, 28),
                            bottomSafeMargin = dp(context, 24),
                        )
                        lp.x = nx
                        lp.y = ny
                        savedX = nx
                        savedY = ny
                        runCatching { wm.updateViewLayout(root, lp) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragging) {
                        onClick()
                    } else {
                        val screen = DeviceSystemTools.getScreenInfo(context)
                        val vw = root.width.takeIf { it > 0 } ?: lp.width.coerceAtLeast(dp(context, 240))
                        val dock = detectEdgeDock(lp.x, vw, screen.width, dp(context, 24))
                        if (dock != EdgeDock.NONE) {
                            dockToEdgeOnMain(context, dock)
                        }
                    }
                    true
                }
                else -> false
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachEdgeTabTouchListener(context: Context, tab: View) {
        val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        var downRawX = 0f
        var downRawY = 0f
        var startY = 0
        var dragging = false

        tab.setOnTouchListener { _, event ->
            val lp = layoutParams ?: return@setOnTouchListener false
            val root = overlayRoot ?: return@setOnTouchListener false
            val wm = attachedWindowManager ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startY = lp.y
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!dragging && hypot(dx.toDouble(), dy.toDouble()) > touchSlop) {
                        dragging = true
                    }
                    if (dragging) {
                        val screen = DeviceSystemTools.getScreenInfo(context)
                        val vh = tab.height.takeIf { it > 0 } ?: dp(context, 84)
                        val (_, ny) = clampPosition(
                            x = lp.x,
                            y = startY + dy.toInt(),
                            viewWidth = lp.width,
                            viewHeight = vh,
                            screenWidth = screen.width,
                            screenHeight = screen.height,
                            edgeMargin = 0,
                            topSafeMargin = dp(context, 48),
                            bottomSafeMargin = dp(context, 48),
                        )
                        lp.y = ny
                        savedY = ny
                        runCatching { wm.updateViewLayout(root, lp) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val dx = event.rawX - downRawX
                    val curDock = synchronized(stateLock) { edgeDock }
                    val pulledInward = (curDock == EdgeDock.LEFT && dx > dp(context, 36)) ||
                        (curDock == EdgeDock.RIGHT && dx < -dp(context, 36))
                    if (!dragging || pulledInward) {
                        undockFromEdgeOnMain(context)
                    } else if (abs(dx) < touchSlop && abs(event.rawY - downRawY) < touchSlop) {
                        undockFromEdgeOnMain(context)
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun dockToEdgeOnMain(context: Context, dock: EdgeDock) {
        synchronized(stateLock) {
            edgeDock = dock
            expanded = false
        }
        val root = overlayRoot ?: return
        val lp = layoutParams ?: return
        val wm = attachedWindowManager ?: return
        val screen = DeviceSystemTools.getScreenInfo(context)
        val tabWidth = dp(context, 32)
        lp.width = tabWidth
        lp.x = if (dock == EdgeDock.LEFT) 0 else (screen.width - tabWidth).coerceAtLeast(0)
        val (_, cy) = clampPosition(
            x = lp.x,
            y = lp.y,
            viewWidth = tabWidth,
            viewHeight = dp(context, 84),
            screenWidth = screen.width,
            screenHeight = screen.height,
            edgeMargin = 0,
            topSafeMargin = dp(context, 48),
            bottomSafeMargin = dp(context, 48),
        )
        lp.y = cy
        savedY = cy
        runCatching { wm.updateViewLayout(root, lp) }
        syncAutoDismissTimerOnMain()
        renderOnMain()
    }

    private fun undockFromEdgeOnMain(context: Context) {
        val prevDock = synchronized(stateLock) {
            val d = edgeDock
            edgeDock = EdgeDock.NONE
            d
        }
        val root = overlayRoot ?: return
        val lp = layoutParams ?: return
        val wm = attachedWindowManager ?: return
        val screen = DeviceSystemTools.getScreenInfo(context)
        val isExp = synchronized(stateLock) { expanded }
        val cardWidth = computeWindowWidthPx(context, screen.width, isExp, EdgeDock.NONE)
        val margin = dp(context, 12)
        val targetX = when (prevDock) {
            EdgeDock.LEFT -> margin
            EdgeDock.RIGHT -> (screen.width - cardWidth - margin).coerceAtLeast(margin)
            EdgeDock.NONE -> ((screen.width - cardWidth) / 2).coerceAtLeast(margin)
        }
        val (cx, cy) = clampPosition(
            x = targetX,
            y = lp.y,
            viewWidth = cardWidth,
            viewHeight = dp(context, 108),
            screenWidth = screen.width,
            screenHeight = screen.height,
            edgeMargin = margin,
            topSafeMargin = dp(context, 28),
            bottomSafeMargin = dp(context, 24),
        )
        lp.width = cardWidth
        lp.x = cx
        lp.y = cy
        savedX = cx
        savedY = cy
        runCatching { wm.updateViewLayout(root, lp) }
        syncAutoDismissTimerOnMain()
        renderOnMain()
    }

    private fun toggleExpandedOnMain(context: Context) {
        val nextExpanded = synchronized(stateLock) {
            edgeDock = EdgeDock.NONE
            expanded = !expanded
            if (expanded) taskDoneCountdownActive = false
            expanded
        }
        val root = overlayRoot
        val lp = layoutParams
        val wm = attachedWindowManager
        if (root != null && lp != null && wm != null) {
            val screen = DeviceSystemTools.getScreenInfo(context)
            val newWidth = computeWindowWidthPx(context, screen.width, nextExpanded, EdgeDock.NONE)
            lp.width = newWidth
            val estHeight = if (nextExpanded) dp(context, 330) else dp(context, 104)
            val (cx, cy) = clampPosition(
                x = lp.x,
                y = lp.y,
                viewWidth = newWidth,
                viewHeight = estHeight,
                screenWidth = screen.width,
                screenHeight = screen.height,
                edgeMargin = dp(context, 8),
                topSafeMargin = dp(context, 28),
                bottomSafeMargin = dp(context, 24),
            )
            lp.x = cx
            lp.y = cy
            savedX = cx
            savedY = cy
            runCatching { wm.updateViewLayout(root, lp) }
        }
        syncAutoDismissTimerOnMain()
        renderOnMain()
    }

    private fun renderOnMain() {
        val ctx = overlayRoot?.context ?: appContext ?: return
        val palette = resolveCurrentPalette(ctx)
        val stopped = stoppedFlag.get()
        val isExpanded: Boolean
        val dock: EdgeDock
        val titleSummary: String
        val reply: String
        val streaming: Boolean
        val running: Boolean
        val countdownActive: Boolean
        val sessionTitle: String
        val tools: List<ToolCallRecord>
        synchronized(stateLock) {
            isExpanded = expanded
            dock = edgeDock
            titleSummary = currentToolSummary
            reply = agentReplyText
            streaming = agentStreaming
            running = agentRunning
            countdownActive = taskDoneCountdownActive
            sessionTitle = controllingSessionTitle
            tools = toolHistory.toList()
        }

        val activeTool = tools.firstOrNull { it.state == ToolCallState.RUNNING }

        // ── 贴边折叠态渲染 ──
        if (dock != EdgeDock.NONE) {
            cardContainer?.visibility = View.GONE
            edgeTabContainer?.apply {
                visibility = View.VISIBLE
                val r = dp(ctx, 16).toFloat()
                val radii = if (dock == EdgeDock.LEFT) {
                    floatArrayOf(0f, 0f, r, r, r, r, 0f, 0f)
                } else {
                    floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r)
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadii = radii
                    setColor(palette.cardBg)
                    setStroke(dp(ctx, 1), palette.cardStroke)
                }
            }
            edgeTabDotView?.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                when {
                    stopped -> {
                        setColor(Color.TRANSPARENT)
                        setStroke(dp(ctx, 1) + 1, palette.dotStoppedStroke)
                    }
                    activeTool != null || running -> setColor(palette.dotRunning)
                    else -> setColor(palette.dotIdle)
                }
            }
            edgeTabArrowIcon?.apply {
                setColorFilter(palette.iconPrimaryTint, PorterDuff.Mode.SRC_IN)
                rotation = if (dock == EdgeDock.LEFT) -90f else 90f
            }
            edgeTabHandleBar?.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(ctx, 99).toFloat()
                setColor(palette.iconMutedTint)
            }
            return
        }

        // ── 正常卡片态渲染 ──
        edgeTabContainer?.visibility = View.GONE
        cardContainer?.apply {
            visibility = View.VISIBLE
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(ctx, 20).toFloat()
                setColor(palette.cardBg)
                setStroke(dp(ctx, 1), palette.cardStroke)
            }
        }
        compactDivider?.setBackgroundColor(palette.divider)
        midDividerView?.setBackgroundColor(palette.divider)

        dragGripIcon?.setColorFilter(palette.iconMutedTint, PorterDuff.Mode.SRC_IN)
        toolBadgeIcon?.setColorFilter(palette.iconPrimaryTint, PorterDuff.Mode.SRC_IN)
        expandIconView?.setColorFilter(palette.iconPrimaryTint, PorterDuff.Mode.SRC_IN)
        closeIconView?.setColorFilter(palette.iconMutedTint, PorterDuff.Mode.SRC_IN)

        val pillBg = {
            GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(palette.actionBtnBg)
                setStroke(dp(ctx, 1), palette.actionBtnStroke)
            }
        }
        expandBtnBox?.background = pillBg()
        closeBtnView?.background = pillBg()

        val headerTitle = when {
            stopped -> "已急停 · 人工接管"
            activeTool != null -> activeTool.summary
            countdownActive -> "任务已完成"
            titleSummary.isNotBlank() -> titleSummary
            running -> "Agent 处理中…"
            else -> "AI 控机就绪"
        }
        toolTitleView?.apply {
            text = headerTitle
            setTextColor(palette.textPrimary)
        }

        statusDotView?.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            when {
                stopped -> {
                    setColor(Color.TRANSPARENT)
                    setStroke(dp(ctx, 1) + 1, palette.dotStoppedStroke)
                }
                activeTool != null || running -> setColor(palette.dotRunning)
                else -> setColor(palette.dotIdle)
            }
        }

        stopBtnContainer?.apply {
            contentDescription = if (stopped) "恢复 AI 控机" else "急停接管"
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                if (stopped) {
                    setColor(palette.stopBgPaused)
                    setStroke(dp(ctx, 1), palette.stopStrokePaused)
                } else {
                    setColor(palette.stopBgRunning)
                    setStroke(dp(ctx, 1), palette.stopStrokeRunning)
                }
            }
        }
        stopBtnIcon?.apply {
            clearColorFilter()
            setImageResource(if (stopped) R.drawable.ic_overlay_play_mono else R.drawable.ic_overlay_stop_mono)
        }

        expandIconView?.rotation = if (isExpanded) 180f else 0f
        closeBtnView?.visibility = View.VISIBLE

        compactPreviewContainer?.visibility = if (isExpanded) View.GONE else View.VISIBLE
        expandedContainer?.visibility = if (isExpanded) View.VISIBLE else View.GONE

        if (!isExpanded) {
            compactReplyPreviewView?.apply {
                text = compactPreviewText(reply, stopped, titleSummary)
                setTextColor(palette.textSecondary)
            }
            val toolCountHint = if (tools.isNotEmpty()) "${tools.size} 次工具 · " else ""
            compactExpandHintView?.apply {
                text = "${toolCountHint}点击展开 · 拖至边缘折叠"
                setTextColor(palette.textMuted)
            }
            compactCountdownView?.apply {
                visibility = if (countdownActive && !stopped) View.VISIBLE else View.GONE
                setTextColor(palette.textMuted)
            }
        } else {
            toolsSectionLabel?.apply {
                text = if (tools.isEmpty()) "工具调用" else "工具调用 · 最近 ${tools.size} 次"
                setTextColor(palette.textMuted)
            }
            val listBox = toolsListContainer
            if (listBox != null) {
                listBox.removeAllViews()
                if (tools.isEmpty()) {
                    listBox.addView(
                        TextView(ctx).apply {
                            setTextColor(palette.textMuted)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                            text = "暂无工具调用记录"
                        },
                    )
                } else {
                    for (rec in tools) {
                        listBox.addView(buildToolRow(ctx, rec, palette))
                    }
                }
            }

            val titleSuffix = sessionTitle.takeIf { it.isNotBlank() }?.let { " · ${it.take(12)}" }.orEmpty()
            replySectionLabel?.apply {
                text = when {
                    stopped -> "Agent 回复$titleSuffix · 已急停"
                    streaming -> "Agent 回复$titleSuffix · 生成中"
                    countdownActive -> "Agent 回复$titleSuffix · 已完成"
                    else -> "Agent 回复$titleSuffix"
                }
                setTextColor(palette.textMuted)
            }
            replyCardContainer?.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(ctx, 13).toFloat()
                setColor(palette.innerCardBg)
                setStroke(dp(ctx, 1), palette.innerCardStroke)
            }
            expandedReplyTextView?.apply {
                setTextColor(palette.textPrimary)
                text = reply.ifBlank {
                    if (stopped) "当前已紧急接管，AI 控机操作已暂停。" else "暂无 Agent 文本回复，等待模型输出…"
                }
            }
            if (streaming) {
                expandedReplyScroll?.post {
                    expandedReplyScroll?.fullScroll(View.FOCUS_DOWN)
                }
            }
        }
    }

    private fun buildToolRow(context: Context, record: ToolCallRecord, palette: OverlayPalette): View {
        val isRunning = record.state == ToolCallState.RUNNING
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = dp(context, 5)
            }
            setPadding(dp(context, 9), dp(context, 6), dp(context, 9), dp(context, 6))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(context, 10).toFloat()
                setColor(if (isRunning) palette.toolRunningBg else palette.toolIdleBg)
                setStroke(dp(context, 1), if (isRunning) palette.toolRunningStroke else palette.toolIdleStroke)
            }
        }

        val dot = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(context, 5), dp(context, 5)).apply {
                marginEnd = dp(context, 7)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (isRunning) palette.dotRunning else palette.dotIdle)
            }
        }
        row.addView(dot)

        val nameTv = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setTextColor(if (isRunning) palette.textPrimary else palette.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            text = record.summary
        }
        row.addView(nameTv)

        val badgeTv = TextView(context).apply {
            setPadding(dp(context, 8), 0, 0, 0)
            setTextColor(if (isRunning) palette.textPrimary else palette.textMuted)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            text = formatToolStatusBadge(record)
        }
        row.addView(badgeTv)

        return row
    }

    private fun dp(context: Context, value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics,
        ).toInt()
}
