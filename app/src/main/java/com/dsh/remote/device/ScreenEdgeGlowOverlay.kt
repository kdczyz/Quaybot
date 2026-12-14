package com.dsh.remote.device

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.SweepGradient
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.util.TypedValue
import android.view.View
import android.view.WindowManager
import android.view.animation.LinearInterpolator

/**
 * Agent 操控手机时的全屏边缘渐变彩虹流光提示层。
 *
 * 设计要点：
 * - **零触摸拦截**：设置 `FLAG_NOT_TOUCHABLE | FLAG_NOT_FOCUSABLE | FLAG_LAYOUT_IN_SCREEN | FLAG_LAYOUT_NO_LIMITS`，
 *   用户触摸与无障碍手势 100% 穿透，绝不干扰任何操作；
 * - **跨应用覆盖**：优先挂载到 [QuayAccessibilityService] 的 `TYPE_ACCESSIBILITY_OVERLAY`（在系统设置页也照常发光），
 *   不可用时回退 `TYPE_APPLICATION_OVERLAY`；
 * - **硬件加速 60fps 彩虹流光**：多层同心 `SweepGradient` 霓虹渐变描边 + 矩阵匀速旋转 + 柔和呼吸脉冲，
 *   兼容异形/挖孔全面屏（`LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES`）；
 * - **零残留**：急停、任务完成、切回 QuayBot 前台或截屏瞬间立即隐藏/淡出并停止动画，省电无泄漏。
 */
object ScreenEdgeGlowOverlay {

    private const val TAG = "ScreenEdgeGlowOverlay"
    private const val ROTATION_DURATION_MS = 3_200L

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    private var glowView: RainbowEdgeGlowView? = null
    private var attachedWindowManager: WindowManager? = null
    private var attachedViaAccessibility: Boolean = false
    private var desiredVisible: Boolean = false

    /** 根据状态决定是否展示屏幕边缘彩虹流光（纯函数，可单测）。 */
    internal fun shouldShow(
        appInForeground: Boolean,
        controlSessionActive: Boolean,
        stopped: Boolean,
        agentRunning: Boolean,
        anyToolRunning: Boolean,
        hiddenForScreenshot: Boolean,
    ): Boolean = !appInForeground &&
        !hiddenForScreenshot &&
        !stopped &&
        controlSessionActive &&
        (agentRunning || anyToolRunning)

    /** 刷新边缘彩虹流光可见性（线程安全，自动切回主线程）。 */
    fun setActive(context: Context?, active: Boolean, isDarkTheme: Boolean = true) {
        val ctx = context?.applicationContext
        postToMain {
            desiredVisible = active
            if (!active) {
                detachOnMain()
                return@postToMain
            }
            if (ctx == null) return@postToMain
            ensureAttachedOnMain(ctx)
            glowView?.apply {
                setDarkTheme(isDarkTheme)
                visibility = View.VISIBLE
                startFlowAnimation()
            }
        }
    }

    /** 截屏瞬间同步隐身，避免把边缘流光截进画面。 */
    fun setTemporarilyHidden(hidden: Boolean) {
        postToMain {
            val view = glowView ?: return@postToMain
            view.visibility = if (hidden || !desiredVisible) View.INVISIBLE else View.VISIBLE
        }
    }

    /** 无障碍服务销毁时安全清理句柄。 */
    fun onAccessibilityServiceDestroyed() {
        postToMain {
            if (attachedViaAccessibility) {
                detachOnMain()
            }
        }
    }

    /** 立即关闭并释放动画与窗口。 */
    fun hide() {
        postToMain {
            desiredVisible = false
            detachOnMain()
        }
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

    private fun ensureAttachedOnMain(fallbackContext: Context) {
        val a11yService = QuayAccessibilityService.instance
        val canUseA11y = a11yService != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1

        if (glowView != null) {
            if (!attachedViaAccessibility && canUseA11y) {
                detachOnMain()
            } else {
                return
            }
        }

        if (a11yService != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1) {
            val wm = a11yService.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            if (wm != null) {
                val view = RainbowEdgeGlowView(a11yService)
                val lp = buildLayoutParams(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
                val ok = runCatching {
                    wm.addView(view, lp)
                    glowView = view
                    attachedWindowManager = wm
                    attachedViaAccessibility = true
                    true
                }.onFailure { e ->
                    Log.w(TAG, "Accessibility glow attach failed: ${e.message}")
                }.getOrDefault(false)
                if (ok) return
            }
        }

        val canAppOverlay = runCatching {
            Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(fallbackContext)
        }.getOrDefault(false)
        if (!canAppOverlay) return

        val wm = fallbackContext.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        val appType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val view = RainbowEdgeGlowView(fallbackContext)
        val lp = buildLayoutParams(appType)
        runCatching {
            wm.addView(view, lp)
            glowView = view
            attachedWindowManager = wm
            attachedViaAccessibility = false
        }.onFailure { e ->
            Log.w(TAG, "App overlay glow attach failed: ${e.message}")
            glowView = null
            attachedWindowManager = null
        }
    }

    private fun buildLayoutParams(windowType: Int): WindowManager.LayoutParams =
        WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

    private fun detachOnMain() {
        val view = glowView ?: return
        val wm = attachedWindowManager
        glowView = null
        attachedWindowManager = null
        attachedViaAccessibility = false
        view.stopFlowAnimation()
        runCatching { wm?.removeViewImmediate(view) }
    }

    /**
     * 自绘多层次渐变彩虹流光边框视图（无锯齿、零触摸拦截、自适应深浅色透明度）。
     */
    private class RainbowEdgeGlowView(context: Context) : View(context) {

        private val rainbowColors = intArrayOf(
            0xFFFF5E9A.toInt(), // 玫瑰粉
            0xFFA855F7.toInt(), // 幻紫
            0xFF3B82F6.toInt(), // 晴蓝
            0xFF14B8A6.toInt(), // 青碧
            0xFFF59E0B.toInt(), // 琥珀金
            0xFFFB7185.toInt(), // 珊瑚红
            0xFFFF5E9A.toInt(), // 闭环无缝衔接
        )

        private val outerHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(20f)
        }
        private val midGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(10f)
        }
        private val innerRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(3.5f)
        }

        private val shaderMatrix = Matrix()
        private val rectOuter = RectF()
        private val rectMid = RectF()
        private val rectInner = RectF()
        private var sweepGradient: SweepGradient? = null
        private var rotationDeg: Float = 0f
        private var isDark: Boolean = true
        private var animator: ValueAnimator? = null

        private val cornerRadius = dp(28f)

        init {
            isClickable = false
            isFocusable = false
            applyThemeAlpha()
        }

        fun setDarkTheme(dark: Boolean) {
            if (isDark == dark) return
            isDark = dark
            applyThemeAlpha()
            invalidate()
        }

        private fun applyThemeAlpha() {
            // 深色背景下辉光略柔、浅色背景下保持清晰而不刺眼
            outerHaloPaint.alpha = if (isDark) 46 else 38
            midGlowPaint.alpha = if (isDark) 96 else 84
            innerRimPaint.alpha = if (isDark) 232 else 210
        }

        fun startFlowAnimation() {
            if (animator?.isRunning == true) return
            animator?.cancel()
            animator = ValueAnimator.ofFloat(0f, 360f).apply {
                duration = ROTATION_DURATION_MS
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener { va ->
                    rotationDeg = va.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        fun stopFlowAnimation() {
            animator?.cancel()
            animator = null
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            if (w <= 0 || h <= 0) return
            val sg = SweepGradient(w / 2f, h / 2f, rainbowColors, null)
            sweepGradient = sg
            outerHaloPaint.shader = sg
            midGlowPaint.shader = sg
            innerRimPaint.shader = sg

            val halfOuter = outerHaloPaint.strokeWidth / 2f
            val halfMid = midGlowPaint.strokeWidth / 2f
            val halfInner = innerRimPaint.strokeWidth / 2f
            rectOuter.set(halfOuter * 0.35f, halfOuter * 0.35f, w - halfOuter * 0.35f, h - halfOuter * 0.35f)
            rectMid.set(halfMid * 0.45f, halfMid * 0.45f, w - halfMid * 0.45f, h - halfMid * 0.45f)
            rectInner.set(halfInner * 0.55f, halfInner * 0.55f, w - halfInner * 0.55f, h - halfInner * 0.55f)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val sg = sweepGradient ?: return
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            shaderMatrix.reset()
            shaderMatrix.postRotate(rotationDeg, w / 2f, h / 2f)
            sg.setLocalMatrix(shaderMatrix)

            canvas.drawRoundRect(rectOuter, cornerRadius, cornerRadius, outerHaloPaint)
            canvas.drawRoundRect(rectMid, cornerRadius, cornerRadius, midGlowPaint)
            canvas.drawRoundRect(rectInner, cornerRadius, cornerRadius, innerRimPaint)
        }

        override fun onDetachedFromWindow() {
            stopFlowAnimation()
            super.onDetachedFromWindow()
        }

        private fun dp(value: Float): Float =
            TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics)
    }
}
