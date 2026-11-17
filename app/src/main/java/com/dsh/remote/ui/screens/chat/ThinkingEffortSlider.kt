package com.dsh.remote.ui.screens.chat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.dsh.remote.gateway.LiveSession
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

// 严格对齐用户配置快照 + 亮/暗双色背板支持
private object PixelSliderSnapshot {
    const val ROWS = 7
    const val AUTO_DITHER = false
    const val DITHER_INTENSITY = 0.74f
    const val SPREAD_REACH = 1.00f
    const val BASE_FLOW_SPEED = 0.4f
    const val SHIMMER_INTENSITY = 0.65f

    val DarkTrackBg = Color(0xFF121215)
    val DarkTrackBorder = Color(0xFF27272E)
    val LightTrackBg = Color(0xFFE7EAEF)
    val LightTrackBorder = Color(0xFFD0D7E2)
}

private data class ColorStop(val pos: Float, val r: Int, val g: Int, val b: Int)

private val DarkBlueStops = listOf(
    ColorStop(0.00f, 29, 78, 216),
    ColorStop(0.32f, 37, 99, 235),
    ColorStop(0.62f, 56, 189, 248),
    ColorStop(0.86f, 147, 197, 253),
    ColorStop(1.00f, 239, 246, 255),
)

private val DarkPurpleStops = listOf(
    ColorStop(0.00f, 59, 7, 100),
    ColorStop(0.28f, 88, 28, 135),
    ColorStop(0.54f, 126, 34, 206),
    ColorStop(0.74f, 168, 85, 247),
    ColorStop(0.87f, 217, 70, 239),
    ColorStop(0.94f, 243, 232, 255),
    ColorStop(1.00f, 255, 255, 255),
)

// 亮色背板上提高主色深度与可读性，避免淡紫色在浅灰轨道发白丢失层次
private val LightBlueStops = listOf(
    ColorStop(0.00f, 30, 64, 175),
    ColorStop(0.32f, 37, 99, 235),
    ColorStop(0.62f, 14, 165, 233),
    ColorStop(0.86f, 96, 165, 250),
    ColorStop(1.00f, 219, 234, 254),
)

private val LightPurpleStops = listOf(
    ColorStop(0.00f, 76, 29, 149),
    ColorStop(0.28f, 109, 40, 217),
    ColorStop(0.54f, 126, 34, 206),
    ColorStop(0.74f, 147, 51, 234),
    ColorStop(0.87f, 192, 132, 252),
    ColorStop(0.94f, 233, 213, 255),
    ColorStop(1.00f, 255, 255, 255),
)

private val BlueGlowRgb = Triple(56, 189, 248)
private val PurpleGlowRgb = Triple(168, 85, 247)

/** 根据档位序号与总数计算归一化轨道进度 `[0f, 1f]`。 */
internal fun effortProgressForIndex(index: Int, count: Int): Float {
    if (count <= 1) return 0f
    return (index.coerceIn(0, count - 1).toFloat() / (count - 1).toFloat()).coerceIn(0f, 1f)
}

/** 将归一化进度吸附到最近的档位索引。 */
internal fun effortSnapIndexForProgress(progress: Float, count: Int): Int {
    if (count <= 1) return 0
    val clamped = progress.coerceIn(0f, 1f)
    return (clamped * (count - 1)).roundToInt().coerceIn(0, count - 1)
}

/** 最高档过渡混合系数（`theme = "auto"`：78%→98% 区间平滑切换纯蓝→星云紫）。 */
internal fun stage4ColorBlend(progress: Float, count: Int): Float {
    if (count <= 1) return 0f
    return ((progress.coerceIn(0f, 1f) - 0.78f) / 0.20f).coerceIn(0f, 1f)
}

/** 无过冲一阶阻尼步进（仅逼近目标，绝不越过目标产生回弹震荡）。 */
internal fun dampedApproach(current: Float, target: Float, dampRate: Float, dt: Float): Float {
    val diff = target - current
    if (abs(diff) < 0.0005f) return target
    val step = 1f - exp((-dampRate * dt).toDouble()).toFloat()
    return (current + diff * step).coerceIn(0f, 1f)
}

private fun interpolatedStageSpeed(progress: Float, count: Int): Float {
    if (count <= 1) return 1.0f
    val clamped = progress.coerceIn(0f, 1f)
    val anchorPos = floatArrayOf(0f, 1f / 3f, 2f / 3f, 1f)
    val anchorMult = floatArrayOf(1.0f, 2.4f, 4.6f, 7.5f)
    for (i in 0 until anchorPos.size - 1) {
        val a = anchorPos[i]
        val b = anchorPos[i + 1]
        if (clamped >= a - 0.0001f && clamped <= b + 0.0001f) {
            val t = ((clamped - a) / (b - a)).coerceIn(0f, 1f)
            return anchorMult[i] + (anchorMult[i + 1] - anchorMult[i]) * t
        }
    }
    return 7.5f
}

private fun easeOutCubic(t: Float): Float {
    val c = t.coerceIn(0f, 1f)
    return 1f - (1f - c).pow(3f)
}

private fun cellHash(col: Int, row: Int, salt: Int): Float {
    val n = sin(col.toDouble() * 127.1 + row.toDouble() * 311.7 + salt.toDouble() * 74.7) * 43758.5453123
    return (n - floor(n)).toFloat()
}

private fun sampleStops(stops: List<ColorStop>, t: Float): Triple<Int, Int, Int> {
    val clamped = t.coerceIn(0f, 1f)
    for (i in 0 until stops.size - 1) {
        val a = stops[i]
        val b = stops[i + 1]
        if (clamped >= a.pos && clamped <= b.pos) {
            val localT = (clamped - a.pos) / (b.pos - a.pos)
            return Triple(
                (a.r + (b.r - a.r) * localT).roundToInt(),
                (a.g + (b.g - a.g) * localT).roundToInt(),
                (a.b + (b.b - a.b) * localT).roundToInt(),
            )
        }
    }
    val last = stops.last()
    return Triple(last.r, last.g, last.b)
}

private fun pixelColor(intensity: Float, stage4Blend: Float, alpha: Float, light: Boolean): Color {
    val blueStops = if (light) LightBlueStops else DarkBlueStops
    val purpleStops = if (light) LightPurpleStops else DarkPurpleStops
    val blue = sampleStops(blueStops, intensity)
    val rgb = when {
        stage4Blend <= 0.001f -> blue
        stage4Blend >= 0.999f -> sampleStops(purpleStops, intensity)
        else -> {
            val purple = sampleStops(purpleStops, intensity)
            Triple(
                (blue.first + (purple.first - blue.first) * stage4Blend).roundToInt(),
                (blue.second + (purple.second - blue.second) * stage4Blend).roundToInt(),
                (blue.third + (purple.third - blue.third) * stage4Blend).roundToInt(),
            )
        }
    }
    return Color(
        red = rgb.first / 255f,
        green = rgb.second / 255f,
        blue = rgb.third / 255f,
        alpha = alpha.coerceIn(if (light) 0.28f else 0.18f, 1f),
    )
}

private fun activeGlowColor(stage4Blend: Float): Color {
    val r = (BlueGlowRgb.first + (PurpleGlowRgb.first - BlueGlowRgb.first) * stage4Blend).roundToInt()
    val g = (BlueGlowRgb.second + (PurpleGlowRgb.second - BlueGlowRgb.second) * stage4Blend).roundToInt()
    val b = (BlueGlowRgb.third + (PurpleGlowRgb.third - BlueGlowRgb.third) * stage4Blend).roundToInt()
    return Color(r / 255f, g / 255f, b / 255f)
}

/**
 * 纯净像素尾焰滑块组件（适配亮/暗双色背板，无弹性回弹，纯物理阻尼手感）。
 *
 * - 外框 48dp / 内高 46dp / 14dp 圆角轨道 + 中间档位微圆点刻度
 * - 7 行高分屏像素矩阵画布 + 滑块中心发射尾焰与左缘内发光融合层
 * - 46x46dp 超椭圆手柄，首档精确 `thumbX = 0` 紧贴左内边线，拖拽与松手均呈顺滑阻尼沉降
 */
@Composable
internal fun ThinkingEffortPixelSlider(
    efforts: List<LiveSession.ReasoningEffort>,
    activeEffortId: String?,
    onSelectEffort: (String) -> Unit,
    light: Boolean = DshTheme.isLight,
    modifier: Modifier = Modifier,
) {
    if (efforts.isEmpty()) return

    val latestEfforts by rememberUpdatedState(efforts)
    val latestOnSelect by rememberUpdatedState(onSelectEffort)
    val latestActiveId by rememberUpdatedState(activeEffortId)

    val activeIdx = remember(efforts, activeEffortId) {
        efforts.indexOfFirst { it.id == activeEffortId }.let { if (it >= 0) it else 0 }
    }
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current

    var localIdx by remember(efforts) { mutableIntStateOf(activeIdx) }
    var targetValue by remember { mutableFloatStateOf(effortProgressForIndex(activeIdx, efforts.size)) }
    var currentValue by remember { mutableFloatStateOf(effortProgressForIndex(activeIdx, efforts.size)) }
    var isDragging by remember { mutableStateOf(false) }
    var spreadProgress by remember { mutableFloatStateOf(1f) }
    var wasInStage4 by remember { mutableStateOf(efforts.size >= 2 && activeIdx == efforts.lastIndex) }
    var flowDistanceDp by remember { mutableFloatStateOf(0f) }

    // 外部（如快捷瓷贴）切换档位时同步；仅在非拖拽态对齐外部档位
    LaunchedEffect(activeIdx, efforts.size) {
        if (!isDragging) {
            localIdx = activeIdx
            targetValue = effortProgressForIndex(activeIdx, efforts.size)
        }
        val inMaxNow = efforts.size >= 2 && activeIdx == efforts.lastIndex
        if (inMaxNow && !wasInStage4) {
            spreadProgress = 0.02f
        }
        wasInStage4 = inMaxNow
    }

    // 与刷新率同步的一阶阻尼追踪循环（移除过冲弹簧，只做沉稳阻尼追随）
    LaunchedEffect(efforts.size) {
        var lastNanos = 0L
        while (true) {
            withFrameNanos { nowNanos ->
                if (lastNanos == 0L) {
                    lastNanos = nowNanos
                } else {
                    val dt = min(0.05f, max(0.001f, (nowNanos - lastNanos) / 1_000_000_000f))
                    lastNanos = nowNanos

                    val prevValue = currentValue
                    // 拖拽时 24/s 高阻尼贴手跟进；松手时 10.5/s 厚重阻尼平稳停靠，绝无震荡回弹
                    val dampRate = if (isDragging) 24f else 10.5f
                    currentValue = dampedApproach(currentValue, targetValue, dampRate, dt)
                    val moveRate = abs(currentValue - prevValue) / dt

                    val inStage4Now = currentValue > 0.82f ||
                        (latestEfforts.size >= 2 && localIdx == latestEfforts.lastIndex)
                    if (inStage4Now && !wasInStage4) {
                        spreadProgress = 0.02f
                    }
                    wasInStage4 = inStage4Now

                    if (spreadProgress < 1f) {
                        spreadProgress = min(1f, spreadProgress + dt * 1.45f)
                    }

                    val stageSpeed = interpolatedStageSpeed(currentValue, latestEfforts.size)
                    val dragSurge = min(120f, moveRate * 65f)
                    val dpPerSec = (48f * stageSpeed * PixelSliderSnapshot.BASE_FLOW_SPEED) + dragSurge
                    flowDistanceDp += dpPerSec * dt
                }
            }
        }
    }

    val thumbDp = 46.dp
    val thumbPx = with(density) { thumbDp.toPx() }
    val pxDensity = density.density
    val trackBg = if (light) PixelSliderSnapshot.LightTrackBg else PixelSliderSnapshot.DarkTrackBg
    val trackBorder = if (light) PixelSliderSnapshot.LightTrackBorder else PixelSliderSnapshot.DarkTrackBorder

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            .shadow(
                elevation = if (light) 2.dp else 4.dp,
                shape = RoundedCornerShape(14.dp),
                ambientColor = Color.Black.copy(alpha = if (light) 0.14f else 0.55f),
                spotColor = Color.Black.copy(alpha = if (light) 0.14f else 0.55f),
            )
            .clip(RoundedCornerShape(14.dp))
            .background(trackBg)
            .border(1.dp, trackBorder, RoundedCornerShape(14.dp))
            .padding(1.dp),
    ) {
        val innerWidthPx = with(density) { maxWidth.toPx() }
        val maxTravelPx = max(0f, innerWidthPx - thumbPx)
        val thumbXPx = (currentValue * maxTravelPx).coerceIn(0f, maxTravelPx)
        val stage4Blend = stage4ColorBlend(currentValue, efforts.size)
        val glowColor = activeGlowColor(stage4Blend)
        val glowAlpha = if (light) (0.34f + currentValue * 0.24f) else (0.48f + currentValue * 0.30f)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(efforts) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val list = latestEfforts
                        if (list.isEmpty()) return@awaitEachGesture
                        isDragging = true

                        fun xToNormalized(x: Float): Float {
                            val minCenterX = thumbPx * 0.5f
                            val maxCenterX = max(minCenterX + 1f, size.width - thumbPx * 0.5f)
                            return ((x - minCenterX) / (maxCenterX - minCenterX)).coerceIn(0f, 1f)
                        }

                        var lastNormalized = xToNormalized(down.position.x)
                        var prevHoverIdx = effortSnapIndexForProgress(lastNormalized, list.size)
                        val downSnap = effortProgressForIndex(prevHoverIdx, list.size)
                        // 拖拽中带柔和阻尼档位牵引（不回弹跳跃），手指移动顺滑沉稳
                        targetValue = lastNormalized * 0.72f + downSnap * 0.28f

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: event.changes.firstOrNull()
                            if (change == null || !change.pressed) break
                            change.consume()

                            lastNormalized = xToNormalized(change.position.x)
                            val hoverIdx = effortSnapIndexForProgress(lastNormalized, list.size)
                            val hoverSnap = effortProgressForIndex(hoverIdx, list.size)
                            targetValue = lastNormalized * 0.72f + hoverSnap * 0.28f
                            if (hoverIdx != prevHoverIdx) {
                                prevHoverIdx = hoverIdx
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                        }

                        val finalIdx = effortSnapIndexForProgress(lastNormalized, list.size)
                        val finalTarget = effortProgressForIndex(finalIdx, list.size)
                        localIdx = finalIdx
                        targetValue = finalTarget
                        isDragging = false
                        if (list.size >= 2 && finalIdx == list.lastIndex && !wasInStage4) {
                            spreadProgress = 0.02f
                        }
                        val chosen = list[finalIdx]
                        if (chosen.id != latestActiveId) {
                            latestOnSelect(chosen.id)
                        }
                    }
                },
        ) {
            // 1. 底层：7 行高分屏像素尾焰矩阵 + 中间档位微圆点刻度 + 左缘柔和过渡发光层
            Canvas(modifier = Modifier.fillMaxSize()) {
                val widthDp = size.width / pxDensity
                val heightDp = size.height / pxDensity
                if (widthDp <= 1f || heightDp <= 1f) return@Canvas

                // 轨道顶部微凹内阴影
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to if (light) Color(0xFF0F172A).copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.45f),
                        0.32f to Color.Transparent,
                    ),
                    size = Size(size.width, size.height * 0.36f),
                )

                // 中间档位刻度小圆点
                if (efforts.size >= 3) {
                    val tickRadius = 2.dp.toPx()
                    val centerY = size.height * 0.5f
                    val minCenterPx = thumbPx * 0.5f
                    val travelPx = max(0f, size.width - thumbPx)
                    val tickColor = if (light) Color(0xFF64748B).copy(alpha = 0.42f) else Color.White.copy(alpha = 0.25f)
                    for (idx in 1 until efforts.size - 1) {
                        val p = effortProgressForIndex(idx, efforts.size)
                        val cx = minCenterPx + travelPx * p
                        drawCircle(
                            color = tickColor,
                            radius = tickRadius,
                            center = Offset(cx, centerY),
                        )
                    }
                }

                val rows = PixelSliderSnapshot.ROWS
                val thumbWidthDp = 46f
                val thumbLeftDp = thumbXPx / pxDensity
                val emitterXDp = thumbLeftDp + thumbWidthDp * 0.5f

                val effectiveDither = PixelSliderSnapshot.DITHER_INTENSITY
                val easedSpread = easeOutCubic(spreadProgress)

                val pxSizeDp = 3.8f
                val verticalPadDp = 4.0f
                val availHeightDp = heightDp - verticalPadDp * 2f
                val rowGapDp = (availHeightDp - rows * pxSizeDp) / (rows - 1)
                val colStepDp = pxSizeDp + rowGapDp

                val startXDp = 3f
                val endXDp = widthDp - 3f

                val maxLeftFromEmitter = max(24f, emitterXDp - startXDp)
                val animatedReachRatio = (0.08f + 0.92f * easedSpread) * PixelSliderSnapshot.SPREAD_REACH
                val currentPlumeSpan = max(20f, maxLeftFromEmitter * animatedReachRatio)
                val plumeStartXDp = max(startXDp, emitterXDp - currentPlumeSpan)
                val coreFusionRadius = thumbWidthDp * 0.5f + 14f

                val totalCols = floor((endXDp - startXDp) / colStepDp).toInt()
                val cellSizePx = pxSizeDp * pxDensity
                val cornerPx = 2f * pxDensity

                for (c in 0 until totalCols) {
                    val xDp = startXDp + c * colStepDp
                    val colCenterDp = xDp + pxSizeDp * 0.5f

                    if (colCenterDp > emitterXDp || colCenterDp < plumeStartXDp) {
                        continue
                    }

                    val leftDistFromEmitter = max(0f, emitterXDp - colCenterDp)
                    val normPos = ((colCenterDp - plumeStartXDp) / currentPlumeSpan).coerceIn(0f, 1f)

                    for (r in 0 until rows) {
                        val yDp = verticalPadDp + r * (pxSizeDp + rowGapDp)
                        val radialDist = abs(r - 3) / 3f
                        val coreProfile = 1f - radialDist.pow(1.5f) * 0.28f
                        val rowSpeedFactor = 1.0f + (1f - radialDist) * 0.30f

                        val flowCoord = colCenterDp + flowDistanceDp * rowSpeedFactor
                        val primaryWave = sin(flowCoord * 0.072f + radialDist * 0.85f)
                        val microWave = sin(flowCoord * 0.18f + cellHash(c, r, 1) * 2.4f)
                        val machDiamond = max(0f, cos((leftDistFromEmitter - flowDistanceDp * rowSpeedFactor) * 0.045f)).pow(4f) *
                            exp((-leftDistFromEmitter / 195f).toDouble()).toFloat()

                        val shimmerAmp = PixelSliderSnapshot.SHIMMER_INTENSITY
                        val nozzleProximity = normPos.pow(1.12f)
                        var intensity = 0.14f +
                            nozzleProximity * 0.66f +
                            (primaryWave * 0.5f + 0.5f) * (0.08f + 0.16f * shimmerAmp) * coreProfile +
                            (microWave * 0.5f + 0.5f) * (0.14f * shimmerAmp) +
                            machDiamond * (0.12f + 0.22f * shimmerAmp) * coreProfile

                        val alpha: Float
                        if (leftDistFromEmitter <= coreFusionRadius) {
                            val fuseT = 1f - leftDistFromEmitter / coreFusionRadius
                            intensity = max(intensity, 0.90f + fuseT * 0.10f)
                            alpha = 1.0f
                        } else {
                            val solidCoreStart = 0.78f
                            if (normPos >= solidCoreStart) {
                                val nearThumbT = (normPos - solidCoreStart) / (1f - solidCoreStart)
                                intensity = max(intensity, 0.86f + nearThumbT * 0.14f * coreProfile)
                                alpha = 1.0f
                            } else {
                                val tailProgress = normPos / solidCoreStart
                                val activeDither = max(0.15f, effectiveDither)
                                val sparsityExponent = 0.62f + activeDither * 1.18f
                                val keepProbability = max(0f, (tailProgress - 0.04f) / 0.96f).pow(sparsityExponent)

                                val movingCol = floor((xDp + flowDistanceDp * rowSpeedFactor * 0.55f) / colStepDp).toInt()
                                val staticSeed = cellHash(c, r, 7)
                                val flowSeed = cellHash(movingCol, r, 13)
                                val combinedSeed = staticSeed * (1f - 0.36f * shimmerAmp) + flowSeed * (0.36f * shimmerAmp)

                                val waveBoost = (primaryWave * 0.5f + 0.5f) * 0.14f
                                val cutoff = (combinedSeed * 0.96f - waveBoost) * activeDither

                                if (keepProbability < cutoff) {
                                    continue
                                }

                                if (staticSeed < 0.25f && tailProgress > 0.24f) {
                                    intensity = min(0.94f, intensity + 0.24f * activeDither)
                                }

                                val frontEdgeFade = min(1f, tailProgress * 3.2f)
                                alpha = min(1f, (0.44f + 0.56f * tailProgress) * frontEdgeFade)
                            }
                        }

                        drawRoundRect(
                            color = pixelColor(intensity, stage4Blend, alpha, light),
                            topLeft = Offset(xDp * pxDensity, yDp * pxDensity),
                            size = Size(cellSizePx, cellSizePx),
                            cornerRadius = CornerRadius(cornerPx, cornerPx),
                        )
                    }
                }

                // 滑块中心发射室到左边缘的柔和内发光层
                if (emitterXDp > 2f) {
                    val glowStartPx = max(0f, (thumbLeftDp - 34f) * pxDensity)
                    val emitterPx = emitterXDp * pxDensity
                    if (emitterPx > glowStartPx) {
                        drawRect(
                            brush = Brush.horizontalGradient(
                                0.00f to glowColor.copy(alpha = 0f),
                                0.65f to glowColor.copy(alpha = if (light) 0.22f else 0.52f * 0.55f),
                                1.00f to if (light) Color.White.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.88f * 0.55f),
                                startX = glowStartPx,
                                endX = emitterPx,
                            ),
                            topLeft = Offset(glowStartPx, 0f),
                            size = Size(emitterPx - glowStartPx, size.height),
                        )
                    }
                }
            }

            // 2. 顶层：46x46dp 白色超椭圆滑块手柄（亮暗双模式适配立体边线与晕光）
            val thumbBorderBrush = if (light) {
                Brush.verticalGradient(
                    0f to Color(0xFFD5DCE8),
                    1f to Color(0xFFBAC5D6),
                )
            } else {
                Brush.verticalGradient(
                    0f to Color.White,
                    1f to Color.White.copy(alpha = 0.55f),
                )
            }

            Box(
                modifier = Modifier
                    .offset { IntOffset(thumbXPx.roundToInt(), 0) }
                    .size(thumbDp)
                    .drawBehind {
                        drawRoundRect(
                            brush = Brush.horizontalGradient(
                                0f to glowColor.copy(alpha = 0f),
                                0.55f to glowColor.copy(alpha = glowAlpha * 0.55f),
                                1f to glowColor.copy(alpha = glowAlpha * 0.75f),
                                startX = -16.dp.toPx(),
                                endX = size.width * 0.4f,
                            ),
                            topLeft = Offset(-16.dp.toPx(), 1.dp.toPx()),
                            size = Size(size.width * 0.65f + 16.dp.toPx(), size.height - 2.dp.toPx()),
                            cornerRadius = CornerRadius(12.dp.toPx(), 12.dp.toPx()),
                        )
                    }
                    .shadow(
                        elevation = if (light) 4.dp else 6.dp,
                        shape = RoundedCornerShape(12.dp),
                        ambientColor = Color.Black.copy(alpha = if (light) 0.20f else 0.48f),
                        spotColor = Color.Black.copy(alpha = if (light) 0.20f else 0.48f),
                    )
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        Brush.horizontalGradient(
                            0.00f to Color.White.copy(alpha = if (light) 0.96f else 0.90f),
                            0.44f to Color.White.copy(alpha = 0.99f),
                            0.55f to Color.White,
                            1.00f to Color.White,
                        ),
                    )
                    .drawBehind {
                        drawRoundRect(
                            brush = Brush.horizontalGradient(
                                0f to glowColor.copy(alpha = if (light) 0.16f else 0.24f),
                                0.35f to glowColor.copy(alpha = 0f),
                                startX = 0f,
                                endX = 14.dp.toPx(),
                            ),
                            size = size,
                            cornerRadius = CornerRadius(12.dp.toPx(), 12.dp.toPx()),
                        )
                    }
                    .border(
                        width = if (light) 1.dp else 0.8.dp,
                        brush = thumbBorderBrush,
                        shape = RoundedCornerShape(12.dp),
                    ),
            )
        }
    }
}
