package com.dsh.remote.ui.screens.chat

import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.ui.zIndex
import androidx.core.graphics.PathParser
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

    LaunchedEffect(stateKey, animated, lockedMood) {
        scheduler.setState(stateKey, lockedMood)
        if (!animated) {
            frame.value = RenderFrame(
                body = staticBodyPose(),
                rings = expressionRings(AvatarMood.NEUTRAL),
                blink = 1f,
                look = P2(0f, 0f),
                time = 0f,
            )
            return@LaunchedEffect
        }
        var last = withFrameNanos { it }
        while (true) {
            withFrameNanos { now ->
                val dt = ((now - last) / 1_000_000_000f).coerceIn(0f, 0.05f)
                last = now
                scheduler.advance(dt)
                frame.value = RenderFrame(
                    body = computeBodyPose(seed, scheduler.time, stateKey, scheduler.activeMood, scheduler.stateAge),
                    rings = scheduler.eyes.rings(),
                    blink = scheduler.eyes.blink(),
                    look = scheduler.eyes.look(),
                    time = scheduler.time,
                )
            }
        }
    }

    Canvas(modifier = modifier) {
        val parsed = avatar ?: return@Canvas
        val f = frame.value ?: return@Canvas
        val box = minOf(size.width, size.height)
        if (box <= 0f) return@Canvas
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

            // 手动 3D 转动（扁平透视近似，与设置页 graphicsLayer 叠加）
            val yaw = viewYaw ?: prefs.yaw
            val pitch = viewPitch ?: prefs.pitch
            if (yaw != 0f || pitch != 0f) {
                nc.translate(50f, 50f)
                nc.scale(1f - kotlin.math.abs(yaw) * 0.18f, 1f - kotlin.math.abs(pitch) * 0.14f)
                nc.translate(-50f + yaw * 3f, -50f + pitch * 2f)
            }

            if (outlineColor != null && outlineWidth > 0f) {
                val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = outlineWidth
                    strokeJoin = Paint.Join.ROUND
                    strokeCap = Paint.Cap.ROUND
                    color = outlineColor.toArgb()
                }
                parsed.bodyPaths.forEach { nc.drawPath(it, strokePaint) }
            }

            val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = bodyColor.toArgb()
            }
            parsed.bodyPaths.forEach { nc.drawPath(it, bodyPaint) }

            // 橡皮泥质感：左上高光 + 右下内阴影（对齐 upstream clay.ts）
            if (prefs.clay) applyClay(nc, parsed.bodyPaths)

            // 轨道粒子（orbit）：12 色板 accent 色的 6 颗小点绕行
            if (prefs.orbit) drawOrbit(nc, parsed, f.time, stateKey, palette?.accent ?: "#ffaa66")

            // 48 点眼环（弹簧插值后的当前帧）+ 眨眼缩放 + 视线位移
            drawRingEyes(nc, parsed, f, eyeColor, bodyColor)

            // 通知角标（badge）
            if (prefs.badge) drawBadge(nc, parsed, f.time)

            // 状态标记：思考三圆点 / 阻塞感叹号 / 完成粒子绽放
            drawFx(nc, parsed, f.body, bodyColor)
            nc.restoreToCount(save)
        }
    }
}

private data class RenderFrame(
    val body: BodyPose,
    val rings: EyePair,
    val blink: Float,
    val look: P2,
    val time: Float,
)

private val clayHighlightPaint: Paint by lazy {
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(
            34f,
            30f,
            58f,
            intArrayOf(
                android.graphics.Color.argb(128, 255, 255, 255),
                android.graphics.Color.argb(32, 255, 255, 255),
                android.graphics.Color.TRANSPARENT,
            ),
            floatArrayOf(0f, 0.48f, 1f),
            Shader.TileMode.CLAMP,
        )
    }
}

private val clayShadowPaint: Paint by lazy {
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(
            38f,
            36f,
            58f,
            intArrayOf(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.argb(22, 0, 0, 0),
                android.graphics.Color.argb(96, 0, 0, 0),
            ),
            floatArrayOf(0f, 0.56f, 1f),
            Shader.TileMode.CLAMP,
        )
    }
}

/** 橡皮泥质感：裁剪到身体后叠左上径向高光 + 右下内阴影（兼容全部 Android API，使用 int[] RadialGradient）。 */
private fun applyClay(canvas: android.graphics.Canvas, bodyPaths: List<Path>) {
    if (bodyPaths.isEmpty()) return
    val clip = Path().apply { bodyPaths.forEach { addPath(it) } }
    val layer = canvas.save()
    canvas.clipPath(clip)
    canvas.drawPaint(clayHighlightPaint)
    canvas.drawPaint(clayShadowPaint)
    canvas.restoreToCount(layer)
}

/** 用 48 点眼环绘制两只眼睛（环坐标以眼睛中心为原点，已含表情形变）。 */
private fun drawRingEyes(
    canvas: android.graphics.Canvas,
    def: ParsedAvatar,
    f: RenderFrame,
    eyeColor: Color,
    bodyColor: Color,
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
    for (i in 0..1) {
        val ring = f.rings.getOrNull(i) ?: continue
        val cx = centers[i] + dx
        val cy = def.eyeY + dy
        canvas.drawPath(ringPath(ring, cx, cy, scale, f.blink), paint)
        if (f.blink > 0.6f) {
            canvas.drawCircle(cx - scale * 0.9f, cy - scale * 1.6f, scale * 0.5f, glint)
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
                    val itemPrefs = BotAvatarPrefs(avatarId = item.id, color = prefs.color, eyeColor = prefs.eyeColor)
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
