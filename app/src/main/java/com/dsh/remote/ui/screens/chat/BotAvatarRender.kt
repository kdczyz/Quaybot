package com.dsh.remote.ui.screens.chat

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Image-bot（Desktop/Image-bot，Avatar Forge）姿态与眼睛几何的 Kotlin 移植。
 *
 * 上游是 TS + canvas：体积推断/截面投影/粒子。这里只取「形象本体 + 表情/动作」这层，
 * 用 Compose Canvas 扁平绘制（与之前一致），但**眼睛的六参数形变、眨眼、微表情、
 * 状态节拍、表情池自动轮询**都按上游 `pose.ts / eyes.ts / scheduler.ts` 逐项移植。
 */

internal const val EYE_W = 4f
internal const val EYE_H = 11f
internal const val GAZE_X = 1.5f
internal const val GAZE_Y = 1.1f

internal data class P2(val x: Float, val y: Float)

/** 六参数眼睛配方（+ 眨眼/wink/高光）。 */
internal data class EyeLook(
    val arc: Float = 0f,
    val slit: Float = 0f,
    val wide: Float = 0f,
    val star: Float = 0f,
    val tilt: Float = 0f,
    val lid: Float = 0f,
    val wink: Float = 0f,
    val glint: Float = 0.35f,
)

internal fun EyeLook.lerp(b: EyeLook, k: Float): EyeLook {
    val m = { x: Float, y: Float -> x + (y - x) * k }
    return EyeLook(
        arc = m(arc, b.arc), slit = m(slit, b.slit), wide = m(wide, b.wide),
        star = m(star, b.star), tilt = m(tilt, b.tilt), lid = m(lid, b.lid),
        wink = m(wink, b.wink), glint = m(glint, b.glint),
    )
}

internal data class EyeSpot(
    val x: Float, val y: Float, val w: Float, val h: Float,
    val open: Float, val shift: Float, val closed: Boolean,
)

internal data class BodyPose(
    val lift: Float = 0f,
    val sx: Float = 1f,
    val sy: Float = 1f,
    val roll: Float = 0f,
    val gazeX: Float = 0f,
    val gazeY: Float = 0f,
    val blink: Float = 0f,
    val squintL: Float = 0f,
    val squintR: Float = 0f,
    val winkL: Float = 0f,
    val eyes: EyeLook = EyeLook(),
    val dots: Float = 0f,
    val bang: Float = 0f,
    val bloom: Float = 0f,
    val bloomAge: Float = 0f,
)

private const val TAU = (PI * 2).toFloat()

private fun clampF(v: Float, lo: Float, hi: Float) = min(hi, max(lo, v))
private fun smooth(u: Float): Float { val x = clampF(u, 0f, 1f); return x * x * (3 - 2 * x) }
private fun mix(a: Float, b: Float, k: Float) = a + (b - a) * k

/** 上游 16 种表情配方。 */
internal fun moodLook(mood: AvatarMood): EyeLook = when (mood) {
    AvatarMood.NEUTRAL -> EyeLook()
    AvatarMood.HAPPY -> EyeLook(arc = 1f, glint = 0.45f)
    AvatarMood.JOY -> EyeLook(arc = 1f, wide = 0.25f, glint = 0.7f)
    AvatarMood.LOVE -> EyeLook(star = 1f, glint = 0.95f)
    AvatarMood.SURPRISED -> EyeLook(wide = 1f, glint = 0.9f)
    AvatarMood.CURIOUS -> EyeLook(wide = 0.35f, tilt = 0.4f, glint = 0.6f)
    AvatarMood.SKEPTICAL -> EyeLook(lid = 0.32f, tilt = 0.22f, glint = 0.4f)
    AvatarMood.WINK -> EyeLook(arc = 1f, wink = 1f, glint = 0.6f)
    AvatarMood.SLEEPY -> EyeLook(lid = 0.55f, glint = 0.12f)
    AvatarMood.BORED -> EyeLook(lid = 0.36f, slit = 0.25f, glint = 0.15f)
    AvatarMood.SAD -> EyeLook(lid = 0.3f, tilt = 0.5f, glint = 0.2f)
    AvatarMood.ANGRY -> EyeLook(slit = 0.78f, tilt = -0.8f, glint = 0.1f)
    AvatarMood.FOCUSED -> EyeLook(slit = 0.42f, wide = 0.1f, glint = 0.5f)
    AvatarMood.CONFUSED -> EyeLook(wide = 0.2f, tilt = 0.6f, glint = 0.4f)
    AvatarMood.SHY -> EyeLook(lid = 0.28f, glint = 0.3f)
    AvatarMood.SMUG -> EyeLook(slit = 0.32f, lid = 0.28f, tilt = -0.25f, glint = 0.45f)
}

internal data class MoodBody(
    val pace: Float,
    val gazeX: Float,
    val gazeY: Float,
    val roll: Float,
    val blinkSlot: Float,
    val blinkDur: Float,
    val blinkDouble: Float,
)

internal fun moodBody(mood: AvatarMood): MoodBody = when (mood) {
    AvatarMood.NEUTRAL -> MoodBody(1f, 0f, 0f, 0f, 4.2f, 0.19f, 0.8f)
    AvatarMood.HAPPY -> MoodBody(1.15f, 0f, -0.05f, 0f, 3.6f, 0.19f, 0.8f)
    AvatarMood.JOY -> MoodBody(1.3f, 0f, -0.08f, 0f, 3.1f, 0.19f, 0.8f)
    AvatarMood.LOVE -> MoodBody(1.25f, 0f, -0.15f, 0f, 3.1f, 0.16f, 0.8f)
    AvatarMood.SURPRISED -> MoodBody(1.5f, 0f, 0f, 0f, 2.4f, 0.13f, 0.8f)
    AvatarMood.CURIOUS -> MoodBody(1.05f, 0.18f, -0.1f, 5f, 3.2f, 0.19f, 0.8f)
    AvatarMood.SKEPTICAL -> MoodBody(0.95f, 0.2f, -0.05f, 3.5f, 4.8f, 0.19f, 0.8f)
    AvatarMood.WINK -> MoodBody(1.1f, 0.1f, 0f, 2f, 4.6f, 0.19f, 0.8f)
    AvatarMood.SLEEPY -> MoodBody(0.55f, -0.05f, 0.35f, -3f, 7.4f, 0.46f, 1.4f)
    AvatarMood.BORED -> MoodBody(0.72f, 0.22f, 0.15f, -4f, 6.0f, 0.3f, 0.8f)
    AvatarMood.SAD -> MoodBody(0.78f, 0f, 0.38f, -4.5f, 5.5f, 0.28f, 0.8f)
    AvatarMood.ANGRY -> MoodBody(0.9f, -0.3f, 0.1f, -2.5f, 5.6f, 0.14f, 0.8f)
    AvatarMood.FOCUSED -> MoodBody(1.2f, 0f, 0.05f, 0f, 5.2f, 0.14f, 0.8f)
    AvatarMood.CONFUSED -> MoodBody(0.95f, -0.2f, -0.15f, 6.5f, 3.5f, 0.19f, 0.8f)
    AvatarMood.SHY -> MoodBody(0.9f, -0.28f, 0.24f, -4f, 3.0f, 0.19f, 0.65f)
    AvatarMood.SMUG -> MoodBody(0.95f, 0.24f, -0.08f, 3f, 4.4f, 0.19f, 0.8f)
}

/** 状态 → 表情池 + 轮换/眨眼节奏（自动轮询表情的核心）。 */
internal data class StateCadence(
    val pool: List<AvatarMood>,
    val moodLo: Float, val moodHi: Float,
    val blinkLo: Float, val blinkHi: Float,
    val blinkDur: Float,
)

internal fun cadenceOf(stateKey: String): StateCadence = when (stateKey) {
    "thinking" -> StateCadence(
        listOf(AvatarMood.CURIOUS, AvatarMood.SKEPTICAL, AvatarMood.FOCUSED, AvatarMood.CONFUSED),
        3.5f, 7.0f, 2.4f, 4.2f, 0.16f,
    )
    "working" -> StateCadence(
        listOf(AvatarMood.FOCUSED, AvatarMood.SMUG, AvatarMood.JOY, AvatarMood.NEUTRAL),
        2.8f, 5.5f, 1.9f, 3.2f, 0.13f,
    )
    "waiting" -> StateCadence(
        listOf(AvatarMood.BORED, AvatarMood.SLEEPY, AvatarMood.SHY, AvatarMood.CURIOUS),
        3.8f, 7.2f, 2.8f, 4.8f, 0.22f,
    )
    "blocked" -> StateCadence(
        listOf(AvatarMood.SAD, AvatarMood.CONFUSED, AvatarMood.ANGRY),
        2.4f, 4.8f, 2.2f, 3.6f, 0.15f,
    )
    "done" -> StateCadence(
        listOf(AvatarMood.JOY, AvatarMood.LOVE, AvatarMood.HAPPY, AvatarMood.WINK),
        2.0f, 4.2f, 2.0f, 3.4f, 0.14f,
    )
    else -> StateCadence(
        listOf(AvatarMood.NEUTRAL, AvatarMood.HAPPY, AvatarMood.CURIOUS, AvatarMood.WINK, AvatarMood.SHY, AvatarMood.SLEEPY),
        3.2f, 6.8f, 2.2f, 3.8f, 0.15f,
    )
}

// —— 无状态噪声（上游 noise/hash） ——
internal fun hashString(s: String): Int {
    var h = -2128831035 // 2166136261
    for (ch in s) { h = h xor ch.code; h *= 16777619 }
    return h
}

internal fun noise(seed: Int, n: Int): Float {
    var h = (seed xor (n * -1640531535)).toLong() and 0xFFFFFFFFL
    h = ((h xor (h ushr 16)) * 0x85EBCA6BL) and 0xFFFFFFFFL
    h = ((h xor (h ushr 13)) * 0xC2B2AE35L) and 0xFFFFFFFFL
    h = h xor (h ushr 16)
    return ((h and 0xFFFFFFFFL).toFloat() / 4294967296f)
}

/** 眨眼闭合 0..1（槽位节奏 + 偶发连眨）。 */
internal fun blinkAt(seed: Int, t: Float, slot: Float, dur: Float, doubleChance: Float): Float {
    val s = (t / slot).toInt()
    var closure = 0f
    for (ss in intArrayOf(s - 1, s)) {
        val start = ss * slot + 0.5f + noise(seed, ss * 2) * (slot - 1.3f)
        val starts = if (noise(seed, ss * 2 + 1) > doubleChance) floatArrayOf(start, start + dur * 1.8f) else floatArrayOf(start)
        for (b in starts) {
            val u = (t - b) / dur
            if (u > 0 && u < 1) closure = max(closure, sin((PI * u).toFloat()))
        }
    }
    return closure
}

/** 空闲视线游走：短暂停留之间快速扫视。 */
internal fun wanderAt(seed: Int, t: Float, reach: Float = 1f): FloatArray {
    val slot = 1.9f
    val s = (t / slot).toInt()
    fun target(k: Int): FloatArray {
        if (noise(seed, 1000 + k * 3) < 0.4f) return floatArrayOf(0f, 0f)
        return floatArrayOf(
            (noise(seed, 1001 + k * 3) * 2 - 1) * 0.6f * reach,
            (noise(seed, 1002 + k * 3) * 2 - 1) * 0.35f * reach,
        )
    }
    val a = target(s - 1); val b = target(s)
    val e = smooth((t - s * slot) / 0.16f)
    return floatArrayOf(mix(a[0], b[0], e), mix(a[1], b[1], e))
}

/** 工作时视线快速跳动（偏下）。 */
internal fun dartAt(seed: Int, t: Float): FloatArray {
    val slot = 0.62f
    val s = (t / slot).toInt()
    fun target(k: Int): FloatArray = floatArrayOf(
        (noise(seed, 2001 + k * 3) * 2 - 1) * 0.8f,
        0.1f + noise(seed, 2002 + k * 3) * 0.5f,
    )
    val a = target(s - 1); val b = target(s)
    val e = smooth((t - s * slot) / 0.12f)
    return floatArrayOf(mix(a[0], b[0], e), mix(a[1], b[1], e))
}

/** 空闲微表情：每隔几秒闪一下别的表情。 */
internal fun microAt(seed: Int, t: Float): Pair<AvatarMood, Float>? {
    val slot = 3.4f
    val s = (t / slot).toInt()
    if (noise(seed, 3000 + s) > 0.42f) return null
    val start = s * slot + 0.6f + noise(seed, 3100 + s) * 2.1f
    val dur = 0.26f + noise(seed, 3200 + s) * 0.3f
    val u = (t - start) / dur
    if (u <= 0f || u >= 1f) return null
    val pick = listOf(
        AvatarMood.SURPRISED, AvatarMood.CURIOUS, AvatarMood.ANGRY,
        AvatarMood.SLEEPY, AvatarMood.SKEPTICAL, AvatarMood.SHY,
    )
    val mood = pick[(noise(seed, 3300 + s) * pick.size).toInt() % pick.size]
    return mood to (sin((PI * u).toFloat()) * 0.8f)
}

/** 上游姿态计算（去掉 3D yaw/pitch；保留 lift / sx / sy / roll / 视线 / 眨眼 / 眼睛）。 */
internal fun computePose(
    seed: Int,
    time: Float,
    stateKey: String,
    mood: AvatarMood,
    eyes: EyeLook,
    stateAge: Float,
): BodyPose {
    val body = moodBody(mood)
    val t = time + noise(seed, 7) * 10f
    fun wave(period: Float, phase: Float = 0f) = sin(TAU * t / period + phase)

    var lift = 0f
    var sx = 1f
    var sy = 1f
    var roll = 0f
    var gazeX = 0f
    var gazeY = 0f
    var blink = 0f
    var squintL = 0f
    var squintR = 0f
    var dots = 0f
    var bang = 0f
    var bloom = 0f
    var bloomAge = 0f

    fun rest(paceScale: Float) {
        val pace = body.pace * paceScale
        roll += 1.6f * wave(5.3f * pace, 2f) + body.roll * 0.35f
        lift = -0.45f * (1 - cos(TAU * t / (3.4f * pace)))
        val breath = wave(3.4f * pace, (-PI / 2).toFloat())
        sy = 1 + 0.012f * breath
        sx = 1 - 0.008f * breath
        blink = blinkAt(seed, t, body.blinkSlot, body.blinkDur, body.blinkDouble)
        val reach = when (mood) {
            AvatarMood.CURIOUS -> 1.35f
            AvatarMood.SLEEPY -> 0.5f
            else -> 1f
        }
        val w = wanderAt(seed, t, reach)
        gazeX = w[0] + body.gazeX
        gazeY = w[1] + body.gazeY
    }

    when (stateKey) {
        "idle" -> when (mood) {
            AvatarMood.HAPPY, AvatarMood.JOY -> {
                val period = if (mood == AvatarMood.JOY) 0.76f else 0.92f
                val p = (((t % period) + period) % period) / period
                val air = 4 * p * (1 - p)
                val land = clampF(1 - min(p, 1 - p) / 0.12f, 0f, 1f)
                lift = -(if (mood == AvatarMood.JOY) 4.0f else 3.2f) * air
                sy = 1 - 0.09f * land + 0.03f * air
                sx = 1 + 0.07f * land - 0.015f * air
                roll = 4.5f * wave(period * 2)
                blink = blinkAt(seed, t, body.blinkSlot, body.blinkDur, body.blinkDouble)
                val w = wanderAt(seed, t, 1.1f)
                gazeX = w[0]; gazeY = w[1]
            }
            AvatarMood.LOVE -> {
                val beat = (1 - cos(TAU * t / 0.76f)) / 2
                lift = -1.6f * beat
                sy = 1 + 0.035f * beat
                sx = 1 - 0.02f * beat
                roll += 2.2f * wave(4.4f)
                blink = blinkAt(seed, t, body.blinkSlot, body.blinkDur, body.blinkDouble)
                val w = wanderAt(seed, t, 0.8f)
                gazeX = w[0]; gazeY = w[1] - 0.12f
            }
            else -> {
                rest(1f)
                when (mood) {
                    AvatarMood.SLEEPY -> {
                        val p = (((t % 9) + 9) % 9) / 9
                        val drop = if (p < 0.62f) smooth(p / 0.62f) else 1 - smooth((p - 0.62f) / 0.12f)
                        roll += 3.5f * drop
                        lift += 0.6f * drop
                    }
                    AvatarMood.SURPRISED -> {
                        lift -= 0.5f * abs(wave(0.9f))
                        roll += 0.8f * wave(0.42f)
                    }
                    AvatarMood.CURIOUS -> {
                        roll += 4 + 2.5f * wave(5.1f)
                    }
                    AvatarMood.CONFUSED -> {
                        roll += 6 + 2.5f * wave(5.1f)
                    }
                    AvatarMood.ANGRY -> { sy *= 0.985f; roll -= 1.2f }
                    AvatarMood.SAD -> { lift += 0.6f }
                    else -> {}
                }
            }
        }
        "thinking" -> {
            roll = -5 + 1.4f * wave(4.1f)
            lift = -0.5f * (1 - cos(TAU * t / 5.2f))
            gazeX = 0.55f + 0.3f * wave(5.6f)
            gazeY = -0.8f
            squintL = 0.22f
            squintR = 0.32f + 0.1f * wave(3.1f)
            blink = blinkAt(seed, t * 0.7f, body.blinkSlot, body.blinkDur, body.blinkDouble)
            dots = 1f
        }
        "working" -> {
            val beat = wave(0.7f)
            roll = 3 + 0.6f * beat
            lift = -0.3f * (0.5f + 0.5f * beat)
            sy = 0.99f - 0.008f * beat
            sx = 1.005f + 0.005f * beat
            squintL = 0.25f; squintR = 0.25f
            val d = dartAt(seed, t)
            gazeX = d[0]; gazeY = d[1]
            blink = blinkAt(seed, t * 1.3f, body.blinkSlot, body.blinkDur, body.blinkDouble)
        }
        "waiting" -> {
            val p = (((t % 6.5f) + 6.5f) % 6.5f) / 6.5f
            val sigh = sin(TAU * clampF(p / 0.33f, 0f, 1f))
            roll = 7 + 1.2f * wave(6.4f, 2f)
            lift = -0.3f * (1 - cos(TAU * t / 6.5f))
            sy = 1 + 0.025f * sigh
            sx = 1 - 0.012f * sigh
            gazeX = 0.5f + 0.15f * wave(8.2f)
            gazeY = 0.1f
            blink = blinkAt(seed, t * 0.6f, body.blinkSlot, body.blinkDur, body.blinkDouble)
        }
        "blocked" -> { sy = 1.02f; sx = 0.99f; bang = 1f }
        "done" -> {
            rest(1.25f)
            val age = stateAge
            val since = age % 6.2f
            if (since < 3.87f) {
                val swell = sin((PI * since / 3.87f).toFloat())
                lift -= 2.2f * swell
                sy += 0.04f * swell
                bloom = clampF(since / 0.12f, 0f, 1f) * clampF((3.87f + 0.6f - since) / 1.1f, 0f, 1f)
                bloomAge = since
            }
        }
        else -> rest(1f)
    }

    var winkL = eyes.wink
    var glint = eyes.glint
    if (blink > 0.55f) glint *= clampF((1 - blink) / 0.45f, 0f, 1f)
    return BodyPose(
        lift = lift, sx = sx, sy = sy, roll = roll,
        gazeX = gazeX, gazeY = gazeY, blink = blink,
        squintL = squintL, squintR = squintR, winkL = winkL,
        eyes = eyes.copy(glint = glint), dots = dots, bang = bang,
        bloom = bloom, bloomAge = bloomAge,
    )
}

// —— 眼睛轮廓几何（上游 eyes.ts 逐点移植） ——
private const val STEPS = 40
private const val SLIT_LENGTH = 1.9f
private const val SLIT_THICK = 0.5f
private const val SLIT_TIP = 0.2f
private const val STAR_OUTER_MIN = 0.42f
private const val STAR_INNER = 0.34f
private const val STAR_POINTS = 4
private const val CLOSED_LENGTH = 1.3f
private const val CLOSED_THICK = 0.3f
private const val CLOSED_SAG = 0.3f
private const val HAPPY_A_HALF_WIDTH = 0.72f
private const val HAPPY_A_BASE = 0.1f
private const val HAPPY_A_PEAK = 0.42f
private const val HAPPY_A_STROKE = 0.6f

private fun resample(pts: List<P2>, count: Int): List<P2> {
    val n = pts.size
    val at = FloatArray(n + 1)
    for (i in 0 until n) {
        val a = pts[i]; val b = pts[(i + 1) % n]
        at[i + 1] = at[i] + hypot(b.x - a.x, b.y - a.y)
    }
    val total = at[n]
    val out = ArrayList<P2>(count)
    var i = 0
    for (k in 0 until count) {
        val s = (k.toFloat() / count) * total
        while (i < n - 1 && at[i + 1] < s) i++
        val a = pts[i]; val b = pts[(i + 1) % n]
        val u = if (at[i + 1] > at[i]) (s - at[i]) / (at[i + 1] - at[i]) else 0f
        out.add(P2(a.x + (b.x - a.x) * u, a.y + (b.y - a.y) * u))
    }
    return out
}

private fun sweep(cx: Float, cy: Float, r: Float, from: Float, to: Float, stepsCount: Int): List<P2> {
    val out = ArrayList<P2>(stepsCount + 1)
    for (i in 0..stepsCount) {
        val a = from + (to - from) * i / stepsCount
        out.add(P2(cx + cos(a) * r, cy + sin(a) * r))
    }
    return out
}

private fun pill(cx: Float, cy: Float, w: Float, h: Float): List<P2> {
    val r = min(w, h) / 2
    val fx = w / 2 - r
    val fy = h / 2 - r
    val q = (PI / 2).toFloat()
    return mutableListOf(P2(cx, cy - h / 2)).apply {
        addAll(sweep(cx + fx, cy - fy, r, -q, 0f, 6))
        addAll(sweep(cx + fx, cy + fy, r, 0f, q, 6))
        addAll(sweep(cx - fx, cy + fy, r, q, 2 * q, 6))
        addAll(sweep(cx - fx, cy - fy, r, 2 * q, 3 * q, 6))
    }
}

private fun arcShape(e: EyeSpot): List<P2> {
    val hw = e.w * HAPPY_A_HALF_WIDTH
    val base = e.y + e.h * HAPPY_A_BASE
    val peak = e.y - e.h * HAPPY_A_PEAK
    val rr = (e.w * HAPPY_A_STROKE) / 2
    fun at(s: Float): Pair<P2, P2> {
        val m = 1 - s
        val x = e.x + hw * (2 * s - 1)
        val y = (m * m + s * s) * base + 2 * m * s * peak
        val tx = 2 * hw
        val ty = 2 * (2 * s - 1) * (base - peak)
        val len = hypot(tx, ty)
        return P2(x, y) to P2(ty / len, -tx / len)
    }
    fun edge(from: Float, to: Float, side: Float): List<P2> {
        val out = ArrayList<P2>(9)
        for (i in 0..8) {
            val (p, n) = at(from + (to - from) * i / 8)
            out.add(P2(p.x + n.x * rr * side, p.y + n.y * rr * side))
        }
        return out
    }
    fun cap(s: Float): List<P2> {
        val (p, n) = at(s)
        val up = atan2(n.y, n.x)
        return if (s == 1f) sweep(p.x, p.y, rr, up, up + PI.toFloat(), 8)
        else sweep(p.x, p.y, rr, up + PI.toFloat(), up + 2 * PI.toFloat(), 8)
    }
    return mutableListOf<P2>().apply {
        addAll(edge(0.5f, 1f, 1f)); addAll(cap(1f))
        addAll(edge(1f, 0f, -1f)); addAll(cap(0f))
        addAll(edge(0f, 0.5f, 1f))
    }
}

private fun slitShape(e: EyeSpot): List<P2> {
    val length = e.w * SLIT_LENGTH
    val thick = e.w * SLIT_THICK * clampF(e.open / e.h, 0.3f, 1f)
    val c = cos(SLIT_TIP); val sn = sin(SLIT_TIP)
    return pill(0f, 0f, length, thick).map { P2(e.x + it.x * c - it.y * sn, e.y + it.x * sn + it.y * c) }
}

private fun liddedShape(e: EyeSpot, drop: Float): List<P2> {
    val w = e.w; val half = w / 2
    val ty = e.y + e.shift - e.h / 2 + clampF(drop, 0f, 1f) * e.h * 0.62f
    val by = e.y + e.shift + e.h / 2
    val h = max(by - ty, w * 0.4f)
    val r = min(half, h / 2)
    val q = (PI / 2).toFloat()
    return mutableListOf(P2(e.x - half, ty), P2(e.x + half, ty)).apply {
        addAll(sweep(e.x + half - r, by - r, r, 0f, q, 5))
        addAll(sweep(e.x - half + r, by - r, r, q, 2 * q, 5))
    }
}

private fun starShape(e: EyeSpot): List<P2> {
    val rx = max(e.w * 1.05f, e.h * STAR_OUTER_MIN)
    val ry = max(e.h * 0.6f, e.w * 1.0f)
    val irx = rx * STAR_INNER; val iry = ry * STAR_INNER
    val pts = ArrayList<P2>(STAR_POINTS * 2)
    val n = STAR_POINTS * 2
    for (k in 0 until n) {
        val a = -PI.toFloat() / 2 + (k * PI.toFloat()) / STAR_POINTS
        val ox = if (k % 2 == 1) irx else rx
        val oy = if (k % 2 == 1) iry else ry
        pts.add(P2(e.x + cos(a) * ox, e.y + sin(a) * oy))
    }
    val softened = ArrayList<P2>(n * 2)
    for (k in 0 until n) {
        val p = pts[k]; val q = pts[(k + 1) % n]
        softened.add(p)
        softened.add(P2(p.x * 0.8f + q.x * 0.2f, p.y * 0.8f + q.y * 0.2f))
    }
    return softened
}

private fun closedEyelidShape(e: EyeSpot): List<P2> {
    val half = (e.w * CLOSED_LENGTH) / 2
    val thick = max(e.w * CLOSED_THICK, 0.8f)
    val sag = max(e.h * CLOSED_SAG, thick)
    val y0 = e.y - e.h * 0.02f
    val n = 14
    val upper = ArrayList<P2>(n + 1)
    val lower = ArrayList<P2>(n + 1)
    for (i in 0..n) {
        val s = i.toFloat() / n
        val x = e.x - half + 2 * half * s
        val t2 = 2 * s - 1
        val y = y0 + sag * (1 - t2 * t2)
        upper.add(P2(x, y - thick / 2))
        lower.add(P2(x, y + thick / 2))
    }
    fun cap(cx: Float, cy: Float, from: Float, to: Float) = sweep(cx, cy, thick / 2, from, to, 4)
    val right = upper.last(); val left = upper.first()
    return mutableListOf<P2>().apply {
        addAll(upper)
        addAll(cap(right.x, right.y + thick / 2, -PI.toFloat() / 2, PI.toFloat() / 2))
        addAll(lower.asReversed())
        addAll(cap(left.x, left.y + thick / 2, PI.toFloat() / 2, PI.toFloat() * 1.5f))
    }
}

private fun tiltPoints(pts: List<P2>, e: EyeSpot, angle: Float): List<P2> {
    if (abs(angle) < 1e-4f) return pts
    val c = cos(angle); val s = sin(angle)
    return pts.map {
        val dx = it.x - e.x; val dy = it.y - e.y
        P2(e.x + dx * c - dy * s, e.y + dx * s + dy * c)
    }
}

private fun weightsOf(look: EyeLook): List<Pair<String, Float>> {
    val star = clampF(look.star, 0f, 1f)
    val arc = clampF(look.arc, 0f, 1 - star)
    val lid = clampF(look.lid, 0f, 1 - arc - star)
    val slit = clampF(look.slit, 0f, 1 - arc - star - lid)
    val pill = max(0f, 1 - arc - slit - lid - star)
    return listOf(
        "pill" to pill, "arc" to arc, "slit" to slit, "star" to star, "lidded" to lid,
    )
}

internal fun eyeOutline(look: EyeLook, e: EyeSpot): List<P2> {
    if (e.closed) return tiltPoints(resample(closedEyelidShape(e), STEPS), e, look.tilt * 0.25f)
    val wide = clampF(look.wide, 0f, 1f)
    val shapes = mapOf(
        "pill" to pill(e.x, e.y + e.shift, e.w, e.open * (1 + 0.2f * wide)),
        "arc" to arcShape(e),
        "slit" to slitShape(e),
        "star" to starShape(e),
        "lidded" to liddedShape(e, clampF(look.lid, 0f, 1f)),
    )
    val out = Array(STEPS) { P2(0f, 0f) }
    var total = 0f
    for ((name, w) in weightsOf(look)) {
        if (w <= 0f) continue
        total += w
        resample(shapes.getValue(name), STEPS).forEachIndexed { i, p ->
            out[i] = P2(out[i].x + p.x * w, out[i].y + p.y * w)
        }
    }
    if (total <= 0f) return tiltPoints(resample(shapes.getValue("pill"), STEPS), e, look.tilt * 0.25f)
    val norm = out.map { P2(it.x / total, it.y / total) }
    return tiltPoints(norm, e, look.tilt * 0.25f)
}

/** 眼睛高光位置/半径（null 表示不画）。 */
internal fun glintOf(e: EyeSpot, strength: Float): Triple<Float, Float, Float>? {
    val open = clampF(e.open / e.h, 0f, 1f)
    val k = clampF(strength, 0f, 1f) * clampF((open - 0.25f) / 0.5f, 0f, 1f)
    if (k <= 0.04f) return null
    val r = max(0.35f, min(e.w * 0.24f, e.h * 0.17f) * k)
    val x = e.x - e.w * 0.24f
    val y = e.y + e.shift - e.h * 0.24f
    return Triple(x, y, r)
}

/** 把轮廓转成 android Path（每点一条二次曲线，在边中点相接）。 */
internal fun outlineAndroidPath(pts: List<P2>): android.graphics.Path {
    val path = android.graphics.Path()
    val n = pts.size
    fun mid(i: Int): P2 {
        val a = pts[i % n]; val b = pts[(i + 1) % n]
        return P2((a.x + b.x) / 2, (a.y + b.y) / 2)
    }
    val start = mid(n - 1)
    path.moveTo(start.x, start.y)
    for (i in 0 until n) {
        val m = mid(i)
        path.quadTo(pts[i].x, pts[i].y, m.x, m.y)
    }
    path.close()
    return path
}
