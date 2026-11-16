package com.dsh.remote.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ArrowDropUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.shape.CircleShape
import android.content.Context
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.runtime.snapshotFlow
import com.dsh.remote.gateway.LiveSession
import com.dsh.remote.ui.screens.chat.RemoteMessageList
import com.dsh.remote.ui.GatewayViewModel

/**
 * 聊天页（结构化渲染，参考主流 agent 客户端）：
 * - 用户消息（右气泡）
 * - 可折叠"过程组"：思考块（reasoning）+ 工具调用卡片（参数/输出），默认收起
 * - 最终回复：按 DSH 的 markdown 编码渲染（标题/列表/表格/代码块/引用）
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(vm: GatewayViewModel = viewModel()) {
    val session = vm.activeLive
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val softKeyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    var autoFollow by remember { mutableStateOf(true) }
    var lastStreamAt by remember { mutableStateOf(0L) }
    val ctx = androidx.compose.ui.platform.LocalContext.current

    // 待发送图片附件（相册/拍照）
    data class PendingImage(val uri: Uri, val name: String?, val bytes: ByteArray, val mime: String)
    val pending = remember { mutableStateListOf<PendingImage>() }
    var showAttachMenu by remember { mutableStateOf(false) }

    suspend fun readImage(u: Uri): PendingImage? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching {
            val mime = ctx.contentResolver.getType(u) ?: "image/jpeg"
            val raw = ctx.contentResolver.openInputStream(u)?.use { it.readBytes() } ?: ByteArray(0)
            if (raw.isEmpty()) return@withContext null
            // 压缩：长边 ≤1568、JPEG 82%，避免超大 base64 帧
            val compressed = runCatching {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(raw, 0, raw.size, opts)
                var sample = 1
                val maxSide = maxOf(opts.outWidth, opts.outHeight)
                while (maxSide / sample > 1568) sample *= 2
                val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
                val bmp = BitmapFactory.decodeByteArray(raw, 0, raw.size, decodeOpts)
                if (bmp == null) raw else {
                    val out = java.io.ByteArrayOutputStream()
                    bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, out)
                    bmp.recycle()
                    out.toByteArray()
                }
            }.getOrDefault(raw)
            val finalMime = if (compressed === raw) mime else "image/jpeg"
            PendingImage(u, null, compressed, finalMime)
        }.getOrNull()
    }

    val uiScope = rememberCoroutineScope()
    // 相册选图（可多选）
    val pickImages = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(5)) { uris ->
        if (uris.isNotEmpty()) {
            val live = vm.activeLive
            if (live != null) {
                uiScope.launch {
                    uris.forEach { u -> readImage(u)?.let { pending.add(it) } }
                }
            }
        }
    }
    // 任意文件
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { u ->
        if (u != null) uiScope.launch {
            readImage(u)?.let { pending.add(it) }
        }
    }
    // 拍照
    var cameraUri by remember { mutableStateOf<Uri?>(null) }
    val takePhoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val u = cameraUri
        if (ok && u != null) uiScope.launch {
            readImage(u)?.let { pending.add(it) }
        }
    }

    fun newCameraUri(): Uri {
        val dir = File(ctx.cacheDir, "camera").apply { mkdirs() }
        val f = File(dir, "shot_${System.currentTimeMillis()}.jpg")
        return FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", f)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(vm.activeEntryName.ifEmpty { "会话" })
                        Text(
                            session?.status?.value ?: "未连接",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = {
                        focusManager.clearFocus()
                        softKeyboard?.hide()
                        vm.leaveChat()
                    }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回")
                    }
                },
            )
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (session == null) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text("未建立会话")
                }
            } else {
                // 消息列表已抽到 ui/screens/chat/RemoteMessageList.kt，
                // ChatScreen 与复刻入口共用同一份渲染（气泡/Markdown/工具卡沿用 remote 的）。
                RemoteMessageList(
                    live = session,
                    listState = listState,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            }
            // 待发送附件预览条
            if (pending.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    pending.forEachIndexed { i, img ->
                        Box {
                            val bmp by produceState<android.graphics.Bitmap?>(null, img.uri) {
                                value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    runCatching {
                                        val o = BitmapFactory.Options().apply { inSampleSize = 3 }
                                        BitmapFactory.decodeByteArray(img.bytes, 0, img.bytes.size, o)
                                    }.getOrNull()
                                }
                            }
                            val bmpValue = bmp
                            if (bmpValue != null) {
                                Image(
                                    bitmap = bmpValue.asImageBitmap(),
                                    contentDescription = "附件",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(64.dp)
                                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp)),
                                )
                            } else {
                                Box(
                                    Modifier.size(64.dp)
                                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp)),
                                    contentAlignment = Alignment.Center,
                                ) { Text("文件", style = MaterialTheme.typography.labelSmall) }
                            }
                            IconButton(
                                onClick = { pending.removeAt(i) },
                                modifier = Modifier.align(Alignment.TopEnd).size(20.dp)
                                    .background(MaterialTheme.colorScheme.error, CircleShape),
                            ) { Icon(Icons.Default.Close, "移除", modifier = Modifier.size(12.dp), tint = MaterialTheme.colorScheme.onError) }
                        }
                    }
                }
            }
            // 输入区
            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                // + 按钮：相册 / 文件 / 拍照
                Box {
                    IconButton(onClick = { showAttachMenu = true }) {
                        Icon(Icons.Default.Add, "添加附件")
                    }
                    DropdownMenu(expanded = showAttachMenu, onDismissRequest = { showAttachMenu = false }) {
                        DropdownMenuItem(
                            text = { Text("相册") },
                            onClick = {
                                showAttachMenu = false
                                pickImages.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("文件") },
                            onClick = { showAttachMenu = false; pickFile.launch("*/*") },
                        )
                        DropdownMenuItem(
                            text = { Text("拍照") },
                            onClick = {
                                showAttachMenu = false
                                val u = newCameraUri(); cameraUri = u; takePhoto.launch(u)
                            },
                        )
                    }
                }
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("输入任务…") },
                    maxLines = 4,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        imeAction = androidx.compose.ui.text.input.ImeAction.Default,
                    ),
                )
                Spacer(Modifier.width(8.dp))
                if (input.isNotBlank() || pending.isNotEmpty()) {
                    IconButton(onClick = {
                        val text = input.trim()
                        val imgs = pending.map { LiveSession.OutImage(it.mime, it.name, it.bytes) }
                        input = ""
                        pending.clear()
                        vm.sendPrompt(text, imgs)
                    }) { Icon(Icons.Default.Send, "发送") }
                } else {
                    IconButton(onClick = { vm.cancelRun() }) { Icon(Icons.Default.Stop, "停止") }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- 渲染行模型

private sealed class Row {
    abstract val key: String
    data class User(val item: LiveSession.ChatItem) : Row() {
        override val key get() = "u${item.ts}_${item.text.hashCode()}_${item.blockId}"
    }
    data class Assistant(val item: LiveSession.ChatItem) : Row() { override val key get() = item.blockId.ifBlank { "a${item.ts}_${item.text.hashCode()}" }
    }
    data class Process(
        val tools: List<LiveSession.ChatItem>,
        val reasoning: String,
        val closed: Boolean = false,
    ) : Row() {
        // 稳定 key：同一轮的过程组不随内容变化换 key（否则展开态被重置）
        override val key get() = "p${tools.firstOrNull()?.ts ?: 0}"
    }
    data class Tool(val item: LiveSession.ChatItem) : Row() { override val key get() = "t${item.ts}_${item.toolName}" }
    data class System(val item: LiveSession.ChatItem) : Row() { override val key get() = "s${item.ts}" }
}

/** 归并：连续 tool/reasoning(流式) 收进 Process 组；assistant 文本独立成行。 */
private fun mergeRows(cur: List<Row>, item: LiveSession.ChatItem): List<Row> {
    // 高频路径：流式文本/工具更新 → 只替换最后一行（避免整表 copy）
    val last = cur.lastOrNull()
    if (item.role == "assistant" && item.streaming && last is Row.Assistant && last.item.streaming) {
        return cur.dropLast(1) + Row.Assistant(item)
    }
    if (item.role == "tool" && last is Row.Process && !last.closed) {
        val idx = last.tools.indexOfLast { it.blockId.isNotBlank() && it.blockId == item.blockId }
        val newTools = if (idx >= 0) last.tools.toMutableList().also { it[idx] = item } else last.tools + item
        return cur.dropLast(1) + Row.Process(newTools, last.reasoning, last.closed)
    }
    return mergeRowsSlow(cur, item)
}

private fun mergeRowsSlow(cur: List<Row>, item: LiveSession.ChatItem): List<Row> {
    return when {
        item.role == "user" -> cur + Row.User(item)
        item.role == "system" -> {
            // turn/end：关闭当前过程组，下一轮工具开新组
            val list = cur.toMutableList()
            val last = list.lastOrNull()
            if (last is Row.Process && !last.closed) list[list.lastIndex] = last.copy(closed = true)
            list.add(Row.System(item)); list
        }
        item.role == "tool" -> {
            // 按 blockId(=callId) 精确配对；否则追加到"最后一个"过程组（跨 turn 时不合并）
            val last = cur.lastOrNull()
            if (last is Row.Process && !last.closed) {
                val newTools = last.tools.toMutableList()
                val idx = newTools.indexOfLast { it.blockId.isNotBlank() && it.blockId == item.blockId }
                if (idx >= 0) newTools[idx] = item else newTools += item
                cur.dropLast(1) + Row.Process(newTools, last.reasoning)
            } else {
                cur + Row.Process(listOf(item), "")
            }
        }
        item.role == "assistant" && item.isReasoning && item.streaming -> {
            // 思考流：进 Process 组的 reasoning
            val last = cur.lastOrNull()
            if (last is Row.Process) cur.dropLast(1) + Row.Process(last.tools, item.text)
            else cur + Row.Process(emptyList(), item.text)
        }
        item.role == "assistant" && item.streaming -> {
            // 文本流：同 blockId 覆盖
            val idx = cur.indexOfFirst { it is Row.Assistant && it.item.blockId == item.blockId }
            if (idx >= 0) cur.toMutableList().also { it[idx] = Row.Assistant(item) }
            else cur + Row.Assistant(item)
        }
        item.role == "assistant" -> {
            val list = cur.toMutableList()
            // 冲刷信号：结束所有仍在流式的行
            if (item.blockId == "turn-end-flush") {
                for (i in list.indices) {
                    val r = list[i]
                    if (r is Row.Assistant && r.item.streaming) list[i] = Row.Assistant(r.item.copy(streaming = false))
                }
                return list
            }
            // 1) 同 blockId 精确覆盖
            val exact = list.indexOfFirst { it is Row.Assistant && it.item.blockId.isNotBlank() && it.item.blockId == item.blockId }
            if (exact >= 0) { list[exact] = Row.Assistant(item); return list }
            // 2) 覆盖最后一个仍在流式中的 assistant 行（settle 语义）
            val streamingIdx = list.indexOfLast { it is Row.Assistant && it.item.streaming }
            if (streamingIdx >= 0) {
                list[streamingIdx] = Row.Assistant(item); return list
            }
            // 3) 否则新行
            list.add(Row.Assistant(item)); list
        }
        else -> cur
    }
}

// ---------------------------------------------------------------- 组件


/** 可折叠过程组：头部"思考与工具调用 (n)"，展开后 reasoning + 每个工具卡片。默认收起。 */
@Composable
private fun ProcessGroup(
    tools: List<LiveSession.ChatItem>,
    reasoning: String,
    open: Boolean,
    onToggle: () -> Unit,
    expandedTools: MutableMap<String, Boolean>,
) {
    if (tools.isEmpty() && reasoning.isBlank()) return
    val running = tools.any { it.toolRunning }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clickable { onToggle() }.padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (running) "⚙ 思考与工具调用中…" else "⚙ 思考与工具调用 (${tools.size})",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Icon(if (open) Icons.Default.ArrowDropUp else Icons.Default.ArrowDropDown, null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        AnimatedCollapse(visible = open) {
            Column {
                if (reasoning.isNotBlank()) {
                    Text(
                        reasoning,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                RoundedCornerShape(8.dp),
                            )
                            .padding(8.dp),
                    )
                    Spacer(Modifier.height(4.dp))
                }
                tools.forEach { ToolCardItem(it, expandedTools) }
            }
        }
    }
}

/** 简易 AnimatedVisibility（避免引依赖）。 */
@Composable
private fun AnimatedCollapse(visible: Boolean, content: @Composable () -> Unit) {
    if (visible) content()
}

/** 单个工具卡片：状态图标 + 名称；展开显示参数与输出。 */
@Composable
private fun ToolCardItem(item: LiveSession.ChatItem, expandedTools: MutableMap<String, Boolean>? = null) {
    val cardKey = "${item.toolName}_${item.ts}"
    var localExpanded by remember { mutableStateOf(false) }
    val expanded = expandedTools?.get(cardKey) ?: localExpanded
    Card(
        Modifier.fillMaxWidth().padding(vertical = 2.dp).clickable {
            if (expandedTools != null) expandedTools[cardKey] = !expanded else localExpanded = !localExpanded
        },
        colors = CardDefaults.cardColors(
            containerColor = when {
                item.toolRunning -> MaterialTheme.colorScheme.tertiaryContainer
                item.toolError -> MaterialTheme.colorScheme.errorContainer
                else -> MaterialTheme.colorScheme.surfaceVariant
            },
        ),
    ) {
        Column(Modifier.padding(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (item.toolRunning) "⚙ ${item.toolName} …" else "⚙ ${item.toolName} ${if (item.toolError) "✗" else "✓"}",
                    style = MaterialTheme.typography.labelLarge,
                )
            }
            AnimatedCollapse(visible = expanded) {
                Column {
                    if (item.toolArgs.isNotBlank()) {
                        Text(
                            item.toolArgs,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        )
                    }
                    if (!item.toolRunning && item.text.isNotBlank()) {
                        HorizontalDivider(Modifier.padding(vertical = 4.dp))
                        Text(
                            item.text,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                        )
                    }
                }
            }
        }
    }
}


/** 行内 markdown：**bold** / `code`。 */
@Composable
private fun InlineMd(line: String) {
    Text(richInline(line), style = MaterialTheme.typography.bodyMedium)
}

/** 行内格式降级：**x** → x，`x` → x（Compose AnnotatedString 精细排版后续再做）。 */
private fun richInline(line: String): String = line
    .replace(Regex("\\*\\*(.+?)\\*\\*")) { m -> m.groupValues[1] }
    .replace(Regex("`([^`]+)`")) { m -> m.groupValues[1] }

// ---------------------------------------------------------------- 执行轨迹辅助

/** DSH 工具名 → 中文显示名（覆盖全部内置工具）。 */
internal fun toolDisplayName(name: String): String = when (name) {
    "bash" -> "运行命令"
    "read" -> "读取文件"
    "write" -> "写入文件"
    "edit" -> "编辑文件"
    "multi_edit" -> "批量编辑"
    "grep" -> "搜索内容"
    "glob" -> "查找文件"
    "ls" -> "列目录"
    "webfetch" -> "抓取网页"
    "web_search" -> "网页搜索"
    "todo_write" -> "更新待办"
    "task" -> "派生子任务"
    "subagent" -> "派生子任务"
    "skill" -> "加载技能"
    "notebook_edit" -> "编辑笔记本"
    "str_replace_editor" -> "编辑文件"
    "computer" -> "操作电脑"
    "terminal" -> "终端"
    else -> name
}

/** 从工具参数里抽一行摘要（对齐参考图的 "运行命令 · <描述>"）。 */
internal fun toolSummary(name: String, argsJson: String): String {
    if (argsJson.isBlank()) return ""
    val obj = runCatching {
        kotlinx.serialization.json.Json.parseToJsonElement(argsJson)
            as? kotlinx.serialization.json.JsonObject
    }.getOrNull() ?: return argsJson.take(60).replace('\n', ' ')
    fun str(k: String): String? = obj[k]?.let {
        runCatching { (it as kotlinx.serialization.json.JsonPrimitive).content }.getOrNull()
    }?.takeIf { it.isNotBlank() }
    val candidate = when (name) {
        "bash", "terminal" -> str("description") ?: str("command")
        "read", "write", "edit", "multi_edit", "str_replace_editor", "notebook_edit" ->
            str("file_path") ?: str("path") ?: str("notebook_path")
        "grep" -> str("pattern")?.let { p -> str("path")?.let { "$p  @  $it" } ?: p }
        "glob" -> str("pattern")
        "webfetch" -> str("url")
        "web_search" -> str("query")
        "task", "subagent" -> str("description") ?: str("prompt")
        "skill" -> str("name") ?: str("skill")
        "todo_write" -> "更新任务清单"
        else -> str("description") ?: str("command") ?: str("file_path") ?: str("path") ?: str("query")
    } ?: ""
    return candidate.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(120) ?: ""
}

/** 参数美化：JSON 压成多行可读形式（长字符串不换行）。 */
internal fun prettyArgs(args: String): String {
    if (args.length <= 600) return args
    return args.take(600) + "\n… (共 ${args.length} 字符)"
}

/** 上下文注入文本 → (类型, 摘要)：识别 <time-context>/<model-selection> 等标记。 */
internal fun contextLabel(text: String): Pair<String, String> {
    val t = text.trim()
    // 形如 <time-context>…</time-context> 或 <skill-catalog>…
    Regex("^<([a-z][a-z0-9-]{2,40})>").find(t)?.let { m ->
        val tag = m.groupValues[1]
        val body = t.removePrefix(m.value).substringBefore("</$tag>").trim()
        val first = body.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(80) ?: ""
        return tag to first
    }
    // 形如 [time-context] … 或 "Current time: …"
    Regex("^\\[([a-z][a-z0-9-]{2,40})\\]").find(t)?.let { m ->
        val first = t.substringAfter("]", "").trim().lineSequence().firstOrNull()?.take(80) ?: ""
        return m.groupValues[1] to first
    }
    val first = t.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(80) ?: ""
    return "" to first
}
