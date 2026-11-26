package com.dsh.remote.ui.screens.chat

import android.graphics.Paint
import android.graphics.Path
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.PathParser
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import java.util.Random

/**
 * Bot 形象渲染（原生 Compose，不依赖 WebView）。
 *
 * 形象定义与「表情/动作」取自 Desktop/Image-bot（Avatar Forge）：
 *  - 定义仍是 v1 契约（body.path + eyes{x,y,spacing,scale}），见 [BotAvatarCatalog]；
 *  - 眼睛是六参数形变（arc / slit / wide / star / lid + tilt），逐点混合后画成平滑路径；
 *  - 表情由 [BotScheduler] **自动轮询**：按状态的表情池 + 随机间隔切换，并独立调度眨眼与
 *    随机「逗一下」瞬时表情；身体姿态按上游 pose.ts 的状态节拍呼吸/弹跳/倾斜。
 *
 * 上游的 3D 体积投影/彩带/粒子在此只做扁平近似（Compose Canvas），但表情轮询与动作节奏一致。
 */

private data class ParsedAvatar(
    val bodyPath: Path?,
    val eyeX: Float,
    val eyeY: Float,
    val spacing: Float,
    val scale: Float,
)

private fun JsonPrimitive.floatOrNull(): Float? = runCatching { content.toFloat() }.getOrNull()

private fun parseAvatar(json: String): ParsedAvatar? {
    val obj = runCatching { Json.parseToJsonElement(json).jsonObject }.getOrNull() ?: return null
    val d = (obj["body"] as? JsonObject)?.get("path")?.jsonPrimitive?.content ?: return null
    val eyes = obj["eyes"] as? JsonObject ?: return null
    val x = eyes["x"]?.jsonPrimitive?.floatOrNull() ?: 50f
    val y = eyes["y"]?.jsonPrimitive?.floatOrNull() ?: 50f
    val spacing = eyes["spacing"]?.jsonPrimitive?.floatOrNull() ?: 16f
    val scale = eyes["scale"]?.jsonPrimitive?.floatOrNull() ?: 1f
    val path = runCatching { PathParser.createPathFromPathData(d) }.getOrNull()
    return ParsedAvatar(path, x, y, spacing, scale)
}

private fun parseHexColor(hex: String, fallback: Color): Color =
    runCatching { Color(android.graphics.Color.parseColor(hex.trim())) }.getOrDefault(fallback)

/** 调度器：状态 → 表情池自动轮询 + 眨眼 + 随机瞬时表情（对应上游 BotScheduler）。 */
private class BotScheduler(private val seed: Int, private val rnd: Random = Random()) {
    var stateKey: String = "idle"; private set
    var stateAge: Float = 0f; private set
    var t: Float = 0f; private set
    var activeMood: AvatarMood = AvatarMood.NEUTRAL; private set
    var look: EyeLook = EyeLook(); private set

    private var locked: AvatarMood? = null
    private var moodTimer: Float = 0f
    private var blinkTimer: Float = 0f
    private var blinkStart: Float = -1f
    private var blinkDur: Float = 0.15f
    private var blinkDouble: Boolean = false
    private var burst: AvatarMood? = null
    private var burstRemain: Float = 0f
    private var nextPoke: Float = 8f

    private fun randRange(lo: Float, hi: Float) = lo + (hi - lo) * rnd.nextFloat()

    private fun refreshTimers() {
        val c = cadenceOf(stateKey)
        moodTimer = randRange(c.moodLo, c.moodHi)
        blinkTimer = randRange(c.blinkLo, c.blinkHi)
    }

    fun setState(next: String, lockedMood: AvatarMood?, immediate: Boolean) {
        locked = lockedMood
        if (next != stateKey) {
            stateKey = next
            stateAge = 0f
            refreshTimers()
            burst = null
            burstRemain = 0f
            val c = cadenceOf(next)
            val pick = lockedMood ?: c.pool[0]
            activeMood = pick
            if (immediate) look = moodLook(pick)
        } else if (lockedMood != null) {
            activeMood = lockedMood
            if (immediate) look = moodLook(lockedMood)
        }
    }

    /** 每帧推进：表情池轮询、随机逗弄、眨眼。 */
    fun advance(dt: Float) {
        t += dt
        stateAge += dt
        val c = cadenceOf(stateKey)

        if (burst != null) {
            burstRemain -= dt
            if (burstRemain <= 0f) burst = null
        } else if (locked == null) {
            moodTimer -= dt
            if (moodTimer <= 0f) {
                moodTimer = randRange(c.moodLo, c.moodHi)
                val pool = c.pool
                var next = pool[rnd.nextInt(pool.size)]
                if (pool.size > 1 && next == activeMood) {
                    next = pool[(pool.indexOf(next) + 1) % pool.size]
                }
                activeMood = next
            }
            // 随机「逗一下」：短暂换一个表情再弹回（让待机更像有生命）
            nextPoke -= dt
            if (nextPoke <= 0f) {
                nextPoke = randRange(7f, 14f)
                if (rnd.nextFloat() > 0.45f) {
                    val pokePool = listOf(
                        AvatarMood.SURPRISED, AvatarMood.LOVE, AvatarMood.SHY,
                        AvatarMood.CURIOUS, AvatarMood.WINK, AvatarMood.JOY, AvatarMood.ANGRY,
                    )
                    burst = pokePool[rnd.nextInt(pokePool.size)]
                    burstRemain = 1.6f
                }
            }
        }

        // 眨眼
        blinkTimer -= dt
        if (blinkTimer <= 0f) {
            blinkTimer = randRange(c.blinkLo, c.blinkHi)
            blinkStart = t
            blinkDur = c.blinkDur
            blinkDouble = rnd.nextFloat() > 0.82f
        }

        // 目标表情（burst 优先）
        val target = moodLook(burst ?: locked ?: activeMood)
        // 420ms 指数缓动（先快后慢）
        val k = (1f - exp(-9f * dt)).coerceIn(0f, 1f)
        look = look.lerp(target, k)
    }

    /** 当前眨眼闭合度（含偶发连眨）。 */
    fun blinkValue(): Float {
        if (blinkStart < 0f) return 0f
        val d = t - blinkStart
        var v = 0f
        if (d < blinkDur) v = sin((PI * d / blinkDur).toFloat())
        if (blinkDouble) {
            val d2 = d - blinkDur * 1.8f
            if (d2 > 0f && d2 < blinkDur) v = max(v, sin((PI * d2 / blinkDur).toFloat()))
        }
        if (d > blinkDur * 3.4f) blinkStart = -1f
        return v.coerceIn(0f, 1f)
    }
}

internal fun staticPose(): BodyPose = computePose(0, 0f, "idle", AvatarMood.NEUTRAL, EyeLook(), 0f)

@Composable
internal fun BotAvatarView(
    prefs: BotAvatarPrefs,
    stateKey: String,
    modifier: Modifier = Modifier,
    animated: Boolean = true,
    lockedMood: AvatarMood? = null,
    onReady: (Boolean) -> Unit = {},
) {
    val avatar = remember(prefs.definitionJson) { parseAvatar(prefs.definitionJson) }
    val bodyColor = remember(prefs.color) { parseHexColor(prefs.color, Color(0xFFFF8A1F)) }
    val eyeColor = remember(prefs.eyeColor) { parseHexColor(prefs.eyeColor, Color(0xFF1B1B1B)) }
    val seed = remember(prefs.definitionJson) { hashString(prefs.definitionJson) }

    LaunchedEffect(avatar) { onReady(avatar != null) }

    val frame = remember { mutableStateOf(staticPose()) }
    val scheduler = remember(seed) { BotScheduler(seed) }

    LaunchedEffect(stateKey, animated, lockedMood) {
        scheduler.setState(stateKey, lockedMood, immediate = false)
        if (!animated) {
            val mood = lockedMood ?: AvatarMood.NEUTRAL
            frame.value = staticPose().copy(eyes = moodLook(mood), blink = 0f)
            return@LaunchedEffect
        }
        var last = withFrameNanos { it }
        while (true) {
            withFrameNanos { now ->
                val dt = ((now - last) / 1_000_000_000f).coerceIn(0f, 0.05f)
                last = now
                scheduler.advance(dt)
                val blink = scheduler.blinkValue()
                val mood = lockedMood ?: scheduler.activeMood
                // burst 表情在 advance 里已并入 look 目标；这里用 activeMood 作为状态节拍基调
                val pose = computePose(seed, scheduler.t, stateKey, mood, scheduler.look, scheduler.stateAge)
                frame.value = pose.copy(blink = blink)
            }
        }
    }

    Canvas(modifier = modifier) {
        val parsed = avatar ?: return@Canvas
        val box = minOf(size.width, size.height)
        if (box <= 0f) return@Canvas
        val s = box / 100f
        val offX = (size.width - box) / 2f
        val offY = (size.height - box) / 2f
        val p = frame.value

        drawIntoCanvas { canvas ->
            val nc = canvas.nativeCanvas
            val save = nc.save()
            nc.translate(offX, offY)
            nc.scale(s, s)
            nc.translate(0f, p.lift)
            if (p.roll != 0f) nc.rotate(p.roll, 50f, 50f)
            if (p.sx != 1f || p.sy != 1f) nc.scale(p.sx, p.sy, 50f, 50f)

            val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = bodyColor.toArgb()
            }
            parsed.bodyPath?.let { nc.drawPath(it, bodyPaint) }

            drawEyes(nc, parsed, p, eyeColor, bodyColor)
            drawFx(nc, parsed, p, bodyColor)
            nc.restoreToCount(save)
        }
    }
}

private fun drawEyes(
    canvas: android.graphics.Canvas,
    def: ParsedAvatar,
    pose: BodyPose,
    eyeColor: Color,
    bodyColor: Color,
) {
    val w = EYE_W * def.scale
    val h = EYE_H * def.scale
    val dx = pose.gazeX * GAZE_X * def.scale
    val dy = pose.gazeY * GAZE_Y * def.scale
    val half = def.spacing / 2f
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = eyeColor.toArgb()
    }
    val glintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = bodyColor.toArgb()
    }
    for (i in 0 until 2) {
        val cx = if (i == 0) def.eyeX - half else def.eyeX + half
        val cy = def.eyeY
        val squint = if (i == 0) pose.squintL else pose.squintR
        val lid = (pose.eyes.lid * 0.82f + squint * 0.4f).coerceIn(0f, 1f)
        val openness = (1f - pose.blink) * (1f - lid)
        val closed = pose.blink > 0.92f || (i == 0 && pose.winkL > 0.6f)
        val open = max(h * max(0.09f, openness), w * 0.55f)
        val spot = EyeSpot(
            x = cx + dx, y = cy + dy, w = w, h = h,
            open = open, shift = (h - open) * 0.18f, closed = closed,
        )
        val outline = eyeOutline(pose.eyes, spot)
        canvas.drawPath(outlineAndroidPath(outline), paint)
        if (!closed) {
            glintOf(spot, pose.eyes.glint)?.let { (gx, gy, gr) ->
                canvas.drawCircle(gx, gy, gr, glintPaint)
            }
        }
    }
}

/** 状态标记：思考三圆点 / 阻塞感叹号 / 完成粒子绽放（扁平近似）。 */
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
        val cx = def.eyeX
        val cy = def.eyeY - 17f
        for (k in -1..1) {
            canvas.drawCircle(cx + k * 5f, cy - k.toFloat() * 1.2f, 1.5f, paint)
        }
    }
    if (pose.bang > 0.01f) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = bodyColor.toArgb()
            alpha = (255 * pose.bang).toInt().coerceIn(0, 255)
        }
        val cx = def.eyeX
        val cy = def.eyeY - 20f
        canvas.drawRoundRect(cx - 1.2f, cy - 2f, cx + 1.2f, cy + 3.5f, 1.2f, 1.2f, paint)
        canvas.drawCircle(cx, cy + 6f, 1.2f, paint)
    }
    if (pose.bloom > 0.01f) {
        val n = 14
        val age = pose.bloomAge
        val alphaBase = (pose.bloom * (1f - (age / 2.4f).coerceIn(0f, 1f)) * 255).toInt().coerceIn(0, 255)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = bodyColor.toArgb()
            alpha = alphaBase
        }
        for (k in 0 until n) {
            val a = k * (2 * PI / n).toFloat()
            val r = 4f + age * 22f + (k % 3) * 2f
            val px = 50f + cos(a) * r
            val py = 50f + sin(a) * r * 0.85f
            canvas.drawCircle(px, py, 1.4f + (k % 2) * 0.6f, paint)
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
                            BotAvatarView(
                                prefs = itemPrefs,
                                stateKey = "idle",
                                animated = false,
                                lockedMood = AvatarMood.NEUTRAL,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        Spacer(Modifier.size(2.dp))
                        Text(
                            text = item.name,
                            fontSize = 9.sp,
                            color = TextGray,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                repeat(4 - rowItems.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}
