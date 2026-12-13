package com.dsh.remote.ui.screens.chat

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Agent 思考动效引擎：把 agent-thinking-animations.js 的 10 套 7×7 LED 动效逐条翻译到 Compose。
 * 统一约定：gridSize=7、speed=1（时间由外部传入的 [timeSec] 决定）、粒子为小正方形（呼应用户偏好）。
 * 纯绘制、无状态（sphere3d 的点集是固定的斐波那契球，惰性缓存），逐帧只重绘 Canvas，不触发重组。
 */
internal object ThinkingEffects {

    data class Preset(
        val id: String,
        val code: String,
        val title: String,
        val subtitle: String,
        val color: Color,
        val bgDotAlpha: Float = 0.14f,
    )

    val PRESETS: List<Preset> = listOf(
        Preset("01-neural-pulse", "01", "神经网络脉冲", "Neural Pulse", Color(0xFFFF5A52)),
        Preset("02-orbit-ring", "02", "环形旋转扫描", "Orbiting Ring", Color(0xFF38BDF8)),
        Preset("03-core-breathing", "03", "中心核心呼吸", "Core Breathing", Color(0xFFF59E0B)),
        Preset("04-matrix-rain", "04", "矩阵数字雨", "Matrix Rain", Color(0xFFC084FC)),
        Preset("05-edge-walker", "05", "边缘折线游走", "Edge Walker", Color(0xFF60A5FA)),
        Preset("06-audio-equalizer", "06", "音频声波均衡器", "Audio Equalizer", Color(0xFFFBBF24)),
        Preset("07-radar-sweep", "07", "雷达扇形扫描", "Radar Sweep", Color(0xFFA855F7)),
        Preset("08-particle-swarm", "08", "粒子游走集群", "Particle Swarm", Color(0xFFF472B6)),
        Preset("09-3d-dot-sphere", "09", "立体点阵光球", "3D Dot Sphere", Color(0xFF22D3EE), 0.12f),
        Preset("10-3d-particle-globe", "10", "3D 粒子旋转球", "3D Particle Globe", Color(0xFF34D399), 0.12f),
    )

    fun presetOf(id: String): Preset = PRESETS.firstOrNull { it.id == id } ?: PRESETS[0]

    /** 密度归一到 5..13 的奇数。 */
    fun normalizeGrid(raw: Int): Int {
        val v = raw.coerceIn(5, 13)
        return if (v % 2 == 1) v else if (v < 13) v + 1 else v - 1
    }

    /** 一种效果在某格 (x,y) 于时间 t 的亮度，返回 0..1。与 JS 的 mode() 一一对应。 */
    private fun intensity(presetId: String, x: Int, y: Int, t: Float, n: Int): Float {
        val cx = (n - 1) / 2f
        val cy = (n - 1) / 2f
        return when (presetId) {
            "01-neural-pulse" -> {
                val dist = hypot(x - cx, y - cy)
                val wave = sin(dist * 1.15f - t * 4.2f)
                val noise = sin(x * 2.3f + t * 3.1f) * cos(y * 2.1f - t * 2.7f)
                (wave * 0.55f + noise * 0.45f + 0.35f).coerceIn(0f, 1f)
            }
            "02-orbit-ring" -> {
                val dx = x - cx
                val dy = y - cy
                val r = hypot(dx, dy)
                val targetR = (n - 1) * 0.37f
                if (kotlin.math.abs(r - targetR) > 0.78f) 0f
                else {
                    val angle = atan2(dy, dx)
                    var diff = ((t * 3.6f) % (2f * PI.toFloat())) - PI.toFloat()
                    diff = (diff - angle) % (2f * PI.toFloat())
                    if (diff < 0) diff += 2f * PI.toFloat()
                    val span = PI.toFloat() * 1.35f
                    if (diff < span) (1f - diff / span).pow(1.8f) else 0f
                }
            }
            "03-core-breathing" -> {
                val dist = max(kotlin.math.abs(x - cx), kotlin.math.abs(y - cy))
                val pulse = (sin(t * 3.5f) + 1f) / 2f
                val maxR = (n - 1) * 0.44f
                val radius = 0.6f + pulse * maxR
                val v = 1f - kotlin.math.abs(dist - radius) * 0.9f
                val core = if (dist <= 1.05f) 0.5f + 0.5f * pulse else 0f
                max(v * 0.85f, core).coerceIn(0f, 1f)
            }
            "04-matrix-rain" -> {
                val speed = 2.8f + (x % 3) * 0.9f
                val offset = (x * 1.7f) % n
                val head = (t * speed + offset) % (n + 3)
                val dist = head - y
                if (dist < 0 || dist > 3.2f) 0f else (1f - dist / 3.2f).pow(1.5f)
            }
            "05-edge-walker" -> {
                val max = n - 1
                val idx = when {
                    y == 0 -> x
                    x == max -> max + y
                    y == max -> max * 2 + (max - x)
                    x == 0 -> max * 3 + (max - y)
                    else -> -1
                }
                if (idx == -1) 0f
                else {
                    val perimeter = max * 4f
                    var diff = (t * 14f) % perimeter - idx
                    if (diff < 0) diff += perimeter
                    val tailLen = max(6f, (perimeter * 0.33f).toInt().toFloat())
                    if (diff < tailLen) (1f - diff / tailLen).pow(1.6f) else 0f
                }
            }
            "06-audio-equalizer" -> {
                val amp = (sin(t * 4.5f + x * 0.95f) * 0.5f + 0.5f) * (cy * 0.95f) + 0.45f
                val dist = kotlin.math.abs(y - cy)
                if (dist > amp) 0f else 0.4f + 0.6f * (1f - dist / (amp + 0.01f))
            }
            "07-radar-sweep" -> {
                val angle = atan2(y - cy, x - cx)
                var diff = (((t * 3.0f) % (2f * PI.toFloat())) - PI.toFloat()) - angle
                while (diff < 0) diff += 2f * PI.toFloat()
                while (diff > 2f * PI.toFloat()) diff -= 2f * PI.toFloat()
                val sector = PI.toFloat() * 0.85f
                if (diff < sector) (1f - diff / sector).pow(2.0f) else 0f
            }
            "08-particle-swarm" -> {
                val spread = cx * 0.82f
                val p1x = cx + cos(t * 2.1f) * spread
                val p1y = cy + sin(t * 2.7f) * spread
                val p2x = cx + sin(t * 1.9f + 2f) * (spread * 0.9f)
                val p2y = cy + cos(t * 2.3f + 1f) * (spread * 0.9f)
                val p3x = cx + cos(t * 3.1f + 4f) * (spread * 0.68f)
                val p3y = cy + sin(t * 2.0f + 3f) * (spread * 0.68f)
                val d = min(min(hypot(x - p1x, y - p1y), hypot(x - p2x, y - p2y)), hypot(x - p3x, y - p3y))
                (1f - d / 1.85f).coerceAtLeast(0f)
            }
            "09-3d-dot-sphere" -> {
                val radius = (n - 1) / 2f + 0.35f
                val nx = (x - cx) / radius
                val ny = (y - cy) / radius
                val r2 = nx * nx + ny * ny
                if (r2 > 1f) 0f
                else {
                    val nz = sqrt(1f - r2)
                    val lx = cos(t * 2.2f) * 0.72f
                    val ly = sin(t * 1.6f) * 0.55f
                    val lz = 0.65f
                    val lLen = hypot(hypot(lx, ly), lz)
                    val diffuse = ((nx * lx + ny * ly + nz * lz) / lLen).coerceAtLeast(0f)
                    val spec = diffuse.pow(4) * 0.65f
                    val lon = atan2(nx, nz) + t * 2.6f
                    val band = ((sin(lon * 2f) + 1f) * 0.5f).pow(3) * 0.45f * nz
                    max(0.08f, (diffuse * 0.7f + spec + band).coerceAtMost(1f))
                }
            }
            else -> 0f
        }
    }

    /** 斐波那契球面点集（10 号专属，惰性缓存）。 */
    private var globePts: List<FloatArray>? = null
    private fun fibonacciSphere(count: Int): List<FloatArray> {
        globePts?.let { if (it.size == count) return it }
        val goldenAngle = PI * (3 - sqrt(5.0))
        val pts = (0 until count).map { i ->
            val y = 1 - (i / max(1, count - 1).toDouble()) * 2
            val r = sqrt(max(0.0, 1 - y * y))
            val theta = goldenAngle * i
            floatArrayOf((cos(theta) * r).toFloat(), y.toFloat(), (sin(theta) * r).toFloat())
        }
        globePts = pts
        return pts
    }

    /**
     * 绘制一帧：gridSize×gridSize 网格用方形粒子；10 号 sphere3d 走独立的球面投影绘制。
     * [particleScale] 粒子大小系数（0.6..1.6），[gridSize] 点阵密度（5..13 奇数）。
     * [colorOverride] 非空时覆盖预设主色（例如报错态统一转红）。
     */
    internal fun drawFrame(
        scope: DrawScope,
        presetId: String,
        timeSec: Float,
        canvasSizePx: Float,
        gridSize: Int = 7,
        particleScale: Float = 1f,
        colorOverride: Color? = null,
        alphaMultiplier: Float = 1f,
    ) {
        val preset = presetOf(presetId)
        val color = colorOverride ?: preset.color
        val t = timeSec   // speed 固定为 1，外部已换算
        val grid = normalizeGrid(gridSize)

        if (presetId == "10-3d-particle-globe") {
            drawGlobe(scope, color, t, canvasSizePx, grid, particleScale, alphaMultiplier)
            return
        }

        val pad = 3f
        val step = (canvasSizePx - pad * 2f) / (grid - 1)
        // 小正方形边长随密度自适应（密度越高粒子越小，避免重叠），再乘用户调节系数
        val baseSide = ((step * 0.62f).coerceIn(1.6f, 4.4f)) * particleScale
        for (gy in 0 until grid) {
            for (gx in 0 until grid) {
                val px = pad + gx * step
                val py = pad + gy * step
                val v = intensity(presetId, gx, gy, t, grid)
                // 暗淡底点方块
                scope.drawRect(
                    color = color.copy(alpha = preset.bgDotAlpha * alphaMultiplier),
                    topLeft = Offset(px - baseSide / 2f, py - baseSide / 2f),
                    size = Size(baseSide, baseSide),
                )
                if (v > 0.05f) {
                    val side = baseSide + v * (baseSide * 0.32f)
                    scope.drawRect(
                        color = if (v > 0.82f) Color.White else color,
                        topLeft = Offset(px - side / 2f, py - side / 2f),
                        size = Size(side, side),
                        alpha = v * alphaMultiplier,
                    )
                }
            }
        }
    }

    private fun drawGlobe(
        scope: DrawScope, color: Color, t: Float, canvasSizePx: Float,
        grid: Int, particleScale: Float, alphaMultiplier: Float,
    ) {
        val count = grid * grid
        val pts = fibonacciSphere(count)
        val cx = canvasSizePx / 2f
        val cy = canvasSizePx / 2f
        val sphereR = canvasSizePx * 0.41f
        val rotY = t * 1.45f
        val rotX = sin(t * 0.85f) * 0.45f + 0.35f
        val cosY = cos(rotY); val sinY = sin(rotY)
        val cosX = cos(rotX); val sinX = sin(rotX)
        data class Proj(val px: Float, val py: Float, val z: Float, val depth: Float)
        val projected = pts.map { p ->
            val x1 = p[0] * cosY - p[2] * sinY
            val z1 = p[0] * sinY + p[2] * cosY
            val y2 = p[1] * cosX - z1 * sinX
            val z2 = p[1] * sinX + z1 * cosX
            val depth = (z2 + 1f) * 0.5f
            val perspective = 1.55f / (2.15f - z2 * 0.55f)
            Proj(cx + x1 * sphereR * perspective, cy + y2 * sphereR * perspective, z2, depth)
        }.sortedBy { it.z }
        // 球面粒子随密度自适应，再乘用户调节系数
        val baseSide = (canvasSizePx / (grid * 2.3f)).coerceIn(1.4f, 2.8f) * particleScale
        for (pt in projected) {
            val alpha = (0.14f + pt.depth.pow(1.5f) * 0.86f) * alphaMultiplier
            val side = baseSide + pt.depth * baseSide * 0.5f
            scope.drawRect(
                color = if (pt.depth > 0.84f) Color.White else color,
                topLeft = Offset(pt.px - side / 2f, pt.py - side / 2f),
                size = Size(side, side),
                alpha = alpha,
            )
        }
    }
}

/**
 * 通用的思考动效画布：运行态逐帧推进时间，非运行态静止一帧。
 * [presetId] 由本地偏好决定；[colorOverride] 用于报错态转红。
 */
@Composable
internal fun ThinkingEffectCanvas(
    presetId: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    colorOverride: Color? = null,
    alphaMultiplier: Float = 1f,
    gridSize: Int = ThinkingEffectPrefs.gridSize.value,
    particleScale: Float = ThinkingEffectPrefs.particleScale.value,
) {
    val timeSec = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    if (active) {
        androidx.compose.runtime.LaunchedEffect(Unit) {
            while (true) {
                androidx.compose.runtime.withFrameNanos { now ->
                    timeSec.floatValue = now / 1_000_000_000f
                }
            }
        }
    }
    Canvas(modifier = modifier) {
        ThinkingEffects.drawFrame(
            scope = this,
            presetId = presetId,
            timeSec = timeSec.floatValue,
            canvasSizePx = size.minDimension,
            gridSize = gridSize,
            particleScale = particleScale,
            colorOverride = colorOverride,
            alphaMultiplier = alphaMultiplier,
        )
    }
}
