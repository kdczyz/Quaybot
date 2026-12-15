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
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.foundation.horizontalScroll
import com.dsh.remote.gateway.BotModeClient
import com.dsh.remote.gateway.BotModeModels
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
    isBotMode: Boolean = false,
    /** 悬浮形象档位状态：无/小/中/大，由设置面板控制。 */
    sizeState: BotAvatarSizeState? = null,
    connectionText: String? = null,
    connectionBusy: Boolean = false,
    connectionError: Boolean = false,
    /**
     * 主动作文案（BOT / 群聊场景专用）：如「小白bot 正在思考…」。
     * 非空时优先于本地 DSH 轨迹推导的胶囊文案，让“这个 Bot 正在干嘛”直接落在形象下方气泡里。
     */
    activityText: String? = null,
    onRetry: () -> Unit = {},
    overridePrefs: BotAvatarPrefs? = null,
    remoteBotId: String? = null,
    remoteBotName: String? = null,
    /** 群聊房间 ID（非空时作用域按房间隔离，避免发言者切换时重置顶部堆叠形象状态）。 */
    roomId: String? = null,
    /** 群聊成员形象列表（非空时顶部展示最多 4 个 BOT 形象的堆叠组合）。 */
    groupAvatars: List<RoomMemberAvatar> = emptyList(),
    remoteSyncing: Boolean = false,
    remoteCatalog: BotModeModels.BotAvatarCatalogInfo? = null,
    onSaveRemotePrefs: ((BotAvatarPrefs) -> Unit)? = null,
    onRandomizeRemote: (() -> Unit)? = null,
) {
    val avatarScopeKey = when {
        !isBotMode -> "standard"
        !roomId.isNullOrBlank() -> "room:$roomId"
        else -> "bot:${remoteBotId ?: "empty"}"
    }
    // 悬浮形象档位：无档隐藏形象本体，小/中/大分别 1x / 1.5x / 2x。
    // 未显式传入时读上层 CompositionLocal 共享状态，保证全 App 档位一致。
    val resolvedSizeState = sizeState ?: LocalBotAvatarSizeState.current
    val sizeLevel = resolvedSizeState?.level ?: BotAvatarSizeLevel.SMALL
    val avatarSizeDp = sizeLevel.sizeDp()           // Float，dp 数值
    val capsuleOverlapDp = 14f * sizeLevel.scale    // Float，dp 数值
    // 「无」档隐藏形象本体，但保留胶囊作为重新打开设置的入口（胶囊文案存在时可见）。
    var displayState by remember(avatarScopeKey) { mutableStateOf(deriveAvatarState(signals)) }
    var wasRunning by remember(avatarScopeKey) { mutableStateOf(signals.running) }

    // 轨迹驱动：running 由真变假且无异常时，先亮「已完成 + 开心」2.6s，再回到待命。
    LaunchedEffect(signals, avatarScopeKey) {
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

    var showCustomizer by remember(avatarScopeKey) { mutableStateOf(false) }
    // 点击气泡 → 锚定顶部中间放大展示全部内容；4s 后自动收起
    var bubbleExpanded by remember { mutableStateOf(false) }
    // 普通模式始终使用独立本地形象；BOT 模式使用对应 BOT 的独立形象（绝不串用普通模式形象）
    val prefs = if (isBotMode) {
        overridePrefs ?: deterministicFallbackAvatar(remoteBotId ?: "bot-placeholder", BotAvatarCatalog.DEFAULT_COLOR)
    } else {
        prefsState.prefs
    }
    val canCustomize = !isBotMode || (remoteBotId != null && onSaveRemotePrefs != null)

    // BOT / 群聊场景统一以「XXbot 正在干嘛」开头：轨迹文案带上 BOT 名字，一眼看出是谁在跑。
    val botLabel = if (isBotMode) remoteBotName?.trim()?.takeIf { it.isNotBlank() } else null
    fun withBot(verb: String): String = if (botLabel != null) "$botLabel $verb" else verb

    // 胶囊文案：连接/重试通知优先，其次 BOT 主动作（已带名字），最后才是本地轨迹。
    val capsuleText: String? = when {
        connectionError && !connectionText.isNullOrBlank() -> "$connectionText · 点击重试"
        connectionBusy -> connectionText?.takeIf { it.isNotBlank() } ?: "正在连接网关…"
        signals.error && !connectionText.isNullOrBlank() -> connectionText
        !activityText.isNullOrBlank() -> activityText
        signals.running && signals.toolActive ->
            if (signals.detail.isNotBlank()) "调用工具 · ${signals.detail}" else "正在调用工具…"
        signals.running && signals.working ->
            if (signals.detail.isNotBlank()) "执行任务 · ${signals.detail}" else "执行中…"
        signals.running -> withBot("正在思考…")
        signals.waiting -> withBot("排队中…")
        signals.blocked -> withBot("等待确认…")
        displayState == AvatarState.DONE -> withBot("已完成")
        else -> null
    }
    val capsuleBusy = connectionBusy
    val capsuleRetryable = connectionError && !connectionText.isNullOrBlank()
    // 收起态最多展示 14 个字符（留出「XXbot 正在思考…」这类带名字的主动作文案），展开态显示全部内容
    val collapsedText = capsuleText?.let {
        if (it.length <= CapsuleCollapsedMaxChars) it else it.take(CapsuleCollapsedMaxChars) + "…"
    }.orEmpty()

    // Box 叠放：胶囊位于形象下方、向上偏移使胶囊顶部与形象底部重叠（参考河马样式），
    // 形象后绘制因此压在胶囊上层；内容长度变化时胶囊宽度 animateContentSize 平滑过渡，
    // 左右两端对文字做渐隐羽化（BlendMode.DstIn），延伸时呈渐变过渡而非硬截断。
    Box(
        modifier = modifier,
        contentAlignment = Alignment.TopCenter,
    ) {
        // 形象下方胶囊：实时轨迹 + 连接/重试通知（先声明，位于下层）。
        // 「无」档且无轨迹文案时，显示一枚极小的设置入口，保证用户能重新打开面板调回档位。
        val showSettingsHandle = sizeLevel == BotAvatarSizeLevel.OFF && capsuleText == null && canCustomize
        AnimatedVisibility(
            visible = capsuleText != null || showSettingsHandle,
            enter = fadeIn(tween(440, easing = CapsuleEase)),
            exit = fadeOut(tween(360, easing = CapsuleEase)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(y = avatarSizeDp.dp - capsuleOverlapDp.dp),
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
                        if (showSettingsHandle) showCustomizer = true
                        else if (capsuleRetryable) onRetry() else bubbleExpanded = !bubbleExpanded
                    },
            ) {
                if (showSettingsHandle) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Tune,
                            contentDescription = "形象设置",
                            tint = LinkBlue,
                            modifier = Modifier.size(13.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("形象已隐藏 · 点此设置", fontSize = 11.sp, color = TextGray)
                    }
                } else {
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
        }

        // 形象本身：无边框、无文字、无背板，完全透明悬浮（后声明 → 压在胶囊上层）。
        // 「无」档完全隐藏形象本体。
        if (sizeLevel != BotAvatarSizeLevel.OFF) {
            Box(
                modifier = Modifier
                    .zIndex(1f)
                    .size(avatarSizeDp.dp)
                    .clickable(enabled = canCustomize) { showCustomizer = true },
                contentAlignment = Alignment.Center,
            ) {
                key(avatarScopeKey) {
                    if (isBotMode && groupAvatars.isNotEmpty()) {
                        BotGroupStackedAvatar(
                            members = groupAvatars,
                            stateKey = displayState.key,
                            animated = true,
                            outlineColor = BgBlack,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        BotAvatarView(
                            prefs = prefs,
                            stateKey = displayState.key,
                            lockedMood = null,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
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

    if (showCustomizer && canCustomize) {
        key(avatarScopeKey) {
            if (isBotMode && onSaveRemotePrefs != null) {
                BotAvatarCustomizerDialog(
                    initialPrefs = prefs,
                    sizeState = resolvedSizeState,
                    title = if (!remoteBotName.isNullOrBlank()) "Bot 形象 · $remoteBotName" else "Bot 形象",
                    subtitle = "独立形象 · 同步至本机 BOT 与虚拟屏",
                    syncing = remoteSyncing,
                    remoteCatalog = remoteCatalog,
                    resetDefaultPrefs = deterministicFallbackAvatar(
                        remoteBotId ?: "bot",
                        BotAvatarCatalog.DEFAULT_COLOR,
                    ),
                    onPrefsCommit = onSaveRemotePrefs,
                    onRandomize = onRandomizeRemote,
                    onDismiss = { showCustomizer = false },
                )
            } else if (!isBotMode) {
                BotAvatarCustomizerDialog(
                    initialPrefs = prefsState.prefs,
                    sizeState = resolvedSizeState,
                    title = "Bot 形象",
                    subtitle = "普通模式独立形象（与 BOT 模式互不影响）",
                    syncing = false,
                    remoteCatalog = remoteCatalog,
                    resetDefaultPrefs = BotAvatarPrefs(),
                    onPrefsCommit = { next -> prefsState.update { next } },
                    onRandomize = null,
                    onDismiss = { showCustomizer = false },
                )
            }
        }
    }
}

/** 悬浮形象尺寸：约为原卡片头像（84dp）的 2/3。 */
internal val BotAvatarSize = 56.dp

/** 轨迹胶囊与形象的底部重叠高度（形象压在胶囊上方，参考河马样式）。 */
internal val CapsuleOverlapDp = 14.dp

/** 胶囊收起态最多展示的字符数：能放下「XXbot 正在思考…」这类带名字的主动作文案。 */
private const val CapsuleCollapsedMaxChars = 14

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

private val SVG_PATH_SAFE_REGEX = Regex("^[MmLlHhVvCcSsQqTtAaZz0-9eE.,+\\-\\s]+$")

/** 校验用户导入的自定义定义 JSON（与服务端 `validateCustomAvatarJson` 契约一致）；返回 null 表示通过。 */
internal fun validateCustomAvatarJson(raw: String): String? {
    val text = raw.trim()
    if (text.isEmpty()) return "内容为空"
    if (text.toByteArray(Charsets.UTF_8).size > BotModeClient.MAX_CUSTOM_JSON_BYTES) {
        return "JSON 超过 32 KB 限制"
    }
    val obj = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()
        ?: return "不是合法的 JSON 对象"
    val version = runCatching { obj["version"]!!.jsonPrimitive.intOrNull }.getOrNull()
    if (version != 1) return "version 必须为 1"
    val body = obj["body"] as? JsonObject ?: return "缺少 body 对象"
    val path = (body["path"] as? JsonPrimitive)?.contentOrNull?.trim()
    if (path.isNullOrBlank()) return "body.path 不能为空"
    if (path.length > 6000) return "body.path 超过 6000 字符限制"
    if (!SVG_PATH_SAFE_REGEX.matches(path)) return "body.path 包含非法 SVG 路径字符"
    val eyes = obj["eyes"] as? JsonObject ?: return "缺少 eyes 对象"
    val ex = (eyes["x"] as? JsonPrimitive)?.doubleOrNullCompat
    val ey = (eyes["y"] as? JsonPrimitive)?.doubleOrNullCompat
    val spacing = (eyes["spacing"] as? JsonPrimitive)?.doubleOrNullCompat
    val scale = (eyes["scale"] as? JsonPrimitive)?.doubleOrNullCompat
    if (ex == null || !ex.isFinite() || ey == null || !ey.isFinite()) return "eyes.x / eyes.y 必须为有效数字"
    if (spacing == null || !spacing.isFinite() || spacing <= 0.0 || spacing > 40.0) {
        return "eyes.spacing 必须在 (0, 40] 范围内"
    }
    if (scale == null || !scale.isFinite() || scale < 0.6 || scale > 1.8) {
        return "eyes.scale 必须在 [0.6, 1.8] 范围内"
    }
    return null
}

private val JsonPrimitive.intOrNull: Int?
    get() = runCatching { content.toInt() }.getOrNull()
private val JsonPrimitive.doubleOrNullCompat: Double?
    get() = runCatching { content.toDouble() }.getOrNull()
private val JsonPrimitive.contentOrNull: String?
    get() = runCatching { content }.getOrNull()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BotAvatarCustomizerDialog(
    initialPrefs: BotAvatarPrefs,
    /**
     * 悬浮形象档位状态（无/小/中/大）；传入后面板内出现档位选择器。
     * 不传时读取 [LocalBotAvatarSizeState]（若上层提供），否则不显示档位选择器。
     */
    sizeState: BotAvatarSizeState? = null,
    title: String = "Bot 形象",
    subtitle: String? = null,
    syncing: Boolean = false,
    remoteCatalog: BotModeModels.BotAvatarCatalogInfo? = null,
    resetDefaultPrefs: BotAvatarPrefs = BotAvatarPrefs(),
    onPrefsCommit: (BotAvatarPrefs) -> Unit,
    onRandomize: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    // 未显式传入时，优先读上层 CompositionLocal；没有提供者则建一个本地持久化状态，
    // 保证任何入口（顶部形象 / 侧栏 BOT 编辑）都能看到并修改同一份档位。
    val localSizeState = LocalBotAvatarSizeState.current
    val ownSizeState = rememberBotAvatarSizeState()
    val effectiveSizeState = sizeState ?: localSizeState ?: ownSizeState
    var prefs by remember { mutableStateOf(initialPrefs) }
    var lastCommitted by remember { mutableStateOf(initialPrefs) }
    var dragYaw by remember { mutableStateOf(initialPrefs.yaw) }
    var dragPitch by remember { mutableStateOf(initialPrefs.pitch) }
    var customText by remember { mutableStateOf(if (initialPrefs.isCustom) initialPrefs.customJson else "") }
    var customError by remember { mutableStateOf<String?>(null) }
    var colorText by remember { mutableStateOf(initialPrefs.color) }
    var pendingDebouncedCommit by remember { mutableStateOf(false) }

    // 远端形象变更（例如点击「随机形象」后服务端返回新配置）时同步刷新预览
    LaunchedEffect(initialPrefs) {
        if (initialPrefs != lastCommitted) {
            prefs = initialPrefs
            lastCommitted = initialPrefs
            dragYaw = initialPrefs.yaw
            dragPitch = initialPrefs.pitch
            customText = if (initialPrefs.isCustom) initialPrefs.customJson else ""
            colorText = initialPrefs.color
            pendingDebouncedCommit = false
        }
    }

    val latestCommit by rememberUpdatedState(onPrefsCommit)
    val latestPrefs by rememberUpdatedState(prefs)
    val latestLastCommitted by rememberUpdatedState(lastCommitted)

    fun updateImmediate(transform: (BotAvatarPrefs) -> BotAvatarPrefs) {
        val next = transform(prefs)
        if (next == prefs) return
        prefs = next
        lastCommitted = next
        pendingDebouncedCommit = false
        latestCommit(next)
    }

    fun updateDebounced(transform: (BotAvatarPrefs) -> BotAvatarPrefs) {
        val next = transform(prefs)
        if (next == prefs) return
        prefs = next
        pendingDebouncedCommit = true
    }

    LaunchedEffect(prefs, pendingDebouncedCommit) {
        if (!pendingDebouncedCommit) return@LaunchedEffect
        delay(320L)
        if (prefs != lastCommitted) {
            lastCommitted = prefs
            latestCommit(prefs)
        }
        pendingDebouncedCommit = false
    }

    DisposableEffect(Unit) {
        onDispose {
            if (latestPrefs != latestLastCommitted) {
                latestCommit(latestPrefs)
            }
        }
    }

    val clayPalettes = remember(remoteCatalog) {
        val remote = remoteCatalog?.palettes.orEmpty()
        if (remote.isNotEmpty()) {
            remote.map { Triple(it.name.ifBlank { it.id }, it.color, it.eyeColor) }
        } else {
            PALETTES.map { Triple(it.name, it.base, it.eye) }
        }
    }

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

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SurfaceWhite,
        contentColor = TextWhite,
        dragHandle = {
            Box(
                Modifier
                    .padding(top = 10.dp, bottom = 6.dp)
                    .size(width = 38.dp, height = 4.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xFFC9CFD8)),
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 20.dp),
        ) {
            // 标题
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = title,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold,
                            color = TextWhite,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!subtitle.isNullOrBlank()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(subtitle, fontSize = 11.5.sp, color = TextGray)
                                if (syncing) {
                                    Spacer(Modifier.width(6.dp))
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(11.dp),
                                        strokeWidth = 1.6.dp,
                                        color = LinkBlue,
                                    )
                                }
                            }
                        }
                    }
                    if (onRandomize != null) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = LinkBlue.copy(alpha = 0.13f),
                            border = BorderStroke(1.dp, LinkBlue.copy(alpha = 0.35f)),
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable(enabled = !syncing) { onRandomize() },
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Casino,
                                    contentDescription = "随机形象",
                                    tint = LinkBlue,
                                    modifier = Modifier.size(15.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                Text("随机", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = LinkBlue)
                            }
                        }
                        Spacer(Modifier.width(8.dp))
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
                                updateDebounced { it.copy(yaw = dragYaw, pitch = dragPitch) }
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    val previewMaterial = normalizeMaterial(prefs.material, if (prefs.clay) "clay" else "flat")
                    Box(
                        modifier = Modifier
                            .size(140.dp)
                            .then(
                                // 黏土/毛绒由 GLES 着色器做真 3D 转动，不能再叠一层 graphicsLayer 伪 3D 旋转。
                                if (previewMaterial == "flat") Modifier.graphicsLayer {
                                    rotationY = Math.toDegrees(dragYaw.toDouble()).toFloat()
                                    rotationX = Math.toDegrees(dragPitch.toDouble()).toFloat()
                                    cameraDistance = 14f * density
                                } else Modifier,
                            ),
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

                // 悬浮形象档位：无 / 小 / 中 / 大（小=1x、中=1.5x、大=2x）
                if (effectiveSizeState != null) {
                    Spacer(Modifier.height(14.dp))
                    SectionLabel("顶部悬浮形象大小")
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        BotAvatarSizeLevel.entries.forEach { level ->
                            ChoiceChip(
                                label = level.label,
                                selected = effectiveSizeState.level == level,
                            ) { effectiveSizeState.set(level) }
                        }
                    }
                    Text(
                        text = when (effectiveSizeState.level) {
                            BotAvatarSizeLevel.OFF -> "已隐藏顶部悬浮形象"
                            BotAvatarSizeLevel.SMALL -> "当前为基准大小"
                            BotAvatarSizeLevel.MEDIUM -> "当前为基准的 1.5 倍"
                            BotAvatarSizeLevel.LARGE -> "当前为基准的 2 倍"
                        },
                        fontSize = 11.sp,
                        color = TextGray,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }

                Spacer(Modifier.height(14.dp))
                SectionLabel("选择内置形象")
                Spacer(Modifier.height(8.dp))
                BotAvatarGalleryGrid(
                    prefs = prefs,
                    onPick = { id -> updateImmediate { it.copy(avatarId = id, customJson = "") } },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(238.dp)
                        .clip(RoundedCornerShape(14.dp)),
                )

                Spacer(Modifier.height(16.dp))
                SectionLabel("黏土色板 / 主体配色")
                Spacer(Modifier.height(8.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                ) {
                    clayPalettes.forEach { (_, hex, eyeHex) ->
                        val c = runCatching { Color(AndroidColor.parseColor(hex)) }.getOrDefault(Color.Gray)
                        val isSel = prefs.color.equals(hex, ignoreCase = true)
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(c)
                                .then(
                                    if (isSel) Modifier.border(2.dp, TextWhite, CircleShape)
                                    else Modifier.border(1.dp, BorderLight.copy(alpha = 0.5f), CircleShape),
                                )
                                .clickable {
                                    colorText = hex
                                    updateImmediate {
                                        it.copy(
                                            color = hex,
                                            eyeColor = eyeHex.ifBlank { BotModeClient.autoEyeColorFor(hex) },
                                        )
                                    }
                                },
                        ) {
                            if (isSel) {
                                Icon(
                                    Icons.Filled.Check,
                                    contentDescription = null,
                                    tint = if (BotModeClient.autoEyeColorFor(hex) == "#1b1b1b") Color.Black else Color.White,
                                    modifier = Modifier.size(15.dp),
                                )
                            }
                        }
                    }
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
                        onColor = { hex ->
                            val norm = BotModeClient.normalizeHexColor(hex, prefs.color)
                            colorText = norm
                            updateDebounced { it.copy(color = norm) }
                        },
                    )
                }

                Spacer(Modifier.height(12.dp))
                SectionLabel("眼睛配色")
                Spacer(Modifier.height(8.dp))
                SwatchRow(EYE_SWATCHES, prefs.eyeColor) { hex ->
                    val norm = BotModeClient.normalizeHexColor(hex, prefs.eyeColor)
                    updateImmediate { it.copy(eyeColor = norm) }
                }

                Spacer(Modifier.height(14.dp))
                SectionLabel("材质 / 体积 / 视线")
                Spacer(Modifier.height(8.dp))
                val material = normalizeMaterial(prefs.material, if (prefs.clay) "clay" else "flat")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChoiceChip("平面", material == "flat") {
                        updateImmediate { it.copy(material = "flat", clay = false) }
                    }
                    ChoiceChip("黏土", material == "clay") {
                        updateImmediate { it.copy(material = "clay", clay = true) }
                    }
                    ChoiceChip("毛绒", material == "plush") {
                        updateImmediate { it.copy(material = "plush", clay = true) }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = when (material) {
                        "clay" -> "黏土：左上柔和高光 + 右下内阴影（Image-bot clay）"
                        "plush" -> "毛绒：绒毛边缘 + 纤维颗粒 + 漫射高光（Image-bot plush）"
                        else -> "平面：纯色填充，无高光/阴影/纹理（Image-bot flat）"
                    },
                    fontSize = 11.sp,
                    color = TextGray,
                )
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("体积 ${prefs.depth.toInt()}", fontSize = 12.5.sp, color = TextGray, modifier = Modifier.width(72.dp))
                    Slider(
                        value = prefs.depth,
                        onValueChange = { d -> updateDebounced { it.copy(depth = d.coerceIn(0f, 14f)) } },
                        valueRange = 0f..14f,
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("跟随视线", fontSize = 13.sp, color = TextWhite)
                        Text("眼睛与身体跟随手指/指针", fontSize = 11.sp, color = TextGray)
                    }
                    Switch(checked = prefs.followPointer, onCheckedChange = { on -> updateImmediate { it.copy(followPointer = on) } })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("轨道粒子", fontSize = 13.sp, color = TextWhite)
                        Text("环绕身体的动态粒子（Grok 引擎）", fontSize = 11.sp, color = TextGray)
                    }
                    Switch(checked = prefs.orbit, onCheckedChange = { on -> updateImmediate { it.copy(orbit = on) } })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("通知角标", fontSize = 13.sp, color = TextWhite)
                        Text("右上角红点提醒", fontSize = 11.sp, color = TextGray)
                    }
                    Switch(checked = prefs.badge, onCheckedChange = { on -> updateImmediate { it.copy(badge = on) } })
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
                                updateImmediate { it.copy(customJson = customText.trim()) }
                                customError = null
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = LinkBlue),
                        shape = RoundedCornerShape(12.dp),
                    ) { Text("应用自定义形象", color = Color.White, fontSize = 12.5.sp) }
                    if (prefs.isCustom) {
                        TextButton(onClick = {
                            updateImmediate { it.copy(customJson = "") }
                            customText = ""
                        }) { Text("取消自定义", color = TextGray, fontSize = 12.5.sp) }
                    }
                }

                Spacer(Modifier.height(16.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = {
                        updateImmediate { resetDefaultPrefs }
                        dragYaw = resetDefaultPrefs.yaw
                        dragPitch = resetDefaultPrefs.pitch
                        customText = ""
                        customError = null
                        colorText = resetDefaultPrefs.color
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
