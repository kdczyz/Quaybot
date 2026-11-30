package com.dsh.remote.ui.screens.chat

import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Queue
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.dsh.remote.gateway.DshCards
import com.dsh.remote.gateway.DshDeliverables
import com.dsh.remote.gateway.LiveSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 物理弹簧缓动曲线：起手迅捷、落点无回弹过冲（对齐 `ai.html` `--spring-ease`）。 */
private val SpringEase = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
private const val SpringDurationMs = 260

// ---- 底栏圆形按钮的统一几何口径（`+` / 麦克风 / 发送 / 停止共用）----
// 折叠态卡片高 52dp（10dp 上内边距 + 32dp 文本行 + 10dp 下内边距）。
// 36dp 圆按钮「由布局居中」而不是靠 bottom padding 算出来的：折叠态整行 `CenterStart` /
// `CenterEnd` 对齐，上下自然各留 8dp；展开态才改回底部锚定 + 8dp 底边距。
// 任何卡片高度变化（附件条、多行输入）都不会再让圆按钮偏心。
private val ComposerCircleButtonSize = 36.dp
// 展开态圆/胶囊按钮距卡片底边的距离。
private val ComposerCircleButtonInset = 8.dp
// 左右两端圆按钮距卡片左右边缘的距离（两侧同值 = 视觉对称）。胶囊左端半圆在按钮上下
// 边缘处内收约 7dp，10dp 起点让 36dp 白底圆环完整留在卡片内、不咬住圆角。
private val ComposerCircleButtonEdgeInset = 10.dp
// Material3 的 IconButton 默认会给内容套一层 48dp 最小可点尺寸（minimumInteractiveComponentSize），
// 它会在 36dp 的槽位里把「白底 + 描边」画布撑到 48dp —— 圆环因此压过卡片上下边缘、还要往左
// 顶住胶囊圆角，就是用户截图里那个「+ 错位」。底栏所有圆按钮统一走这个封装：
// 只在本组件内部关掉最小尺寸，IconButton 画多大就是多大（36dp）。
@Composable
private fun ComposerIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        IconButton(onClick = onClick, modifier = modifier, enabled = enabled) { content() }
    }
}

/**
 * 悬浮底部变形输入栏（单容器 + 四角锚点定位 + `/` 指令面板 + 附件预览条 + `+` SVG 多功能面板）。
 */
@Composable
internal fun ReplicaInputBar(
    input: String,
    onInputChange: (String) -> Unit,
    onSend: (String) -> Unit,
    onSendWithMode: (text: String, modeOverride: String?) -> Unit = { txt, _ -> onSend(txt) },
    onCancel: () -> Unit = {},
    isRunning: Boolean = false,
    promptMode: String = "queue",
    onPromptModeToggle: () -> Unit = {},
    queuedItems: List<LiveSession.QueuedMessageItem> = emptyList(),
    onSteerQueuedItem: (String) -> Unit = {},
    onEditQueuedItem: (String, String) -> Unit = { _, _ -> },
    onRemoveQueuedItem: (String) -> Unit = {},
    onSteerAllQueued: () -> Unit = {},
    modelName: String = "选择模型",
    permissionLabel: String = "权限",
    permissionValue: String = "",
    permissionOptions: List<LiveSession.PermissionOption> = emptyList(),
    pendingAttachments: List<PendingComposerAttachment> = emptyList(),
    slashCommands: List<LiveSession.SlashCommandOption> = emptyList(),
    slashSkills: List<LiveSession.SkillOption> = emptyList(),
    onSlashMenuOpen: () -> Unit = {},
    onModelClick: () -> Unit = {},
    onPermissionClick: () -> Unit = {},
    onSelectPermission: (String) -> Unit = {},
    onPickAlbum: () -> Unit = {},
    onTakePhoto: () -> Unit = {},
    onPickFile: () -> Unit = {},
    onRemoveAttachment: (String) -> Unit = {},
    onRetryAttachment: (String) -> Unit = {},
    /** 文件附件「用其他应用打开」：由上层把本地暂存字节写成可共享的临时文件。 */
    onOpenAttachmentExternal: (String) -> Unit = {},
    onExecuteSlashCommand: (String) -> Unit = {},
    onOpenFeedback: () -> Unit = {},
    todos: List<DshCards.Todo> = emptyList(),
    runningCommands: List<LiveSession.RunningCommandItem> = emptyList(),
    onInterruptCommand: (LiveSession.RunningCommandItem) -> Unit = {},
    ignoreIme: Boolean = false,
    onCardHeightChanged: (Int) -> Unit = {},
    // 仅「主输入卡片」自身高度（不含队列/待办/斜杠菜单），消息区底部实色遮罩的兜底口径
    onComposerHeightChanged: (Int) -> Unit = {},
    /** 主输入卡片上边缘的实测窗口坐标：底部遮罩严格从这条线上沿开始，不再从卡片中间切。 */
    onComposerTopChanged: (Float) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var isFocused by remember { mutableStateOf(false) }
    var addMenuExpanded by remember { mutableStateOf(false) }
    var editingQueueItem by remember { mutableStateOf<LiveSession.QueuedMessageItem?>(null) }
    var editingQueueText by remember { mutableStateOf("") }
    var tfv by remember { mutableStateOf(TextFieldValue(input, TextRange(input.length))) }
    // 点附件缩略图/文件卡 → 预览弹层（图片全屏，文件给信息卡）
    var previewAttachment by remember { mutableStateOf<PendingComposerAttachment?>(null) }
    if (tfv.text != input) {
        tfv = TextFieldValue(input, TextRange(input.length))
    }

    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val focusRequester = remember { FocusRequester() }
    val cardInteraction = remember { MutableInteractionSource() }
    val imeInsets = WindowInsets.ime
    val imeVisible by remember(imeInsets, density) {
        derivedStateOf { imeInsets.getBottom(density) > 0 }
    }
    val effectiveImeVisible = imeVisible && !ignoreIme

    var hadImeVisible by remember { mutableStateOf(false) }
    LaunchedEffect(effectiveImeVisible) {
        if (effectiveImeVisible) {
            hadImeVisible = true
        } else if (hadImeVisible) {
            hadImeVisible = false
            focusManager.clearFocus()
        }
    }

    val hasAttachments = pendingAttachments.isNotEmpty()
    val hasUploading = pendingAttachments.any { it.status == AttachmentUploadStatus.UPLOADING }
    val hasFailed = pendingAttachments.any { it.status == AttachmentUploadStatus.ERROR }
    val hasReadyAttachment = pendingAttachments.any { it.status == AttachmentUploadStatus.READY }
    val hasText = input.isNotBlank()
    val canSend = (hasText || hasReadyAttachment) && !hasUploading && !hasFailed
    val expanded = (isFocused && !ignoreIme) || hasText || hasAttachments || effectiveImeVisible
    val isLight = DshTheme.isLight

    // `/` 斜杠触发识别与指令列表过滤
    val slashTrigger = remember(tfv.text, tfv.selection, isFocused, ignoreIme, addMenuExpanded) {
        if (ignoreIme || addMenuExpanded || !isFocused) null
        else detectSlashTrigger(tfv.text, tfv.selection.end)
    }
    val slashEntries = remember(slashTrigger, slashCommands, slashSkills) {
        if (slashTrigger == null) emptyList()
        else buildSlashMenuEntries(slashCommands, slashSkills, slashTrigger.query, slashTrigger.isLeading)
    }

    // 浮层每次打开都让上层刷新一次目录（命令 + skills，1.2s 节流）：
    // 刚 /skills import 进来的 skill、刚启用的插件命令无需重连就能出现在这里。
    val slashMenuOpen = slashTrigger != null
    LaunchedEffect(slashMenuOpen) {
        if (slashMenuOpen) onSlashMenuOpen()
    }

    fun replaceSlashTrigger(replacement: String) {
        val trig = slashTrigger ?: return
        val before = tfv.text.substring(0, trig.start)
        val after = tfv.text.substring(trig.end)
        val nextText = before + replacement + after
        val nextCaret = (before.length + replacement.length).coerceIn(0, nextText.length)
        tfv = TextFieldValue(nextText, TextRange(nextCaret))
        onInputChange(nextText)
    }

    // 弹簧动画参数
    val dpSpec = remember { tween<androidx.compose.ui.unit.Dp>(SpringDurationMs, easing = SpringEase) }
    val floatSpec = remember { tween<Float>(SpringDurationMs, easing = SpringEase) }
    val colorSpec = remember { tween<Color>(220, easing = SpringEase) }

    val textStartPadding by animateDpAsState(if (expanded) 16.dp else 52.dp, dpSpec, label = "textStart")
    val textEndPadding by animateDpAsState(if (expanded) 16.dp else 52.dp, dpSpec, label = "textEnd")
    val textTopPadding by animateDpAsState(if (expanded) 10.dp else 10.dp, dpSpec, label = "textTop")
    val textBottomPadding by animateDpAsState(if (expanded) 54.dp else 10.dp, dpSpec, label = "textBottom")

    val expandProgress by animateFloatAsState(if (expanded) 1f else 0f, floatSpec, label = "expandProgress")

    val micBgColorState = animateColorAsState(
        targetValue = when {
            expanded -> Color.Transparent
            isLight -> Color(0xFFDCE6FB)
            else -> Color(0xFF233354)
        },
        animationSpec = colorSpec,
        label = "micBg",
    )
    val micIconColor = when {
        expanded -> TextGray
        isLight -> Color(0xFF1F2329)
        else -> Color(0xFFDCE6FB)
    }

    val sendBgColorState = animateColorAsState(
        targetValue = when {
            canSend && isLight -> Color(0xFFBCD9FF)
            canSend && !isLight -> Color(0xFF2E4A75)
            isLight -> Color(0xFFE3E8F0)
            else -> Color(0xFF2A2E38)
        },
        animationSpec = colorSpec,
        label = "sendBg",
    )
    val sendIconColor = when {
        canSend && isLight -> Color(0xFF123E7C)
        canSend && !isLight -> Color(0xFFBCD9FF)
        isLight -> Color(0xFF9AA6BA)
        else -> Color(0xFF7A8496)
    }

    val cardShape = remember { RoundedCornerShape(30.dp) }
    val cardBorderColor = if (isLight) {
        Color.Black.copy(alpha = 0.05f)
    } else {
        Color.White.copy(alpha = 0.08f)
    }
    val shadowColor = if (isLight) Color(0xFF0F172A).copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.35f)
    val placeholderColor = if (isLight) Color(0xFF9CA3AF) else Color(0xFF6E7685)
    val cursorColor = if (isLight) Color(0xFF2563EB) else LinkBlue

    val pillBg = if (isLight) Color(0xFFF5F7FA) else ChipBg
    val pillBorder = if (isLight) Color.Black.copy(alpha = 0.04f) else Color.White.copy(alpha = 0.06f)
    val pillTextColor = if (isLight) Color(0xFF374151) else TextWhite
    val pillIconTint = if (isLight) Color(0xFF2563EB) else LinkBlue

    editingQueueItem?.let { target ->
        AlertDialog(
            onDismissRequest = { editingQueueItem = null },
            containerColor = SurfaceWhite,
            titleContentColor = TextWhite,
            textContentColor = TextWhite,
            title = { Text("编辑排队消息", color = TextWhite, fontSize = 17.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                OutlinedTextField(
                    value = editingQueueText,
                    onValueChange = { editingQueueText = it },
                    minLines = 2,
                    maxLines = 5,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = TextWhite,
                        unfocusedTextColor = TextWhite,
                        focusedBorderColor = LinkBlue,
                        unfocusedBorderColor = BorderLight,
                        cursorColor = LinkBlue,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = editingQueueText.trim().isNotEmpty(),
                    onClick = {
                        onEditQueuedItem(target.id, editingQueueText.trim())
                        editingQueueItem = null
                    },
                ) { Text("保存", color = LinkBlue, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { editingQueueItem = null }) { Text("取消", color = TextGray) }
            },
        )
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // 锚定在输入卡片上方的 `/` 斜杠指令菜单
        SlashCommandPopup(
            visible = slashTrigger != null,
            entries = slashEntries,
            isLight = isLight,
            onSelect = { item ->
                if (item.kind == SlashEntryKind.SKILL) {
                    // 官方 ui-skill `onPick` 返回 `{ text: '/名称 ' }`：技能不执行指令，
                    // 而是把引用填进输入框，发送时作为普通消息（服务端注入 skill 正文）。
                    replaceSlashTrigger("/${item.name} ")
                    focusRequester.requestFocus()
                } else when (item.name) {
                    "file" -> {
                        replaceSlashTrigger("")
                        onPickFile()
                    }
                    "model" -> {
                        replaceSlashTrigger("")
                        onModelClick()
                    }
                    "permission" -> {
                        replaceSlashTrigger("")
                        onPermissionClick()
                    }
                    "feedback" -> {
                        replaceSlashTrigger("")
                        onOpenFeedback()
                    }
                    "compact" -> {
                        replaceSlashTrigger("")
                        onExecuteSlashCommand("/compact")
                    }
                    "export" -> {
                        replaceSlashTrigger("")
                        onExecuteSlashCommand("/export")
                    }
                    else -> {
                        if (item.inputHint != null) {
                            val token = if (item.zhToken.isNotBlank() && item.zhToken != item.name) item.zhToken else item.name
                            replaceSlashTrigger("/$token ")
                            focusRequester.requestFocus()
                        } else {
                            replaceSlashTrigger("")
                            onExecuteSlashCommand("/${item.name}")
                        }
                    }
                }
            },
        )

        // 队列卡片 + 主输入卡片联合测量高度（斜杠菜单仍在外部，不计入底边距），
        // 确保待发送/堆叠/展开队列卡片出现时，聊天消息最大上滑距离同步抬升，绝不遮挡正文。
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .onSizeChanged { onCardHeightChanged(it.height) },
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AnimatedVisibility(
                visible = runningCommands.isNotEmpty() && slashTrigger == null,
                enter = expandVertically(tween(200, easing = SpringEase)) + fadeIn(tween(180)),
                exit = shrinkVertically(tween(180, easing = SpringEase)) + fadeOut(tween(140)),
            ) {
                RunningCommandsDock(
                    commands = runningCommands,
                    isLight = isLight,
                    onInterrupt = onInterruptCommand,
                )
            }

            AnimatedVisibility(
                visible = todos.isNotEmpty() && slashTrigger == null,
                enter = expandVertically(tween(200, easing = SpringEase)) + fadeIn(tween(180)),
                exit = shrinkVertically(tween(180, easing = SpringEase)) + fadeOut(tween(140)),
            ) {
                TodoDockCard(
                    todos = todos,
                    isLight = isLight,
                )
            }

            AnimatedVisibility(
                visible = queuedItems.isNotEmpty() && slashTrigger == null,
                enter = expandVertically(tween(200, easing = SpringEase)) + fadeIn(tween(180)),
                exit = shrinkVertically(tween(180, easing = SpringEase)) + fadeOut(tween(140)),
            ) {
                PendingQueueDock(
                    items = queuedItems,
                    isRunning = isRunning,
                    isLight = isLight,
                    onSteerItem = onSteerQueuedItem,
                    onEditItem = { item ->
                        editingQueueItem = item
                        editingQueueText = item.text
                    },
                    onRemoveItem = onRemoveQueuedItem,
                    onSteerAll = onSteerAllQueued,
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .onSizeChanged { onComposerHeightChanged(it.height) }
                    .onGloballyPositioned { onComposerTopChanged(it.positionInRoot().y) }
                    .shadow(
                        elevation = if (isLight) 4.dp else 0.dp,
                        shape = cardShape,
                        ambientColor = shadowColor,
                        spotColor = shadowColor,
                    )
                    .clip(cardShape)
                    .background(SurfaceWhite)
                    .border(1.dp, cardBorderColor, cardShape)
                    .clickable(
                        interactionSource = cardInteraction,
                        indication = null,
                        onClick = { focusRequester.requestFocus() },
                    ),
            ) {
                // 0. 待发送图片/文件附件预览条
                AnimatedVisibility(
                    visible = hasAttachments,
                    enter = expandVertically(tween(200, easing = SpringEase)) + fadeIn(tween(180)),
                    exit = shrinkVertically(tween(180, easing = SpringEase)) + fadeOut(tween(140)),
                ) {
                    PendingAttachmentsRail(
                        attachments = pendingAttachments,
                        isLight = isLight,
                        onRemove = onRemoveAttachment,
                        onRetry = onRetryAttachment,
                        onPreview = { previewAttachment = it },
                    )
                }

                Box(modifier = Modifier.fillMaxWidth()) {
                    // 1. 文本输入区域
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                start = textStartPadding,
                                end = textEndPadding,
                                top = textTopPadding,
                                bottom = textBottomPadding,
                            ),
                        contentAlignment = if (expanded) Alignment.TopStart else Alignment.CenterStart,
                    ) {
                        BasicTextField(
                            value = tfv,
                            onValueChange = { next ->
                                tfv = next
                                if (next.text != input) onInputChange(next.text)
                            },
                            cursorBrush = SolidColor(cursorColor),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(focusRequester)
                                .heightIn(
                                    min = if (expanded) 72.dp else 32.dp,
                                    max = if (expanded) 132.dp else 32.dp,
                                )
                                .onFocusChanged { isFocused = it.isFocused }
                                .padding(vertical = 5.dp),
                            singleLine = !expanded,
                            maxLines = if (expanded) 5 else 1,
                            keyboardOptions = KeyboardOptions(
                                imeAction = if (canSend) ImeAction.Send else ImeAction.Default,
                            ),
                            keyboardActions = KeyboardActions(
                                onSend = {
                                    if (canSend) {
                                        onSendWithMode(input.trim(), if (isRunning) promptMode else null)
                                    }
                                },
                            ),
                            textStyle = TextStyle(
                                color = TextWhite,
                                fontSize = 15.5.sp,
                                lineHeight = 22.sp,
                                fontFamily = DshTheme.fontFamily,
                            ),
                            decorationBox = { inner ->
                                Box(
                                    contentAlignment = if (expanded) Alignment.TopStart else Alignment.CenterStart,
                                ) {
                                    if (tfv.text.isEmpty()) {
                                        Text(
                                            text = when {
                                                isRunning && hasAttachments ->
                                                    if (promptMode == "steer") "补充说明，将立即插话…" else "补充说明，将加入排队…"
                                                isRunning ->
                                                    if (promptMode == "steer") "AI 回复中，输入将立即插话…" else "AI 回复中，输入将加入排队…"
                                                hasAttachments -> "补充说明，或直接发送…"
                                                else -> "发消息…（输入 / 使用指令）"
                                            },
                                            color = placeholderColor,
                                            fontSize = 15.5.sp,
                                            lineHeight = 22.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    inner()
                                }
                            },
                        )
                    }

                    // 2. 左下角锚点：+ 按钮 + 模型选择胶囊 + （无输入内容时的）排队/插话默认模式切换胶囊
                    // 折叠态：整行 CenterStart 居中 —— `+` 上下留白由布局保证（各 8dp），
                    // 不再依赖「行高 40dp + bottom 8dp」的心算，行里加任何东西都不会再把加号顶偏。
                    // 展开态：底部锚定 + 8dp 底边距，和右下角发送/停止同一水平线。
                    val clusterAlignment = if (expanded) Alignment.BottomStart else Alignment.CenterStart
                    val rightReserveDp = if (isRunning && canSend && expanded) 172.dp else 104.dp
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .align(clusterAlignment)
                            .padding(start = ComposerCircleButtonEdgeInset, end = rightReserveDp)
                            .padding(bottom = if (expanded) ComposerCircleButtonInset else 0.dp),
                    ) {
                        AddButton(
                            modelName = modelName,
                            permissionLabel = permissionLabel,
                            permissionValue = permissionValue,
                            permissionOptions = permissionOptions,
                            onModelClick = onModelClick,
                            onSelectPermission = onSelectPermission,
                            onPickAlbum = onPickAlbum,
                            onTakePhoto = onTakePhoto,
                            onPickFile = onPickFile,
                            menuExpanded = addMenuExpanded,
                            onMenuExpandedChange = { addMenuExpanded = it },
                            isLight = isLight,
                        )

                        // 参考展开样式：无底色模型名文本，点击打开模型选择
                        // 行高与圆按钮同高：整行高度 = 36dp，`+` 就是这一行的高度，
                        // 展开态「行底 8dp 边距」= 圆按钮底边 8dp，绝不会多出 2dp 悬空。
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .height(ComposerCircleButtonSize)
                                .graphicsLayer {
                                    val p = expandProgress
                                    alpha = p
                                    val scale = 0.84f + 0.16f * p
                                    scaleX = scale
                                    scaleY = scale
                                    translationX = (-10).dp.toPx() * (1f - p)
                                    transformOrigin = TransformOrigin(0f, 0.5f)
                                }
                                .clip(RoundedCornerShape(12.dp))
                                .then(if (expanded) Modifier.clickable(onClick = onModelClick) else Modifier),
                        ) {
                            Text(
                                text = modelName,
                                color = if (isLight) Color(0xFF5B6472) else TextGray,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 150.dp),
                            )
                        }

                        // 无可发送草稿时展示默认繁忙模式切换胶囊；有草稿时右下角已有独立的「插话」「排队」双按钮
                        if (expanded && isRunning && !canSend) {
                            val isSteer = promptMode == "steer"
                            Surface(
                                shape = RoundedCornerShape(17.dp),
                                color = if (isSteer) LinkBlue.copy(alpha = 0.14f) else pillBg,
                                border = BorderStroke(
                                    1.dp,
                                    if (isSteer) LinkBlue.copy(alpha = 0.45f) else pillBorder,
                                ),
                                modifier = Modifier
                                    .height(34.dp)
                                    .clip(RoundedCornerShape(17.dp))
                                    .clickable(onClick = onPromptModeToggle),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.padding(horizontal = 9.dp),
                                ) {
                                    Icon(
                                        imageVector = if (isSteer) Icons.Filled.Bolt else Icons.Filled.Queue,
                                        contentDescription = "切换繁忙发送模式",
                                        tint = if (isSteer) LinkBlue else TextGray,
                                        modifier = Modifier.size(14.dp),
                                    )
                                    Text(
                                        text = if (isSteer) "插话" else "排队",
                                        color = if (isSteer) LinkBlue else pillTextColor,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }

                    // 3. 右下角锚点 A：麦克风按钮（非运行中有文字时保留麦克风；运行中有输入内容时切换为双通道发送「次选动作」）
                    if (isRunning && expanded && canSend) {
                        val altMode = if (promptMode == "steer") "queue" else "steer"
                        val altIsSteer = altMode == "steer"
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = if (altIsSteer) LinkBlue.copy(alpha = 0.14f) else pillBg,
                            border = BorderStroke(1.dp, if (altIsSteer) LinkBlue.copy(alpha = 0.45f) else pillBorder),
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 92.dp, bottom = ComposerCircleButtonInset + 1.dp)
                                .height(34.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .clickable { onSendWithMode(input.trim(), altMode) },
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                                modifier = Modifier.padding(horizontal = 10.dp),
                            ) {
                                Icon(
                                    imageVector = if (altIsSteer) Icons.Filled.Bolt else Icons.Filled.Queue,
                                    contentDescription = null,
                                    tint = if (altIsSteer) LinkBlue else TextGray,
                                    modifier = Modifier.size(13.dp),
                                )
                                Text(
                                    text = if (altIsSteer) "插话" else "排队",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (altIsSteer) LinkBlue else pillTextColor,
                                )
                            }
                        }
                    } else if (isRunning && expanded && !canSend && queuedItems.any { it.placement == "queued" }) {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = LinkBlue.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, LinkBlue.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 56.dp, bottom = ComposerCircleButtonInset + 1.dp)
                                .height(34.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .clickable(onClick = onSteerAllQueued),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                                modifier = Modifier.padding(horizontal = 10.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Bolt,
                                    contentDescription = "全部插话",
                                    tint = LinkBlue,
                                    modifier = Modifier.size(13.dp),
                                )
                                Text(
                                    text = "全部插话",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = LinkBlue,
                                )
                            }
                        }
                    } else if (expanded || !isRunning) {
                        ComposerIconButton(
                            onClick = {},
                            modifier = Modifier
                                .align(if (expanded) Alignment.BottomEnd else Alignment.CenterEnd)
                                .padding(end = ComposerCircleButtonEdgeInset)
                                .padding(bottom = if (expanded) ComposerCircleButtonInset else 0.dp)
                                .size(ComposerCircleButtonSize)
                                .graphicsLayer {
                                    // 只做横向让位（给发送按钮腾位置），不做纵向补偿：
                                    // 折叠态由 CenterEnd 居中，展开态由 8dp 底边距统一，
                                    // 麦克风与 `+` 永远是同一条水平线。
                                    translationX = (-50).dp.toPx() * expandProgress
                                }
                                .clip(CircleShape)
                                .then(
                                    if (!expanded) Modifier.drawBehind { drawCircle(micBgColorState.value) }
                                    else Modifier,
                                ),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Mic,
                                contentDescription = "语音",
                                tint = micIconColor,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }

                    // 4. 右下角锚点 B：发送 ↑ / 运行中主发送按钮（排队 / 插话）/ 停止按钮
                    if (!expanded && isRunning) {
                        StopButton(
                            onCancel = onCancel,
                            isLight = isLight,
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .padding(end = ComposerCircleButtonEdgeInset),
                        )
                    } else if (expanded && !hasText && !hasAttachments && isRunning) {
                        StopButton(
                            onCancel = onCancel,
                            isLight = isLight,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 12.dp, bottom = ComposerCircleButtonInset),
                        )
                    } else if (isRunning && canSend && expanded) {
                        val primarySteer = promptMode == "steer"
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = if (primarySteer) LinkBlue else sendBgColorState.value,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 12.dp, bottom = ComposerCircleButtonInset)
                                .height(36.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .clickable { onSendWithMode(input.trim(), promptMode) },
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                                modifier = Modifier.padding(horizontal = 12.dp),
                            ) {
                                Text(
                                    text = if (primarySteer) "插话" else "排队",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (primarySteer) Color.White else sendIconColor,
                                )
                                Icon(
                                    imageVector = if (primarySteer) Icons.Filled.Bolt else Icons.Filled.ArrowUpward,
                                    contentDescription = if (primarySteer) "立即插话" else "加入排队",
                                    tint = if (primarySteer) Color.White else sendIconColor,
                                    modifier = Modifier.size(15.dp),
                                )
                            }
                        }
                    } else {
                        ComposerIconButton(
                            onClick = { if (canSend && expanded) onSendWithMode(input.trim(), null) },
                            enabled = canSend && expanded,
                            modifier = Modifier
                                .align(if (expanded) Alignment.BottomEnd else Alignment.CenterEnd)
                                .padding(end = if (expanded) 12.dp else ComposerCircleButtonEdgeInset)
                                .padding(bottom = if (expanded) ComposerCircleButtonInset else 0.dp)
                                .size(ComposerCircleButtonSize)
                                .graphicsLayer {
                                    val p = expandProgress
                                    alpha = p
                                    val s = 0.5f + 0.5f * p
                                    scaleX = s
                                    scaleY = s
                                }
                                .clip(CircleShape)
                                .drawBehind { drawCircle(sendBgColorState.value) },
                        ) {
                            Icon(
                                imageVector = Icons.Filled.ArrowUpward,
                                contentDescription = "发送",
                                tint = sendIconColor,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PendingAttachmentsRail(
    attachments: List<PendingComposerAttachment>,
    isLight: Boolean,
    onRemove: (String) -> Unit,
    onRetry: (String) -> Unit,
    onPreview: (PendingComposerAttachment) -> Unit = {},
) {
    val border = if (isLight) Color(0xFFE3E6ED) else Color.White.copy(alpha = 0.08f)
    val fileBg = if (isLight) Color(0xFFF3F5F8) else ChipBg
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 2.dp),
    ) {
        attachments.forEach { att ->
            Box(modifier = Modifier.padding(top = 4.dp, end = 4.dp)) {
                if (att.isImage && att.previewBytes != null) {
                    val bmp by produceState<android.graphics.Bitmap?>(null, att.id, att.previewBytes) {
                        value = withContext(Dispatchers.IO) {
                            runCatching {
                                val opts = BitmapFactory.Options().apply { inSampleSize = 3 }
                                BitmapFactory.decodeByteArray(att.previewBytes, 0, att.previewBytes.size, opts)
                            }.getOrNull()
                        }
                    }
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(56.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(fileBg)
                            .border(1.dp, border, RoundedCornerShape(12.dp))
                            .clickable(
                                enabled = att.previewBytes != null && att.status != AttachmentUploadStatus.ERROR,
                            ) { onPreview(att) },
                    ) {
                        val b = bmp
                        if (b != null) {
                            Image(
                                bitmap = b.asImageBitmap(),
                                contentDescription = att.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.matchParentSize(),
                            )
                        } else {
                            ComposerSvgIcon(ComposerSvgGlyph.ALBUM, tint = TextGray, size = 20.dp)
                        }
                    }
                } else {
                    val isErr = att.status == AttachmentUploadStatus.ERROR
                    val isBusy = att.status == AttachmentUploadStatus.UPLOADING
                    val badgeGlyph = if (DshDeliverables.extensionOf(att.name) in setOf("kt", "java", "ts", "js", "py", "json", "md", "txt", "xml")) {
                        ComposerSvgGlyph.FILE_CODE
                    } else ComposerSvgGlyph.FILE_DOC
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (isErr) Color(0xFFEF4444).copy(alpha = 0.12f) else fileBg,
                        border = BorderStroke(1.dp, if (isErr) Color(0xFFEF4444).copy(alpha = 0.45f) else border),
                        modifier = Modifier
                            .height(56.dp)
                            .widthIn(min = 138.dp, max = 216.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .then(
                                if (isErr) Modifier.clickable { onRetry(att.id) }
                                else Modifier.clickable { onPreview(att) },
                            ),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 10.dp),
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(LinkBlue.copy(alpha = 0.14f)),
                            ) {
                                if (isBusy) {
                                    CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp, color = LinkBlue)
                                } else {
                                    ComposerSvgIcon(badgeGlyph, tint = if (isErr) Color(0xFFEF4444) else LinkBlue, size = 16.dp)
                                }
                            }
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = att.name,
                                    color = TextWhite,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = when (att.status) {
                                        AttachmentUploadStatus.UPLOADING -> "正在上传…"
                                        AttachmentUploadStatus.ERROR -> "上传失败 · 点击重试"
                                        AttachmentUploadStatus.READY -> formatFileBytes(att.sizeBytes)
                                    },
                                    color = if (isErr) Color(0xFFEF4444) else TextGray,
                                    fontSize = 10.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }

                // 移除角标
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(if (isLight) Color(0xFF1F2329) else Color(0xFF3A3F4B))
                        .clickable { onRemove(att.id) },
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "移除附件",
                        tint = Color.White,
                        modifier = Modifier.size(11.dp),
                    )
                }
            }
        }
    }
}

private fun formatFileBytes(bytes: Long): String = when {
    bytes < 1024L -> "${bytes} B"
    bytes < 1024L * 1024L -> "${bytes / 1024L} KB"
    else -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
}

@Composable
private fun StopButton(
    onCancel: () -> Unit,
    isLight: Boolean,
    modifier: Modifier = Modifier,
) {
    val bg = if (isLight) Color(0xFF1F2329) else Color(0xFFECEEF4)
    val tint = if (isLight) Color.White else Color(0xFF141519)
    ComposerIconButton(
        onClick = onCancel,
        modifier = modifier
            .size(ComposerCircleButtonSize)
            .clip(CircleShape)
            .background(bg),
    ) {
        Icon(Icons.Filled.Stop, contentDescription = "停止", tint = tint, modifier = Modifier.size(18.dp))
    }
}

/**
 * 重新设计的 `+` 功能弹出面板（全 SVG 矢量图标）：
 * - 快捷三栏：相册 / 拍照 / 添加文件
 * - 工作区权限：锚定弹窗底边严格向上展开，展示中文预设（只读访问 / 工作区内修改 / 完全权限）
 * - 切换模型快捷入口
 */
@Composable
private fun AddButton(
    modelName: String,
    permissionLabel: String,
    permissionValue: String,
    permissionOptions: List<LiveSession.PermissionOption>,
    onModelClick: () -> Unit,
    onSelectPermission: (String) -> Unit,
    onPickAlbum: () -> Unit,
    onTakePhoto: () -> Unit,
    onPickFile: () -> Unit,
    menuExpanded: Boolean,
    onMenuExpandedChange: (Boolean) -> Unit,
    isLight: Boolean,
) {
    // 参考展开样式：+ 按钮为白底圆形（细灰描边），深色细加号
    val btnBg = if (isLight) Color(0xFFFFFFFF) else Color(0xFF2A2E38)
    val btnBorder = if (isLight) Color(0xFFECEEF2) else Color(0xFF3A3F4B)
    val iconRotation by animateFloatAsState(
        targetValue = if (menuExpanded) 45f else 0f,
        animationSpec = tween(260, easing = SpringEase),
        label = "plusRotation",
    )
    var permsExpanded by remember(menuExpanded) { mutableStateOf(false) }
    val density = LocalDensity.current
    val gapPx = with(density) { 10.dp.roundToPx() }
    val bottomAnchoredProvider = remember(gapPx) {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize,
            ): IntOffset {
                val x = anchorBounds.left.coerceIn(
                    0,
                    (windowSize.width - popupContentSize.width).coerceAtLeast(0),
                )
                val y = (anchorBounds.top - gapPx - popupContentSize.height).coerceIn(
                    0,
                    (windowSize.height - popupContentSize.height).coerceAtLeast(0),
                )
                return IntOffset(x, y)
            }
        }
    }
    val menuBg = if (isLight) Color(0xFFFFFFFF) else Color(0xFF1E2027)
    val menuBorder = if (isLight) Color(0xFFE4E7EC) else Color.White.copy(alpha = 0.09f)
    val tileBg = if (isLight) Color(0xFFF5F7FA) else Color(0xFF282B35)
    val shadowColor = if (isLight) Color(0xFF0F172A).copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.45f)

    Box {
        // 36dp 白底圆环 + 1dp 细描边，画布尺寸就是 36dp（不再被 48dp 最小可点尺寸撑开）
        ComposerIconButton(
            onClick = { onMenuExpandedChange(!menuExpanded) },
            modifier = Modifier
                .size(ComposerCircleButtonSize)
                .clip(CircleShape)
                .background(btnBg)
                .border(1.dp, btnBorder, CircleShape),
        ) {
            Icon(
                imageVector = Icons.Filled.Add,
                contentDescription = "添加与控制",
                tint = TextWhite,
                modifier = Modifier
                    .size(20.dp)
                    .graphicsLayer { rotationZ = iconRotation },
            )
        }

        if (menuExpanded) {
            Popup(
                popupPositionProvider = bottomAnchoredProvider,
                onDismissRequest = { onMenuExpandedChange(false) },
                properties = PopupProperties(focusable = true),
            ) {
                val shape = RoundedCornerShape(20.dp)
                Surface(
                    shape = shape,
                    color = menuBg,
                    border = BorderStroke(1.dp, menuBorder),
                    modifier = Modifier
                        .width(276.dp)
                        .shadow(elevation = if (isLight) 12.dp else 18.dp, shape = shape, ambientColor = shadowColor, spotColor = shadowColor),
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        // 1. 媒体与文件三宫格（SVG 图标）
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            AddMenuQuickTile(
                                label = "相册",
                                glyph = ComposerSvgGlyph.ALBUM,
                                accent = Color(0xFF3B82F6),
                                tileBg = tileBg,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    onMenuExpandedChange(false)
                                    onPickAlbum()
                                },
                            )
                            AddMenuQuickTile(
                                label = "拍照",
                                glyph = ComposerSvgGlyph.CAMERA,
                                accent = Color(0xFF10B981),
                                tileBg = tileBg,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    onMenuExpandedChange(false)
                                    onTakePhoto()
                                },
                            )
                            AddMenuQuickTile(
                                label = "添加文件",
                                glyph = ComposerSvgGlyph.FILE_CLIP,
                                accent = Color(0xFFF59E0B),
                                tileBg = tileBg,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    onMenuExpandedChange(false)
                                    onPickFile()
                                },
                            )
                        }

                        Spacer(Modifier.height(10.dp))
                        HorizontalDivider(color = menuBorder)
                        Spacer(Modifier.height(6.dp))

                        // 2. 工作区权限切换（点击展开内联预设列表）
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { permsExpanded = !permsExpanded }
                                .padding(horizontal = 8.dp, vertical = 9.dp),
                        ) {
                            ComposerSvgIcon(ComposerSvgGlyph.PERMISSION, tint = LinkBlue, size = 18.dp)
                            Spacer(Modifier.width(10.dp))
                            Text("工作区权限", color = TextWhite, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = LinkBlue.copy(alpha = 0.14f),
                            ) {
                                Text(
                                    text = permissionLabel,
                                    color = LinkBlue,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                )
                            }
                            Spacer(Modifier.width(4.dp))
                            Icon(
                                imageVector = if (permsExpanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                                contentDescription = null,
                                tint = TextGray,
                                modifier = Modifier.size(16.dp),
                            )
                        }

                        AnimatedVisibility(
                            visible = permsExpanded,
                            enter = expandVertically(
                                expandFrom = Alignment.Bottom,
                                animationSpec = tween(200, easing = SpringEase),
                            ) + fadeIn(tween(150)),
                            exit = shrinkVertically(
                                shrinkTowards = Alignment.Bottom,
                                animationSpec = tween(180),
                            ) + fadeOut(tween(120)),
                        ) {
                            val presets = LiveSession.localizePermissionOptions(permissionOptions)
                            Column(
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 6.dp, end = 6.dp, top = 2.dp, bottom = 6.dp),
                            ) {
                                presets.forEach { opt ->
                                    val selected = permissionValue == opt.value
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(if (selected) LinkBlue.copy(alpha = 0.12f) else tileBg)
                                            .clickable {
                                                onSelectPermission(opt.value)
                                                onMenuExpandedChange(false)
                                            }
                                            .padding(horizontal = 10.dp, vertical = 7.dp),
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                text = opt.name.ifBlank { opt.value },
                                                color = if (selected) LinkBlue else TextWhite,
                                                fontSize = 13.sp,
                                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                            )
                                            if (opt.description.isNotBlank()) {
                                                Text(
                                                    text = opt.description,
                                                    color = TextGray,
                                                    fontSize = 11.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                        if (selected) {
                                            Icon(Icons.Filled.Check, contentDescription = null, tint = LinkBlue, modifier = Modifier.size(16.dp))
                                        }
                                    }
                                }
                            }
                        }

                        // 3. 切换模型快捷入口
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    onMenuExpandedChange(false)
                                    onModelClick()
                                }
                                .padding(horizontal = 8.dp, vertical = 9.dp),
                        ) {
                            ComposerSvgIcon(ComposerSvgGlyph.MODEL, tint = Color(0xFFA855F7), size = 18.dp)
                            Spacer(Modifier.width(10.dp))
                            Text("切换模型", color = TextWhite, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = modelName,
                                color = TextGray,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AddMenuQuickTile(
    label: String,
    glyph: ComposerSvgGlyph,
    accent: Color,
    tileBg: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(tileBg)
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(accent.copy(alpha = 0.14f)),
        ) {
            ComposerSvgIcon(glyph, tint = accent, size = 18.dp)
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = label,
            color = TextWhite,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

private fun formatQueuedItemSummary(item: LiveSession.QueuedMessageItem): String = buildString {
    if (item.text.isNotBlank()) append(item.text)
    if (item.imageCount > 0) {
        if (isNotEmpty()) append(" ")
        append("[图片×${item.imageCount}]")
    }
    if (item.fileCount > 0) {
        if (isNotEmpty()) append(" ")
        append("[文件×${item.fileCount}]")
    }
    if (isBlank()) append("（空白续写）")
}

private fun queueBadgeMeta(placement: String): Pair<String, Color> = when (placement) {
    "steering" -> "插话中" to LinkBlue
    "sending" -> "发送中" to TextGray
    else -> "排队中" to Color(0xFFF59E0B)
}

/**
 * 待发送消息队列条（对齐 DSH `QueueDock`）：
 * 默认以紧凑堆叠卡片展示（多条时呈多层卡片叠放效果），点击即可展开逐条编辑、立即插话或移除。
 */
@Composable
private fun PendingQueueDock(
    items: List<LiveSession.QueuedMessageItem>,
    isRunning: Boolean,
    isLight: Boolean,
    onSteerItem: (String) -> Unit,
    onEditItem: (LiveSession.QueuedMessageItem) -> Unit,
    onRemoveItem: (String) -> Unit,
    onSteerAll: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    LaunchedEffect(items.isEmpty()) {
        if (items.isEmpty()) expanded = false
    }
    val cardBorder = if (isLight) Color.Black.copy(alpha = 0.08f) else BorderLight
    val rowBg = if (isLight) Color(0xFFF5F7FA) else ChipBg
    val backLayerBg1 = if (isLight) Color(0xFFF0F3F9) else SurfaceWhite.copy(alpha = 0.86f)
    val backLayerBg2 = if (isLight) Color(0xFFE7ECF5) else SurfaceWhite.copy(alpha = 0.72f)
    val queuedCount = items.count { it.placement == "queued" }
    val frontItem = items.firstOrNull() ?: return

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (!expanded) {
            if (items.size >= 3) {
                Surface(
                    shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp),
                    color = backLayerBg2,
                    border = BorderStroke(1.dp, cardBorder.copy(alpha = 0.7f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp)
                        .height(6.dp),
                ) {}
            }
            if (items.size >= 2) {
                Surface(
                    shape = RoundedCornerShape(topStart = 15.dp, topEnd = 15.dp),
                    color = backLayerBg1,
                    border = BorderStroke(1.dp, cardBorder.copy(alpha = 0.85f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 9.dp)
                        .height(6.dp),
                ) {}
            }
            val (badgeLabel, badgeColor) = queueBadgeMeta(frontItem.placement)
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = SurfaceWhite,
                border = BorderStroke(1.dp, cardBorder),
                shadowElevation = if (isLight) 2.dp else 0.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .clickable { expanded = true },
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = badgeColor.copy(alpha = 0.16f),
                    ) {
                        Text(
                            text = badgeLabel,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = badgeColor,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = formatQueuedItemSummary(frontItem),
                        fontSize = 13.sp,
                        color = TextWhite,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    if (items.size > 1) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = LinkBlue.copy(alpha = 0.14f),
                        ) {
                            Text(
                                text = "共 ${items.size} 条",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = LinkBlue,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            )
                        }
                        Spacer(Modifier.width(4.dp))
                    }
                    Icon(
                        imageVector = Icons.Filled.KeyboardArrowUp,
                        contentDescription = "展开队列",
                        tint = TextGray,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        } else {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = SurfaceWhite,
                border = BorderStroke(1.dp, cardBorder),
                shadowElevation = if (isLight) 2.dp else 0.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { expanded = false }
                            .padding(vertical = 2.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Queue,
                            contentDescription = null,
                            tint = LinkBlue,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "待发送队列 · ${items.size} 条",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = TextWhite,
                            modifier = Modifier.weight(1f),
                        )
                        if (isRunning && queuedCount > 0) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = LinkBlue.copy(alpha = 0.14f),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(onClick = onSteerAll),
                            ) {
                                Text(
                                    text = "全部插话",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = LinkBlue,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                        }
                        Icon(
                            imageVector = Icons.Filled.KeyboardArrowDown,
                            contentDescription = "收起队列",
                            tint = TextGray,
                            modifier = Modifier.size(18.dp),
                        )
                    }

                    items.forEach { item ->
                        val (badgeLabel, badgeColor) = queueBadgeMeta(item.placement)
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = rowBg,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(start = 9.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = badgeColor.copy(alpha = 0.16f),
                                ) {
                                    Text(
                                        text = badgeLabel,
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = badgeColor,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    )
                                }
                                Spacer(Modifier.width(7.dp))
                                Text(
                                    text = formatQueuedItemSummary(item),
                                    fontSize = 12.5.sp,
                                    color = TextWhite,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (item.placement == "queued") {
                                    if (item.editable) {
                                        IconButton(
                                            onClick = { onEditItem(item) },
                                            modifier = Modifier.size(28.dp),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Edit,
                                                contentDescription = "编辑",
                                                tint = TextGray,
                                                modifier = Modifier.size(14.dp),
                                            )
                                        }
                                    }
                                    if (isRunning) {
                                        IconButton(
                                            onClick = { onSteerItem(item.id) },
                                            modifier = Modifier.size(28.dp),
                                        ) {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Filled.Send,
                                                contentDescription = "立即插话",
                                                tint = LinkBlue,
                                                modifier = Modifier.size(14.dp),
                                            )
                                        }
                                    }
                                    IconButton(
                                        onClick = { onRemoveItem(item.id) },
                                        modifier = Modifier.size(28.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Close,
                                            contentDescription = "移除",
                                            tint = Color(0xFFEF4444),
                                            modifier = Modifier.size(14.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 正在执行的外部子进程监控条（输入框上方极简超窄单行）：
 * - 严格只展示由 Agent 通过 DSH Task Runner / 终端工具拉起的外部耗时子进程；
 * - 单条进程：仅一行极简条（`[Terminal] [命令] [中断]`）；
 * - 多条进程：默认折叠为一行（`[Terminal] [N tasks running · 首条命令] [▲]`），点击展开逐行独立中断。
 */
@Composable
private fun RunningCommandsDock(
    commands: List<LiveSession.RunningCommandItem>,
    isLight: Boolean,
    onInterrupt: (LiveSession.RunningCommandItem) -> Unit,
) {
    if (commands.isEmpty()) return
    var expanded by remember { mutableStateOf(false) }
    LaunchedEffect(commands.size) {
        if (commands.size <= 1) expanded = false
    }

    val bg = if (isLight) Color(0xFFFDFEFE) else Color(0xFF151923)
    val border = if (isLight) Color(0xFFE2E8F0) else Color(0xFF283244)
    val primaryText = if (isLight) Color(0xFF1F2937) else Color(0xFFE5E7EB)
    val mutedText = if (isLight) Color(0xFF6B7280) else Color(0xFF9CA3AF)
    val dividerColor = if (isLight) Color(0xFFEFF2F7) else Color(0xFF222A3A)

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = bg,
        border = BorderStroke(0.5.dp, border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        if (commands.size == 1) {
            val cmd = commands.first()
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 5.5.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Terminal,
                    contentDescription = null,
                    tint = mutedText,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = cmd.label,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    color = primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                InterruptCommandPill(
                    stopping = cmd.stopping,
                    isLight = isLight,
                    onClick = { onInterrupt(cmd) },
                )
            }
        } else {
            val front = commands.first()
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { expanded = !expanded }
                        .padding(horizontal = 10.dp, vertical = 5.5.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Terminal,
                        contentDescription = null,
                        tint = mutedText,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = "${commands.size} tasks running · ${front.label}",
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        color = primaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        imageVector = if (expanded) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowUp,
                        contentDescription = if (expanded) "收起" else "展开",
                        tint = mutedText,
                        modifier = Modifier.size(16.dp),
                    )
                }

                AnimatedVisibility(
                    visible = expanded,
                    enter = expandVertically(tween(160, easing = SpringEase)) + fadeIn(tween(140)),
                    exit = shrinkVertically(tween(140, easing = SpringEase)) + fadeOut(tween(120)),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 144.dp),
                    ) {
                        HorizontalDivider(thickness = 0.5.dp, color = dividerColor)
                        commands.forEachIndexed { idx, cmd ->
                            if (idx > 0) {
                                HorizontalDivider(thickness = 0.5.dp, color = dividerColor)
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 5.5.dp),
                            ) {
                                Text(
                                    text = cmd.label,
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = primaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                InterruptCommandPill(
                                    stopping = cmd.stopping,
                                    isLight = isLight,
                                    onClick = { onInterrupt(cmd) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InterruptCommandPill(
    stopping: Boolean,
    isLight: Boolean,
    onClick: () -> Unit,
) {
    val bg = if (stopping) {
        if (isLight) Color(0xFFF3F4F6) else Color(0xFF272B36)
    } else {
        if (isLight) Color(0xFFFEE2E2) else Color(0xFF3A1D20)
    }
    val fg = if (stopping) {
        if (isLight) Color(0xFF9CA3AF) else Color(0xFF6B7280)
    } else {
        if (isLight) Color(0xFFDC2626) else Color(0xFFF87171)
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .clickable(enabled = !stopping, onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 2.5.dp),
    ) {
        Icon(
            imageVector = Icons.Filled.Stop,
            contentDescription = null,
            tint = fg,
            modifier = Modifier.size(11.dp),
        )
        Text(
            text = if (stopping) "中断中" else "中断",
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = fg,
            maxLines = 1,
        )
    }
}

/**
 * 任务计划折叠卡片（输入框上方）：
 * 默认紧凑单行展示进度，点击可展开/收起全部计划项，已完成项打绿色对号。
 */
@Composable
private fun TodoDockCard(
    todos: List<DshCards.Todo>,
    isLight: Boolean,
) {
    if (todos.isEmpty()) return
    var expanded by remember { mutableStateOf(false) }

    val doneCount = remember(todos) { todos.count { it.status == "completed" } }
    val activeTodo = remember(todos) {
        todos.firstOrNull { it.status == "in_progress" }
            ?: todos.firstOrNull { it.status != "completed" }
    }

    val bg = if (isLight) Color(0xFFFDFEFE) else Color(0xFF151923)
    val border = if (isLight) Color(0xFFE2E8F0) else Color(0xFF283244)
    val primaryText = if (isLight) Color(0xFF1F2937) else Color(0xFFE5E7EB)
    val mutedText = if (isLight) Color(0xFF6B7280) else Color(0xFF9CA3AF)
    val dividerColor = if (isLight) Color(0xFFEFF2F7) else Color(0xFF222A3A)
    val doneGreen = Color(0xFF16A34A)
    val activeBlue = Color(0xFF3B82F6)

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = bg,
        border = BorderStroke(0.5.dp, border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Checklist,
                    contentDescription = null,
                    tint = if (doneCount == todos.size) doneGreen else activeBlue,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = "任务计划 ($doneCount/${todos.size})",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = primaryText,
                    maxLines = 1,
                )
                if (!expanded && activeTodo != null) {
                    Text(
                        text = activeTodo.content,
                        fontSize = 12.sp,
                        color = mutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
                Icon(
                    imageVector = if (expanded) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowUp,
                    contentDescription = if (expanded) "收起" else "展开",
                    tint = mutedText,
                    modifier = Modifier.size(16.dp),
                )
            }

            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(tween(180, easing = SpringEase)) + fadeIn(tween(150)),
                exit = shrinkVertically(tween(150, easing = SpringEase)) + fadeOut(tween(120)),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    HorizontalDivider(thickness = 0.5.dp, color = dividerColor)
                    // 展开后的任务列表必须自己可滚动：高度被 heightIn 限制后，
                    // 纯 Column 只会裁掉超出部分且手势无法滚动（表现为“任务列表滑不动”）。
                    val listScrollState = rememberScrollState()
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 180.dp)
                            .verticalScroll(listScrollState)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        todos.forEach { todo ->
                            val isDone = todo.status == "completed"
                            val isInProgress = todo.status == "in_progress"
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                when {
                                    isDone -> Icon(
                                        imageVector = Icons.Filled.CheckCircle,
                                        contentDescription = "已完成",
                                        tint = doneGreen,
                                        modifier = Modifier.size(15.dp),
                                    )
                                    isInProgress -> CircularProgressIndicator(
                                        strokeWidth = 1.6.dp,
                                        color = activeBlue,
                                        modifier = Modifier.size(13.dp),
                                    )
                                    else -> Icon(
                                        imageVector = Icons.Filled.RadioButtonUnchecked,
                                        contentDescription = "待办",
                                        tint = mutedText,
                                        modifier = Modifier.size(15.dp),
                                    )
                                }
                                Text(
                                    text = todo.content,
                                    fontSize = 12.5.sp,
                                    color = if (isDone) mutedText else primaryText,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
