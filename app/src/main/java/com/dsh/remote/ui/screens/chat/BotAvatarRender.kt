package com.dsh.remote.ui.screens.chat

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Image-bot 当前主线引擎（src/bot/ Grok 引擎）的 Kotlin 移植。
 *
 * 对齐上游 INTERFACES-bot.md / INTERFACES-core.md（c17c85f + 152dd3c）：
 * - ring.ts   48 点闭合眼环（超椭圆 + 眼睑/弯曲/倾斜），15 种表情库，逐点插值 → ringPath；
 * - spring.ts 三缓冲 + 二阶阻尼弹簧（k=220, c=18）+ 独立眨眼 + 视线低通；
 * - scheduler.ts 双节奏状态机（表情池轮换 / 独立眨眼）+ poke + 休眠唤醒；
 * - palettes.ts 12 套黏土色板 + OKLCH 派生；
 * - effects.ts 轨道粒子（Orbit）+ 通知角标（Badge）；
 * - pose.ts   身体节拍（呼吸/弹跳/歪头/粒子绽放）保持扁平近似。
 *
 * Compose Canvas 扁平绘制（不依赖 WebView / JS），保证所有机型稳定显示。
 */

internal const val EYE_W = 4f
internal const val EYE_H = 11f
internal const val GAZE_X = 1.5f
internal const val GAZE_Y = 1.1f

internal data class P2(val x: Float, val y: Float)

private const val TAU = (PI * 2).toFloat()
private fun clampF(v: Float, lo: Float, hi: Float) = min(hi, max(lo, v))
private fun smooth(u: Float): Float { val x = clampF(u, 0f, 1f); return x * x * (3 - 2 * x) }
private fun mix(a: Float, b: Float, k: Float) = a + (b - a) * k
private fun fmt(n: Float): String {
    val r = (n * 100).toInt() / 100f
    return if (r == 0f) "0" else r.toString()
}

// ---------------------------------------------------------------------------
// ring.ts — 48 点闭合眼环
// ---------------------------------------------------------------------------

internal const val POINT_COUNT = 48

internal data class RingParams(
    val rx: Float,
    val ry: Float,
    val n: Float = 2.6f,
    val squintTop: Float = 0f,
    val squintBottom: Float = 0f,
    val bend: Float = 0f,
    val lidY: Float? = null,
    val lidSlope: Float = 0f,
    val floorY: Float? = null,
    val floorSlope: Float = 0f,
    val shear: Float = 0f,
    val tilt: Float = 0f,
    val dx: Float = 0f,
    val dy: Float = 0f,
)

internal typealias EyeRing = List<P2>
internal typealias EyePair = List<EyeRing> // [左眼, 右眼]

private fun superell(c: Float, e: Float, r: Float) =
    Math.signum(c) * c.let { kotlin.math.abs(it) }.pow(e) * r

internal fun createEyeRing(p: RingParams): EyeRing {
    val e = 2f / p.n
    val out = ArrayList<P2>(POINT_COUNT)
    for (i in 0 until POINT_COUNT) {
        val theta = (i.toFloat() / POINT_COUNT) * TAU
        val c = cos(theta)
        val s = sin(theta)
        var x = superell(c, e, p.rx)
        var y = superell(s, e, p.ry)
        if (y < 0 && p.squintTop != 0f) y *= 1 - p.squintTop
        if (y > 0 && p.squintBottom != 0f) y *= 1 - p.squintBottom
        if (p.bend != 0f) y += p.bend * x * x / (p.rx * p.rx)
        p.lidY?.let { line ->
            val l = line + p.lidSlope * x
            if (y < l) y = l
        }
        p.floorY?.let { line ->
            val l = line + p.floorSlope * x
            if (y > l) y = l
        }
        if (p.shear != 0f) x += p.shear * y
        out.add(P2(x, y))
    }
    return transformRing(out, p.tilt, p.dx, p.dy)
}

private fun transformRing(ring: EyeRing, tilt: Float, dx: Float, dy: Float): EyeRing {
    val c = cos(tilt); val s = sin(tilt)
    return ring.map { P2(it.x * c - it.y * s + dx, it.x * s + it.y * c + dy) }
}

/** 任意星形闭合折线 → 48 点眼环（沿各角度射线取最远交点）。 */
internal fun ringFromPolygon(poly: List<P2>, origin: P2 = P2(0f, 0f)): EyeRing {
    val out = ArrayList<P2>(POINT_COUNT)
    for (i in 0 until POINT_COUNT) {
        val theta = (i.toFloat() / POINT_COUNT) * TAU
        val ux = cos(theta); val uy = sin(theta)
        var best = 0f
        for (k in poly.indices) {
            val j = (k - 1 + poly.size) % poly.size
            val a = poly[j]; val b = poly[k]
            val ax = a.x - origin.x; val ay = a.y - origin.y
            val ex = b.x - a.x; val ey = b.y - a.y
            val den = ux * ey - uy * ex
            if (den.let { kotlin.math.abs(it) } < 1e-6f) continue
            val t = (ax * ey - ay * ex) / den
            val u = (ax * uy - ay * ux) / den
            if (t > best && u >= 0f && u <= 1f) best = t
        }
        out.add(P2(origin.x + ux * best, origin.y + uy * best))
    }
    return out
}

/** 心形眼（160 点参数方程 → 重排 48 点）。 */
internal fun heartRing(halfWidth: Float, dy: Float = 0f): EyeRing {
    val poly = ArrayList<P2>(160)
    for (k in 0 until 160) {
        val t = (k.toFloat() / 160) * TAU
        val x = 16 * sin(t).pow(3)
        val y = -(13 * cos(t) - 5 * cos(2 * t) - 2 * cos(3 * t) - cos(4 * t))
        poly.add(P2(x / 16 * halfWidth, y / 16 * halfWidth + 0.1f * halfWidth))
    }
    return ringFromPolygon(poly).map { P2(it.x, it.y + dy) }
}

/** 镜像且保持索引约定（0 仍在 3 点钟、顺时针）。 */
internal fun mirrorRing(ring: EyeRing): EyeRing {
    val n = ring.size
    return (0 until n).map { i ->
        val p = ring[((n / 2 - i) % n + n) % n]
        P2(-p.x, p.y)
    }
}

private fun pair(left: RingParams, right: RingParams? = null): EyePair {
    val l = createEyeRing(left)
    val r = right?.let { createEyeRing(it) } ?: l
    return listOf(l, mirrorRing(r))
}

/** 15 种表情库（上游 LIBRARY 逐字移植；参数写左眼，x 正 = 朝鼻梁内角）。 */
private val LIBRARY: Map<AvatarMood, EyePair> = mapOf(
    AvatarMood.NEUTRAL to pair(RingParams(2.1f, 5.4f)),
    AvatarMood.HAPPY to pair(RingParams(2.9f, 1.5f, bend = 2.6f, dy = -0.6f)),
    AvatarMood.JOY to pair(RingParams(3.2f, 1.9f, bend = 3.4f, n = 2.2f, dy = -0.9f)),
    AvatarMood.LOVE to listOf(heartRing(3.2f, -0.2f), mirrorRing(heartRing(3.2f, -0.2f))),
    AvatarMood.SURPRISED to pair(RingParams(2.9f, 5.8f, n = 2.15f)),
    AvatarMood.CURIOUS to pair(
        RingParams(2.4f, 5.8f, n = 2.3f),
        RingParams(2.0f, 4.6f, squintTop = 0.25f, dy = 0.5f),
    ),
    AvatarMood.SKEPTICAL to pair(
        RingParams(2.2f, 5.2f),
        RingParams(2.4f, 5.2f, lidY = -0.9f, lidSlope = 0.15f),
    ),
    AvatarMood.SLEEPY to pair(RingParams(2.6f, 5.2f, lidY = 1.6f)),
    AvatarMood.BORED to pair(RingParams(2.5f, 5.2f, lidY = -0.5f, squintBottom = 0.15f)),
    AvatarMood.SAD to pair(RingParams(2.3f, 5.0f, lidY = -1.6f, lidSlope = -0.75f, dy = 0.6f)),
    AvatarMood.ANGRY to pair(RingParams(2.5f, 5.2f, lidY = -1.2f, lidSlope = 0.95f)),
    AvatarMood.FOCUSED to pair(RingParams(2.8f, 5.4f, squintTop = 0.5f, squintBottom = 0.38f)),
    AvatarMood.CONFUSED to pair(
        RingParams(2.2f, 5.6f, tilt = 0.18f),
        RingParams(1.8f, 4.0f, tilt = 0.28f, dy = -0.8f),
    ),
    AvatarMood.SHY to pair(RingParams(2.0f, 3.5f, squintTop = 0.2f, dy = 1.8f)),
    AvatarMood.SMUG to pair(RingParams(2.6f, 4.6f, lidY = -0.6f, lidSlope = -0.25f, bend = -0.7f, squintBottom = 0.25f)),
)

internal val EXPRESSIONS: List<AvatarMood> = LIBRARY.keys.toList()

internal fun expressionRings(mood: AvatarMood): EyePair {
    val src = LIBRARY[mood] ?: LIBRARY.getValue(AvatarMood.NEUTRAL)
    return listOf(src[0].map { P2(it.x, it.y) }, src[1].map { P2(it.x, it.y) })
}

internal fun clonePair(p: EyePair): EyePair = p.map { r -> r.map { P2(it.x, it.y) } }

internal fun lerpPair(a: EyePair, b: EyePair, t: Float): EyePair =
    (0..1).map { e ->
        (0 until POINT_COUNT).map { i ->
            P2(
                a[e][i].x + (b[e][i].x - a[e][i].x) * t,
                a[e][i].y + (b[e][i].y - a[e][i].y) * t,
            )
        }
    }

/** 眼环 → 光滑闭合路径（每顶点一条二次曲线，边中点相接）。 */
internal fun ringPath(ring: EyeRing, cx: Float, cy: Float, scale: Float, blink: Float = 1f, dx: Float = 0f, dy: Float = 0f): android.graphics.Path {
    val n = ring.size
    fun X(i: Int) = cx + dx + ring[i % n].x * scale
    fun Y(i: Int) = cy + dy + ring[i % n].y * scale * blink
    fun mx(i: Int) = (X(i) + X(i + 1)) / 2f
    fun my(i: Int) = (Y(i) + Y(i + 1)) / 2f
    val path = android.graphics.Path()
    path.moveTo(mx(n - 1), my(n - 1))
    for (i in 0 until n) path.quadTo(X(i), Y(i), mx(i), my(i))
    path.close()
    return path
}

// ---------------------------------------------------------------------------
// spring.ts — 三缓冲 + 二阶阻尼弹簧
// ---------------------------------------------------------------------------

internal class SpringEyeEngine(initialMood: AvatarMood = AvatarMood.NEUTRAL) {
    private var source = clonePair(expressionRings(initialMood))
    private var target = clonePair(expressionRings(initialMood))
    private var display = clonePair(expressionRings(initialMood))
    private var currentMood = initialMood
    private var springX = 1f
    private var springV = 0f

    private var blinkElapsed = 0f
    private var blinkDuration = 0.15f
    private var blinkActive = false
    private var blinkNextDelay: Float? = null
    private var blinkScale = 1f
    private var lookTarget = P2(0f, 0f)
    private var lookCurrent = P2(0f, 0f)

    val mood: AvatarMood get() = currentMood

    fun setExpression(mood: AvatarMood, immediate: Boolean = false) {
        if (mood == currentMood && !immediate && springX > 0.999f && springV.let { kotlin.math.abs(it) } < 0.01f) return
        currentMood = mood
        val next = expressionRings(mood)
        if (immediate) {
            source = clonePair(next); target = clonePair(next); display = clonePair(next)
            springX = 1f; springV = 0f
        } else {
            source = clonePair(display); target = next; springX = 0f; springV = 0f
        }
    }

    fun triggerBlink(double: Boolean = false, duration: Float = 0.15f) {
        blinkActive = true
        blinkElapsed = 0f
        blinkDuration = duration.coerceAtLeast(0.08f)
        blinkNextDelay = if (double) 0.08f else null
    }

    fun setLookTarget(x: Float, y: Float, immediate: Boolean = false) {
        lookTarget = P2(clampF(x, -1f, 1f), clampF(y, -1f, 1f))
        if (immediate) lookCurrent = lookTarget
    }

    fun update(dt: Float) {
        val d = clampF(dt, 0f, 0.05f)
        // 二阶阻尼弹簧（子步积分）
        if ((springX - 1f).let { kotlin.math.abs(it) } > 1e-4f || springV.let { kotlin.math.abs(it) } > 1e-3f) {
            val steps = max(1, (d / (1f / 120)).toInt() + 1)
            val sd = d / steps
            repeat(steps) {
                val force = -220f * (springX - 1f)
                val damper = -18f * springV
                springV += (force + damper) * sd
                springX += springV * sd
            }
            if ((springX - 1f).let { kotlin.math.abs(it) } <= 1e-4f && springV.let { kotlin.math.abs(it) } <= 1e-3f) {
                springX = 1f; springV = 0f
            }
            display = lerpPair(source, target, springX)
        }
        // 独立眨眼缩放
        if (blinkActive) {
            blinkElapsed += d
            if (blinkElapsed < blinkDuration) {
                val u = blinkElapsed / blinkDuration
                blinkScale = 1 - (1 - 0.08f) * sin((PI * u).toFloat())
            } else if (blinkNextDelay != null) {
                val gap = blinkElapsed - blinkDuration
                if (gap < blinkNextDelay!!) {
                    blinkScale = 1f
                } else {
                    blinkActive = true; blinkElapsed = gap - blinkNextDelay!!; blinkNextDelay = null
                    val u = min(1f, blinkElapsed / blinkDuration)
                    blinkScale = 1 - (1 - 0.08f) * sin((PI * u).toFloat())
                }
            } else {
                blinkActive = false; blinkScale = 1f
            }
        } else blinkScale = 1f
        // 视线低通（帧率无关）
        val alpha = 1 - kotlin.math.exp(-10f * d)
        lookCurrent = P2(
            lookCurrent.x + (lookTarget.x - lookCurrent.x) * alpha,
            lookCurrent.y + (lookTarget.y - lookCurrent.y) * alpha,
        )
    }

    fun rings(): EyePair = display
    fun blink(): Float = blinkScale
    fun look(): P2 = lookCurrent
    fun isSettled(): Boolean = springX == 1f && springV == 0f && !blinkActive && blinkScale == 1f &&
        lookCurrent.x == lookTarget.x && lookCurrent.y == lookTarget.y
}

// ---------------------------------------------------------------------------
// palettes.ts — 12 套黏土色板 + OKLCH 派生
// ---------------------------------------------------------------------------

internal data class BotPalette(
    val id: String, val name: String,
    val base: String, val highlight: String, val shadow: String, val eye: String, val accent: String,
)

internal val PALETTES = listOf(
    BotPalette("coral", "赤陶橙", "#ff6a1a", "#ffd4b8", "#8c2800", "#141622", "#ffaa66"),
    BotPalette("cobalt", "钴蓝", "#2563eb", "#bfdbfe", "#132a73", "#fafaff", "#60a5fa"),
    BotPalette("emerald", "薄荷翠", "#10b981", "#ccfbf1", "#064e3b", "#141622", "#5eead4"),
    BotPalette("amber", "琥珀金", "#f59e0b", "#fef3c7", "#78350f", "#141622", "#fcd34d"),
    BotPalette("crimson", "绯红", "#ef4444", "#fecaca", "#7f1d1d", "#fafaff", "#fca5a5"),
    BotPalette("violet", "暮紫", "#8b5cf6", "#ede9fe", "#4c1d95", "#fafaff", "#c4b5fd"),
    BotPalette("teal", "深海青", "#0d9488", "#ccfbf1", "#11423e", "#fafaff", "#2dd4bf"),
    BotPalette("rose", "蔷薇粉", "#ec4899", "#fce7f3", "#831843", "#fafaff", "#f9a8d4"),
    BotPalette("indigo", "靛青", "#4f46e5", "#e0e7ff", "#1e1b4b", "#fafaff", "#818cf8"),
    BotPalette("lime", "青柠", "#84cc16", "#f7fee7", "#365314", "#141622", "#bef264"),
    BotPalette("obsidian", "黑曜石", "#27272a", "#71717a", "#09090b", "#fafaff", "#a1a1aa"),
    BotPalette("pearl", "陶瓷白", "#ede9e2", "#ffffff", "#9c9284", "#141622", "#ff6a1a"),
)

internal fun findPalette(idOrColor: String?): BotPalette? {
    if (idOrColor == null) return null
    val key = idOrColor.trim().lowercase()
    return PALETTES.find { it.id == key || it.base.lowercase() == key }
}

// ---------------------------------------------------------------------------
// scheduler.ts — 双节奏状态机
// ---------------------------------------------------------------------------

internal data class StateCadence(
    val pool: List<AvatarMood>,
    val moodLo: Float, val moodHi: Float,
    val blinkLo: Float, val blinkHi: Float,
    val blinkDur: Float,
)

internal fun cadenceOf(stateKey: String): StateCadence = when (stateKey) {
    "thinking" -> StateCadence(
        listOf(AvatarMood.CURIOUS, AvatarMood.SKEPTICAL, AvatarMood.FOCUSED, AvatarMood.CONFUSED),
        3.5f, 7.0f, 2.4f, 4.2f, 0.16f)
    "working" -> StateCadence(
        listOf(AvatarMood.FOCUSED, AvatarMood.SMUG, AvatarMood.JOY, AvatarMood.NEUTRAL),
        2.8f, 5.5f, 1.9f, 3.2f, 0.13f)
    "waiting" -> StateCadence(
        listOf(AvatarMood.BORED, AvatarMood.SLEEPY, AvatarMood.SHY, AvatarMood.CURIOUS),
        3.8f, 7.2f, 2.8f, 4.8f, 0.22f)
    "blocked" -> StateCadence(
        listOf(AvatarMood.SAD, AvatarMood.CONFUSED, AvatarMood.ANGRY),
        2.4f, 4.8f, 2.2f, 3.6f, 0.15f)
    "done" -> StateCadence(
        listOf(AvatarMood.JOY, AvatarMood.LOVE, AvatarMood.HAPPY),
        2.0f, 4.2f, 2.0f, 3.4f, 0.14f)
    "alert" -> StateCadence(
        listOf(AvatarMood.SURPRISED, AvatarMood.ANGRY, AvatarMood.FOCUSED),
        1.8f, 3.5f, 1.6f, 2.8f, 0.12f)
    else -> StateCadence(
        listOf(AvatarMood.NEUTRAL, AvatarMood.HAPPY, AvatarMood.CURIOUS, AvatarMood.SHY, AvatarMood.SLEEPY),
        3.2f, 6.8f, 2.2f, 3.8f, 0.15f)
}

// ---------------------------------------------------------------------------
// pose.ts — 身体节拍（无状态噪声 + 状态姿态）
// ---------------------------------------------------------------------------

internal fun hashString(s: String): Int {
    var h = -2128831035
    for (ch in s) { h = h xor ch.code; h *= 16777619 }
    return h
}

internal fun noise(seed: Int, n: Int): Float {
    var h = (seed xor (n * -1640531535)).toLong() and 0xFFFFFFFFL
    h = ((h xor (h ushr 16)) * 0x85EBCA6BL) and 0xFFFFFFFFL
    h = ((h xor (h ushr 13)) * 0xC2B2AE35L) and 0xFFFFFFFFL
    h = h xor (h ushr 16)
    return (h and 0xFFFFFFFFL).toFloat() / 4294967296f
}

internal data class BodyPose(
    val lift: Float = 0f, val sx: Float = 1f, val sy: Float = 1f, val roll: Float = 0f,
    val dots: Float = 0f, val bang: Float = 0f, val bloom: Float = 0f, val bloomAge: Float = 0f,
)

internal data class MoodBody(val pace: Float, val roll: Float, val blinkSlot: Float, val blinkDur: Float)

internal fun moodBody(mood: AvatarMood): MoodBody = when (mood) {
    AvatarMood.NEUTRAL -> MoodBody(1f, 0f, 4.2f, 0.19f)
    AvatarMood.HAPPY -> MoodBody(1.15f, 0f, 3.6f, 0.19f)
    AvatarMood.JOY -> MoodBody(1.3f, 0f, 3.1f, 0.19f)
    AvatarMood.LOVE -> MoodBody(1.25f, 0f, 3.1f, 0.16f)
    AvatarMood.SURPRISED -> MoodBody(1.5f, 0f, 2.4f, 0.13f)
    AvatarMood.CURIOUS -> MoodBody(1.05f, 5f, 3.2f, 0.19f)
    AvatarMood.SKEPTICAL -> MoodBody(0.95f, 3.5f, 4.8f, 0.19f)
    AvatarMood.SLEEPY -> MoodBody(0.55f, -3f, 7.4f, 0.46f)
    AvatarMood.BORED -> MoodBody(0.72f, -4f, 6.0f, 0.3f)
    AvatarMood.SAD -> MoodBody(0.78f, -4.5f, 5.5f, 0.28f)
    AvatarMood.ANGRY -> MoodBody(0.9f, -2.5f, 5.6f, 0.14f)
    AvatarMood.FOCUSED -> MoodBody(1.2f, 0f, 5.2f, 0.14f)
    AvatarMood.CONFUSED -> MoodBody(0.95f, 6.5f, 3.5f, 0.19f)
    AvatarMood.SHY -> MoodBody(0.9f, -4f, 3.0f, 0.19f)
    AvatarMood.SMUG -> MoodBody(0.95f, 3f, 4.4f, 0.19f)
}

internal fun blinkAt(seed: Int, t: Float, slot: Float, dur: Float): Float {
    val s = (t / slot).toInt()
    var closure = 0f
    for (ss in intArrayOf(s - 1, s)) {
        val start = ss * slot + 0.5f + noise(seed, ss * 2) * (slot - 1.3f)
        val starts = if (noise(seed, ss * 2 + 1) > 0.8f) floatArrayOf(start, start + dur * 1.8f) else floatArrayOf(start)
        for (b in starts) {
            val u = (t - b) / dur
            if (u > 0 && u < 1) closure = max(closure, sin((PI * u).toFloat()))
        }
    }
    return closure
}

internal fun wanderAt(seed: Int, t: Float): P2 {
    val slot = 1.9f
    val s = (t / slot).toInt()
    fun target(k: Int): P2 {
        if (noise(seed, 1000 + k * 3) < 0.4f) return P2(0f, 0f)
        return P2((noise(seed, 1001 + k * 3) * 2 - 1) * 0.6f, (noise(seed, 1002 + k * 3) * 2 - 1) * 0.35f)
    }
    val a = target(s - 1); val b = target(s)
    val e = smooth((t - s * slot) / 0.16f)
    return P2(mix(a.x, b.x, e), mix(a.y, b.y, e))
}

internal fun dartAt(seed: Int, t: Float): P2 {
    val slot = 0.62f
    val s = (t / slot).toInt()
    fun target(k: Int) = P2((noise(seed, 2001 + k * 3) * 2 - 1) * 0.8f, 0.1f + noise(seed, 2002 + k * 3) * 0.5f)
    val a = target(s - 1); val b = target(s)
    val e = smooth((t - s * slot) / 0.12f)
    return P2(mix(a.x, b.x, e), mix(a.y, b.y, e))
}

/** 身体姿态（眼睛由 SpringEyeEngine 独立负责）。 */
internal fun computeBodyPose(seed: Int, time: Float, stateKey: String, mood: AvatarMood, stateAge: Float): BodyPose {
    val body = moodBody(mood)
    val t = time + noise(seed, 7) * 10f
    fun wave(period: Float, phase: Float = 0f) = sin(TAU * t / period + phase)
    var lift = 0f; var sx = 1f; var sy = 1f; var roll = 0f
    var dots = 0f; var bang = 0f; var bloom = 0f; var bloomAge = 0f
    fun rest(paceScale: Float) {
        val pace = body.pace * paceScale
        roll += 1.6f * wave(5.3f * pace, 2f) + body.roll * 0.35f
        lift = -0.45f * (1 - cos(TAU * t / (3.4f * pace)))
        val breath = wave(3.4f * pace, (-PI / 2).toFloat())
        sy = 1 + 0.012f * breath; sx = 1 - 0.008f * breath
    }
    when (stateKey) {
        "idle" -> when (mood) {
            AvatarMood.HAPPY, AvatarMood.JOY -> {
                val period = if (mood == AvatarMood.JOY) 0.76f else 0.92f
                val p = (((t % period) + period) % period) / period
                val air = 4 * p * (1 - p)
                val land = clampF(1 - min(p, 1 - p) / 0.12f, 0f, 1f)
                lift = -(if (mood == AvatarMood.JOY) 4f else 3.2f) * air
                sy = 1 - 0.09f * land + 0.03f * air; sx = 1 + 0.07f * land - 0.015f * air
                roll = 4.5f * wave(period * 2)
            }
            AvatarMood.LOVE -> {
                val beat = (1 - cos(TAU * t / 0.76f)) / 2
                lift = -1.6f * beat; sy = 1 + 0.035f * beat; sx = 1 - 0.02f * beat
                roll += 2.2f * wave(4.4f)
            }
            else -> {
                rest(1f)
                if (mood == AvatarMood.SLEEPY) {
                    val p = (((t % 9) + 9) % 9) / 9
                    val drop = if (p < 0.62f) smooth(p / 0.62f) else 1 - smooth((p - 0.62f) / 0.12f)
                    roll += 3.5f * drop; lift += 0.6f * drop
                }
                if (mood == AvatarMood.SURPRISED) { lift -= 0.5f * abs(wave(0.9f)); roll += 0.8f * wave(0.42f) }
                if (mood == AvatarMood.CURIOUS) roll += 4 + 2.5f * wave(5.1f)
                if (mood == AvatarMood.CONFUSED) roll += 6 + 2.5f * wave(5.1f)
            }
        }
        "thinking" -> {
            roll = -5 + 1.4f * wave(4.1f)
            lift = -0.5f * (1 - cos(TAU * t / 5.2f))
            dots = 1f
        }
        "working" -> {
            val beat = wave(0.7f)
            roll = 3 + 0.6f * beat; lift = -0.3f * (0.5f + 0.5f * beat)
            sy = 0.99f - 0.008f * beat; sx = 1.005f + 0.005f * beat
        }
        "waiting" -> {
            val p = (((t % 6.5f) + 6.5f) % 6.5f) / 6.5f
            val sigh = sin(TAU * clampF(p / 0.33f, 0f, 1f))
            roll = 7 + 1.2f * wave(6.4f, 2f)
            lift = -0.3f * (1 - cos(TAU * t / 6.5f))
            sy = 1 + 0.025f * sigh; sx = 1 - 0.012f * sigh
        }
        "blocked" -> { sy = 1.02f; sx = 0.99f; bang = 1f }
        "alert" -> {
            val pulse = (1 - cos(TAU * t / 1.1f)) / 2
            lift = -0.9f * pulse; sy = 1 + 0.025f * pulse; sx = 1 - 0.015f * pulse; roll = 2.2f * wave(1.6f)
        }
        "done" -> {
            rest(1.25f)
            val since = stateAge % 6.2f
            if (since < 3.87f) {
                val swell = sin((PI * since / 3.87f).toFloat())
                lift -= 2.2f * swell; sy += 0.04f * swell
                bloom = clampF(since / 0.12f, 0f, 1f) * clampF((3.87f + 0.6f - since) / 1.1f, 0f, 1f)
                bloomAge = since
            }
        }
        else -> rest(1f)
    }
    return BodyPose(lift, sx, sy, roll, dots, bang, bloom, bloomAge)
}

internal fun staticBodyPose(): BodyPose = computeBodyPose(0, 0f, "idle", AvatarMood.NEUTRAL, 0f)
