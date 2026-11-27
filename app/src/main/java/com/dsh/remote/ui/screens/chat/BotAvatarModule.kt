package com.dsh.remote.ui.screens.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.graphics.Color as AndroidColor
import androidx.compose.ui.zIndex
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** 气泡动画缓动：先快后慢（减速曲线），平缓自然。 */
private val CapsuleEase = androidx.compose.animation.core.LinearOutSlowInEasing

/**
 * Bot 形象模块：顶部居中的悬浮 bot 形象，形象下方一枚实时轨迹胶囊。
 *
 *  - 形象：纯 Canvas 透明悬浮，动作状态由 agent 回复轨迹驱动（见 [BotAvatarSignals]）；
 *  - 胶囊：任务进行时显示当前轨迹（调用工具 / 思考 / 排队 / 等待确认 / 已完成），
 *    同时承载「连接网关 / 重试 / 异常」通知（连接异常时点击胶囊即重试）；
 *  - 空闲且无连接通知时胶囊自动隐藏，只剩形象本身，点击形象打开自定义面板。
 */
@Composable
internal fun BotAvatarModule(
    signals: BotAvatarSignals,
    prefsState: BotAvatarPrefsState,
    modifier: Modifier = Modifier,
    connectionText: String? = null,
    connectionBusy: Boolean = false,
    connectionError: Boolean = false,
    onRetry: () -> Unit = {},
) {
    var displayState by remember { mutableStateOf(deriveAvatarState(signals)) }
    var wasRunning by remember { mutableStateOf(signals.running) }

    // 轨迹驱动：running 由真变假且无异常时，先亮「已完成 + 开心」2.6s，再回到待命。
    LaunchedEffect(signals) {
        val base = deriveAvatarState(signals)
        if (wasRunning && !signals.running && !signals.error && !signals.blocked) {
            displayState = AvatarState.DONE
            delay(2600)
            displayState = deriveAvatarState(signals)
        } else {
            displayState = base
        }
        wasRunning = signals.running
    }

    var showCustomizer by remember { mutableStateOf(false) }
    // 点击气泡 → 锚定顶部中间放大展示全部内容；4s 后自动收起
    var bubbleExpanded by remember { mutableStateOf(false) }
    val prefs = prefsState.prefs

    // 胶囊文案：连接/重试通知优先，其次当前轨迹。
    val capsuleText: String? = when {
        connectionError && !connectionText.isNullOrBlank() -> "$connectionText · 点击重试"
        connectionBusy -> connectionText?.takeIf { it.isNotBlank() } ?: "正在连接网关…"
        signals.error && !connectionText.isNullOrBlank() -> connectionText
        signals.running && signals.toolActive ->
            if (signals.detail.isNotBlank()) "调用工具 · ${signals.detail}" else "正在调用工具…"
        signals.running && signals.working ->
            if (signals.detail.isNotBlank()) "执行任务 · ${signals.detail}" else "执行中…"
        signals.running -> "思考中…"
        signals.waiting -> "排队中…"
        signals.blocked -> "等待确认…"
        displayState == AvatarState.DONE -> "已完成"
        else -> null
    }
    val capsuleBusy = connectionBusy
    val capsuleRetryable = connectionError && !connectionText.isNullOrBlank()
    // 收起态最多展示 10 个字符，展开态显示全部内容
    val collapsedText = capsuleText?.let {
        if (it.length <= 10) it else it.take(10) + "…"
    }.orEmpty()

    // Box 叠放：胶囊位于形象下方、向上偏移使胶囊顶部与形象底部重叠（参考河马样式），
    // 形象后绘制因此压在胶囊上层；内容长度变化时胶囊宽度 animateContentSize 平滑过渡，
    // 左右两端对文字做渐隐羽化（BlendMode.DstIn），延伸时呈渐变过渡而非硬截断。
    Box(
        modifier = modifier,
        contentAlignment = Alignment.TopCenter,
    ) {
        // 形象下方胶囊：实时轨迹 + 连接/重试通知（先声明，位于下层）。
        AnimatedVisibility(
            visible = capsuleText != null,
            enter = fadeIn(tween(440, easing = CapsuleEase)),
            exit = fadeOut(tween(360, easing = CapsuleEase)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(y = BotAvatarSize - CapsuleOverlapDp),
        ) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = SurfaceWhite.copy(alpha = 0.95f),
                border = BorderStroke(
                    1.dp,
                    if (capsuleRetryable) Color(0xFFEF4444).copy(alpha = 0.4f)
                    else BorderLight.copy(alpha = 0.7f),
                ),
                shadowElevation = 2.dp,
                modifier = Modifier
                    .widthIn(max = if (bubbleExpanded) 320.dp else 240.dp)
                    // 宽度变化时以顶部中间为锚点对称过渡（先快后慢），不抖动
                    .animateContentSize(tween(480, easing = CapsuleEase), alignment = Alignment.TopCenter)
                    .clip(RoundedCornerShape(999.dp))
                    .clickable {
                        if (capsuleRetryable) onRetry() else bubbleExpanded = !bubbleExpanded
                    },
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                ) {
                    if (capsuleBusy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(11.dp),
                            strokeWidth = 1.6.dp,
                            color = LinkBlue,
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        capsuleRetryable -> Color(0xFFEF4444)
                                        displayState == AvatarState.WORKING -> Color(0xFFF59E0B)
                                        displayState == AvatarState.THINKING -> LinkBlue
                                        displayState == AvatarState.WAITING -> Color(0xFF8B5CF6)
                                        displayState == AvatarState.BLOCKED -> Color(0xFFEF4444)
                                        else -> Color(0xFF22C55E)
                                    }
                                ),
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (bubbleExpanded) capsuleText.orEmpty() else collapsedText,
                        fontSize = if (bubbleExpanded) 13.sp else 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = TextWhite,
                        maxLines = if (bubbleExpanded) 4 else 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // 形象本身：无边框、无文字、无背板，完全透明悬浮（后声明 → 压在胶囊上层）。
        Box(
            modifier = Modifier
                .zIndex(1f)
                .size(BotAvatarSize)
                .clickable { showCustomizer = true },
            contentAlignment = Alignment.Center,
        ) {
            BotAvatarView(
                prefs = prefs,
                stateKey = displayState.key,
                lockedMood = null,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    // 气泡消失时复位展开态；展开后 4 秒自动收起
    LaunchedEffect(capsuleText) {
        if (capsuleText == null) bubbleExpanded = false
    }
    LaunchedEffect(bubbleExpanded) {
        if (bubbleExpanded) {
            delay(4000)
            bubbleExpanded = false
        }
    }

    if (showCustomizer) {
        BotAvatarCustomizerDialog(prefsState = prefsState, onDismiss = { showCustomizer = false })
    }
}

/** 悬浮形象尺寸：约为原卡片头像（84dp）的 2/3。 */
internal val BotAvatarSize = 56.dp

/** 轨迹胶囊与形象的底部重叠高度（形象压在胶囊上方，参考河马样式）。 */
internal val CapsuleOverlapDp = 14.dp

/** 模块占用的高度（形象 + 胶囊露出部分 + 留白），供消息列表计算顶部内边距，避免遮挡首条消息。 */
internal val BotAvatarModuleReservedHeight = 88.dp

private fun stateColor(s: AvatarState): Color = when (s) {
    AvatarState.IDLE -> Color(0xFF22C55E)
    AvatarState.THINKING -> LinkBlue
    AvatarState.WORKING -> Color(0xFFF59E0B)
    AvatarState.WAITING -> Color(0xFF8B5CF6)
    AvatarState.BLOCKED -> Color(0xFFEF4444)
    AvatarState.DONE -> Color(0xFF22C55E)
}

private val BODY_SWATCHES = listOf(
    "#ff6a1a", "#1fbf68", "#3b82f6", "#8b5cf6", "#ef4444",
    "#f59e0b", "#ec4899", "#14b8a6", "#111827", "#94a3b8",
)
private val EYE_SWATCHES = listOf("#151515", "#ffffff", "#0a7cff", "#e11d48")

/** 校验用户导入的自定义定义 JSON；返回 null 表示通过，否则返回错误文案。 */
internal fun validateCustomAvatarJson(raw: String): String? {
    val text = raw.trim()
    if (text.isEmpty()) return "内容为空"
    val obj = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()
        ?: return "不是合法的 JSON 对象"
    val version = runCatching { obj["version"]!!.jsonPrimitive.intOrNull }.getOrNull()
    if (version != 1) return "version 必须为 1"
    val body = obj["body"] as? JsonObject ?: return "缺少 body 对象"
    val path = (body["path"] as? JsonPrimitive)?.contentOrNull
    if (path.isNullOrBlank()) return "body.path 不能为空"
    obj["eyes"] as? JsonObject ?: return "缺少 eyes 对象"
    return null
}

private val JsonPrimitive.intOrNull: Int?
    get() = runCatching { content.toInt() }.getOrNull()
private val JsonPrimitive.contentOrNull: String?
    get() = runCatching { content }.getOrNull()

@Composable
private fun BotAvatarCustomizerDialog(
    prefsState: BotAvatarPrefsState,
    onDismiss: () -> Unit,
) {
    val prefs = prefsState.prefs
    var customText by remember { mutableStateOf(if (prefs.isCustom) prefs.customJson else "") }
    var customError by remember { mutableStateOf<String?>(null) }
    var colorText by remember { mutableStateOf(prefs.color) }
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = TextWhite,
        unfocusedTextColor = TextWhite,
        focusedContainerColor = ChipBg,
        unfocusedContainerColor = ChipBg,
        focusedBorderColor = LinkBlue,
        unfocusedBorderColor = BorderLight,
        focusedLabelColor = LinkBlue,
        unfocusedLabelColor = TextGray,
        cursorColor = LinkBlue,
    )

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = SurfaceWhite,
            border = BorderStroke(1.dp, BorderLight.copy(alpha = 0.85f)),
            tonalElevation = 8.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 20.dp)
                .widthIn(max = 520.dp)
                .heightIn(max = 720.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 16.dp),
            ) {
                // 标题
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) {
                        Text("Bot 形象", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TextWhite)
                    }
                    Surface(
                        shape = CircleShape,
                        color = ChipBg,
                        border = BorderStroke(1.dp, BorderLight),
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onDismiss),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.Close, contentDescription = "关闭", tint = TextGray, modifier = Modifier.size(18.dp))
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))

                // 实时预览：可拖动手动 3D 转动（yaw / pitch）
                var dragYaw by remember { mutableStateOf(prefs.yaw) }
                var dragPitch by remember { mutableStateOf(prefs.pitch) }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(160.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(ChipBg.copy(alpha = 0.45f))
                        .pointerInput(Unit) {
                            detectDragGestures { change, dragAmount ->
                                change.consume()
                                dragYaw = (dragYaw + dragAmount.x / 220f).coerceIn(-0.9f, 0.9f)
                                dragPitch = (dragPitch - dragAmount.y / 260f).coerceIn(-0.6f, 0.6f)
                                prefsState.setView(dragYaw, dragPitch)
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(140.dp)
                            .graphicsLayer {
                                rotationY = Math.toDegrees(dragYaw.toDouble()).toFloat()
                                rotationX = Math.toDegrees(dragPitch.toDouble()).toFloat()
                                cameraDistance = 14f * density
                            },
                    ) {
                        BotAvatarView(
                            prefs = prefs,
                            stateKey = AvatarState.IDLE.key,
                            lockedMood = null,
                            viewYaw = dragYaw,
                            viewPitch = dragPitch,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                Text(
                    text = "拖动形象可 3D 转动",
                    fontSize = 10.5.sp,
                    color = TextGray,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                )
                Text(
                    text = "当前：${prefs.displayName}",
                    fontSize = 12.5.sp,
                    color = TextGray,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                )

                Spacer(Modifier.height(14.dp))
                SectionLabel("选择内置形象")
                Spacer(Modifier.height(8.dp))
                BotAvatarGalleryGrid(
                    prefs = prefs,
                    onPick = { id -> prefsState.selectAvatar(id) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(238.dp)
                        .clip(RoundedCornerShape(14.dp)),
                )

                Spacer(Modifier.height(16.dp))
                SectionLabel("主体配色")
                Spacer(Modifier.height(8.dp))
                SwatchRow(BODY_SWATCHES, prefs.color) { hex ->
                    prefsState.setColor(hex); colorText = hex
                }
                Spacer(Modifier.height(8.dp))
                var showPalette by remember { mutableStateOf(false) }
                OutlinedButton(
                    onClick = { showPalette = !showPalette },
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, BorderLight),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = if (showPalette) "收起调色盘" else "自定义颜色（打开调色盘）",
                        color = LinkBlue,
                        fontSize = 12.5.sp,
                    )
                }
                androidx.compose.animation.AnimatedVisibility(visible = showPalette) {
                    Spacer(Modifier.height(8.dp))
                    ColorPicker(
                        current = try { Color(AndroidColor.parseColor(prefs.color)) } catch (e: Exception) { Color(0xFFFF8A1F) },
                        onColor = { hex -> prefsState.setColor(hex); colorText = hex },
                    )
                }

                Spacer(Modifier.height(12.dp))
                SectionLabel("眼睛配色")
                Spacer(Modifier.height(8.dp))
                SwatchRow(EYE_SWATCHES, prefs.eyeColor) { hex -> prefsState.setEyeColor(hex) }

                Spacer(Modifier.height(14.dp))
                SectionLabel("材质 / 体积 / 视线")
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChoiceChip("平面", prefs.material == "flat") { prefsState.setMaterial("flat") }
                    ChoiceChip("毛绒", prefs.material == "fluffy") { prefsState.setMaterial("fluffy") }
                }
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("橡皮泥质感", fontSize = 13.sp, color = TextWhite)
                        Text("左上高光 + 右下内阴影（参考 Image-bot）", fontSize = 11.sp, color = TextGray)
                    }
                    Switch(checked = prefs.clay, onCheckedChange = { prefsState.setClay(it) })
                }
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("体积 ${prefs.depth.toInt()}", fontSize = 12.5.sp, color = TextGray, modifier = Modifier.width(72.dp))
                    Slider(
                        value = prefs.depth,
                        onValueChange = { prefsState.setDepth(it) },
                        valueRange = 0f..14f,
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("跟随视线", fontSize = 13.sp, color = TextWhite)
                        Text("眼睛与身体跟随手指/指针", fontSize = 11.sp, color = TextGray)
                    }
                    Switch(checked = prefs.followPointer, onCheckedChange = { prefsState.setFollowPointer(it) })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("轨道粒子", fontSize = 13.sp, color = TextWhite)
                        Text("环绕身体的动态粒子（Grok 引擎）", fontSize = 11.sp, color = TextGray)
                    }
                    Switch(checked = prefs.orbit, onCheckedChange = { prefsState.setOrbit(it) })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("通知角标", fontSize = 13.sp, color = TextWhite)
                        Text("右上角红点提醒", fontSize = 11.sp, color = TextGray)
                    }
                    Switch(checked = prefs.badge, onCheckedChange = { prefsState.setBadge(it) })
                }

                Spacer(Modifier.height(16.dp))
                SectionLabel("导入自定义形象 JSON")
                Spacer(Modifier.height(4.dp))
                Text(
                    "粘贴 version:1 形象定义（body.path + eyes），应用后优先于内置形象。",
                    fontSize = 11.sp,
                    color = TextGray,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = customText,
                    onValueChange = { customText = it; customError = null },
                    label = { Text("{ version:1, id, name, body.path, eyes }") },
                    minLines = 4,
                    maxLines = 8,
                    shape = RoundedCornerShape(12.dp),
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (customError != null) {
                    Spacer(Modifier.height(4.dp))
                    Text(customError!!, fontSize = 11.5.sp, color = Color(0xFFDC2626))
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            val err = validateCustomAvatarJson(customText)
                            if (err != null) {
                                customError = err
                            } else {
                                prefsState.setCustomJson(customText.trim())
                                customError = null
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = LinkBlue),
                        shape = RoundedCornerShape(12.dp),
                    ) { Text("应用自定义形象", color = Color.White, fontSize = 12.5.sp) }
                    if (prefs.isCustom) {
                        TextButton(onClick = {
                            prefsState.setCustomJson("")
                            customText = ""
                        }) { Text("取消自定义", color = TextGray, fontSize = 12.5.sp) }
                    }
                }

                Spacer(Modifier.height(16.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = {
                        prefsState.reset()
                        dragYaw = 0f
                        dragPitch = 0f
                        customText = ""
                        customError = null
                        colorText = BotAvatarCatalog.DEFAULT_COLOR
                    }) { Text("恢复默认", color = TextGray, fontSize = 12.5.sp) }
                    Spacer(Modifier.weight(1f))
                    Button(
                        onClick = onDismiss,
                        colors = ButtonDefaults.buttonColors(containerColor = LinkBlue),
                        shape = RoundedCornerShape(12.dp),
                    ) { Text("完成", color = Color.White) }
                }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = TextWhite)
}

@Composable
private fun SwatchRow(colors: List<String>, selected: String, onPick: (String) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        colors.forEach { hex ->
            val c = runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(Color.Gray)
            val isSel = selected.equals(hex, ignoreCase = true)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(c)
                    .clickable { onPick(hex) },
            ) {
                if (isSel) {
                    Icon(
                        Icons.Filled.Check,
                        contentDescription = null,
                        tint = if (hex == "#ffffff" || hex == "#94a3b8") Color.Black else Color.White,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ChoiceChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (selected) LinkBlue else ChipBg,
        border = BorderStroke(1.dp, if (selected) LinkBlue else BorderLight),
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            fontSize = 12.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) Color.White else TextGray,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
        )
    }
}

/**
 * 调色盘：HSV 色相条 + 饱和度/明度面板 + 实时 HEX 输出。
 * 点击主体配色的「自定义颜色」按钮后展开，选色即应用（onColor 回调）。
 */
@Composable
private fun ColorPicker(
    current: Color,
    onColor: (String) -> Unit,
) {
    var hue by remember { mutableStateOf(0f) }
    var sat by remember { mutableStateOf(1f) }
    var value by remember { mutableStateOf(1f) }
    LaunchedEffect(current) {
        val hsv = FloatArray(3)
        AndroidColor.colorToHSV(current.toArgb(), hsv)
        hue = hsv[0]; sat = hsv[1]; value = hsv[2]
    }
    fun emit(h: Float, s: Float, v: Float) {
        val argb = AndroidColor.HSVToColor(floatArrayOf(h, s, v))
        val hex = String.format("#%06X", argb and 0xFFFFFF)
        onColor(hex)
    }
    val selected = Color(AndroidColor.HSVToColor(floatArrayOf(hue, sat, value)))
    var svWidth by remember { mutableStateOf(1f) }
    var hueWidth by remember { mutableStateOf(1f) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(ChipBg.copy(alpha = 0.6f))
            .padding(12.dp),
    ) {
        // SV 面板：横轴饱和度、纵轴明度
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(130.dp)
                .clip(RoundedCornerShape(10.dp))
                .onSizeChanged { svWidth = it.width.toFloat() }
                .drawBehind {
                    drawRect(
                        brush = Brush.linearGradient(
                            colors = listOf(Color.White, Color(AndroidColor.HSVToColor(floatArrayOf(hue, 1f, 1f)))),
                        ),
                    )
                    drawRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color.Black),
                        ),
                    )
                }
                .pointerInput(hue) {
                    detectTapGestures { offset ->
                        sat = (offset.x / size.width).coerceIn(0f, 1f)
                        value = 1f - (offset.y / size.height).coerceIn(0f, 1f)
                        emit(hue, sat, value)
                    }
                    detectDragGestures { change, _ ->
                        change.consume()
                        sat = (change.position.x / size.width).coerceIn(0f, 1f)
                        value = 1f - (change.position.y / size.height).coerceIn(0f, 1f)
                        emit(hue, sat, value)
                    }
                },
        ) {
            Box(
                modifier = Modifier
                    .offset(
                        x = androidx.compose.ui.platform.LocalDensity.current.let { d -> (sat * svWidth / d.density).dp } - 6.dp,
                        y = (130.dp * (1f - value)) - 6.dp,
                    )
                    .size(12.dp)
                    .clip(CircleShape)
                    .background(selected)
                    .border(2.dp, Color.White, CircleShape),
            )
        }
        Spacer(Modifier.height(10.dp))
        // 色相条
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(22.dp)
                .clip(RoundedCornerShape(11.dp))
                .onSizeChanged { hueWidth = it.width.toFloat() }
                .drawBehind {
                    val hueColors = (0..12).map { i ->
                        Color(AndroidColor.HSVToColor(floatArrayOf(i * 30f, 1f, 1f)))
                    }
                    drawRect(brush = Brush.horizontalGradient(hueColors))
                }
                .pointerInput(Unit) {
                    detectDragGestures { change, _ ->
                        change.consume()
                        hue = (change.position.x / size.width * 360f).coerceIn(0f, 359f)
                        emit(hue, sat, value)
                    }
                    detectTapGestures { offset ->
                        hue = (offset.x / size.width * 360f).coerceIn(0f, 359f)
                        emit(hue, sat, value)
                    }
                },
        ) {
            Box(
                modifier = Modifier
                    .offset(x = androidx.compose.ui.platform.LocalDensity.current.let { d -> (hue / 360f * hueWidth / d.density).dp } - 4.dp, y = 0.dp)
                    .size(width = 8.dp, height = 22.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color.White)
                    .border(2.dp, Color.Black, RoundedCornerShape(4.dp)),
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = "当前颜色：${String.format("#%06X", selected.toArgb() and 0xFFFFFF)}",
            fontSize = 11.5.sp,
            color = TextWhite,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
    }
}
