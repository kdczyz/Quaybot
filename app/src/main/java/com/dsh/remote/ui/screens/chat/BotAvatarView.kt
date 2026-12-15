package com.dsh.remote.ui.screens.chat

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Region
import android.graphics.Shader
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.zIndex
import androidx.core.graphics.PathParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.Random
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Bot 形象渲染（原生 Compose，不依赖 WebView）。
 *
 * 对接 Image-bot 当前主线（Grok 引擎）：
 *  - 48 点闭合眼环 + SpringEyeEngine（三缓冲弹簧）→ 表情形变、眨眼、视线；
 *  - BotScheduler 双节奏状态机自动轮询表情 + 独立眨眼 + poke 瞬时反应；
 *  - 12 套黏土色板 / OKLCH 派生、左上高光 + 右下内阴影（clay）；
 *  - 轨道粒子（orbit）/ 通知角标（badge）扁平近似；
 *  - 身体节拍 420ms 过渡的扁平近似（状态切换由平滑插值承担）。
 *
 * 形象仍是 v1 契约 body.path + eyes，复合路径按子路径拆分避免绕数抵消穿模。
 */

private data class ParsedAvatar(
    val bodyPaths: List<Path>,
    val eyeX: Float,
    val eyeY: Float,
    val spacing: Float,
    val scale: Float,
)

private fun JsonString.floatOrNull(): Float? = runCatching { toFloat() }.getOrNull()
private typealias JsonString = String

private fun parseAvatar(json: String): ParsedAvatar? {
    val obj = runCatching { Json.parseToJsonElement(json).jsonObject }.getOrNull() ?: return null
    val d = (obj["body"] as? JsonObject)?.get("path")?.jsonPrimitive?.content ?: return null
    val eyes = obj["eyes"] as? JsonObject ?: return null
    val x = eyes["x"]?.jsonPrimitive?.content?.floatOrNull() ?: 50f
    val y = eyes["y"]?.jsonPrimitive?.content?.floatOrNull() ?: 50f
    val spacing = eyes["spacing"]?.jsonPrimitive?.content?.floatOrNull() ?: 16f
    val scale = eyes["scale"]?.jsonPrimitive?.content?.floatOrNull() ?: 1f
    // 穿模修复：复合 path 拆成子路径分别填充（对齐上游 splitSubpaths）。
    val bodyPaths = d.split(Regex("(?=[Mm])"))
        .map { it.trim() }
        .filter { it.isNotEmpty() && it.any { c -> c.isLetter() && c != 'z' && c != 'Z' } }
        .mapNotNull { runCatching { PathParser.createPathFromPathData(it) }.getOrNull() }
    return ParsedAvatar(bodyPaths, x, y, spacing, scale)
}

private fun parseHexColor(hex: String, fallback: Color): Color =
    runCatching { Color(android.graphics.Color.parseColor(hex.trim())) }.getOrDefault(fallback)

/** 双节奏调度器（对齐上游 scheduler.ts）。 */
private class GrokScheduler(private val rnd: Random = Random()) {
    var stateKey: String = "idle"; private set
    var stateAge: Float = 0f; private set
    var time: Float = 0f; private set
    var eyes = SpringEyeEngine(); private set
    var activeMood: AvatarMood = AvatarMood.NEUTRAL; private set

    private var locked: AvatarMood? = null
    private var moodTimer = 0f
    private var blinkTimer = 0f
    private var nextPoke = 9f
    private var burstRemain = 0f

    private fun rr(lo: Float, hi: Float) = lo + (hi - lo) * rnd.nextFloat()
    private fun resetTimers() {
        val c = cadenceOf(stateKey)
        moodTimer = rr(c.moodLo, c.moodHi)
        blinkTimer = rr(c.blinkLo, c.blinkHi)
    }

    fun setState(next: String, lockedMood: AvatarMood?) {
        locked = lockedMood
        if (next != stateKey) {
            stateKey = next; stateAge = 0f; burstRemain = 0f
            resetTimers()
            activeMood = lockedMood ?: cadenceOf(next).pool[0]
            eyes.setExpression(activeMood)
        } else if (lockedMood != null && lockedMood != activeMood) {
            activeMood = lockedMood
            eyes.setExpression(activeMood)
        } else if (lockedMood == null) {
            activeMood = cadenceOf(next).pool[0]
            eyes.setExpression(activeMood)
        }
    }

    fun advance(dt: Float) {
        time += dt; stateAge += dt
        val c = cadenceOf(stateKey)
        if (burstRemain > 0f) {
            burstRemain -= dt
            if (burstRemain <= 0f && locked == null) {
                activeMood = c.pool[rnd.nextInt(c.pool.size)]
                eyes.setExpression(activeMood)
            }
        } else if (locked == null) {
            moodTimer -= dt
            if (moodTimer <= 0f) {
                moodTimer = rr(c.moodLo, c.moodHi)
                val pool = c.pool
                var next = pool[rnd.nextInt(pool.size)]
                if (pool.size > 1 && next == activeMood) next = pool[(pool.indexOf(next) + 1) % pool.size]
                activeMood = next
                eyes.setExpression(next)
            }
            nextPoke -= dt
            if (nextPoke <= 0f) {
                nextPoke = rr(7f, 14f)
                if (rnd.nextFloat() > 0.5f) {
                    val pokePool = listOf(
                        AvatarMood.SURPRISED, AvatarMood.LOVE, AvatarMood.SHY,
                        AvatarMood.CURIOUS, AvatarMood.JOY, AvatarMood.ANGRY,
                    )
                    activeMood = pokePool[rnd.nextInt(pokePool.size)]
                    eyes.setExpression(activeMood)
                    burstRemain = 1.6f
                }
            }
        }
        blinkTimer -= dt
        if (blinkTimer <= 0f) {
            blinkTimer = rr(c.blinkLo, c.blinkHi)
            eyes.triggerBlink(rnd.nextFloat() > 0.82f, c.blinkDur)
        }
        eyes.update(dt)
    }
}

private val FLUFFY_MESH_IDS = setOf(
    "ghost", "guardian", "neko", "orbiter", "spark", "shape-sphere", "shape-star",
)

/** 内置形象的体积中心与眼平面深度（Image-bot `prepare().vol.eyePlanes[].z`），用于 3D 投影眼睛。 */
private data class FluffyEyeInfo(val cx: Float, val cy: Float, val eyeZ: FloatArray)

private val FLUFFY_EYE_INFO = mapOf(
    "shape-sphere" to FluffyEyeInfo(50.0000f, 50.0000f, floatArrayOf(37.8685f, 37.8685f)),
    "shape-star" to FluffyEyeInfo(50.0000f, 47.9370f, floatArrayOf(15.0000f, 15.0000f)),
    "ghost" to FluffyEyeInfo(50.0000f, 49.5000f, floatArrayOf(15.0000f, 15.0000f)),
    "guardian" to FluffyEyeInfo(50.0000f, 50.0000f, floatArrayOf(15.0000f, 15.0000f)),
    "neko" to FluffyEyeInfo(50.0000f, 49.4191f, floatArrayOf(32.8266f, 32.8266f)),
    "orbiter" to FluffyEyeInfo(50.0000f, 49.0000f, floatArrayOf(25.7436f, 25.7436f)),
    "spark" to FluffyEyeInfo(50.0000f, 50.0000f, floatArrayOf(15.0000f, 15.0000f)),
)

@Composable
internal fun BotAvatarView(
    prefs: BotAvatarPrefs,
    stateKey: String,
    modifier: Modifier = Modifier,
    animated: Boolean = true,
    lockedMood: AvatarMood? = null,
    viewYaw: Float? = null,
    viewPitch: Float? = null,
    outlineColor: Color? = null,
    outlineWidth: Float = 5.5f,
    onReady: (Boolean) -> Unit = {},
) {
    val avatar = remember(prefs.definitionJson) { parseAvatar(prefs.definitionJson) }
    // 色板：优先按已保存颜色匹配 12 套预设，未命中用主色（clay 高光/阴影走 render 内派生）。
    val palette = remember(prefs.color) { findPalette(prefs.color) }
    val bodyColor = remember(prefs.color) { parseHexColor(prefs.color, Color(0xFFFF6A1A)) }
    val eyeColor = parseHexColor(prefs.eyeColor, Color(0xFF141622))
    val seed = remember(prefs.definitionJson) { hashString(prefs.definitionJson) }
    // 材质三态（Image-bot material）：flat 平面 / clay 黏土 / plush 毛绒。
    val material = remember(prefs.material, prefs.clay) {
        normalizeMaterial(prefs.material, if (prefs.clay) "clay" else "flat")
    }
    // 黏土与毛绒都走 Image-bot 原生 3D 渲染（体积网格 + 视角旋转），仅内置形象有预计算网格；
    // 自定义 JSON 或小尺寸静态图标退回 2D 精灵。
    val fluffyMeshId = remember(material, prefs.customJson, prefs.avatarId) {
        if (material != "flat" && prefs.customJson.isBlank() && prefs.avatarId in FLUFFY_MESH_IDS) prefs.avatarId else null
    }
    val glHolder = remember { PlushGlHolder() }
    val fluffyEyeInfo = remember(prefs.avatarId) { FLUFFY_EYE_INFO[prefs.avatarId] }
    val highlightColor = remember(bodyColor, palette) {
        parseHexColor(palette?.highlight ?: "#ffffff", mixColor(bodyColor, Color.White, 0.55f))
    }
    val shadowColor = remember(bodyColor, palette) {
        parseHexColor(palette?.shadow ?: "#000000", mixColor(bodyColor, Color.Black, 0.55f))
    }
    val bodySprite = remember(avatar, bodyColor, material, highlightColor, shadowColor) {
        // 平面材质直接走矢量路径填充，避免 512 位图缩小导致发糊。
        if (material == "flat") null
        else avatar?.let { buildBodySprite(it, bodyColor, material, highlightColor, shadowColor) }
    }
    val appContext = LocalContext.current

    LaunchedEffect(avatar) { onReady(avatar != null) }

    val scheduler = remember { GrokScheduler() }
    val frame = remember(animated) {
        mutableStateOf<RenderFrame?>(
            if (!animated) {
                RenderFrame(
                    body = staticBodyPose(),
                    rings = expressionRings(AvatarMood.NEUTRAL),
                    blink = 1f,
                    look = P2(0f, 0f),
                    time = 0f,
                )
            } else {
                null
            },
        )
    }

    LaunchedEffect(stateKey, animated, lockedMood, fluffyMeshId) {
        scheduler.setState(stateKey, lockedMood)
        if (!animated) {
            val fr = RenderFrame(
                body = staticBodyPose(),
                rings = expressionRings(AvatarMood.NEUTRAL),
                blink = 1f,
                look = P2(0f, 0f),
                time = 0f,
            )
            frame.value = fr
            glHolder.body = fr.body
            glHolder.view?.setPose(fr.body)
            return@LaunchedEffect
        }
        var last = withFrameNanos { it }
        while (true) {
            withFrameNanos { now ->
                val dt = ((now - last) / 1_000_000_000f).coerceIn(0f, 0.05f)
                last = now
                scheduler.advance(dt)
                val fr = RenderFrame(
                    body = computeBodyPose(seed, scheduler.time, stateKey, scheduler.activeMood, scheduler.stateAge),
                    rings = scheduler.eyes.rings(),
                    blink = scheduler.eyes.blink(),
                    look = scheduler.eyes.look(),
                    time = scheduler.time,
                )
                frame.value = fr
                glHolder.body = fr.body
                glHolder.view?.setPose(fr.body)
            }
        }
    }

    BoxWithConstraints(modifier = modifier) {
        val useGl = fluffyMeshId != null && (animated || minOf(maxWidth, maxHeight) >= 96.dp)
        if (useGl) {
            val yaw = viewYaw ?: prefs.yaw
            val pitch = viewPitch ?: prefs.pitch
            Box(modifier = Modifier.fillMaxSize()) {
                if (outlineColor != null && outlineWidth > 0f) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val parsed = avatar ?: return@Canvas
                        val f = frame.value ?: return@Canvas
                        drawAvatarLayers(
                            parsed, f, prefs, stateKey, viewYaw, viewPitch, outlineColor, outlineWidth,
                            palette, eyeColor, bodyColor, null,
                            drawOutline = true, drawBody = false, drawEffects = false, flatten3D = false, eyeInfo = fluffyEyeInfo, glBody = null,
                        )
                    }
                }
                AndroidView(
                    factory = { ctx ->
                        PlushGlView(ctx).also { v ->
                            glHolder.view = v
                            v.updateConfig(fluffyMeshId, material, bodyColor.toArgb(), yaw, pitch)
                            glHolder.body?.let { v.setPose(it) }
                        }
                    },
                    update = { v ->
                        v.updateConfig(fluffyMeshId, material, bodyColor.toArgb(), yaw, pitch)
                    },
                    onRelease = { v ->
                        if (glHolder.view === v) glHolder.view = null
                    },
                    modifier = Modifier.fillMaxSize(),
                )
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val parsed = avatar ?: return@Canvas
                    val f = frame.value ?: return@Canvas
                    drawAvatarLayers(
                        parsed, f, prefs, stateKey, viewYaw, viewPitch, outlineColor, outlineWidth,
                        palette, eyeColor, bodyColor, null,
                        drawOutline = false, drawBody = false, drawEffects = true, flatten3D = false, eyeInfo = fluffyEyeInfo, glBody = null,
                    )
                }
            }
        } else {
            // 小尺寸静态头像（侧边栏/群聊/画廊缩略图）：用同一套 GLES 渲染器离屏渲染成位图并缓存，
            // 与主头像的黏土/毛绒 3D 效果保持一致，不再退化成 2D 毛刺精灵。
            val boxPx = with(LocalDensity.current) { minOf(maxWidth, maxHeight).roundToPx() }
            val staticYaw = viewYaw ?: prefs.yaw
            val staticPitch = viewPitch ?: prefs.pitch
            val staticKey = if (fluffyMeshId != null && material != "flat" && boxPx > 0) {
                FluffyOffscreen.key(fluffyMeshId, material, bodyColor.toArgb(), staticYaw, staticPitch, boxPx)
            } else null
            var glBody by remember(staticKey) {
                mutableStateOf(staticKey?.let { FluffyOffscreen.cached(it) })
            }
            LaunchedEffect(staticKey) {
                val key = staticKey ?: return@LaunchedEffect
                if (glBody == null) {
                    glBody = withContext(Dispatchers.IO) {
                        FluffyOffscreen.render(
                            appContext, key, fluffyMeshId!!, material, bodyColor.toArgb(),
                            staticYaw, staticPitch, boxPx,
                        )
                    }
                }
            }
            Canvas(modifier = Modifier.fillMaxSize()) {
                val parsed = avatar ?: return@Canvas
                val f = frame.value ?: return@Canvas
                drawAvatarLayers(
                    parsed, f, prefs, stateKey, viewYaw, viewPitch, outlineColor, outlineWidth,
                    palette, eyeColor, bodyColor, bodySprite,
                    drawOutline = true, drawBody = true, drawEffects = true,
                    flatten3D = glBody == null, eyeInfo = fluffyEyeInfo, glBody = glBody,
                )
            }
        }
    }
}

private fun DrawScope.drawAvatarLayers(
    parsed: ParsedAvatar,
    f: RenderFrame,
    prefs: BotAvatarPrefs,
    stateKey: String,
    viewYaw: Float?,
    viewPitch: Float?,
    outlineColor: Color?,
    outlineWidth: Float,
    palette: BotPalette?,
    eyeColor: Color,
    bodyColor: Color,
    bodySprite: Bitmap?,
    drawOutline: Boolean,
    drawBody: Boolean,
    drawEffects: Boolean,
    flatten3D: Boolean,
    eyeInfo: FluffyEyeInfo?,
    glBody: Bitmap?,
) {
    val box = minOf(size.width, size.height)
    if (box <= 0f) return
    val s = box / 100f
    val offX = (size.width - box) / 2f
    val offY = (size.height - box) / 2f

    drawIntoCanvas { canvas ->
        val nc = canvas.nativeCanvas
        val save = nc.save()
        nc.translate(offX, offY)
        nc.scale(s, s)
        nc.translate(0f, f.body.lift)
        if (f.body.roll != 0f) nc.rotate(f.body.roll, 50f, 50f)
        if (f.body.sx != 1f || f.body.sy != 1f) nc.scale(f.body.sx, f.body.sy, 50f, 50f)

        // 手动 3D 转动（2D 材质走扁平透视近似；毛绒由 GLES 真 3D 投影，不再叠加扁平近似）
        if (flatten3D) {
            val yaw = viewYaw ?: prefs.yaw
            val pitch = viewPitch ?: prefs.pitch
            if (yaw != 0f || pitch != 0f) {
                nc.translate(50f, 50f)
                nc.scale(1f - kotlin.math.abs(yaw) * 0.18f, 1f - kotlin.math.abs(pitch) * 0.14f)
                nc.translate(-50f + yaw * 3f, -50f + pitch * 2f)
            }
        }

        if (drawOutline && outlineColor != null && outlineWidth > 0f) {
            val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = outlineWidth
                strokeJoin = Paint.Join.ROUND
                strokeCap = Paint.Cap.ROUND
                color = outlineColor.toArgb()
            }
            parsed.bodyPaths.forEach { nc.drawPath(it, strokePaint) }
        }

        if (drawBody) {
            // 离屏 GL 位图（小尺寸静态黏土/毛绒，已含 yaw/pitch 3D 投影）直接映射到 0..100 viewBox。
            if (glBody != null) {
                nc.drawBitmap(glBody, null, RectF(0f, 0f, 100f, 100f), bodyBitmapPaint)
            } else if (bodySprite != null) {
                nc.drawBitmap(
                    bodySprite,
                    null,
                    RectF(SPRITE_ORIGIN, SPRITE_ORIGIN, SPRITE_ORIGIN + SPRITE_SPAN, SPRITE_ORIGIN + SPRITE_SPAN),
                    bodyBitmapPaint,
                )
            } else {
                val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    color = bodyColor.toArgb()
                }
                parsed.bodyPaths.forEach { nc.drawPath(it, bodyPaint) }
            }
        }

        if (drawEffects) {
            // 轨道粒子（orbit）：12 色板 accent 色的 6 颗小点绕行
            if (prefs.orbit) drawOrbit(nc, parsed, f.time, stateKey, palette?.accent ?: "#ffaa66")

            // 48 点眼环（弹簧插值后的当前帧）+ 眨眼缩放 + 视线位移。
            // GL 3D 路径：眼睛坐在眼平面上，随 yaw/pitch 做 3D 投影（位移、透视压缩、随身体转动）。
            val eyeView = if (!flatten3D && eyeInfo != null) {
                EyeView(viewYaw ?: prefs.yaw, viewPitch ?: prefs.pitch, eyeInfo)
            } else null
            drawRingEyes(nc, parsed, f, eyeColor, bodyColor, eyeView)

            // 通知角标（badge）
            if (prefs.badge) drawBadge(nc, parsed, f.time)

            // 状态标记：思考三圆点 / 阻塞感叹号 / 完成粒子绽放
            drawFx(nc, parsed, f.body, bodyColor)
        }
        nc.restoreToCount(save)
    }
}

private data class RenderFrame(
    val body: BodyPose,
    val rings: EyePair,
    val blink: Float,
    val look: P2,
    val time: Float,
)

private const val SPRITE_ORIGIN = -16f
private const val SPRITE_SPAN = 132f
private const val SPRITE_PX = 512

private val bodyBitmapPaint: Paint by lazy {
    Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
}

private fun mixColor(base: Color, target: Color, t: Float): Color = Color(
    red = base.red + (target.red - base.red) * t,
    green = base.green + (target.green - base.green) * t,
    blue = base.blue + (target.blue - base.blue) * t,
    alpha = 1f,
)

private fun withAlpha(color: Color, alpha: Float): Int =
    android.graphics.Color.argb(
        (alpha * 255f).toInt().coerceIn(0, 255),
        (color.red * 255f).toInt().coerceIn(0, 255),
        (color.green * 255f).toInt().coerceIn(0, 255),
        (color.blue * 255f).toInt().coerceIn(0, 255),
    )

/**
 * 把身体 + 材质渲染进离屏位图（局部坐标 0..100，四周留 16 单位给毛绒纤维外溢）。
 * 对应 Image-bot `clay.ts` 的 clay / plush 两种表面，flat 只做纯色填充。
 */
private fun buildBodySprite(
    parsed: ParsedAvatar,
    bodyColor: Color,
    material: String,
    highlight: Color,
    shadow: Color,
): Bitmap? {
    if (parsed.bodyPaths.isEmpty()) return null
    val bmp = Bitmap.createBitmap(SPRITE_PX, SPRITE_PX, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(bmp)
    val k = SPRITE_PX / SPRITE_SPAN
    canvas.scale(k, k)
    canvas.translate(-SPRITE_ORIGIN, -SPRITE_ORIGIN)
    when (material) {
        "plush" -> drawPlushBody(canvas, parsed.bodyPaths, bodyColor, highlight, shadow)
        "clay" -> {
            drawBodyFill(canvas, parsed.bodyPaths, bodyColor)
            applyClay(canvas, parsed.bodyPaths, highlight, shadow)
        }
        else -> drawBodyFill(canvas, parsed.bodyPaths, bodyColor)
    }
    return bmp
}

private fun drawBodyFill(canvas: AndroidCanvas, bodyPaths: List<Path>, bodyColor: Color) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = bodyColor.toArgb()
    }
    bodyPaths.forEach { canvas.drawPath(it, paint) }
}

private fun unionSilhouette(bodyPaths: List<Path>): Path {
    val out = Path()
    bodyPaths.forEach { p ->
        val part = Path(p)
        out.op(part, Path.Op.UNION)
    }
    return out
}

private fun bodyBounds(bodyPaths: List<Path>): RectF {
    val b = RectF()
    bodyPaths.forEach { p ->
        val r = RectF()
        p.computeBounds(r, true)
        if (b.isEmpty) b.set(r) else b.union(r)
    }
    if (b.isEmpty) b.set(0f, 0f, 100f, 100f)
    return b
}

/** 黏土质感：左上柔和高光 + 右下内阴影（对应 Image-bot clay.ts / applyClayToCanvas）。 */
private fun applyClay(
    canvas: AndroidCanvas,
    bodyPaths: List<Path>,
    highlight: Color,
    shadow: Color,
) {
    if (bodyPaths.isEmpty()) return
    val b = bodyBounds(bodyPaths)
    val cx = b.centerX(); val cy = b.centerY()
    val rx = b.width() / 2f; val ry = b.height() / 2f
    val rLight = maxOf(rx, ry).coerceAtLeast(2f)
    val rRim = minOf(rx, ry).coerceAtLeast(2f)

    val silhouette = unionSilhouette(bodyPaths)
    val save = canvas.save()
    canvas.clipPath(silhouette)

    val hi = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(
            cx - rx * 0.25f, cy - ry * 0.25f, rLight * 1.15f,
            intArrayOf(
                withAlpha(highlight, 0.46f),
                withAlpha(highlight, 0.16f),
                withAlpha(highlight, 0f),
            ),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP,
        )
    }
    canvas.drawPaint(hi)

    val sh = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(
            cx - rx * 0.24f, cy - ry * 0.28f, rLight * 1.2f,
            intArrayOf(
                withAlpha(shadow, 0f),
                withAlpha(shadow, 0.10f),
                withAlpha(shadow, 0.50f),
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP,
        )
    }
    canvas.drawPaint(sh)
    canvas.restoreToCount(save)
}

/**
 * 毛绒质感（对应 Image-bot clay.ts / applyPlushToCanvas）：
 * 1) 轮廓外扩绒光 + 沿真实轮廓外法线的短纤维；
 * 2) 身体填充；
 * 3) 身体内：宽而弱的漫射高光、低对比内阴影、确定性噪声纤维颗粒。
 */
private fun drawPlushBody(
    canvas: AndroidCanvas,
    bodyPaths: List<Path>,
    bodyColor: Color,
    highlight: Color,
    shadow: Color,
) {
    val b = bodyBounds(bodyPaths)
    val cx = b.centerX(); val cy = b.centerY()
    val rx = b.width() / 2f; val ry = b.height() / 2f
    val rLight = maxOf(rx, ry).coerceAtLeast(2f)
    val rRim = minOf(rx, ry).coerceAtLeast(2f)
    val silhouette = unionSilhouette(bodyPaths)
    val hitRegion = Region(-32, -32, 132, 132).apply { setPath(silhouette, this) }

    // 1) 外扩绒光：多方向低透明度叠印，形成有密度变化的软边（对应 frontCtx 的 12 次偏移 + 柔光）。
    val haloFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    val haloRnd = java.util.Random(0x85ebca6bL)
    for (i in 0 until 16) {
        val a = i / 16f * (2f * PI.toFloat()) + haloRnd.nextFloat() * 0.35f
        val d = 0.7f + haloRnd.nextFloat() * 1.5f
        haloFill.color = withAlpha(if (cos(a) + sin(a) < 0f) highlight else shadow, 0.10f + haloRnd.nextFloat() * 0.06f)
        canvas.save()
        canvas.translate(cos(a) * d, sin(a) * d)
        bodyPaths.forEach { canvas.drawPath(it, haloFill) }
        canvas.restore()
    }

    // 2) 轮廓纤维：PathMeasure 采样真实轮廓，沿外法线画短绒毛。
    val fiberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 0.34f
    }
    val rnd = java.util.Random(0x6d2b79f5L)
    val fiberPath = Path()
    for (path in bodyPaths) {
        val pm = PathMeasure(path, false)
        val len = pm.length
        if (len <= 0f) continue
        val step = 0.9f
        var d = 0f
        val pos = FloatArray(2)
        val tan = FloatArray(2)
        while (d <= len) {
            pm.getPosTan(d, pos, tan)
            if (rnd.nextFloat() >= 0.18f) {
                var nx = -tan[1]
                var ny = tan[0]
                val nl = kotlin.math.hypot(nx.toDouble(), ny.toDouble()).toFloat().coerceAtLeast(0.0001f)
                nx /= nl; ny /= nl
                val insidePlus = hitRegion.contains((pos[0] + nx * 1.4f).toInt(), (pos[1] + ny * 1.4f).toInt())
                val insideMinus = hitRegion.contains((pos[0] - nx * 1.4f).toInt(), (pos[1] - ny * 1.4f).toInt())
                if (insidePlus && !insideMinus) { nx = -nx; ny = -ny }
                // 采样点落在轮廓外（例如反向子路径）时，用包围盒中心兜底判断外法线方向。
                if (!insidePlus && !insideMinus && (pos[0] - cx) * nx + (pos[1] - cy) * ny < 0f) {
                    nx = -nx; ny = -ny
                }
                if (!(insidePlus && insideMinus)) {
                    val hairLen = (1.0f + rnd.nextFloat() * 1.6f) * (0.55f + rnd.nextFloat() * 0.9f)
                    val curl = (rnd.nextFloat() - 0.5f) * hairLen * 0.65f
                    val lit = nx < 0.15f && ny < 0.2f
                    fiberPaint.color = withAlpha(if (lit) highlight else shadow, if (lit) 0.58f else 0.42f)
                    fiberPath.reset()
                    fiberPath.moveTo(pos[0] - nx * 0.35f, pos[1] - ny * 0.35f)
                    fiberPath.quadTo(
                        pos[0] + nx * hairLen * 0.55f - ny * curl,
                        pos[1] + ny * hairLen * 0.55f + nx * curl,
                        pos[0] + nx * hairLen - ny * curl * 0.35f,
                        pos[1] + ny * hairLen + nx * curl * 0.35f,
                    )
                    canvas.drawPath(fiberPath, fiberPaint)
                }
            }
            d += step
        }
    }

    // 3) 身体主体
    drawBodyFill(canvas, bodyPaths, bodyColor)

    // 4) 身体内部：宽漫射高光 + 低对比内阴影 + 纤维颗粒（裁剪到轮廓）
    val save = canvas.save()
    canvas.clipPath(silhouette)
    val hi = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(
            cx - rx * 0.32f, cy - ry * 0.34f, rLight * 1.16f,
            intArrayOf(
                withAlpha(highlight, 0.34f),
                withAlpha(highlight, 0.12f),
                withAlpha(highlight, 0f),
            ),
            floatArrayOf(0f, 0.48f, 1f),
            Shader.TileMode.CLAMP,
        )
    }
    canvas.drawPaint(hi)
    val sh = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(
            cx - rx * 0.2f, cy - ry * 0.22f, rLight * 1.18f,
            intArrayOf(
                withAlpha(shadow, 0f),
                withAlpha(shadow, 0.10f),
                withAlpha(shadow, 0.42f),
            ),
            floatArrayOf(0f, 0.56f, 1f),
            Shader.TileMode.CLAMP,
        )
    }
    canvas.drawPaint(sh)

    val grain = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    val rnd2 = java.util.Random(0x1f123bb5L)
    val minX = b.left - 2f; val minY = b.top - 2f
    val w = b.width() + 4f; val h = b.height() + 4f
    repeat(1500) {
        val x = minX + rnd2.nextFloat() * w
        val y = minY + rnd2.nextFloat() * h
        val light = rnd2.nextFloat() > 0.49f
        grain.color = withAlpha(if (light) Color.White else Color.Black, if (light) 0.05f + rnd2.nextFloat() * 0.07f else 0.04f + rnd2.nextFloat() * 0.05f)
        canvas.drawCircle(x, y, 0.10f + rnd2.nextFloat() * 0.34f, grain)
    }
    val fiber = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 0.24f
    }
    repeat(360) {
        val x = minX + rnd2.nextFloat() * w
        val y = minY + rnd2.nextFloat() * h
        val a = -0.45f + rnd2.nextFloat() * 0.9f
        val l = 0.4f + rnd2.nextFloat() * 1.1f
        fiber.color = withAlpha(if (rnd2.nextFloat() > 0.44f) Color.White else Color.Black, if (rnd2.nextFloat() > 0.44f) 0.10f else 0.07f)
        canvas.drawLine(x, y, x + sin(a) * l, y - cos(a) * l, fiber)
    }
    canvas.restoreToCount(save)
}

/** 用 48 点眼环绘制两只眼睛（环坐标以眼睛中心为原点，已含表情形变）。 */
private data class EyeView(val yaw: Float, val pitch: Float, val info: FluffyEyeInfo)

private fun drawRingEyes(
    canvas: android.graphics.Canvas,
    def: ParsedAvatar,
    f: RenderFrame,
    eyeColor: Color,
    bodyColor: Color,
    eyeView: EyeView? = null,
) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = eyeColor.toArgb()
    }
    val glint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color(0xFFFFFFFF).toArgb()
        alpha = 130
    }
    val scale = def.scale
    val dx = f.look.x * GAZE_X * scale
    val dy = f.look.y * GAZE_Y * scale
    val half = def.spacing / 2f
    val centers = listOf(def.eyeX - half, def.eyeX + half)
    val facing = if (eyeView != null) {
        (cos(eyeView.yaw) * cos(eyeView.pitch)).coerceIn(0f, 1f)
    } else 1f
    if (eyeView != null && facing <= 0.04f) return
    for (i in 0..1) {
        val ring = f.rings.getOrNull(i) ?: continue
        val cx = centers[i] + dx
        val cy = def.eyeY + dy
        if (eyeView != null) {
            // Image-bot planeMatrix：眼平面 z=eyeZ 上的 (x,y) 经 yaw→pitch 正交投影到 viewBox。
            val cY = cos(eyeView.yaw); val sY = sin(eyeView.yaw)
            val cP = cos(eyeView.pitch); val sP = sin(eyeView.pitch)
            val info = eyeView.info
            val z = info.eyeZ.getOrElse(i) { info.eyeZ[0] }
            val m = android.graphics.Matrix()
            m.setValues(floatArrayOf(
                cY, 0f, (1f - cY) * info.cx + sY * z,
                sY * sP, cP, -sY * sP * info.cx + (1f - cP) * info.cy - cY * sP * z,
                0f, 0f, 1f,
            ))
            val save = canvas.save()
            canvas.concat(m)
            val eyePaint = Paint(paint).apply {
                alpha = (255f * (0.35f + 0.65f * facing)).toInt().coerceIn(0, 255)
            }
            canvas.drawPath(ringPath(ring, cx, cy, scale, f.blink), eyePaint)
            if (f.blink > 0.6f) {
                val glintPaint = Paint(glint).apply {
                    alpha = (130f * (0.35f + 0.65f * facing)).toInt().coerceIn(0, 255)
                }
                canvas.drawCircle(cx - scale * 0.9f, cy - scale * 1.6f, scale * 0.5f, glintPaint)
            }
            canvas.restoreToCount(save)
        } else {
            canvas.drawPath(ringPath(ring, cx, cy, scale, f.blink), paint)
            if (f.blink > 0.6f) {
                canvas.drawCircle(cx - scale * 0.9f, cy - scale * 1.6f, scale * 0.5f, glint)
            }
        }
    }
}

/** 轨道粒子（6 颗，两条倾斜椭圆轨道，扁平近似）。 */
private fun drawOrbit(
    canvas: android.graphics.Canvas,
    def: ParsedAvatar,
    time: Float,
    stateKey: String,
    accentHex: String,
) {
    val speed = when (stateKey) {
        "working" -> 1.55f; "thinking" -> 0.95f; "alert" -> 1.8f; else -> 0.65f
    }
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = parseHexColor(accentHex, Color(0xFFFFAA66)).toArgb()
    }
    val r = 40f
    for (i in 0 until 6) {
        val track = i % 2
        val tilt = if (track == 0) 0.34f else -0.42f
        val phase = i / 6f * (2f * kotlin.math.PI).toFloat() + noise(hashString(def.eyeY.toString()), 840 + i) * 0.8f
        val theta = phase + time * speed * (if (track == 0) 1f else -0.82f)
        val x = 50f + r * cos(theta)
        val y = 50f + r * sin(theta) * cos(tilt)
        val rr = 1.6f + (i % 3) * 0.5f
        canvas.drawCircle(x, y, rr, paint)
    }
}

/** 通知角标（右上红/蓝点，带浅色外环）。 */
private fun drawBadge(canvas: android.graphics.Canvas, def: ParsedAvatar, time: Float) {
    val pulse = 1 + 0.09f * sin(time * 4.2f)
    val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color(0xFFFFFCF7).toArgb() }
    val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color(0xFFEF4444).toArgb() }
    val x = 86f; val y = 14f
    canvas.drawCircle(x, y, 7f * pulse, ring)
    canvas.drawCircle(x, y, 5f * pulse, dot)
}

/** 状态标记：思考三圆点 / 阻塞感叹号 / 完成粒子绽放。 */
private fun drawFx(
    canvas: android.graphics.Canvas,
    def: ParsedAvatar,
    pose: BodyPose,
    bodyColor: Color,
) {
    if (pose.dots > 0.01f) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = bodyColor.toArgb()
            alpha = (255 * pose.dots).toInt().coerceIn(0, 255)
        }
        val cx = def.eyeX; val cy = def.eyeY - 17f
        for (k in -1..1) canvas.drawCircle(cx + k * 5f, cy - k.toFloat() * 1.2f, 1.5f, paint)
    }
    if (pose.bang > 0.01f) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = bodyColor.toArgb()
            alpha = (255 * pose.bang).toInt().coerceIn(0, 255)
        }
        val cx = def.eyeX; val cy = def.eyeY - 20f
        canvas.drawRoundRect(cx - 1.2f, cy - 2f, cx + 1.2f, cy + 3.5f, 1.2f, 1.2f, paint)
        canvas.drawCircle(cx, cy + 6f, 1.2f, paint)
    }
    if (pose.bloom > 0.01f) {
        val alpha = (pose.bloom * (1 - (pose.bloomAge / 2.4f).coerceIn(0f, 1f)) * 255).toInt().coerceIn(0, 255)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bodyColor.toArgb(); this.alpha = alpha }
        for (k in 0 until 14) {
            val a = k * (2 * PI / 14).toFloat()
            val r = 4f + pose.bloomAge * 22f + (k % 3) * 2f
            canvas.drawCircle(50f + cos(a) * r, 50f + sin(a) * r * 0.85f, 1.4f + (k % 2) * 0.6f, paint)
        }
    }
}

/**
 * 群聊 BOT 形象堆叠头像：根据群内 BOT 数量（1~4 个，超过 4 个最多显示 4 个）
 * 将多个 BOT 形象按 [computeGroupAvatarSlots] 堆叠成一个群头像。
 *
 * - 侧边栏群聊条目：`animated = false`，静态紧凑堆叠；
 * - 群聊顶部悬浮形象：`animated = true`，正在发言的 BOT 置顶并展示活跃态，其余成员柔和待命。
 */
@Composable
internal fun BotGroupStackedAvatar(
    members: List<RoomMemberAvatar>,
    stateKey: String,
    modifier: Modifier = Modifier,
    animated: Boolean = true,
    outlineColor: Color? = null,
) {
    val visible = remember(members) { members.take(MAX_GROUP_STACK_AVATARS) }
    val slots = remember(visible.size) { computeGroupAvatarSlots(visible.size) }
    val anySpeaking = remember(visible) { visible.any { it.isSpeaking } }

    BoxWithConstraints(modifier = modifier) {
        val boxSize = minOf(maxWidth, maxHeight)
        val baseX = (maxWidth - boxSize) / 2
        val baseY = (maxHeight - boxSize) / 2
        val stackOutline = if (visible.size > 1) outlineColor else null

        visible.forEachIndexed { index, member ->
            val slot = slots.getOrNull(index) ?: return@forEachIndexed
            val itemSize = boxSize * slot.sizeFraction
            val offsetX = baseX + boxSize * (slot.centerX - slot.sizeFraction / 2f)
            val offsetY = baseY + boxSize * (slot.centerY - slot.sizeFraction / 2f)
            val itemZ = if (animated && member.isSpeaking) slot.zIndex + 10f else slot.zIndex
            val itemStateKey = when {
                !animated -> if (member.isSpeaking) "working" else "idle"
                anySpeaking -> if (member.isSpeaking) stateKey else "idle"
                else -> stateKey
            }

            key(member.id) {
                Box(
                    modifier = Modifier
                        .offset(x = offsetX, y = offsetY)
                        .size(itemSize)
                        .zIndex(itemZ),
                ) {
                    BotAvatarView(
                        prefs = member.prefs,
                        stateKey = itemStateKey,
                        animated = animated,
                        outlineColor = stackOutline,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}

/**
 * 内置画廊选择器：原生网格渲染全部内置形象的静态预览。
 */
@Composable
internal fun BotAvatarGalleryGrid(
    prefs: BotAvatarPrefs,
    modifier: Modifier = Modifier,
    onPick: (String) -> Unit,
) {
    val scroll = rememberScrollState()
    Column(
        modifier = modifier.verticalScroll(scroll).padding(horizontal = 2.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        BotAvatarCatalog.items.chunked(4).forEach { rowItems ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                rowItems.forEach { item ->
                    val selected = !prefs.isCustom && prefs.avatarId == item.id
                    val itemPrefs = BotAvatarPrefs(
                        avatarId = item.id,
                        color = prefs.color,
                        eyeColor = prefs.eyeColor,
                        material = prefs.material,
                        clay = prefs.clay,
                    )
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (selected) LinkBlue.copy(alpha = 0.12f) else Color.Transparent)
                            .border(
                                width = if (selected) 1.5.dp else 1.dp,
                                color = if (selected) LinkBlue else BorderLight,
                                shape = RoundedCornerShape(12.dp),
                            )
                            .clickable { onPick(item.id) }
                            .padding(vertical = 6.dp, horizontal = 2.dp),
                    ) {
                        Box(modifier = Modifier.size(50.dp)) {
                            BotAvatarView(prefs = itemPrefs, stateKey = "idle", animated = false, modifier = Modifier.fillMaxSize())
                        }
                        Spacer(Modifier.size(2.dp))
                        Text(text = item.name, fontSize = 9.sp, color = TextGray, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                repeat(4 - rowItems.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}
