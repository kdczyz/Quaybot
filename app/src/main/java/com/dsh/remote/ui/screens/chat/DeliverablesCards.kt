package com.dsh.remote.ui.screens.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dsh.remote.gateway.DshDeliverables
import com.dsh.remote.ui.md.MarkdownBody

private const val COLLAPSED_DELIVERABLES_COUNT = 4

private data class FileBadgeTheme(
    val glyph: ComposerSvgGlyph,
    val tint: Color,
)

private fun fileBadgeTheme(path: String): FileBadgeTheme {
    return when (DshDeliverables.extensionOf(path)) {
        "kt", "kts", "java", "ts", "tsx", "js", "jsx", "py", "rs", "go", "c", "cpp", "h", "sh", "sql", "json", "yaml", "yml", "xml", "html", "css" ->
            FileBadgeTheme(ComposerSvgGlyph.FILE_CODE, Color(0xFF3B82F6))
        "png", "jpg", "jpeg", "webp", "gif", "svg" ->
            FileBadgeTheme(ComposerSvgGlyph.ALBUM, Color(0xFF10B981))
        "pdf", "doc", "docx", "ppt", "pptx", "xls", "xlsx", "csv" ->
            FileBadgeTheme(ComposerSvgGlyph.FILE_DOC, Color(0xFFF59E0B))
        else ->
            FileBadgeTheme(ComposerSvgGlyph.FILE_DOC, Color(0xFF6366F1))
    }
}

/**
 * AI 回复收尾后的官方交付产物与本轮改动区（1:1 对齐 `@deepseek-ai/dsh-client-ui-deliverables` `Deliverables`）：
 * - 上方：本轮已编辑文件汇总卡（`workspace/changes` + `/api/changes.summary`，单文件或折叠多文件列表 + 增删行数）
 * - 下方：最终产物交付卡片（`deliverables/presented`，超过 4 个自动折叠为「全部 N 个文件」）
 */
@Composable
internal fun TurnDeliverablesTail(
    deliverables: DshDeliverables.TurnDeliverables,
    changesSummary: DshDeliverables.ChangesSummary?,
    hostDesktop: DshDeliverables.HostDesktopInfo?,
    light: Boolean,
    onOpenDiff: (seq: Int, fileIndex: Int, file: DshDeliverables.ChangedFile) -> Unit,
    onPreviewPresented: (file: DshDeliverables.PresentedFile) -> Unit,
    onOpenPresentedOnHost: (file: DshDeliverables.PresentedFile) -> Unit,
) {
    val hasChanges = changesSummary != null && changesSummary.files.isNotEmpty()
    val presented = deliverables.presentedFiles
    if (!hasChanges && presented.isEmpty()) return

    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = 6.dp),
    ) {
        if (changesSummary != null && changesSummary.files.isNotEmpty()) {
            ChangedFilesCard(
                summary = changesSummary,
                light = light,
                onOpenFile = { idx, file -> onOpenDiff(changesSummary.seq, idx, file) },
            )
        }
        if (presented.isNotEmpty()) {
            PresentedFilesList(
                files = presented,
                hostDesktop = hostDesktop,
                light = light,
                onPreview = onPreviewPresented,
                onOpenOnHost = onOpenPresentedOnHost,
            )
        }
    }
}

@Composable
private fun ChangedFilesCard(
    summary: DshDeliverables.ChangesSummary,
    light: Boolean,
    onOpenFile: (Int, DshDeliverables.ChangedFile) -> Unit,
) {
    var expanded by remember(summary.seq) { mutableStateOf(false) }
    val cardBg = if (light) Color(0xFFF7F8FA) else Color(0xFF1D1F26)
    val headerBg = if (light) Color(0xFFFFFFFF) else Color(0xFF23262F)
    val tileBg = if (light) Color(0xFFF2F4F7) else Color(0xFF2B2F3B)
    val border = if (light) Color(0xFFE3E6ED) else Color(0xFF323644)
    val ink = if (light) Color(0xFF1F2329) else Color(0xFFECEEF4)
    val muted = if (light) Color(0xFF6B7280) else Color(0xFF9CA3AF)
    val addedColor = if (light) Color(0xFF16A34A) else Color(0xFF34D399)
    val deletedColor = if (light) Color(0xFFDC2626) else Color(0xFFF87171)

    val single = if (summary.total == 1) summary.files.firstOrNull() else null
    val foldable = summary.files.size > COLLAPSED_DELIVERABLES_COUNT
    val visibleFiles = if (foldable && !expanded) summary.files.take(COLLAPSED_DELIVERABLES_COUNT) else summary.files

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = cardBg,
        border = BorderStroke(1.dp, border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(headerBg)
                    .clickable { onOpenFile(0, summary.files.first()) }
                    .padding(horizontal = 10.dp, vertical = 10.dp),
            ) {
                val badge = if (single != null) fileBadgeTheme(single.path) else FileBadgeTheme(ComposerSvgGlyph.FILE_CODE, LinkBlue)
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(tileBg)
                        .clip(RoundedCornerShape(10.dp)),
                ) {
                    ComposerSvgIcon(badge.glyph, tint = badge.tint, size = 20.dp)
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = if (single != null) "已编辑 ${DshDeliverables.basename(single.path)}" else "已编辑 ${summary.total} 个文件",
                        color = ink,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        when {
                            single?.binary == true -> Text("二进制", color = muted, fontSize = 11.sp)
                            single?.oversized == true -> Text("过大", color = muted, fontSize = 11.sp)
                            else -> {
                                Text("+${summary.added}", color = addedColor, fontSize = 11.5.sp, fontFamily = FontFamily.Monospace)
                                Text("-${summary.deleted}", color = deletedColor, fontSize = 11.5.sp, fontFamily = FontFamily.Monospace)
                            }
                        }
                        Text("点击预览改动", color = muted, fontSize = 11.sp)
                    }
                }
            }

            if (single == null) {
                HorizontalDivider(color = border)
                visibleFiles.forEachIndexed { idx, f ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenFile(idx, f) }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = f.display,
                            color = muted,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        when {
                            f.binary -> Text("二进制", color = muted, fontSize = 11.sp)
                            f.oversized -> Text("过大", color = muted, fontSize = 11.sp)
                            else -> {
                                Text("+${f.added}", color = addedColor, fontSize = 11.5.sp, fontFamily = FontFamily.Monospace)
                                Spacer(Modifier.width(6.dp))
                                Text("-${f.deleted}", color = deletedColor, fontSize = 11.5.sp, fontFamily = FontFamily.Monospace)
                            }
                        }
                    }
                }
                if (foldable) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { expanded = !expanded }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = if (expanded) "收起" else "全部 ${summary.files.size} 个文件",
                            color = muted,
                            fontSize = 12.sp,
                        )
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                            contentDescription = null,
                            tint = muted,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PresentedFilesList(
    files: List<DshDeliverables.PresentedFile>,
    hostDesktop: DshDeliverables.HostDesktopInfo?,
    light: Boolean,
    onPreview: (DshDeliverables.PresentedFile) -> Unit,
    onOpenOnHost: (DshDeliverables.PresentedFile) -> Unit,
) {
    var expanded by remember(files) { mutableStateOf(false) }
    val foldable = files.size > COLLAPSED_DELIVERABLES_COUNT
    val visible = if (foldable && !expanded) files.take(COLLAPSED_DELIVERABLES_COUNT) else files

    val cardBg = if (light) Color(0xFFFFFFFF) else Color(0xFF1F222B)
    val tileBg = if (light) Color(0xFFF2F4F7) else Color(0xFF2B2F3B)
    val border = if (light) Color(0xFFE3E6ED) else Color(0xFF323644)
    val ink = if (light) Color(0xFF1F2329) else Color(0xFFECEEF4)
    val muted = if (light) Color(0xFF6B7280) else Color(0xFF9CA3AF)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        visible.forEach { file ->
            val badge = fileBadgeTheme(file.path)
            val ext = DshDeliverables.extensionOf(file.path).uppercase().ifBlank { "文件" }
            val subtitle = file.description.ifBlank { ext }
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = cardBg,
                border = BorderStroke(1.dp, border),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { onPreview(file) },
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(tileBg),
                    ) {
                        ComposerSvgIcon(badge.glyph, tint = badge.tint, size = 20.dp)
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = file.fileName,
                            color = ink,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = subtitle,
                            color = muted,
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    if (hostDesktop?.available == true) {
                        Surface(
                            shape = RoundedCornerShape(9.dp),
                            color = LinkBlue.copy(alpha = 0.12f),
                            modifier = Modifier
                                .clip(RoundedCornerShape(9.dp))
                                .clickable { onOpenOnHost(file) },
                        ) {
                            Text(
                                text = "在主机打开",
                                color = LinkBlue,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                            )
                        }
                    } else {
                        Text(
                            text = "预览",
                            color = LinkBlue,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                }
            }
        }
        if (foldable) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 12.dp, vertical = 4.dp),
            ) {
                Text(
                    text = if (expanded) "收起" else "全部 ${files.size} 个文件",
                    color = muted,
                    fontSize = 12.sp,
                )
                Spacer(Modifier.width(4.dp))
                Icon(
                    imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    contentDescription = null,
                    tint = muted,
                    modifier = Modifier.size(15.dp),
                )
            }
        }
    }
}

/** 最终产物预览底部抽屉：调用 `workspaceFiles/read` 展示全文/Markdown，并支持在宿主机桌面打开或复制路径。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DeliverablePreviewSheet(
    file: DshDeliverables.PresentedFile,
    hostAvailable: Boolean,
    loadContent: suspend (String) -> Result<String>,
    onOpenOnHost: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var loading by remember(file.path) { mutableStateOf(true) }
    var text by remember(file.path) { mutableStateOf<String?>(null) }
    var error by remember(file.path) { mutableStateOf<String?>(null) }
    val clipboard = LocalClipboardManager.current
    var copiedPath by remember(file.path) { mutableStateOf(false) }

    LaunchedEffect(file.path) {
        loading = true
        error = null
        loadContent(file.path)
            .onSuccess { text = it }
            .onFailure { error = it.message ?: "无法读取文件预览" }
        loading = false
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = BgBlack,
        contentColor = TextWhite,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                val badge = fileBadgeTheme(file.path)
                ComposerSvgIcon(badge.glyph, tint = badge.tint, size = 20.dp)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(file.fileName, color = TextWhite, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(file.path, color = TextGray, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                TextButton(onClick = { clipboard.setText(AnnotatedString(file.path)); copiedPath = true }) {
                    Text(if (copiedPath) "已复制路径" else "复制路径", color = LinkBlue, fontSize = 12.5.sp)
                }
                if (hostAvailable) {
                    TextButton(onClick = onOpenOnHost) {
                        Text("主机打开", color = LinkBlue, fontSize = 12.5.sp)
                    }
                }
            }
            HorizontalDivider(color = BorderLight, modifier = Modifier.padding(vertical = 8.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 180.dp, max = 460.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                when {
                    loading -> Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier.fillMaxWidth().padding(32.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = LinkBlue)
                        Spacer(Modifier.width(10.dp))
                        Text("正在加载文件内容…", color = TextGray, fontSize = 13.sp)
                    }
                    error != null -> Text(
                        text = "未能在线预览（${error}）。可通过上方按钮在宿主机打开查看。",
                        color = TextGray,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(vertical = 16.dp),
                    )
                    text != null -> SelectionContainer {
                        val ext = DshDeliverables.extensionOf(file.path)
                        if (ext == "md" || ext == "markdown") {
                            MarkdownBody(text.orEmpty(), streaming = false)
                        } else {
                            Text(
                                text = text.orEmpty(),
                                color = TextWhite,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.5.sp,
                                lineHeight = 19.sp,
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

/** 改动文件 Diff 审查抽屉：调用 `/api/changes.diff` 渲染增删对比行。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChangesDiffPreviewSheet(
    file: DshDeliverables.ChangedFile,
    seq: Int,
    index: Int,
    loadDiff: suspend (Int, Int) -> DshDeliverables.ChangesDiff?,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var loading by remember(seq, index) { mutableStateOf(true) }
    var diff by remember(seq, index) { mutableStateOf<DshDeliverables.ChangesDiff?>(null) }
    val light = DshTheme.isLight
    val addedBg = if (light) Color(0xFFDCFCE7) else Color(0xFF14532D).copy(alpha = 0.45f)
    val deletedBg = if (light) Color(0xFFFEE2E2) else Color(0xFF7F1D1D).copy(alpha = 0.45f)
    val addedFg = if (light) Color(0xFF166534) else Color(0xFF86EFAC)
    val deletedFg = if (light) Color(0xFF991B1B) else Color(0xFFFCA5A5)

    LaunchedEffect(seq, index) {
        loading = true
        diff = loadDiff(seq, index)
        loading = false
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = BgBlack,
        contentColor = TextWhite,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 6.dp),
        ) {
            Text(file.display, color = TextWhite, fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("+${file.added}  -${file.deleted}", color = TextGray, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
            HorizontalDivider(color = BorderLight, modifier = Modifier.padding(vertical = 8.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 180.dp, max = 460.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                val cur = diff
                when {
                    loading -> Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier.fillMaxWidth().padding(32.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = LinkBlue)
                        Spacer(Modifier.width(10.dp))
                        Text("正在读取改动对比…", color = TextGray, fontSize = 13.sp)
                    }
                    cur == null -> Text("这轮改动的内容已不可用", color = TextGray, fontSize = 13.sp, modifier = Modifier.padding(vertical = 16.dp))
                    cur.kind == "binary" -> Text("二进制文件，无法显示逐行对比", color = TextGray, fontSize = 13.sp, modifier = Modifier.padding(vertical = 16.dp))
                    cur.kind == "oversized" -> Text("文件过大，无法显示逐行对比", color = TextGray, fontSize = 13.sp, modifier = Modifier.padding(vertical = 16.dp))
                    else -> SelectionContainer {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                        ) {
                            cur.hunks.forEach { h ->
                                Text(
                                    text = "@@ -${h.oldStart},${h.oldLines} +${h.newStart},${h.newLines} @@",
                                    color = LinkBlue,
                                    fontSize = 11.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.padding(vertical = 4.dp),
                                )
                                h.lines.forEach { ln ->
                                    val (bg, fg) = when {
                                        ln.startsWith("+") -> addedBg to addedFg
                                        ln.startsWith("-") -> deletedBg to deletedFg
                                        else -> Color.Transparent to TextWhite
                                    }
                                    Text(
                                        text = ln,
                                        color = fg,
                                        fontSize = 12.sp,
                                        lineHeight = 18.sp,
                                        fontFamily = FontFamily.Monospace,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(bg)
                                            .padding(horizontal = 6.dp, vertical = 1.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}
