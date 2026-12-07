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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dsh.remote.gateway.LiveSession

/**
 * 远程宿主机目录浏览器对话框（对齐 DSH `directoryPicker/list` + `directoryPicker/createDirectory`）：
 * - 无需手动输入路径，点击面包屑或列表即可浏览电脑主机目录；
 * - 支持查看/切换隐藏目录、一键新建子文件夹；
 * - 选中当前目录后通过 [onConfirmPath] 创建工作区或切换新建会话工作目录。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HostDirectoryBrowserDialog(
    title: String,
    confirmLabel: String,
    initialPath: String? = null,
    recentWorkspaces: List<Pair<String, String>> = emptyList(),
    listing: LiveSession.HostDirectoryListing?,
    loading: Boolean,
    error: String?,
    onBrowsePath: (String?) -> Unit,
    onCreateDirectory: (parentPath: String, name: String) -> Unit,
    onConfirmPath: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var showCreateFolder by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }
    var showHidden by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        onBrowsePath(initialPath?.takeIf { it.isNotBlank() })
    }

    val currentPath = listing?.path?.takeIf { it.isNotBlank() } ?: initialPath.orEmpty()
    val visibleEntries = remember(listing, showHidden) {
        listing?.entries.orEmpty().filter { showHidden || !it.hidden }
    }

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
        // 标题栏
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .padding(bottom = 8.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.FolderOpen,
                contentDescription = null,
                tint = LinkBlue,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = title,
                fontSize = 15.5.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            if (currentPath.isNotBlank()) {
                IconButton(
                    onClick = {
                        newFolderName = ""
                        showCreateFolder = !showCreateFolder
                    },
                    modifier = Modifier.size(44.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.CreateNewFolder,
                        contentDescription = "新建文件夹",
                        tint = LinkBlue,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            IconButton(
                onClick = { onBrowsePath(currentPath.ifBlank { null }) },
                modifier = Modifier.size(44.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Refresh,
                    contentDescription = "刷新目录",
                    tint = TextGray,
                    modifier = Modifier.size(17.dp),
                )
            }
        }

        // 内容区（独立滚动，锁死底层穿透）
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .heightIn(max = 520.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp),
        ) {
                // 常用工作区快捷入口（若有）
                if (recentWorkspaces.isNotEmpty()) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                    ) {
                        recentWorkspaces.take(6).forEach { (label, path) ->
                            val selected = path.trimEnd('/') == currentPath.trimEnd('/')
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = if (selected) LinkBlue.copy(alpha = 0.14f) else ChipBg,
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) LinkBlue.copy(alpha = 0.5f) else BorderLight.copy(alpha = 0.6f),
                                ),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable { onBrowsePath(path) },
                            ) {
                                Text(
                                    text = label.ifBlank { path.substringAfterLast('/') },
                                    fontSize = 11.5.sp,
                                    color = if (selected) LinkBlue else TextWhite,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }
                }

                // 宿主机路径面包屑栏（含一键回 Home 按钮与显示隐藏文件夹切换）
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = ChipBg,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                    ) {
                        val homePath = listing?.home?.takeIf { it.isNotBlank() }
                        Surface(
                            shape = RoundedCornerShape(7.dp),
                            color = SurfaceWhite.copy(alpha = 0.7f),
                            modifier = Modifier
                                .clip(RoundedCornerShape(7.dp))
                                .clickable { onBrowsePath(homePath) },
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Home,
                                contentDescription = "主目录",
                                tint = LinkBlue,
                                modifier = Modifier.padding(5.dp).size(14.dp),
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .weight(1f)
                                .horizontalScroll(rememberScrollState()),
                        ) {
                            val crumbs = listing?.crumbs.orEmpty()
                            if (crumbs.isEmpty()) {
                                Text(
                                    text = currentPath.ifBlank { "读取宿主机目录中…" },
                                    fontSize = 11.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = TextGray,
                                    maxLines = 1,
                                )
                            } else {
                                crumbs.forEachIndexed { idx, crumb ->
                                    if (idx > 0) {
                                        Text("/", fontSize = 11.sp, color = TextGray, modifier = Modifier.padding(horizontal = 2.dp))
                                    }
                                    val isLast = idx == crumbs.lastIndex
                                    Text(
                                        text = crumb.name.ifBlank { "/" },
                                        fontSize = 11.5.sp,
                                        fontWeight = if (isLast) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (isLast) TextWhite else LinkBlue,
                                        maxLines = 1,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(5.dp))
                                            .clickable { onBrowsePath(crumb.path) }
                                            .padding(horizontal = 4.dp, vertical = 2.dp),
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.width(4.dp))
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = if (showHidden) LinkBlue.copy(alpha = 0.14f) else Color.Transparent,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { showHidden = !showHidden },
                        ) {
                            Text(
                                text = ".*",
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                color = if (showHidden) LinkBlue else TextGray,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                            )
                        }
                    }
                }

                // 新建子文件夹输入行
                if (showCreateFolder && currentPath.isNotBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        OutlinedTextField(
                            value = newFolderName,
                            onValueChange = { newFolderName = it },
                            singleLine = true,
                            placeholder = { Text("输入新建文件夹名", fontSize = 12.sp) },
                            modifier = Modifier.weight(1f),
                        )
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (newFolderName.trim().isNotEmpty()) LinkBlue else ChipBg,
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(enabled = newFolderName.trim().isNotEmpty() && !loading) {
                                    val name = newFolderName.trim()
                                    showCreateFolder = false
                                    newFolderName = ""
                                    onCreateDirectory(currentPath, name)
                                },
                        ) {
                            Text(
                                text = "创建",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (newFolderName.trim().isNotEmpty()) Color.White else TextGray,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            )
                        }
                    }
                }

                if (!error.isNullOrBlank()) {
                    Text(
                        text = error,
                        fontSize = 12.sp,
                        color = Color(0xFFEF4444),
                    )
                }

                // 子文件夹列表区
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 180.dp, max = 280.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(ChipBg.copy(alpha = 0.65f)),
                ) {
                    when {
                        loading && visibleEntries.isEmpty() -> {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(180.dp),
                            ) {
                                CircularProgressIndicator(
                                    color = LinkBlue,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                        visibleEntries.isEmpty() -> {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(140.dp)
                                    .padding(16.dp),
                            ) {
                                Text(
                                    text = "当前目录无子文件夹，可直接点击右下角选用此目录或右上角新建",
                                    fontSize = 12.sp,
                                    color = TextGray,
                                )
                            }
                        }
                        else -> {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 280.dp)
                                    .padding(vertical = 4.dp),
                            ) {
                                items(visibleEntries, key = { it.path }) { entry ->
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { onBrowsePath(entry.path) }
                                            .padding(horizontal = 12.dp, vertical = 9.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Folder,
                                            contentDescription = null,
                                            tint = if (entry.hidden) TextGray else LinkBlue,
                                            modifier = Modifier.size(17.dp),
                                        )
                                        Spacer(Modifier.width(9.dp))
                                        Text(
                                            text = entry.name,
                                            fontSize = 13.sp,
                                            color = if (entry.hidden) TextGray else TextWhite,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Icon(
                                            imageVector = Icons.Filled.ChevronRight,
                                            contentDescription = null,
                                            tint = TextGray.copy(alpha = 0.7f),
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                                if (listing?.truncated == true) {
                                    item("truncated-hint") {
                                        Text(
                                            text = "仅显示前若干子目录",
                                            fontSize = 11.sp,
                                            color = TextGray,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (currentPath.isNotBlank()) {
                    Text(
                        text = "当前目录：$currentPath",
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = TextGray,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // 底部动作栏（避让系统手势条，触控热区 ≥44dp）
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 12.dp),
        ) {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp),
            ) {
                Text("取消", color = TextGray, fontSize = 14.sp)
            }
            TextButton(
                enabled = currentPath.isNotBlank() && !loading,
                onClick = { onConfirmPath(currentPath) },
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp),
            ) {
                Text(
                    confirmLabel,
                    color = if (currentPath.isNotBlank() && !loading) LinkBlue else TextGray,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                )
            }
        }
    }
}
