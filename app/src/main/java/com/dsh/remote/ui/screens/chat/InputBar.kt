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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.dsh.remote.gateway.DshDeliverables
import com.dsh.remote.gateway.LiveSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 物理弹簧缓动曲线：起手迅捷、落点无回弹过冲（对齐 `ai.html` `--spring-ease`）。 */
private val SpringEase = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
private const val SpringDurationMs = 260

/**
 * 悬浮底部变形输入栏（单容器 + 四角锚点定位 + `/` 指令面板 + 附件预览条 + `+` SVG 多功能面板）。
 */
@Composable
internal fun ReplicaInputBar(
    input: String,
    onInputChange: (String) -> Unit,
    onSend: (String) -> Unit,
    onCancel: () -> Unit = {},
    isRunning: Boolean = false,
    modelName: String = "选择模型",
    permissionLabel: String = "权限",
    permissionValue: String = "",
    permissionOptions: List<LiveSession.PermissionOption> = emptyList(),
    pendingAttachments: List<PendingComposerAttachment> = emptyList(),
    slashCommands: List<LiveSession.SlashCommandOption> = emptyList(),
    onModelClick: () -> Unit = {},
    onPermissionClick: () -> Unit = {},
    onSelectPermission: (String) -> Unit = {},
    onPickAlbum: () -> Unit = {},
    onTakePhoto: () -> Unit = {},
    onPickFile: () -> Unit = {},
    onRemoveAttachment: (String) -> Unit = {},
    onRetryAttachment: (String) -> Unit = {},
    onExecuteSlashCommand: (String) -> Unit = {},
    onOpenFeedback: () -> Unit = {},
    ignoreIme: Boolean = false,
    onCardHeightChanged: (Int) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var isFocused by remember { mutableStateOf(false) }
    var addMenuExpanded by remember { mutableStateOf(false) }
    var tfv by remember { mutableStateOf(TextFieldValue(input, TextRange(input.length))) }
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
    val slashEntries = remember(slashTrigger, slashCommands) {
        if (slashTrigger == null) emptyList()
        else buildSlashMenuEntries(slashCommands, slashTrigger.query, slashTrigger.isLeading)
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
            canSend && isLight -> Color(0xFF1F2329)
            canSend && !isLight -> Color(0xFFECEEF4)
            isLight -> Color(0xFFD9DCE2)
            else -> Color(0xFF2C303A)
        },
        animationSpec = colorSpec,
        label = "sendBg",
    )
    val sendIconColor = when {
        canSend && isLight -> Color.White
        canSend && !isLight -> Color(0xFF141519)
        isLight -> Color(0xFF6B7280)
        else -> Color(0xFF6E7685)
    }

    val cardShape = remember { RoundedCornerShape(25.dp) }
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
                when (item.name) {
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

        // 主输入卡片（测量高度仅含此卡片，保证斜杠弹层出现时不抖动消息列表底边距）
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .onSizeChanged { onCardHeightChanged(it.height) }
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
                                min = if (expanded) 52.dp else 32.dp,
                                max = if (expanded) 112.dp else 32.dp,
                            )
                            .onFocusChanged { isFocused = it.isFocused }
                            .padding(vertical = 5.dp),
                        singleLine = !expanded,
                        maxLines = if (expanded) 5 else 1,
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
                                        text = if (hasAttachments) "补充说明，或直接发送…" else "发消息…（输入 / 使用指令）",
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

                // 2. 左下角锚点：+ 按钮 + 模型选择胶囊
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 8.dp, bottom = 8.dp, end = 104.dp)
                        .graphicsLayer {
                            translationX = 4.dp.toPx() * expandProgress
                            translationY = (-2).dp.toPx() * expandProgress
                        },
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

                    Surface(
                        shape = RoundedCornerShape(17.dp),
                        color = pillBg,
                        border = BorderStroke(1.dp, pillBorder),
                        modifier = Modifier
                            .height(34.dp)
                            .graphicsLayer {
                                val p = expandProgress
                                alpha = p
                                val scale = 0.84f + 0.16f * p
                                scaleX = scale
                                scaleY = scale
                                translationX = (-10).dp.toPx() * (1f - p)
                                transformOrigin = TransformOrigin(0f, 0.5f)
                            }
                            .clip(RoundedCornerShape(17.dp))
                            .then(if (expanded) Modifier.clickable(onClick = onModelClick) else Modifier),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(start = 9.dp, end = 11.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.AutoAwesome,
                                contentDescription = null,
                                tint = pillIconTint,
                                modifier = Modifier.size(15.dp),
                            )
                            Text(
                                text = modelName,
                                color = pillTextColor,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                // 3. 右下角锚点 A：麦克风按钮
                if (expanded || !isRunning) {
                    IconButton(
                        onClick = {},
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 8.dp, bottom = 8.dp)
                            .size(36.dp)
                            .graphicsLayer {
                                translationX = (-50).dp.toPx() * expandProgress
                                translationY = (-2).dp.toPx() * expandProgress
                            }
                            .clip(CircleShape)
                            .drawBehind { drawCircle(micBgColorState.value) },
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Mic,
                            contentDescription = "语音",
                            tint = micIconColor,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                // 4. 右下角锚点 B：发送 ↑ / 停止按钮
                if (!expanded && isRunning) {
                    StopButton(
                        onCancel = onCancel,
                        isLight = isLight,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 8.dp, bottom = 8.dp),
                    )
                } else if (expanded && !hasText && !hasAttachments && isRunning) {
                    StopButton(
                        onCancel = onCancel,
                        isLight = isLight,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 12.dp, bottom = 10.dp),
                    )
                } else {
                    IconButton(
                        onClick = { if (canSend && expanded) onSend(input.trim()) },
                        enabled = canSend && expanded,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 12.dp, bottom = 10.dp)
                            .size(36.dp)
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

@Composable
private fun PendingAttachmentsRail(
    attachments: List<PendingComposerAttachment>,
    isLight: Boolean,
    onRemove: (String) -> Unit,
    onRetry: (String) -> Unit,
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
                            .border(1.dp, border, RoundedCornerShape(12.dp)),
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
                            .then(if (isErr) Modifier.clickable { onRetry(att.id) } else Modifier),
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
    IconButton(
        onClick = onCancel,
        modifier = modifier
            .size(36.dp)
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
    val btnBg = if (isLight) Color.White else ChipBg
    val btnBorder = if (isLight) Color(0xFFEAECEF) else Color(0xFF343844)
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
        IconButton(
            onClick = { onMenuExpandedChange(!menuExpanded) },
            modifier = Modifier
                .size(36.dp)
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
