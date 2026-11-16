package com.dsh.remote.ui.screens.chat

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// 左侧边栏：原 ChatReplicaScreen.kt 里主页面下层的 Column 原样抽出。
// 入口只在左开/向右拖时才渲染本栏（右开时不渲染），所以这里不再用 alpha 隐藏；
// 顶栏留白由入口传进来的 statusBarsPadding() 负责，这里只留 16dp。
// 底部账号胶囊与设置按钮 56dp 高、上下对齐；设置是圆形。
// 会话数据不归这里管：folders 从入口传进来，长按菜单的 4 个动作
// （置顶/重命名/分叉/归档）调 ChatReplicaActions 里对应方法，由入口改 folders；
// 菜单开合与重命名弹窗是瞬态 UI 状态，仍留在这里。
// 分组沿用 remote 选择页的格式：📌 置顶 / 各工作目录 / 📦 已归档；
// 已归档的会话只在 📦 已归档组里显示（其余组过滤掉），行尾显示 “N轮”。
@Composable
internal fun ReplicaLeftSidebar(
    modifier: Modifier = Modifier,
    selectedMode: ChatMode,
    onModeToggle: () -> Unit,
    onNewSession: () -> Unit,
    onCloseSidebar: () -> Unit,
    folders: List<ReplicaFolder>,
    currentSessionId: String,
    switchingSessionId: String? = null,
    onFolderToggle: (String) -> Unit,
    accountPanelExpanded: Boolean,
    onAccountToggle: () -> Unit,
    accounts: List<ReplicaAccount>,
    selectedAccount: Int,
    onAccountSelect: (Int) -> Unit,
    onAddConnection: () -> Unit,
    onSettingsClick: () -> Unit,
    onSessionClick: (String) -> Unit,
    onSessionPinToggle: (String) -> Unit,
    onSessionRename: (String, String) -> Unit,
    onSessionFork: (String) -> Unit,
    onSessionArchive: (String) -> Unit
) {
    // 账号胶囊展开卡顿优化：只做高度向上伸长，圆角 28dp 收起展开都一样、不做变形；
    // 高度用 220ms tween（不用默认 spring 弹簧，弹簧回弹会抖），
    // 展开内容用透明度淡入，不突然出现、不跟着高度动画被裁切跳动
    val accountCapsuleHeight by animateDpAsState(
        targetValue = if (accountPanelExpanded) 264.dp else 56.dp,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "accountCapsuleHeight"
    )
    val accountContentAlpha by animateFloatAsState(
        targetValue = if (accountPanelExpanded) 1f else 0f,
        animationSpec = tween(durationMillis = 180, delayMillis = if (accountPanelExpanded) 60 else 0, easing = FastOutSlowInEasing),
        label = "accountContentAlpha"
    )
    // 长按会话菜单：菜单开合与重命名弹窗是瞬态状态，留在这里；
    // 会话本身在入口的 folders 里，置顶/重命名/分叉/归档都调传进来的动作
    var menuSessionId by remember { mutableStateOf<String?>(null) }
    var renameSession by remember { mutableStateOf<ReplicaSession?>(null) }
    var renameText by remember { mutableStateOf("") }
    val clipboard = LocalClipboardManager.current

    // 左侧边栏背板已移除：背景透明、无底色无边框，所有组件各自悬浮展示，
    // 与右侧边栏的无背板浮空一致
    Column(
        modifier = modifier
            .fillMaxWidth(0.82f)
            .fillMaxHeight()
            .padding(start = 24.dp, end = 16.dp, top = 16.dp, bottom = 24.dp)
    ) {
        // 顶部一行：左边单按钮模式切换（只显示当前模式，点一下 bot/harness 来回切），
        // 方形图标已整个移除，按钮里只有居中的模式名字，文字淡出淡入；
        // 右边圆形胶囊新建会话按钮（＋号，靠右）
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(BubbleGray)
                    .clickable { onModeToggle() }
            ) {
                AnimatedContent(
                    targetState = selectedMode.label,
                    transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(150)) },
                    label = "modeText"
                ) { mode ->
                    Text(mode, color = TextWhite, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(BubbleGray)
                    .clickable { onNewSession() }
            ) { Icon(Icons.Filled.Add, contentDescription = "新建会话", tint = TextWhite, modifier = Modifier.size(24.dp)) }
        }
        Spacer(modifier = Modifier.height(16.dp))
        Text("旁聊", color = TextGray, fontSize = 14.sp)
        Spacer(modifier = Modifier.height(12.dp))
        // 文件夹二级存储：点文件夹头折叠/展开，会话缩进显示；
        // 长按任一会话行弹出菜单（置顶/重命名/分叉/复制 Session ID/归档）；
        // 已归档的会话只在 📦 已归档组里显示，置顶的排在所属文件夹最前面；
        // 会话多时可滚动，底部账号胶囊固定不动。
        // 用 LazyColumn 而不是 verticalScroll 的 Column：45 个会话不会在侧边栏
        // 首次出现时全量组合，只渲染可见行，拖动开栏那一下不卡顿。
        LazyColumn(modifier = Modifier.weight(1f)) {
            folders.forEachIndexed { folderIndex, folder ->
                val visibleSessions = if (folder.id == "archived") folder.sessions
                else folder.sessions.filter { !it.archived }
                val orderedSessions = visibleSessions.sortedByDescending { it.pinned }
                item(key = "header-${folder.id}") {
                    FolderHeader(folder.id, folder.name, orderedSessions.size, folder.expanded) { onFolderToggle(folder.id) }
                }
                if (folder.expanded) {
                    items(orderedSessions, key = { it.id }) { item ->
                        Box(modifier = Modifier.padding(start = 16.dp)) {
                            SessionRow(
                                item = item,
                                isActive = item.id == currentSessionId,
                                isSwitching = item.id == switchingSessionId,
                                menuOpen = menuSessionId == item.id,
                                onClick = { onSessionClick(item.id) },
                                onLongClick = { menuSessionId = item.id },
                                onDismissMenu = { menuSessionId = null },
                                onTogglePin = { onSessionPinToggle(item.id); menuSessionId = null },
                                onRename = { renameSession = item; renameText = item.title; menuSessionId = null },
                                onFork = { onSessionFork(item.id); menuSessionId = null },
                                onCopyId = { clipboard.setText(AnnotatedString(item.id)); menuSessionId = null },
                                onArchive = { onSessionArchive(item.id); menuSessionId = null }
                            )
                        }
                    }
                }
                if (folderIndex < folders.size - 1) {
                    item(key = "gap-$folderIndex") {
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                }
            }
        }
        // 底部两个气泡：账号胶囊（大）+ 设置（小），底部对齐；
        // 账号胶囊本身点击后向上展开拉长：底部位置不动、顶部向上伸长，
        // 胶囊内部从上到下是“添加连接”、分隔线、最多 3 个已连接账号，
        // 最下面才是胶囊原来的那一行；没有独立弹出的账号面板
        Row(verticalAlignment = Alignment.Bottom) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .height(accountCapsuleHeight)
                    .clip(RoundedCornerShape(28.dp))
                    .background(BubbleGray)
                    .clickable { onAccountToggle() }
                    .padding(horizontal = 12.dp, vertical = if (accountPanelExpanded) 12.dp else 0.dp)
            ) {
                if (accountPanelExpanded) {
                    Column(modifier = Modifier.alpha(accountContentAlpha)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable { onAddConnection() }.padding(vertical = 8.dp)
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = null, tint = LinkBlue, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("添加连接", color = TextWhite, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        }
                        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(BorderLight))
                        accounts.forEachIndexed { index, account ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().clickable {
                                    onAccountSelect(index)
                                }.padding(vertical = 8.dp)
                            ) {
                                Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(Color(0xFF4CAF50)))
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(account.name, color = TextWhite, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                                    Text(account.subtitle, color = TextGray, fontSize = 12.sp, maxLines = 1)
                                }
                                Text(account.status, color = TextGray, fontSize = 12.sp)
                                if (selectedAccount == index) {
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Icon(Icons.Filled.Check, contentDescription = "当前账号", tint = LinkBlue, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
                // 胶囊原来的那一行，展开后在胶囊最下面：显示当前选中的账号名与真实状态，
                // 不是写死的 IP/“重新连接中”
                val selected = accounts.getOrNull(selectedAccount)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().height(56.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.size(32.dp).clip(CircleShape).background(Color(0xFF1E7A4C))
                    ) { Icon(Icons.Filled.Terminal, contentDescription = null, tint = Color(0xFFFFFFFF), modifier = Modifier.size(18.dp)) }
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(selected?.name ?: "未连接", color = TextWhite, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier.size(7.dp).clip(CircleShape).background(
                                    if ((selected?.status ?: "").contains("已连接")) Color(0xFF4CAF50)
                                    else Color(0xFFFFA726)
                                )
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(selected?.status ?: "未连接", color = TextGray, fontSize = 12.sp)
                        }
                    }
                    Icon(Icons.Filled.SwapVert, contentDescription = "切换账号", tint = TextGray, modifier = Modifier.size(20.dp))
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            // 设置按钮是圆形的：56dp 圆形，浅灰底色，无描边
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(BubbleGray)
                    .clickable { onSettingsClick() }
            ) { Icon(Icons.Filled.Settings, contentDescription = "设置", tint = TextWhite, modifier = Modifier.size(24.dp)) }
        }
    }
    // 重命名弹窗：长按菜单里点“重命名”后弹出，输入新名字保存
    renameSession?.let { target ->
        AlertDialog(
            onDismissRequest = { renameSession = null },
            confirmButton = {
                TextButton(onClick = {
                    if (renameText.isNotBlank()) onSessionRename(target.id, renameText.trim())
                    renameSession = null
                }) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { renameSession = null }) { Text("取消") }
            },
            text = {
                TextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    label = { Text("会话名称") }
                )
            }
        )
    }
}

@Composable
private fun FolderHeader(folderId: String, name: String, count: Int, expanded: Boolean, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp)
    ) {
        // 分组图标用 SVG：置顶 PushPin、已归档 Archive、其余文件夹 Folder（不用颜文字）
        Icon(
            when (folderId) {
                "pinned" -> Icons.Filled.PushPin
                "archived" -> Icons.Filled.Archive
                else -> Icons.Filled.Folder
            },
            contentDescription = null, tint = TextGray, modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(name, color = TextWhite, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        Text("$count", color = TextGray, fontSize = 13.sp)
        Spacer(modifier = Modifier.width(4.dp))
        Icon(
            if (expanded) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowRight,
            contentDescription = if (expanded) "折叠" else "展开",
            tint = TextGray, modifier = Modifier.size(20.dp)
        )
    }
}

// 单条会话行：点一下进会话，长按弹出菜单（置顶/重命名/分叉/复制 Session ID/归档）。
// 置顶的会话是浅灰胶囊 + 置顶图标，未置顶的是普通行；菜单是锚在行上的 DropdownMenu。
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SessionRow(
    item: ReplicaSession,
    isActive: Boolean,
    isSwitching: Boolean = false,
    menuOpen: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onDismissMenu: () -> Unit,
    onTogglePin: () -> Unit,
    onRename: () -> Unit,
    onFork: () -> Unit,
    onCopyId: () -> Unit,
    onArchive: () -> Unit
) {
    // 当前进入的会话加深高亮（优先于置顶的浅灰胶囊），一眼能看出在哪个会话
    val highlighted = isActive || item.pinned
    Box {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (highlighted) Modifier.clip(RoundedCornerShape(24.dp))
                        .background(if (isActive) SessionActiveGray else BubbleGray)
                    else Modifier
                )
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(horizontal = if (highlighted) 16.dp else 0.dp, vertical = 12.dp)
        ) {
            Text(item.title, color = TextWhite, fontSize = if (highlighted) 16.sp else 18.sp, modifier = Modifier.weight(1f), maxLines = 1)
            if (isSwitching) {
                androidx.compose.material3.CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = TextGray
                )
                Spacer(modifier = Modifier.width(8.dp))
            }
            if (item.turns > 0) {
                Text("${item.turns}轮", color = TextGray, fontSize = 12.sp)
                Spacer(modifier = Modifier.width(8.dp))
            }
            if (item.pinned) {
                Icon(Icons.Filled.PushPin, contentDescription = "已置顶", tint = TextGray, modifier = Modifier.size(20.dp))
            }
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = onDismissMenu) {
            DropdownMenuItem(text = { Text(if (item.pinned) "取消置顶" else "置顶会话") }, onClick = onTogglePin)
            DropdownMenuItem(text = { Text("重命名") }, onClick = onRename)
            DropdownMenuItem(text = { Text("分叉会话") }, onClick = onFork)
            DropdownMenuItem(text = { Text("复制 Session ID") }, onClick = onCopyId)
            DropdownMenuItem(text = { Text(if (item.archived) "取消归档" else "归档会话") }, onClick = onArchive)
        }
    }
}
