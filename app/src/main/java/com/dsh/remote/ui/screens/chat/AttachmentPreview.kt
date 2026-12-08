package com.dsh.remote.ui.screens.chat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.dsh.remote.download.DownloadPrefsStore
import com.dsh.remote.download.LocalDownloadStore
import com.dsh.remote.gateway.MessageAttachment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 附件预览与附件卡片（图片缩略图 / 文件卡 / 全屏预览）：
 * - 输入栏待发送附件点击 → 预览（图片全屏，文件给信息卡 + 交给系统应用打开）
 * - 已发送气泡里的附件同样复用这套卡片与预览，不再用「1 张图片 / 1 个文件」一句话代替
 */

/** 预览弹层需要的最小信息；图片带字节，文件带可选的本地副本回调。 */
internal data class AttachmentPreviewPayload(
    val name: String,
    val mediaType: String,
    val bytes: Long,
    val isImage: Boolean,
    val imageBytes: ByteArray? = null,
)

internal object AttachmentBitmapCache {
    private val lru = object : android.util.LruCache<String, Bitmap>(24) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount.coerceAtLeast(1)
    }

    /** 同一份字节 + 同一目标像素只解一次（LazyColumn 滚出再滚回不重复解码）。 */
    fun decode(bytes: ByteArray, maxPx: Int): Bitmap? {
        val key = "$maxPx:${bytes.size}:${bytes.contentHashCode()}"
        lru.get(key)?.let { return it }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        val longest = maxOf(bounds.outWidth, bounds.outHeight)
        while (longest / (sample * 2) >= maxPx) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) }.getOrNull() ?: return null
        lru.put(key, bmp)
        return bmp
    }
}

/** 文件类型短标签：对齐截图里的 `DOC` 这类胶囊文字。 */
internal fun attachmentTypeLabel(name: String, mediaType: String): String {
    val ext = name.substringAfterLast('.', "").lowercase()
    return when (ext) {
        "doc", "docx", "rtf", "odt" -> "DOC"
        "xls", "xlsx", "csv" -> "XLS"
        "ppt", "pptx" -> "PPT"
        "pdf" -> "PDF"
        "md", "txt", "log" -> "文本"
        "zip", "rar", "7z", "tar", "gz" -> "压缩包"
        "png", "jpg", "jpeg", "webp", "gif", "bmp", "heic" -> "图片"
        "kt", "java", "ts", "tsx", "js", "jsx", "py", "go", "rs", "json", "xml", "yml", "yaml", "sql" -> "代码"
        else -> when (mediaType.lowercase()) {
            "application/pdf" -> "PDF"
            "application/zip" -> "压缩包"
            else -> {
                val raw = ext.take(4).uppercase()
                if (raw.isNotBlank() && raw.all { it.isLetterOrDigit() }) raw else "文件"
            }
        }
    }
}

internal fun formatAttachmentBytes(bytes: Long): String = when {
    bytes <= 0L -> ""
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> "${bytes / 1024L} KB"
    bytes < 1024L * 1024L * 1024L -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
    else -> String.format("%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
}

/** 文件卡：白底圆角 + 图标方块 + 文件名 + 「DOC · 133 KB」，点击走预览。 */
@Composable
internal fun AttachmentFileCard(
    name: String,
    mediaType: String,
    bytes: Long,
    light: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit = {},
) {
    val cardBg = if (light) Color.White.copy(alpha = 0.85f) else Color(0xFF1B1D24)
    val cardBorder = if (light) Color(0xFFD9E2F0) else Color.White.copy(alpha = 0.1f)
    val titleColor = if (light) Color(0xFF1F2329) else Color(0xFFECEEF4)
    val subColor = if (light) Color(0xFF8A93A3) else Color(0xFF8E95A5)
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = cardBg,
        border = androidx.compose.foundation.BorderStroke(1.dp, cardBorder),
        modifier = modifier
            .widthIn(max = 268.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(LinkBlue.copy(alpha = 0.14f)),
            ) {
                ComposerSvgIcon(
                    if (attachmentTypeLabel(name, mediaType) == "代码") ComposerSvgGlyph.FILE_CODE else ComposerSvgGlyph.FILE_DOC,
                    tint = LinkBlue,
                    size = 19.dp,
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = name.ifBlank { "未命名文件" },
                    color = titleColor,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val sizeText = formatAttachmentBytes(bytes)
                Text(
                    text = listOf(attachmentTypeLabel(name, mediaType), sizeText)
                        .filter { it.isNotBlank() }
                        .joinToString(" · "),
                    color = subColor,
                    fontSize = 10.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** 图片缩略图：解码本地/服务端字节，未就绪时给占位。 */
@Composable
internal fun AttachmentImageThumb(
    bytes: ByteArray?,
    name: String,
    light: Boolean,
    modifier: Modifier = Modifier,
    widthDp: Int = 148,
    ratio: Float = 1f,
    onClick: () -> Unit = {},
) {
    val placeholder = if (light) Color(0xFFE8EEF7) else Color(0xFF24272F)
    val bmp by produceState<Bitmap?>(null, bytes) {
        value = bytes?.let { withContext(Dispatchers.Default) { AttachmentBitmapCache.decode(it, 640) } }
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .width(widthDp.dp)
            .aspectRatio(ratio.coerceIn(0.6f, 1.7f))
            .clip(RoundedCornerShape(12.dp))
            .background(placeholder)
            .clickable(enabled = bytes != null, onClick = onClick),
    ) {
        val b = bmp
        if (b != null) {
            Image(
                bitmap = b.asImageBitmap(),
                contentDescription = name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            ComposerSvgIcon(ComposerSvgGlyph.ALBUM, tint = TextGray, size = 22.dp)
        }
    }
}

/**
 * 图片全屏预览（展开态）：对齐参考稿的展开样式。
 *
 * 1. 顶部两个气泡位置固定：左上角关闭气泡，右上角下载气泡（下载 + 「···」更多）；
 * 2. 中间白底圆角卡片铺图，双指缩放 / 拖动 / 双击复位，缩放和位移都裁在卡片内，
 *    所以图片怎么动都推不到顶部气泡，两个气泡的坐标恒定；
 * 3. 点幕布空白关闭；字节还没解码完时给加载指示，不留黑屏。
 */
@Composable
private fun ImagePreviewOverlay(payload: AttachmentPreviewPayload, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val bmp by produceState<Bitmap?>(null, payload.imageBytes) {
        value = payload.imageBytes?.let { withContext(Dispatchers.Default) { AttachmentBitmapCache.decode(it, 2048) } }
    }
    var scale by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var saving by remember { mutableStateOf(false) }
    var moreOpen by remember { mutableStateOf(false) }
    val insets = WindowInsets.safeDrawing.asPaddingValues()
    val topInset = insets.calculateTopPadding()

    val light = MaterialTheme.colorScheme.surface.luminance() > 0.5f
    val backdrop = if (light) Color(0xFFEFF1F4) else Color(0xFF0B0C10)
    val cardBg = if (light) Color.White else Color(0xFF15171D)
    val pillBg = if (light) Color.White else Color(0xFF20232B)
    val pillBorder = if (light) Color(0xFFE2E5EC) else Color.White.copy(alpha = 0.14f)
    val pillTint = if (light) Color(0xFF16181D) else Color(0xFFECEEF4)
    val pillShadow = if (light) 9.dp else 0.dp

    fun save(toAlbum: Boolean) {
        if (saving) return
        val bytes = payload.imageBytes
        if (bytes == null) {
            Toast.makeText(context, "图片还没准备好，稍后再试", Toast.LENGTH_SHORT).show()
            return
        }
        scope.launch {
            saving = true
            // 「保存到相册」不依赖设置里的默认开关，显式把图片落进 Pictures/DSH。
            val prefs = DownloadPrefsStore.load(context).copy(galleryForImages = toAlbum)
            val result = LocalDownloadStore.save(
                context = context,
                fileName = payload.name.ifBlank { "图片" },
                bytes = bytes,
                asPhoto = toAlbum,
                prefs = prefs,
                mimeHint = payload.mediaType,
            )
            saving = false
            result.onSuccess { saved ->
                Toast.makeText(context, "已保存到 ${saved.location}", Toast.LENGTH_SHORT).show()
            }.onFailure { err ->
                Toast.makeText(context, err.message ?: "保存失败", Toast.LENGTH_SHORT).show()
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        // 浅色幕布要深色状态栏图标，深色幕布反之，否则顶部气泡旁的系统栏会看不见。
        val dialogView = LocalView.current
        SideEffect {
            val dialogWindow = runCatching { (dialogView.parent as DialogWindowProvider).window }.getOrNull()
            if (dialogWindow != null) {
                WindowCompat.getInsetsController(dialogWindow, dialogView).apply {
                    isAppearanceLightStatusBars = light
                    isAppearanceLightNavigationBars = light
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(backdrop)
                .clickable(onClick = onDismiss),
        ) {
            // 图片卡片：尺寸贴合图片比例（小图不再一大片留白），顶部让出气泡高度。
            val b = bmp
            if (b == null) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = topInset + 74.dp),
                ) {
                    CircularProgressIndicator(color = LinkBlue, strokeWidth = 2.dp, modifier = Modifier.size(24.dp))
                }
            } else {
                BoxWithConstraints(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = 14.dp, end = 14.dp, top = topInset + 74.dp, bottom = 26.dp),
                ) {
                    val ratio = b.width.toFloat() / b.height.coerceAtLeast(1)
                    var cardW = maxWidth
                    var cardH = maxWidth / ratio
                    if (cardH > maxHeight) {
                        cardH = maxHeight
                        cardW = maxHeight * ratio
                    }
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .width(cardW)
                            .height(cardH)
                            .shadow(14.dp, RoundedCornerShape(26.dp))
                            .clip(RoundedCornerShape(26.dp))
                            .background(cardBg)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) {},
                    ) {
                        Image(
                            bitmap = b.asImageBitmap(),
                            contentDescription = payload.name,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer(
                                    scaleX = scale,
                                    scaleY = scale,
                                    translationX = pan.x,
                                    translationY = pan.y,
                                )
                                .pointerInput(payload.imageBytes) {
                                    detectTransformGestures { _, move, zoom, _ ->
                                        val next = (scale * zoom).coerceIn(1f, 4f)
                                        scale = next
                                        pan = if (next <= 1.001f) Offset.Zero else pan + move
                                    }
                                }
                                .pointerInput(payload.imageBytes) {
                                    detectTapGestures(
                                        onDoubleTap = {
                                            if (scale > 1.001f) {
                                                scale = 1f
                                                pan = Offset.Zero
                                            } else {
                                                scale = 2.2f
                                            }
                                        },
                                    )
                                },
                        )
                    }
                }
            }

            /*
             * 顶部气泡层：与图片卡片同级、不参与缩放手势，展开时坐标恒定（参考稿「位置不变」）。
             * 左：关闭；右：下载 + 更多，两条放在同一个胶囊里。
             */
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(start = 18.dp, end = 18.dp)
                    .padding(top = topInset + 8.dp),
            ) {
                PreviewPill(bg = pillBg, border = pillBorder, shadowDp = pillShadow) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(PILL_SIZE)
                            .clip(CircleShape)
                            .clickable(onClick = onDismiss),
                    ) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = "关闭预览",
                            tint = pillTint,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                PreviewPill(bg = pillBg, border = pillBorder, shadowDp = pillShadow) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(PILL_SIZE)
                            .clip(CircleShape)
                            .clickable(enabled = !saving) { save(true) },
                    ) {
                        if (saving) {
                            CircularProgressIndicator(color = pillTint, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                        } else {
                            Icon(
                                Icons.Filled.Download,
                                contentDescription = "下载图片",
                                tint = pillTint,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                    Box(Modifier.width(1.dp).height(22.dp).background(pillBorder))
                    Box {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(PILL_SIZE)
                                .clip(CircleShape)
                                .clickable { moreOpen = true },
                        ) {
                            Icon(
                                Icons.Filled.MoreHoriz,
                                contentDescription = "更多图片操作",
                                tint = pillTint,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                        DropdownMenu(expanded = moreOpen, onDismissRequest = { moreOpen = false }) {
                            DropdownMenuItem(
                                text = { Text("保存到相册") },
                                onClick = {
                                    moreOpen = false
                                    save(true)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("保存到下载目录") },
                                onClick = {
                                    moreOpen = false
                                    save(false)
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

private val PILL_SIZE = 52.dp

/** 顶部气泡外壳：白胶囊（暗色主题给深灰胶囊）+ 细描边 + 投影，内部只放可点区域。 */
@Composable
private fun PreviewPill(
    bg: Color,
    border: Color,
    shadowDp: Dp,
    content: @Composable () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .height(PILL_SIZE)
            .shadow(shadowDp, CircleShape)
            .clip(CircleShape)
            .background(bg)
            .border(0.8.dp, border, CircleShape),
    ) {
        content()
    }
}


/**
 * 附件预览弹层：图片走全屏预览，文件给信息卡（可选「用其他应用打开」，
 * 只对本地暂存的附件开放——服务端文件没有本地副本）。
 */
@Composable
internal fun AttachmentPreviewDialog(
    payload: AttachmentPreviewPayload,
    onDismiss: () -> Unit,
    onOpenExternal: (() -> Unit)? = null,
) {
    if (payload.isImage) {
        ImagePreviewOverlay(payload, onDismiss)
        return
    }
    val sheetBg = if (androidx.compose.material3.MaterialTheme.colorScheme.surface.luminance() > 0.5f) {
        Color.White
    } else {
        Color(0xFF1C1E25)
    }
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = sheetBg,
            modifier = Modifier.widthIn(max = 360.dp),
        ) {
            Column(Modifier.padding(horizontal = 18.dp, vertical = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(LinkBlue.copy(alpha = 0.14f)),
                    ) {
                        ComposerSvgIcon(ComposerSvgGlyph.FILE_DOC, tint = LinkBlue, size = 22.dp)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = payload.name.ifBlank { "未命名文件" },
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = listOf(
                                attachmentTypeLabel(payload.name, payload.mediaType),
                                formatAttachmentBytes(payload.bytes),
                            ).filter { it.isNotBlank() }.joinToString(" · "),
                            fontSize = 11.5.sp,
                            color = TextGray,
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = onDismiss) { Text("关闭", color = TextGray) }
                    if (onOpenExternal != null) {
                        TextButton(onClick = { onDismiss(); onOpenExternal() }) { Text("用其他应用打开", color = LinkBlue) }
                    }
                }
            }
        }
    }
}

private fun Color.luminance(): Float = 0.299f * red + 0.587f * green + 0.114f * blue

/** 输入栏待发送附件 → 预览载荷。 */
internal fun PendingComposerAttachment.toPreviewPayload(): AttachmentPreviewPayload = AttachmentPreviewPayload(
    name = name,
    mediaType = mediaType,
    bytes = sizeBytes,
    isImage = isImage,
    imageBytes = if (isImage) previewBytes else null,
)

/** 已发送的图片附件 → 预览载荷（字节由气泡里已取回的那份带进来）。 */
internal fun MessageAttachment.toPreviewPayload(imageBytes: ByteArray?): AttachmentPreviewPayload =
    AttachmentPreviewPayload(
        name = name.ifBlank { if (isImage) "图片" else "文件" },
        mediaType = mediaType,
        bytes = bytes,
        isImage = isImage,
        imageBytes = imageBytes,
    )